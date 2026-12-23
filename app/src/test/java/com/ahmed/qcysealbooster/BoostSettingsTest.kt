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
            boostPercent = 215,
            bassSlamPercent = 65,
            oceanDepthPercent = 75,
            preset = BoostPreset.OCEAN_IMMERSION
        )
        val bands = settings.resolveTenBandGainsDb()
        assertEquals(10, bands.size)
        // Sub-30Hz cut prevents Bluetooth driver rattle.
        assertTrue("0-30 Hz must be negative", bands[0] < -1.5f)
        // Sub-weight (30-55 Hz) should sit above kick punch (55-95 Hz) so bass is felt subtly.
        assertTrue("Sub-weight should exceed kick punch", bands[1] > bands[2])
        // Warm liquid body (95-175 Hz) stays elevated for enveloping wrap.
        assertTrue("Liquid body should stay >= 2.5 dB", bands[3] >= 2.5f)
        // Highs (2800-12000 Hz) smoothly roll off for underwater silk warmth.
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
    fun `custom eq values stay within safe distortion-free limits`() {
        val extreme = BoostSettings(
            preset = BoostPreset.CUSTOM,
            bassSlamPercent = 100,
            oceanDepthPercent = 100,
            customSubBassDb = 30f,
            customPunchDb = 30f,
            customWarmthDb = 30f,
            customVocalsDb = 25f,
            customAirDb = -30f
        ).resolveTenBandGainsDb()

        extreme.forEach { gain ->
            assertTrue("Gain $gain out of clean range", gain in -8.5f..9.0f)
        }
    }

    @Test
    fun `500 percent boost keeps EQ curves cleanly bounded`() {
        val turbo = BoostSettings(
            masterEnabled = true,
            boostPercent = 500,
            bassSlamPercent = 100,
            oceanDepthPercent = 100,
            immersionPercent = 100,
            amoledMode = true,
            preset = BoostPreset.OCEAN_IMMERSION
        )
        val bands = turbo.resolveTenBandGainsDb()
        assertEquals(10, bands.size)
        bands.forEach { gain ->
            assertTrue("Gain $gain exceeded clean bound at 500%", gain in -8.5f..9.0f)
        }
    }
}
