package com.ahmed.qcysealbooster

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.ahmed.qcysealbooster.ads.AdControllerCallbacks
import com.ahmed.qcysealbooster.ads.PlatformAdController
import com.ahmed.qcysealbooster.audio.BoostForegroundService
import com.ahmed.qcysealbooster.audio.BoostRepository
import com.ahmed.qcysealbooster.audio.LocalMusicScanner
import com.ahmed.qcysealbooster.audio.MediaSessionListenerService
import com.ahmed.qcysealbooster.audio.PlaylistStore
import com.ahmed.qcysealbooster.databinding.ActivityMainBinding
import com.ahmed.qcysealbooster.model.AcousticProfile
import com.ahmed.qcysealbooster.model.BoostPreset
import com.ahmed.qcysealbooster.model.BoostRuntimeStatus
import com.ahmed.qcysealbooster.model.BoostSettings
import com.ahmed.qcysealbooster.model.LocalAudioTrack
import com.ahmed.qcysealbooster.model.LocalPlaylist
import com.ahmed.qcysealbooster.model.PlaylistRepeatMode
import com.ahmed.qcysealbooster.ui.GlassRenderData
import com.ahmed.qcysealbooster.ui.LiquidPillSlider
import com.ahmed.qcysealbooster.ui.ParallelGlassCoordinator
import com.ahmed.qcysealbooster.ui.SliderEffectStyle
import com.ahmed.qcysealbooster.ui.SpotifyPlaylistAdapter
import com.ahmed.qcysealbooster.ui.StudioDialogs
import com.example.liquidglass.GlassAccessibilityMode
import com.example.liquidglass.GlassMaterial
import com.example.liquidglass.LiquidGlassButton
import com.example.liquidglass.LiquidGlassChip
import com.example.liquidglass.LiquidGlassListItem
import com.example.liquidglass.LiquidGlassView
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var glassPanels: List<LiquidGlassView>
    private lateinit var sliderGlasses: List<LiquidGlassView>
    private lateinit var glassButtons: List<LiquidGlassButton>
    private lateinit var optionItems: List<LiquidGlassListItem>
    private lateinit var pillSliders: List<LiquidPillSlider>
    private lateinit var playlistAdapter: SpotifyPlaylistAdapter

    private var isProgrammaticUiUpdate = false
    private var lastRenderedTrackIds: List<Long> = emptyList()
    private var lastPlaylistSignature: String = ""
    private var searchQuery: String = ""
    private var matchedLocalTrack: LocalAudioTrack? = null
    private var lastAppliedGlassEnabled: Boolean? = null
    private var activeVisibleGlassCount = 0
    private var totalGlassCount = 0
    private val glQuadScratch = FloatArray(GlassRenderData.MAX_GLASS_QUADS * GlassRenderData.STRIDE)
    private val glStageLoc = IntArray(2)
    private val glViewLoc = IntArray(2)
    private val glClipLoc = IntArray(2)
    private var preDrawListener: ViewTreeObserver.OnPreDrawListener? = null
    private var globalLayoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null
    private var glQuadsDirty = true
    private var glassCacheDirty = true
    private var glAnimUntilMs = 0L
    private var lastViewportScrollY = Int.MIN_VALUE
    private var lastViewportHScrollX = Int.MIN_VALUE
    private var detectedDisplayHz = 60
    private var activeToast: Toast? = null
    private val adController = PlatformAdController()
    private var sysBarsLeft = 0
    private var sysBarsTop = 0
    private var sysBarsRight = 0
    private var sysBarsBottom = 0
    private var currentBannerHeightPx = 0
    private var abTouchDownMs = 0L
    private var isAbBypassNow = false
    private val postLayoutSyncRunnable = Runnable {
        if (isFinishing || isDestroyed) return@Runnable
        glassCacheDirty = true
        glQuadsDirty = true
        if (isUsingGlPipeline()) {
            syncGlGlassQuads()
        } else if (BoostRepository.settings.value.liquidGlassEnabled) {
            updateVisibleGlassViewport()
        }
    }

    private data class CachedGlassEntry(
        val view: LiquidGlassView,
        val isChip: Boolean,
        val inHorizontalScroll: Boolean,
        val baseLeft: Float,
        val baseTop: Float,
        val width: Float,
        val height: Float,
        val metrics: GlassRenderData.AdaptiveLensMetrics
    )

    private val cachedGlassEntries = ArrayList<CachedGlassEntry>(64)
    private val sliderBaseTops = FloatArray(16)
    private val sliderBaseBottoms = FloatArray(16)
    private var meterBaseTop = 0f
    private var meterBaseBottom = 0f
    private var hClipLeft = 0f
    private var hClipRight = 0f

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Service works regardless; notification displays when granted */ }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            scanDeviceMusicLibrary()
        }
    }

    private val pickAudioLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            }
            val displayName = resolveDisplayName(uri) ?: "Local Song"
            BoostForegroundService.playCustomTrack(this, uri, displayName)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        )
        WindowCompat.setDecorFitsSystemWindows(window, false)
        installCrashRecorder()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        requestMaxRefreshRate()
        showLastCrashIfAny()

        if (!BuildConfig.ENABLE_ADS) {
            binding.cardAdFreePass.visibility = View.GONE
            binding.btnAdPrivacy.visibility = View.GONE
            binding.adBannerDock.visibility = View.GONE
        }

        applyEdgeToEdgePadding()
        setupLiquidGlassSystem()
        setupPlaylistRecyclerView()
        animateEntranceCards()
        configureSliders()

        BoostRepository.ensureInitialized(this)
        val savedPlaylists = PlaylistStore.loadPlaylists(this)
        BoostRepository.updateRuntime { it.copy(playlists = savedPlaylists) }
        requestNotificationPermissionIfNeeded()

        setupListeners()
        observeState()
        attachAdsController()

        BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_START_OR_SYNC)
        handleIncomingAudioIntent(intent)
        refreshBackgroundAndLibrary()
        if (BuildConfig.IS_PLAY_STORE && !BoostRepository.hasCompletedOnboarding(this)) {
            binding.rootStage.post { openOnboardingDialog() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingAudioIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        requestMaxRefreshRate()
        adController.onResume()
        BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_REFRESH_STATUS)
        refreshBackgroundAndLibrary()
        val usingGl = isUsingGlPipeline()
        binding.liquidBackdrop.setWindowPaused(usingGl)
        binding.glGlassStage.setWindowPaused(!usingGl)
        binding.boostMeter.setWindowPaused(false)
        pillSliders.forEach { it.setWindowPaused(false) }
        glQuadsDirty = true
        binding.scrollRoot.post {
            updateVisibleGlassViewport()
            if (usingGl) {
                glQuadsDirty = false
                syncGlGlassQuads()
            }
        }
    }

    override fun onPause() {
        adController.onPause()
        if (abTouchDownMs > 0L) {
            abTouchDownMs = 0L
            BoostForegroundService.setAbBypass(this, false)
        }
        binding.liquidBackdrop.setWindowPaused(true)
        binding.glGlassStage.setWindowPaused(true)
        binding.boostMeter.setWindowPaused(true)
        pillSliders.forEach { it.setWindowPaused(true) }
        super.onPause()
    }

    override fun onDestroy() {
        adController.onDestroy()
        binding.rootStage.removeCallbacks(postLayoutSyncRunnable)
        activeToast?.cancel()
        activeToast = null
        preDrawListener?.let { listener ->
            if (binding.rootStage.viewTreeObserver.isAlive) {
                binding.rootStage.viewTreeObserver.removeOnPreDrawListener(listener)
            }
        }
        globalLayoutListener?.let { listener ->
            if (binding.contentContainer.viewTreeObserver.isAlive) {
                binding.contentContainer.viewTreeObserver.removeOnGlobalLayoutListener(listener)
            }
        }
        preDrawListener = null
        globalLayoutListener = null
        super.onDestroy()
    }

    private fun requestMaxRefreshRate() {
        try {
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return

            val currentMode = activeDisplay.mode
            val bestMode = activeDisplay.supportedModes
                .filter {
                    it.physicalWidth == currentMode.physicalWidth &&
                        it.physicalHeight == currentMode.physicalHeight
                }
                .maxByOrNull { it.refreshRate }
                ?: activeDisplay.supportedModes.maxByOrNull { it.refreshRate }
                ?: return

            val attrs = window.attributes
            var changed = false
            if (attrs.preferredDisplayModeId != bestMode.modeId) {
                attrs.preferredDisplayModeId = bestMode.modeId
                changed = true
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                attrs.preferredRefreshRate != bestMode.refreshRate
            ) {
                attrs.preferredRefreshRate = bestMode.refreshRate
                changed = true
            }
            if (changed) {
                window.attributes = attrs
            }
            detectedDisplayHz = bestMode.refreshRate.roundToInt().coerceAtLeast(60)
        } catch (_: Throwable) {
        }
    }

    private fun refreshBackgroundAndLibrary() {
        MediaSessionListenerService.refreshActiveSessions(this)
        val perm = audioReadPermission()
        val audioGranted = ContextCompat.checkSelfPermission(this, perm) ==
            PackageManager.PERMISSION_GRANTED
        BoostRepository.updateRuntime { it.copy(audioLibraryGranted = audioGranted) }
        if (audioGranted) {
            scanDeviceMusicLibrary()
        }
    }

    private fun scanDeviceMusicLibrary() {
        lifecycleScope.launch {
            val songs = LocalMusicScanner.scanDeviceAudio(this@MainActivity, limit = 1500)
            BoostRepository.updateRuntime {
                it.copy(audioLibraryGranted = true, localTracks = songs)
            }
        }
    }

    private fun audioReadPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private fun handleIncomingAudioIntent(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        if (uri != null) {
            val name = resolveDisplayName(uri) ?: "Opened Song"
            BoostForegroundService.playCustomTrack(this, uri, name)
            showGlassToast("Loaded: $name")
        }
    }

    private fun applyEdgeToEdgePadding() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootStage) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            sysBarsLeft = bars.left
            sysBarsTop = bars.top
            sysBarsRight = bars.right
            sysBarsBottom = bars.bottom
            updateBottomLayoutOffsets()
            insets
        }
    }

    private fun updateBottomLayoutOffsets() {
        val basePadH = (16f * resources.displayMetrics.density).roundToInt()
        val basePadTop = (16f * resources.displayMetrics.density).roundToInt()
        val basePadBottom = (40f * resources.displayMetrics.density).roundToInt()
        val adDockTopPad = (4f * resources.displayMetrics.density).roundToInt()

        binding.adBannerDock.setPadding(
            sysBarsLeft,
            adDockTopPad,
            sysBarsRight,
            sysBarsBottom
        )

        val scrollLp = binding.scrollEdgeBottom.layoutParams as? FrameLayout.LayoutParams
        if (scrollLp != null && scrollLp.bottomMargin != currentBannerHeightPx) {
            scrollLp.bottomMargin = currentBannerHeightPx
            binding.scrollEdgeBottom.layoutParams = scrollLp
        }

        binding.contentContainer.setPadding(
            basePadH + sysBarsLeft,
            basePadTop + sysBarsTop,
            basePadH + sysBarsRight,
            basePadBottom + sysBarsBottom + currentBannerHeightPx
        )
        glassCacheDirty = true
        glQuadsDirty = true
    }

    private fun attachAdsController() {
        adController.attach(
            activity = this,
            bannerHost = binding.adBannerDock,
            listener = object : AdControllerCallbacks {
                override fun onAdPassChanged(
                    adFreeRemainingMs: Long,
                    rewardedReady: Boolean,
                    privacyOptionsRequired: Boolean,
                    statusMessage: String?
                ) {
                    if (isFinishing || isDestroyed) return
                    val active = adFreeRemainingMs > 0L
                    if (active) {
                        val totalSec = (adFreeRemainingMs / 1000L).toInt()
                        val hrs = totalSec / 3600
                        val mins = (totalSec % 3600) / 60
                        val secs = totalSec % 60
                        val clock = "%02d:%02d:%02d".format(hrs, mins, secs)
                        binding.tvAdPassStatus.text = getString(R.string.ad_pass_desc_active, clock)
                        binding.btnUnlockAdFree.text = getString(R.string.ad_pass_btn_active)
                        binding.btnUnlockAdFree.isEnabled = false
                    } else {
                        binding.tvAdPassStatus.text = getString(R.string.ad_pass_desc_idle)
                        binding.btnUnlockAdFree.text = getString(R.string.ad_pass_btn_unlock)
                        binding.btnUnlockAdFree.isEnabled = true
                    }
                    if (statusMessage == "AD_FREE_UNLOCKED") {
                        showGlassToast(getString(R.string.ad_pass_unlocked_toast))
                    }
                }

                override fun onBannerVisibilityChanged(visible: Boolean, bannerHeightPx: Int) {
                    if (isFinishing || isDestroyed) return
                    currentBannerHeightPx = if (visible) bannerHeightPx else 0
                    updateBottomLayoutOffsets()
                }
            }
        )
    }

    private fun openOnboardingDialog() {
        val currentProfile = BoostRepository.settings.value.acousticProfile
        StudioDialogs.showWelcomeOnboarding(this, currentProfile) { chosen, changed ->
            BoostRepository.markOnboardingCompleted(this)
            if (changed) {
                BoostRepository.updateSettings(this) { s ->
                    s.copy(
                        acousticProfile = chosen,
                        boostPercent = chosen.recommendedBoostPercent,
                        bassSlamPercent = chosen.recommendedBassPercent,
                        oceanDepthPercent = chosen.recommendedDepthPercent
                    )
                }
                BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_START_OR_SYNC)
                showGlassToast(getString(chosen.hintRes))
            }
        }
    }

    private fun setupLiquidGlassSystem() {
        val panels = mutableListOf(
            binding.cardHeader,
            binding.cardNowPlaying,
            binding.cardHero,
            binding.cardSpotifyPlaylist,
            binding.cardSlowedReverb,
            binding.cardPresets,
            binding.cardEq
        )
        if (BuildConfig.ENABLE_ADS) {
            panels.add(binding.cardAdFreePass)
        }
        panels.add(binding.cardEngine)
        glassPanels = panels
        sliderGlasses = listOf(
            binding.glassSliderBoost,
            binding.glassSliderDepth,
            binding.glassSliderBass,
            binding.glassSliderImmersion,
            binding.glassSliderSpeed,
            binding.glassSliderReverb,
            binding.glassEq1,
            binding.glassEq2,
            binding.glassEq3,
            binding.glassEq4,
            binding.glassEq5
        )
        val buttons = mutableListOf(
            binding.btnGuidePrivacy,
            binding.btnEnableAutoDetect,
            binding.btnBgPrev,
            binding.btnBgPlayPause,
            binding.btnBgNext,
            binding.btnBgSyncHook,
            binding.btnPlayMatchedLocal,
            binding.btnHandPressMax,
            binding.btnAbCompare,
            binding.btnPanicKill,
            binding.btnPlPlayAll,
            binding.btnPlNew,
            binding.btnPlShuffle,
            binding.btnPlEdit,
            binding.btnPlDelete,
            binding.btnPlPrev,
            binding.btnPlPlayPause,
            binding.btnPlNext,
            binding.btnPlRepeat,
            binding.btnScanSongs,
            binding.btnPlayTest,
            binding.btnPickTrack,
            binding.btnResetSpeed
        )
        if (BuildConfig.ENABLE_ADS) {
            buttons.add(binding.btnUnlockAdFree)
        }
        buttons.add(binding.btnBluetoothSettings)
        buttons.add(binding.btnDevOptions)
        buttons.add(binding.btnSoundSettings)
        glassButtons = buttons
        optionItems = listOf(
            binding.optLiquidGlass,
            binding.optAmoled,
            binding.optLimiter,
            binding.optOverdrive,
            binding.optGlobalMix
        )
        pillSliders = listOf(
            binding.sliderBoost,
            binding.sliderOceanDepth,
            binding.sliderBass,
            binding.sliderImmersion,
            binding.sliderSpeed,
            binding.sliderReverb,
            binding.sliderEqSub,
            binding.sliderEqPunch,
            binding.sliderEqWarmth,
            binding.sliderEqVocals,
            binding.sliderEqAir
        )
        glassPanels.forEach { panel ->
            panel.enablePressEffect = false
        }
        sliderGlasses.forEach { sg ->
            sg.enablePressEffect = false
        }
        glassButtons.forEach { btn ->
            btn.enablePressEffect = true
            btn.pressScale = 1.05f
        }

        binding.scrollRoot.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (isUsingGlPipeline()) {
                binding.glGlassStage.setScrollOffsetPx(scrollY)
                syncGlGlassQuads()
            }
            if (lastViewportScrollY == Int.MIN_VALUE || kotlin.math.abs(scrollY - lastViewportScrollY) >= 24) {
                lastViewportScrollY = scrollY
                updateVisibleGlassViewport()
            }
        }
        binding.scrollLocalSongs.setOnScrollChangeListener { _, scrollX, _, _, _ ->
            if (isUsingGlPipeline()) {
                syncGlGlassQuads()
            }
            if (lastViewportHScrollX == Int.MIN_VALUE || kotlin.math.abs(scrollX - lastViewportHScrollX) >= 20) {
                lastViewportHScrollX = scrollX
                updateVisibleGlassViewport()
            }
        }
        val layoutListener = ViewTreeObserver.OnGlobalLayoutListener {
            glassCacheDirty = true
            glQuadsDirty = true
            binding.rootStage.removeCallbacks(postLayoutSyncRunnable)
            binding.rootStage.post(postLayoutSyncRunnable)
        }
        globalLayoutListener = layoutListener
        binding.contentContainer.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)

        val listener = ViewTreeObserver.OnPreDrawListener {
            if (isUsingGlPipeline()) {
                val animating = System.currentTimeMillis() < glAnimUntilMs || hasPressedGlassButton()
                if (glQuadsDirty || animating) {
                    glQuadsDirty = false
                    binding.glGlassStage.setScrollOffsetPx(binding.scrollRoot.scrollY)
                    syncGlGlassQuads(forceLiveWindowLoc = animating)
                }
            }
            true
        }
        preDrawListener = listener
        binding.rootStage.viewTreeObserver.addOnPreDrawListener(listener)
        glAnimUntilMs = System.currentTimeMillis() + 950L
        binding.scrollRoot.post {
            glassCacheDirty = true
            updateVisibleGlassViewport()
            if (isUsingGlPipeline()) syncGlGlassQuads()
        }
    }

    private fun isUsingGlPipeline(
        glassEnabled: Boolean = BoostRepository.settings.value.liquidGlassEnabled
    ): Boolean = GlassRenderData.resolvePipelineMode(Build.VERSION.SDK_INT, glassEnabled) ==
        GlassRenderData.PipelineMode.OPENGL_ES_20

    private fun setGlassDynamicIfChanged(view: LiquidGlassView, dynamic: Boolean) {
        if (view.enableDynamicBackground != dynamic) {
            view.enableDynamicBackground = dynamic
            if (dynamic) view.invalidate()
        }
    }

    private fun setBackdropSourceIfChanged(view: LiquidGlassView, source: View?) {
        if (view.backdropSource !== source) {
            view.backdropSource = source
        }
    }

    private fun rebuildGlassLayoutCache() {
        glassCacheDirty = false
        cachedGlassEntries.clear()
        val stageW = binding.rootStage.width.toFloat()
        if (stageW <= 1f) return

        binding.rootStage.getLocationInWindow(glStageLoc)
        val scrollY = binding.scrollRoot.scrollY.toFloat()
        val hScrollX = binding.scrollLocalSongs.scrollX.toFloat()
        val density = resources.displayMetrics.density

        if (binding.scrollLocalSongs.visibility == View.VISIBLE && binding.scrollLocalSongs.isShown) {
            binding.scrollLocalSongs.getLocationInWindow(glClipLoc)
            hClipLeft = (glClipLoc[0] - glStageLoc[0]).toFloat()
            hClipRight = hClipLeft + binding.scrollLocalSongs.width.toFloat()
        } else {
            hClipLeft = 0f
            hClipRight = stageW
        }

        fun recordEntry(view: LiquidGlassView, inHScroll: Boolean, isChip: Boolean) {
            if (view.visibility != View.VISIBLE || !view.isShown) return
            val w = view.width.toFloat()
            val h = view.height.toFloat()
            if (w <= 1f || h <= 1f) return
            view.getLocationInWindow(glViewLoc)
            val baseL = (glViewLoc[0] - glStageLoc[0]).toFloat() + (if (inHScroll) hScrollX else 0f)
            val baseT = (glViewLoc[1] - glStageLoc[1]).toFloat() + scrollY
            val metrics = GlassRenderData.computeAdaptiveLensMetrics(
                widthPx = w,
                heightPx = h,
                density = density,
                rawBevelPx = view.bevelWidth,
                rawRefractPx = view.refractionHeight,
                adaptiveScale = view.adaptiveLensScale
            )
            cachedGlassEntries.add(
                CachedGlassEntry(
                    view = view,
                    isChip = isChip,
                    inHorizontalScroll = inHScroll,
                    baseLeft = baseL,
                    baseTop = baseT,
                    width = w,
                    height = h,
                    metrics = metrics
                )
            )
        }

        // Painter's order: Layer 0 base cards & grouped options -> Layer 1 nested sliders, buttons & chips
        for (p in glassPanels) recordEntry(p, inHScroll = false, isChip = false)
        for (o in optionItems) recordEntry(o, inHScroll = false, isChip = false)
        for (sg in sliderGlasses) recordEntry(sg, inHScroll = false, isChip = false)
        for (btn in glassButtons) recordEntry(btn, inHScroll = false, isChip = false)

        listOf(binding.chipGroupPlaylists, binding.chipGroupPresets, binding.chipGroupLocalSongs).forEach { group ->
            if (group.visibility == View.VISIBLE && group.isShown) {
                val inHScroll = (group === binding.chipGroupLocalSongs)
                for (i in 0 until group.childCount) {
                    val chip = group.getChildAt(i) as? LiquidGlassChip ?: continue
                    recordEntry(chip, inHScroll = inHScroll, isChip = true)
                }
            }
        }

        if (binding.boostMeter.isShown && binding.boostMeter.height > 0) {
            binding.boostMeter.getLocationInWindow(glViewLoc)
            meterBaseTop = (glViewLoc[1] - glStageLoc[1]).toFloat() + scrollY
            meterBaseBottom = meterBaseTop + binding.boostMeter.height.toFloat()
        } else {
            meterBaseTop = -9999f
            meterBaseBottom = -9999f
        }

        for (i in pillSliders.indices) {
            if (i >= sliderBaseTops.size) break
            val s = pillSliders[i]
            if (s.isShown && s.height > 0) {
                s.getLocationInWindow(glViewLoc)
                sliderBaseTops[i] = (glViewLoc[1] - glStageLoc[1]).toFloat() + scrollY
                sliderBaseBottoms[i] = sliderBaseTops[i] + s.height.toFloat()
            } else {
                sliderBaseTops[i] = -9999f
                sliderBaseBottoms[i] = -9999f
            }
        }
    }

    private fun updateVisibleGlassViewport() {
        val pipelineMode = GlassRenderData.resolvePipelineMode(
            Build.VERSION.SDK_INT,
            BoostRepository.settings.value.liquidGlassEnabled
        )
        val useNativeDynamic = pipelineMode == GlassRenderData.PipelineMode.NATIVE_AGSL_33
        val glassActive = pipelineMode != GlassRenderData.PipelineMode.LITE_OPAQUE

        if (glassCacheDirty || cachedGlassEntries.isEmpty()) {
            rebuildGlassLayoutCache()
        }

        val stageH = binding.rootStage.height.toFloat().coerceAtLeast(1f)
        val scrollY = binding.scrollRoot.scrollY.toFloat()
        val hScrollX = binding.scrollLocalSongs.scrollX.toFloat()

        var activeCount = 0
        var total = 0

        for (entry in cachedGlassEntries) {
            total++
            val top = entry.baseTop - scrollY
            val bottom = top + entry.height
            val left = entry.baseLeft - (if (entry.inHorizontalScroll) hScrollX else 0f)
            val right = left + entry.width
            val inHoriz = !entry.inHorizontalScroll || (right > hClipLeft - 48f && left < hClipRight + 48f)
            val onScreen = glassActive && inHoriz && (bottom > 0f && top < stageH)
            if (onScreen) activeCount++

            if (useNativeDynamic) {
                // Keep backdropSource attached to liquidBackdrop so QWEA0 never falls back to parent container capture (RenderNode recursion crash).
                setBackdropSourceIfChanged(entry.view, binding.liquidBackdrop)
                setGlassDynamicIfChanged(entry.view, onScreen)
            }
        }

        binding.boostMeter.isViewportVisible =
            (meterBaseBottom - scrollY > 0f) && (meterBaseTop - scrollY < stageH)
        for (i in pillSliders.indices) {
            if (i >= sliderBaseTops.size) break
            pillSliders[i].isViewportVisible =
                (sliderBaseBottoms[i] - scrollY > 0f) && (sliderBaseTops[i] - scrollY < stageH)
        }
        activeVisibleGlassCount = activeCount
        totalGlassCount = total
    }

    private fun applyLiquidGlassEnabled(enabled: Boolean) {
        if (lastAppliedGlassEnabled == enabled) return
        lastAppliedGlassEnabled = enabled

        val pipelineMode = GlassRenderData.resolvePipelineMode(Build.VERSION.SDK_INT, enabled)
        val useGl = pipelineMode == GlassRenderData.PipelineMode.OPENGL_ES_20

        if (useGl) {
            binding.liquidBackdrop.visibility = View.GONE
            binding.liquidBackdrop.setWindowPaused(true)
            binding.glGlassStage.visibility = View.VISIBLE
            binding.glGlassStage.setStageEnabled(true)
            binding.glGlassStage.setWindowPaused(false)
        } else {
            binding.glGlassStage.setStageEnabled(false)
            binding.glGlassStage.setWindowPaused(true)
            binding.glGlassStage.visibility = View.GONE
            binding.liquidBackdrop.visibility = View.VISIBLE
            binding.liquidBackdrop.setWindowPaused(false)
        }

        glassPanels.forEach { configureGlassViewForMode(it, pipelineMode, enableHighlight = true) }
        sliderGlasses.forEach { configureGlassViewForMode(it, pipelineMode, enableHighlight = false) }
        glassButtons.forEach { configureGlassViewForMode(it, pipelineMode, enableHighlight = true) }
        optionItems.forEach { configureGlassViewForMode(it, pipelineMode, enableHighlight = true) }

        listOf(binding.chipGroupPresets, binding.chipGroupLocalSongs, binding.chipGroupPlaylists).forEach { group ->
            if (pipelineMode != GlassRenderData.PipelineMode.NATIVE_AGSL_33) {
                group.backdropSource = null
            }
            for (i in 0 until group.childCount) {
                (group.getChildAt(i) as? LiquidGlassChip)?.let { chip ->
                    configureChipForMode(chip, pipelineMode)
                }
            }
        }
        if (pipelineMode != GlassRenderData.PipelineMode.NATIVE_AGSL_33) {
            binding.optionsGlassGroup.backdropSource = null
        }

        pillSliders.forEach { it.lowPowerMode = !enabled }
        // In OPENGL_ES_20, GlLiquidGlassStageView renders top/bottom scrims directly in GPU; in NATIVE_AGSL_33/LITE use fast GradientDrawable Views.
        binding.scrollEdgeTop.visibility = if (!useGl && enabled) View.VISIBLE else View.GONE
        binding.scrollEdgeBottom.visibility = if (!useGl && enabled) View.VISIBLE else View.GONE
        glassCacheDirty = true
        updateVisibleGlassViewport()
        if (useGl) {
            syncGlGlassQuads()
        }
    }

    private fun configureGlassViewForMode(
        view: LiquidGlassView,
        mode: GlassRenderData.PipelineMode,
        enableHighlight: Boolean
    ) {
        when (mode) {
            GlassRenderData.PipelineMode.OPENGL_ES_20 -> {
                // Critical: clear backdropSource so QWEA0 unregisters OnScrollChangedListener and stops 55x scroll invalidations.
                view.backdropSource = null
                view.accessibilityMode = GlassAccessibilityMode.FORCE_OPAQUE
                view.useHardwareBlurWhenPossible = false
                view.useShaderPipeline = false
                view.enableDynamicBackground = false
                view.enableBackdropBlur = false
                view.enableChromaticDispersion = false
                view.enableSensorHighlight = false
                view.setWillNotDraw(true)
                view.setLayerType(View.LAYER_TYPE_NONE, null)
            }
            GlassRenderData.PipelineMode.NATIVE_AGSL_33 -> {
                view.backdropSource = binding.liquidBackdrop
                view.setWillNotDraw(false)
                view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                view.accessibilityMode = GlassAccessibilityMode.FORCE_FULL
                view.useHardwareBlurWhenPossible = true
                view.useShaderPipeline = true
                view.enableBackdropBlur = true
                view.enableChromaticDispersion = true
                view.enableSensorHighlight = enableHighlight
            }
            GlassRenderData.PipelineMode.LITE_OPAQUE -> {
                view.backdropSource = null
                view.setWillNotDraw(false)
                view.setLayerType(View.LAYER_TYPE_NONE, null)
                view.accessibilityMode = GlassAccessibilityMode.FORCE_OPAQUE
                view.useHardwareBlurWhenPossible = false
                view.useShaderPipeline = false
                view.enableDynamicBackground = false
                view.enableSensorHighlight = false
            }
        }
        view.invalidate()
    }

    private fun configureChipForMode(
        chip: LiquidGlassChip,
        mode: GlassRenderData.PipelineMode
    ) {
        if (mode == GlassRenderData.PipelineMode.NATIVE_AGSL_33) {
            chip.backdropSource = binding.liquidBackdrop
        }
        configureGlassViewForMode(chip, mode, enableHighlight = true)
    }

    private fun syncGlGlassQuads(forceLiveWindowLoc: Boolean = false) {
        val stage = binding.glGlassStage
        val stageW = stage.width.toFloat()
        val stageH = stage.height.toFloat()
        if (stageW <= 1f || stageH <= 1f) return

        if (glassCacheDirty || cachedGlassEntries.isEmpty()) {
            rebuildGlassLayoutCache()
        }

        if (forceLiveWindowLoc) {
            stage.getLocationInWindow(glStageLoc)
        }
        val scrollY = binding.scrollRoot.scrollY.toFloat()
        val hScrollX = binding.scrollLocalSongs.scrollX.toFloat()

        var count = 0
        for (entry in cachedGlassEntries) {
            if (count >= GlassRenderData.MAX_GLASS_QUADS) break
            val gv = entry.view
            if (gv.visibility != View.VISIBLE || !gv.isShown) continue

            val left: Float
            val top: Float
            val w: Float
            val h: Float
            val alpha: Float

            if (forceLiveWindowLoc) {
                gv.getLocationInWindow(glViewLoc)
                left = (glViewLoc[0] - glStageLoc[0]).toFloat()
                top = (glViewLoc[1] - glStageLoc[1]).toFloat()
                w = gv.width.toFloat() * gv.scaleX
                h = gv.height.toFloat() * gv.scaleY
                alpha = effectiveAlpha(gv)
                if (alpha <= 0.01f) continue
            } else {
                // Zero-allocation pure register math during 120 FPS scrolling (0 tree walks).
                left = entry.baseLeft - (if (entry.inHorizontalScroll) hScrollX else 0f)
                top = entry.baseTop - scrollY
                w = entry.width
                h = entry.height
                alpha = 1f
            }

            val right = left + w
            val bottom = top + h
            if (bottom < -24f || top > stageH + 24f) continue
            val clipL = if (entry.inHorizontalScroll) hClipLeft else -24f
            val clipR = if (entry.inHorizontalScroll) hClipRight else stageW + 24f
            if (right <= clipL || left >= clipR || left > stageW + 24f || right < -24f) continue

            val tint = if (entry.isChip && (gv as? LiquidGlassChip)?.isChecked == true) {
                (gv as LiquidGlassChip).checkedTint
            } else {
                gv.glassTint
            }
            val wrote = GlassRenderData.writeQuad(
                out = glQuadScratch,
                quadIndex = count,
                left = left.coerceAtLeast(clipL - 2f),
                top = top,
                right = right.coerceAtMost(clipR + 2f),
                bottom = bottom,
                radTl = gv.cornerRadiusTopLeft * (if (forceLiveWindowLoc) gv.scaleX else 1f),
                radTr = gv.cornerRadiusTopRight * (if (forceLiveWindowLoc) gv.scaleX else 1f),
                radBr = gv.cornerRadiusBottomRight * (if (forceLiveWindowLoc) gv.scaleX else 1f),
                radBl = gv.cornerRadiusBottomLeft * (if (forceLiveWindowLoc) gv.scaleX else 1f),
                tintColorArgb = tint,
                bevelPx = entry.metrics.bevelPx,
                refractPx = entry.metrics.refractPx,
                dispersion = gv.dispersionStrength,
                alpha = alpha,
                rimBandMaxPx = entry.metrics.rimBandMaxPx,
                edgeSoftPx = gv.edgeSoftness
            )
            if (wrote) count++
        }

        stage.updateGlassQuads(glQuadScratch, count)
    }

    private fun hasPressedGlassButton(): Boolean {
        for (btn in glassButtons) {
            if (btn.scaleX != 1f || btn.scaleY != 1f) return true
        }
        return false
    }

    private fun effectiveAlpha(view: View): Float {
        var cur: View? = view
        var a = 1f
        while (cur != null && cur.id != R.id.rootStage) {
            a *= cur.alpha
            cur = cur.parent as? View
        }
        return a.coerceIn(0f, 1f)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupPlaylistRecyclerView() {
        playlistAdapter = SpotifyPlaylistAdapter(
            onTrackClick = { track ->
                val plId = BoostRepository.runtime.value.selectedPlaylistId
                BoostForegroundService.playQueueTrack(this, track.id, plId)
                showGlassToast("Playing: ${track.title}")
            },
            onActionClick = { track ->
                val runtime = BoostRepository.runtime.value
                val selectedPlId = runtime.selectedPlaylistId
                if (selectedPlId == LocalPlaylist.ALL_SONGS_ID) {
                    showAddToPlaylistDialog(track)
                } else {
                    val updated = PlaylistStore.removeTrack(this, selectedPlId, track.id)
                    BoostRepository.updateRuntime { it.copy(playlists = updated) }
                    BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_RELOAD_PLAYLISTS)
                    showGlassToast("Removed from playlist")
                }
            }
        )
        binding.rvPlaylistTracks.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = playlistAdapter
            setOnTouchListener { v, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE) {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                }
                false
            }
        }
    }

    private fun animateEntranceCards() {
        val offsetPx = 28f * resources.displayMetrics.density
        val allBlocks: List<View> = glassPanels + binding.optionsGlassGroup
        allBlocks.forEachIndexed { index, card ->
            card.alpha = 0f
            card.translationY = offsetPx
            card.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(index * 48L)
                .setDuration(440L)
                .setInterpolator(DecelerateInterpolator(2.0f))
                .start()
        }
    }

    private fun configureSliders() {
        binding.sliderBoost.configure(
            from = 100f, to = 1000f, step = 5f, initial = 240f,
            label = getString(R.string.slider_boost_label), suffix = "%", decimals = 0,
            startColor = Color.parseColor("#00D8FF"), endColor = Color.parseColor("#6D4AFF"),
            style = SliderEffectStyle.SOUND_BOOST
        )
        binding.sliderOceanDepth.configure(
            from = 0f, to = 100f, step = 1f, initial = 75f,
            label = getString(R.string.slider_depth_label), suffix = "%", decimals = 0,
            startColor = Color.parseColor("#00B8D4"), endColor = Color.parseColor("#2979FF"),
            style = SliderEffectStyle.OCEAN_WAVES
        )
        binding.sliderBass.configure(
            from = 0f, to = 100f, step = 1f, initial = 65f,
            label = getString(R.string.slider_bass_label), suffix = "%", decimals = 0,
            startColor = Color.parseColor("#7C4DFF"), endColor = Color.parseColor("#FF4D8D"),
            style = SliderEffectStyle.BASS_PULSE
        )
        binding.sliderImmersion.configure(
            from = 0f, to = 100f, step = 1f, initial = 65f,
            label = getString(R.string.slider_immersion_label), suffix = "%", decimals = 0,
            startColor = Color.parseColor("#5C6BFF"), endColor = Color.parseColor("#00E5FF"),
            style = SliderEffectStyle.SPATIAL_ORBIT
        )
        binding.sliderSpeed.configure(
            from = 0.25f, to = 5.00f, step = 0.05f, initial = 1.00f,
            label = getString(R.string.slider_speed_label), suffix = "x", decimals = 2,
            startColor = Color.parseColor("#1CE89E"), endColor = Color.parseColor("#00C4FF"),
            style = SliderEffectStyle.SPEED_TIME
        )
        binding.sliderReverb.configure(
            from = 0f, to = 100f, step = 1f, initial = 0f,
            label = getString(R.string.slider_reverb_label), suffix = "%", decimals = 0,
            startColor = Color.parseColor("#6D4AFF"), endColor = Color.parseColor("#00E5FF"),
            style = SliderEffectStyle.REVERB_ECHO
        )

        binding.sliderEqSub.configure(
            from = -4f, to = 9f, step = 0.5f, initial = 6.0f,
            label = getString(R.string.slider_eq_sub_label), suffix = " dB", plusSign = true, decimals = 1,
            startColor = Color.parseColor("#6D4AFF"), endColor = Color.parseColor("#FF4D8D"),
            style = SliderEffectStyle.EQ_SHIMMER
        )
        binding.sliderEqPunch.configure(
            from = -4f, to = 8f, step = 0.5f, initial = 4.2f,
            label = getString(R.string.slider_eq_punch_label), suffix = " dB", plusSign = true, decimals = 1,
            startColor = Color.parseColor("#FF5C8D"), endColor = Color.parseColor("#9C4DFF"),
            style = SliderEffectStyle.EQ_SHIMMER
        )
        binding.sliderEqWarmth.configure(
            from = -4f, to = 7f, step = 0.5f, initial = 3.5f,
            label = getString(R.string.slider_eq_warmth_label), suffix = " dB", plusSign = true, decimals = 1,
            startColor = Color.parseColor("#7C4DFF"), endColor = Color.parseColor("#4DA6FF"),
            style = SliderEffectStyle.EQ_SHIMMER
        )
        binding.sliderEqVocals.configure(
            from = -6f, to = 6f, step = 0.5f, initial = 0.5f,
            label = getString(R.string.slider_eq_vocals_label), suffix = " dB", plusSign = true, decimals = 1,
            startColor = Color.parseColor("#00C4FF"), endColor = Color.parseColor("#49F2B8"),
            style = SliderEffectStyle.EQ_SHIMMER
        )
        binding.sliderEqAir.configure(
            from = -8f, to = 4f, step = 0.5f, initial = -5.2f,
            label = getString(R.string.slider_eq_air_label), suffix = " dB", plusSign = true, decimals = 1,
            startColor = Color.parseColor("#00B8D4"), endColor = Color.parseColor("#00E5FF"),
            style = SliderEffectStyle.EQ_SHIMMER
        )
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupListeners() {
        binding.switchMaster.setOnCheckedChangeListener { _, checked ->
            if (isProgrammaticUiUpdate) return@setOnCheckedChangeListener
            BoostRepository.updateSettings(this) { it.copy(masterEnabled = checked) }
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_START_OR_SYNC)
        }

        binding.btnGuidePrivacy.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            openOnboardingDialog()
        }

        binding.btnEnableAutoDetect.setOnClickListener {
            StudioDialogs.showNotificationDisclosure(this) {
                openSettingsSafe(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            }
        }

        binding.btnBgPrev.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            MediaSessionListenerService.skipPrevious()
        }
        binding.btnBgPlayPause.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            MediaSessionListenerService.togglePlayPause()
        }
        binding.btnBgNext.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            MediaSessionListenerService.skipNext()
        }
        binding.btnBgSyncHook.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            MediaSessionListenerService.nudgeSessionBroadcast()
            showGlassToast(getString(R.string.bg_synced_toast))
        }

        binding.btnPlayMatchedLocal.setOnClickListener {
            val track = matchedLocalTrack ?: return@setOnClickListener
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            val p = BoostPreset.SLOWED_REVERB
            BoostRepository.updateSettings(this) { s ->
                s.copy(
                    masterEnabled = true,
                    preset = p,
                    boostPercent = p.defaultBoostPercent,
                    bassSlamPercent = p.defaultBassPercent,
                    oceanDepthPercent = p.defaultOceanDepthPercent,
                    immersionPercent = p.defaultImmersionPercent,
                    playbackSpeed = p.defaultSpeed,
                    reverbPercent = p.defaultReverbPercent
                )
            }
            BoostForegroundService.playQueueTrack(this, track.id, LocalPlaylist.ALL_SONGS_ID)
            showGlassToast("Playing Slowed+Reverb: ${track.title}")
        }

        // Spotify-style Playlist Hub Actions
        binding.btnPlPlayAll.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            val r = BoostRepository.runtime.value
            if (!r.audioLibraryGranted) {
                audioPermissionLauncher.launch(audioReadPermission())
                return@setOnClickListener
            }
            BoostForegroundService.playPlaylist(this, r.selectedPlaylistId)
        }
        binding.btnPlNew.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            if (!BoostRepository.runtime.value.audioLibraryGranted) {
                audioPermissionLauncher.launch(audioReadPermission())
                return@setOnClickListener
            }
            showPlaylistEditorDialog(existing = null, preselectedTrackId = null)
        }
        binding.btnPlShuffle.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_TOGGLE_SHUFFLE)
        }
        binding.btnPlEdit.setOnClickListener {
            val r = BoostRepository.runtime.value
            val current = r.playlists.firstOrNull { it.id == r.selectedPlaylistId } ?: return@setOnClickListener
            showPlaylistEditorDialog(existing = current, preselectedTrackId = null)
        }
        binding.btnPlDelete.setOnClickListener {
            val r = BoostRepository.runtime.value
            val current = r.playlists.firstOrNull { it.id == r.selectedPlaylistId } ?: return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("Delete Playlist")
                .setMessage("Delete \"${current.name}\"?")
                .setPositiveButton("Delete") { _, _ ->
                    val updated = PlaylistStore.deletePlaylist(this, current.id)
                    BoostRepository.updateRuntime {
                        it.copy(playlists = updated, selectedPlaylistId = LocalPlaylist.ALL_SONGS_ID)
                    }
                    BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_RELOAD_PLAYLISTS)
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        binding.btnPlPrev.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_PLAYLIST_PREV)
        }
        binding.btnPlPlayPause.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_TOGGLE_TEST_AUDIO)
        }
        binding.btnPlNext.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_PLAYLIST_NEXT)
        }
        binding.btnPlRepeat.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_CYCLE_REPEAT)
        }
        binding.etPlaylistSearch.doAfterTextChanged { text ->
            searchQuery = text?.toString()?.trim().orEmpty()
            updatePlaylistListContent(BoostRepository.runtime.value)
        }

        binding.btnScanSongs.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            audioPermissionLauncher.launch(audioReadPermission())
        }

        binding.btnHandPressMax.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            val p = BoostPreset.OCEAN_IMMERSION
            BoostRepository.updateSettings(this) {
                it.copy(
                    masterEnabled = true,
                    preset = p,
                    boostPercent = p.defaultBoostPercent,
                    bassSlamPercent = p.defaultBassPercent,
                    oceanDepthPercent = p.defaultOceanDepthPercent,
                    immersionPercent = p.defaultImmersionPercent,
                    playbackSpeed = p.defaultSpeed,
                    reverbPercent = p.defaultReverbPercent,
                    limiterEnabled = true,
                    rawOverdriveEnabled = false
                )
            }
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_START_OR_SYNC)
        }

        binding.btnPanicKill.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_PANIC_STOP)
            showGlassToast(getString(R.string.toast_boost_killed))
        }

        binding.btnAbCompare.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    abTouchDownMs = System.currentTimeMillis()
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    BoostForegroundService.setAbBypass(this, true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val heldMs = System.currentTimeMillis() - abTouchDownMs
                    abTouchDownMs = 0L
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    BoostForegroundService.setAbBypass(this, false)
                    if (event.actionMasked == MotionEvent.ACTION_UP && heldMs in 0..160L) {
                        v.performClick()
                        showGlassToast(getString(R.string.btn_ab_hint_toast))
                    }
                }
            }
            true
        }

        binding.sliderBoost.onValueChangedListener = { value, fromUser ->
            if (fromUser && !isProgrammaticUiUpdate) {
                val pct = value.roundToInt().coerceIn(100, 1000)
                BoostRepository.updateSettings(this) { it.copy(boostPercent = pct) }
            }
        }

        binding.sliderOceanDepth.onValueChangedListener = { value, fromUser ->
            if (fromUser && !isProgrammaticUiUpdate) {
                val pct = value.roundToInt().coerceIn(0, 100)
                BoostRepository.updateSettings(this) { it.copy(oceanDepthPercent = pct) }
            }
        }

        binding.sliderBass.onValueChangedListener = { value, fromUser ->
            if (fromUser && !isProgrammaticUiUpdate) {
                val pct = value.roundToInt().coerceIn(0, 100)
                BoostRepository.updateSettings(this) { it.copy(bassSlamPercent = pct) }
            }
        }

        binding.sliderImmersion.onValueChangedListener = { value, fromUser ->
            if (fromUser && !isProgrammaticUiUpdate) {
                val pct = value.roundToInt().coerceIn(0, 100)
                BoostRepository.updateSettings(this) { it.copy(immersionPercent = pct) }
            }
        }

        binding.sliderSpeed.onValueChangedListener = { value, fromUser ->
            if (fromUser && !isProgrammaticUiUpdate) {
                val snapped = ((value * 20f).roundToInt() / 20f).coerceIn(0.25f, 5.0f)
                BoostRepository.updateSettings(this) { it.copy(playbackSpeed = snapped) }
            }
        }

        binding.sliderReverb.onValueChangedListener = { value, fromUser ->
            if (fromUser && !isProgrammaticUiUpdate) {
                val pct = value.roundToInt().coerceIn(0, 100)
                BoostRepository.updateSettings(this) { it.copy(reverbPercent = pct) }
            }
        }

        binding.switchSlowedPitch.setOnCheckedChangeListener { _, checked ->
            if (isProgrammaticUiUpdate) return@setOnCheckedChangeListener
            BoostRepository.updateSettings(this) { it.copy(linkSlowedPitch = checked) }
        }

        binding.btnResetSpeed.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            BoostRepository.updateSettings(this) {
                it.copy(playbackSpeed = 1.0f, reverbPercent = 0)
            }
        }

        binding.chipGroupPresets.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isProgrammaticUiUpdate || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val preset = when (checkedIds.first()) {
                R.id.chipOceanDepth -> BoostPreset.OCEAN_IMMERSION
                R.id.chipSlowedReverb -> BoostPreset.SLOWED_REVERB
                R.id.chipHandPress -> BoostPreset.HAND_PRESS_SEAL
                R.id.chipSubtleWeight -> BoostPreset.SUBTLE_WEIGHT
                R.id.chipCleanLoud -> BoostPreset.CLEAN_LOUDNESS
                R.id.chipCustom -> BoostPreset.CUSTOM
                else -> BoostPreset.OCEAN_IMMERSION
            }
            BoostRepository.updateSettings(this) { current ->
                if (preset == BoostPreset.CUSTOM) {
                    current.copy(preset = preset)
                } else {
                    current.copy(
                        preset = preset,
                        boostPercent = preset.defaultBoostPercent,
                        bassSlamPercent = preset.defaultBassPercent,
                        oceanDepthPercent = preset.defaultOceanDepthPercent,
                        immersionPercent = preset.defaultImmersionPercent,
                        playbackSpeed = preset.defaultSpeed,
                        reverbPercent = preset.defaultReverbPercent
                    )
                }
            }
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_START_OR_SYNC)
        }

        bindEqSlider(binding.sliderEqSub) { s, v -> s.copy(preset = BoostPreset.CUSTOM, customSubBassDb = v) }
        bindEqSlider(binding.sliderEqPunch) { s, v -> s.copy(preset = BoostPreset.CUSTOM, customPunchDb = v) }
        bindEqSlider(binding.sliderEqWarmth) { s, v -> s.copy(preset = BoostPreset.CUSTOM, customWarmthDb = v) }
        bindEqSlider(binding.sliderEqVocals) { s, v -> s.copy(preset = BoostPreset.CUSTOM, customVocalsDb = v) }
        bindEqSlider(binding.sliderEqAir) { s, v -> s.copy(preset = BoostPreset.CUSTOM, customAirDb = v) }

        binding.switchLiquidGlass.setOnCheckedChangeListener { _, checked ->
            if (isProgrammaticUiUpdate) return@setOnCheckedChangeListener
            BoostRepository.updateSettings(this) { it.copy(liquidGlassEnabled = checked) }
            showGlassToast(if (checked) "Liquid Glass ON" else "Lite Performance Mode ON")
        }

        binding.switchAmoled.setOnCheckedChangeListener { _, checked ->
            if (isProgrammaticUiUpdate) return@setOnCheckedChangeListener
            BoostRepository.updateSettings(this) { it.copy(amoledMode = checked) }
        }

        binding.switchLimiter.setOnCheckedChangeListener { _, checked ->
            if (isProgrammaticUiUpdate) return@setOnCheckedChangeListener
            BoostRepository.updateSettings(this) { it.copy(limiterEnabled = checked) }
        }

        binding.switchOverdrive.setOnCheckedChangeListener { _, checked ->
            if (isProgrammaticUiUpdate) return@setOnCheckedChangeListener
            BoostRepository.updateSettings(this) { it.copy(rawOverdriveEnabled = checked) }
        }

        binding.switchGlobalMix.setOnCheckedChangeListener { _, checked ->
            if (isProgrammaticUiUpdate) return@setOnCheckedChangeListener
            BoostRepository.updateSettings(this) { it.copy(globalMixEnabled = checked) }
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_START_OR_SYNC)
        }

        binding.btnPlayTest.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_TOGGLE_TEST_AUDIO)
        }

        binding.btnPickTrack.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            pickAudioLauncher.launch(arrayOf("audio/*"))
        }

        binding.chipGroupSleepTimer.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isProgrammaticUiUpdate || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val mins = when (checkedIds.first()) {
                R.id.chipSleep15 -> 15
                R.id.chipSleep30 -> 30
                R.id.chipSleep45 -> 45
                R.id.chipSleep60 -> 60
                else -> 0
            }
            BoostForegroundService.setSleepTimer(this, mins)
            if (mins > 0) {
                showGlassToast(getString(R.string.sleep_timer_toast_set, mins))
            } else {
                showGlassToast(getString(R.string.sleep_timer_toast_off))
            }
        }

        binding.chipGroupAcousticProfile.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isProgrammaticUiUpdate || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val profile = when (checkedIds.first()) {
                R.id.chipProfileInEar -> AcousticProfile.IN_EAR_TWS
                R.id.chipProfileSpeaker -> AcousticProfile.PHONE_SPEAKER
                R.id.chipProfileStudio -> AcousticProfile.STUDIO_FLAT
                else -> AcousticProfile.OVER_EAR_ANC
            }
            BoostRepository.updateSettings(this) { it.copy(acousticProfile = profile) }
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_START_OR_SYNC)
            showGlassToast("${getString(profile.titleRes)}: ${getString(profile.hintRes)}")
        }

        binding.btnUnlockAdFree.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            val shown = adController.showRewardedAdFreePass(this)
            if (!shown) {
                showGlassToast(getString(R.string.ad_pass_loading))
            }
        }

        binding.btnPrivacyPolicy.setOnClickListener {
            StudioDialogs.showPrivacyPolicy(this)
        }

        binding.btnAdPrivacy.setOnClickListener {
            adController.showPrivacyOptionsForm(this) {
                StudioDialogs.showAdPrivacyUnavailableInfo(this)
            }
        }

        binding.btnLicenses.setOnClickListener {
            StudioDialogs.showOpenSourceLicenses(this)
        }

        binding.btnShareApp.setOnClickListener {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(
                    Intent.EXTRA_TEXT,
                    "${getString(R.string.app_name)} — 120 FPS Liquid Glass Bass Booster, Equalizer & Slowed + Reverb Studio: https://play.google.com/store/apps/details?id=${packageName}"
                )
            }
            try {
                startActivity(Intent.createChooser(shareIntent, getString(R.string.legal_share)))
            } catch (_: Throwable) {
            }
        }

        binding.btnBluetoothSettings.setOnClickListener {
            openSettingsSafe(Settings.ACTION_BLUETOOTH_SETTINGS)
        }

        binding.btnDevOptions.setOnClickListener {
            openSettingsSafe(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        }

        binding.btnSoundSettings.setOnClickListener {
            openSettingsSafe(Settings.ACTION_SOUND_SETTINGS)
        }
    }

    private fun bindEqSlider(
        slider: LiquidPillSlider,
        updater: (BoostSettings, Float) -> BoostSettings
    ) {
        slider.onValueChangedListener = { value, fromUser ->
            if (fromUser && !isProgrammaticUiUpdate) {
                val snapped = ((value * 2f).roundToInt() / 2f)
                BoostRepository.updateSettings(this) { current -> updater(current, snapped) }
            }
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    BoostRepository.settings.collect { renderSettings(it) }
                }
                launch {
                    BoostRepository.runtime.collect { renderRuntime(it) }
                }
            }
        }
    }

    private fun renderSettings(s: BoostSettings) {
        isProgrammaticUiUpdate = true
        try {
            binding.switchMaster.isChecked = s.masterEnabled
            binding.switchMaster.text = getString(if (s.masterEnabled) R.string.switch_on else R.string.switch_off)

            applyLiquidGlassEnabled(s.liquidGlassEnabled)

            binding.liquidBackdrop.setVisualState(
                s.masterEnabled && !isAbBypassNow,
                maxOf(s.bassSlamPercent, s.oceanDepthPercent),
                s.amoledMode,
                lowPower = !s.liquidGlassEnabled
            )
            binding.glGlassStage.setVisualState(
                s.masterEnabled && !isAbBypassNow,
                maxOf(s.bassSlamPercent, s.oceanDepthPercent),
                s.amoledMode
            )
            binding.boostMeter.setMeterState(
                s.boostPercent,
                s.bassSlamPercent,
                s.oceanDepthPercent,
                s.immersionPercent,
                s.masterEnabled && !isAbBypassNow,
                lowPower = !s.liquidGlassEnabled
            )

            binding.sliderBoost.value = s.boostPercent.toFloat()
            binding.sliderOceanDepth.value = s.oceanDepthPercent.toFloat()
            binding.sliderBass.value = s.bassSlamPercent.toFloat()
            binding.sliderImmersion.value = s.immersionPercent.toFloat()
            binding.sliderSpeed.value = s.playbackSpeed
            binding.sliderReverb.value = s.reverbPercent.toFloat()
            binding.switchSlowedPitch.isChecked = s.linkSlowedPitch

            binding.tvPresetSubtitle.text = getString(s.preset.subtitleRes)
            val chipId = when (s.preset) {
                BoostPreset.OCEAN_IMMERSION -> R.id.chipOceanDepth
                BoostPreset.SLOWED_REVERB -> R.id.chipSlowedReverb
                BoostPreset.HAND_PRESS_SEAL -> R.id.chipHandPress
                BoostPreset.SUBTLE_WEIGHT -> R.id.chipSubtleWeight
                BoostPreset.CLEAN_LOUDNESS -> R.id.chipCleanLoud
                BoostPreset.CUSTOM -> R.id.chipCustom
            }
            if (binding.chipGroupPresets.checkedChipId != chipId) {
                binding.chipGroupPresets.check(chipId)
            }

            binding.tvAcousticProfileHint.text = getString(s.acousticProfile.hintRes)
            val profileChipId = when (s.acousticProfile) {
                AcousticProfile.OVER_EAR_ANC -> R.id.chipProfileOverEar
                AcousticProfile.IN_EAR_TWS -> R.id.chipProfileInEar
                AcousticProfile.PHONE_SPEAKER -> R.id.chipProfileSpeaker
                AcousticProfile.STUDIO_FLAT -> R.id.chipProfileStudio
            }
            if (binding.chipGroupAcousticProfile.checkedChipId != profileChipId) {
                binding.chipGroupAcousticProfile.check(profileChipId)
            }

            binding.sliderEqSub.value =
                if (s.preset == BoostPreset.CUSTOM) s.customSubBassDb else s.preset.subBassDb
            binding.sliderEqPunch.value =
                if (s.preset == BoostPreset.CUSTOM) s.customPunchDb else s.preset.punchBassDb
            binding.sliderEqWarmth.value =
                if (s.preset == BoostPreset.CUSTOM) s.customWarmthDb else s.preset.wrapWarmthDb
            binding.sliderEqVocals.value =
                if (s.preset == BoostPreset.CUSTOM) s.customVocalsDb else s.preset.vocalsDb
            binding.sliderEqAir.value =
                if (s.preset == BoostPreset.CUSTOM) s.customAirDb else s.preset.oceanAirDb

            binding.switchLiquidGlass.isChecked = s.liquidGlassEnabled
            binding.switchAmoled.isChecked = s.amoledMode
            binding.switchLimiter.isChecked = s.limiterEnabled
            binding.switchOverdrive.isChecked = s.rawOverdriveEnabled
            binding.switchGlobalMix.isChecked = s.globalMixEnabled

            val runtime = BoostRepository.runtime.value
            if (runtime.playingTrackId != null) {
                binding.tvPlNowMeta.text = "${"%.2f".format(s.playbackSpeed)}x • ${runtime.reverbStatusLabel}"
            }
        } finally {
            isProgrammaticUiUpdate = false
        }
    }

    private fun renderRuntime(r: BoostRuntimeStatus) {
        val btTag = if (r.isBluetoothHeadset) "🎧 " else "🔊 "
        binding.tvOutputDevice.text = "$btTag${r.connectedOutputName} • Vol ${r.mediaVolumePercent}%"

        if (isAbBypassNow != r.abBypassActive) {
            isAbBypassNow = r.abBypassActive
            val s = BoostRepository.settings.value
            binding.boostMeter.setMeterState(
                s.boostPercent,
                s.bassSlamPercent,
                s.oceanDepthPercent,
                s.immersionPercent,
                s.masterEnabled && !isAbBypassNow,
                lowPower = !s.liquidGlassEnabled
            )
        }
        binding.btnAbCompare.text = getString(
            if (r.abBypassActive) R.string.btn_ab_holding else R.string.btn_ab_hold
        )

        if (r.sleepTimerRemainingSec > 0) {
            val mins = r.sleepTimerRemainingSec / 60
            val secs = r.sleepTimerRemainingSec % 60
            binding.tvSleepTimerStatus.text = getString(R.string.sleep_timer_active_fmt, mins, secs)
        } else {
            binding.tvSleepTimerStatus.text = getString(R.string.sleep_timer_off)
            if (binding.chipGroupSleepTimer.checkedChipId != R.id.chipSleepOff) {
                isProgrammaticUiUpdate = true
                try {
                    binding.chipGroupSleepTimer.check(R.id.chipSleepOff)
                } finally {
                    isProgrammaticUiUpdate = false
                }
            }
        }

        val np = r.backgroundNowPlaying
        binding.btnEnableAutoDetect.visibility =
            if (np.notificationAccessGranted) View.GONE else View.VISIBLE
        binding.layoutBgControls.visibility =
            if (np.notificationAccessGranted && np.title.isNotBlank()) View.VISIBLE else View.GONE

        if (!np.notificationAccessGranted) {
            binding.tvBgAppBadge.text = getString(R.string.bg_detector_missing_perm)
            binding.tvBgSongTitle.text = getString(R.string.bg_detector_prompt_title)
            binding.tvBgSongArtist.text = getString(R.string.bg_detector_prompt_sub)
            binding.ivAlbumArt.setImageResource(R.drawable.ic_headphones_boost)
            binding.liquidBackdrop.setAlbumArt(null)
            binding.glGlassStage.setAlbumArt(null)
        } else if (np.title.isBlank()) {
            binding.tvBgAppBadge.text = getString(R.string.bg_detector_ready_badge)
            binding.tvBgSongTitle.text = getString(R.string.bg_detector_waiting_title)
            binding.tvBgSongArtist.text = getString(R.string.bg_detector_waiting_sub)
            binding.ivAlbumArt.setImageResource(R.drawable.ic_headphones_boost)
            binding.liquidBackdrop.setAlbumArt(null)
            binding.glGlassStage.setAlbumArt(null)
        } else {
            val playIcon = if (np.isPlaying) "▶ PLAYING" else "⏸ PAUSED"
            binding.tvBgAppBadge.text = "${np.appLabel.uppercase()} • $playIcon"
            binding.tvBgSongTitle.text = np.title
            binding.tvBgSongArtist.text = np.artist.ifBlank { np.packageName }
            binding.btnBgPlayPause.text = if (np.isPlaying) getString(R.string.playlist_pause) else getString(R.string.playlist_play)
            if (np.albumArt != null) {
                binding.ivAlbumArt.setImageBitmap(np.albumArt)
                binding.liquidBackdrop.setAlbumArt(np.albumArt)
                binding.glGlassStage.setAlbumArt(np.albumArt)
            } else {
                binding.ivAlbumArt.setImageResource(R.drawable.ic_headphones_boost)
                binding.liquidBackdrop.setAlbumArt(null)
                binding.glGlassStage.setAlbumArt(null)
            }
        }

        matchedLocalTrack = if (np.title.isNotBlank() && r.localTracks.isNotEmpty()) {
            LocalMusicScanner.findBestMatch(np.title, np.artist, r.localTracks)
        } else {
            null
        }
        binding.btnPlayMatchedLocal.visibility =
            if (matchedLocalTrack != null) View.VISIBLE else View.GONE

        // Render Spotify-Style Playlist Hub
        renderSpotifyPlaylistHub(r)

        binding.btnScanSongs.visibility = if (r.audioLibraryGranted) View.GONE else View.VISIBLE
        binding.scrollLocalSongs.visibility =
            if (r.audioLibraryGranted && r.localTracks.isNotEmpty()) View.VISIBLE else View.GONE

        val quickSongs = r.localTracks.take(16)
        val newIds = quickSongs.map { it.id }
        if (newIds != lastRenderedTrackIds) {
            lastRenderedTrackIds = newIds
            renderLocalSongChips(quickSongs)
        }

        binding.tvTestTrackName.text =
            "Source: ${r.testAudioSourceLabel} • ${r.activeSpeedLabel} | ${r.reverbStatusLabel}"
        binding.btnPlayTest.text = getString(if (r.testAudioPlaying) R.string.studio_stop_track else R.string.studio_play_track)

        val diagText = buildString {
            val pipelineMode = GlassRenderData.resolvePipelineMode(
                Build.VERSION.SDK_INT,
                BoostRepository.settings.value.liquidGlassEnabled
            )
            val gpuState = when (pipelineMode) {
                GlassRenderData.PipelineMode.LITE_OPAQUE -> "Lite Performance Mode"
                GlassRenderData.PipelineMode.NATIVE_AGSL_33 -> {
                    val fpsLabel = if (binding.liquidBackdrop.liveFps > 0) "${binding.liquidBackdrop.liveFps} FPS" else "${detectedDisplayHz}Hz"
                    "GPU AGSL ($fpsLabel / ${detectedDisplayHz}Hz) + ${ParallelGlassCoordinator.cpuCoreCount}-Core CPU Pool"
                }
                GlassRenderData.PipelineMode.OPENGL_ES_20 -> {
                    val fpsLabel = if (binding.glGlassStage.liveGlFps > 0) "${binding.glGlassStage.liveGlFps} FPS" else "${detectedDisplayHz}Hz"
                    "OpenGL ES ${binding.glGlassStage.glRendererName} ($fpsLabel / ${detectedDisplayHz}Hz) + ${ParallelGlassCoordinator.cpuCoreCount}-Core CPU Pool"
                }
            }
            glQuadsDirty = true
            appendLine("Render: $gpuState | Visible Glass: $activeVisibleGlassCount/$totalGlassCount")
            appendLine("Service: ${if (r.serviceRunning) "Running" else "Standby"} | Media Vol: ${r.mediaVolumePercent}%")
            if (r.sessions.isEmpty()) {
                append("Play Spotify/YouTube Music or pick a playlist above.")
            } else {
                r.sessions.forEach { sess ->
                    val state = if (sess.active) "ACTIVE" else "STANDBY"
                    appendLine("[#${sess.sessionId}] ${sess.packageName} -> $state (${sess.engineLabel})")
                }
                if (r.sessions.none { it.sessionId > 0 } && np.title.isNotBlank()) {
                    append("Tip: Tap Sync above if music started before opening the app.")
                }
            }
            lastRecordedCrash?.let { crash ->
                appendLine()
                append("PrevCrash: $crash")
            }
        }.trimEnd()
        binding.tvDiagnostics.text = diagText
    }

    private fun renderSpotifyPlaylistHub(r: BoostRuntimeStatus) {
        val selectedPl = r.playlists.firstOrNull { it.id == r.selectedPlaylistId }
        val isCustom = selectedPl != null

        binding.tvPlaylistTitle.text = selectedPl?.name ?: getString(R.string.playlist_default_title)
        binding.btnPlEdit.visibility = if (isCustom) View.VISIBLE else View.GONE
        binding.btnPlDelete.visibility = if (isCustom) View.VISIBLE else View.GONE
        binding.btnPlShuffle.text = getString(if (r.shuffleEnabled) R.string.playlist_shuffle_on else R.string.playlist_shuffle_off)
        binding.btnPlPlayAll.text = getString(if (r.testAudioPlaying && r.playingTrackId != null) R.string.playlist_pause_all_icon else R.string.playlist_play_all_icon)
        binding.btnPlRepeat.text = when (r.repeatMode) {
            PlaylistRepeatMode.ALL -> getString(R.string.playlist_loop_all)
            PlaylistRepeatMode.ONE -> getString(R.string.playlist_loop_one)
            PlaylistRepeatMode.OFF -> getString(R.string.playlist_loop_off)
        }

        if (r.playingTrackId != null) {
            binding.layoutPlaylistNowBar.visibility = View.VISIBLE
            binding.tvPlNowTitle.text = r.playingTrackTitle.ifBlank { getString(R.string.playlist_now_default) }
            binding.tvPlNowMeta.text = "${r.activeSpeedLabel} • ${r.reverbStatusLabel}"
            binding.btnPlPlayPause.text = getString(if (r.testAudioPlaying) R.string.playlist_pause else R.string.playlist_play)
        } else {
            binding.layoutPlaylistNowBar.visibility = View.GONE
        }

        val sig = "${r.selectedPlaylistId}|" + r.playlists.joinToString(",") { "${it.id}:${it.name}:${it.trackIds.size}" }
        if (sig != lastPlaylistSignature) {
            lastPlaylistSignature = sig
            renderPlaylistChips(r)
        }

        updatePlaylistListContent(r)
    }

    private fun updatePlaylistListContent(r: BoostRuntimeStatus) {
        val queue = PlaylistStore.resolveTracksForPlaylist(r.selectedPlaylistId, r.playlists, r.localTracks)
        val isCustom = r.selectedPlaylistId != LocalPlaylist.ALL_SONGS_ID
        binding.tvPlaylistMeta.text = "${queue.size} tracks • Slowed + Reverb Ready"

        val filtered = if (searchQuery.isBlank()) {
            queue
        } else {
            val q = searchQuery.lowercase()
            queue.filter {
                it.title.lowercase().contains(q) || it.artist.lowercase().contains(q)
            }
        }

        if (!r.audioLibraryGranted) {
            binding.tvPlaylistEmpty.visibility = View.VISIBLE
            binding.tvPlaylistEmpty.text = getString(R.string.playlist_empty_permission)
            binding.rvPlaylistTracks.visibility = View.GONE
        } else if (filtered.isEmpty()) {
            binding.tvPlaylistEmpty.visibility = View.VISIBLE
            binding.tvPlaylistEmpty.text = if (isCustom && queue.isEmpty()) {
                getString(R.string.playlist_empty_custom)
            } else {
                getString(R.string.playlist_empty_search)
            }
            binding.rvPlaylistTracks.visibility = View.GONE
        } else {
            binding.tvPlaylistEmpty.visibility = View.GONE
            binding.rvPlaylistTracks.visibility = View.VISIBLE
        }

        playlistAdapter.submitData(
            newTracks = filtered,
            activeTrackId = r.playingTrackId,
            currentlyPlaying = r.testAudioPlaying,
            customPlaylistSelected = isCustom
        )
    }

    private fun renderPlaylistChips(r: BoostRuntimeStatus) {
        val pipelineMode = GlassRenderData.resolvePipelineMode(
            Build.VERSION.SDK_INT,
            BoostRepository.settings.value.liquidGlassEnabled
        )
        binding.chipGroupPlaylists.removeAllViews()

        val allEntries = listOf(LocalPlaylist(LocalPlaylist.ALL_SONGS_ID, getString(R.string.playlist_default_title), emptyList())) + r.playlists
        allEntries.forEach { pl ->
            val chip = LiquidGlassChip(this).apply {
                text = pl.name
                isCheckable = true
                isChecked = (pl.id == r.selectedPlaylistId)
                setTextColor(Color.WHITE)
                material = GlassMaterial.CLEAR
                blurAmount = 0.038f
                refractionHeight = 22f
                dispersionStrength = 0.24f
                checkedTint = if (pl.id == LocalPlaylist.ALL_SONGS_ID) 0x7700B8D4 else 0x771DB954
                configureChipForMode(this, pipelineMode)
                setOnClickListener {
                    BoostRepository.updateRuntime { it.copy(selectedPlaylistId = pl.id) }
                }
            }
            binding.chipGroupPlaylists.addView(chip)
        }
        glassCacheDirty = true
    }

    private fun showAddToPlaylistDialog(track: LocalAudioTrack) {
        val playlists = PlaylistStore.loadPlaylists(this)
        val names = playlists.map { "${it.name} (${it.trackIds.size})" } + "+ Create New Playlist..."
        AlertDialog.Builder(this)
            .setTitle("Add \"${track.title}\" to Playlist")
            .setItems(names.toTypedArray()) { _, which ->
                if (which == playlists.size) {
                    showPlaylistEditorDialog(existing = null, preselectedTrackId = track.id)
                } else {
                    val target = playlists[which]
                    val updated = PlaylistStore.addTrack(this, target.id, track.id)
                    BoostRepository.updateRuntime { it.copy(playlists = updated) }
                    BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_RELOAD_PLAYLISTS)
                    showGlassToast("Added to ${target.name}")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showPlaylistEditorDialog(existing: LocalPlaylist?, preselectedTrackId: Long?) {
        val allTracks = BoostRepository.runtime.value.localTracks
        if (allTracks.isEmpty()) {
            showGlassToast("Scan your phone songs first")
            return
        }

        val density = resources.displayMetrics.density
        val pad = (14f * density).roundToInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }

        val nameInput = EditText(this).apply {
            hint = "Playlist name (e.g. Night Slowed)"
            setText(existing?.name ?: "")
        }
        container.addView(nameInput)

        val filterInput = EditText(this).apply {
            hint = "Filter songs..."
        }
        container.addView(filterInput)

        val selectAllBtn = Button(this).apply {
            text = "Select / Clear All Visible"
        }
        container.addView(selectAllBtn)

        val selectedIds = mutableSetOf<Long>().apply {
            existing?.trackIds?.let { addAll(it) }
            preselectedTrackId?.let { add(it) }
        }

        var visibleTracks: List<LocalAudioTrack> = allTracks
        val listView = ListView(this).apply {
            choiceMode = ListView.CHOICE_MODE_MULTIPLE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (300f * density).roundToInt()
            )
        }
        container.addView(listView)

        fun refreshList(query: String) {
            visibleTracks = if (query.isBlank()) {
                allTracks
            } else {
                val q = query.lowercase()
                allTracks.filter { it.title.lowercase().contains(q) || it.artist.lowercase().contains(q) }
            }
            val labels = visibleTracks.map { "${it.title} • ${it.artist}" }
            listView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_multiple_choice, labels)
            visibleTracks.forEachIndexed { idx, tr ->
                listView.setItemChecked(idx, selectedIds.contains(tr.id))
            }
        }

        listView.setOnItemClickListener { _, _, position, _ ->
            val tr = visibleTracks[position]
            if (listView.isItemChecked(position)) selectedIds.add(tr.id) else selectedIds.remove(tr.id)
        }
        selectAllBtn.setOnClickListener {
            val allChecked = visibleTracks.all { selectedIds.contains(it.id) }
            if (allChecked) {
                visibleTracks.forEach { selectedIds.remove(it.id) }
            } else {
                visibleTracks.forEach { selectedIds.add(it.id) }
            }
            visibleTracks.forEachIndexed { idx, tr ->
                listView.setItemChecked(idx, selectedIds.contains(tr.id))
            }
        }
        filterInput.doAfterTextChanged { q ->
            refreshList(q?.toString()?.trim().orEmpty())
        }
        refreshList("")

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Create Spotify-Style Playlist" else "Edit \"${existing.name}\"")
            .setView(container)
            .setPositiveButton("Save Playlist") { _, _ ->
                val title = nameInput.text?.toString()?.trim().orEmpty()
                val updated = if (existing == null) {
                    PlaylistStore.createPlaylist(this, title, selectedIds.toList())
                } else {
                    val renamed = PlaylistStore.loadPlaylists(this).map { pl ->
                        if (pl.id == existing.id) {
                            pl.copy(
                                name = title.ifBlank { pl.name },
                                trackIds = selectedIds.toList()
                            )
                        } else pl
                    }
                    PlaylistStore.savePlaylists(this, renamed)
                    renamed
                }
                val activeId = existing?.id ?: updated.lastOrNull()?.id ?: LocalPlaylist.ALL_SONGS_ID
                BoostRepository.updateRuntime {
                    it.copy(playlists = updated, selectedPlaylistId = activeId)
                }
                BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_RELOAD_PLAYLISTS)
                showGlassToast("Playlist saved (${selectedIds.size} songs)")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun renderLocalSongChips(tracks: List<LocalAudioTrack>) {
        val pipelineMode = GlassRenderData.resolvePipelineMode(
            Build.VERSION.SDK_INT,
            BoostRepository.settings.value.liquidGlassEnabled
        )
        binding.chipGroupLocalSongs.removeAllViews()
        tracks.forEach { track ->
            val chip = LiquidGlassChip(this).apply {
                text = if (track.artist != "Local Audio") {
                    "${track.title} • ${track.artist}"
                } else {
                    track.title
                }
                isCheckable = true
                setTextColor(Color.WHITE)
                material = GlassMaterial.CLEAR
                blurAmount = 0.038f
                refractionHeight = 24f
                dispersionStrength = 0.28f
                checkedTint = 0x776D4AFF
                configureChipForMode(this, pipelineMode)
                setOnClickListener {
                    BoostForegroundService.playQueueTrack(
                        this@MainActivity,
                        track.id,
                        LocalPlaylist.ALL_SONGS_ID
                    )
                    showGlassToast("Playing: ${track.title}")
                }
            }
            binding.chipGroupLocalSongs.addView(chip)
        }
        glassCacheDirty = true
    }

    private var lastRecordedCrash: String? = null

    private fun installCrashRecorder() {
        try {
            val file = java.io.File(filesDir, "last_crash.txt")
            if (file.exists()) {
                lastRecordedCrash = file.readText().take(400).takeIf { it.isNotBlank() }
                file.delete()
            }
            val prev = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    val msg = "${thread.name}: ${throwable.stackTraceToString().take(1200)}"
                    java.io.File(filesDir, "last_crash.txt").writeText(msg)
                } catch (_: Throwable) {
                }
                prev?.uncaughtException(thread, throwable)
            }
        } catch (_: Throwable) {
        }
    }

    private fun showLastCrashIfAny() {
        val crash = lastRecordedCrash ?: return
        binding.rootStage.post {
            if (isFinishing || isDestroyed) return@post
            try {
                AlertDialog.Builder(this)
                    .setTitle("Previous Crash Report")
                    .setMessage(crash)
                    .setPositiveButton("OK", null)
                    .show()
            } catch (_: Throwable) {
            }
        }
    }

    private fun showGlassToast(message: String) {
        try {
            // Avoid LiquidGlassToast's second Window + DecorView.draw() which crashes after its 2s hide timer on scroll/GL stages.
            activeToast?.cancel()
            activeToast = Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).also { it.show() }
        } catch (_: Throwable) {
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        var cursor: Cursor? = null
        return try {
            cursor = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (cursor != null && cursor.moveToFirst()) {
                cursor.getString(0)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            cursor?.close()
        }
    }

    private fun openSettingsSafe(action: String) {
        try {
            startActivity(Intent(action))
        } catch (_: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Throwable) {
                showGlassToast("Could not open settings screen")
            }
        }
    }
}
