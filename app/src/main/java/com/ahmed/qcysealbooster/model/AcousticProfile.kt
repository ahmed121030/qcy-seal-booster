package com.ahmed.qcysealbooster.model

import androidx.annotation.StringRes
import com.ahmed.qcysealbooster.R

/**
 * Hardware acoustic compensation curves tailored to common listening setups
 * without relying on third-party trademarked hardware names.
 */
enum class AcousticProfile(
    val id: String,
    @StringRes val titleRes: Int,
    @StringRes val hintRes: Int,
    val subOffsetDb: Float,
    val punchOffsetDb: Float,
    val warmthOffsetDb: Float,
    val vocalsOffsetDb: Float,
    val upperOffsetDb: Float,
    val airOffsetDb: Float,
    val recommendedBoostPercent: Int,
    val recommendedBassPercent: Int,
    val recommendedDepthPercent: Int
) {
    OVER_EAR_ANC(
        id = "over_ear_anc",
        titleRes = R.string.profile_over_ear_title,
        hintRes = R.string.profile_over_ear_hint,
        subOffsetDb = 0.0f,
        punchOffsetDb = 0.0f,
        warmthOffsetDb = 0.0f,
        vocalsOffsetDb = 0.0f,
        upperOffsetDb = 0.0f,
        airOffsetDb = 0.0f,
        recommendedBoostPercent = 240,
        recommendedBassPercent = 65,
        recommendedDepthPercent = 75
    ),
    IN_EAR_TWS(
        id = "in_ear_tws",
        titleRes = R.string.profile_in_ear_title,
        hintRes = R.string.profile_in_ear_hint,
        subOffsetDb = 0.8f,
        punchOffsetDb = 0.3f,
        warmthOffsetDb = 0.6f,
        vocalsOffsetDb = 0.2f,
        upperOffsetDb = -1.0f,
        airOffsetDb = -0.8f,
        recommendedBoostPercent = 220,
        recommendedBassPercent = 62,
        recommendedDepthPercent = 72
    ),
    PHONE_SPEAKER(
        id = "phone_speaker",
        titleRes = R.string.profile_speaker_title,
        hintRes = R.string.profile_speaker_hint,
        subOffsetDb = -2.5f,
        punchOffsetDb = 1.4f,
        warmthOffsetDb = 1.2f,
        vocalsOffsetDb = 1.5f,
        upperOffsetDb = 0.6f,
        airOffsetDb = 0.5f,
        recommendedBoostPercent = 320,
        recommendedBassPercent = 45,
        recommendedDepthPercent = 25
    ),
    STUDIO_FLAT(
        id = "studio_flat",
        titleRes = R.string.profile_studio_title,
        hintRes = R.string.profile_studio_hint,
        subOffsetDb = -1.2f,
        punchOffsetDb = -0.8f,
        warmthOffsetDb = -0.5f,
        vocalsOffsetDb = 0.5f,
        upperOffsetDb = 1.0f,
        airOffsetDb = 1.2f,
        recommendedBoostPercent = 180,
        recommendedBassPercent = 45,
        recommendedDepthPercent = 40
    );

    companion object {
        fun fromId(id: String?): AcousticProfile =
            entries.firstOrNull { it.id == id } ?: OVER_EAR_ANC
    }
}
