package com.ahmed.qcysealbooster.model

/**
 * Acoustic tuning presets engineered for QCY H3 Lite over-ear headphones.
 * Focuses on warm sub-bass chest pressure, anti-rattle sub-32Hz filtering,
 * anti-harshness upper-mid smoothing (zero "سرسعة"), and binaural immersion.
 */
enum class BoostPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val defaultBoostPercent: Int,
    val defaultBassPercent: Int,
    val defaultImmersionPercent: Int,
    val subBassDb: Float,   // 32 - 58 Hz (clean deep pressure)
    val punchBassDb: Float, // 58 - 95 Hz (tight kick thump)
    val wrapWarmthDb: Float,// 95 - 165 Hz ("inside the song" warmth)
    val lowMidTrimDb: Float,// 165 - 340 Hz (prevents boxy mud)
    val vocalsDb: Float,    // 750 - 1500 Hz (intimate vocal presence)
    val antiHarshDb: Float, // 1500 - 7200 Hz (eliminates harsh "سرسعة")
    val silkAirDb: Float    // 7200 - 16000 Hz (soft warm air)
) {
    HAND_PRESS_SEAL(
        id = "hand_press_seal",
        title = "Hand-Press Seal",
        subtitle = "كأني دايس على السماعة — بيز تقيل وناعم وجوا الأغنية من غير زنة",
        defaultBoostPercent = 225,
        defaultBassPercent = 85,
        defaultImmersionPercent = 45,
        subBassDb = 8.5f,
        punchBassDb = 7.5f,
        wrapWarmthDb = 3.5f,
        lowMidTrimDb = -1.5f,
        vocalsDb = 1.0f,
        antiHarshDb = -2.2f,
        silkAirDb = -0.5f
    ),
    DEEP_IMMERSION(
        id = "deep_immersion",
        title = "Inside Song 3D",
        subtitle = "الأغنية شغالة جواك — إحساس محيطي ودافي حوالين ودنك",
        defaultBoostPercent = 215,
        defaultBassPercent = 75,
        defaultImmersionPercent = 70,
        subBassDb = 7.5f,
        punchBassDb = 6.5f,
        wrapWarmthDb = 4.0f,
        lowMidTrimDb = -1.5f,
        vocalsDb = 1.5f,
        antiHarshDb = -2.0f,
        silkAirDb = 0.0f
    ),
    SUB_QUAKE(
        id = "sub_quake",
        title = "Clean Sub Quake",
        subtitle = "أقصى هزة بيز نضيفة للـ Trap والمهرجانات من غير ما السماعة تزن",
        defaultBoostPercent = 240,
        defaultBassPercent = 100,
        defaultImmersionPercent = 35,
        subBassDb = 9.5f,
        punchBassDb = 8.5f,
        wrapWarmthDb = 3.0f,
        lowMidTrimDb = -2.0f,
        vocalsDb = 0.5f,
        antiHarshDb = -2.5f,
        silkAirDb = -0.5f
    ),
    CLEAN_LOUDNESS(
        id = "clean_loudness",
        title = "Clean 300% Loud",
        subtitle = "أعلى صوت نضيف ومليان من غير سرسعة في الودن",
        defaultBoostPercent = 285,
        defaultBassPercent = 65,
        defaultImmersionPercent = 30,
        subBassDb = 6.0f,
        punchBassDb = 5.5f,
        wrapWarmthDb = 2.5f,
        lowMidTrimDb = -1.5f,
        vocalsDb = 2.0f,
        antiHarshDb = -1.5f,
        silkAirDb = 0.5f
    ),
    CUSTOM(
        id = "custom",
        title = "Custom EQ",
        subtitle = "تحكم يدوي كامل في كل الترددات",
        defaultBoostPercent = 225,
        defaultBassPercent = 85,
        defaultImmersionPercent = 45,
        subBassDb = 8.5f,
        punchBassDb = 7.5f,
        wrapWarmthDb = 3.5f,
        lowMidTrimDb = -1.5f,
        vocalsDb = 1.0f,
        antiHarshDb = -2.0f,
        silkAirDb = -0.5f
    );

    companion object {
        fun fromId(id: String?): BoostPreset =
            entries.firstOrNull { it.id == id } ?: HAND_PRESS_SEAL
    }
}
