package com.ahmed.qcysealbooster.audio

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.ahmed.qcysealbooster.model.BackgroundNowPlaying

/**
 * Automatically discovers songs playing in background apps (Spotify, YouTube Music, YouTube,
 * Samsung Music, Chrome, etc.) via [MediaSessionManager], exposes their metadata & album art,
 * and allows remote Play/Pause/Next/Prev & session re-hook nudges.
 */
class MediaSessionListenerService : NotificationListenerService() {

    private var sessionManager: MediaSessionManager? = null
    private var trackedController: MediaController? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            bindBestController(controllers)
        }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publishNowPlaying()
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publishNowPlaying()
        }

        override fun onSessionDestroyed() {
            refreshActiveSessions(this@MediaSessionListenerService)
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        sessionManager = getSystemService(MEDIA_SESSION_SERVICE) as? MediaSessionManager
        try {
            val component = ComponentName(this, MediaSessionListenerService::class.java)
            sessionManager?.addOnActiveSessionsChangedListener(sessionsChangedListener, component)
            refreshActiveSessions(this)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed attaching MediaSession listener", t)
        }
    }

    override fun onListenerDisconnected() {
        try {
            sessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        } catch (_: Throwable) {
        }
        unbindController()
        if (instance === this) instance = null
        publishPermissionState(this)
        super.onListenerDisconnected()
    }

    private fun refreshFromManager() {
        val mgr = sessionManager ?: (getSystemService(MEDIA_SESSION_SERVICE) as? MediaSessionManager)
        sessionManager = mgr
        try {
            val component = ComponentName(this, MediaSessionListenerService::class.java)
            val list = mgr?.getActiveSessions(component).orEmpty()
            bindBestController(list)
        } catch (t: Throwable) {
            Log.w(TAG, "getActiveSessions failed", t)
        }
    }

    private fun bindBestController(controllers: List<MediaController>?) {
        val external = controllers.orEmpty().filter { it.packageName != packageName }
        val chosen = external.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: external.firstOrNull()

        if (chosen?.sessionToken != trackedController?.sessionToken) {
            unbindController()
            trackedController = chosen
            try {
                chosen?.registerCallback(controllerCallback, mainHandler)
            } catch (_: Throwable) {
            }
        }
        publishNowPlaying()
    }

    private fun unbindController() {
        try {
            trackedController?.unregisterCallback(controllerCallback)
        } catch (_: Throwable) {
        }
        trackedController = null
    }

    private fun publishNowPlaying() {
        val ctrl = trackedController
        if (ctrl == null) {
            BoostRepository.updateRuntime {
                it.copy(
                    backgroundNowPlaying = BackgroundNowPlaying(
                        notificationAccessGranted = hasNotificationAccess(this)
                    )
                )
            }
            return
        }

        val meta = ctrl.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: "Playing in background"
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        val art = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val playing = ctrl.playbackState?.state == PlaybackState.STATE_PLAYING
        val appLabel = resolveAppName(ctrl.packageName)

        BoostRepository.updateRuntime {
            it.copy(
                backgroundNowPlaying = BackgroundNowPlaying(
                    notificationAccessGranted = true,
                    packageName = ctrl.packageName,
                    appLabel = appLabel,
                    title = title,
                    artist = artist,
                    isPlaying = playing,
                    albumArt = art
                )
            )
        }
    }

    private fun resolveAppName(pkg: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Throwable) {
            pkg
        }
    }

    companion object {
        private const val TAG = "MediaSessionListener"

        @Volatile
        private var instance: MediaSessionListenerService? = null

        fun hasNotificationAccess(context: Context): Boolean {
            return NotificationManagerCompat.getEnabledListenerPackages(context)
                .contains(context.packageName)
        }

        fun publishPermissionState(context: Context) {
            val granted = hasNotificationAccess(context)
            BoostRepository.updateRuntime { status ->
                status.copy(
                    backgroundNowPlaying = status.backgroundNowPlaying.copy(
                        notificationAccessGranted = granted
                    )
                )
            }
            if (granted) {
                instance?.refreshFromManager()
            }
        }

        fun refreshActiveSessions(context: Context) {
            if (!hasNotificationAccess(context)) {
                publishPermissionState(context)
                return
            }
            instance?.refreshFromManager()
        }

        fun togglePlayPause() {
            val ctrl = instance?.trackedController ?: return
            val isPlaying = ctrl.playbackState?.state == PlaybackState.STATE_PLAYING
            if (isPlaying) ctrl.transportControls.pause() else ctrl.transportControls.play()
        }

        fun pauseIfPlaying() {
            val ctrl = instance?.trackedController ?: return
            if (ctrl.playbackState?.state == PlaybackState.STATE_PLAYING) {
                ctrl.transportControls.pause()
            }
        }

        fun skipNext() {
            instance?.trackedController?.transportControls?.skipToNext()
        }

        fun skipPrevious() {
            instance?.trackedController?.transportControls?.skipToPrevious()
        }

        /**
         * Nudges an already-playing external player (Pause -> Play after 120ms) so it
         * re-broadcasts ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION to BoostForegroundService.
         */
        fun nudgeSessionBroadcast() {
            val svc = instance ?: return
            val ctrl = svc.trackedController ?: return
            if (ctrl.playbackState?.state == PlaybackState.STATE_PLAYING) {
                ctrl.transportControls.pause()
                svc.mainHandler.postDelayed({
                    ctrl.transportControls.play()
                }, 140L)
            } else {
                ctrl.transportControls.play()
            }
        }
    }
}
