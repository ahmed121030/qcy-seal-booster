package com.ahmed.qcysealbooster

import com.ahmed.qcysealbooster.model.BoostPreset
import com.ahmed.qcysealbooster.model.BoostSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoostSettingsTest {

    @Test
    fun `hand press seal preset boosts sub and punch bass while cutting mud`() {
        val settings = BoostSettings(
            masterEnabled = true,
            boostPercent = 300,
            bassSlamPercent = 100,
            preset = BoostPreset.HAND_PRESS_SEAL
        )
        val bands = settings.resolveTenBandGainsDb()
        assertEquals(10, bands.size)
        // 45 Hz sub-bass & 75 Hz punch should be strongly boosted.
        assertTrue("Sub-bass should be >= 10 dB", bands[0] >= 10f)
        assertTrue("Punch bass should be >= 9 dB", bands[1] >= 9f)
        // 450 Hz mud band should be negative to prevent boxiness.
        assertTrue("450 Hz mud band should be cut", bands[4] < 0f)
        // Presence / vocals should stay positive for clarity.
        assertTrue("Presence band should be positive", bands[6] > 0f)
    }

    @Test
    fun `bass slam percent scales bass proportionally without zeroing vocals`() {
        val lowBass = BoostSettings(
            preset = BoostPreset.HAND_PRESS_SEAL,
            bassSlamPercent = 0
        ).resolveTenBandGainsDb()
        val maxBass = BoostSettings(
            preset = BoostPreset.HAND_PRESS_SEAL,
            bassSlamPercent = 100
        ).resolveTenBandGainsDb()

        assertTrue(maxBass[0] > lowBass[0])
        assertTrue(maxBass[1] > lowBass[1])
        assertEquals(lowBass[6], maxBass[6], 0.001f)
    }

    @Test
    fun `custom eq values are clamped safely within HAL limits`() {
        val extreme = BoostSettings(
            preset = BoostPreset.CUSTOM,
            bassSlamPercent = 100,
            customSubBassDb = 30f,
            customPunchDb = 30f,
            customWarmthDb = -25f,
            customVocalsDb = 25f,
            customAirDb = 25f
        ).resolveTenBandGainsDb()

        extreme.forEach { gain ->
            assertTrue("Gain $gain out of safe range", gain in -8f..14f)
        }
    }
}
