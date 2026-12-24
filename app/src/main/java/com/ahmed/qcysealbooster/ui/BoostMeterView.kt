package com.ahmed.qcysealbooster.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Luxury AMOLED Liquid Glass Reactor Dial supporting up to 500% boost with orbiting
 * reactive spectrum bars, glass specular sheen, and smooth spring value interpolation.
 */
class BoostMeterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var targetBoostPercent: Int = 240
    private var animatedBoost: Float = 240f
    private var bassPercent: Int = 65
    private var oceanDepthPercent: Int = 75
    private var immersionPercent: Int = 65
    private var active: Boolean = false
    private var lowPowerMode: Boolean = false
    private var timeSec: Float = 0f

    private val arcRect = RectF()
    private var cachedShaderRadius = -1f

    private val glassOrbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.6f)
    }
    private val spectrumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(2.4f)
    }

    private val bgRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(11f)
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(42, 255, 255, 255)
    }

    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(11f)
        strokeCap = Paint.Cap.ROUND
    }

    private val pulseRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
    }

    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Color.WHITE
        textSize = sp(35f)
        isFakeBoldText = true
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = sp(11f)
        letterSpacing = 0.08f
        isFakeBoldText = true
    }

    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = sp(10.5f)
        isFakeBoldText = true
    }

    private val ticker = ValueAnimator.ofFloat(0f, 1000f).apply {
        duration = 100000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            timeSec = it.currentPlayTime / 1000f
            animatedBoost += (targetBoostPercent - animatedBoost) * 0.22f
            if (active || abs(targetBoostPercent - animatedBoost) > 0.2f) {
                invalidate()
            }
        }
    }

    fun setMeterState(
        boostPercent: Int,
        bassPercent: Int,
        oceanDepthPercent: Int,
        immersionPercent: Int,
        active: Boolean,
        lowPower: Boolean = false
    ) {
        this.targetBoostPercent = boostPercent.coerceIn(100, 1000)
        this.bassPercent = bassPercent.coerceIn(0, 100)
        this.oceanDepthPercent = oceanDepthPercent.coerceIn(0, 100)
        this.immersionPercent = immersionPercent.coerceIn(0, 100)
        this.active = active
        this.lowPowerMode = lowPower
        if (lowPower) {
            animatedBoost = targetBoostPercent.toFloat()
            ticker.cancel()
        } else if (isAttachedToWindow && !ticker.isStarted) {
            ticker.start()
        }
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!lowPowerMode && !ticker.isStarted) ticker.start()
    }

    override fun onDetachedFromWindow() {
        ticker.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = (min(width, height) / 2f) - dp(24f)
        if (radius <= 0f) return

        val innerOrbRadius = radius - dp(12f)
        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)

        if (cachedShaderRadius != radius) {
            cachedShaderRadius = radius
            progressPaint.shader = SweepGradient(
                cx,
                cy,
                intArrayOf(
                    Color.parseColor("#00E5FF"),
                    Color.parseColor("#6D4AFF"),
                    Color.parseColor("#FF3B7F"),
                    Color.parseColor("#FF9E40"),
                    Color.parseColor("#00E5FF")
                ),
                floatArrayOf(0f, 0.28f, 0.56f, 0.78f, 1f)
            )
            glassOrbPaint.shader = RadialGradient(
                cx - innerOrbRadius * 0.26f,
                cy - innerOrbRadius * 0.36f,
                innerOrbRadius * 1.4f,
                intArrayOf(
                    Color.argb(58, 255, 255, 255),
                    Color.argb(24, 110, 185, 255),
                    Color.argb(210, 2, 4, 10)
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            glassRimPaint.shader = LinearGradient(
                cx - innerOrbRadius, cy - innerOrbRadius,
                cx + innerOrbRadius, cy + innerOrbRadius,
                intArrayOf(
                    Color.argb(185, 255, 255, 255),
                    Color.argb(35, 255, 255, 255),
                    Color.argb(130, 0, 229, 255)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        // Orbiting liquid spectrum ticks around the outer dial ring (100%..1000%).
        val tickCount = 28
        val boostFactor = ((animatedBoost - 100f) / 900f).coerceIn(0f, 1f)
        if (!lowPowerMode) {
            for (i in 0 until tickCount) {
                val angleDeg = -225f + (i.toFloat() / (tickCount - 1)) * 270f
                val rad = Math.toRadians(angleDeg.toDouble())
                val wave = if (active) {
                    0.35f + 0.65f * abs(sin(timeSec * 3.8f + i * 0.45f))
                } else {
                    0.2f
                }
                val barLen = dp(3f) + wave * dp(11f) * (0.35f + 0.65f * boostFactor)
                val rStart = radius + dp(9f)
                val rEnd = rStart + barLen
                val x1 = cx + cos(rad).toFloat() * rStart
                val y1 = cy + sin(rad).toFloat() * rStart
                val x2 = cx + cos(rad).toFloat() * rEnd
                val y2 = cy + sin(rad).toFloat() * rEnd

                val lit = (i.toFloat() / (tickCount - 1)) <= boostFactor
                spectrumPaint.color = when {
                    !active -> Color.argb(40, 180, 210, 240)
                    lit && animatedBoost > 600f -> Color.argb(200, 255, 110, 165)
                    lit -> Color.argb(190, 0, 229, 255)
                    else -> Color.argb(48, 255, 255, 255)
                }
                canvas.drawLine(x1, y1, x2, y2, spectrumPaint)
            }
        }

        // Breathing outer halo when active.
        if (active) {
            val pulse = 0.5f + 0.5f * sin(timeSec * 3.2f)
            val extra = dp(4f) + pulse * dp(4.5f) * (0.4f + 0.6f * (bassPercent / 100f))
            pulseRingPaint.alpha = (45 + (pulse * 110)).toInt().coerceIn(0, 255)
            pulseRingPaint.color = if (animatedBoost >= 600f) {
                Color.parseColor("#FF5C8D")
            } else {
                Color.parseColor("#00E5FF")
            }
            canvas.drawCircle(cx, cy, radius + extra, pulseRingPaint)
        }

        // Inner frosted sapphire glass sphere.
        canvas.drawCircle(cx, cy, innerOrbRadius, glassOrbPaint)
        canvas.drawCircle(cx, cy, innerOrbRadius, glassRimPaint)

        // Track & active boost arc (100%..500%).
        canvas.drawArc(arcRect, 135f, 270f, false, bgRingPaint)
        val sweep = (boostFactor.coerceIn(0.03f, 1f)) * 270f
        progressPaint.alpha = if (active) 255 else 95
        canvas.drawArc(arcRect, 135f, sweep, false, progressPaint)

        // Center readouts.
        valuePaint.color = if (active) Color.WHITE else Color.argb(170, 220, 230, 255)
        canvas.drawText("${animatedBoost.roundToInt()}%", cx, cy + dp(4f), valuePaint)

        labelPaint.color = if (active) Color.parseColor("#7CF3FF") else Color.argb(150, 200, 212, 235)
        canvas.drawText(if (active) "OCEAN SEAL ON" else "STANDBY", cx, cy - dp(28f), labelPaint)

        subPaint.color = if (active) Color.parseColor("#9CF2FF") else Color.argb(140, 185, 198, 222)
        canvas.drawText("DEPTH $oceanDepthPercent% • SUB $bassPercent% • 3D $immersionPercent%", cx, cy + dp(26f), subPaint)
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
}
