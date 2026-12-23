package com.ahmed.qcysealbooster.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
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
    var labelText: String = ""
    var valueSuffix: String = "%"
    var showPlusSign: Boolean = false
    var accentStartColor: Int = Color.parseColor("#00E5FF")
    var accentEndColor: Int = Color.parseColor("#5B7CFF")
    var effectStyle: SliderEffectStyle = SliderEffectStyle.EQ_SHIMMER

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
        textSize = 12.8f * resources.displayMetrics.density
        isFakeBoldText = true
        setShadowLayer(5f, 0f, 1.5f, Color.argb(150, 0, 0, 0))
    }

    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.RIGHT
        textSize = 13.5f * resources.displayMetrics.density
        isFakeBoldText = true
        setShadowLayer(5f, 0f, 1.5f, Color.argb(150, 0, 0, 0))
    }

    private val ticker = ValueAnimator.ofFloat(0f, 1000f).apply {
        duration = 100000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            animTime = it.currentPlayTime / 1000f
            // Smooth spring follow & agitation decay at display refresh rate.
            visualValue += (value - visualValue) * 0.28f
            val targetEnergy = if (isDragging) 1f else 0f
            dragEnergy += (targetEnergy - dragEnergy) * 0.18f
            waveAgitation *= 0.92f
            invalidate()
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
        startColor: Int = accentStartColor,
        endColor: Int = accentEndColor,
        style: SliderEffectStyle = SliderEffectStyle.EQ_SHIMMER
    ) {
        valueFrom = from
        valueTo = to
        stepSize = step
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
        if (!ticker.isStarted) ticker.start()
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
            val tickBucket = ((snapped - valueFrom) / maxOf(stepSize * 5f, 1f)).roundToInt()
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

        // Deep frosted capsule track.
        trackPaint.color = Color.argb((34 + (dragEnergy * 18)).toInt(), 255, 255, 255)
        canvas.drawRect(trackRect, trackPaint)

        val span = (valueTo - valueFrom).coerceAtLeast(0.001f)
        val frac = ((visualValue - valueFrom) / span).coerceIn(0f, 1f)
        val fillRight = (w * frac).coerceAtLeast(if (frac > 0.01f) h * 0.65f else 0f)

        if (fillRight > 0f) {
            fillRect.set(0f, 0f, fillRight, h)
            fillPaint.shader = LinearGradient(
                0f, 0f, fillRight, 0f,
                accentStartColor,
                accentEndColor,
                Shader.TileMode.CLAMP
            )
            fillPaint.alpha = (188 + (dragEnergy * 48)).toInt().coerceAtMost(245)
            canvas.drawRoundRect(fillRect, radius, radius, fillPaint)

            // Draw the per-slider signature Liquid Glass animation clipped inside the fill bar.
            canvas.save()
            canvas.clipRect(0f, 0f, fillRight, h)
            when (effectStyle) {
                SliderEffectStyle.OCEAN_WAVES -> drawOceanWavesEffect(canvas, fillRight, h, frac)
                SliderEffectStyle.BASS_PULSE -> drawBassPulseEffect(canvas, fillRight, h, frac)
                SliderEffectStyle.SOUND_BOOST -> drawSoundBoostEffect(canvas, fillRight, h, frac)
                SliderEffectStyle.SPATIAL_ORBIT -> drawSpatialOrbitEffect(canvas, fillRight, h, frac)
                SliderEffectStyle.EQ_SHIMMER -> drawEqShimmerEffect(canvas, fillRight, h)
            }
            canvas.restore()
        }

        // Droplet lens refraction orb under finger tip when dragging.
        if (dragEnergy > 0.03f) {
            val tipX = fillRight.coerceIn(h * 0.5f, w - h * 0.4f)
            val lensRadius = h * (0.55f + 0.25f * dragEnergy)
            lensPaint.shader = RadialGradient(
                tipX, h * 0.5f, lensRadius,
                intArrayOf(
                    Color.argb((115 * dragEnergy).toInt(), 255, 255, 255),
                    Color.argb((35 * dragEnergy).toInt(), 180, 240, 255),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(tipX, h * 0.5f, lensRadius, lensPaint)
        }

        // Top curved specular glass gloss across entire capsule.
        glossPaint.shader = LinearGradient(
            0f, 0f, 0f, h * 0.52f,
            Color.argb((74 + dragEnergy * 30).toInt(), 255, 255, 255),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h * 0.52f, glossPaint)

        canvas.restore()

        // Specular capsule rim border (glows brighter while sliding).
        rimPaint.color = Color.argb((90 + dragEnergy * 110).toInt(), 255, 255, 255)
        val inset = rimPaint.strokeWidth / 2f
        trackRect.inset(inset, inset)
        canvas.drawRoundRect(trackRect, radius - inset, radius - inset, rimPaint)

        // Foreground label & crisp readout.
        val pad = h * 0.46f
        val textY = (h / 2f) - ((labelPaint.descent() + labelPaint.ascent()) / 2f)
        canvas.drawText(labelText, pad, textY, labelPaint)

        val formatted = if (stepSize >= 1f) {
            val iv = value.roundToInt()
            if (showPlusSign && iv > 0) "+$iv$valueSuffix" else "$iv$valueSuffix"
        } else {
            val sign = if (showPlusSign && value > 0f) "+" else ""
            "$sign${"%.1f".format(value)}$valueSuffix"
        }
        canvas.drawText(formatted, w - pad, textY, valuePaint)
    }

    private fun drawOceanWavesEffect(canvas: Canvas, fillRight: Float, h: Float, frac: Float) {
        val amp = dp(3.5f) + (waveAgitation * dp(3.5f)) + (dragEnergy * dp(2.0f))
        val speed = animTime * (2.6f + waveAgitation * 1.8f)

        // Back translucent deep wave.
        drawLiquidWaveLayer(
            canvas, fillRight, h,
            baseY = h * 0.44f,
            amp = amp * 0.85f,
            freq = 0.026f,
            phase = -speed * 0.8f,
            color = Color.argb(65, 160, 245, 255)
        )
        // Front crisp foamy crest wave.
        drawLiquidWaveLayer(
            canvas, fillRight, h,
            baseY = h * 0.54f,
            amp = amp,
            freq = 0.036f,
            phase = speed,
            color = Color.argb(95, 255, 255, 255)
        )

        // Gentle rising underwater micro-bubbles.
        fxPaint.shader = null
        for (i in 0 until 7) {
            val bxSeed = (i * 0.137f + 0.09f)
            val bx = (bxSeed * fillRight) + sin(animTime * 2f + i) * dp(4f)
            val rise = ((animTime * (0.35f + i * 0.07f) + i * 0.23f) % 1f)
            val by = h - rise * h
            val r = dp(1.3f + (i % 3) * 0.7f) * (0.7f + 0.4f * frac)
            fxPaint.color = Color.argb((120 * (1f - rise)).toInt().coerceIn(0, 255), 210, 252, 255)
            canvas.drawCircle(bx, by, r, fxPaint)
        }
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
        // Concentric seismic shockwaves traveling backward from the tip.
        fxStrokePaint.strokeWidth = dp(1.8f)
        for (i in 0 until 4) {
            val phase = (speed * 0.5f + i * 0.25f) % 1f
            val rx = fillRight - phase * minOf(fillRight * 0.85f, dp(120f))
            val radius = dp(6f) + phase * h * 0.75f
            val alpha = ((1f - phase) * (130 + dragEnergy * 90)).toInt().coerceIn(0, 255)
            fxStrokePaint.color = Color.argb(alpha, 255, 220, 238)
            canvas.drawCircle(rx, cy, radius, fxStrokePaint)
        }
        // Subtle low-frequency sub-harmonic center ribbon.
        wavePath.reset()
        var x = 0f
        val subAmp = dp(2.2f) + frac * dp(3.2f) + waveAgitation * dp(2.5f)
        while (x <= fillRight) {
            val y = cy + sin(x * 0.05f - animTime * 6f) * subAmp * sin(animTime * 4f)
            if (x == 0f) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
            x += 8f
        }
        fxStrokePaint.strokeWidth = dp(1.6f)
        fxStrokePaint.color = Color.argb(120, 255, 255, 255)
        canvas.drawPath(wavePath, fxStrokePaint)
    }

    private fun drawSoundBoostEffect(canvas: Canvas, fillRight: Float, h: Float, frac: Float) {
        // Traveling sonic plasma gleam + vertical reactive spectrum bars.
        val sweepX = ((animTime * 0.65f) % 1.4f - 0.2f) * fillRight
        fxPaint.shader = LinearGradient(
            sweepX - dp(40f), 0f, sweepX + dp(40f), 0f,
            intArrayOf(Color.TRANSPARENT, Color.argb(115, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, fillRight, h, fxPaint)

        // Subtle reactive EQ bars inside the pill fill.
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
        // Twin intertwined sinusoidal binaural 3D ribbons orbiting around each other.
        for (strand in 0..1) {
            wavePath.reset()
            var x = 0f
            val phaseOffset = strand * PI.toFloat()
            val amp = dp(4.5f) + frac * dp(3.5f) + waveAgitation * dp(2.0f)
            while (x <= fillRight) {
                val y = cy + sin(x * 0.032f + animTime * 3.4f + phaseOffset) * amp
                if (x == 0f) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                x += 8f
            }
            fxStrokePaint.color = if (strand == 0) {
                Color.argb(120, 180, 252, 255)
            } else {
                Color.argb(95, 255, 255, 255)
            }
            canvas.drawPath(wavePath, fxStrokePaint)
        }
        // Orbiting spatial dot.
        val orbFrac = 0.5f + 0.42f * cos(animTime * 2.2f)
        val orbX = fillRight * orbFrac
        val orbY = cy + sin(animTime * 4.4f) * (h * 0.22f)
        fxPaint.shader = null
        fxPaint.color = Color.argb(180, 220, 252, 255)
        canvas.drawCircle(orbX, orbY, dp(2.8f), fxPaint)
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
}
