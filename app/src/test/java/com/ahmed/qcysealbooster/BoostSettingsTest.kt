package com.ahmed.qcysealbooster

import com.ahmed.qcysealbooster.model.BoostPreset
import com.ahmed.qcysealbooster.model.BoostSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun `1000 percent boost keeps EQ curves cleanly bounded`() {
        val maxBoost = BoostSettings(
            masterEnabled = true,
            boostPercent = 1000,
            bassSlamPercent = 100,
            oceanDepthPercent = 100,
            immersionPercent = 100,
            playbackSpeed = 5.0f,
            reverbPercent = 100,
            amoledMode = true,
            preset = BoostPreset.CLEAN_LOUDNESS
        )
        val bands = maxBoost.resolveTenBandGainsDb()
        assertEquals(10, bands.size)
        bands.forEach { gain ->
            assertTrue("Gain $gain exceeded clean bound at 1000%", gain in -8.5f..9.0f)
        }
    }
}
