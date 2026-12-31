package org.omnicam.camera

import org.junit.Assert.assertTrue
import org.junit.Test

class ManualControlsTest {

    @Test
    fun kelvinToCorrectionGains_warmLight_boostsBlueCutsRed() {
        val gains = kelvinToCorrectionGains(3200)
        // Warm illuminant: less red gain, more blue gain, green normalized.
        assertTrue("expected gainB > gainR, got B=${gains[3]} R=${gains[0]}", gains[3] > gains[0])
        assertTrue(gains[0] < 1.0f)
        assertTrue(gains[3] > 1.0f)
        assertTrue(gains[1] == 1.0f && gains[2] == 1.0f)
    }

    @Test
    fun kelvinToCorrectionGains_coolLight_boostsRedCutsBlue() {
        val gains = kelvinToCorrectionGains(8000)
        assertTrue("expected gainR > gainB, got R=${gains[0]} B=${gains[3]}", gains[0] > gains[3])
        assertTrue(gains[0] > 1.0f)
        assertTrue(gains[3] < 1.0f)
    }

    @Test
    fun kelvinToCorrectionGains_daylightNearNeutral() {
        val gains = kelvinToCorrectionGains(5500)
        assertTrue(gains[0] in 0.6f..1.5f)
        assertTrue(gains[3] in 0.6f..1.5f)
    }

    @Test
    fun kelvinToCorrectionGains_blueGainDecreasesWithTemperature() {
        val warm = kelvinToCorrectionGains(3200)[3]
        val mid = kelvinToCorrectionGains(5500)[3]
        val cool = kelvinToCorrectionGains(8000)[3]
        assertTrue(warm > mid && mid > cool)
    }

    @Test
    fun kelvinToCorrectionGains_clampsExtremeInputs() {
        val low = kelvinToCorrectionGains(500)
        val min = kelvinToCorrectionGains(MIN_KELVIN)
        assertTrue(low.contentEquals(min))
        for (gain in kelvinToCorrectionGains(25000)) {
            assertTrue(gain in 0.3f..3.0f)
        }
    }
}
