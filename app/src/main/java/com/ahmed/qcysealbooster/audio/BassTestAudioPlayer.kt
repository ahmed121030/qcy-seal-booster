package com.ahmed.qcysealbooster.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Provides an instant in-app bass test source (either a synthesized 808 sub-bass + kick loop
 * or a user-chosen local audio file) with a guaranteed, trackable AudioSessionId so the user
 * can A/B test the DSP boost and "Hand-Press Seal" feel immediately on QCY H3 Lite.
 */
class BassTestAudioPlayer(
    private val context: Context,
    private val onSessionReady: (sessionId: Int, label: String) -> Unit,
    private val onSessionClosed: (sessionId: Int) -> Unit,
    private val onPlaybackChanged: (playing: Boolean, label: String) -> Unit
) {
    @Volatile
    private var isPlayingSynth = false
    private var synthThread: Thread? = null
    private var synthTrack: AudioTrack? = null
    private var activeSynthSessionId: Int = AudioManager.ERROR

    private var mediaPlayer: MediaPlayer? = null
    private var activeMediaSessionId: Int = AudioManager.ERROR

    private var customTrackUri: Uri? = null
    private var customTrackLabel: String? = null

    fun setCustomTrack(uri: Uri, label: String) {
        val wasPlaying = isPlaying()
        stop()
        customTrackUri = uri
        customTrackLabel = label
        if (wasPlaying) {
            start()
        } else {
            onPlaybackChanged(false, label)
        }
    }

    fun clearCustomTrack() {
        val wasPlaying = isPlaying()
        stop()
        customTrackUri = null
        customTrackLabel = null
        if (wasPlaying) {
            start()
        } else {
            onPlaybackChanged(false, DEFAULT_SYNTH_LABEL)
        }
    }

    fun isPlaying(): Boolean = isPlayingSynth || (mediaPlayer?.isPlaying == true)

    fun currentLabel(): String = customTrackLabel ?: DEFAULT_SYNTH_LABEL

    fun toggle() {
        if (isPlaying()) stop() else start()
    }

    fun start() {
        stop()
        val uri = customTrackUri
        if (uri != null) {
            startMediaPlayer(uri, customTrackLabel ?: "Local Audio")
        } else {
            startSynthesizedGroove()
        }
    }

    fun stop() {
        isPlayingSynth = false
        try {
            synthTrack?.pause()
            synthTrack?.flush()
            synthTrack?.release()
        } catch (_: Throwable) {
        }
        synthTrack = null
        synthThread = null
        if (activeSynthSessionId != AudioManager.ERROR) {
            onSessionClosed(activeSynthSessionId)
            activeSynthSessionId = AudioManager.ERROR
        }

        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Throwable) {
        }
        mediaPlayer = null
        if (activeMediaSessionId != AudioManager.ERROR) {
            onSessionClosed(activeMediaSessionId)
            activeMediaSessionId = AudioManager.ERROR
        }

        onPlaybackChanged(false, currentLabel())
    }

    private fun startMediaPlayer(uri: Uri, label: String) {
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(context, uri)
                isLooping = true
                prepare()
            }
            activeMediaSessionId = mp.audioSessionId
            mediaPlayer = mp
            onSessionReady(activeMediaSessionId, "Test Player ($label)")
            mp.start()
            onPlaybackChanged(true, label)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed playing local track, falling back to synth groove", t)
            customTrackUri = null
            customTrackLabel = null
            startSynthesizedGroove()
        }
    }

    private fun startSynthesizedGroove() {
        val sampleRate = 44100
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferBytes = maxOf(minBuf, 4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        synthTrack = track
        activeSynthSessionId = track.audioSessionId
        onSessionReady(activeSynthSessionId, "In-App Bass Test")

        val groovePcm = generateBassGrooveLoop(sampleRate)
        isPlayingSynth = true
        track.play()
        onPlaybackChanged(true, DEFAULT_SYNTH_LABEL)

        synthThread = thread(name = "BassTestSynth") {
            var offset = 0
            val chunkSamples = 2048
            while (isPlayingSynth) {
                val end = minOf(offset + chunkSamples, groovePcm.size)
                val written = track.write(groovePcm, offset, end - offset)
                if (written < 0) break
                offset = if (end >= groovePcm.size) 0 else end
            }
        }
    }

    /**
     * Generates a clean 2-second 120 BPM punchy kick + deep 808 sub-bass + crisp transient loop
     * calibrated with headroom (~ -6 dBFS) so the booster can demonstrate massive clean lift.
     */
    private fun generateBassGrooveLoop(sampleRate: Int): ShortArray {
        val durationSec = 2.0
        val totalFrames = (sampleRate * durationSec).toInt()
        val pcm = ShortArray(totalFrames * 2)
        val beatFrames = sampleRate / 2 // 120 BPM = 0.5s per beat

        var subPhase = 0.0
        var kickPhase = 0.0

        for (frame in 0 until totalFrames) {
            val beatIndex = frame / beatFrames
            val beatLocalSec = (frame % beatFrames) / sampleRate.toDouble()

            // Punchy kick sweep from 135 Hz down to 44 Hz on every beat.
            val kickFreq = 44.0 + 91.0 * exp(-beatLocalSec * 36.0)
            kickPhase += 2.0 * PI * kickFreq / sampleRate
            val kickEnv = exp(-beatLocalSec * 12.0)
            val kick = sin(kickPhase) * kickEnv * 0.55

            // Deep 808 sub-bass notes (41 Hz -> 49 Hz -> 36.7 Hz -> 44 Hz).
            val subFreq = when (beatIndex) {
                0 -> 41.2
                1 -> 49.0
                2 -> 36.7
                else -> 44.0
            }
            subPhase += 2.0 * PI * subFreq / sampleRate
            val subEnv = (1.0 - exp(-beatLocalSec * 40.0)) * exp(-beatLocalSec * 2.2)
            val sub = sin(subPhase) * subEnv * 0.45

            // Gentle crisp hi-hat offbeat pulse for midrange/air A/B clarity.
            val halfBeatSec = ((frame + beatFrames / 2) % beatFrames) / sampleRate.toDouble()
            val hatEnv = exp(-halfBeatSec * 90.0)
            val hatWave = sin(2.0 * PI * 6800.0 * (frame / sampleRate.toDouble())) +
                0.5 * sin(2.0 * PI * 9400.0 * (frame / sampleRate.toDouble()))
            val hat = hatWave * hatEnv * 0.10

            // Warm saturation while keeping generous headroom for booster comparison.
            val mixed = tanh((kick + sub + hat) * 0.85) * 0.62
            val sample = (mixed * Short.MAX_VALUE).toInt().coerceIn(
                Short.MIN_VALUE.toInt(),
                Short.MAX_VALUE.toInt()
            ).toShort()

            val idx = frame * 2
            pcm[idx] = sample
            pcm[idx + 1] = sample
        }
        return pcm
    }

    private companion object {
        const val TAG = "BassTestAudioPlayer"
        const val DEFAULT_SYNTH_LABEL = "Built-in 808 Bass Groove"
    }
}
