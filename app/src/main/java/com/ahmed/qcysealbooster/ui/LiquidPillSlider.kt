package com.ahmed.qcysealbooster.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/**
 * Thick frosted iOS Control Center style capsule slider with specular glass rim and glowing fill.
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

    var value: Float = 50f
        set(v) {
            val snapped = snapValue(v)
            if (field != snapped) {
                field = snapped
                invalidate()
            }
        }

    var onValueChangedListener: ((value: Float, fromUser: Boolean) -> Unit)? = null

    private val trackRect = RectF()
    private val fillRect = RectF()
    private val clipPath = Path()
    private var isDragging = false

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(42, 255, 255, 255)
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * resources.displayMetrics.density
        color = Color.argb(95, 255, 255, 255)
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 13f * resources.displayMetrics.density
        isFakeBoldText = true
        setShadowLayer(4f, 0f, 1f, Color.argb(110, 0, 0, 0))
    }

    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.RIGHT
        textSize = 13.5f * resources.displayMetrics.density
        isFakeBoldText = true
        setShadowLayer(4f, 0f, 1f, Color.argb(110, 0, 0, 0))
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
        endColor: Int = accentEndColor
    ) {
        valueFrom = from
        valueTo = to
        stepSize = step
        labelText = label
        valueSuffix = suffix
        showPlusSign = plusSign
        accentStartColor = startColor
        accentEndColor = endColor
        value = initial
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isDragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromTouchX(event.x)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging) {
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

        // Smoked glass pill track.
        canvas.drawRect(trackRect, trackPaint)

        // Liquid fill bar.
        val span = (valueTo - valueFrom).coerceAtLeast(0.001f)
        val frac = ((value - valueFrom) / span).coerceIn(0f, 1f)
        val fillRight = (w * frac).coerceAtLeast(if (frac > 0.01f) h * 0.65f else 0f)

        if (fillRight > 0f) {
            fillRect.set(0f, 0f, fillRight, h)
            fillPaint.shader = LinearGradient(
                0f, 0f, fillRight, 0f,
                accentStartColor,
                accentEndColor,
                Shader.TileMode.CLAMP
            )
            fillPaint.alpha = if (isDragging) 245 else 218
            canvas.drawRoundRect(fillRect, radius, radius, fillPaint)
        }

        // Top specular liquid glass highlight across the capsule.
        glossPaint.shader = LinearGradient(
            0f, 0f, 0f, h * 0.52f,
            Color.argb(72, 255, 255, 255),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h * 0.52f, glossPaint)

        canvas.restore()

        // Specular capsule border.
        val inset = rimPaint.strokeWidth / 2f
        trackRect.inset(inset, inset)
        canvas.drawRoundRect(trackRect, radius - inset, radius - inset, rimPaint)

        // Label and numeric value inside pill.
        val pad = h * 0.45f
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
}
