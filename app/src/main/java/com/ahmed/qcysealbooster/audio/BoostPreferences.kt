package com.ahmed.qcysealbooster.audio

import android.content.Context
import com.ahmed.qcysealbooster.model.AcousticProfile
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
            boostPercent = prefs.getInt(KEY_BOOST_PERCENT, 240).coerceIn(100, 1000),
            bassSlamPercent = prefs.getInt(KEY_BASS_SLAM, 65).coerceIn(0, 100),
            oceanDepthPercent = prefs.getInt(KEY_OCEAN_DEPTH, 75).coerceIn(0, 100),
            immersionPercent = prefs.getInt(KEY_IMMERSION, 65).coerceIn(0, 100),
            playbackSpeed = prefs.getFloat(KEY_PLAYBACK_SPEED, 1.0f).coerceIn(0.25f, 5.0f),
            reverbPercent = prefs.getInt(KEY_REVERB_PERCENT, 0).coerceIn(0, 100),
            linkSlowedPitch = prefs.getBoolean(KEY_LINK_PITCH, true),
            liquidGlassEnabled = prefs.getBoolean(KEY_LIQUID_GLASS, true),
            amoledMode = prefs.getBoolean(KEY_AMOLED_MODE, true),
            preset = BoostPreset.fromId(prefs.getString(KEY_PRESET, BoostPreset.OCEAN_IMMERSION.id)),
            acousticProfile = AcousticProfile.fromId(
                prefs.getString(KEY_ACOUSTIC_PROFILE, AcousticProfile.OVER_EAR_ANC.id)
            ),
            limiterEnabled = prefs.getBoolean(KEY_LIMITER, true),
            rawOverdriveEnabled = prefs.getBoolean(KEY_RAW_OVERDRIVE, false),
            globalMixEnabled = prefs.getBoolean(KEY_GLOBAL_MIX, true),
            customSubBassDb = prefs.getFloat(KEY_CUSTOM_SUB, 6.0f).coerceIn(-4f, 9f),
            customPunchDb = prefs.getFloat(KEY_CUSTOM_PUNCH, 4.2f).coerceIn(-4f, 8f),
            customWarmthDb = prefs.getFloat(KEY_CUSTOM_WARMTH, 3.5f).coerceIn(-4f, 7f),
            customVocalsDb = prefs.getFloat(KEY_CUSTOM_VOCALS, 0.5f).coerceIn(-6f, 6f),
            customAirDb = prefs.getFloat(KEY_CUSTOM_AIR, -5.2f).coerceIn(-8f, 4f)
        )
    }

    fun save(settings: BoostSettings) {
        prefs.edit()
            .putBoolean(KEY_MASTER_ENABLED, settings.masterEnabled)
            .putInt(KEY_BOOST_PERCENT, settings.boostPercent)
            .putInt(KEY_BASS_SLAM, settings.bassSlamPercent)
            .putInt(KEY_OCEAN_DEPTH, settings.oceanDepthPercent)
            .putInt(KEY_IMMERSION, settings.immersionPercent)
            .putFloat(KEY_PLAYBACK_SPEED, settings.playbackSpeed)
            .putInt(KEY_REVERB_PERCENT, settings.reverbPercent)
            .putBoolean(KEY_LINK_PITCH, settings.linkSlowedPitch)
            .putBoolean(KEY_LIQUID_GLASS, settings.liquidGlassEnabled)
            .putBoolean(KEY_AMOLED_MODE, settings.amoledMode)
            .putString(KEY_PRESET, settings.preset.id)
            .putString(KEY_ACOUSTIC_PROFILE, settings.acousticProfile.id)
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

    fun hasCompletedOnboarding(): Boolean =
        prefs.getBoolean(KEY_ONBOARDING_DONE, false)

    fun markOnboardingCompleted() {
        prefs.edit().putBoolean(KEY_ONBOARDING_DONE, true).apply()
    }

    private companion object {
        const val PREFS_NAME = "qcy_seal_booster_prefs_v40"
        const val KEY_MASTER_ENABLED = "master_enabled"
        const val KEY_BOOST_PERCENT = "boost_percent"
        const val KEY_BASS_SLAM = "bass_slam"
        const val KEY_OCEAN_DEPTH = "ocean_depth"
        const val KEY_IMMERSION = "immersion_percent"
        const val KEY_PLAYBACK_SPEED = "playback_speed"
        const val KEY_REVERB_PERCENT = "reverb_percent"
        const val KEY_LINK_PITCH = "link_pitch"
        const val KEY_LIQUID_GLASS = "liquid_glass_enabled"
        const val KEY_AMOLED_MODE = "amoled_mode"
        const val KEY_PRESET = "preset"
        const val KEY_ACOUSTIC_PROFILE = "acoustic_profile"
        const val KEY_ONBOARDING_DONE = "onboarding_done_v6"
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
