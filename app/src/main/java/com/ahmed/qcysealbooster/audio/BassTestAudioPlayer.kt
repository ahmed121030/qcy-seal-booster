package com.ahmed.qcysealbooster.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.audiofx.EnvironmentalReverb
import android.media.audiofx.PresetReverb
import android.net.Uri
import android.util.Log
import com.ahmed.qcysealbooster.model.BoostSettings
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * In-app audio & test groove player with real-time Slowed + Reverb (0.25x - 5.0x speed,
 * optional pitch-linked slowed feel, and EnvironmentalReverb / PresetReverb auxiliary send).
 */
class BassTestAudioPlayer(
    private val context: Context,
    private val onSessionReady: (sessionId: Int, label: String) -> Unit,
    private val onSessionClosed: (sessionId: Int) -> Unit,
    private val onPlaybackChanged: (
        playing: Boolean,
        label: String,
        speedLabel: String,
        reverbLabel: String
    ) -> Unit
) {
    @Volatile
    private var isPlayingSynth = false
    private var synthThread: Thread? = null
    private var synthTrack: AudioTrack? = null
    private var activeSynthSessionId: Int = AudioManager.ERROR

    private var mediaPlayer: MediaPlayer? = null
    private var activeMediaSessionId: Int = AudioManager.ERROR

    private var envReverb: EnvironmentalReverb? = null
    private var presetReverb: PresetReverb? = null

    private var customTrackUri: Uri? = null
    private var customTrackLabel: String? = null
    private var lastSettings: BoostSettings = BoostSettings()
    private var lastActiveSpeedLabel: String = "1.00x"
    private var lastReverbLabel: String = "Ready"

    fun setCustomTrack(uri: Uri, label: String) {
        stop()
        customTrackUri = uri
        customTrackLabel = label
        emitPlaybackChanged(false)
    }

    fun clearCustomTrack() {
        val wasPlaying = isPlaying()
        stop()
        customTrackUri = null
        customTrackLabel = null
        if (wasPlaying) {
            start(lastSettings)
        } else {
            emitPlaybackChanged(false)
        }
    }

    fun isPlaying(): Boolean = isPlayingSynth || (mediaPlayer?.isPlaying == true)

    fun currentLabel(): String = customTrackLabel ?: DEFAULT_SYNTH_LABEL

    fun toggle(settings: BoostSettings) {
        lastSettings = settings
        if (isPlaying()) stop() else start(settings)
    }

    fun updateLiveSettings(settings: BoostSettings) {
        lastSettings = settings
        applyReverbAndSpeed(settings)
        emitPlaybackChanged(isPlaying())
    }

    fun start(settings: BoostSettings = lastSettings) {
        lastSettings = settings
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

        releaseReverbs()
        emitPlaybackChanged(false)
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
            attachReverbToSession(mp, null)
            onSessionReady(activeMediaSessionId, "Slowed Player ($label)")
            mp.start()
            applyReverbAndSpeed(lastSettings)
            emitPlaybackChanged(true)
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
        attachReverbToSession(null, track)
        onSessionReady(activeSynthSessionId, "In-App Ocean Groove")

        val groovePcm = generateBassGrooveLoop(sampleRate)
        isPlayingSynth = true
        track.play()
        applyReverbAndSpeed(lastSettings)
        emitPlaybackChanged(true)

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

    private fun attachReverbToSession(mp: MediaPlayer?, track: AudioTrack?) {
        val reverbId = ensureReverbEffect()
        if (reverbId != null) {
            try {
                mp?.attachAuxEffect(reverbId)
                track?.attachAuxEffect(reverbId)
            } catch (t: Throwable) {
                Log.w(TAG, "attachAuxEffect failed", t)
            }
        }
    }

    private fun ensureReverbEffect(): Int? {
        envReverb?.let { return it.id }
        presetReverb?.let { return it.id }

        envReverb = try {
            EnvironmentalReverb(0, 0).apply {
                roomLevel = (-250).toShort()
                roomHFLevel = (-650).toShort()
                decayTime = 3400
                decayHFRatio = 420.toShort()
                reverbLevel = 0.toShort()
                diffusion = 1000.toShort()
                density = 1000.toShort()
                enabled = true
            }
        } catch (t: Throwable) {
            Log.w(TAG, "EnvironmentalReverb init failed, trying PresetReverb", t)
            null
        }
        envReverb?.let {
            lastReverbLabel = "Ocean Hall Reverb"
            return it.id
        }

        presetReverb = try {
            PresetReverb(0, 0).apply {
                preset = PresetReverb.PRESET_LARGEHALL
                enabled = true
            }
        } catch (t: Throwable) {
            Log.w(TAG, "PresetReverb init failed", t)
            null
        }
        presetReverb?.let {
            lastReverbLabel = "Hall Preset Reverb"
            return it.id
        }

        lastReverbLabel = "Reverb Unavailable"
        return null
    }

    private fun applyReverbAndSpeed(settings: BoostSettings) {
        val reverbSend = if (settings.masterEnabled || isPlaying()) {
            (settings.reverbPercent.coerceIn(0, 100) / 100f)
        } else {
            0f
        }
        try {
            envReverb?.apply {
                enabled = settings.reverbPercent > 0
                decayTime = (1400 + settings.reverbPercent * 26).coerceIn(1200, 4200)
            }
            presetReverb?.enabled = settings.reverbPercent > 0
            mediaPlayer?.setAuxEffectSendLevel(reverbSend)
            synthTrack?.setAuxEffectSendLevel(reverbSend)
            if (envReverb != null) {
                lastReverbLabel = if (settings.reverbPercent > 0) {
                    "Ocean Reverb ${settings.reverbPercent}%"
                } else {
                    "Reverb Off"
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed updating reverb send", t)
        }

        val targetSpeed = settings.playbackSpeed.coerceIn(0.25f, 5.0f)
        val targetPitch = if (settings.linkSlowedPitch) {
            (1f + (targetSpeed - 1f) * 0.55f).coerceIn(0.38f, 2.2f)
        } else {
            1.0f
        }

        mediaPlayer?.let { mp ->
            if (mp.isPlaying) {
                val applied = applyPlaybackParamsSafe(
                    desiredSpeed = targetSpeed,
                    desiredPitch = targetPitch,
                    setter = { sp, pt ->
                        val params = try {
                            mp.playbackParams
                        } catch (_: Throwable) {
                            PlaybackParams().allowDefaults()
                        }
                        params.speed = sp
                        params.pitch = pt
                        params.audioFallbackMode = PlaybackParams.AUDIO_FALLBACK_MODE_DEFAULT
                        mp.playbackParams = params
                    }
                )
                lastActiveSpeedLabel = "${"%.2f".format(applied)}x"
                return
            }
        }

        synthTrack?.let { track ->
            if (isPlayingSynth) {
                val applied = applyPlaybackParamsSafe(
                    desiredSpeed = targetSpeed,
                    desiredPitch = targetPitch,
                    setter = { sp, pt ->
                        val params = try {
                            track.playbackParams
                        } catch (_: Throwable) {
                            PlaybackParams().allowDefaults()
                        }
                        params.speed = sp
                        params.pitch = pt
                        params.audioFallbackMode = PlaybackParams.AUDIO_FALLBACK_MODE_DEFAULT
                        track.playbackParams = params
                    }
                )
                lastActiveSpeedLabel = "${"%.2f".format(applied)}x"
                return
            }
        }

        lastActiveSpeedLabel = "${"%.2f".format(targetSpeed)}x"
    }

    private fun applyPlaybackParamsSafe(
        desiredSpeed: Float,
        desiredPitch: Float,
        setter: (speed: Float, pitch: Float) -> Unit
    ): Float {
        val candidates = listOf(
            desiredSpeed,
            desiredSpeed.coerceAtMost(4.0f),
            desiredSpeed.coerceAtMost(3.0f),
            desiredSpeed.coerceIn(0.5f, 2.0f),
            1.0f
        ).distinct()
        for (candidate in candidates) {
            try {
                val pitch = if (candidate == 1.0f) 1.0f else desiredPitch
                setter(candidate, pitch)
                return candidate
            } catch (_: Throwable) {
            }
        }
        return 1.0f
    }

    private fun releaseReverbs() {
        try {
            envReverb?.enabled = false
            envReverb?.release()
        } catch (_: Throwable) {
        } finally {
            envReverb = null
        }
        try {
            presetReverb?.enabled = false
            presetReverb?.release()
        } catch (_: Throwable) {
        } finally {
            presetReverb = null
        }
    }

    private fun emitPlaybackChanged(playing: Boolean) {
        onPlaybackChanged(playing, currentLabel(), lastActiveSpeedLabel, lastReverbLabel)
    }

    private fun generateBassGrooveLoop(sampleRate: Int): ShortArray {
        val durationSec = 2.0
        val totalFrames = (sampleRate * durationSec).toInt()
        val pcm = ShortArray(totalFrames * 2)
        val beatFrames = sampleRate / 2

        var subPhase = 0.0
        var kickPhase = 0.0

        for (frame in 0 until totalFrames) {
            val beatIndex = frame / beatFrames
            val beatLocalSec = (frame % beatFrames) / sampleRate.toDouble()

            val kickFreq = 44.0 + 91.0 * exp(-beatLocalSec * 36.0)
            kickPhase += 2.0 * PI * kickFreq / sampleRate
            val kickEnv = exp(-beatLocalSec * 12.0)
            val kick = sin(kickPhase) * kickEnv * 0.55

            val subFreq = when (beatIndex) {
                0 -> 41.2
                1 -> 49.0
                2 -> 36.7
                else -> 44.0
            }
            subPhase += 2.0 * PI * subFreq / sampleRate
            val subEnv = (1.0 - exp(-beatLocalSec * 40.0)) * exp(-beatLocalSec * 2.2)
            val sub = sin(subPhase) * subEnv * 0.45

            val halfBeatSec = ((frame + beatFrames / 2) % beatFrames) / sampleRate.toDouble()
            val hatEnv = exp(-halfBeatSec * 90.0)
            val hatWave = sin(2.0 * PI * 6800.0 * (frame / sampleRate.toDouble())) +
                0.5 * sin(2.0 * PI * 9400.0 * (frame / sampleRate.toDouble()))
            val hat = hatWave * hatEnv * 0.10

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
        const val DEFAULT_SYNTH_LABEL = "Built-in Deep Ocean Groove"
    }
}
