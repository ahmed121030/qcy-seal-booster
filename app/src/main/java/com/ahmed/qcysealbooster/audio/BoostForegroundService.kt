package com.ahmed.qcysealbooster.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import android.os.SystemClock
import com.ahmed.qcysealbooster.BuildConfig
import com.ahmed.qcysealbooster.MainActivity
import com.ahmed.qcysealbooster.R
import com.ahmed.qcysealbooster.model.ActiveSessionStatus
import com.ahmed.qcysealbooster.model.BoostSettings
import com.ahmed.qcysealbooster.model.LocalAudioTrack
import com.ahmed.qcysealbooster.model.LocalPlaylist
import com.ahmed.qcysealbooster.model.PlaylistRepeatMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Foreground service keeping DSP hooks, Slowed+Reverb in-app playback, and session tracking live.
 */
class BoostForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var audioManager: AudioManager
    private lateinit var notificationManager: NotificationManager
    private lateinit var testPlayer: BassTestAudioPlayer

    private val engines = linkedMapOf<Int, DspSessionEngine>()
    private val sessionPackages = linkedMapOf<Int, String>()
    private var receiversRegistered = false
    private var abBypassActive = false
    private var sleepTimerEndElapsedMs = 0L

    private val sleepTimerRunnable = object : Runnable {
        override fun run() {
            if (sleepTimerEndElapsedMs <= 0L) return
            val remainingMs = sleepTimerEndElapsedMs - SystemClock.elapsedRealtime()
            if (remainingMs <= 0L) {
                finishSleepTimer()
                return
            }
            val remainingSec = ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
            val fadeFactor = if (remainingMs <= 10_000L) {
                (remainingMs / 10_000f).coerceIn(0.05f, 1.0f)
            } else {
                1.0f
            }
            testPlayer.setSleepFadeFactor(fadeFactor)
            BoostRepository.updateRuntime { it.copy(sleepTimerRemainingSec = remainingSec) }
            if (remainingSec % 15 == 0 || remainingSec <= 10) {
                updateNotificationIfNeeded()
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val sessionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            when (intent.action) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> {
                    val sessionId = intent.getIntExtra(
                        AudioEffect.EXTRA_AUDIO_SESSION,
                        AudioManager.ERROR
                    )
                    val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME) ?: "Media App"
                    if (sessionId > 0) {
                        sessionPackages[sessionId] = pkg
                        syncAllEngines()
                    }
                }
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                    val sessionId = intent.getIntExtra(
                        AudioEffect.EXTRA_AUDIO_SESSION,
                        AudioManager.ERROR
                    )
                    if (sessionId > 0) {
                        removeSessionEngine(sessionId)
                    }
                }
                VOLUME_CHANGED_ACTION -> {
                    refreshAudioDeviceAndVolume()
                }
            }
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshAudioDeviceAndVolume()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshAudioDeviceAndVolume()
        }
    }

    override fun onCreate() {
        super.onCreate()
        BoostRepository.ensureInitialized(this)
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager

        createNotificationChannel()

        testPlayer = BassTestAudioPlayer(
            context = this,
            onSessionReady = { sessionId, label ->
                sessionPackages[sessionId] = label
                syncAllEngines()
            },
            onSessionClosed = { sessionId ->
                removeSessionEngine(sessionId)
            },
            onPlaybackChanged = { playing, label, speedLabel, reverbLabel ->
                BoostRepository.updateRuntime {
                    it.copy(
                        testAudioPlaying = playing,
                        testAudioSourceLabel = label,
                        activeSpeedLabel = speedLabel,
                        reverbStatusLabel = reverbLabel
                    )
                }
                updateNotificationIfNeeded()
            },
            onTrackCompleted = {
                mainHandler.post { handleQueueTrackCompleted() }
            }
        )

        registerAudioReceivers()
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
        refreshAudioDeviceAndVolume()

        val savedPlaylists = PlaylistStore.loadPlaylists(this)
        BoostRepository.updateRuntime {
            it.copy(serviceRunning = true, playlists = savedPlaylists)
        }

        serviceScope.launch {
            BoostRepository.settings.collectLatest { settings ->
                try {
                    syncAllEngines(settings)
                    testPlayer.updateLiveSettings(settings)
                    updateNotificationIfNeeded()
                } catch (_: Throwable) {
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForeground()

        val settings = BoostRepository.settings.value
        when (intent?.action) {
            ACTION_PANIC_STOP -> {
                cancelSleepTimer()
                abBypassActive = false
                testPlayer.stop()
                BoostRepository.updateSettings(this) { it.copy(masterEnabled = false) }
                BoostRepository.updateRuntime { it.copy(abBypassActive = false) }
                releaseAllEngines()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SET_AB_BYPASS -> {
                abBypassActive = intent.getBooleanExtra(EXTRA_AB_BYPASS, false)
                BoostRepository.updateRuntime { it.copy(abBypassActive = abBypassActive) }
                syncAllEngines(settings)
                updateNotificationIfNeeded()
            }
            ACTION_SET_SLEEP_TIMER -> {
                val minutes = intent.getIntExtra(EXTRA_TIMER_MINUTES, 0).coerceIn(0, 180)
                if (minutes <= 0) {
                    cancelSleepTimer()
                } else {
                    startSleepTimer(minutes)
                }
            }
            ACTION_TOGGLE_BOOST -> {
                BoostRepository.updateSettings(this) { it.copy(masterEnabled = !it.masterEnabled) }
            }
            ACTION_TOGGLE_TEST_AUDIO -> {
                testPlayer.toggle(settings)
            }
            ACTION_SET_CUSTOM_TRACK -> {
                val uriStr = intent.getStringExtra(EXTRA_TRACK_URI)
                val label = intent.getStringExtra(EXTRA_TRACK_LABEL) ?: "Local Track"
                if (!uriStr.isNullOrBlank()) {
                    BoostRepository.updateRuntime { it.copy(playingTrackId = null, playingTrackTitle = label, playingTrackArtist = "Local File") }
                    testPlayer.loopSingleTrack = true
                    testPlayer.setCustomTrack(Uri.parse(uriStr), label)
                    testPlayer.start(settings)
                }
            }
            ACTION_CLEAR_CUSTOM_TRACK -> {
                BoostRepository.updateRuntime { it.copy(playingTrackId = null, playingTrackTitle = "", playingTrackArtist = "") }
                testPlayer.loopSingleTrack = true
                testPlayer.clearCustomTrack()
            }
            ACTION_PLAY_QUEUE_TRACK -> {
                val trackId = intent.getLongExtra(EXTRA_TRACK_ID, -1L)
                val playlistId = intent.getStringExtra(EXTRA_PLAYLIST_ID)
                if (playlistId != null) {
                    BoostRepository.updateRuntime { it.copy(selectedPlaylistId = playlistId) }
                }
                playTrackById(trackId, settings)
            }
            ACTION_PLAYLIST_PLAY_ALL -> {
                val playlistId = intent.getStringExtra(EXTRA_PLAYLIST_ID)
                if (playlistId != null) {
                    BoostRepository.updateRuntime { it.copy(selectedPlaylistId = playlistId) }
                }
                playCurrentPlaylistFromStartOrToggle(settings)
            }
            ACTION_PLAYLIST_NEXT -> {
                advanceQueue(delta = +1, settings = settings)
            }
            ACTION_PLAYLIST_PREV -> {
                advanceQueue(delta = -1, settings = settings)
            }
            ACTION_TOGGLE_SHUFFLE -> {
                BoostRepository.updateRuntime { it.copy(shuffleEnabled = !it.shuffleEnabled) }
            }
            ACTION_CYCLE_REPEAT -> {
                val nextMode = BoostRepository.runtime.value.repeatMode.next()
                BoostRepository.updateRuntime { it.copy(repeatMode = nextMode) }
                updateLoopBehaviorForQueue()
            }
            ACTION_RELOAD_PLAYLISTS -> {
                val reloaded = PlaylistStore.loadPlaylists(this)
                BoostRepository.updateRuntime { state ->
                    val validSelection = if (state.selectedPlaylistId == LocalPlaylist.ALL_SONGS_ID ||
                        reloaded.any { it.id == state.selectedPlaylistId }
                    ) state.selectedPlaylistId else LocalPlaylist.ALL_SONGS_ID
                    state.copy(playlists = reloaded, selectedPlaylistId = validSelection)
                }
            }
            ACTION_REFRESH_STATUS -> {
                refreshAudioDeviceAndVolume()
                syncAllEngines()
            }
            else -> {
                refreshAudioDeviceAndVolume()
                syncAllEngines()
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(sleepTimerRunnable)
        sleepTimerEndElapsedMs = 0L
        testPlayer.setSleepFadeFactor(1.0f)
        testPlayer.stop()
        releaseAllEngines()
        unregisterAudioReceivers()
        try {
            audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        } catch (_: Throwable) {
        }
        BoostRepository.updateRuntime {
            it.copy(
                serviceRunning = false,
                testAudioPlaying = false,
                abBypassActive = false,
                sleepTimerRemainingSec = 0,
                sessions = emptyList()
            )
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startSleepTimer(minutes: Int) {
        mainHandler.removeCallbacks(sleepTimerRunnable)
        sleepTimerEndElapsedMs = SystemClock.elapsedRealtime() + minutes * 60_000L
        testPlayer.setSleepFadeFactor(1.0f)
        BoostRepository.updateRuntime { it.copy(sleepTimerRemainingSec = minutes * 60) }
        updateNotificationIfNeeded()
        mainHandler.postDelayed(sleepTimerRunnable, 1000L)
    }

    private fun cancelSleepTimer() {
        mainHandler.removeCallbacks(sleepTimerRunnable)
        sleepTimerEndElapsedMs = 0L
        testPlayer.setSleepFadeFactor(1.0f)
        BoostRepository.updateRuntime { it.copy(sleepTimerRemainingSec = 0) }
        updateNotificationIfNeeded()
    }

    private fun finishSleepTimer() {
        mainHandler.removeCallbacks(sleepTimerRunnable)
        sleepTimerEndElapsedMs = 0L
        abBypassActive = false
        testPlayer.stop()
        testPlayer.setSleepFadeFactor(1.0f)
        MediaSessionListenerService.pauseIfPlaying()
        BoostRepository.updateSettings(this) { it.copy(masterEnabled = false) }
        BoostRepository.updateRuntime {
            it.copy(sleepTimerRemainingSec = 0, abBypassActive = false)
        }
        releaseAllEngines()
        updateNotificationIfNeeded()
    }

    private fun resolveActiveQueue(): List<LocalAudioTrack> {
        val r = BoostRepository.runtime.value
        return PlaylistStore.resolveTracksForPlaylist(r.selectedPlaylistId, r.playlists, r.localTracks)
    }

    private fun updateLoopBehaviorForQueue() {
        val r = BoostRepository.runtime.value
        val queueSize = resolveActiveQueue().size
        testPlayer.loopSingleTrack = when {
            r.playingTrackId == null -> true
            r.repeatMode == PlaylistRepeatMode.ONE -> true
            queueSize <= 1 && r.repeatMode == PlaylistRepeatMode.ALL -> true
            else -> false
        }
    }

    private fun playTrackById(trackId: Long, settings: BoostSettings) {
        val queue = resolveActiveQueue()
        val track = queue.firstOrNull { it.id == trackId }
            ?: BoostRepository.runtime.value.localTracks.firstOrNull { it.id == trackId }
            ?: return
        startQueueTrack(track, settings)
    }

    private fun playCurrentPlaylistFromStartOrToggle(settings: BoostSettings) {
        val queue = resolveActiveQueue()
        if (queue.isEmpty()) return
        val r = BoostRepository.runtime.value
        if (r.playingTrackId != null && queue.any { it.id == r.playingTrackId } && testPlayer.isPlaying()) {
            testPlayer.toggle(settings)
            return
        }
        val firstTrack = if (r.shuffleEnabled) queue.random() else queue.first()
        startQueueTrack(firstTrack, settings)
    }

    private fun startQueueTrack(track: LocalAudioTrack, settings: BoostSettings) {
        MediaSessionListenerService.pauseIfPlaying()
        BoostRepository.updateRuntime {
            it.copy(
                playingTrackId = track.id,
                playingTrackTitle = track.title,
                playingTrackArtist = track.artist
            )
        }
        updateLoopBehaviorForQueue()
        testPlayer.setCustomTrack(track.uri, track.title)
        testPlayer.start(settings)
    }

    private fun handleQueueTrackCompleted() {
        val r = BoostRepository.runtime.value
        if (r.playingTrackId == null) return
        if (r.repeatMode == PlaylistRepeatMode.ONE) {
            playTrackById(r.playingTrackId, BoostRepository.settings.value)
            return
        }
        val queue = resolveActiveQueue()
        if (queue.isEmpty()) return
        val curIdx = queue.indexOfFirst { it.id == r.playingTrackId }
        val nextTrack = when {
            r.shuffleEnabled && queue.size > 1 -> queue.filter { it.id != r.playingTrackId }.random()
            curIdx < 0 -> queue.first()
            curIdx + 1 < queue.size -> queue[curIdx + 1]
            r.repeatMode == PlaylistRepeatMode.ALL -> queue.first()
            else -> null
        }
        if (nextTrack != null) {
            startQueueTrack(nextTrack, BoostRepository.settings.value)
        } else {
            BoostRepository.updateRuntime { it.copy(testAudioPlaying = false) }
        }
    }

    private fun advanceQueue(delta: Int, settings: BoostSettings) {
        val queue = resolveActiveQueue()
        if (queue.isEmpty()) return
        val r = BoostRepository.runtime.value
        val curIdx = queue.indexOfFirst { it.id == r.playingTrackId }
        val nextTrack = when {
            r.shuffleEnabled && queue.size > 1 -> queue.filter { it.id != r.playingTrackId }.random()
            curIdx < 0 -> queue.first()
            else -> {
                val wrapped = ((curIdx + delta) % queue.size + queue.size) % queue.size
                queue[wrapped]
            }
        }
        startQueueTrack(nextTrack, settings)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerAudioReceivers() {
        if (receiversRegistered) return
        val filter = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(VOLUME_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(
            this,
            sessionReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        receiversRegistered = true
    }

    private fun unregisterAudioReceivers() {
        if (!receiversRegistered) return
        try {
            unregisterReceiver(sessionReceiver)
        } catch (_: Throwable) {
        } finally {
            receiversRegistered = false
        }
    }

    private fun syncAllEngines(settings: BoostSettings = BoostRepository.settings.value) {
        val effectiveSettings = if (abBypassActive) {
            settings.copy(masterEnabled = false)
        } else {
            settings
        }
        if (effectiveSettings.globalMixEnabled) {
            sessionPackages.putIfAbsent(0, "Global Mix (System)")
        } else if (sessionPackages.containsKey(0)) {
            sessionPackages.remove(0)
            engines.remove(0)?.release()
        }

        for ((sessionId, pkgName) in sessionPackages.toMap()) {
            val engine = engines.getOrPut(sessionId) { DspSessionEngine(sessionId, pkgName) }
            engine.apply(effectiveSettings)
        }

        val statuses = sessionPackages.entries.map { (id, pkg) ->
            val engine = engines[id]
            ActiveSessionStatus(
                sessionId = id,
                packageName = pkg,
                engineLabel = engine?.engineLabel ?: "Idle",
                active = engine?.isActive == true
            )
        }
        BoostRepository.updateRuntime { it.copy(sessions = statuses) }
    }

    private fun removeSessionEngine(sessionId: Int) {
        sessionPackages.remove(sessionId)
        engines.remove(sessionId)?.release()
        syncAllEngines()
    }

    private fun releaseAllEngines() {
        engines.values.forEach { it.release() }
        engines.clear()
        BoostRepository.updateRuntime { it.copy(sessions = emptyList()) }
    }

    private fun refreshAudioDeviceAndVolume() {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val btDevice = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        }
        val wiredDevice = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }

        val (outputName, isBt) = when {
            btDevice != null -> {
                val label = btDevice.productName?.toString()?.takeIf { it.isNotBlank() }
                    ?: "Bluetooth Headphones"
                "$label (Bluetooth)" to true
            }
            wiredDevice != null -> {
                val label = wiredDevice.productName?.toString()?.takeIf { it.isNotBlank() }
                    ?: "Wired / USB Headset"
                label to false
            }
            else -> "Phone Speaker (No Headphones)" to false
        }

        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val pct = ((curVol.toFloat() / maxVol.toFloat()) * 100f).roundToInt()

        BoostRepository.updateRuntime {
            it.copy(
                connectedOutputName = outputName,
                isBluetoothHeadset = isBt,
                mediaVolumePercent = pct
            )
        }
    }

    private fun ensureForeground() {
        try {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Throwable) {
        }
    }

    private fun stopForegroundCompat() {
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
    }

    private fun updateNotificationIfNeeded() {
        try {
            notificationManager.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Throwable) {
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.boost_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps bass enhancement, Ocean Depth, and Slowed+Reverb active in background"
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val settings = BoostRepository.settings.value
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BoostForegroundService::class.java).setAction(ACTION_TOGGLE_BOOST),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val panicIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, BoostForegroundService::class.java).setAction(ACTION_PANIC_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val sleepSec = BoostRepository.runtime.value.sleepTimerRemainingSec
        val sleepSuffix = if (sleepSec > 0) " • Sleep ${sleepSec / 60}m" else ""

        val title = when {
            abBypassActive -> "A/B Compare • Original Stock Sound"
            settings.masterEnabled -> "Boost ON • ${settings.boostPercent}% | Depth ${settings.oceanDepthPercent}%$sleepSuffix"
            else -> "Boost Bypassed • Standby$sleepSuffix"
        }

        val speedTag = "${"%.2f".format(settings.playbackSpeed)}x"
        val text = if (settings.masterEnabled) {
            "${settings.preset.title} • $speedTag | Reverb ${settings.reverbPercent}%"
        } else {
            getString(R.string.boost_standby_subtitle)
        }

        val toggleLabel = if (settings.masterEnabled) "Bypass" else "Enable"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_headphones_boost)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, toggleLabel, toggleIntent)
            .addAction(0, "Kill Boost", panicIntent)
            .build()
    }

    companion object {
        private val CHANNEL_ID = "${BuildConfig.APPLICATION_ID}_dsp_channel"
        private const val NOTIFICATION_ID = 3001
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"

        val ACTION_START_OR_SYNC = "${BuildConfig.APPLICATION_ID}.action.START_OR_SYNC"
        val ACTION_PANIC_STOP = "${BuildConfig.APPLICATION_ID}.action.PANIC_STOP"
        val ACTION_TOGGLE_BOOST = "${BuildConfig.APPLICATION_ID}.action.TOGGLE_BOOST"
        val ACTION_TOGGLE_TEST_AUDIO = "${BuildConfig.APPLICATION_ID}.action.TOGGLE_TEST_AUDIO"
        val ACTION_SET_CUSTOM_TRACK = "${BuildConfig.APPLICATION_ID}.action.SET_CUSTOM_TRACK"
        val ACTION_CLEAR_CUSTOM_TRACK = "${BuildConfig.APPLICATION_ID}.action.CLEAR_CUSTOM_TRACK"
        val ACTION_REFRESH_STATUS = "${BuildConfig.APPLICATION_ID}.action.REFRESH_STATUS"
        val ACTION_PLAY_QUEUE_TRACK = "${BuildConfig.APPLICATION_ID}.action.PLAY_QUEUE_TRACK"
        val ACTION_PLAYLIST_PLAY_ALL = "${BuildConfig.APPLICATION_ID}.action.PLAYLIST_PLAY_ALL"
        val ACTION_PLAYLIST_NEXT = "${BuildConfig.APPLICATION_ID}.action.PLAYLIST_NEXT"
        val ACTION_PLAYLIST_PREV = "${BuildConfig.APPLICATION_ID}.action.PLAYLIST_PREV"
        val ACTION_TOGGLE_SHUFFLE = "${BuildConfig.APPLICATION_ID}.action.TOGGLE_SHUFFLE"
        val ACTION_CYCLE_REPEAT = "${BuildConfig.APPLICATION_ID}.action.CYCLE_REPEAT"
        val ACTION_RELOAD_PLAYLISTS = "${BuildConfig.APPLICATION_ID}.action.RELOAD_PLAYLISTS"
        val ACTION_SET_AB_BYPASS = "${BuildConfig.APPLICATION_ID}.action.SET_AB_BYPASS"
        val ACTION_SET_SLEEP_TIMER = "${BuildConfig.APPLICATION_ID}.action.SET_SLEEP_TIMER"

        const val EXTRA_TRACK_URI = "extra_track_uri"
        const val EXTRA_TRACK_LABEL = "extra_track_label"
        const val EXTRA_TRACK_ID = "extra_track_id"
        const val EXTRA_PLAYLIST_ID = "extra_playlist_id"
        const val EXTRA_AB_BYPASS = "extra_ab_bypass"
        const val EXTRA_TIMER_MINUTES = "extra_timer_minutes"

        private fun startForegroundSafe(context: Context, intent: Intent) {
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Throwable) {
                try {
                    context.startService(intent)
                } catch (_: Throwable) {
                }
            }
        }

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, BoostForegroundService::class.java).setAction(action)
            startForegroundSafe(context, intent)
        }

        fun playCustomTrack(context: Context, uri: Uri, label: String) {
            val intent = Intent(context, BoostForegroundService::class.java)
                .setAction(ACTION_SET_CUSTOM_TRACK)
                .putExtra(EXTRA_TRACK_URI, uri.toString())
                .putExtra(EXTRA_TRACK_LABEL, label)
            startForegroundSafe(context, intent)
        }

        fun playQueueTrack(context: Context, trackId: Long, playlistId: String) {
            val intent = Intent(context, BoostForegroundService::class.java)
                .setAction(ACTION_PLAY_QUEUE_TRACK)
                .putExtra(EXTRA_TRACK_ID, trackId)
                .putExtra(EXTRA_PLAYLIST_ID, playlistId)
            startForegroundSafe(context, intent)
        }

        fun playPlaylist(context: Context, playlistId: String) {
            val intent = Intent(context, BoostForegroundService::class.java)
                .setAction(ACTION_PLAYLIST_PLAY_ALL)
                .putExtra(EXTRA_PLAYLIST_ID, playlistId)
            startForegroundSafe(context, intent)
        }

        fun setAbBypass(context: Context, active: Boolean) {
            val intent = Intent(context, BoostForegroundService::class.java)
                .setAction(ACTION_SET_AB_BYPASS)
                .putExtra(EXTRA_AB_BYPASS, active)
            startForegroundSafe(context, intent)
        }

        fun setSleepTimer(context: Context, minutes: Int) {
            val intent = Intent(context, BoostForegroundService::class.java)
                .setAction(ACTION_SET_SLEEP_TIMER)
                .putExtra(EXTRA_TIMER_MINUTES, minutes)
            startForegroundSafe(context, intent)
        }
    }
}
