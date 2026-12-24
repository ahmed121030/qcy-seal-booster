package com.ahmed.qcysealbooster.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Distinct per-slider Liquid Glass internal animations.
 */
enum class SliderEffectStyle {
    SOUND_BOOST,  // Reactive sonic waveform & glowing plasma gleam
    OCEAN_WAVES,  // Layered sloshing underwater waves + rising bubbles
    BASS_PULSE,   // Seismic concentric sub-bass ripples & heartbeat throb
    SPATIAL_ORBIT,// Binaural 3D orbiting phase arcs
    SPEED_TIME,   // Slowed/fast chronos warp ticks & flowing ribbon
    REVERB_ECHO,  // Expanding hall/ocean echo rings
    EQ_SHIMMER    // Clean glass liquid sheen
}

/**
 * Animated iOS Liquid Glass capsule slider with distinct physics-driven effects per control,
 * smooth drag spring surge, droplet lens highlight, and subtle haptic feedback.
 */
class LiquidPillSlider @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var valueFrom: Float = 0f
    var valueTo: Float = 100f
    var stepSize: Float = 1f
    var decimalPlaces: Int = 0
    var labelText: String = ""
    var valueSuffix: String = "%"
    var showPlusSign: Boolean = false
    var accentStartColor: Int = Color.parseColor("#00E5FF")
    var accentEndColor: Int = Color.parseColor("#5B7CFF")
    var effectStyle: SliderEffectStyle = SliderEffectStyle.EQ_SHIMMER
    var lowPowerMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (value) {
                    visualValue = this.value
                }
                syncTickerState()
                invalidate()
            }
        }
    var isViewportVisible: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                syncTickerState()
                if (value) invalidate()
            }
        }
    private var windowPaused: Boolean = false

    private val waveComputing = AtomicBoolean(false)
    private val frontWaveSlot = AtomicInteger(0)
    private val wavePrimaryBufs = arrayOf(FloatArray(MAX_WAVE_POINTS), FloatArray(MAX_WAVE_POINTS))
    private val waveSecondaryBufs = arrayOf(FloatArray(MAX_WAVE_POINTS), FloatArray(MAX_WAVE_POINTS))
    private val wavePointCounts = IntArray(2)
    private var waveStepPx = 10f
    @Volatile private var waveCacheReady = false

    var value: Float = 50f
        set(v) {
            val snapped = snapValue(v)
            if (field != snapped) {
                field = snapped
                if (!isDragging) {
                    visualValue = snapped
                }
                invalidate()
            }
        }

    var onValueChangedListener: ((value: Float, fromUser: Boolean) -> Unit)? = null

    private var visualValue: Float = 50f
    private var animTime: Float = 0f
    private var dragEnergy: Float = 0f
    private var waveAgitation: Float = 0f
    private var lastTouchX: Float = 0f
    private var lastHapticStep: Int = Int.MIN_VALUE
    private var isDragging = false

    private val trackRect = RectF()
    private val fillRect = RectF()
    private val clipPath = Path()
    private val wavePath = Path()
    private val fillMatrix = Matrix()
    private val lensMatrix = Matrix()
    private var cachedFillShader: LinearGradient? = null
    private var cachedStartColor = 0
    private var cachedEndColor = 0
    private val cachedLensShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(Color.argb(145, 255, 255, 255), Color.argb(50, 180, 240, 255), Color.TRANSPARENT),
        floatArrayOf(0f, 0.45f, 1f),
        Shader.TileMode.CLAMP
    )
    private var cachedGlossShader: LinearGradient? = null
    private var cachedGlossH = -1f

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(38, 255, 255, 255)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fxStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.15f * resources.displayMetrics.density
    }
    private val lensPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12.6f * resources.displayMetrics.density
        isFakeBoldText = true
        setShadowLayer(5f, 0f, 1.5f, Color.argb(165, 0, 0, 0))
    }

    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.RIGHT
        textSize = 13.4f * resources.displayMetrics.density
        isFakeBoldText = true
        setShadowLayer(5f, 0f, 1.5f, Color.argb(165, 0, 0, 0))
    }

    private val ticker = ValueAnimator.ofFloat(0f, 1000f).apply {
        duration = 100000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            if (lowPowerMode || windowPaused || !isViewportVisible) return@addUpdateListener
            animTime = it.currentPlayTime / 1000f
            visualValue += (value - visualValue) * 0.28f
            val targetEnergy = if (isDragging) 1f else 0f
            dragEnergy += (targetEnergy - dragEnergy) * 0.18f
            waveAgitation *= 0.92f
            dispatchWorkerWaveIfNeeded()
            invalidate()
        }
    }

    private fun syncTickerState() {
        val shouldRun = !lowPowerMode && !windowPaused && isViewportVisible && isAttachedToWindow
        if (shouldRun) {
            if (!ticker.isStarted) ticker.start()
        } else {
            if (ticker.isStarted) ticker.cancel()
        }
    }

    fun setWindowPaused(paused: Boolean) {
        windowPaused = paused
        syncTickerState()
    }

    private fun dispatchWorkerWaveIfNeeded() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (effectStyle != SliderEffectStyle.OCEAN_WAVES &&
            effectStyle != SliderEffectStyle.BASS_PULSE &&
            effectStyle != SliderEffectStyle.SPATIAL_ORBIT
        ) return

        val span = (valueTo - valueFrom).coerceAtLeast(0.001f)
        val frac = ((visualValue - valueFrom) / span).coerceIn(0f, 1f)
        val fillRight = (w * frac).coerceAtLeast(if (frac > 0.01f) h * 0.65f else 0f)
        if (fillRight <= 1f) return

        val step = if (effectStyle == SliderEffectStyle.OCEAN_WAVES) 10f else 8f
        val count = ((fillRight / step).toInt() + 2).coerceIn(2, MAX_WAVE_POINTS)
        val snapStyle = effectStyle
        val snapTime = animTime
        val snapAgit = waveAgitation
        val snapDrag = dragEnergy

        ParallelGlassCoordinator.submitIfIdle(waveComputing) {
            val writeSlot = frontWaveSlot.get() xor 1
            val primary = wavePrimaryBufs[writeSlot]
            val secondary = waveSecondaryBufs[writeSlot]
            when (snapStyle) {
                SliderEffectStyle.OCEAN_WAVES -> {
                    val amp = dp(3.5f) + (snapAgit * dp(3.5f)) + (snapDrag * dp(2.0f))
                    val speed = snapTime * (2.6f + snapAgit * 1.8f)
                    ParallelGlassCoordinator.computeSineWaveY(count, step, h * 0.44f, amp * 0.85f, 0.026f, -speed * 0.8f, primary)
                    ParallelGlassCoordinator.computeSineWaveY(count, step, h * 0.54f, amp, 0.036f, speed, secondary)
                }
                SliderEffectStyle.BASS_PULSE -> {
                    val cy = h * 0.5f
                    val subAmp = (dp(2.2f) + frac * dp(3.2f) + snapAgit * dp(2.5f)) * sin(snapTime * 4f)
                    ParallelGlassCoordinator.computeSineWaveY(count, step, cy, subAmp, 0.05f, -snapTime * 6f, primary)
                }
                SliderEffectStyle.SPATIAL_ORBIT -> {
                    val cy = h * 0.5f
                    val amp = dp(4.5f) + frac * dp(3.5f) + snapAgit * dp(2.0f)
                    ParallelGlassCoordinator.computeSineWaveY(count, step, cy, amp, 0.032f, snapTime * 3.4f, primary)
                    ParallelGlassCoordinator.computeSineWaveY(count, step, cy, amp, 0.032f, snapTime * 3.4f + PI.toFloat(), secondary)
                }
                else -> Unit
            }
            waveStepPx = step
            wavePointCounts[writeSlot] = count
            frontWaveSlot.set(writeSlot)
            waveCacheReady = true
        }
    }

    fun configure(
        from: Float,
        to: Float,
        step: Float,
        initial: Float,
        label: String,
        suffix: String,
        plusSign: Boolean = false,
        decimals: Int = if (step < 1f) 1 else 0,
        startColor: Int = accentStartColor,
        endColor: Int = accentEndColor,
        style: SliderEffectStyle = SliderEffectStyle.EQ_SHIMMER
    ) {
        valueFrom = from
        valueTo = to
        stepSize = step
        decimalPlaces = decimals
        labelText = label
        valueSuffix = suffix
        showPlusSign = plusSign
        accentStartColor = startColor
        accentEndColor = endColor
        effectStyle = style
        value = initial
        visualValue = value
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncTickerState()
    }

    override fun onDetachedFromWindow() {
        ticker.cancel()
        super.onDetachedFromWindow()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isDragging = true
                lastTouchX = event.x
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromTouchX(event.x)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging) {
                    val delta = abs(event.x - lastTouchX)
                    waveAgitation = (waveAgitation + delta * 0.045f).coerceAtMost(2.5f)
                    lastTouchX = event.x
                    updateFromTouchX(event.x)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouchX(x: Float) {
        val w = width.toFloat().coerceAtLeast(1f)
        val frac = (x / w).coerceIn(0f, 1f)
        val raw = valueFrom + frac * (valueTo - valueFrom)
        val snapped = snapValue(raw)
        if (snapped != value) {
            value = snapped
            val tickStep = maxOf((valueTo - valueFrom) / 20f, stepSize)
            val tickBucket = ((snapped - valueFrom) / tickStep).roundToInt()
            if (tickBucket != lastHapticStep) {
                lastHapticStep = tickBucket
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            onValueChangedListener?.invoke(snapped, true)
        }
    }

    private fun snapValue(raw: Float): Float {
        val clamped = raw.coerceIn(valueFrom, valueTo)
        if (stepSize <= 0f) return clamped
        val steps = ((clamped - valueFrom) / stepSize).roundToInt()
        return (valueFrom + steps * stepSize).coerceIn(valueFrom, valueTo)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val radius = h / 2f
        trackRect.set(0f, 0f, w, h)

        clipPath.reset()
        clipPath.addRoundRect(trackRect, radius, radius, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipPath)

        // Transparent frosted glass base (when nested inside a real LiquidGlassView lens).
        trackPaint.color = if (lowPowerMode) {
            Color.argb(42, 16, 20, 32)
        } else {
            Color.argb((14 + (dragEnergy * 18)).toInt(), 255, 255, 255)
        }
        canvas.drawRect(trackRect, trackPaint)

        val span = (valueTo - valueFrom).coerceAtLeast(0.001f)
        val frac = ((visualValue - valueFrom) / span).coerceIn(0f, 1f)
        val fillRight = (w * frac).coerceAtLeast(if (frac > 0.01f) h * 0.65f else 0f)

        if (fillRight > 0f) {
            fillRect.set(0f, 0f, fillRight, h)
            if (cachedFillShader == null || cachedStartColor != accentStartColor || cachedEndColor != accentEndColor) {
                cachedStartColor = accentStartColor
                cachedEndColor = accentEndColor
                cachedFillShader = LinearGradient(
                    0f, 0f, 1f, 0f,
                    accentStartColor,
                    accentEndColor,
                    Shader.TileMode.CLAMP
                )
            }
            fillMatrix.setScale(fillRight.coerceAtLeast(1f), 1f)
            cachedFillShader?.setLocalMatrix(fillMatrix)
            fillPaint.shader = cachedFillShader
            fillPaint.alpha = (188 + (dragEnergy * 48)).toInt().coerceAtMost(245)
            canvas.drawRoundRect(fillRect, radius, radius, fillPaint)

            if (!lowPowerMode) {
                canvas.save()
                canvas.clipRect(0f, 0f, fillRight, h)
                when (effectStyle) {
                    SliderEffectStyle.OCEAN_WAVES -> drawOceanWavesEffect(canvas, fillRight, h, frac)
                    SliderEffectStyle.BASS_PULSE -> drawBassPulseEffect(canvas, fillRight, h, frac)
                    SliderEffectStyle.SOUND_BOOST -> drawSoundBoostEffect(canvas, fillRight, h, frac)
                    SliderEffectStyle.SPATIAL_ORBIT -> drawSpatialOrbitEffect(canvas, fillRight, h, frac)
                    SliderEffectStyle.SPEED_TIME -> drawSpeedTimeEffect(canvas, fillRight, h, frac)
                    SliderEffectStyle.REVERB_ECHO -> drawReverbEchoEffect(canvas, fillRight, h, frac)
                    SliderEffectStyle.EQ_SHIMMER -> drawEqShimmerEffect(canvas, fillRight, h)
                }
                canvas.restore()
            }
        }

        if (dragEnergy > 0.03f) {
            val tipX = fillRight.coerceIn(h * 0.5f, w - h * 0.4f)
            val lensRadius = h * (0.55f + 0.25f * dragEnergy)
            lensMatrix.setScale(lensRadius, lensRadius)
            lensMatrix.postTranslate(tipX, h * 0.5f)
            cachedLensShader.setLocalMatrix(lensMatrix)
            lensPaint.shader = cachedLensShader
            lensPaint.alpha = (dragEnergy * 255).toInt().coerceIn(0, 255)
            canvas.drawCircle(tipX, h * 0.5f, lensRadius, lensPaint)
        }

        if (cachedGlossShader == null || cachedGlossH != h) {
            cachedGlossH = h
            cachedGlossShader = LinearGradient(
                0f, 0f, 0f, h * 0.52f,
                Color.argb(255, 255, 255, 255),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
        }
        glossPaint.shader = cachedGlossShader
        glossPaint.alpha = (74 + dragEnergy * 30).toInt().coerceIn(0, 255)
        canvas.drawRect(0f, 0f, w, h * 0.52f, glossPaint)

        canvas.restore()

        rimPaint.color = Color.argb((95 + dragEnergy * 115).toInt(), 255, 255, 255)
        val inset = rimPaint.strokeWidth / 2f
        trackRect.inset(inset, inset)
        canvas.drawRoundRect(trackRect, radius - inset, radius - inset, rimPaint)

        val pad = h * 0.46f
        val textY = (h / 2f) - ((labelPaint.descent() + labelPaint.ascent()) / 2f)
        canvas.drawText(labelText, pad, textY, labelPaint)

        val formatted = when {
            decimalPlaces <= 0 -> {
                val iv = value.roundToInt()
                if (showPlusSign && iv > 0) "+$iv$valueSuffix" else "$iv$valueSuffix"
            }
            else -> {
                val sign = if (showPlusSign && value > 0f) "+" else ""
                "$sign${"%.${decimalPlaces}f".format(value)}$valueSuffix"
            }
        }
        canvas.drawText(formatted, w - pad, textY, valuePaint)
    }

    private fun drawOceanWavesEffect(canvas: Canvas, fillRight: Float, h: Float, frac: Float) {
        val amp = dp(3.5f) + (waveAgitation * dp(3.5f)) + (dragEnergy * dp(2.0f))
        val speed = animTime * (2.6f + waveAgitation * 1.8f)

        val slot = frontWaveSlot.get()
        val cachedCount = wavePointCounts[slot]
        if (waveCacheReady && cachedCount >= 2 && waveStepPx == 10f) {
            drawPrecomputedWaveLayer(canvas, h, wavePrimaryBufs[slot], cachedCount, 10f, Color.argb(65, 160, 245, 255))
            drawPrecomputedWaveLayer(canvas, h, waveSecondaryBufs[slot], cachedCount, 10f, Color.argb(95, 255, 255, 255))
        } else {
            drawLiquidWaveLayer(
                canvas, fillRight, h, h * 0.44f, amp * 0.85f, 0.026f, -speed * 0.8f,
                Color.argb(65, 160, 245, 255)
            )
            drawLiquidWaveLayer(
                canvas, fillRight, h, h * 0.54f, amp, 0.036f, speed,
                Color.argb(95, 255, 255, 255)
            )
        }

        fxPaint.shader = null
        for (i in 0 until 7) {
            val bxSeed = (i * 0.137f + 0.09f)
            val bx = (bxSeed * fillRight) + sin(animTime * 2f + i) * dp(4f)
            val rise = ((animTime * (0.35f + i * 0.07f) + i * 0.23f) % 1f)
            val by = h - rise * h
            val r = dp(1.3f + (i % 3) * 0.7f) * (0.7f + 0.4f * frac)
            fxPaint.color = Color.argb((125 * (1f - rise)).toInt().coerceIn(0, 255), 210, 252, 255)
            canvas.drawCircle(bx, by, r, fxPaint)
        }
    }

    private fun drawPrecomputedWaveLayer(
        canvas: Canvas,
        h: Float,
        ys: FloatArray,
        count: Int,
        step: Float,
        color: Int
    ) {
        wavePath.reset()
        wavePath.moveTo(0f, h)
        for (i in 0 until count) {
            wavePath.lineTo(i * step, ys[i])
        }
        wavePath.lineTo((count - 1) * step, h)
        wavePath.close()
        fxPaint.shader = null
        fxPaint.color = color
        canvas.drawPath(wavePath, fxPaint)
    }

    private fun drawLiquidWaveLayer(
        canvas: Canvas,
        fillRight: Float,
        h: Float,
        baseY: Float,
        amp: Float,
        freq: Float,
        phase: Float,
        color: Int
    ) {
        wavePath.reset()
        wavePath.moveTo(0f, h)
        var x = 0f
        val step = 10f
        while (x <= fillRight + step) {
            val y = baseY + sin(x * freq + phase) * amp
            wavePath.lineTo(x, y)
            x += step
        }
        wavePath.lineTo(fillRight + step, h)
        wavePath.close()
        fxPaint.shader = null
        fxPaint.color = color
        canvas.drawPath(wavePath, fxPaint)
    }

    private fun drawBassPulseEffect(canvas: Canvas, fillRight: Float, h: Float, frac: Float) {
        val cy = h * 0.5f
        val speed = animTime * (2.4f + frac * 1.4f + waveAgitation)
        fxStrokePaint.strokeWidth = dp(1.8f)
        for (i in 0 until 4) {
            val phase = (speed * 0.5f + i * 0.25f) % 1f
            val rx = fillRight - phase * minOf(fillRight * 0.85f, dp(120f))
            val radius = dp(6f) + phase * h * 0.75f
            val alpha = ((1f - phase) * (135 + dragEnergy * 90)).toInt().coerceIn(0, 255)
            fxStrokePaint.color = Color.argb(alpha, 255, 220, 238)
            canvas.drawCircle(rx, cy, radius, fxStrokePaint)
        }
        wavePath.reset()
        val slot = frontWaveSlot.get()
        val cachedCount = wavePointCounts[slot]
        if (waveCacheReady && cachedCount >= 2 && waveStepPx == 8f) {
            val ys = wavePrimaryBufs[slot]
            for (i in 0 until cachedCount) {
                val x = i * 8f
                if (x > fillRight) break
                if (i == 0) wavePath.moveTo(x, ys[i]) else wavePath.lineTo(x, ys[i])
            }
        } else {
            var x = 0f
            val subAmp = dp(2.2f) + frac * dp(3.2f) + waveAgitation * dp(2.5f)
            while (x <= fillRight) {
                val y = cy + sin(x * 0.05f - animTime * 6f) * subAmp * sin(animTime * 4f)
                if (x == 0f) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                x += 8f
            }
        }
        fxStrokePaint.strokeWidth = dp(1.6f)
        fxStrokePaint.color = Color.argb(120, 255, 255, 255)
        canvas.drawPath(wavePath, fxStrokePaint)
    }

    private fun drawSoundBoostEffect(canvas: Canvas, fillRight: Float, h: Float, frac: Float) {
        val sweepX = ((animTime * 0.65f) % 1.4f - 0.2f) * fillRight
        fxPaint.shader = LinearGradient(
            sweepX - dp(40f), 0f, sweepX + dp(40f), 0f,
            intArrayOf(Color.TRANSPARENT, Color.argb(115, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, fillRight, h, fxPaint)

        fxPaint.shader = null
        val barStep = dp(9f)
        val barWidth = dp(3f)
        var bx = dp(14f)
        var idx = 0
        while (bx < fillRight - dp(8f)) {
            val wave = 0.35f + 0.65f * abs(sin(animTime * (4.2f + frac * 3f) + idx * 0.65f))
            val barH = (h * 0.42f) * wave * (0.45f + 0.55f * frac + waveAgitation * 0.25f)
            fxPaint.color = Color.argb((65 + (dragEnergy * 65)).toInt(), 255, 255, 255)
            val top = (h - barH) / 2f
            canvas.drawRoundRect(bx, top, bx + barWidth, top + barH, barWidth / 2f, barWidth / 2f, fxPaint)
            bx += barStep
            idx++
        }
    }

    private fun drawSpatialOrbitEffect(canvas: Canvas, fillRight: Float, h: Float, frac: Float) {
        val cy = h * 0.5f
        fxStrokePaint.strokeWidth = dp(1.5f)
        val slot = frontWaveSlot.get()
        val cachedCount = wavePointCounts[slot]
        val canUseCached = waveCacheReady && cachedCount >= 2 && waveStepPx == 8f
        for (strand in 0..1) {
            wavePath.reset()
            if (canUseCached) {
                val ys = if (strand == 0) wavePrimaryBufs[slot] else waveSecondaryBufs[slot]
                for (i in 0 until cachedCount) {
                    val x = i * 8f
                    if (x > fillRight) break
                    if (i == 0) wavePath.moveTo(x, ys[i]) else wavePath.lineTo(x, ys[i])
                }
            } else {
                var x = 0f
                val phaseOffset = strand * PI.toFloat()
                val amp = dp(4.5f) + frac * dp(3.5f) + waveAgitation * dp(2.0f)
                while (x <= fillRight) {
                    val y = cy + sin(x * 0.032f + animTime * 3.4f + phaseOffset) * amp
                    if (x == 0f) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                    x += 8f
                }
            }
            fxStrokePaint.color = if (strand == 0) {
                Color.argb(120, 180, 252, 255)
            } else {
                Color.argb(95, 255, 255, 255)
            }
            canvas.drawPath(wavePath, fxStrokePaint)
        }
        val orbFrac = 0.5f + 0.42f * cos(animTime * 2.2f)
        val orbX = fillRight * orbFrac
        val orbY = cy + sin(animTime * 4.4f) * (h * 0.22f)
        fxPaint.shader = null
        fxPaint.color = Color.argb(180, 220, 252, 255)
        canvas.drawCircle(orbX, orbY, dp(2.8f), fxPaint)
    }

    private fun drawSpeedTimeEffect(canvas: Canvas, fillRight: Float, h: Float, frac: Float) {
        // Flowing time chevrons moving faster as playback speed rises from 0.25x to 5.0x.
        val speedRate = 0.4f + frac * 4.2f + waveAgitation
        val spacing = dp(22f)
        val offset = (animTime * speedRate * dp(18f)) % spacing
        fxStrokePaint.strokeWidth = dp(1.6f)
        var x = offset - spacing
        while (x < fillRight) {
            fxStrokePaint.color = Color.argb((85 + dragEnergy * 75).toInt(), 215, 255, 240)
            val cy = h * 0.5f
            val dx = dp(5f)
            val dy = dp(6f)
            canvas.drawLine(x, cy - dy, x + dx, cy, fxStrokePaint)
            canvas.drawLine(x + dx, cy, x, cy + dy, fxStrokePaint)
            x += spacing
        }
    }

    private fun drawReverbEchoEffect(canvas: Canvas, fillRight: Float, h: Float, frac: Float) {
        // Trailing expanding acoustic hall ripples drifting slowly across the capsule.
        val cy = h * 0.5f
        fxStrokePaint.strokeWidth = dp(1.4f)
        for (i in 0 until 5) {
            val t = (animTime * (0.45f + waveAgitation * 0.3f) + i * 0.2f) % 1f
            val cx = fillRight * (0.25f + 0.65f * ((i * 0.23f) % 1f))
            val r = dp(4f) + t * h * (0.45f + 0.45f * frac)
            val alpha = ((1f - t) * (110 + frac * 70)).toInt().coerceIn(0, 255)
            fxStrokePaint.color = Color.argb(alpha, 200, 225, 255)
            canvas.drawCircle(cx, cy, r, fxStrokePaint)
        }
    }

    private fun drawEqShimmerEffect(canvas: Canvas, fillRight: Float, h: Float) {
        val phase = ((animTime * 0.45f) % 1.5f - 0.25f) * fillRight
        fxPaint.shader = LinearGradient(
            phase - dp(28f), 0f, phase + dp(28f), 0f,
            intArrayOf(Color.TRANSPARENT, Color.argb((60 + dragEnergy * 65).toInt(), 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, fillRight, h, fxPaint)
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    companion object {
        private const val MAX_WAVE_POINTS = 192
    }
}
