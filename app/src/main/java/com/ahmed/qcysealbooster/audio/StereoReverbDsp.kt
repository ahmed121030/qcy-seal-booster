package com.ahmed.qcysealbooster.audio

import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.tanh

/**
 * Pure-Kotlin real-time Stereo Schroeder / Freeverb DSP processor.
 *
 * Uses 4 damped parallel feedback comb filters and 2 series allpass diffusers per channel
 * (with stereo spread) plus soft ceiling protection. Runs in-process directly on decoded PCM,
 * guaranteeing unmistakable wide ocean-hall reverb over Bluetooth A2DP headphones regardless
 * of device HAL aux-effect limitations.
 */
class StereoReverbDsp(sampleRate: Int) {

    private class CombFilter(delayFrames: Int) {
        private val buffer = FloatArray(delayFrames.coerceAtLeast(16))
        private var index = 0
        private var filterStore = 0f

        fun process(input: Float, feedback: Float, damp: Float): Float {
            val output = buffer[index]
            filterStore = output * (1f - damp) + filterStore * damp
            buffer[index] = input + filterStore * feedback
            index = (index + 1) % buffer.size
            return output
        }

        fun clear() {
            buffer.fill(0f)
            index = 0
            filterStore = 0f
        }
    }

    private class AllpassFilter(delayFrames: Int) {
        private val buffer = FloatArray(delayFrames.coerceAtLeast(8))
        private var index = 0

        fun process(input: Float): Float {
            val bufOut = buffer[index]
            val output = -input + bufOut
            buffer[index] = input + bufOut * 0.5f
            index = (index + 1) % buffer.size
            return output
        }

        fun clear() {
            buffer.fill(0f)
            index = 0
        }
    }

    private val combsL: Array<CombFilter>
    private val combsR: Array<CombFilter>
    private val allpassL: Array<AllpassFilter>
    private val allpassR: Array<AllpassFilter>

    init {
        val ratio = sampleRate.coerceIn(8000, 192000) / 44100f
        val spread = (23f * ratio).roundToInt().coerceAtLeast(8)
        combsL = COMB_BASE_FRAMES.map { CombFilter((it * ratio).roundToInt()) }.toTypedArray()
        combsR = COMB_BASE_FRAMES.map { CombFilter((it * ratio).roundToInt() + spread) }.toTypedArray()
        allpassL = ALLPASS_BASE_FRAMES.map { AllpassFilter((it * ratio).roundToInt()) }.toTypedArray()
        allpassR = ALLPASS_BASE_FRAMES.map { AllpassFilter((it * ratio).roundToInt() + spread / 2) }.toTypedArray()
    }

    fun reset() {
        combsL.forEach { it.clear() }
        combsR.forEach { it.clear() }
        allpassL.forEach { it.clear() }
        allpassR.forEach { it.clear() }
    }

    /**
     * Applies stereo ocean-hall reverb directly in-place on interleaved stereo PCM.
     */
    fun processStereoInPlace(interleaved: ShortArray, sampleCount: Int, reverbPercent: Int) {
        val pct = reverbPercent.coerceIn(0, 100)
        if (pct == 0 || sampleCount < 2) return

        val wetNorm = pct / 100f
        val feedback = (0.79f + wetNorm * 0.145f).coerceAtMost(0.945f)
        val damp = 0.34f
        val wetGain = wetNorm * 0.64f
        val dryGain = 1.0f - (wetNorm * 0.24f)

        val frames = sampleCount / 2
        for (f in 0 until frames) {
            val li = f * 2
            val ri = li + 1
            val inL = interleaved[li] / 32768f
            val inR = interleaved[ri] / 32768f
            val monoFeed = (inL + inR) * 0.18f

            var outL = 0f
            var outR = 0f
            for (c in combsL.indices) {
                outL += combsL[c].process(monoFeed, feedback, damp)
                outR += combsR[c].process(monoFeed, feedback, damp)
            }
            for (a in allpassL.indices) {
                outL = allpassL[a].process(outL)
                outR = allpassR[a].process(outR)
            }

            val mixedL = tanh(((inL * dryGain) + (outL * wetGain)) * 0.90).toFloat()
            val mixedR = tanh(((inR * dryGain) + (outR * wetGain)) * 0.90).toFloat()

            interleaved[li] = (mixedL * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            interleaved[ri] = (mixedR * 32767f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    /**
     * Stateful fractional linear resampler converting variable input chunks to continuous-phase
     * stereo PCM frames at [speed] (0.25x..5.0x), yielding organic slowed pitch + speed motion.
     */
    class PcmSpeedResampler {
        private var prevLastL = 0f
        private var prevLastR = 0f
        private var phase = 0.0

        fun reset() {
            prevLastL = 0f
            prevLastR = 0f
            phase = 0.0
        }

        fun resample(
            inStereo: ShortArray,
            inFrames: Int,
            speed: Float,
            outBuffer: ShortArray
        ): Int {
            if (inFrames <= 0) return 0
            val rate = speed.coerceIn(0.25f, 5.0f).toDouble()
            var outIdx = 0
            val maxOutFrames = outBuffer.size / 2

            while (phase < inFrames - 1 && (outIdx / 2) < maxOutFrames) {
                val i0 = floor(phase).toInt()
                val frac = (phase - i0).toFloat()
                val s0L: Float
                val s0R: Float
                val s1L: Float
                val s1R: Float

                if (i0 < 0) {
                    s0L = prevLastL
                    s0R = prevLastR
                    s1L = inStereo[0].toFloat()
                    s1R = inStereo[1].toFloat()
                } else {
                    val idx0 = i0 * 2
                    val idx1 = ((i0 + 1).coerceAtMost(inFrames - 1)) * 2
                    s0L = inStereo[idx0].toFloat()
                    s0R = inStereo[idx0 + 1].toFloat()
                    s1L = inStereo[idx1].toFloat()
                    s1R = inStereo[idx1 + 1].toFloat()
                }

                val l = (s0L + (s1L - s0L) * frac).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                val r = (s0R + (s1R - s0R) * frac).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                outBuffer[outIdx++] = l
                outBuffer[outIdx++] = r
                phase += rate
            }

            if (phase >= inFrames - 1) {
                val lastIdx = (inFrames - 1) * 2
                prevLastL = inStereo[lastIdx].toFloat()
                prevLastR = inStereo[lastIdx + 1].toFloat()
                phase -= inFrames
            }
            return outIdx
        }
    }

    private companion object {
        val COMB_BASE_FRAMES = intArrayOf(1116, 1188, 1277, 1356)
        val ALLPASS_BASE_FRAMES = intArrayOf(556, 441)
    }
}
