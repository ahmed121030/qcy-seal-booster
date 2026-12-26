package com.ahmed.qcysealbooster.model

import androidx.annotation.StringRes
import com.ahmed.qcysealbooster.R

/**
 * Acoustic tuning presets engineered for closed-back over-ear headphones, earbuds, and clean gain.
 */
enum class BoostPreset(
    val id: String,
    @StringRes val titleRes: Int,
    @StringRes val subtitleRes: Int,
    val title: String,
    val subtitle: String,
    val defaultBoostPercent: Int,
    val defaultBassPercent: Int,
    val defaultOceanDepthPercent: Int,
    val defaultImmersionPercent: Int,
    val defaultSpeed: Float,
    val defaultReverbPercent: Int,
    val subBassDb: Float,    // 30 - 55 Hz (deep invisible chest weight)
    val punchBassDb: Float,  // 55 - 95 Hz (gentle kick foundation)
    val wrapWarmthDb: Float, // 95 - 175 Hz (warm liquid body)
    val lowMidBodyDb: Float, // 175 - 350 Hz (fullness & inside-head closeness)
    val vocalsDb: Float,     // 750 - 1500 Hz (intimate voice core)
    val upperSmoothDb: Float,// 1500 - 5500 Hz (silk smoothing)
    val oceanAirDb: Float    // 5500 - 12000 Hz (underwater silk roll-off)
) {
    OCEAN_IMMERSION(
        id = "ocean_immersion",
        titleRes = R.string.preset_ocean_title,
        subtitleRes = R.string.preset_ocean_sub,
        title = "Ocean Depth",
        subtitle = "Submerged warm acoustics — deep chest weight with silky softened highs",
        defaultBoostPercent = 240,
        defaultBassPercent = 65,
        defaultOceanDepthPercent = 75,
        defaultImmersionPercent = 65,
        defaultSpeed = 1.0f,
        defaultReverbPercent = 0,
        subBassDb = 6.0f,
        punchBassDb = 4.2f,
        wrapWarmthDb = 3.5f,
        lowMidBodyDb = 1.5f,
        vocalsDb = 0.5f,
        upperSmoothDb = -3.2f,
        oceanAirDb = -5.2f
    ),
    SLOWED_REVERB(
        id = "slowed_reverb",
        titleRes = R.string.preset_slowed_title,
        subtitleRes = R.string.preset_slowed_sub,
        title = "Slowed + Reverb",
        subtitle = "Dreamy slowed pitch with wide stereo ocean hall reverb for your playlists",
        defaultBoostPercent = 230,
        defaultBassPercent = 70,
        defaultOceanDepthPercent = 82,
        defaultImmersionPercent = 75,
        defaultSpeed = 0.82f,
        defaultReverbPercent = 72,
        subBassDb = 6.5f,
        punchBassDb = 4.0f,
        wrapWarmthDb = 4.0f,
        lowMidBodyDb = 1.8f,
        vocalsDb = 0.5f,
        upperSmoothDb = -3.8f,
        oceanAirDb = -6.0f
    ),
    HAND_PRESS_SEAL(
        id = "hand_press_seal",
        titleRes = R.string.preset_seal_title,
        subtitleRes = R.string.preset_seal_sub,
        title = "Hand-Press Seal",
        subtitle = "Simulates tight ear-cup isolation with close, punchy sub-bass resonance",
        defaultBoostPercent = 260,
        defaultBassPercent = 82,
        defaultOceanDepthPercent = 50,
        defaultImmersionPercent = 50,
        defaultSpeed = 1.0f,
        defaultReverbPercent = 0,
        subBassDb = 7.5f,
        punchBassDb = 6.0f,
        wrapWarmthDb = 3.8f,
        lowMidBodyDb = 0.5f,
        vocalsDb = 1.0f,
        upperSmoothDb = -2.2f,
        oceanAirDb = -2.8f
    ),
    SUBTLE_WEIGHT(
        id = "subtle_weight",
        titleRes = R.string.preset_subtle_title,
        subtitleRes = R.string.preset_subtle_sub,
        title = "Invisible Sub Weight",
        subtitle = "Clean low-end weight that stays deep without muddying vocals",
        defaultBoostPercent = 220,
        defaultBassPercent = 55,
        defaultOceanDepthPercent = 60,
        defaultImmersionPercent = 55,
        defaultSpeed = 1.0f,
        defaultReverbPercent = 0,
        subBassDb = 5.5f,
        punchBassDb = 3.2f,
        wrapWarmthDb = 2.8f,
        lowMidBodyDb = 1.2f,
        vocalsDb = 1.0f,
        upperSmoothDb = -2.5f,
        oceanAirDb = -3.8f
    ),
    CLEAN_LOUDNESS(
        id = "clean_loudness",
        titleRes = R.string.preset_loud_title,
        subtitleRes = R.string.preset_loud_sub,
        title = "1000% Max Clean",
        subtitle = "High headroom loudness with soft-cushion limiter preventing buzz & clipping",
        defaultBoostPercent = 720,
        defaultBassPercent = 62,
        defaultOceanDepthPercent = 20,
        defaultImmersionPercent = 35,
        defaultSpeed = 1.0f,
        defaultReverbPercent = 0,
        subBassDb = 5.2f,
        punchBassDb = 4.6f,
        wrapWarmthDb = 2.2f,
        lowMidBodyDb = -0.5f,
        vocalsDb = 1.8f,
        upperSmoothDb = -1.2f,
        oceanAirDb = 0.0f
    ),
    CUSTOM(
        id = "custom",
        titleRes = R.string.preset_custom_title,
        subtitleRes = R.string.preset_custom_sub,
        title = "Custom EQ",
        subtitle = "Full manual control over all 5 frequency zones, speed, and reverb",
        defaultBoostPercent = 240,
        defaultBassPercent = 65,
        defaultOceanDepthPercent = 75,
        defaultImmersionPercent = 65,
        defaultSpeed = 1.0f,
        defaultReverbPercent = 0,
        subBassDb = 6.0f,
        punchBassDb = 4.2f,
        wrapWarmthDb = 3.5f,
        lowMidBodyDb = 1.5f,
        vocalsDb = 0.5f,
        upperSmoothDb = -3.2f,
        oceanAirDb = -5.2f
    );

    companion object {
        fun fromId(id: String?): BoostPreset =
            entries.firstOrNull { it.id == id } ?: OCEAN_IMMERSION
    }
}
