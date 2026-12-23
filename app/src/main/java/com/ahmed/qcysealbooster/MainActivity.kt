package com.ahmed.qcysealbooster

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ahmed.qcysealbooster.audio.BoostForegroundService
import com.ahmed.qcysealbooster.audio.BoostRepository
import com.ahmed.qcysealbooster.databinding.ActivityMainBinding
import com.ahmed.qcysealbooster.model.BoostPreset
import com.ahmed.qcysealbooster.model.BoostRuntimeStatus
import com.ahmed.qcysealbooster.model.BoostSettings
import com.ahmed.qcysealbooster.ui.LiquidGlassCardView
import com.ahmed.qcysealbooster.ui.LiquidPillSlider
import com.ahmed.qcysealbooster.ui.SliderEffectStyle
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var glassCards: List<LiquidGlassCardView>
    private var isProgrammaticUiUpdate = false

    private val backdropTickListener = {
        if (::glassCards.isInitialized) {
            glassCards.forEach { it.invalidate() }
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Service works regardless; notification displays when granted */ }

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
        setupLiquidGlassCards()
        animateEntranceCards()
        configureSliders()

        BoostRepository.ensureInitialized(this)
        requestNotificationPermissionIfNeeded()

        setupListeners()
        observeState()

        BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_START_OR_SYNC)
    }

    override fun onResume() {
        super.onResume()
        BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_REFRESH_STATUS)
    }

    override fun onDestroy() {
        binding.liquidBackdrop.removeTickListener(backdropTickListener)
        super.onDestroy()
    }

    private fun applyEdgeToEdgePadding() {
        val basePadH = (16f * resources.displayMetrics.density).roundToInt()
        val basePadTop = (14f * resources.displayMetrics.density).roundToInt()
        val basePadBottom = (28f * resources.displayMetrics.density).roundToInt()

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

    private fun setupLiquidGlassCards() {
        glassCards = listOf(
            binding.cardHeader,
            binding.cardHero,
            binding.cardPresets,
            binding.cardEq,
            binding.cardTester,
            binding.cardEngine
        )
        glassCards.forEach { it.bindBackdrop(binding.liquidBackdrop) }
        binding.liquidBackdrop.addTickListener(backdropTickListener)
        binding.scrollRoot.setOnScrollChangeListener { _, _, _, _, _ ->
            glassCards.forEach { it.invalidate() }
        }
    }

    private fun animateEntranceCards() {
        val offsetPx = 28f * resources.displayMetrics.density
        glassCards.forEachIndexed { index, card ->
            card.alpha = 0f
            card.translationY = offsetPx
            card.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(index * 55L)
                .setDuration(480L)
                .setInterpolator(DecelerateInterpolator(2.0f))
                .start()
        }
    }

    private fun springTap(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        view.animate().cancel()
        view.scaleX = 0.94f
        view.scaleY = 0.94f
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(260L)
            .setInterpolator(OvershootInterpolator(2.2f))
            .start()
    }

    private fun configureSliders() {
        binding.sliderBoost.configure(
            from = 100f,
            to = 500f,
            step = 1f,
            initial = 215f,
            label = "Loudness Boost",
            suffix = "%",
            startColor = Color.parseColor("#00D8FF"),
            endColor = Color.parseColor("#6D4AFF"),
            style = SliderEffectStyle.SOUND_BOOST
        )
        binding.sliderOceanDepth.configure(
            from = 0f,
            to = 100f,
            step = 1f,
            initial = 75f,
            label = "عمق البحر (Ocean Depth)",
            suffix = "%",
            startColor = Color.parseColor("#00B8D4"),
            endColor = Color.parseColor("#2979FF"),
            style = SliderEffectStyle.OCEAN_WAVES
        )
        binding.sliderBass.configure(
            from = 0f,
            to = 100f,
            step = 1f,
            initial = 65f,
            label = "بيز خفي عميق (Felt Sub)",
            suffix = "%",
            startColor = Color.parseColor("#7C4DFF"),
            endColor = Color.parseColor("#FF4D8D"),
            style = SliderEffectStyle.BASS_PULSE
        )
        binding.sliderImmersion.configure(
            from = 0f,
            to = 100f,
            step = 1f,
            initial = 65f,
            label = "جوا الأغنية (Binaural 3D)",
            suffix = "%",
            startColor = Color.parseColor("#5C6BFF"),
            endColor = Color.parseColor("#00E5FF"),
            style = SliderEffectStyle.SPATIAL_ORBIT
        )

        binding.sliderEqSub.configure(
            from = -4f, to = 9f, step = 0.5f, initial = 6.0f,
            label = "Sub Weight (45 Hz)", suffix = " dB", plusSign = true,
            startColor = Color.parseColor("#6D4AFF"), endColor = Color.parseColor("#FF4D8D"),
            style = SliderEffectStyle.EQ_SHIMMER
        )
        binding.sliderEqPunch.configure(
            from = -4f, to = 8f, step = 0.5f, initial = 4.2f,
            label = "Kick Softness (80 Hz)", suffix = " dB", plusSign = true,
            startColor = Color.parseColor("#FF5C8D"), endColor = Color.parseColor("#9C4DFF"),
            style = SliderEffectStyle.EQ_SHIMMER
        )
        binding.sliderEqWarmth.configure(
            from = -4f, to = 7f, step = 0.5f, initial = 3.5f,
            label = "Liquid Body (140 Hz)", suffix = " dB", plusSign = true,
            startColor = Color.parseColor("#7C4DFF"), endColor = Color.parseColor("#4DA6FF"),
            style = SliderEffectStyle.EQ_SHIMMER
        )
        binding.sliderEqVocals.configure(
            from = -6f, to = 6f, step = 0.5f, initial = 0.5f,
            label = "Vocal Core (1 kHz)", suffix = " dB", plusSign = true,
            startColor = Color.parseColor("#00C4FF"), endColor = Color.parseColor("#49F2B8"),
            style = SliderEffectStyle.EQ_SHIMMER
        )
        binding.sliderEqAir.configure(
            from = -8f, to = 4f, step = 0.5f, initial = -5.2f,
            label = "Ocean Silk (Highs)", suffix = " dB", plusSign = true,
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

        binding.btnHandPressMax.setOnClickListener {
            springTap(it)
            val p = BoostPreset.OCEAN_IMMERSION
            BoostRepository.updateSettings(this) {
                it.copy(
                    masterEnabled = true,
                    preset = p,
                    boostPercent = p.defaultBoostPercent,
                    bassSlamPercent = p.defaultBassPercent,
                    oceanDepthPercent = p.defaultOceanDepthPercent,
                    immersionPercent = p.defaultImmersionPercent,
                    limiterEnabled = true,
                    rawOverdriveEnabled = false
                )
            }
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_START_OR_SYNC)
        }

        binding.btnPanicKill.setOnClickListener {
            springTap(it)
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_PANIC_STOP)
            Toast.makeText(this, "Boost killed & bypassed", Toast.LENGTH_SHORT).show()
        }

        binding.sliderBoost.onValueChangedListener = { value, fromUser ->
            if (fromUser && !isProgrammaticUiUpdate) {
                val pct = value.roundToInt().coerceIn(100, 500)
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

        binding.chipGroupPresets.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isProgrammaticUiUpdate || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val preset = when (checkedIds.first()) {
                R.id.chipOceanDepth -> BoostPreset.OCEAN_IMMERSION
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
                        immersionPercent = preset.defaultImmersionPercent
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

        binding.btnPlayTest.setOnClickListener {
            springTap(it)
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_TOGGLE_TEST_AUDIO)
        }

        binding.btnPickTrack.setOnClickListener {
            springTap(it)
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

            binding.tvPresetSubtitle.text = s.preset.subtitle
            val chipId = when (s.preset) {
                BoostPreset.OCEAN_IMMERSION -> R.id.chipOceanDepth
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

        binding.tvTestTrackName.text = "Source: ${r.testAudioSourceLabel}"
        binding.btnPlayTest.text = if (r.testAudioPlaying) "Stop Test" else "Play Bass Test"

        val diagText = buildString {
            appendLine("Service: ${if (r.serviceRunning) "Running" else "Standby"} | Media Vol: ${r.mediaVolumePercent}%")
            if (r.sessions.isEmpty()) {
                append("Play Spotify/YouTube Music or tap 'Play Bass Test'.")
            } else {
                r.sessions.forEach { sess ->
                    val state = if (sess.active) "ACTIVE" else "STANDBY"
                    appendLine("[#${sess.sessionId}] ${sess.packageName} -> $state (${sess.engineLabel})")
                }
                if (r.sessions.none { it.sessionId > 0 }) {
                    append("Tip: لو الأغنية شغالة قبل البرنامج اعمل Pause و Play عشان يلقطها.")
                }
            }
        }.trimEnd()
        binding.tvDiagnostics.text = diagText
    }

    private fun resolveDisplayName(uri: android.net.Uri): String? {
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
                Toast.makeText(this, "Could not open settings screen", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
