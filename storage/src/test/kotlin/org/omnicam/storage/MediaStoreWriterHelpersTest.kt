package org.omnicam.storage

import androidx.exifinterface.media.ExifInterface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class MediaStoreWriterHelpersTest {

    @Test
    fun orientationTagForDegrees_mapsQuarterTurns() {
        assertEquals(ExifInterface.ORIENTATION_NORMAL, orientationTagForDegrees(0))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, orientationTagForDegrees(90))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_180, orientationTagForDegrees(180))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_270, orientationTagForDegrees(270))
    }

    @Test
    fun orientationTagForDegrees_normalizesOutOfRangeValues() {
        assertEquals(ExifInterface.ORIENTATION_NORMAL, orientationTagForDegrees(360))
        assertEquals(ExifInterface.ORIENTATION_NORMAL, orientationTagForDegrees(45))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_270, orientationTagForDegrees(-90))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, orientationTagForDegrees(450))
    }

    @Test
    fun displayNameFor_usesOmnicamPrefixAndJpegExtension() {
        val name = displayNameFor(1_700_000_000_000L)
        assertTrue(name.startsWith("omnicam_IMG_"))
        assertTrue(name.endsWith(".jpg"))
    }

    @Test
    fun displayNameFor_includesMilliseconds_forCollisionSafety() {
        // Millisecond-resolution timestamp prevents collisions for rapid
        // single captures that land in the same second.
        val name = displayNameFor(1_700_000_000_123L)
        assertTrue(name.contains("_000_123")) // yyyyMMdd_HHmmss_SSS
    }

    @Test
    fun displayNameFor_twoCapturesSameSecond_haveDistinctNames() {
        // Two captures 200 ms apart must not collide.
        val first = displayNameFor(1_700_000_000_000L)
        val second = displayNameFor(1_700_000_000_200L)
        assertNotSame(first, second)
        assertNotEquals(first, second)
    }

    @Test
    fun displayNameFor_burstIndex_appendsBurstSuffix() {
        assertTrue(displayNameFor(1_700_000_000_000L, burstIndex = 3).contains("_burst03.jpg"))
        assertTrue(displayNameFor(1_700_000_000_000L, burstIndex = 12).contains("_burst12.jpg"))
        assertTrue(displayNameFor(1_700_000_000_000L, burstIndex = null).endsWith(".jpg"))
        assertFalse(displayNameFor(1_700_000_000_000L).contains("burst"))
    }

    @Test
    fun displayNameFor_dngExtension_usesDngSuffix() {
        val name = displayNameFor(1_700_000_000_000L, extension = "dng")
        assertTrue(name.startsWith("omnicam_IMG_"))
        assertTrue(name.endsWith(".dng"))
    }

    @Test
    fun formatExifDateTime_usesExifPattern() {
        val formatted = formatExifDateTime(1_700_000_000_000L)
        // yyyy:MM:dd HH:mm:ss
        assertEquals(19, formatted.length)
        assertEquals(':', formatted[4])
        assertEquals(':', formatted[7])
        assertEquals(' ', formatted[10])
    }
}
