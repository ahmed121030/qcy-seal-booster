package com.ahmed.qcysealbooster.ui

import android.os.Build
import kotlin.math.min

/**
 * Pure-Kotlin packed render representation, pipeline selector, and QWEA0-matched adaptive
 * Liquid Glass optical geometry calculator.
 */
object GlassRenderData {
    const val MAX_GLASS_QUADS = 72
    const val STRIDE = 18

    const val IDX_LEFT = 0
    const val IDX_TOP = 1
    const val IDX_RIGHT = 2
    const val IDX_BOTTOM = 3
    const val IDX_RAD_TL = 4
    const val IDX_RAD_TR = 5
    const val IDX_RAD_BR = 6
    const val IDX_RAD_BL = 7
    const val IDX_TINT_R = 8
    const val IDX_TINT_G = 9
    const val IDX_TINT_B = 10
    const val IDX_TINT_A = 11
    const val IDX_BEVEL = 12
    const val IDX_REFRACT = 13
    const val IDX_DISPERSION = 14
    const val IDX_ALPHA = 15
    const val IDX_RIM_BAND_MAX = 16
    const val IDX_EDGE_SOFT = 17

    data class AdaptiveLensMetrics(
        val bevelPx: Float,
        val refractPx: Float,
        val rimBandMaxPx: Float
    )

    enum class PipelineMode {
        LITE_OPAQUE,
        NATIVE_AGSL_33,
        OPENGL_ES_20
    }

    /**
     * Android 13+ runs AGSL + Choreographer 120Hz; Android 9-12 (incl. Android 11 / API 30)
     * runs exact shader-matched OpenGL ES 2.0/3.0 GPU shaders at full display refresh rate.
     */
    fun resolvePipelineMode(sdkInt: Int = Build.VERSION.SDK_INT, liquidGlassEnabled: Boolean): PipelineMode {
        if (!liquidGlassEnabled) return PipelineMode.LITE_OPAQUE
        return if (sdkInt >= 33) {
            PipelineMode.NATIVE_AGSL_33
        } else {
            PipelineMode.OPENGL_ES_20
        }
    }

    /**
     * Matches QWEA0/LiquidGlassView adaptiveLensScale rules pixel-for-pixel so buttons, chips,
     * and pill sliders on Android 11 refract identically to Android 13+ AGSL.
     */
    fun computeAdaptiveLensMetrics(
        widthPx: Float,
        heightPx: Float,
        density: Float,
        rawBevelPx: Float,
        rawRefractPx: Float,
        adaptiveScale: Boolean
    ): AdaptiveLensMetrics {
        val defaultRimMax = 6f * density
        if (!adaptiveScale) {
            return AdaptiveLensMetrics(
                bevelPx = rawBevelPx.coerceAtLeast(2f),
                refractPx = rawRefractPx.coerceAtLeast(0f),
                rimBandMaxPx = defaultRimMax
            )
        }
        val shortSide = min(widthPx, heightPx).coerceAtLeast(1f)
        val clampedBevel = min(rawBevelPx, shortSide * 0.30f).coerceAtLeast(2f)
        val rimMax = min(defaultRimMax, shortSide * 0.05f).coerceAtLeast(1.5f)
        val thresholdPx = (110f * density).coerceAtLeast(1f)
        val refrScale = if (shortSide < thresholdPx) {
            val ratio = shortSide / thresholdPx
            ratio * ratio
        } else {
            1f
        }
        val clampedRefract = min(rawRefractPx, shortSide * 0.70f) * refrScale
        return AdaptiveLensMetrics(
            bevelPx = clampedBevel,
            refractPx = clampedRefract.coerceAtLeast(0f),
            rimBandMaxPx = rimMax
        )
    }

    fun writeQuad(
        out: FloatArray,
        quadIndex: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radTl: Float,
        radTr: Float,
        radBr: Float,
        radBl: Float,
        tintColorArgb: Int,
        bevelPx: Float,
        refractPx: Float,
        dispersion: Float,
        alpha: Float,
        rimBandMaxPx: Float = 18f,
        edgeSoftPx: Float = 3f
    ): Boolean {
        if (quadIndex < 0 || quadIndex >= MAX_GLASS_QUADS) return false
        val base = quadIndex * STRIDE
        if (base + STRIDE > out.size) return false

        out[base + IDX_LEFT] = left
        out[base + IDX_TOP] = top
        out[base + IDX_RIGHT] = right
        out[base + IDX_BOTTOM] = bottom
        out[base + IDX_RAD_TL] = radTl.coerceAtLeast(0f)
        out[base + IDX_RAD_TR] = radTr.coerceAtLeast(0f)
        out[base + IDX_RAD_BR] = radBr.coerceAtLeast(0f)
        out[base + IDX_RAD_BL] = radBl.coerceAtLeast(0f)
        out[base + IDX_TINT_R] = ((tintColorArgb ushr 16) and 0xFF) / 255f
        out[base + IDX_TINT_G] = ((tintColorArgb ushr 8) and 0xFF) / 255f
        out[base + IDX_TINT_B] = (tintColorArgb and 0xFF) / 255f
        out[base + IDX_TINT_A] = ((tintColorArgb ushr 24) and 0xFF) / 255f
        out[base + IDX_BEVEL] = bevelPx.coerceAtLeast(2f)
        out[base + IDX_REFRACT] = refractPx.coerceAtLeast(0f)
        out[base + IDX_DISPERSION] = dispersion.coerceIn(0f, 1f)
        out[base + IDX_ALPHA] = alpha.coerceIn(0f, 1f)
        out[base + IDX_RIM_BAND_MAX] = rimBandMaxPx.coerceAtLeast(1.5f)
        out[base + IDX_EDGE_SOFT] = edgeSoftPx.coerceIn(0f, 12f)
        return true
    }
}
