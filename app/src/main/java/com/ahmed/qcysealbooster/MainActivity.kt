package com.ahmed.qcysealbooster

import android.Manifest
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
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ahmed.qcysealbooster.audio.BoostForegroundService
import com.ahmed.qcysealbooster.audio.BoostRepository
import com.ahmed.qcysealbooster.audio.LocalMusicScanner
import com.ahmed.qcysealbooster.audio.MediaSessionListenerService
import com.ahmed.qcysealbooster.databinding.ActivityMainBinding
import com.ahmed.qcysealbooster.model.BoostPreset
import com.ahmed.qcysealbooster.model.BoostRuntimeStatus
import com.ahmed.qcysealbooster.model.BoostSettings
import com.ahmed.qcysealbooster.model.LocalAudioTrack
import com.ahmed.qcysealbooster.ui.LiquidPillSlider
import com.ahmed.qcysealbooster.ui.SliderEffectStyle
import com.example.liquidglass.GlassMaterial
import com.example.liquidglass.LiquidGlassChip
import com.example.liquidglass.LiquidGlassToast
import com.example.liquidglass.LiquidGlassView
import com.example.liquidglass.ScrollEdgeBlurView
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var glassPanels: List<LiquidGlassView>
    private var isProgrammaticUiUpdate = false
    private var lastRenderedTrackIds: List<Long> = emptyList()
    private var matchedLocalTrack: LocalAudioTrack? = null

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
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyEdgeToEdgePadding()
        setupLiquidGlassSystem()
        animateEntranceCards()
        configureSliders()

        BoostRepository.ensureInitialized(this)
        requestNotificationPermissionIfNeeded()

        setupListeners()
        observeState()

        BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_START_OR_SYNC)
        handleIncomingAudioIntent(intent)
        refreshBackgroundAndLibrary()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingAudioIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_REFRESH_STATUS)
        refreshBackgroundAndLibrary()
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
            val songs = LocalMusicScanner.scanDeviceAudio(this@MainActivity, limit = 16)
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
        val basePadH = (16f * resources.displayMetrics.density).roundToInt()
        val basePadTop = (16f * resources.displayMetrics.density).roundToInt()
        val basePadBottom = (40f * resources.displayMetrics.density).roundToInt()

        ViewCompat.setOnApplyWindowInsetsListener(binding.contentContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                basePadH + bars.left,
                basePadTop + bars.top,
                basePadH + bars.right,
                basePadBottom + bars.bottom
            )
            insets
        }
    }

    private fun setupLiquidGlassSystem() {
        glassPanels = listOf(
            binding.cardHeader,
            binding.cardNowPlaying,
            binding.cardHero,
            binding.cardSlowedReverb,
            binding.cardPresets,
            binding.cardEq,
            binding.cardEngine
        )
        val sliderGlasses = listOf(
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
        val buttons = listOf(
            binding.btnEnableAutoDetect,
            binding.btnBgPrev,
            binding.btnBgPlayPause,
            binding.btnBgNext,
            binding.btnBgSyncHook,
            binding.btnPlayMatchedLocal,
            binding.btnHandPressMax,
            binding.btnPanicKill,
            binding.btnScanSongs,
            binding.btnPlayTest,
            binding.btnPickTrack,
            binding.btnResetSpeed,
            binding.btnBluetoothSettings,
            binding.btnDevOptions,
            binding.btnSoundSettings
        )
        glassPanels.forEach { panel ->
            panel.backdropSource = binding.liquidBackdrop
            panel.enableDynamicBackground = true
            panel.enablePressEffect = false
        }
        sliderGlasses.forEach { sg ->
            sg.backdropSource = binding.liquidBackdrop
            sg.enableDynamicBackground = true
            sg.enablePressEffect = false
        }
        buttons.forEach { btn ->
            btn.backdropSource = binding.liquidBackdrop
            btn.enableDynamicBackground = true
            btn.enablePressEffect = true
            btn.pressScale = 1.05f
        }
        binding.chipGroupPresets.backdropSource = binding.liquidBackdrop
        binding.chipGroupPresets.enableDynamicBackground = true
        binding.chipGroupLocalSongs.backdropSource = binding.liquidBackdrop
        binding.chipGroupLocalSongs.enableDynamicBackground = true

        binding.optionsGlassGroup.backdropSource = binding.liquidBackdrop
        binding.optionsGlassGroup.enableDynamicBackground = true

        binding.scrollEdgeTop.edge = ScrollEdgeBlurView.Edge.TOP
        binding.scrollEdgeTop.maxBlurRadius = 46f
        binding.scrollEdgeTop.bindScrollView(binding.scrollRoot)

        binding.scrollEdgeBottom.edge = ScrollEdgeBlurView.Edge.BOTTOM
        binding.scrollEdgeBottom.maxBlurRadius = 46f
        binding.scrollEdgeBottom.bindScrollView(binding.scrollRoot)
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
            label = "Loudness Boost", suffix = "%", decimals = 0,
            startColor = Color.parseColor("#00D8FF"), endColor = Color.parseColor("#6D4AFF"),
            style = SliderEffectStyle.SOUND_BOOST
        )
        binding.sliderOceanDepth.configure(
            from = 0f, to = 100f, step = 1f, initial = 75f,
            label = "عمق البحر (Ocean Depth)", suffix = "%", decimals = 0,
            startColor = Color.parseColor("#00B8D4"), endColor = Color.parseColor("#2979FF"),
            style = SliderEffectStyle.OCEAN_WAVES
        )
        binding.sliderBass.configure(
            from = 0f, to = 100f, step = 1f, initial = 65f,
            label = "بيز خفي عميق (Felt Sub)", suffix = "%", decimals = 0,
            startColor = Color.parseColor("#7C4DFF"), endColor = Color.parseColor("#FF4D8D"),
            style = SliderEffectStyle.BASS_PULSE
        )
        binding.sliderImmersion.configure(
            from = 0f, to = 100f, step = 1f, initial = 65f,
            label = "جوا الأغنية (Binaural 3D)", suffix = "%", decimals = 0,
            startColor = Color.parseColor("#5C6BFF"), endColor = Color.parseColor("#00E5FF"),
            style = SliderEffectStyle.SPATIAL_ORBIT
        )
        binding.sliderSpeed.configure(
            from = 0.25f, to = 5.00f, step = 0.05f, initial = 1.00f,
            label = "السرعة (Slowed / Fast)", suffix = "x", decimals = 2,
            startColor = Color.parseColor("#1CE89E"), endColor = Color.parseColor("#00C4FF"),
            style = SliderEffectStyle.SPEED_TIME
        )
        binding.sliderReverb.configure(
            from = 0f, to = 100f, step = 1f, initial = 0f,
            label = "Ocean Hall Reverb (صدى)", suffix = "%", decimals = 0,
            startColor = Color.parseColor("#6D4AFF"), endColor = Color.parseColor("#00E5FF"),
            style = SliderEffectStyle.REVERB_ECHO
        )

        binding.sliderEqSub.configure(
            from = -4f, to = 9f, step = 0.5f, initial = 6.0f,
            label = "Sub Weight (45 Hz)", suffix = " dB", plusSign = true, decimals = 1,
            startColor = Color.parseColor("#6D4AFF"), endColor = Color.parseColor("#FF4D8D"),
            style = SliderEffectStyle.EQ_SHIMMER
        )
        binding.sliderEqPunch.configure(
            from = -4f, to = 8f, step = 0.5f, initial = 4.2f,
            label = "Kick Softness (80 Hz)", suffix = " dB", plusSign = true, decimals = 1,
            startColor = Color.parseColor("#FF5C8D"), endColor = Color.parseColor("#9C4DFF"),
            style = SliderEffectStyle.EQ_SHIMMER
        )
        binding.sliderEqWarmth.configure(
            from = -4f, to = 7f, step = 0.5f, initial = 3.5f,
            label = "Liquid Body (140 Hz)", suffix = " dB", plusSign = true, decimals = 1,
            startColor = Color.parseColor("#7C4DFF"), endColor = Color.parseColor("#4DA6FF"),
            style = SliderEffectStyle.EQ_SHIMMER
        )
        binding.sliderEqVocals.configure(
            from = -6f, to = 6f, step = 0.5f, initial = 0.5f,
            label = "Vocal Core (1 kHz)", suffix = " dB", plusSign = true, decimals = 1,
            startColor = Color.parseColor("#00C4FF"), endColor = Color.parseColor("#49F2B8"),
            style = SliderEffectStyle.EQ_SHIMMER
        )
        binding.sliderEqAir.configure(
            from = -8f, to = 4f, step = 0.5f, initial = -5.2f,
            label = "Ocean Silk (Highs)", suffix = " dB", plusSign = true, decimals = 1,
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

    private fun setupListeners() {
        binding.switchMaster.setOnCheckedChangeListener { _, checked ->
            if (isProgrammaticUiUpdate) return@setOnCheckedChangeListener
            BoostRepository.updateSettings(this) { it.copy(masterEnabled = checked) }
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_START_OR_SYNC)
        }

        binding.btnEnableAutoDetect.setOnClickListener {
            openSettingsSafe(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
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
            showGlassToast("Synced background audio hook")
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
            BoostForegroundService.playCustomTrack(this, track.uri, track.title)
            showGlassToast("Playing Slowed+Reverb: ${track.title}")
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
            showGlassToast("Boost killed & bypassed")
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
            binding.switchMaster.text = if (s.masterEnabled) "ON" else "OFF"

            binding.liquidBackdrop.setVisualState(
                s.masterEnabled,
                maxOf(s.bassSlamPercent, s.oceanDepthPercent),
                s.amoledMode
            )
            binding.boostMeter.setMeterState(
                s.boostPercent,
                s.bassSlamPercent,
                s.oceanDepthPercent,
                s.immersionPercent,
                s.masterEnabled
            )

            binding.sliderBoost.value = s.boostPercent.toFloat()
            binding.sliderOceanDepth.value = s.oceanDepthPercent.toFloat()
            binding.sliderBass.value = s.bassSlamPercent.toFloat()
            binding.sliderImmersion.value = s.immersionPercent.toFloat()
            binding.sliderSpeed.value = s.playbackSpeed
            binding.sliderReverb.value = s.reverbPercent.toFloat()
            binding.switchSlowedPitch.isChecked = s.linkSlowedPitch

            binding.tvPresetSubtitle.text = s.preset.subtitle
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

            binding.switchAmoled.isChecked = s.amoledMode
            binding.switchLimiter.isChecked = s.limiterEnabled
            binding.switchOverdrive.isChecked = s.rawOverdriveEnabled
            binding.switchGlobalMix.isChecked = s.globalMixEnabled
        } finally {
            isProgrammaticUiUpdate = false
        }
    }

    private fun renderRuntime(r: BoostRuntimeStatus) {
        val btTag = if (r.isBluetoothHeadset) "🎧 " else "🔊 "
        binding.tvOutputDevice.text = "$btTag${r.connectedOutputName} • Vol ${r.mediaVolumePercent}%"

        // Render Auto Background Now Playing + live Album Art behind Liquid Glass backdrop!
        val np = r.backgroundNowPlaying
        binding.btnEnableAutoDetect.visibility =
            if (np.notificationAccessGranted) View.GONE else View.VISIBLE
        binding.layoutBgControls.visibility =
            if (np.notificationAccessGranted && np.title.isNotBlank()) View.VISIBLE else View.GONE

        if (!np.notificationAccessGranted) {
            binding.tvBgAppBadge.text = "AUTO BACKGROUND DETECTOR (مطلوب إذن الإشعارات)"
            binding.tvBgSongTitle.text = "فعّل قراءة الأغاني تلقائياً من الزرار تحت"
            binding.tvBgSongArtist.text = "هيعرف اسم الأغنية وصورتها من Spotify / YouTube لوحده"
            binding.ivAlbumArt.setImageResource(R.drawable.ic_headphones_boost)
            binding.liquidBackdrop.setAlbumArt(null)
        } else if (np.title.isBlank()) {
            binding.tvBgAppBadge.text = "AUTO DETECTOR READY • LISTENING"
            binding.tvBgSongTitle.text = "شغّل أي أغنية في الخلفية..."
            binding.tvBgSongArtist.text = "هتظهر هنا تلقائياً بصورتها وتحكمها"
            binding.ivAlbumArt.setImageResource(R.drawable.ic_headphones_boost)
            binding.liquidBackdrop.setAlbumArt(null)
        } else {
            val playIcon = if (np.isPlaying) "▶ PLAYING" else "⏸ PAUSED"
            binding.tvBgAppBadge.text = "${np.appLabel.uppercase()} • $playIcon"
            binding.tvBgSongTitle.text = np.title
            binding.tvBgSongArtist.text = np.artist.ifBlank { np.packageName }
            binding.btnBgPlayPause.text = if (np.isPlaying) "Pause" else "Play"
            if (np.albumArt != null) {
                binding.ivAlbumArt.setImageBitmap(np.albumArt)
                binding.liquidBackdrop.setAlbumArt(np.albumArt)
            } else {
                binding.ivAlbumArt.setImageResource(R.drawable.ic_headphones_boost)
                binding.liquidBackdrop.setAlbumArt(null)
            }
        }

        // Smart match between background song and local phone audio library.
        matchedLocalTrack = if (np.title.isNotBlank() && r.localTracks.isNotEmpty()) {
            val query = np.title.lowercase().trim()
            r.localTracks.firstOrNull {
                it.title.lowercase().contains(query) || query.contains(it.title.lowercase())
            }
        } else {
            null
        }
        binding.btnPlayMatchedLocal.visibility =
            if (matchedLocalTrack != null) View.VISIBLE else View.GONE

        // Render Auto-Scanned Local Library Liquid Glass Chips.
        binding.btnScanSongs.visibility = if (r.audioLibraryGranted) View.GONE else View.VISIBLE
        binding.scrollLocalSongs.visibility =
            if (r.audioLibraryGranted && r.localTracks.isNotEmpty()) View.VISIBLE else View.GONE

        val newIds = r.localTracks.map { it.id }
        if (newIds != lastRenderedTrackIds) {
            lastRenderedTrackIds = newIds
            renderLocalSongChips(r.localTracks)
        }

        binding.tvTestTrackName.text =
            "Source: ${r.testAudioSourceLabel} • ${r.activeSpeedLabel} | ${r.reverbStatusLabel}"
        binding.btnPlayTest.text = if (r.testAudioPlaying) "Stop" else "Play Track"

        val diagText = buildString {
            appendLine("Service: ${if (r.serviceRunning) "Running" else "Standby"} | Media Vol: ${r.mediaVolumePercent}%")
            if (r.sessions.isEmpty()) {
                append("Play Spotify/YouTube Music or tap any song above.")
            } else {
                r.sessions.forEach { sess ->
                    val state = if (sess.active) "ACTIVE" else "STANDBY"
                    appendLine("[#${sess.sessionId}] ${sess.packageName} -> $state (${sess.engineLabel})")
                }
                if (r.sessions.none { it.sessionId > 0 } && np.title.isNotBlank()) {
                    append("Tip: لو الأغنية شغالة من قبل البرنامج اضغط زر Sync فوق عشان يلقط الـ Session فوراً.")
                }
            }
        }.trimEnd()
        binding.tvDiagnostics.text = diagText
    }

    private fun renderLocalSongChips(tracks: List<LocalAudioTrack>) {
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
                backdropSource = binding.liquidBackdrop
                enableDynamicBackground = true
                setOnClickListener {
                    BoostForegroundService.playCustomTrack(this@MainActivity, track.uri, track.title)
                    showGlassToast("Playing: ${track.title}")
                }
            }
            binding.chipGroupLocalSongs.addView(chip)
        }
    }

    private fun showGlassToast(message: String) {
        try {
            LiquidGlassToast.makeText(this, message, LiquidGlassToast.LENGTH_SHORT).show()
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
