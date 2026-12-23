package com.ahmed.qcysealbooster.audio

import android.content.Context
import com.ahmed.qcysealbooster.model.BoostPreset
import com.ahmed.qcysealbooster.model.BoostSettings

/**
 * Persists user tuning settings across app launches and service restarts.
 */
class BoostPreferences(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): BoostSettings {
        return BoostSettings(
            masterEnabled = prefs.getBoolean(KEY_MASTER_ENABLED, false),
            boostPercent = prefs.getInt(KEY_BOOST_PERCENT, 270).coerceIn(100, 300),
            bassSlamPercent = prefs.getInt(KEY_BASS_SLAM, 90).coerceIn(0, 100),
            preset = BoostPreset.fromId(prefs.getString(KEY_PRESET, BoostPreset.HAND_PRESS_SEAL.id)),
            limiterEnabled = prefs.getBoolean(KEY_LIMITER, true),
            rawOverdriveEnabled = prefs.getBoolean(KEY_RAW_OVERDRIVE, false),
            globalMixEnabled = prefs.getBoolean(KEY_GLOBAL_MIX, true),
            customSubBassDb = prefs.getFloat(KEY_CUSTOM_SUB, 9.0f),
            customPunchDb = prefs.getFloat(KEY_CUSTOM_PUNCH, 8.0f),
            customWarmthDb = prefs.getFloat(KEY_CUSTOM_WARMTH, 2.0f),
            customVocalsDb = prefs.getFloat(KEY_CUSTOM_VOCALS, 2.5f),
            customAirDb = prefs.getFloat(KEY_CUSTOM_AIR, 2.0f)
        )
    }

    fun save(settings: BoostSettings) {
        prefs.edit()
            .putBoolean(KEY_MASTER_ENABLED, settings.masterEnabled)
            .putInt(KEY_BOOST_PERCENT, settings.boostPercent)
            .putInt(KEY_BASS_SLAM, settings.bassSlamPercent)
            .putString(KEY_PRESET, settings.preset.id)
            .putBoolean(KEY_LIMITER, settings.limiterEnabled)
            .putBoolean(KEY_RAW_OVERDRIVE, settings.rawOverdriveEnabled)
            .putBoolean(KEY_GLOBAL_MIX, settings.globalMixEnabled)
            .putFloat(KEY_CUSTOM_SUB, settings.customSubBassDb)
            .putFloat(KEY_CUSTOM_PUNCH, settings.customPunchDb)
            .putFloat(KEY_CUSTOM_WARMTH, settings.customWarmthDb)
            .putFloat(KEY_CUSTOM_VOCALS, settings.customVocalsDb)
            .putFloat(KEY_CUSTOM_AIR, settings.customAirDb)
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "qcy_seal_booster_prefs"
        const val KEY_MASTER_ENABLED = "master_enabled"
        const val KEY_BOOST_PERCENT = "boost_percent"
        const val KEY_BASS_SLAM = "bass_slam"
        const val KEY_PRESET = "preset"
        const val KEY_LIMITER = "limiter"
        const val KEY_RAW_OVERDRIVE = "raw_overdrive"
        const val KEY_GLOBAL_MIX = "global_mix"
        const val KEY_CUSTOM_SUB = "custom_sub"
        const val KEY_CUSTOM_PUNCH = "custom_punch"
        const val KEY_CUSTOM_WARMTH = "custom_warmth"
        const val KEY_CUSTOM_VOCALS = "custom_vocals"
        const val KEY_CUSTOM_AIR = "custom_air"
    }
}
