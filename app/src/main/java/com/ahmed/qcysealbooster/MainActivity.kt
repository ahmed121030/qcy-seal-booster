package com.ahmed.qcysealbooster

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ahmed.qcysealbooster.audio.BoostForegroundService
import com.ahmed.qcysealbooster.audio.BoostRepository
import com.ahmed.qcysealbooster.databinding.ActivityMainBinding
import com.ahmed.qcysealbooster.model.BoostPreset
import com.ahmed.qcysealbooster.model.BoostRuntimeStatus
import com.ahmed.qcysealbooster.model.BoostSettings
import com.google.android.material.slider.Slider
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var isProgrammaticUiUpdate = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Service works regardless, notification shows if granted */ }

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
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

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
            val p = BoostPreset.HAND_PRESS_SEAL
            BoostRepository.updateSettings(this) {
                it.copy(
                    masterEnabled = true,
                    preset = p,
                    boostPercent = 300,
                    bassSlamPercent = 100,
                    limiterEnabled = true
                )
            }
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_START_OR_SYNC)
        }

        binding.btnPanicKill.setOnClickListener {
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_PANIC_STOP)
            Toast.makeText(this, "Boost killed & bypassed", Toast.LENGTH_SHORT).show()
        }

        binding.sliderBoost.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || isProgrammaticUiUpdate) return@addOnChangeListener
            val pct = value.roundToInt().coerceIn(100, 300)
            BoostRepository.updateSettings(this) { it.copy(boostPercent = pct) }
        }

        binding.sliderBass.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || isProgrammaticUiUpdate) return@addOnChangeListener
            val pct = value.roundToInt().coerceIn(0, 100)
            BoostRepository.updateSettings(this) { it.copy(bassSlamPercent = pct) }
        }

        binding.chipGroupPresets.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isProgrammaticUiUpdate || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val preset = when (checkedIds.first()) {
                R.id.chipHandPress -> BoostPreset.HAND_PRESS_SEAL
                R.id.chipMaxLoudness -> BoostPreset.MAX_LOUDNESS
                R.id.chipSubQuake -> BoostPreset.SUB_QUAKE
                R.id.chipQcyBalanced -> BoostPreset.QCY_CLARITY
                R.id.chipCustom -> BoostPreset.CUSTOM
                else -> BoostPreset.HAND_PRESS_SEAL
            }
            BoostRepository.updateSettings(this) { current ->
                if (preset == BoostPreset.CUSTOM) {
                    current.copy(preset = preset)
                } else {
                    current.copy(
                        preset = preset,
                        boostPercent = preset.defaultBoostPercent,
                        bassSlamPercent = preset.defaultBassPercent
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
            BoostForegroundService.sendAction(this, BoostForegroundService.ACTION_TOGGLE_TEST_AUDIO)
        }

        binding.btnPickTrack.setOnClickListener {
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
        slider: Slider,
        updater: (BoostSettings, Float) -> BoostSettings
    ) {
        slider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || isProgrammaticUiUpdate) return@addOnChangeListener
            val snapped = ((value * 2f).roundToInt() / 2f)
            BoostRepository.updateSettings(this) { current -> updater(current, snapped) }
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

            binding.boostMeter.setMeterState(s.boostPercent, s.bassSlamPercent, s.masterEnabled)
            binding.tvBoostPercent.text = "${s.boostPercent}%"
            binding.tvBassPercent.text = "${s.bassSlamPercent}%"

            setSliderSafely(binding.sliderBoost, s.boostPercent.toFloat())
            setSliderSafely(binding.sliderBass, s.bassSlamPercent.toFloat())

            binding.tvPresetSubtitle.text = s.preset.subtitle
            val chipId = when (s.preset) {
                BoostPreset.HAND_PRESS_SEAL -> R.id.chipHandPress
                BoostPreset.MAX_LOUDNESS -> R.id.chipMaxLoudness
                BoostPreset.SUB_QUAKE -> R.id.chipSubQuake
                BoostPreset.QCY_CLARITY -> R.id.chipQcyBalanced
                BoostPreset.CUSTOM -> R.id.chipCustom
            }
            if (binding.chipGroupPresets.checkedChipId != chipId) {
                binding.chipGroupPresets.check(chipId)
            }

            val subVal = if (s.preset == BoostPreset.CUSTOM) s.customSubBassDb else s.preset.subBassDb
            val punchVal = if (s.preset == BoostPreset.CUSTOM) s.customPunchDb else s.preset.punchBassDb
            val warmthVal = if (s.preset == BoostPreset.CUSTOM) s.customWarmthDb else s.preset.warmthDb
            val vocalsVal = if (s.preset == BoostPreset.CUSTOM) s.customVocalsDb else s.preset.vocalsDb
            val airVal = if (s.preset == BoostPreset.CUSTOM) s.customAirDb else s.preset.airDb

            setSliderSafely(binding.sliderEqSub, subVal)
            setSliderSafely(binding.sliderEqPunch, punchVal)
            setSliderSafely(binding.sliderEqWarmth, warmthVal)
            setSliderSafely(binding.sliderEqVocals, vocalsVal)
            setSliderSafely(binding.sliderEqAir, airVal)

            binding.tvEqSub.text = formatDb(subVal)
            binding.tvEqPunch.text = formatDb(punchVal)
            binding.tvEqWarmth.text = formatDb(warmthVal)
            binding.tvEqVocals.text = formatDb(vocalsVal)
            binding.tvEqAir.text = formatDb(airVal)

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
                append("No active sessions yet. Play Spotify/YouTube Music or tap 'Play Bass Test'.")
            } else {
                r.sessions.forEach { sess ->
                    val state = if (sess.active) "ACTIVE" else "STANDBY"
                    appendLine("[#${sess.sessionId}] ${sess.packageName} -> $state (${sess.engineLabel})")
                }
                if (r.sessions.none { it.sessionId > 0 }) {
                    append("Tip: لو Spotify/YouTube Music شغال قبل ما تفتح البرنامج، اعمل Pause و Play عشان يلقط الجلسة.")
                }
            }
        }.trimEnd()
        binding.tvDiagnostics.text = diagText
    }

    private fun setSliderSafely(slider: Slider, rawValue: Float) {
        val clamped = rawValue.coerceIn(slider.valueFrom, slider.valueTo)
        val step = slider.stepSize
        val aligned = if (step > 0f) {
            ((clamped / step).roundToInt() * step).coerceIn(slider.valueFrom, slider.valueTo)
        } else {
            clamped
        }
        if (slider.value != aligned) {
            slider.value = aligned
        }
    }

    private fun formatDb(db: Float): String {
        val sign = if (db >= 0f) "+" else ""
        return "$sign${"%.1f".format(db)} dB"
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
