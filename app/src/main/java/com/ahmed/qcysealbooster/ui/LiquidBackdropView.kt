package com.ahmed.qcysealbooster.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

/**
 * Rich AMOLED backdrop stage crafted specifically so [com.example.liquidglass.LiquidGlassView]
 * has high-contrast luminous details (fine orbital frequency rings, glowing starfield specks,
 * and floating aurora orbs) to bend, compress, and disperse into real iOS 26 rainbow edges.
 */
class LiquidBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var timeSec: Float = 0f
    private var energyPulse: Float = 0.25f
    private var amoledFlag: Float = 1.0f

    private var agslShader: RuntimeShader? = null
    private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * resources.displayMetrics.density
    }

    private val onTickListeners = mutableListOf<() -> Unit>()

    private val animator = ValueAnimator.ofFloat(0f, 1000f).apply {
        duration = 100000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            timeSec = it.currentPlayTime / 1000f
            invalidate()
            onTickListeners.forEach { cb -> cb() }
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

    fun setVisualState(active: Boolean, energyPercent: Int, amoledMode: Boolean) {
        energyPulse = if (active) {
            0.45f + (energyPercent.coerceIn(0, 100) / 100f) * 0.55f
        } else {
            0.22f
        }
        amoledFlag = if (amoledMode) 1.0f else 0.0f
    }

    fun addTickListener(listener: () -> Unit) {
        onTickListeners.add(listener)
    }

    fun removeTickListener(listener: () -> Unit) {
        onTickListeners.remove(listener)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isStarted) animator.start()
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
            val alphaBoost = if (amoledFlag > 0.5f) 0.78f else 1.0f
            drawOrb(
                canvas,
                cx = w * (0.28f + 0.16f * sin(timeSec * 0.35f)),
                cy = h * (0.22f + 0.10f * cos(timeSec * 0.28f)),
                radius = w * 0.65f,
                centerColor = Color.argb(((115 + energyPulse * 60) * alphaBoost).toInt(), 0, 212, 255)
            )
            drawOrb(
                canvas,
                cx = w * (0.78f + 0.14f * cos(timeSec * 0.31f)),
                cy = h * (0.48f + 0.12f * sin(timeSec * 0.24f)),
                radius = w * 0.68f,
                centerColor = Color.argb(((120 + energyPulse * 55) * alphaBoost).toInt(), 118, 74, 255)
            )
            drawOrb(
                canvas,
                cx = w * (0.36f + 0.18f * sin(timeSec * 0.27f + 1.4f)),
                cy = h * (0.82f + 0.08f * cos(timeSec * 0.33f)),
                radius = w * 0.62f,
                centerColor = Color.argb(((100 + energyPulse * 65) * alphaBoost).toInt(), 255, 59, 127)
            )
        }

        // Crisp high-frequency orbital rings & luminous ocean droplets so LiquidGlassView
        // refracts vivid optical edges and RGB chromatic dispersion across the AMOLED canvas.
        drawRefractionDetailLayer(canvas, w, h)
    }

    private fun drawRefractionDetailLayer(canvas: Canvas, w: Float, h: Float) {
        val cx1 = w * (0.25f + 0.08f * sin(timeSec * 0.3f))
        val cy1 = h * (0.28f + 0.06f * cos(timeSec * 0.25f))
        ringPaint.color = Color.argb(62, 0, 229, 255)
        canvas.drawCircle(cx1, cy1, w * 0.42f, ringPaint)
        ringPaint.color = Color.argb(46, 124, 77, 255)
        canvas.drawCircle(cx1, cy1, w * 0.60f, ringPaint)

        val cx2 = w * (0.76f + 0.09f * cos(timeSec * 0.26f))
        val cy2 = h * (0.68f + 0.07f * sin(timeSec * 0.29f))
        ringPaint.color = Color.argb(54, 255, 77, 141)
        canvas.drawCircle(cx2, cy2, w * 0.48f, ringPaint)

        // Drifting bioluminescent starlight droplets & fine grid dots.
        val density = resources.displayMetrics.density
        for (i in 0 until 32) {
            val sx = ((i * 0.6180339f) % 1f) * w + sin(timeSec * 0.55f + i) * 14f * density
            val sy = (((i * 0.381966f + timeSec * 0.015f) % 1f)) * h
            val r = (1.2f + (i % 4) * 0.75f) * density
            val alpha = (90 + (85 * (0.5f + 0.5f * sin(timeSec * 1.4f + i)))).toInt()
            detailPaint.color = when (i % 3) {
                0 -> Color.argb(alpha, 120, 244, 255)
                1 -> Color.argb(alpha, 190, 165, 255)
                else -> Color.argb(alpha, 255, 160, 200)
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
                float3 deepBase = float3(0.025, 0.038, 0.078);
                float3 oledBase = float3(0.0, 0.0, 0.0);
                float3 base = mix(deepBase, oledBase, uAmoled);

                float2 p1 = float2(0.24 + 0.16 * sin(uTime * 0.36), 0.18 + 0.11 * cos(uTime * 0.28));
                float2 p2 = float2(0.78 + 0.15 * cos(uTime * 0.31), 0.45 + 0.13 * sin(uTime * 0.24));
                float2 p3 = float2(0.35 + 0.19 * sin(uTime * 0.26 + 1.7), 0.79 + 0.10 * cos(uTime * 0.33));
                float2 p4 = float2(0.72 + 0.14 * cos(uTime * 0.39 + 2.5), 0.85 + 0.08 * sin(uTime * 0.29));

                float d1 = length((uv - p1) * float2(1.0, 1.55));
                float d2 = length((uv - p2) * float2(1.0, 1.55));
                float d3 = length((uv - p3) * float2(1.0, 1.55));
                float d4 = length((uv - p4) * float2(1.0, 1.55));

                float tight = mix(4.0, 7.6, uAmoled);
                float dim = mix(1.0, 0.78, uAmoled);

                float w1 = exp(-d1 * d1 * tight) * (0.48 + 0.35 * uPulse) * dim;
                float w2 = exp(-d2 * d2 * (tight * 0.92)) * (0.50 + 0.30 * uPulse) * dim;
                float w3 = exp(-d3 * d3 * tight) * (0.42 + 0.40 * uPulse) * dim;
                float w4 = exp(-d4 * d4 * (tight * 1.15)) * (0.34 + 0.28 * uPulse) * dim;

                float3 c1 = float3(0.00, 0.84, 1.00);
                float3 c2 = float3(0.45, 0.28, 1.00);
                float3 c3 = float3(1.00, 0.24, 0.49);
                float3 c4 = float3(0.08, 0.56, 0.96);

                float3 col = base + c1 * w1 + c2 * w2 + c3 * w3 + c4 * w4;
                return half4(clamp(col, 0.0, 1.0), 1.0);
            }
        """
    }
}
