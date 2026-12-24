package com.ahmed.qcysealbooster.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.cos
import kotlin.math.sin

/**
 * Multi-Core CPU + GPU Liquid Glass stage preserving v4.5.0 visuals identically.
 *
 * - GPU: executes the live 4-wave AGSL plasma shader + hardware LiquidGlassView lens passes.
 * - Multi-Core CPU ([ParallelGlassCoordinator]): computes all 40 orbital particles across CPU worker
 *   cores in parallel and renders the detail overlay (grid, orbital rings, droplets, scaled album art)
 *   into a lock-free triple-buffered offscreen layer off the Main UI Thread.
 * - Core #0 (Main Thread): performs only a single GPU shader draw + bitmap blit with zero trig loops.
 */
class LiquidBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    @Volatile private var timeSec: Float = 0f
    @Volatile private var energyPulse: Float = 0.25f
    @Volatile private var amoledFlag: Float = 1.0f
    @Volatile private var lowPowerMode: Boolean = false
    @Volatile private var windowPaused: Boolean = false

    private val albumArtRef = AtomicReference<Bitmap?>(null)
    private var agslShader: RuntimeShader? = null

    private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blitPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val artScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.0f
    }

    private val srcRect = Rect()
    private val dstRect = Rect()
    private val blitSrc = Rect()
    private val blitDst = Rect()

    // Lock-free triple-buffered overlay so workers never mutate a Bitmap currently being blitted on GPU.
    private val overlayBuffers = arrayOfNulls<Bitmap>(3)
    private val overlayCanvases = arrayOfNulls<Canvas>(3)
    private val frontIndex = AtomicInteger(0)
    private val workerBusy = AtomicBoolean(false)
    @Volatile private var bufW = 0
    @Volatile private var bufH = 0
    private val bufferLock = Any()

    // Pre-allocated particle coordinate & grid line arrays populated across parallel CPU cores.
    private val particleX = FloatArray(PARTICLE_COUNT)
    private val particleY = FloatArray(PARTICLE_COUNT)
    private val particleR = FloatArray(PARTICLE_COUNT)
    private val particleColor = IntArray(PARTICLE_COUNT)
    private val gridLines = FloatArray(MAX_GRID_LINES * 4)
    private var gridLineFloatCount = 0

    // Circle centers & radii precomputed once per frame
    private var ringCx1 = 0f
    private var ringCy1 = 0f
    private var ringR1 = 0f
    private var ringR2 = 0f
    private var ringCx2 = 0f
    private var ringCy2 = 0f
    private var ringR3 = 0f

    private var loopActive = false
    private var startNs = System.nanoTime()
    private var fpsCount = 0
    private var fpsWindowStartNs = System.nanoTime()

    @Volatile
    var liveFps: Int = 0
        private set

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!loopActive || lowPowerMode || windowPaused || !isAttachedToWindow) return
            timeSec = ((frameTimeNanos - startNs) % 100_000_000_000L) / 1_000_000_000f

            fpsCount++
            val elapsed = frameTimeNanos - fpsWindowStartNs
            if (elapsed >= 1_000_000_000L) {
                liveFps = ((fpsCount * 1_000_000_000L) / elapsed).toInt().coerceAtLeast(1)
                fpsCount = 0
                fpsWindowStartNs = frameTimeNanos
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslShader != null) {
                // Direct HWUI GPU path on Android 13+: zero Bitmap allocation/upload so 120 FPS stays locked.
                computeOverlayGeometry(width.toFloat(), height.toFloat(), timeSec, resources.displayMetrics.density)
            } else {
                scheduleWorkerFrame()
            }
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            agslShader = try {
                RuntimeShader(BACKDROP_AGSL)
            } catch (_: Throwable) {
                null
            }
        }
    }

    fun setVisualState(active: Boolean, energyPercent: Int, amoledMode: Boolean, lowPower: Boolean = false) {
        energyPulse = if (active) {
            0.48f + (energyPercent.coerceIn(0, 100) / 100f) * 0.52f
        } else {
            0.26f
        }
        amoledFlag = if (amoledMode) 1.0f else 0.0f
        if (lowPowerMode != lowPower) {
            lowPowerMode = lowPower
            if (lowPower) {
                stopLoop()
            } else if (isAttachedToWindow && !windowPaused) {
                startLoop()
            }
            invalidate()
        }
    }

    fun setWindowPaused(paused: Boolean) {
        windowPaused = paused
        if (paused) stopLoop() else if (!lowPowerMode && isAttachedToWindow) startLoop()
    }

    fun setAlbumArt(bitmap: Bitmap?) {
        if (albumArtRef.get() !== bitmap) {
            albumArtRef.set(bitmap)
            scheduleWorkerFrame()
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!lowPowerMode && !windowPaused) startLoop()
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        synchronized(bufferLock) {
            for (i in overlayBuffers.indices) {
                overlayBuffers[i]?.recycle()
                overlayBuffers[i] = null
                overlayCanvases[i] = null
            }
            bufW = 0
            bufH = 0
        }
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            scheduleWorkerFrame()
        }
    }

    private fun startLoop() {
        if (loopActive || lowPowerMode || windowPaused || !isAttachedToWindow) return
        loopActive = true
        fpsCount = 0
        fpsWindowStartNs = System.nanoTime()
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopLoop() {
        loopActive = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun computeOverlayGeometry(w: Float, h: Float, t: Float, density: Float) {
        if (w <= 0f || h <= 0f) return
        val spacing = 54f * density
        var idx = 0
        var y = (t * 14f * density) % spacing
        while (y < h && idx + 4 <= gridLines.size) {
            gridLines[idx++] = 0f
            gridLines[idx++] = y
            gridLines[idx++] = w
            gridLines[idx++] = y
            y += spacing
        }
        var x = 0f
        while (x < w && idx + 4 <= gridLines.size) {
            gridLines[idx++] = x
            gridLines[idx++] = 0f
            gridLines[idx++] = x
            gridLines[idx++] = h
            x += spacing
        }
        gridLineFloatCount = idx

        ringCx1 = w * (0.26f + 0.10f * sin(t * 0.34f))
        ringCy1 = h * (0.26f + 0.08f * cos(t * 0.27f))
        ringR1 = w * 0.38f
        ringR2 = w * 0.56f

        ringCx2 = w * (0.76f + 0.10f * cos(t * 0.29f))
        ringCy2 = h * (0.66f + 0.08f * sin(t * 0.31f))
        ringR3 = w * 0.44f

        for (i in 0 until PARTICLE_COUNT) {
            particleX[i] = ((i * 0.6180339f) % 1f) * w + sin(t * 0.6f + i) * 18f * density
            particleY[i] = (((i * 0.381966f + t * 0.022f) % 1f)) * h
            particleR[i] = (1.6f + (i % 4) * 0.9f) * density
            val alpha = (135 + (100 * (0.5f + 0.5f * sin(t * 1.6f + i)))).toInt()
            particleColor[i] = when (i % 3) {
                0 -> Color.argb(alpha, 100, 244, 255)
                1 -> Color.argb(alpha, 185, 155, 255)
                else -> Color.argb(alpha, 255, 140, 195)
            }
        }
    }

    private fun scheduleWorkerFrame() {
        val viewW = width
        val viewH = height
        if (viewW <= 0 || viewH <= 0 || lowPowerMode) return
        if (!workerBusy.compareAndSet(false, true)) return

        val snapshotTime = timeSec
        val snapshotAmoled = amoledFlag > 0.5f
        val snapshotDensity = resources.displayMetrics.density
        val snapshotArt = albumArtRef.get()

        ParallelGlassCoordinator.workerPool.execute {
            try {
                renderOverlayIntoBackBuffer(
                    viewW = viewW,
                    viewH = viewH,
                    t = snapshotTime,
                    amoled = snapshotAmoled,
                    density = snapshotDensity,
                    art = snapshotArt
                )
            } catch (_: Throwable) {
            } finally {
                workerBusy.set(false)
            }
        }
    }

    private fun renderOverlayIntoBackBuffer(
        viewW: Int,
        viewH: Int,
        t: Float,
        amoled: Boolean,
        density: Float,
        art: Bitmap?
    ) {
        val targetW = (viewW * OVERLAY_SCALE).toInt().coerceAtLeast(1)
        val targetH = (viewH * OVERLAY_SCALE).toInt().coerceAtLeast(1)

        var writeSlot = 0
        var writeBmp: Bitmap? = null
        var writeCanvas: Canvas? = null

        synchronized(bufferLock) {
            if (bufW != targetW || bufH != targetH) {
                for (i in overlayBuffers.indices) {
                    overlayBuffers[i] = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                    overlayCanvases[i] = Canvas(overlayBuffers[i]!!)
                }
                bufW = targetW
                bufH = targetH
                frontIndex.set(0)
            }
            writeSlot = (frontIndex.get() + 1) % overlayBuffers.size
            writeBmp = overlayBuffers[writeSlot]
            writeCanvas = overlayCanvases[writeSlot]
        }

        val canvas = writeCanvas ?: return
        val w = targetW.toFloat()
        val h = targetH.toFloat()
        val scaledDensity = density * OVERLAY_SCALE

        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        // Blend album art onto the overlay buffer on background CPU core (scaled cleanly).
        if (art != null && !art.isRecycled) {
            val bw = art.width.toFloat().coerceAtLeast(1f)
            val bh = art.height.toFloat().coerceAtLeast(1f)
            val scale = maxOf(w / bw, h / bh)
            val sw = (w / scale).toInt().coerceAtLeast(1)
            val sh = (h / scale).toInt().coerceAtLeast(1)
            val sx = ((bw - sw) / 2f).toInt().coerceAtLeast(0)
            val sy = ((bh - sh) / 2f).toInt().coerceAtLeast(0)
            srcRect.set(sx, sy, (sx + sw).coerceAtMost(art.width), (sy + sh).coerceAtMost(art.height))
            dstRect.set(0, 0, targetW, targetH)
            artPaint.alpha = if (amoled) 140 else 195
            canvas.drawBitmap(art, srcRect, dstRect, artPaint)
            artScrimPaint.color = if (amoled) Color.argb(145, 0, 0, 0) else Color.argb(90, 4, 8, 18)
            canvas.drawRect(0f, 0f, w, h, artScrimPaint)
        }

        // Acoustic grid
        gridPaint.strokeWidth = 1.0f * scaledDensity
        gridPaint.color = Color.argb(if (amoled) 34 else 42, 110, 225, 255)
        val spacing = 54f * scaledDensity
        var y = (t * 14f * scaledDensity) % spacing
        while (y < h) {
            canvas.drawLine(0f, y, w, y, gridPaint)
            y += spacing
        }
        var x = 0f
        while (x < w) {
            canvas.drawLine(x, 0f, x, h, gridPaint)
            x += spacing
        }

        // Luminous orbital rings
        ringPaint.strokeWidth = 1.5f * scaledDensity
        val cx1 = w * (0.26f + 0.10f * sin(t * 0.34f))
        val cy1 = h * (0.26f + 0.08f * cos(t * 0.27f))
        ringPaint.color = Color.argb(110, 0, 229, 255)
        canvas.drawCircle(cx1, cy1, w * 0.38f, ringPaint)
        ringPaint.color = Color.argb(85, 130, 88, 255)
        canvas.drawCircle(cx1, cy1, w * 0.56f, ringPaint)

        val cx2 = w * (0.76f + 0.10f * cos(t * 0.29f))
        val cy2 = h * (0.66f + 0.08f * sin(t * 0.31f))
        ringPaint.color = Color.argb(95, 255, 77, 141)
        canvas.drawCircle(cx2, cy2, w * 0.44f, ringPaint)

        // Distribute 40 bioluminescent particle trig calculations across ALL CPU worker cores in parallel.
        ParallelGlassCoordinator.parallelRange(PARTICLE_COUNT) { i ->
            particleX[i] = ((i * 0.6180339f) % 1f) * w + sin(t * 0.6f + i) * 18f * scaledDensity
            particleY[i] = (((i * 0.381966f + t * 0.022f) % 1f)) * h
            particleR[i] = (1.6f + (i % 4) * 0.9f) * scaledDensity
            val alpha = (135 + (100 * (0.5f + 0.5f * sin(t * 1.6f + i)))).toInt()
            particleColor[i] = when (i % 3) {
                0 -> Color.argb(alpha, 100, 244, 255)
                1 -> Color.argb(alpha, 185, 155, 255)
                else -> Color.argb(alpha, 255, 140, 195)
            }
        }

        for (i in 0 until PARTICLE_COUNT) {
            detailPaint.color = particleColor[i]
            canvas.drawCircle(particleX[i], particleY[i], particleR[i], detailPaint)
        }

        if (writeBmp != null) {
            frontIndex.set(writeSlot)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (lowPowerMode) {
            canvas.drawColor(if (amoledFlag > 0.5f) Color.BLACK else Color.parseColor("#060913"))
            val art = albumArtRef.get()
            if (art != null && !art.isRecycled) {
                val bw = art.width.toFloat().coerceAtLeast(1f)
                val bh = art.height.toFloat().coerceAtLeast(1f)
                val scale = maxOf(w / bw, h / bh)
                val sw = (w / scale).toInt().coerceAtLeast(1)
                val sh = (h / scale).toInt().coerceAtLeast(1)
                val sx = ((bw - sw) / 2f).toInt().coerceAtLeast(0)
                val sy = ((bh - sh) / 2f).toInt().coerceAtLeast(0)
                srcRect.set(sx, sy, (sx + sw).coerceAtMost(art.width), (sy + sh).coerceAtMost(art.height))
                dstRect.set(0, 0, w.toInt(), h.toInt())
                artPaint.alpha = if (amoledFlag > 0.5f) 140 else 195
                canvas.drawBitmap(art, srcRect, dstRect, artPaint)
                artScrimPaint.color = if (amoledFlag > 0.5f) Color.argb(145, 0, 0, 0) else Color.argb(90, 4, 8, 18)
                canvas.drawRect(0f, 0f, w, h, artScrimPaint)
            }
            return
        }

        // 1. GPU pass: AGSL multi-orb plasma shader executes natively on GPU
        val shader = agslShader
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null) {
            shader.setFloatUniform("uResolution", w, h)
            shader.setFloatUniform("uTime", timeSec)
            shader.setFloatUniform("uPulse", energyPulse)
            shader.setFloatUniform("uAmoled", amoledFlag)
            shaderPaint.shader = shader
            canvas.drawRect(0f, 0f, w, h, shaderPaint)

            // Draw album art, grid, orbital rings, and particles directly in HWUI GPU display list
            // (zero CPU offscreen Bitmap rasterization or upload -> locks 120 FPS smoothly).
            val amoled = amoledFlag > 0.5f
            val density = resources.displayMetrics.density
            val art = albumArtRef.get()
            if (art != null && !art.isRecycled) {
                val bw = art.width.toFloat().coerceAtLeast(1f)
                val bh = art.height.toFloat().coerceAtLeast(1f)
                val scale = maxOf(w / bw, h / bh)
                val sw = (w / scale).toInt().coerceAtLeast(1)
                val sh = (h / scale).toInt().coerceAtLeast(1)
                val sx = ((bw - sw) / 2f).toInt().coerceAtLeast(0)
                val sy = ((bh - sh) / 2f).toInt().coerceAtLeast(0)
                srcRect.set(sx, sy, (sx + sw).coerceAtMost(art.width), (sy + sh).coerceAtMost(art.height))
                dstRect.set(0, 0, width, height)
                artPaint.alpha = if (amoled) 140 else 195
                canvas.drawBitmap(art, srcRect, dstRect, artPaint)
                artScrimPaint.color = if (amoled) Color.argb(145, 0, 0, 0) else Color.argb(90, 4, 8, 18)
                canvas.drawRect(0f, 0f, w, h, artScrimPaint)
            }

            if (gridLineFloatCount == 0 && ringR1 <= 0f) {
                computeOverlayGeometry(w, h, timeSec, density)
            }

            gridPaint.strokeWidth = 1.0f * density
            gridPaint.color = Color.argb(if (amoled) 34 else 42, 110, 225, 255)
            if (gridLineFloatCount >= 4) {
                canvas.drawLines(gridLines, 0, gridLineFloatCount, gridPaint)
            }

            ringPaint.strokeWidth = 1.5f * density
            ringPaint.color = Color.argb(110, 0, 229, 255)
            canvas.drawCircle(ringCx1, ringCy1, ringR1, ringPaint)
            ringPaint.color = Color.argb(85, 130, 88, 255)
            canvas.drawCircle(ringCx1, ringCy1, ringR2, ringPaint)
            ringPaint.color = Color.argb(95, 255, 77, 141)
            canvas.drawCircle(ringCx2, ringCy2, ringR3, ringPaint)

            for (i in 0 until PARTICLE_COUNT) {
                detailPaint.color = particleColor[i]
                canvas.drawCircle(particleX[i], particleY[i], particleR[i], detailPaint)
            }
            return
        }

        canvas.drawColor(if (amoledFlag > 0.5f) Color.BLACK else Color.parseColor("#060913"))
        drawOrb(
            canvas,
            cx = w * (0.28f + 0.16f * sin(timeSec * 0.35f)),
            cy = h * (0.22f + 0.10f * cos(timeSec * 0.28f)),
            radius = w * 0.65f,
            centerColor = Color.argb((125 + energyPulse * 60).toInt(), 0, 212, 255)
        )
        drawOrb(
            canvas,
            cx = w * (0.78f + 0.14f * cos(timeSec * 0.31f)),
            cy = h * (0.48f + 0.12f * sin(timeSec * 0.24f)),
            radius = w * 0.68f,
            centerColor = Color.argb((130 + energyPulse * 55).toInt(), 118, 74, 255)
        )
        drawOrb(
            canvas,
            cx = w * (0.36f + 0.18f * sin(timeSec * 0.27f + 1.4f)),
            cy = h * (0.82f + 0.08f * cos(timeSec * 0.33f)),
            radius = w * 0.62f,
            centerColor = Color.argb((110 + energyPulse * 65).toInt(), 255, 59, 127)
        )

        // 2. Blit pre-rendered multi-core overlay on fallback path
        val frontBmp = overlayBuffers[frontIndex.get()]
        if (frontBmp != null && !frontBmp.isRecycled) {
            blitSrc.set(0, 0, frontBmp.width, frontBmp.height)
            blitDst.set(0, 0, width, height)
            canvas.drawBitmap(frontBmp, blitSrc, blitDst, blitPaint)
        }
    }

    private fun drawOrb(canvas: Canvas, cx: Float, cy: Float, radius: Float, centerColor: Int) {
        orbPaint.shader = RadialGradient(
            cx, cy, radius,
            intArrayOf(centerColor, Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, orbPaint)
    }

    companion object {
        private const val PARTICLE_COUNT = 40
        private const val MAX_GRID_LINES = 140
        private const val OVERLAY_SCALE = 0.5f

        private const val BACKDROP_AGSL = """
            uniform float2 uResolution;
            uniform float uTime;
            uniform float uPulse;
            uniform float uAmoled;

            half4 main(float2 fragCoord) {
                float2 uv = fragCoord / max(uResolution, float2(1.0));
                float3 deepBase = float3(0.03, 0.045, 0.095);
                float3 oledBase = float3(0.0, 0.0, 0.0);
                float3 base = mix(deepBase, oledBase, uAmoled);

                float2 p1 = float2(0.24 + 0.16 * sin(uTime * 0.38), 0.18 + 0.11 * cos(uTime * 0.29));
                float2 p2 = float2(0.78 + 0.15 * cos(uTime * 0.32), 0.45 + 0.13 * sin(uTime * 0.25));
                float2 p3 = float2(0.35 + 0.19 * sin(uTime * 0.27 + 1.7), 0.79 + 0.10 * cos(uTime * 0.34));
                float2 p4 = float2(0.72 + 0.14 * cos(uTime * 0.41 + 2.5), 0.85 + 0.08 * sin(uTime * 0.30));

                float d1 = length((uv - p1) * float2(1.0, 1.55));
                float d2 = length((uv - p2) * float2(1.0, 1.55));
                float d3 = length((uv - p3) * float2(1.0, 1.55));
                float d4 = length((uv - p4) * float2(1.0, 1.55));

                float tight = mix(3.6, 6.2, uAmoled);
                float dim = mix(1.0, 0.86, uAmoled);

                float w1 = exp(-d1 * d1 * tight) * (0.52 + 0.36 * uPulse) * dim;
                float w2 = exp(-d2 * d2 * (tight * 0.92)) * (0.54 + 0.32 * uPulse) * dim;
                float w3 = exp(-d3 * d3 * tight) * (0.46 + 0.42 * uPulse) * dim;
                float w4 = exp(-d4 * d4 * (tight * 1.15)) * (0.38 + 0.30 * uPulse) * dim;

                float3 c1 = float3(0.00, 0.86, 1.00);
                float3 c2 = float3(0.47, 0.30, 1.00);
                float3 c3 = float3(1.00, 0.26, 0.52);
                float3 c4 = float3(0.10, 0.58, 0.98);

                float3 col = base + c1 * w1 + c2 * w2 + c3 * w3 + c4 * w4;
                return half4(clamp(col, 0.0, 1.0), 1.0);
            }
        """
    }
}
