package com.ahmed.qcysealbooster.ads

import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity

/**
 * Clean zero-ad no-op implementation for the Personal build flavor.
 */
class PlatformAdController {

    fun attach(
        activity: AppCompatActivity,
        bannerHost: FrameLayout,
        listener: AdControllerCallbacks
    ) {
        bannerHost.visibility = View.GONE
        listener.onBannerVisibilityChanged(visible = false, bannerHeightPx = 0)
        listener.onAdPassChanged(
            adFreeRemainingMs = 0L,
            rewardedReady = false,
            privacyOptionsRequired = false
        )
    }

    fun showRewardedAdFreePass(activity: AppCompatActivity): Boolean = false

    fun showPrivacyOptionsForm(activity: AppCompatActivity, onUnavailable: () -> Unit) {
        onUnavailable()
    }

    fun onResume() = Unit

    fun onPause() = Unit

    fun onDestroy() = Unit
}
