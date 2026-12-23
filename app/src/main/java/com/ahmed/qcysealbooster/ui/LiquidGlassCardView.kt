package com.ahmed.qcysealbooster.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout

/**
 * Apple iOS 26 "Liquid Glass" card container with AMOLED obsidian tint support.
 */
class LiquidGlassCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val cornerRadiusPx = 26f * resources.displayMetrics.density
    private val rectF = RectF()
    private val screenLoc = IntArray(2)

    private var backdropSource: LiquidBackdropView? = null
    private var glassShader: RuntimeShader? = null

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * resources.displayMetrics.density
    }

    init {
        setWillNotDraw(false)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, cornerRadiusPx)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            glassShader = try {
                RuntimeShader(LIQUID_GLASS_AGSL)
            } catch (_: Throwable) {
                null
            }
        }
    }

    fun bindBackdrop(backdrop: LiquidBackdropView) {
        this.backdropSource = backdrop
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) {
            super.onDraw(canvas)
            return
        }

        val shader = glassShader
        val backdrop = backdropSource
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null && backdrop != null) {
            getLocationOnScreen(screenLoc)
            val screenW = backdrop.width.coerceAtLeast(1).toFloat()
            val screenH = backdrop.height.coerceAtLeast(1).toFloat()

            shader.setFloatUniform("uCardSize", w, h)
            shader.setFloatUniform("uOrigin", screenLoc[0].toFloat(), screenLoc[1].toFloat())
            shader.setFloatUniform("uScreenSize", screenW, screenH)
            shader.setFloatUniform("uTime", backdrop.currentTimeSec())
            shader.setFloatUniform("uPulse", backdrop.currentPulse())
            shader.setFloatUniform("uAmoled", backdrop.currentAmoled())
            shader.setFloatUniform("uRadius", cornerRadiusPx)

            fillPaint.shader = shader
            rectF.set(0f, 0f, w, h)
            canvas.drawRoundRect(rectF, cornerRadiusPx, cornerRadiusPx, fillPaint)
        } else {
            val isAmoled = (backdrop?.currentAmoled() ?: 1f) > 0.5f
            rectF.set(0f, 0f, w, h)
            fillPaint.shader = LinearGradient(
                0f, 0f, w * 0.4f, h,
                if (isAmoled) {
                    intArrayOf(
                        Color.argb(34, 255, 255, 255),
                        Color.argb(14, 170, 215, 255),
                        Color.argb(215, 0, 0, 0)
                    )
                } else {
                    intArrayOf(
                        Color.argb(46, 255, 255, 255),
                        Color.argb(20, 220, 235, 255),
                        Color.argb(14, 15, 22, 38)
                    )
                },
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rectF, cornerRadiusPx, cornerRadiusPx, fillPaint)

            rimPaint.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(
                    Color.argb(165, 255, 255, 255),
                    Color.argb(40, 140, 230, 255),
                    Color.argb(20, 255, 255, 255),
                    Color.argb(95, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.35f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            )
            val inset = rimPaint.strokeWidth / 2f
            rectF.inset(inset, inset)
            canvas.drawRoundRect(rectF, cornerRadiusPx - inset, cornerRadiusPx - inset, rimPaint)
        }

        super.onDraw(canvas)
    }

    private companion object {
        const val LIQUID_GLASS_AGSL = """
            uniform float2 uCardSize;
            uniform float2 uOrigin;
            uniform float2 uScreenSize;
            uniform float uTime;
            uniform float uPulse;
            uniform float uAmoled;
            uniform float uRadius;
            """ + LiquidBackdropView.FLUID_FIELD_FN + """

            float sdRoundedRect(float2 p, float2 halfSize, float r) {
                float2 q = abs(p) - halfSize + float2(r);
                return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
            }

            float3 sampleFrostedField(float2 screenPx, float t, float pulse, float amoled) {
                float2 uv = screenPx / uScreenSize;
                float2 blurStep = float2(28.0, 28.0) / uScreenSize;
                float3 sum = evalAuroraField(uv, t, pulse, amoled) * 0.32;
                sum += evalAuroraField(uv + float2(blurStep.x, 0.0), t, pulse, amoled) * 0.17;
                sum += evalAuroraField(uv - float2(blurStep.x, 0.0), t, pulse, amoled) * 0.17;
                sum += evalAuroraField(uv + float2(0.0, blurStep.y), t, pulse, amoled) * 0.17;
                sum += evalAuroraField(uv - float2(0.0, blurStep.y), t, pulse, amoled) * 0.17;
                return sum;
            }

            half4 main(float2 fragCoord) {
                float2 halfSize = uCardSize * 0.5;
                float2 centered = fragCoord - halfSize;
                float dist = sdRoundedRect(centered, halfSize, uRadius);

                float2 normDir = normalize(centered + float2(0.0001));
                float edgeBand = smoothstep(-28.0, 0.0, dist);
                float2 refractedPx = uOrigin + fragCoord - normDir * (edgeBand * 22.0);

                float3 baseFrosted = sampleFrostedField(refractedPx, uTime, uPulse, uAmoled);
                float3 redShift = sampleFrostedField(refractedPx + normDir * (edgeBand * 5.0), uTime, uPulse, uAmoled);
                float3 blueShift = sampleFrostedField(refractedPx - normDir * (edgeBand * 5.0), uTime, uPulse, uAmoled);
                float3 glassBg = float3(redShift.r, baseFrosted.g, blueShift.b);

                float topGlow = clamp(1.0 - (fragCoord.y / max(uCardSize.y, 1.0)), 0.001, 1.0);
                float3 regularTint = mix(float3(0.06, 0.08, 0.14), float3(0.92, 0.96, 1.0), 0.11 + 0.09 * pow(topGlow, 1.6));
                float3 amoledTint = mix(float3(0.008, 0.010, 0.018), float3(0.86, 0.94, 1.0), 0.06 + 0.08 * pow(topGlow, 1.8));
                float3 tint = mix(regularTint, amoledTint, uAmoled);
                float mixRatio = mix(0.42, 0.56, uAmoled);
                float3 body = mix(glassBg * 1.15, tint, mixRatio);

                float2 dirUV = centered / max(halfSize, float2(1.0));
                float diagLight = clamp(0.65 - (dirUV.x * 0.45 + dirUV.y * 0.55), 0.001, 1.0);
                float backLight = clamp(0.45 + (dirUV.x * 0.35 + dirUV.y * 0.45), 0.001, 1.0);
                float rimMask = smoothstep(-3.2, -0.4, dist) * (1.0 - smoothstep(-0.4, 1.0, dist));
                float innerGlow = smoothstep(-18.0, -1.5, dist) * 0.10;

                float specular = rimMask * (0.30 + 0.62 * pow(diagLight, 1.4) + 0.24 * pow(backLight, 2.0));
                float3 finalCol = body + float3(0.88, 0.95, 1.0) * (specular + innerGlow * diagLight);

                return half4(clamp(finalCol, 0.0, 1.0), 0.95);
            }
        """
    }
}
