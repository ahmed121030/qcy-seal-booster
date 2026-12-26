package com.ahmed.qcysealbooster.ads

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import com.ahmed.qcysealbooster.BuildConfig
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Play Store AdMob + UMP Consent controller.
 * Keeps user experience non-intrusive: zero forced popups, only a docked bottom adaptive banner
 * and an optional Rewarded Video to unlock 2 hours completely ad-free.
 */
class PlatformAdController {

    private var activityRef: AppCompatActivity? = null
    private var bannerContainer: FrameLayout? = null
    private var callbacks: AdControllerCallbacks? = null

    private var adView: AdView? = null
    private var rewardedAd: RewardedAd? = null
    private var isLoadingRewarded = false
    private var isBannerLoaded = false
    private var privacyOptionsRequired = false
    private val isMobileAdsInitCalled = AtomicBoolean(false)
    private var isResumed = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val countdownRunnable = object : Runnable {
        override fun run() {
            val activity = activityRef ?: return
            val remaining = getAdFreeRemainingMs(activity)
            notifyPassState()
            if (remaining > 0L && isResumed) {
                mainHandler.postDelayed(this, 1000L)
            } else if (remaining <= 0L && !isBannerLoaded) {
                loadBannerIfAllowed()
            }
        }
    }

    fun attach(
        activity: AppCompatActivity,
        bannerHost: FrameLayout,
        listener: AdControllerCallbacks
    ) {
        activityRef = activity
        bannerContainer = bannerHost
        callbacks = listener

        notifyPassState()
        if (!isAdFreeActive(activity)) {
            bannerHost.visibility = View.INVISIBLE
        } else {
            bannerHost.visibility = View.GONE
            listener.onBannerVisibilityChanged(false, 0)
        }

        requestConsentAndInitialize(activity)
    }

    private fun requestConsentAndInitialize(activity: AppCompatActivity) {
        try {
            val consentInformation = UserMessagingPlatform.getConsentInformation(activity)
            val params = ConsentRequestParameters.Builder()
                .setTagForUnderAgeOfConsent(false)
                .build()

            consentInformation.requestConsentInfoUpdate(
                activity,
                params,
                {
                    if (activity.isFinishing || activity.isDestroyed) return@requestConsentInfoUpdate
                    UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { _ ->
                        if (activity.isFinishing || activity.isDestroyed) return@loadAndShowConsentFormIfRequired
                        privacyOptionsRequired = consentInformation.privacyOptionsRequirementStatus ==
                            ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
                        if (consentInformation.canRequestAds()) {
                            initializeMobileAds(activity)
                        }
                        notifyPassState()
                    }
                },
                {
                    if (consentInformation.canRequestAds()) {
                        initializeMobileAds(activity)
                    }
                }
            )

            if (consentInformation.canRequestAds()) {
                privacyOptionsRequired = consentInformation.privacyOptionsRequirementStatus ==
                    ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
                initializeMobileAds(activity)
            }
        } catch (_: Throwable) {
        }
    }

    private fun initializeMobileAds(activity: AppCompatActivity) {
        if (isMobileAdsInitCalled.compareAndSet(false, true)) {
            val appCtx = activity.applicationContext
            ioScope.launch {
                try {
                    MobileAds.initialize(appCtx) {
                        mainHandler.post {
                            if (activityRef != null && !activity.isFinishing && !activity.isDestroyed) {
                                loadBannerIfAllowed()
                                preloadRewardedAd()
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        } else {
            loadBannerIfAllowed()
            preloadRewardedAd()
        }
    }

    private fun loadBannerIfAllowed() {
        val activity = activityRef ?: return
        val host = bannerContainer ?: return
        if (activity.isFinishing || activity.isDestroyed) return

        if (isAdFreeActive(activity)) {
            destroyBannerOnly()
            return
        }

        if (adView != null) {
            if (isBannerLoaded) {
                host.visibility = View.VISIBLE
                callbacks?.onBannerVisibilityChanged(true, host.height)
            }
            return
        }

        try {
            val dm = activity.resources.displayMetrics
            val adWidthDp = (dm.widthPixels / dm.density).toInt().coerceAtLeast(320)
            val adSize = AdSize.getLargeAnchoredAdaptiveBannerAdSize(activity, adWidthDp)
            val expectedHeightPx = adSize.getHeightInPixels(activity).coerceAtLeast(
                (56f * dm.density).toInt()
            )

            val created = AdView(activity).apply {
                adUnitId = BuildConfig.ADMOB_BANNER_UNIT_ID
                setAdSize(adSize)
                adListener = object : AdListener() {
                    override fun onAdLoaded() {
                        isBannerLoaded = true
                        if (isAdFreeActive(activity)) {
                            destroyBannerOnly()
                            return
                        }
                        host.visibility = View.VISIBLE
                        host.post {
                            val h = maxOf(host.height, expectedHeightPx)
                            callbacks?.onBannerVisibilityChanged(true, h)
                        }
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {
                        isBannerLoaded = false
                        host.visibility = View.GONE
                        callbacks?.onBannerVisibilityChanged(false, 0)
                    }
                }
            }

            host.removeAllViews()
            host.addView(
                created,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            adView = created
            created.loadAd(AdRequest.Builder().build())
        } catch (_: Throwable) {
            host.visibility = View.GONE
            callbacks?.onBannerVisibilityChanged(false, 0)
        }
    }

    private fun preloadRewardedAd() {
        val activity = activityRef ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        if (rewardedAd != null || isLoadingRewarded) return

        isLoadingRewarded = true
        try {
            RewardedAd.load(
                activity,
                BuildConfig.ADMOB_REWARDED_UNIT_ID,
                AdRequest.Builder().build(),
                object : RewardedAdLoadCallback() {
                    override fun onAdLoaded(ad: RewardedAd) {
                        isLoadingRewarded = false
                        rewardedAd = ad
                        notifyPassState()
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {
                        isLoadingRewarded = false
                        rewardedAd = null
                        notifyPassState()
                    }
                }
            )
        } catch (_: Throwable) {
            isLoadingRewarded = false
        }
    }

    fun showRewardedAdFreePass(activity: AppCompatActivity): Boolean {
        val ad = rewardedAd
        if (ad == null) {
            preloadRewardedAd()
            return false
        }
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                rewardedAd = null
                preloadRewardedAd()
                notifyPassState()
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                rewardedAd = null
                preloadRewardedAd()
                notifyPassState()
            }
        }
        ad.show(activity) {
            grantAdFreePass(activity, AD_FREE_PASS_MS)
        }
        return true
    }

    fun showPrivacyOptionsForm(activity: AppCompatActivity, onUnavailable: () -> Unit) {
        try {
            UserMessagingPlatform.showPrivacyOptionsForm(activity) { formError ->
                if (formError != null) {
                    onUnavailable()
                }
                notifyPassState()
            }
        } catch (_: Throwable) {
            onUnavailable()
        }
    }

    private fun grantAdFreePass(context: Context, durationMs: Long) {
        val until = System.currentTimeMillis() + durationMs
        context.getSharedPreferences(PREFS_ADS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_AD_FREE_UNTIL, until)
            .apply()
        destroyBannerOnly()
        notifyPassState("AD_FREE_UNLOCKED")
        mainHandler.removeCallbacks(countdownRunnable)
        mainHandler.postDelayed(countdownRunnable, 1000L)
    }

    private fun destroyBannerOnly() {
        isBannerLoaded = false
        try {
            adView?.destroy()
        } catch (_: Throwable) {
        } finally {
            adView = null
        }
        bannerContainer?.apply {
            removeAllViews()
            visibility = View.GONE
        }
        callbacks?.onBannerVisibilityChanged(false, 0)
    }

    private fun notifyPassState(statusMessage: String? = null) {
        val activity = activityRef ?: return
        val remaining = getAdFreeRemainingMs(activity)
        callbacks?.onAdPassChanged(
            adFreeRemainingMs = remaining,
            rewardedReady = rewardedAd != null,
            privacyOptionsRequired = privacyOptionsRequired,
            statusMessage = statusMessage
        )
    }

    fun onResume() {
        isResumed = true
        try {
            adView?.resume()
        } catch (_: Throwable) {
        }
        val activity = activityRef ?: return
        if (isAdFreeActive(activity)) {
            destroyBannerOnly()
            mainHandler.removeCallbacks(countdownRunnable)
            mainHandler.postDelayed(countdownRunnable, 1000L)
        } else {
            loadBannerIfAllowed()
        }
        notifyPassState()
    }

    fun onPause() {
        isResumed = false
        mainHandler.removeCallbacks(countdownRunnable)
        try {
            adView?.pause()
        } catch (_: Throwable) {
        }
    }

    fun onDestroy() {
        isResumed = false
        mainHandler.removeCallbacks(countdownRunnable)
        destroyBannerOnly()
        rewardedAd = null
        callbacks = null
        activityRef = null
        bannerContainer = null
    }

    private fun isAdFreeActive(context: Context): Boolean = getAdFreeRemainingMs(context) > 0L

    private fun getAdFreeRemainingMs(context: Context): Long {
        val until = context.getSharedPreferences(PREFS_ADS, Context.MODE_PRIVATE)
            .getLong(KEY_AD_FREE_UNTIL, 0L)
        return (until - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    companion object {
        private const val PREFS_ADS = "ocean_bass_studio_ads"
        private const val KEY_AD_FREE_UNTIL = "ad_free_until_epoch_ms"
        private const val AD_FREE_PASS_MS = 2L * 60L * 60L * 1000L
    }
}
