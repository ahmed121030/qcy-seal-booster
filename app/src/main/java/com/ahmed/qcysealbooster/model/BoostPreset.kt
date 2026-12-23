package com.ahmed.qcysealbooster.model

/**
 * Acoustic tuning presets engineered for QCY H3 Lite over-ear Bluetooth headphones.
 * v3.0 introduces "Ocean Depth" psychoacoustic tuning: warm enveloping liquid body,
 * subtle sub-weight felt rather than loudly heard, and smooth underwater treble absorption.
 */
enum class BoostPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val defaultBoostPercent: Int,
    val defaultBassPercent: Int,
    val defaultOceanDepthPercent: Int,
    val defaultImmersionPercent: Int,
    val subBassDb: Float,    // 30 - 55 Hz (deep invisible chest weight)
    val punchBassDb: Float,  // 55 - 95 Hz (gentle kick foundation, never overly boomy)
    val wrapWarmthDb: Float, // 95 - 175 Hz (warm liquid body connecting bass into track)
    val lowMidBodyDb: Float, // 175 - 350 Hz (fullness & closeness inside head)
    val vocalsDb: Float,     // 750 - 1500 Hz (intimate voice presence)
    val upperSmoothDb: Float,// 1500 - 5500 Hz (silk smoothing)
    val oceanAirDb: Float    // 5500 - 16000 Hz (underwater silk roll-off)
) {
    OCEAN_IMMERSION(
        id = "ocean_immersion",
        title = "Ocean Depth — بحر",
        subtitle = "كأنك جوا الأغنية تحت المية — عمق دافي وبيز تحس بيه بنعومة من غير ما يبان",
        defaultBoostPercent = 215,
        defaultBassPercent = 65,
        defaultOceanDepthPercent = 75,
        defaultImmersionPercent = 65,
        subBassDb = 6.0f,
        punchBassDb = 4.2f,
        wrapWarmthDb = 3.5f,
        lowMidBodyDb = 1.5f,
        vocalsDb = 0.5f,
        upperSmoothDb = -3.2f,
        oceanAirDb = -5.2f
    ),
    HAND_PRESS_SEAL(
        id = "hand_press_seal",
        title = "Hand-Press Seal",
        subtitle = "كأني دايس على السماعة — عزل دافي وضغط بيز قريب للودن",
        defaultBoostPercent = 225,
        defaultBassPercent = 80,
        defaultOceanDepthPercent = 50,
        defaultImmersionPercent = 50,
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
        title = "Invisible Sub Weight",
        subtitle = "بيز خفي يتحس من غير ما يغطي على الغنا — رايق وعميق",
        defaultBoostPercent = 205,
        defaultBassPercent = 55,
        defaultOceanDepthPercent = 60,
        defaultImmersionPercent = 55,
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
        title = "Clean Loudness",
        subtitle = "صوت عالي ونضيف ومفتوح من غير زنة أو سرسعة",
        defaultBoostPercent = 275,
        defaultBassPercent = 60,
        defaultOceanDepthPercent = 20,
        defaultImmersionPercent = 35,
        subBassDb = 5.0f,
        punchBassDb = 4.5f,
        wrapWarmthDb = 2.0f,
        lowMidBodyDb = -0.5f,
        vocalsDb = 1.8f,
        upperSmoothDb = -1.2f,
        oceanAirDb = 0.0f
    ),
    CUSTOM(
        id = "custom",
        title = "Custom EQ",
        subtitle = "تعديل يدوي كامل لكل الترددات وعمق البحر",
        defaultBoostPercent = 215,
        defaultBassPercent = 65,
        defaultOceanDepthPercent = 75,
        defaultImmersionPercent = 65,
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
