package com.ahmed.qcysealbooster.model

/**
 * Built-in acoustic tuning presets tailored for QCY H3 Lite over-ear Bluetooth headphones.
 */
enum class BoostPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val defaultBoostPercent: Int,
    val defaultBassPercent: Int,
    val subBassDb: Float,   // ~45 Hz
    val punchBassDb: Float, // ~80 Hz
    val warmthDb: Float,    // ~220 Hz
    val mudCutDb: Float,    // ~450 Hz (reduces boxiness)
    val vocalsDb: Float,    // ~2 kHz
    val airDb: Float        // ~8 kHz+
) {
    HAND_PRESS_SEAL(
        id = "hand_press_seal",
        title = "Hand-Press 300%",
        subtitle = "كأني دايس على السماعة — أقصى عزل وخبطة",
        defaultBoostPercent = 270,
        defaultBassPercent = 90,
        subBassDb = 11.5f,
        punchBassDb = 10.0f,
        warmthDb = 3.5f,
        mudCutDb = -2.5f,
        vocalsDb = 2.5f,
        airDb = 2.5f
    ),
    MAX_LOUDNESS(
        id = "max_loudness",
        title = "300% Max Loudness",
        subtitle = "أعلى صوت مسموح مع حماية Limiter",
        defaultBoostPercent = 300,
        defaultBassPercent = 65,
        subBassDb = 7.5f,
        punchBassDb = 7.0f,
        warmthDb = 2.0f,
        mudCutDb = -2.0f,
        vocalsDb = 4.0f,
        airDb = 3.5f
    ),
    SUB_QUAKE(
        id = "sub_quake",
        title = "Sub-Bass Quake",
        subtitle = "تركيز كامل على الـ Sub-Bass والـ Trap/Mahraganat",
        defaultBoostPercent = 250,
        defaultBassPercent = 100,
        subBassDb = 13.0f,
        punchBassDb = 11.0f,
        warmthDb = 2.5f,
        mudCutDb = -3.0f,
        vocalsDb = 1.0f,
        airDb = 2.0f
    ),
    QCY_CLARITY(
        id = "qcy_clarity",
        title = "QCY H3 Balanced",
        subtitle = "صوت نضيف ومتوازن لـ QCY H3 Lite",
        defaultBoostPercent = 210,
        defaultBassPercent = 55,
        subBassDb = 6.5f,
        punchBassDb = 5.5f,
        warmthDb = 1.0f,
        mudCutDb = -2.0f,
        vocalsDb = 3.0f,
        airDb = 3.0f
    ),
    CUSTOM(
        id = "custom",
        title = "Custom EQ",
        subtitle = "تعديل يدوي كامل لكل الترددات",
        defaultBoostPercent = 240,
        defaultBassPercent = 80,
        subBassDb = 9.0f,
        punchBassDb = 8.0f,
        warmthDb = 2.0f,
        mudCutDb = -1.5f,
        vocalsDb = 2.5f,
        airDb = 2.0f
    );

    companion object {
        fun fromId(id: String?): BoostPreset =
            entries.firstOrNull { it.id == id } ?: HAND_PRESS_SEAL
    }
}
