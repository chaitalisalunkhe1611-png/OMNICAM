package org.omnicam.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SavedPhotoTest {

    @Test
    fun `megapixels are computed from dimensions`() {
        val photo = SavedPhoto(
            uri = "content://media/external/images/media/1",
            widthPx = 4000,
            heightPx = 3000,
            capturedAtEpochMs = 1_700_000_000_000L,
        )
        assertEquals(12.0, photo.megapixels, 0.001)
    }

    @Test
    fun `blank uri is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            SavedPhoto(uri = " ", widthPx = 100, heightPx = 100, capturedAtEpochMs = 0L)
        }
    }

    @Test
    fun `non-positive dimensions are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            SavedPhoto(uri = "content://x/1", widthPx = 0, heightPx = 100, capturedAtEpochMs = 0L)
        }
    }
}
