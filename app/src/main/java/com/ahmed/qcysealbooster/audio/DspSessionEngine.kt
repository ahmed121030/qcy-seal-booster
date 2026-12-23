package com.ahmed.qcysealbooster.audio

import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.util.Log
import com.ahmed.qcysealbooster.model.BoostSettings
import kotlin.math.roundToInt

/**
 * Clean Ocean-Depth DSP engine supporting smooth perceived gain up to 500%.
 *
 * Uses a two-stage curve above 300% that raises average dynamics smoothly via multi-band
 * compression while keeping the output cushion limiter strictly at the end to prevent buzz.
 */
class DspSessionEngine(
    val sessionId: Int,
    val packageName: String
) {
    private var dynamicsProcessing: DynamicsProcessing? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var bassBoost: BassBoost? = null

    @Suppress("DEPRECATION")
    private var virtualizer: Virtualizer? = null

    var engineLabel: String = "Initializing"
        private set

    var isActive: Boolean = false
        private set

    fun apply(settings: BoostSettings) {
        if (!settings.masterEnabled) {
            setEffectsEnabled(false)
            isActive = false
            engineLabel = "Bypassed"
            return
        }

        val dpOk = ensureDynamicsProcessing()
        if (dpOk) {
            try {
                configureDynamicsProcessing(settings)
                dynamicsProcessing?.enabled = true
                isActive = true
            } catch (t: Throwable) {
                Log.w(TAG, "Failed updating DynamicsProcessing for session=$sessionId", t)
                releaseDynamicsProcessing()
            }
        }

        val usingDp = dynamicsProcessing != null
        applyVirtualizerStage(settings)

        val wantLoudness = !usingDp || settings.rawOverdriveEnabled
        val wantBassBoost = !usingDp

        if (wantLoudness) {
            applyLoudnessEnhancer(settings, isFallback = !usingDp)
        } else {
            releaseLoudnessEnhancer()
        }

        if (wantBassBoost) {
            applyFallbackBassBoost(settings)
        } else {
            releaseBassBoost()
        }

        engineLabel = buildString {
            if (usingDp) {
                append("Ocean 500% DSP")
                if (virtualizer != null && settings.immersionPercent > 0) append(" + Binaural 3D")
                if (settings.rawOverdriveEnabled) append(" + Overdrive")
            } else if (loudnessEnhancer != null || bassBoost != null) {
                append("Fallback Loudness+Bass")
                isActive = true
            } else {
                append("Blocked by device HAL")
                isActive = false
            }
        }
    }

    private fun ensureDynamicsProcessing(): Boolean {
        if (dynamicsProcessing != null) return true
        return try {
            val builder = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                CHANNEL_COUNT,
                true, BAND_FREQUENCIES.size,
                true, MBC_CUTOFFS.size,
                false, 0,
                true
            )
            dynamicsProcessing = DynamicsProcessing(PRIORITY, sessionId, builder.build())
            true
        } catch (t: Throwable) {
            Log.w(TAG, "DynamicsProcessing init failed for session=$sessionId ($packageName)", t)
            dynamicsProcessing = null
            false
        }
    }

    private fun configureDynamicsProcessing(settings: BoostSettings) {
        val dp = dynamicsProcessing ?: return
        val boostPct = settings.boostPercent.coerceIn(100, 500)
        // 0..1 across 100..300%, and 0..1 extra across 300..500%.
        val baseNorm = ((boostPct - 100).coerceIn(0, 200)) / 200f
        val turboNorm = ((boostPct - 300).coerceIn(0, 200)) / 200f
        val bassNorm = settings.bassSlamPercent.coerceIn(0, 100) / 100f
        val depthNorm = settings.oceanDepthPercent.coerceIn(0, 100) / 100f

        // Input drive reaches +3.5 dB at 300% and smoothly up to +6.8 dB at 500%.
        val inputGainDb = (baseNorm * 3.5f) + (turboNorm * 3.3f)
        dp.setInputGainAllChannelsTo(inputGainDb)

        val tenBandGains = settings.resolveTenBandGainsDb()
        val preEq = DynamicsProcessing.Eq(true, true, BAND_FREQUENCIES.size)
        for (i in BAND_FREQUENCIES.indices) {
            preEq.setBand(i, DynamicsProcessing.EqBand(true, BAND_FREQUENCIES[i], tenBandGains[i]))
        }
        dp.setPreEqAllChannelsTo(preEq)

        // 3-Band MBC lifts average perceived loudness cleanly up to 500% without harsh clipping.
        val mbc = DynamicsProcessing.Mbc(true, true, MBC_CUTOFFS.size)
        val lowPostGain = (0.8f + (baseNorm * 2.2f) + (turboNorm * 2.0f) + (bassNorm * 1.1f))
            .coerceAtMost(5.8f)
        val midPostGain = (0.8f + (baseNorm * 3.2f) + (turboNorm * 2.8f) + (depthNorm * 0.9f))
            .coerceAtMost(6.8f)
        val highPostGain = (-depthNorm * 3.2f + (baseNorm * 0.5f) + (turboNorm * 1.0f))
            .coerceIn(-3.5f, 1.2f)

        val lowThreshold = -20f - (baseNorm * 4f) - (turboNorm * 5f) - (bassNorm * 2f)
        val midThreshold = -18f - (baseNorm * 5f) - (turboNorm * 6f)
        val highThreshold = -15f - (depthNorm * 5f) - (turboNorm * 3f)

        mbc.setBand(
            0,
            DynamicsProcessing.MbcBand(
                true, MBC_CUTOFFS[0],
                32f, 175f, 1.65f + (bassNorm * 0.35f) + (turboNorm * 0.55f), lowThreshold, 10f,
                -90f, 1.0f, 0f, lowPostGain
            )
        )
        mbc.setBand(
            1,
            DynamicsProcessing.MbcBand(
                true, MBC_CUTOFFS[1],
                16f, 130f, 1.75f + (baseNorm * 0.45f) + (turboNorm * 0.75f), midThreshold, 9f,
                -90f, 1.0f, 0f, midPostGain
            )
        )
        mbc.setBand(
            2,
            DynamicsProcessing.MbcBand(
                true, MBC_CUTOFFS[2],
                10f, 105f, 1.6f + (depthNorm * 0.4f) + (turboNorm * 0.4f), highThreshold, 8f,
                -90f, 1.0f, 0f, highPostGain
            )
        )
        dp.setMbcAllChannelsTo(mbc)

        // Analog cushion limiter tightens gracefully at 300-500% so waveforms stay clean.
        val limiterRatio = 5.5f + (turboNorm * 3.0f)
        val limiterThreshold = -2.4f + (turboNorm * 0.7f) // -2.4 dB -> -1.7 dB
        val limiter = DynamicsProcessing.Limiter(
            true,
            settings.limiterEnabled,
            0,
            2.2f,
            100.0f,
            limiterRatio,
            limiterThreshold,
            0.0f
        )
        dp.setLimiterAllChannelsTo(limiter)
    }

    @Suppress("DEPRECATION")
    private fun applyVirtualizerStage(settings: BoostSettings) {
        if (settings.immersionPercent <= 0) {
            releaseVirtualizer()
            return
        }
        if (virtualizer == null) {
            virtualizer = try {
                Virtualizer(PRIORITY, sessionId).apply {
                    forceVirtualizationMode(Virtualizer.VIRTUALIZATION_MODE_BINAURAL)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Virtualizer init failed for session=$sessionId", t)
                null
            }
        }
        val virt = virtualizer ?: return
        try {
            if (virt.strengthSupported) {
                val strength = ((settings.immersionPercent.coerceIn(0, 100) / 100f) * 800f)
                    .roundToInt()
                    .toShort()
                virt.setStrength(strength)
            }
            virt.enabled = true
        } catch (t: Throwable) {
            Log.w(TAG, "Virtualizer apply failed for session=$sessionId", t)
            releaseVirtualizer()
        }
    }

    private fun applyLoudnessEnhancer(settings: BoostSettings, isFallback: Boolean) {
        if (loudnessEnhancer == null) {
            loudnessEnhancer = try {
                LoudnessEnhancer(sessionId)
            } catch (t: Throwable) {
                Log.w(TAG, "LoudnessEnhancer init failed for session=$sessionId", t)
                null
            }
        }
        val le = loudnessEnhancer ?: return
        try {
            val boostNorm = ((settings.boostPercent - 100).coerceIn(0, 400)) / 400f
            val maxMillibels = if (isFallback) 1100f else 550f
            le.setTargetGain((boostNorm * maxMillibels).roundToInt())
            le.enabled = true
        } catch (t: Throwable) {
            Log.w(TAG, "LoudnessEnhancer apply failed for session=$sessionId", t)
            releaseLoudnessEnhancer()
        }
    }

    private fun applyFallbackBassBoost(settings: BoostSettings) {
        if (bassBoost == null) {
            bassBoost = try {
                BassBoost(PRIORITY, sessionId)
            } catch (t: Throwable) {
                Log.w(TAG, "BassBoost init failed for session=$sessionId", t)
                null
            }
        }
        val bb = bassBoost ?: return
        try {
            if (bb.strengthSupported) {
                val strength = ((settings.bassSlamPercent.coerceIn(0, 100) / 100f) * 650f)
                    .roundToInt()
                    .toShort()
                bb.setStrength(strength)
            }
            bb.enabled = settings.bassSlamPercent > 0
        } catch (t: Throwable) {
            Log.w(TAG, "BassBoost apply failed for session=$sessionId", t)
            releaseBassBoost()
        }
    }

    @Suppress("DEPRECATION")
    private fun setEffectsEnabled(enabled: Boolean) {
        try {
            dynamicsProcessing?.enabled = enabled
        } catch (_: Throwable) {
        }
        try {
            virtualizer?.enabled = enabled
        } catch (_: Throwable) {
        }
        try {
            loudnessEnhancer?.enabled = enabled
        } catch (_: Throwable) {
        }
        try {
            bassBoost?.enabled = enabled
        } catch (_: Throwable) {
        }
    }

    fun release() {
        releaseDynamicsProcessing()
        releaseVirtualizer()
        releaseLoudnessEnhancer()
        releaseBassBoost()
        isActive = false
    }

    private fun releaseDynamicsProcessing() {
        try {
            dynamicsProcessing?.enabled = false
            dynamicsProcessing?.release()
        } catch (_: Throwable) {
        } finally {
            dynamicsProcessing = null
        }
    }

    @Suppress("DEPRECATION")
    private fun releaseVirtualizer() {
        try {
            virtualizer?.enabled = false
            virtualizer?.release()
        } catch (_: Throwable) {
        } finally {
            virtualizer = null
        }
    }

    private fun releaseLoudnessEnhancer() {
        try {
            loudnessEnhancer?.enabled = false
            loudnessEnhancer?.release()
        } catch (_: Throwable) {
        } finally {
            loudnessEnhancer = null
        }
    }

    private fun releaseBassBoost() {
        try {
            bassBoost?.enabled = false
            bassBoost?.release()
        } catch (_: Throwable) {
        } finally {
            bassBoost = null
        }
    }

    private companion object {
        const val TAG = "DspSessionEngine"
        const val PRIORITY = 100
        const val CHANNEL_COUNT = 2
        val BAND_FREQUENCIES = floatArrayOf(
            30f, 55f, 95f, 175f, 350f, 750f, 1500f, 2800f, 5500f, 12000f
        )
        val MBC_CUTOFFS = floatArrayOf(175f, 1800f, 18000f)
    }
}
