package org.omnicam.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureSettingsTest {

    @Test
    fun `defaults are a plain daytime photo`() {
        val settings = CaptureSettings()
        assertFalse(settings.hdrEnabled)
        assertFalse(settings.nightSightEnabled)
        assertEquals(FlashMode.OFF, settings.flashMode)
    }

    @Test
    fun `night sight forces flash off`() {
        val normalized = CaptureSettings(
            nightSightEnabled = true,
            flashMode = FlashMode.ON,
        ).normalized()
        assertTrue(normalized.nightSightEnabled)
        assertEquals(FlashMode.OFF, normalized.flashMode)
    }

    @Test
    fun `auto flash is preserved without night sight`() {
        val normalized = CaptureSettings(flashMode = FlashMode.AUTO).normalized()
        assertEquals(FlashMode.AUTO, normalized.flashMode)
    }

    @Test
    fun `already consistent settings are unchanged`() {
        val settings = CaptureSettings(hdrEnabled = true, flashMode = FlashMode.ON)
        assertEquals(settings, settings.normalized())
    }
}
