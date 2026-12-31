package org.omnicam.profiler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.LensLabel
import org.omnicam.profiler.model.ProfileMath
import org.omnicam.profiler.model.RawFormat

class ProfileMathTest {

    @Test
    fun `focal length converts to 35mm equivalent`() {
        // 4.38mm lens on a 6.57mm-wide sensor behaves like a 24mm full-frame lens.
        assertEquals(24.0, ProfileMath.focalLength35mmEquivalent(4.38, 6.57), 0.05)
    }

    @Test
    fun `unknown sensor width falls back to native focal length`() {
        assertEquals(4.38, ProfileMath.focalLength35mmEquivalent(4.38, 0.0), 0.001)
    }

    @Test
    fun `missing focal length stays zero`() {
        assertEquals(0.0, ProfileMath.focalLength35mmEquivalent(0.0, 6.57), 0.001)
    }

    @Test
    fun `front lens is always labelled FRONT`() {
        assertEquals(
            LensLabel.FRONT,
            ProfileMath.lensLabel(LensFacing.FRONT, 13.0, 10.0),
        )
    }

    @Test
    fun `short equivalent focal lengths are ultra-wide`() {
        assertEquals(
            LensLabel.UW,
            ProfileMath.lensLabel(LensFacing.BACK, 13.0, 0.1),
        )
    }

    @Test
    fun `main camera lengths are wide`() {
        assertEquals(
            LensLabel.WIDE,
            ProfileMath.lensLabel(LensFacing.BACK, 24.0, 0.1),
        )
        assertEquals(
            LensLabel.WIDE,
            ProfileMath.lensLabel(LensFacing.BACK, 0.0, 0.0),
        )
    }

    @Test
    fun `long equivalent focal lengths are telephoto`() {
        assertEquals(
            LensLabel.TELE,
            ProfileMath.lensLabel(LensFacing.BACK, 70.0, 0.2),
        )
    }

    @Test
    fun `close-focusing telephoto is macro`() {
        assertEquals(
            LensLabel.MACRO,
            ProfileMath.lensLabel(LensFacing.BACK, 85.0, 10.0),
        )
        // Close focus alone on a wide lens does not make it a macro lens.
        assertEquals(
            LensLabel.WIDE,
            ProfileMath.lensLabel(LensFacing.BACK, 24.0, 10.0),
        )
    }

    @Test
    fun `raw preference is RAW12 then RAW10 then RAW_SENSOR`() {
        assertEquals(
            RawFormat.RAW12,
            ProfileMath.preferredRawFormat(setOf(RawFormat.RAW10, RawFormat.RAW12)),
        )
        assertEquals(
            RawFormat.RAW10,
            ProfileMath.preferredRawFormat(setOf(RawFormat.RAW_SENSOR, RawFormat.RAW10)),
        )
        assertEquals(
            RawFormat.RAW_SENSOR,
            ProfileMath.preferredRawFormat(setOf(RawFormat.RAW_SENSOR)),
        )
        assertEquals(RawFormat.NONE, ProfileMath.preferredRawFormat(emptySet()))
    }

    @Test
    fun `largest resolution wins by area`() {
        assertEquals(
            "4032x3024",
            ProfileMath.largestResolution(
                listOf(1920 to 1080, 4032 to 3024, 4000 to 3000)
            ),
        )
        assertNull(ProfileMath.largestResolution(emptyList()))
    }

    @Test
    fun `fps values are distinct and sorted`() {
        assertEquals(
            listOf(24, 30, 60),
            ProfileMath.distinctSortedFps(listOf(60, 30, 60, 24, 0)),
        )
    }

    @Test
    fun `stall duration converts nanoseconds to milliseconds`() {
        assertEquals(150, ProfileMath.stallDurationMs(150_000_000L))
        assertEquals(0, ProfileMath.stallDurationMs(0L))
        assertEquals(0, ProfileMath.stallDurationMs(-5L))
    }

    @Test
    fun `tier labels cover every tier`() {
        assertEquals("Entry", ProfileMath.tierLabel(0))
        assertEquals("Budget", ProfileMath.tierLabel(1))
        assertEquals("Mid-Range", ProfileMath.tierLabel(2))
        assertEquals("Flagship", ProfileMath.tierLabel(3))
        assertEquals("Unknown", ProfileMath.tierLabel(9))
    }
}

class ChunkForLogcatTest {

    @Test
    fun `short text stays in one chunk`() {
        assertEquals(listOf("hello"), chunkForLogcat("hello", maxChars = 3500))
    }

    @Test
    fun `empty text yields one empty chunk`() {
        assertEquals(listOf(""), chunkForLogcat("", maxChars = 10))
    }

    @Test
    fun `chunks respect the limit and line boundaries`() {
        val text = buildString {
            repeat(50) { append("line-$it\n") }
        }
        val chunks = chunkForLogcat(text, maxChars = 40)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 40 })
        assertEquals(text, chunks.joinToString(separator = ""))
    }

    @Test
    fun `single very long line is hard-split without loss`() {
        val text = "x".repeat(100)
        val chunks = chunkForLogcat(text, maxChars = 30)
        assertEquals(listOf(30, 30, 30, 10), chunks.map { it.length })
        assertEquals(text, chunks.joinToString(separator = ""))
    }
}
