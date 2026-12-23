package com.ahmed.qcysealbooster

import com.ahmed.qcysealbooster.model.BoostPreset
import com.ahmed.qcysealbooster.model.BoostSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoostSettingsTest {

    @Test
    fun `hand press seal cuts sub-32Hz rattle, boosts warm bass, and smooths sibilance`() {
        val settings = BoostSettings(
            masterEnabled = true,
            boostPercent = 225,
            bassSlamPercent = 85,
            preset = BoostPreset.HAND_PRESS_SEAL
        )
        val bands = settings.resolveTenBandGainsDb()
        assertEquals(10, bands.size)
        // 0-32 Hz should be cut to prevent Bluetooth driver buzz/rattle.
        assertTrue("0-32 Hz should be negative anti-rattle cut", bands[0] < -2f)
        // 32-95 Hz deep sub & kick punch should be solidly boosted.
        assertTrue("32-58 Hz sub-bass should be >= 6 dB", bands[1] >= 6f)
        assertTrue("58-95 Hz punch should be >= 5.5 dB", bands[2] >= 5.5f)
        // 95-165 Hz wrap warmth should be positive.
        assertTrue("95-165 Hz wrap warmth should be > 2 dB", bands[3] > 2f)
        // 1500-7200 Hz should be attenuated to eliminate harsh "sarsaa".
        assertTrue("1500-3400 Hz should be smoothed", bands[7] < 0f)
        assertTrue("3400-7200 Hz should be smoothed", bands[8] < 0f)
    }

    @Test
    fun `bass slam percent scales bass proportionally without altering vocals`() {
        val lowBass = BoostSettings(
            preset = BoostPreset.HAND_PRESS_SEAL,
            bassSlamPercent = 0
        ).resolveTenBandGainsDb()
        val maxBass = BoostSettings(
            preset = BoostPreset.HAND_PRESS_SEAL,
            bassSlamPercent = 100
        ).resolveTenBandGainsDb()

        assertTrue(maxBass[1] > lowBass[1])
        assertTrue(maxBass[2] > lowBass[2])
        assertEquals(lowBass[6], maxBass[6], 0.001f)
    }

    @Test
    fun `custom eq values stay within safe distortion-free limits`() {
        val extreme = BoostSettings(
            preset = BoostPreset.CUSTOM,
            bassSlamPercent = 100,
            customSubBassDb = 30f,
            customPunchDb = 30f,
            customWarmthDb = 30f,
            customVocalsDb = 25f,
            customAirDb = 25f
        ).resolveTenBandGainsDb()

        extreme.forEach { gain ->
            assertTrue("Gain $gain out of clean range", gain in -6f..10f)
        }
    }
}
