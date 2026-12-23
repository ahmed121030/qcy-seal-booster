package com.ahmed.qcysealbooster.model

/**
 * Full configuration and live runtime state shared between BoostForegroundService and MainActivity.
 */
data class BoostSettings(
    val masterEnabled: Boolean = false,
    val boostPercent: Int = 215,          // 100..300
    val bassSlamPercent: Int = 65,        // 0..100 (felt sub-weight)
    val oceanDepthPercent: Int = 75,      // 0..100 (underwater silk absorption + liquid body)
    val immersionPercent: Int = 65,       // 0..100 (binaural wrap-around stage)
    val preset: BoostPreset = BoostPreset.OCEAN_IMMERSION,
    val limiterEnabled: Boolean = true,
    val rawOverdriveEnabled: Boolean = false,
    val globalMixEnabled: Boolean = true,
    val customSubBassDb: Float = 6.0f,    // -4..+9
    val customPunchDb: Float = 4.2f,      // -4..+8
    val customWarmthDb: Float = 3.5f,     // -4..+7
    val customVocalsDb: Float = 0.5f,     // -6..+6
    val customAirDb: Float = -5.2f        // -8..+4
) {
    /**
     * Resolves 10 Pre-EQ band gains for cutoff frequencies:
     * [30, 55, 95, 175, 350, 750, 1500, 2800, 5500, 12000 Hz].
     *
     * Note how Ocean Depth smoothly rolls off upper-mids & highs (2.8 - 12 kHz) while
     * keeping 95 - 350 Hz warm and connected, producing an enveloping underwater feel where
     * sub-bass (30 - 55 Hz) is felt gently as physical depth rather than a loud kick spike.
     */
    fun resolveTenBandGainsDb(): FloatArray {
        val bassScale = 0.20f + (bassSlamPercent.coerceIn(0, 100) / 100f) * 0.80f
        val depthNorm = oceanDepthPercent.coerceIn(0, 100) / 100f

        val sub = if (preset == BoostPreset.CUSTOM) customSubBassDb else preset.subBassDb
        val punch = if (preset == BoostPreset.CUSTOM) customPunchDb else preset.punchBassDb
        val wrap = if (preset == BoostPreset.CUSTOM) customWarmthDb else preset.wrapWarmthDb
        val body = preset.lowMidBodyDb
        val vocals = if (preset == BoostPreset.CUSTOM) customVocalsDb else preset.vocalsDb
        val upperBase = preset.upperSmoothDb
        val airBase = if (preset == BoostPreset.CUSTOM) customAirDb else preset.oceanAirDb

        val scaledSub = (sub * bassScale).coerceIn(-4f, 9.0f)
        val scaledPunch = (punch * bassScale).coerceIn(-4f, 8.0f)
        val scaledWrap = (wrap * (0.55f + 0.45f * bassScale) + depthNorm * 0.8f).coerceIn(-4f, 7.5f)
        val scaledBody = (body + (depthNorm - 0.5f) * 1.4f).coerceIn(-3f, 4.0f)

        // Ocean Depth adds smooth underwater high-frequency absorption without muddying vocals.
        val depthUpperOffset = -(depthNorm * 2.2f)
        val depthAirOffset = -(depthNorm * 3.0f)

        val upperSmooth = if (preset == BoostPreset.CUSTOM) {
            (-1.2f + depthUpperOffset).coerceIn(-6.5f, 2f)
        } else {
            (upperBase * (0.4f + 0.6f * depthNorm)).coerceIn(-6.5f, 2f)
        }

        val silkAir = if (preset == BoostPreset.CUSTOM) {
            (airBase).coerceIn(-8.5f, 4f)
        } else {
            (airBase * (0.35f + 0.65f * depthNorm) + depthAirOffset * 0.25f).coerceIn(-8.5f, 4f)
        }

        val midAir = ((upperSmooth * 0.45f) + (silkAir * 0.55f)).coerceIn(-7.5f, 3f)

        return floatArrayOf(
            -2.5f,                                         // 0-30 Hz: sub-sonic rattle guard
            scaledSub,                                     // 30-55 Hz: deep invisible ocean sub-weight
            scaledPunch,                                   // 55-95 Hz: gentle kick foundation
            scaledWrap,                                    // 95-175 Hz: warm liquid surround body
            scaledBody,                                    // 175-350 Hz: enveloping inside-head fullness
            (vocals * 0.5f + depthNorm * 0.4f).coerceIn(-3f, 4f), // 350-750 Hz: natural body
            vocals.coerceIn(-6f, 6f),                      // 750-1500 Hz: intimate vocal core
            upperSmooth,                                   // 1500-2800 Hz: velvet edge smoothing
            midAir,                                        // 2800-5500 Hz: underwater sibilance melt
            silkAir                                        // 5500-12000 Hz: deep ocean high roll-off
        )
    }
}

data class ActiveSessionStatus(
    val sessionId: Int,
    val packageName: String,
    val engineLabel: String,
    val active: Boolean
)

data class BoostRuntimeStatus(
    val serviceRunning: Boolean = false,
    val connectedOutputName: String = "Checking audio output...",
    val isBluetoothHeadset: Boolean = false,
    val mediaVolumePercent: Int = 0,
    val sessions: List<ActiveSessionStatus> = emptyList(),
    val testAudioPlaying: Boolean = false,
    val testAudioSourceLabel: String = "Built-in Deep Ocean Groove"
)
