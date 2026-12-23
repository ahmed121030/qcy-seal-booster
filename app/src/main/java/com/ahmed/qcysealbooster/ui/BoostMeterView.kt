package com.ahmed.qcysealbooster.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.min
import kotlin.math.sin

/**
 * Custom circular audio power gauge visualizing volume boost (100%..300%) and bass seal intensity.
 */
class BoostMeterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var boostPercent: Int = 270
    private var bassPercent: Int = 90
    private var active: Boolean = false
    private var pulsePhase: Float = 0f

    private val arcRect = RectF()
    private var cachedShaderRadius = -1f

    private val bgRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(14f)
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#232836")
    }

    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(14f)
        strokeCap = Paint.Cap.ROUND
    }

    private val pulseRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(4f)
        color = Color.parseColor("#00E5FF")
    }

    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Color.WHITE
        textSize = sp(38f)
        isFakeBoldText = true
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Color.parseColor("#9AA4BA")
        textSize = sp(13f)
    }

    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Color.parseColor("#FF5C39")
        textSize = sp(12f)
        isFakeBoldText = true
    }

    private val pulseAnimator = ValueAnimator.ofFloat(0f, (2f * Math.PI).toFloat()).apply {
        duration = 1400L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            pulsePhase = it.animatedValue as Float
            if (active) invalidate()
        }
    }

    fun setMeterState(boostPercent: Int, bassPercent: Int, active: Boolean) {
        this.boostPercent = boostPercent.coerceIn(100, 300)
        this.bassPercent = bassPercent.coerceIn(0, 100)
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
        val radius = (min(width, height) / 2f) - dp(22f)
        if (radius <= 0f) return

        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)

        if (cachedShaderRadius != radius) {
            cachedShaderRadius = radius
            progressPaint.shader = SweepGradient(
                cx,
                cy,
                intArrayOf(
                    Color.parseColor("#00E5FF"),
                    Color.parseColor("#7C4DFF"),
                    Color.parseColor("#FF4081"),
                    Color.parseColor("#FF6D00"),
                    Color.parseColor("#00E5FF")
                ),
                floatArrayOf(0f, 0.25f, 0.55f, 0.8f, 1f)
            )
        }

        // Outer pulsing seal wave when boost is active.
        if (active) {
            val pulse = 0.5f + 0.5f * sin(pulsePhase.toDouble()).toFloat()
            val extra = dp(4f) + pulse * dp(7f) * (0.4f + 0.6f * (bassPercent / 100f))
            pulseRingPaint.alpha = (40 + (pulse * 110)).toInt().coerceIn(0, 255)
            pulseRingPaint.color = if (boostPercent >= 260) {
                Color.parseColor("#FF5C39")
            } else {
                Color.parseColor("#00E5FF")
            }
            canvas.drawCircle(cx, cy, radius + extra, pulseRingPaint)
        }

        // Background 270-degree track.
        canvas.drawArc(arcRect, 135f, 270f, false, bgRingPaint)

        // Foreground boost arc.
        val fraction = (boostPercent - 100) / 200f
        val sweep = (fraction.coerceIn(0.03f, 1f)) * 270f
        progressPaint.alpha = if (active) 255 else 110
        canvas.drawArc(arcRect, 135f, sweep, false, progressPaint)

        // Center readouts.
        valuePaint.color = if (active) Color.WHITE else Color.parseColor("#7D879C")
        canvas.drawText("$boostPercent%", cx, cy + dp(4f), valuePaint)

        val statusText = if (active) "BOOST ACTIVE" else "BYPASSED"
        labelPaint.color = if (active) Color.parseColor("#00E5FF") else Color.parseColor("#7D879C")
        canvas.drawText(statusText, cx, cy - dp(32f), labelPaint)

        subPaint.color = if (active) Color.parseColor("#FF7A59") else Color.parseColor("#656F84")
        canvas.drawText("BASS SEAL $bassPercent%", cx, cy + dp(30f), subPaint)
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
}
