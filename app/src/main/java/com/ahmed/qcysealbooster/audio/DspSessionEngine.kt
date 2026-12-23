package com.ahmed.qcysealbooster.audio

import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.util.Log
import com.ahmed.qcysealbooster.model.BoostSettings
import kotlin.math.roundToInt

/**
 * Manages the full native DSP chain for a single audio session ID (either a specific media
 * player's session or global mix session 0).
 *
 * Primary chain uses [DynamicsProcessing] (InputGain -> 10-band PreEQ -> 3-band MBC ->
 * 10-band PostEQ -> Brickwall Limiter) so volume boost and heavy sub-bass stay punchy without
 * harsh digital clipping. Optionally layers [LoudnessEnhancer] and [BassBoost], and gracefully
 * falls back to them if [DynamicsProcessing] is rejected by the device HAL for a given session.
 */
class DspSessionEngine(
    val sessionId: Int,
    val packageName: String
) {
    private var dynamicsProcessing: DynamicsProcessing? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var bassBoost: BassBoost? = null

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
                append("DynamicsProcessing + Limiter")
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
                true, BAND_FREQUENCIES.size,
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

        // Input gain drives the compressor & post-EQ smoothly up to +10.5 dB.
        val inputGainDb = boostNormalized * 10.5f
        dp.setInputGainAllChannelsTo(inputGainDb)

        // Pre-EQ shapes the bass slam & clarity before compression catches peaks.
        val tenBandGains = settings.resolveTenBandGainsDb()
        val preEq = DynamicsProcessing.Eq(true, true, BAND_FREQUENCIES.size)
        val postEq = DynamicsProcessing.Eq(true, true, BAND_FREQUENCIES.size)
        for (i in BAND_FREQUENCIES.indices) {
            val freq = BAND_FREQUENCIES[i]
            val preGain = tenBandGains[i] * 0.65f
            val postGain = tenBandGains[i] * 0.45f
            preEq.setBand(i, DynamicsProcessing.EqBand(true, freq, preGain))
            postEq.setBand(i, DynamicsProcessing.EqBand(true, freq, postGain))
        }
        dp.setPreEqAllChannelsTo(preEq)
        dp.setPostEqAllChannelsTo(postEq)

        // 3-band Multi-band Compressor (Low, Mid, High) boosts perceived loudness up to ~300%.
        val mbc = DynamicsProcessing.Mbc(true, true, MBC_CUTOFFS.size)
        val lowPostGain = 1.5f + (boostNormalized * 5.0f) + (bassNormalized * 3.0f)
        val midPostGain = 1.0f + (boostNormalized * 6.5f)
        val highPostGain = 0.8f + (boostNormalized * 5.5f)

        val lowThreshold = -18f - (boostNormalized * 8f) - (bassNormalized * 4f)
        val midThreshold = -16f - (boostNormalized * 10f)
        val highThreshold = -17f - (boostNormalized * 8f)

        mbc.setBand(
            0,
            DynamicsProcessing.MbcBand(
                true, MBC_CUTOFFS[0],
                8f, 95f, 3.0f + (bassNormalized * 1.2f), lowThreshold, 6f,
                -90f, 1.0f, 0f, lowPostGain.coerceAtMost(9.5f)
            )
        )
        mbc.setBand(
            1,
            DynamicsProcessing.MbcBand(
                true, MBC_CUTOFFS[1],
                5f, 75f, 2.6f + (boostNormalized * 1.6f), midThreshold, 6f,
                -90f, 1.0f, 0f, midPostGain.coerceAtMost(9.0f)
            )
        )
        mbc.setBand(
            2,
            DynamicsProcessing.MbcBand(
                true, MBC_CUTOFFS[2],
                4f, 65f, 2.4f + (boostNormalized * 1.4f), highThreshold, 6f,
                -90f, 1.0f, 0f, highPostGain.coerceAtMost(8.5f)
            )
        )
        dp.setMbcAllChannelsTo(mbc)

        // Output Brickwall Limiter caps digital peaks just under 0 dBFS to prevent ugly crackling.
        val limiter = DynamicsProcessing.Limiter(
            true,
            settings.limiterEnabled,
            0,
            1.0f,
            55.0f,
            12.0f,
            -0.7f,
            0.0f
        )
        dp.setLimiterAllChannelsTo(limiter)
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
            // Overdrive mode adds up to +800 mB (+8 dB) on top; fallback mode goes up to +1600 mB.
            val maxMillibels = if (isFallback) 1600f else 800f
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
                val strength = ((settings.bassSlamPercent.coerceIn(0, 100) / 100f) * 1000f)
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

    private fun setEffectsEnabled(enabled: Boolean) {
        try {
            dynamicsProcessing?.enabled = enabled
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
            45f, 75f, 120f, 220f, 450f, 900f, 1800f, 3800f, 7500f, 18000f
        )
        val MBC_CUTOFFS = floatArrayOf(180f, 2500f, 20000f)
    }
}
