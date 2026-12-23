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
import kotlin.math.min
import kotlin.math.sin

/**
 * Liquid Glass circular gauge visualizing volume boost (100%..300%), bass seal, and immersion.
 */
class BoostMeterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var boostPercent: Int = 215
    private var bassPercent: Int = 65
    private var oceanDepthPercent: Int = 75
    private var immersionPercent: Int = 65
    private var active: Boolean = false
    private var pulsePhase: Float = 0f

    private val arcRect = RectF()
    private var cachedShaderRadius = -1f

    private val glassOrbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }

    private val bgRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(12f)
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(46, 255, 255, 255)
    }

    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(12f)
        strokeCap = Paint.Cap.ROUND
    }

    private val pulseRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
    }

    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Color.WHITE
        textSize = sp(36f)
        isFakeBoldText = true
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = sp(11.5f)
        letterSpacing = 0.08f
        isFakeBoldText = true
    }

    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = sp(11.5f)
        isFakeBoldText = true
    }

    private val pulseAnimator = ValueAnimator.ofFloat(0f, (2f * Math.PI).toFloat()).apply {
        duration = 1600L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            pulsePhase = it.animatedValue as Float
            if (active) invalidate()
        }
    }

    fun setMeterState(
        boostPercent: Int,
        bassPercent: Int,
        oceanDepthPercent: Int,
        immersionPercent: Int,
        active: Boolean
    ) {
        this.boostPercent = boostPercent.coerceIn(100, 300)
        this.bassPercent = bassPercent.coerceIn(0, 100)
        this.oceanDepthPercent = oceanDepthPercent.coerceIn(0, 100)
        this.immersionPercent = immersionPercent.coerceIn(0, 100)
        val wasActive = this.active
        this.active = active
        if (active && !wasActive) {
            pulseAnimator.start()
        } else if (!active && wasActive) {
            pulseAnimator.cancel()
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        pulseAnimator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = (min(width, height) / 2f) - dp(20f)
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
                    Color.parseColor("#00E5FF")
                ),
                floatArrayOf(0f, 0.32f, 0.68f, 1f)
            )
            glassOrbPaint.shader = RadialGradient(
                cx - innerOrbRadius * 0.25f,
                cy - innerOrbRadius * 0.35f,
                innerOrbRadius * 1.4f,
                intArrayOf(
                    Color.argb(56, 255, 255, 255),
                    Color.argb(26, 130, 180, 255),
                    Color.argb(38, 8, 12, 24)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            glassSheenPaint.shader = LinearGradient(
                cx, cy - innerOrbRadius, cx, cy,
                Color.argb(60, 255, 255, 255),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            glassRimPaint.shader = LinearGradient(
                cx - innerOrbRadius, cy - innerOrbRadius,
                cx + innerOrbRadius, cy + innerOrbRadius,
                intArrayOf(
                    Color.argb(170, 255, 255, 255),
                    Color.argb(30, 255, 255, 255),
                    Color.argb(110, 0, 229, 255)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        // Outer breathing liquid halo when active.
        if (active) {
            val pulse = 0.5f + 0.5f * sin(pulsePhase.toDouble()).toFloat()
            val extra = dp(4f) + pulse * dp(6f) * (0.4f + 0.6f * (bassPercent / 100f))
            pulseRingPaint.alpha = (45 + (pulse * 115)).toInt().coerceIn(0, 255)
            pulseRingPaint.color = if (bassPercent >= 80) {
                Color.parseColor("#FF4D8D")
            } else {
                Color.parseColor("#00E5FF")
            }
            canvas.drawCircle(cx, cy, radius + extra, pulseRingPaint)
        }

        // Inner frosted liquid glass sphere.
        canvas.drawCircle(cx, cy, innerOrbRadius, glassOrbPaint)
        canvas.drawCircle(cx, cy, innerOrbRadius, glassRimPaint)

        // Track & active progress arc.
        canvas.drawArc(arcRect, 135f, 270f, false, bgRingPaint)
        val fraction = (boostPercent - 100) / 200f
        val sweep = (fraction.coerceIn(0.03f, 1f)) * 270f
        progressPaint.alpha = if (active) 255 else 95
        canvas.drawArc(arcRect, 135f, sweep, false, progressPaint)

        // Center text readouts.
        valuePaint.color = if (active) Color.WHITE else Color.argb(165, 220, 230, 255)
        canvas.drawText("$boostPercent%", cx, cy + dp(4f), valuePaint)

        labelPaint.color = if (active) Color.parseColor("#7CF3FF") else Color.argb(150, 200, 212, 235)
        canvas.drawText(if (active) "OCEAN SEAL ON" else "STANDBY", cx, cy - dp(29f), labelPaint)

        subPaint.color = if (active) Color.parseColor("#9CF2FF") else Color.argb(140, 185, 198, 222)
        canvas.drawText("DEPTH $oceanDepthPercent% • SUB $bassPercent% • 3D $immersionPercent%", cx, cy + dp(27f), subPaint)
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
}
