package com.ahmed.qcysealbooster.ads

/**
 * UI callbacks delivered by the distribution-specific ad controller.
 */
interface AdControllerCallbacks {
    fun onAdPassChanged(
        adFreeRemainingMs: Long,
        rewardedReady: Boolean,
        privacyOptionsRequired: Boolean,
        statusMessage: String? = null
    )

    fun onBannerVisibilityChanged(visible: Boolean, bannerHeightPx: Int)
}
