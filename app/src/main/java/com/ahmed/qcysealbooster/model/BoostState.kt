package com.ahmed.qcysealbooster.model

/**
 * Full configuration and live runtime state shared between BoostForegroundService and MainActivity.
 */
data class BoostSettings(
    val masterEnabled: Boolean = false,
    val boostPercent: Int = 270,          // 100..300
    val bassSlamPercent: Int = 90,        // 0..100
    val preset: BoostPreset = BoostPreset.HAND_PRESS_SEAL,
    val limiterEnabled: Boolean = true,
    val rawOverdriveEnabled: Boolean = false,
    val globalMixEnabled: Boolean = true,
    val customSubBassDb: Float = 9.0f,    // -6..+13
    val customPunchDb: Float = 8.0f,      // -6..+12
    val customWarmthDb: Float = 2.0f,     // -6..+10
    val customVocalsDb: Float = 2.5f,     // -6..+10
    val customAirDb: Float = 2.0f         // -6..+10
) {
    /**
     * Resolves the 10-band EQ gains (45, 75, 120, 220, 450, 900, 1800, 3800, 7500, 18000 Hz)
     * from either the active preset or the user's custom 5-zone sliders, scaled by Bass Slam.
     */
    fun resolveTenBandGainsDb(): FloatArray {
        val bassScale = 0.35f + (bassSlamPercent.coerceIn(0, 100) / 100f) * 0.65f
        val sub = if (preset == BoostPreset.CUSTOM) customSubBassDb else preset.subBassDb
        val punch = if (preset == BoostPreset.CUSTOM) customPunchDb else preset.punchBassDb
        val warmth = if (preset == BoostPreset.CUSTOM) customWarmthDb else preset.warmthDb
        val mud = preset.mudCutDb
        val vocals = if (preset == BoostPreset.CUSTOM) customVocalsDb else preset.vocalsDb
        val air = if (preset == BoostPreset.CUSTOM) customAirDb else preset.airDb

        val scaledSub = (sub * bassScale).coerceIn(-8f, 14f)
        val scaledPunch = (punch * bassScale).coerceIn(-8f, 13f)

        return floatArrayOf(
            scaledSub,
            scaledPunch,
            ((scaledPunch * 0.65f) + (warmth * 0.35f)).coerceIn(-8f, 12f),
            warmth.coerceIn(-8f, 10f),
            mud.coerceIn(-8f, 8f),
            (vocals * 0.35f).coerceIn(-6f, 8f),
            vocals.coerceIn(-6f, 10f),
            ((vocals * 0.6f) + (air * 0.4f)).coerceIn(-6f, 10f),
            air.coerceIn(-6f, 10f),
            (air * 0.85f).coerceIn(-6f, 10f)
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
    val testAudioSourceLabel: String = "Built-in 808 Bass Groove"
)
