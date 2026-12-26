package com.ahmed.qcysealbooster.model

import android.graphics.Bitmap
import android.net.Uri

enum class PlaylistRepeatMode {
    ALL,
    ONE,
    OFF;

    fun next(): PlaylistRepeatMode = when (this) {
        ALL -> ONE
        ONE -> OFF
        OFF -> ALL
    }
}

data class LocalPlaylist(
    val id: String,
    val name: String,
    val trackIds: List<Long>
) {
    companion object {
        const val ALL_SONGS_ID = "__all_local_songs__"
    }
}

/**
 * Full configuration and live runtime state shared between services and MainActivity.
 */
data class BoostSettings(
    val masterEnabled: Boolean = false,
    val boostPercent: Int = 240,          // 100..1000
    val bassSlamPercent: Int = 65,        // 0..100 (felt sub-weight)
    val oceanDepthPercent: Int = 75,      // 0..100 (underwater silk absorption + liquid body)
    val immersionPercent: Int = 65,       // 0..100 (binaural wrap-around stage)
    val playbackSpeed: Float = 1.0f,      // 0.25..5.0 (in-app player & playlist playback)
    val reverbPercent: Int = 0,           // 0..100 (Stereo Schroeder Ocean Reverb)
    val linkSlowedPitch: Boolean = true,  // shifts pitch naturally with speed for Slowed + Reverb
    val liquidGlassEnabled: Boolean = true,// toggleable OFF for weaker devices
    val amoledMode: Boolean = true,       // Pure #000000 OLED canvas + high-contrast glass refractions
    val preset: BoostPreset = BoostPreset.OCEAN_IMMERSION,
    val acousticProfile: AcousticProfile = AcousticProfile.OVER_EAR_ANC,
    val limiterEnabled: Boolean = true,
    val rawOverdriveEnabled: Boolean = false,
    val globalMixEnabled: Boolean = true,
    val customSubBassDb: Float = 6.0f,    // -4..+9
    val customPunchDb: Float = 4.2f,      // -4..+8
    val customWarmthDb: Float = 3.5f,     // -4..+7
    val customVocalsDb: Float = 0.5f,     // -6..+6
    val customAirDb: Float = -5.2f        // -8..+4
) {
    /**
     * Resolves 10 Pre-EQ band gains for cutoff frequencies:
     * [30, 55, 95, 175, 350, 750, 1500, 2800, 5500, 12000 Hz].
     */
    fun resolveTenBandGainsDb(): FloatArray {
        val bassScale = 0.20f + (bassSlamPercent.coerceIn(0, 100) / 100f) * 0.80f
        val depthNorm = oceanDepthPercent.coerceIn(0, 100) / 100f

        val sub = if (preset == BoostPreset.CUSTOM) customSubBassDb else preset.subBassDb
        val punch = if (preset == BoostPreset.CUSTOM) customPunchDb else preset.punchBassDb
        val wrap = if (preset == BoostPreset.CUSTOM) customWarmthDb else preset.wrapWarmthDb
        val body = preset.lowMidBodyDb
        val vocals = if (preset == BoostPreset.CUSTOM) customVocalsDb else preset.vocalsDb
        val upperBase = preset.upperSmoothDb
        val airBase = if (preset == BoostPreset.CUSTOM) customAirDb else preset.oceanAirDb

        val scaledSub = ((sub * bassScale) + acousticProfile.subOffsetDb).coerceIn(-4f, 9.0f)
        val scaledPunch = ((punch * bassScale) + acousticProfile.punchOffsetDb).coerceIn(-4f, 8.0f)
        val scaledWrap = ((wrap * (0.55f + 0.45f * bassScale) + depthNorm * 0.8f) + acousticProfile.warmthOffsetDb).coerceIn(-4f, 7.5f)
        val scaledBody = (body + (depthNorm - 0.5f) * 1.4f).coerceIn(-3f, 4.0f)

        val depthUpperOffset = -(depthNorm * 2.2f)
        val depthAirOffset = -(depthNorm * 3.0f)

        val upperSmooth = if (preset == BoostPreset.CUSTOM) {
            (-1.2f + depthUpperOffset + acousticProfile.upperOffsetDb).coerceIn(-6.5f, 2f)
        } else {
            (upperBase * (0.4f + 0.6f * depthNorm) + acousticProfile.upperOffsetDb).coerceIn(-6.5f, 2f)
        }

        val silkAir = if (preset == BoostPreset.CUSTOM) {
            (airBase + acousticProfile.airOffsetDb).coerceIn(-8.5f, 4f)
        } else {
            (airBase * (0.35f + 0.65f * depthNorm) + depthAirOffset * 0.25f + acousticProfile.airOffsetDb).coerceIn(-8.5f, 4f)
        }

        val adjustedVocals = (vocals + acousticProfile.vocalsOffsetDb).coerceIn(-6f, 6f)
        val midAir = ((upperSmooth * 0.45f) + (silkAir * 0.55f)).coerceIn(-7.5f, 3f)

        return floatArrayOf(
            -2.5f,
            scaledSub,
            scaledPunch,
            scaledWrap,
            scaledBody,
            (adjustedVocals * 0.5f + depthNorm * 0.4f).coerceIn(-3f, 4f),
            adjustedVocals,
            upperSmooth,
            midAir,
            silkAir
        )
    }
}

data class ActiveSessionStatus(
    val sessionId: Int,
    val packageName: String,
    val engineLabel: String,
    val active: Boolean
)

data class BackgroundNowPlaying(
    val notificationAccessGranted: Boolean = false,
    val packageName: String = "",
    val appLabel: String = "",
    val title: String = "",
    val artist: String = "",
    val isPlaying: Boolean = false,
    val albumArt: Bitmap? = null
)

data class LocalAudioTrack(
    val id: Long,
    val uri: Uri,
    val title: String,
    val artist: String,
    val durationMs: Long
)

data class BoostRuntimeStatus(
    val serviceRunning: Boolean = false,
    val connectedOutputName: String = "Checking audio output...",
    val isBluetoothHeadset: Boolean = false,
    val mediaVolumePercent: Int = 0,
    val sessions: List<ActiveSessionStatus> = emptyList(),
    val testAudioPlaying: Boolean = false,
    val testAudioSourceLabel: String = "Built-in Deep Ocean Groove",
    val activeSpeedLabel: String = "1.00x",
    val reverbStatusLabel: String = "Ready",
    val backgroundNowPlaying: BackgroundNowPlaying = BackgroundNowPlaying(),
    val localTracks: List<LocalAudioTrack> = emptyList(),
    val audioLibraryGranted: Boolean = false,
    val playlists: List<LocalPlaylist> = emptyList(),
    val selectedPlaylistId: String = LocalPlaylist.ALL_SONGS_ID,
    val playingTrackId: Long? = null,
    val playingTrackTitle: String = "",
    val playingTrackArtist: String = "",
    val shuffleEnabled: Boolean = false,
    val repeatMode: PlaylistRepeatMode = PlaylistRepeatMode.ALL,
    val abBypassActive: Boolean = false,
    val sleepTimerRemainingSec: Int = 0
)
