package com.ahmed.qcysealbooster.model

/**
 * Full configuration and live runtime state shared between BoostForegroundService and MainActivity.
 */
data class BoostSettings(
    val masterEnabled: Boolean = false,
    val boostPercent: Int = 225,          // 100..300
    val bassSlamPercent: Int = 85,        // 0..100
    val immersionPercent: Int = 45,       // 0..100 (binaural wrap-around stage)
    val preset: BoostPreset = BoostPreset.HAND_PRESS_SEAL,
    val limiterEnabled: Boolean = true,
    val rawOverdriveEnabled: Boolean = false,
    val globalMixEnabled: Boolean = true,
    val customSubBassDb: Float = 8.5f,    // -4..+10
    val customPunchDb: Float = 7.5f,      // -4..+9.5
    val customWarmthDb: Float = 3.5f,     // -4..+7
    val customVocalsDb: Float = 1.0f,     // -6..+6
    val customAirDb: Float = -0.5f        // -6..+5
) {
    /**
     * Resolves 10 Pre-EQ band gains for cutoff frequencies:
     * [32, 58, 95, 165, 340, 750, 1500, 3400, 7200, 16000 Hz].
     *
     * Note how 0-32 Hz receives a clean -3.5 dB anti-rattle cut so closed-back 40mm
     * Bluetooth drivers never buzz, while 1500-7200 Hz receives smooth attenuation to
     * remove harsh sibilance ("سرسعة") and replicate physical earcup seal warmth.
     */
    fun resolveTenBandGainsDb(): FloatArray {
        val bassScale = 0.25f + (bassSlamPercent.coerceIn(0, 100) / 100f) * 0.75f
        val sub = if (preset == BoostPreset.CUSTOM) customSubBassDb else preset.subBassDb
        val punch = if (preset == BoostPreset.CUSTOM) customPunchDb else preset.punchBassDb
        val wrap = if (preset == BoostPreset.CUSTOM) customWarmthDb else preset.wrapWarmthDb
        val mudTrim = preset.lowMidTrimDb
        val vocals = if (preset == BoostPreset.CUSTOM) customVocalsDb else preset.vocalsDb
        val antiHarsh = preset.antiHarshDb
        val air = if (preset == BoostPreset.CUSTOM) customAirDb else preset.silkAirDb

        val scaledSub = (sub * bassScale).coerceIn(-4f, 10.0f)
        val scaledPunch = (punch * bassScale).coerceIn(-4f, 9.5f)
        val scaledWrap = (wrap * (0.5f + 0.5f * bassScale)).coerceIn(-4f, 7.0f)

        return floatArrayOf(
            -3.5f,                                         // 0-32 Hz: sub-sonic driver rattle cut
            scaledSub,                                     // 32-58 Hz: deep chest sub-bass
            scaledPunch,                                   // 58-95 Hz: tight kick seal slam
            scaledWrap,                                    // 95-165 Hz: warm head-wrap body
            mudTrim.coerceIn(-4f, 3f),                     // 165-340 Hz: clean low-mid
            (vocals * 0.4f).coerceIn(-4f, 4f),             // 340-750 Hz: natural lower vocals
            vocals.coerceIn(-6f, 6f),                      // 750-1500 Hz: intimate vocal core
            antiHarsh.coerceIn(-5f, 3f),                   // 1500-3400 Hz: anti-pierce smoothing
            ((antiHarsh * 0.75f) + (air * 0.25f)).coerceIn(-5f, 3f), // 3400-7200 Hz: anti-sarsaa
            air.coerceIn(-6f, 5f)                          // 7200-16000 Hz: soft silk air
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
    val testAudioSourceLabel: String = "Built-in Deep Seal Groove"
)
