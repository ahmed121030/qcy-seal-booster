package com.ahmed.qcysealbooster.audio

import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.util.Log
import com.ahmed.qcysealbooster.model.BoostSettings
import kotlin.math.roundToInt

/**
 * Clean, zero-buzz DSP engine for a single audio session.
 *
 * Uses [DynamicsProcessing] with a single calibrated Pre-EQ stage (Post-EQ off to avoid
 * double-stacking gain), a transient-friendly 3-band MBC (slow attack on lows so kicks punch
 * cleanly without buzz, zero treble fizz boost), and a soft-cushion output limiter (-2.0 dBFS).
 * Adds gentle binaural headphone stage via [Virtualizer] for "inside the track" immersion.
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
                append("Clean Seal DSP")
                if (virtualizer != null && settings.immersionPercent > 0) append(" + 3D Stage")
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
                false, 0, // Post-EQ disabled so EQ gain is never doubled.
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
        val boostNormalized = ((settings.boostPercent - 100).coerceIn(0, 200)) / 200f
        val bassNormalized = settings.bassSlamPercent.coerceIn(0, 100) / 100f

        // Controlled input drive (max +4.0 dB) keeps huge headroom so waveforms never buzz.
        val inputGainDb = boostNormalized * 4.0f
        dp.setInputGainAllChannelsTo(inputGainDb)

        // Single clean Pre-EQ stage shaped for warm physical earcup seal & anti-harshness.
        val tenBandGains = settings.resolveTenBandGainsDb()
        val preEq = DynamicsProcessing.Eq(true, true, BAND_FREQUENCIES.size)
        for (i in BAND_FREQUENCIES.indices) {
            preEq.setBand(i, DynamicsProcessing.EqBand(true, BAND_FREQUENCIES[i], tenBandGains[i]))
        }
        dp.setPreEqAllChannelsTo(preEq)

        // 3-band MBC: slow attack on low band lets kick punch naturally; highs are NOT boosted.
        val mbc = DynamicsProcessing.Mbc(true, true, MBC_CUTOFFS.size)
        val lowPostGain = (1.0f + (boostNormalized * 3.0f) + (bassNormalized * 1.5f)).coerceAtMost(5.0f)
        val midPostGain = (0.5f + (boostNormalized * 3.5f)).coerceAtMost(4.0f)
        val highPostGain = (-0.5f + (boostNormalized * 1.0f)).coerceIn(-0.5f, 0.5f)

        val lowThreshold = -18f - (boostNormalized * 4f) - (bassNormalized * 2f)
        val midThreshold = -16f - (boostNormalized * 5f)
        val highThreshold = -14f - (boostNormalized * 3f)

        mbc.setBand(
            0,
            DynamicsProcessing.MbcBand(
                true, MBC_CUTOFFS[0],
                24f, 135f, 2.0f + (bassNormalized * 0.4f), lowThreshold, 8f,
                -90f, 1.0f, 0f, lowPostGain
            )
        )
        mbc.setBand(
            1,
            DynamicsProcessing.MbcBand(
                true, MBC_CUTOFFS[1],
                15f, 110f, 1.7f + (boostNormalized * 0.5f), midThreshold, 8f,
                -90f, 1.0f, 0f, midPostGain
            )
        )
        mbc.setBand(
            2,
            DynamicsProcessing.MbcBand(
                true, MBC_CUTOFFS[2],
                12f, 90f, 1.5f + (boostNormalized * 0.3f), highThreshold, 8f,
                -90f, 1.0f, 0f, highPostGain
            )
        )
        dp.setMbcAllChannelsTo(mbc)

        // Smooth analog-style cushion limiter prevents Bluetooth codec saturation & buzz.
        val limiter = DynamicsProcessing.Limiter(
            true,
            settings.limiterEnabled,
            0,
            2.5f,
            95.0f,
            6.0f,
            -2.0f,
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
                // Capped at 650/1000 so stage feels wide & wrapping without hollow reverb.
                val strength = ((settings.immersionPercent.coerceIn(0, 100) / 100f) * 650f)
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
            val boostNormalized = ((settings.boostPercent - 100).coerceIn(0, 200)) / 200f
            val maxMillibels = if (isFallback) 900f else 450f
            le.setTargetGain((boostNormalized * maxMillibels).roundToInt())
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
                val strength = ((settings.bassSlamPercent.coerceIn(0, 100) / 100f) * 750f)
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
            32f, 58f, 95f, 165f, 340f, 750f, 1500f, 3400f, 7200f, 16000f
        )
        val MBC_CUTOFFS = floatArrayOf(165f, 2200f, 18000f)
    }
}
