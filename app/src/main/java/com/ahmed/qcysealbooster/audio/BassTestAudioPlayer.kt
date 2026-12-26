package com.ahmed.qcysealbooster.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.audiofx.EnvironmentalReverb
import android.media.audiofx.PresetReverb
import android.net.Uri
import android.util.Log
import com.ahmed.qcysealbooster.model.BoostSettings
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * In-app audio & test groove player featuring a real-time PCM decoder -> speed resampler ->
 * Stereo Schroeder Reverb DSP pipeline so 0.25x..5.0x Slowed+Reverb works over Bluetooth
 * headphones without relying on flaky OS aux-effect routing.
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
    ) -> Unit,
    private val onTrackCompleted: () -> Unit = {}
) {
    @Volatile
    private var isPlayingPcm = false
    @Volatile
    var loopSingleTrack: Boolean = true
        set(value) {
            field = value
            try {
                fallbackMediaPlayer?.isLooping = value
            } catch (_: Throwable) {
            }
        }
    private var pcmThread: Thread? = null
    private var pcmTrack: AudioTrack? = null
    private var activePcmSessionId: Int = AudioManager.ERROR

    private var fallbackMediaPlayer: MediaPlayer? = null
    private var activeFallbackSessionId: Int = AudioManager.ERROR
    private var envReverb: EnvironmentalReverb? = null
    private var presetReverb: PresetReverb? = null

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var focusRequest: AudioFocusRequest? = null

    private var customTrackUri: Uri? = null
    private var customTrackLabel: String? = null

    @Volatile
    private var liveSettings: BoostSettings = BoostSettings()
    @Volatile
    private var sleepFadeFactor: Float = 1.0f
    private var lastAppliedTrackSpeed: Float = 1.0f
    private var lastAppliedTrackLinkPitch: Boolean = true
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
            start(liveSettings)
        } else {
            emitPlaybackChanged(false)
        }
    }

    fun isPlaying(): Boolean = isPlayingPcm || (fallbackMediaPlayer?.isPlaying == true)

    fun currentLabel(): String = customTrackLabel ?: DEFAULT_SYNTH_LABEL

    fun toggle(settings: BoostSettings) {
        liveSettings = settings
        if (isPlaying()) stop() else start(settings)
    }

    fun updateLiveSettings(settings: BoostSettings) {
        liveSettings = settings
        syncLiveSpeedAndLabels(settings)
        emitPlaybackChanged(isPlaying())
    }

    fun setSleepFadeFactor(factor: Float) {
        val clamped = factor.coerceIn(0.02f, 1.0f)
        sleepFadeFactor = clamped
        try {
            pcmTrack?.setVolume(clamped)
        } catch (_: Throwable) {
        }
        try {
            fallbackMediaPlayer?.setVolume(clamped, clamped)
        } catch (_: Throwable) {
        }
    }

    fun start(settings: BoostSettings = liveSettings) {
        liveSettings = settings
        stop()
        requestAudioFocus()
        val uri = customTrackUri
        if (uri != null) {
            startDecodedTrackPipeline(uri, customTrackLabel ?: "Local Audio")
        } else {
            startSynthesizedGroove()
        }
    }

    fun stop() {
        isPlayingPcm = false
        val worker = pcmThread
        pcmThread = null
        if (worker != null && worker !== Thread.currentThread()) {
            try {
                worker.join(350L)
            } catch (_: InterruptedException) {
            }
        }
        releasePcmTrack()
        releaseFallbackMediaPlayer()
        releaseReverbs()
        abandonAudioFocus()
        emitPlaybackChanged(false)
    }

    private fun startDecodedTrackPipeline(uri: Uri, label: String) {
        isPlayingPcm = true
        lastReverbLabel = reverbStatusFor(liveSettings.reverbPercent, usingStereoDsp = true)
        lastActiveSpeedLabel = "${"%.2f".format(liveSettings.playbackSpeed.coerceIn(0.25f, 5.0f))}x"

        pcmThread = thread(name = "SlowedDspDecoder") {
            var extractor: MediaExtractor? = null
            var codec: MediaCodec? = null
            try {
                extractor = MediaExtractor().apply {
                    setDataSource(context, uri, null)
                }
                val trackIndex = (0 until extractor.trackCount).firstOrNull { idx ->
                    extractor.getTrackFormat(idx).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: throw IllegalStateException("No audio track found")

                extractor.selectTrack(trackIndex)
                val inputFormat = extractor.getTrackFormat(trackIndex)
                val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                    ?: throw IllegalStateException("Missing audio mime")

                codec = MediaCodec.createDecoderByType(mime).apply {
                    configure(inputFormat, null, null, 0)
                    start()
                }

                streamDecodedAudio(extractor, codec, inputFormat, label)
            } catch (t: Throwable) {
                Log.w(TAG, "MediaCodec DSP decode failed, falling back to MediaPlayer", t)
                val stillActive = isPlayingPcm
                isPlayingPcm = false
                releasePcmTrack()
                if (stillActive) {
                    startMediaPlayerFallback(uri, label)
                }
            } finally {
                try {
                    codec?.stop()
                    codec?.release()
                } catch (_: Throwable) {
                }
                try {
                    extractor?.release()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun streamDecodedAudio(
        extractor: MediaExtractor,
        codec: MediaCodec,
        initialFormat: MediaFormat,
        label: String
    ) {
        var sampleRate = initialFormat.getSafeInt(MediaFormat.KEY_SAMPLE_RATE, 44100)
        var channelCount = initialFormat.getSafeInt(MediaFormat.KEY_CHANNEL_COUNT, 2)

        var reverbDsp = StereoReverbDsp(sampleRate)
        val resampler = StereoReverbDsp.PcmSpeedResampler()
        var track = openPcmTrack(sampleRate, "Slowed Player ($label)")
        var stereoBuf = ShortArray(4096)
        var outBuf = ShortArray(20480)

        val bufferInfo = MediaCodec.BufferInfo()
        var sawInputEos = false

        while (isPlayingPcm) {
            if (!sawInputEos) {
                val inIdx = codec.dequeueInputBuffer(10_000L)
                if (inIdx >= 0) {
                    val inBuf = codec.getInputBuffer(inIdx)
                    val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                    if (sampleSize < 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        sawInputEos = true
                    } else {
                        val pts = extractor.sampleTime.coerceAtLeast(0L)
                        codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                        extractor.advance()
                    }
                }
            }

            val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
            when {
                outIdx >= 0 -> {
                    val decodedBuf = codec.getOutputBuffer(outIdx)
                    if (decodedBuf != null && bufferInfo.size > 0) {
                        decodedBuf.position(bufferInfo.offset)
                        decodedBuf.limit(bufferInfo.offset + bufferInfo.size)
                        decodedBuf.order(ByteOrder.LITTLE_ENDIAN)
                        val shortView = decodedBuf.asShortBuffer()
                        val sampleCount = shortView.remaining()
                        val inFrames = sampleCount / channelCount.coerceAtLeast(1)

                        if (inFrames > 0) {
                            if (stereoBuf.size < inFrames * 2) {
                                stereoBuf = ShortArray(inFrames * 2)
                            }
                            if (channelCount == 1) {
                                for (i in 0 until inFrames) {
                                    val mono = shortView.get()
                                    val dst = i * 2
                                    stereoBuf[dst] = mono
                                    stereoBuf[dst + 1] = mono
                                }
                            } else {
                                for (i in 0 until inFrames) {
                                    val dst = i * 2
                                    stereoBuf[dst] = shortView.get()
                                    stereoBuf[dst + 1] = shortView.get()
                                    for (extra in 2 until channelCount) shortView.get()
                                }
                            }

                            val settings = liveSettings
                            val speed = settings.playbackSpeed.coerceIn(0.25f, 5.0f)
                            val pitchLinked = settings.linkSlowedPitch
                            val resampleRate = if (pitchLinked) speed else 1.0f

                            val neededOutShorts = ((inFrames / resampleRate.toDouble()) + 8).toInt() * 2
                            if (outBuf.size < neededOutShorts) {
                                outBuf = ShortArray(neededOutShorts)
                            }
                            val resampledSamples = resampler.resample(stereoBuf, inFrames, resampleRate, outBuf)
                            if (resampledSamples > 0) {
                                reverbDsp.processStereoInPlace(outBuf, resampledSamples, settings.reverbPercent)
                                syncTrackPlaybackParamsIfNeeded(track, settings)
                                writeAllToTrack(track, outBuf, resampledSamples)
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)

                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        if (loopSingleTrack) {
                            extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                            codec.flush()
                            resampler.reset()
                            reverbDsp.reset()
                            sawInputEos = false
                        } else {
                            isPlayingPcm = false
                            onTrackCompleted()
                            break
                        }
                    }
                }
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val outFmt = codec.outputFormat
                    val newRate = outFmt.getSafeInt(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                    val newChannels = outFmt.getSafeInt(MediaFormat.KEY_CHANNEL_COUNT, channelCount)
                    channelCount = newChannels
                    if (newRate != sampleRate) {
                        sampleRate = newRate
                        reverbDsp = StereoReverbDsp(sampleRate)
                        releasePcmTrack()
                        track = openPcmTrack(sampleRate, "Slowed Player ($label)")
                    }
                }
            }
        }
    }

    private fun startSynthesizedGroove() {
        val sampleRate = 44100
        val dryGroove = generateBassGrooveLoop(sampleRate)
        val totalFrames = dryGroove.size / 2
        val track = openPcmTrack(sampleRate, "In-App Ocean Groove")
        val reverbDsp = StereoReverbDsp(sampleRate)
        val resampler = StereoReverbDsp.PcmSpeedResampler()

        isPlayingPcm = true
        lastReverbLabel = reverbStatusFor(liveSettings.reverbPercent, usingStereoDsp = true)
        lastActiveSpeedLabel = "${"%.2f".format(liveSettings.playbackSpeed.coerceIn(0.25f, 5.0f))}x"
        emitPlaybackChanged(true)

        pcmThread = thread(name = "BassTestSynth") {
            var frameOffset = 0
            val chunkFrames = 1024
            val chunkStereo = ShortArray(chunkFrames * 2)
            var outBuf = ShortArray(chunkFrames * 10)

            while (isPlayingPcm) {
                val endFrame = minOf(frameOffset + chunkFrames, totalFrames)
                val inFrames = endFrame - frameOffset
                System.arraycopy(dryGroove, frameOffset * 2, chunkStereo, 0, inFrames * 2)
                frameOffset = if (endFrame >= totalFrames) 0 else endFrame

                val settings = liveSettings
                val speed = settings.playbackSpeed.coerceIn(0.25f, 5.0f)
                val resampleRate = if (settings.linkSlowedPitch) speed else 1.0f
                val need = ((inFrames / resampleRate.toDouble()) + 8).toInt() * 2
                if (outBuf.size < need) outBuf = ShortArray(need)

                val outSamples = resampler.resample(chunkStereo, inFrames, resampleRate, outBuf)
                if (outSamples > 0) {
                    reverbDsp.processStereoInPlace(outBuf, outSamples, settings.reverbPercent)
                    syncTrackPlaybackParamsIfNeeded(track, settings)
                    if (!writeAllToTrack(track, outBuf, outSamples)) break
                }
            }
        }
    }

    private fun openPcmTrack(sampleRate: Int, sessionLabel: String): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferBytes = maxOf(minBuf, 8192)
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

        pcmTrack = track
        activePcmSessionId = track.audioSessionId
        lastAppliedTrackSpeed = 1.0f
        lastAppliedTrackLinkPitch = true
        onSessionReady(activePcmSessionId, sessionLabel)
        try {
            track.setVolume(sleepFadeFactor)
        } catch (_: Throwable) {
        }
        track.play()
        syncTrackPlaybackParamsIfNeeded(track, liveSettings, force = true)
        emitPlaybackChanged(true)
        return track
    }

    private fun writeAllToTrack(track: AudioTrack, data: ShortArray, sampleCount: Int): Boolean {
        var offset = 0
        while (offset < sampleCount && isPlayingPcm) {
            val written = track.write(data, offset, sampleCount - offset)
            if (written < 0) return false
            offset += written
        }
        return true
    }

    private fun syncTrackPlaybackParamsIfNeeded(
        track: AudioTrack,
        settings: BoostSettings,
        force: Boolean = false
    ) {
        val targetSpeed = if (settings.linkSlowedPitch) 1.0f else settings.playbackSpeed.coerceIn(0.25f, 5.0f)
        if (!force &&
            targetSpeed == lastAppliedTrackSpeed &&
            settings.linkSlowedPitch == lastAppliedTrackLinkPitch
        ) {
            return
        }
        lastAppliedTrackSpeed = targetSpeed
        lastAppliedTrackLinkPitch = settings.linkSlowedPitch

        val applied = applyPlaybackParamsSafe(
            desiredSpeed = targetSpeed,
            desiredPitch = 1.0f,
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
        val shownSpeed = if (settings.linkSlowedPitch) settings.playbackSpeed.coerceIn(0.25f, 5.0f) else applied
        lastActiveSpeedLabel = "${"%.2f".format(shownSpeed)}x"
    }

    private fun startMediaPlayerFallback(uri: Uri, label: String) {
        try {
            val reverbId = ensureReverbEffect()
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(context, uri)
                isLooping = loopSingleTrack
                setOnCompletionListener {
                    if (!loopSingleTrack) {
                        onTrackCompleted()
                    }
                }
                if (reverbId != null) {
                    attachAuxEffect(reverbId)
                    setAuxEffectSendLevel(liveSettings.reverbPercent.coerceIn(0, 100) / 100f)
                }
                prepare()
            }
            activeFallbackSessionId = mp.audioSessionId
            fallbackMediaPlayer = mp
            try {
                mp.setVolume(sleepFadeFactor, sleepFadeFactor)
            } catch (_: Throwable) {
            }
            onSessionReady(activeFallbackSessionId, "Slowed Player ($label)")
            mp.start()
            syncLiveSpeedAndLabels(liveSettings)
            emitPlaybackChanged(true)
        } catch (t: Throwable) {
            Log.w(TAG, "MediaPlayer fallback failed, reverting to synth groove", t)
            customTrackUri = null
            customTrackLabel = null
            startSynthesizedGroove()
        }
    }

    private fun syncLiveSpeedAndLabels(settings: BoostSettings) {
        val targetSpeed = settings.playbackSpeed.coerceIn(0.25f, 5.0f)
        val targetPitch = if (settings.linkSlowedPitch) {
            (1f + (targetSpeed - 1f) * 0.55f).coerceIn(0.38f, 2.2f)
        } else {
            1.0f
        }

        if (isPlayingPcm) {
            lastReverbLabel = reverbStatusFor(settings.reverbPercent, usingStereoDsp = true)
            pcmTrack?.let { syncTrackPlaybackParamsIfNeeded(it, settings) }
            if (settings.linkSlowedPitch) {
                lastActiveSpeedLabel = "${"%.2f".format(targetSpeed)}x"
            }
            return
        }

        fallbackMediaPlayer?.let { mp ->
            val send = settings.reverbPercent.coerceIn(0, 100) / 100f
            try {
                envReverb?.apply {
                    enabled = settings.reverbPercent > 0
                    decayTime = (1800 + settings.reverbPercent * 32).coerceIn(1400, 5200)
                }
                presetReverb?.enabled = settings.reverbPercent > 0
                mp.setAuxEffectSendLevel(send)
            } catch (_: Throwable) {
            }
            lastReverbLabel = reverbStatusFor(settings.reverbPercent, usingStereoDsp = false)
            if (mp.isPlaying) {
                val applied = applyPlaybackParamsSafe(targetSpeed, targetPitch) { sp, pt ->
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
                lastActiveSpeedLabel = "${"%.2f".format(applied)}x"
                return
            }
        }

        lastReverbLabel = reverbStatusFor(settings.reverbPercent, usingStereoDsp = true)
        lastActiveSpeedLabel = "${"%.2f".format(targetSpeed)}x"
    }

    private fun ensureReverbEffect(): Int? {
        envReverb?.let { return it.id }
        presetReverb?.let { return it.id }

        envReverb = try {
            EnvironmentalReverb(0, 0).apply {
                roomLevel = 0.toShort()
                roomHFLevel = (-320).toShort()
                decayTime = 4200
                decayHFRatio = 450.toShort()
                reflectionsLevel = 450.toShort()
                reverbLevel = 1200.toShort()
                diffusion = 1000.toShort()
                density = 1000.toShort()
                enabled = true
            }
        } catch (_: Throwable) {
            null
        }
        envReverb?.let { return it.id }

        presetReverb = try {
            PresetReverb(0, 0).apply {
                preset = PresetReverb.PRESET_LARGEHALL
                enabled = true
            }
        } catch (_: Throwable) {
            null
        }
        return presetReverb?.id
    }

    private fun reverbStatusFor(percent: Int, usingStereoDsp: Boolean): String {
        val pct = percent.coerceIn(0, 100)
        return when {
            pct <= 0 -> "Reverb Off"
            usingStereoDsp -> "Stereo Ocean Reverb $pct%"
            envReverb != null -> "HAL Reverb $pct%"
            presetReverb != null -> "Hall Preset $pct%"
            else -> "Reverb Off"
        }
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

    private fun requestAudioFocus() {
        try {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setWillPauseWhenDucked(false)
                .build()
            focusRequest = req
            audioManager.requestAudioFocus(req)
        } catch (_: Throwable) {
        }
    }

    private fun abandonAudioFocus() {
        focusRequest?.let { req ->
            try {
                audioManager.abandonAudioFocusRequest(req)
            } catch (_: Throwable) {
            }
            focusRequest = null
        }
    }

    private fun releasePcmTrack() {
        try {
            pcmTrack?.pause()
            pcmTrack?.flush()
            pcmTrack?.release()
        } catch (_: Throwable) {
        } finally {
            pcmTrack = null
        }
        if (activePcmSessionId != AudioManager.ERROR) {
            onSessionClosed(activePcmSessionId)
            activePcmSessionId = AudioManager.ERROR
        }
    }

    private fun releaseFallbackMediaPlayer() {
        try {
            fallbackMediaPlayer?.stop()
            fallbackMediaPlayer?.release()
        } catch (_: Throwable) {
        } finally {
            fallbackMediaPlayer = null
        }
        if (activeFallbackSessionId != AudioManager.ERROR) {
            onSessionClosed(activeFallbackSessionId)
            activeFallbackSessionId = AudioManager.ERROR
        }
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

    private fun MediaFormat.getSafeInt(key: String, fallback: Int): Int =
        if (containsKey(key)) getInteger(key) else fallback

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
