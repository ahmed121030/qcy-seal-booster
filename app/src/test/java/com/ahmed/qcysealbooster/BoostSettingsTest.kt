package com.ahmed.qcysealbooster

import com.ahmed.qcysealbooster.audio.LocalMusicScanner
import com.ahmed.qcysealbooster.audio.StereoReverbDsp
import com.ahmed.qcysealbooster.model.AcousticProfile
import com.ahmed.qcysealbooster.model.BoostPreset
import com.ahmed.qcysealbooster.model.BoostSettings
import com.ahmed.qcysealbooster.model.PlaylistRepeatMode
import com.ahmed.qcysealbooster.ui.GlassRenderData
import com.ahmed.qcysealbooster.ui.ParallelGlassCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class BoostSettingsTest {

    @Test
    fun `ocean immersion keeps sub-weight deeper than kick punch and smoothly rolls off highs`() {
        val settings = BoostSettings(
            masterEnabled = true,
            boostPercent = 240,
            bassSlamPercent = 65,
            oceanDepthPercent = 75,
            preset = BoostPreset.OCEAN_IMMERSION
        )
        val bands = settings.resolveTenBandGainsDb()
        assertEquals(10, bands.size)
        assertTrue("0-30 Hz must be negative", bands[0] < -1.5f)
        assertTrue("Sub-weight should exceed kick punch", bands[1] > bands[2])
        assertTrue("Liquid body should stay >= 2.5 dB", bands[3] >= 2.5f)
        assertTrue("Upper mids should smooth downward", bands[8] < -2.0f)
        assertTrue("Highs should roll off deeply", bands[9] < -3.0f)
    }

    @Test
    fun `increasing ocean depth softens treble and warms enveloping body`() {
        val shallow = BoostSettings(
            preset = BoostPreset.OCEAN_IMMERSION,
            oceanDepthPercent = 10
        ).resolveTenBandGainsDb()
        val deep = BoostSettings(
            preset = BoostPreset.OCEAN_IMMERSION,
            oceanDepthPercent = 100
        ).resolveTenBandGainsDb()

        assertTrue(deep[4] > shallow[4])
        assertTrue(deep[9] < shallow[9])
    }

    @Test
    fun `slowed reverb preset configures slowed playback and deep reverb`() {
        val sr = BoostPreset.SLOWED_REVERB
        assertTrue(sr.defaultSpeed in 0.25f..0.95f)
        assertTrue(sr.defaultReverbPercent >= 50)
    }

    @Test
    fun `1000 percent boost keeps EQ curves cleanly bounded and supports glass toggle`() {
        val maxBoost = BoostSettings(
            masterEnabled = true,
            boostPercent = 1000,
            bassSlamPercent = 100,
            oceanDepthPercent = 100,
            immersionPercent = 100,
            playbackSpeed = 5.0f,
            reverbPercent = 100,
            liquidGlassEnabled = false,
            amoledMode = true,
            preset = BoostPreset.CLEAN_LOUDNESS
        )
        assertFalse(maxBoost.liquidGlassEnabled)
        val bands = maxBoost.resolveTenBandGainsDb()
        assertEquals(10, bands.size)
        bands.forEach { gain ->
            assertTrue("Gain $gain exceeded clean bound at 1000%", gain in -8.5f..9.0f)
        }
    }

    @Test
    fun `stereo reverb dsp generates audible bounded tail after impulse`() {
        val dsp = StereoReverbDsp(44100)
        val buffer = ShortArray(4000)
        buffer[0] = 20000
        buffer[1] = 20000

        dsp.processStereoInPlace(buffer, buffer.size, reverbPercent = 85)

        val tailEnergy = buffer.drop(1000).sumOf { abs(it.toInt()) }
        assertTrue("Expected audible stereo reverb tail after impulse", tailEnergy > 5000)
    }

    @Test
    fun `pcm speed resampler stretches slowed audio cleanly`() {
        val resampler = StereoReverbDsp.PcmSpeedResampler()
        val inFrames = 512
        val input = ShortArray(inFrames * 2) { idx -> if (idx % 4 < 2) 12000 else -12000 }
        val output = ShortArray(inFrames * 8)

        val outSamples = resampler.resample(input, inFrames, speed = 0.5f, outBuffer = output)
        assertTrue("0.5x speed should produce roughly 2x stereo frames", outSamples > inFrames * 3)
    }

    @Test
    fun `playlist repeat mode cycles all one off and song normalizer cleans tags`() {
        assertEquals(PlaylistRepeatMode.ONE, PlaylistRepeatMode.ALL.next())
        assertEquals(PlaylistRepeatMode.OFF, PlaylistRepeatMode.ONE.next())
        assertEquals(PlaylistRepeatMode.ALL, PlaylistRepeatMode.OFF.next())
        assertEquals("tamally maak", LocalMusicScanner.normalize("Tamally Maak (Official Audio) [HD]"))
    }

    @Test
    fun `parallel glass coordinator distributes indexed range cleanly across cpu pool`() {
        val results = IntArray(40)
        ParallelGlassCoordinator.parallelRange(results.size) { idx ->
            results[idx] = (idx * 3) + 7
        }
        for (i in results.indices) {
            assertEquals((i * 3) + 7, results[i])
        }
    }

    @Test
    fun `glass render data selects OpenGL ES on Android 11 and packs quad uniforms cleanly`() {
        assertEquals(
            GlassRenderData.PipelineMode.OPENGL_ES_20,
            GlassRenderData.resolvePipelineMode(sdkInt = 30, liquidGlassEnabled = true)
        )
        assertEquals(
            GlassRenderData.PipelineMode.NATIVE_AGSL_33,
            GlassRenderData.resolvePipelineMode(sdkInt = 33, liquidGlassEnabled = true)
        )
        assertEquals(
            GlassRenderData.PipelineMode.LITE_OPAQUE,
            GlassRenderData.resolvePipelineMode(sdkInt = 30, liquidGlassEnabled = false)
        )

        val buf = FloatArray(GlassRenderData.MAX_GLASS_QUADS * GlassRenderData.STRIDE)
        val tint = (0x80 shl 24) or (0x00 shl 16) or (0xC8 shl 8) or 0xFF
        val wrote = GlassRenderData.writeQuad(
            out = buf,
            quadIndex = 0,
            left = 10f,
            top = 20f,
            right = 310f,
            bottom = 120f,
            radTl = 28f,
            radTr = 28f,
            radBr = 0f,
            radBl = 0f,
            tintColorArgb = tint,
            bevelPx = 20f,
            refractPx = 16f,
            dispersion = 0.28f,
            alpha = 0.9f,
            rimBandMaxPx = 12f,
            edgeSoftPx = 4.5f
        )
        assertTrue(wrote)
        assertEquals(10f, buf[GlassRenderData.IDX_LEFT], 0.001f)
        assertEquals(120f, buf[GlassRenderData.IDX_BOTTOM], 0.001f)
        assertEquals(28f, buf[GlassRenderData.IDX_RAD_TL], 0.001f)
        assertEquals(0f, buf[GlassRenderData.IDX_RAD_BR], 0.001f)
        assertEquals(0f, buf[GlassRenderData.IDX_TINT_R], 0.01f)
        assertEquals(1f, buf[GlassRenderData.IDX_TINT_B], 0.01f)
        assertEquals(0.502f, buf[GlassRenderData.IDX_TINT_A], 0.01f)
        assertEquals(0.28f, buf[GlassRenderData.IDX_DISPERSION], 0.001f)
        assertEquals(12f, buf[GlassRenderData.IDX_RIM_BAND_MAX], 0.001f)
        assertEquals(4.5f, buf[GlassRenderData.IDX_EDGE_SOFT], 0.001f)

        val btnMetrics = GlassRenderData.computeAdaptiveLensMetrics(
            widthPx = 300f,
            heightPx = 132f,
            density = 3f,
            rawBevelPx = 60f,
            rawRefractPx = 45f,
            adaptiveScale = true
        )
        assertTrue("Small button bevel must clamp <= shortSide*0.30", btnMetrics.bevelPx <= 39.61f)
        assertTrue("Small button refraction must scale smoothly below 110dp", btnMetrics.refractPx < 10f)

        val ys = FloatArray(16)
        ParallelGlassCoordinator.computeSineWaveY(16, 10f, 24f, 6f, 0.05f, 0f, ys)
        assertEquals(24f, ys[0], 0.001f)
    }

    @Test
    fun `acoustic device calibration profiles trim speaker rumble and lift ear-bud seal`() {
        val overEar = BoostSettings(acousticProfile = AcousticProfile.OVER_EAR_ANC).resolveTenBandGainsDb()
        val speaker = BoostSettings(acousticProfile = AcousticProfile.PHONE_SPEAKER).resolveTenBandGainsDb()
        val inEar = BoostSettings(acousticProfile = AcousticProfile.IN_EAR_TWS).resolveTenBandGainsDb()

        assertTrue("Speaker profile must trim sub-bass vs over-ear", speaker[1] < overEar[1])
        assertTrue("Speaker profile must boost vocal clarity vs over-ear", speaker[6] > overEar[6])
        assertTrue("In-ear profile must soften upper canal harshness vs over-ear", inEar[7] < overEar[7])
        assertTrue("AcousticProfile resolves safely from unknown id", AcousticProfile.fromId("unknown") == AcousticProfile.OVER_EAR_ANC)
        assertTrue("Quad buffer handles expanded studio cards", GlassRenderData.MAX_GLASS_QUADS >= 96)
    }
}
