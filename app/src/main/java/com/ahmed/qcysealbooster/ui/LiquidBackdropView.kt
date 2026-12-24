package com.ahmed.qcysealbooster.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

/**
 * Vivid high-contrast AMOLED + Live Album Art stage built to feed [com.example.liquidglass.LiquidGlassView]
 * with rich high-frequency details (album art, crisp geometric acoustic meshes, orbital rings,
 * and drifting luminous droplets) so every glass card, button, chip, and slider refracts visibly.
 */
class LiquidBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var timeSec: Float = 0f
    private var energyPulse: Float = 0.25f
    private var amoledFlag: Float = 1.0f
    private var lowPowerMode: Boolean = false
    private var albumArtBitmap: Bitmap? = null

    private var agslShader: RuntimeShader? = null
    private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val artScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * resources.displayMetrics.density
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.0f * resources.displayMetrics.density
    }
    private val srcRect = Rect()
    private val dstRect = Rect()

    private val animator = ValueAnimator.ofFloat(0f, 1000f).apply {
        duration = 100000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            timeSec = it.currentPlayTime / 1000f
            invalidate()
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
                animator.cancel()
            } else if (isAttachedToWindow && !animator.isStarted) {
                animator.start()
            }
            invalidate()
        }
    }

    fun setAlbumArt(bitmap: Bitmap?) {
        if (albumArtBitmap !== bitmap) {
            albumArtBitmap = bitmap
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!lowPowerMode && !animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (lowPowerMode) {
            canvas.drawColor(if (amoledFlag > 0.5f) Color.BLACK else Color.parseColor("#060913"))
            val art = albumArtBitmap
            if (art != null && !art.isRecycled) {
                drawCenterCropArt(canvas, art, w.toInt(), h.toInt())
            }
            return
        }

        val shader = agslShader
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null) {
            shader.setFloatUniform("uResolution", w, h)
            shader.setFloatUniform("uTime", timeSec)
            shader.setFloatUniform("uPulse", energyPulse)
            shader.setFloatUniform("uAmoled", amoledFlag)
            shaderPaint.shader = shader
            canvas.drawRect(0f, 0f, w, h, shaderPaint)
        } else {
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
        }

        // If background song has Album Art, blend it dynamically so LiquidGlassView refracts it!
        val art = albumArtBitmap
        if (art != null && !art.isRecycled) {
            drawCenterCropArt(canvas, art, w.toInt(), h.toInt())
        }

        // Vivid geometric wave grid + luminous rings + starfield droplets for crystal refraction.
        drawRefractionDetailLayer(canvas, w, h)
    }

    private fun drawCenterCropArt(canvas: Canvas, art: Bitmap, w: Int, h: Int) {
        val bw = art.width.toFloat().coerceAtLeast(1f)
        val bh = art.height.toFloat().coerceAtLeast(1f)
        val scale = maxOf(w / bw, h / bh)
        val sw = (w / scale).toInt().coerceAtLeast(1)
        val sh = (h / scale).toInt().coerceAtLeast(1)
        val sx = ((bw - sw) / 2f).toInt().coerceAtLeast(0)
        val sy = ((bh - sh) / 2f).toInt().coerceAtLeast(0)
        srcRect.set(sx, sy, (sx + sw).coerceAtMost(art.width), (sy + sh).coerceAtMost(art.height))
        dstRect.set(0, 0, w, h)
        artPaint.alpha = if (amoledFlag > 0.5f) 140 else 195
        canvas.drawBitmap(art, srcRect, dstRect, artPaint)
        artScrimPaint.color = if (amoledFlag > 0.5f) Color.argb(145, 0, 0, 0) else Color.argb(90, 4, 8, 18)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), artScrimPaint)
    }

    private fun drawRefractionDetailLayer(canvas: Canvas, w: Float, h: Float) {
        val density = resources.displayMetrics.density
        // Subtle crisp perspective wave grid behind glass so SDF edge compression pops visibly.
        gridPaint.color = Color.argb(if (amoledFlag > 0.5f) 34 else 42, 110, 225, 255)
        val spacing = 54f * density
        var y = (timeSec * 14f * density) % spacing
        while (y < h) {
            canvas.drawLine(0f, y, w, y, gridPaint)
            y += spacing
        }
        var x = 0f
        while (x < w) {
            canvas.drawLine(x, 0f, x, h, gridPaint)
            x += spacing
        }

        // Luminous orbital rings.
        val cx1 = w * (0.26f + 0.10f * sin(timeSec * 0.34f))
        val cy1 = h * (0.26f + 0.08f * cos(timeSec * 0.27f))
        ringPaint.color = Color.argb(110, 0, 229, 255)
        canvas.drawCircle(cx1, cy1, w * 0.38f, ringPaint)
        ringPaint.color = Color.argb(85, 130, 88, 255)
        canvas.drawCircle(cx1, cy1, w * 0.56f, ringPaint)

        val cx2 = w * (0.76f + 0.10f * cos(timeSec * 0.29f))
        val cy2 = h * (0.66f + 0.08f * sin(timeSec * 0.31f))
        ringPaint.color = Color.argb(95, 255, 77, 141)
        canvas.drawCircle(cx2, cy2, w * 0.44f, ringPaint)

        // Drifting bioluminescent particles.
        for (i in 0 until 40) {
            val sx = ((i * 0.6180339f) % 1f) * w + sin(timeSec * 0.6f + i) * 18f * density
            val sy = (((i * 0.381966f + timeSec * 0.022f) % 1f)) * h
            val r = (1.6f + (i % 4) * 0.9f) * density
            val alpha = (135 + (100 * (0.5f + 0.5f * sin(timeSec * 1.6f + i)))).toInt()
            detailPaint.color = when (i % 3) {
                0 -> Color.argb(alpha, 100, 244, 255)
                1 -> Color.argb(alpha, 185, 155, 255)
                else -> Color.argb(alpha, 255, 140, 195)
            }
            canvas.drawCircle(sx, sy, r, detailPaint)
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
