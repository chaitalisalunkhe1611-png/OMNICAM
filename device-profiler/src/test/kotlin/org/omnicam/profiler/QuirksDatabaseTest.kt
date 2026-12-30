package org.omnicam.profiler

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceEnvironment
import org.omnicam.profiler.model.HardwareLevel
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.LensLabel
import org.omnicam.profiler.model.OemExtension

class QuirksDatabaseTest {

    // Trimmed copy of the shipped assets/device_quirks.json (DESIGN.md section 7).
    private val sampleJson = """
        {
          "version": 1,
          "quirks": [
            {
              "id": "SAMSUNG_A52S_BROKEN_EXTENSIONS",
              "match": {
                "manufacturer": "samsung",
                "models": ["SM-A528B", "SM-A528N"],
                "minApi": 30,
                "maxApi": 37
              },
              "actions": {
                "disableExtensions": ["HDR", "BOKEH"],
                "forceCameraXOnly": true
              },
              "reason": "Native HAL crash in OEM HDR/Bokeh vendor library."
            },
            {
              "id": "VIVO_LARGE_ZERO_PADDED_JPEG",
              "match": {
                "manufacturer": "vivo",
                "models": ["V2244A", "V2245A"]
              },
              "actions": {
                "stripTrailingJpegZeroBytes": true
              },
              "reason": "HAL outputs 37 MB zero-padded JPEG buffers."
            },
            {
              "id": "SAMSUNG_S25U_TELE_RAW_STRIPE_GUARD",
              "match": {
                "manufacturer": "samsung",
                "models": ["SM-S938B", "SM-S938U"],
                "cameraFacing": "BACK",
                "lensLabel": "TELE"
              },
              "actions": {
                "warnOnRawCapture": true
              },
              "reason": "Unit/firmware-dependent purple-stripe RAW artifact reported on 3x/5x tele."
            }
          ]
        }
    """.trimIndent()

    private fun environment(
        manufacturer: String,
        model: String,
        apiLevel: Int = 34,
    ) = DeviceEnvironment(
        fingerprint = "test/fingerprint",
        manufacturer = manufacturer,
        model = model,
        device = model.lowercase(),
        apiLevel = apiLevel,
        totalRamMb = 8192,
        mediaPerformanceClass = 0,
        isLowRamDevice = false,
        hasCameraHardware = true,
    )

    private fun camera(
        id: String = "0",
        facing: LensFacing = LensFacing.BACK,
        label: LensLabel = LensLabel.WIDE,
        extensions: List<OemExtension> = emptyList(),
    ) = CameraSensorProfile(
        id = id,
        facing = facing,
        hardwareLevel = HardwareLevel.FULL,
        focalLength35mmEq = 24.0,
        lensLabel = label,
        extensions = extensions,
    )

    @Test
    fun `parses the shipped quirks format`() {
        val quirks = parseQuirksJson(sampleJson)
        assertEquals(3, quirks.size)
        assertEquals(
            listOf(
                "SAMSUNG_A52S_BROKEN_EXTENSIONS",
                "VIVO_LARGE_ZERO_PADDED_JPEG",
                "SAMSUNG_S25U_TELE_RAW_STRIPE_GUARD",
            ),
            quirks.map { it.id },
        )
        val a52s = quirks[0]
        assertEquals(
            listOf(OemExtension.HDR, OemExtension.BOKEH),
            a52s.actions.disableExtensions,
        )
        assertTrue(a52s.actions.forceCameraXOnly)
        assertEquals(30, a52s.match.minApi)
        assertEquals(37, a52s.match.maxApi)
        assertFalse(a52s.match.isCameraScoped)
        assertTrue(quirks[2].match.isCameraScoped)
    }

    @Test
    fun `malformed json throws`() {
        assertThrows(SerializationException::class.java) {
            parseQuirksJson("{ not a quirks file")
        }
    }

    @Test
    fun `device matcher honours model api window and manufacturer case`() {
        val quirks = parseQuirksJson(sampleJson)
        val a52s = quirks[0]
        assertTrue(
            QuirkMatcher.matchesDevice(
                a52s,
                environment("samsung", "SM-A528B", apiLevel = 34),
            )
        )
        assertTrue(
            QuirkMatcher.matchesDevice(
                a52s,
                environment("SAMSUNG", "SM-A528N", apiLevel = 30),
            )
        )
        assertFalse(
            QuirkMatcher.matchesDevice(
                a52s,
                environment("samsung", "SM-A528B", apiLevel = 29),
            )
        )
        assertFalse(
            QuirkMatcher.matchesDevice(
                a52s,
                environment("samsung", "SM-A525F", apiLevel = 34),
            )
        )
        assertTrue(
            QuirkMatcher.matchesDevice(
                quirks[1],
                environment("vivo", "V2244A", apiLevel = 33),
            )
        )
    }

    @Test
    fun `camera matcher honours facing and label scope`() {
        val quirks = parseQuirksJson(sampleJson)
        val teleGuard = quirks[2]
        assertTrue(
            QuirkMatcher.matchesCamera(
                teleGuard,
                camera(facing = LensFacing.BACK, label = LensLabel.TELE),
            )
        )
        assertFalse(
            QuirkMatcher.matchesCamera(
                teleGuard,
                camera(facing = LensFacing.BACK, label = LensLabel.WIDE),
            )
        )
        assertFalse(
            QuirkMatcher.matchesCamera(
                teleGuard,
                camera(facing = LensFacing.FRONT, label = LensLabel.TELE),
            )
        )
    }

    @Test
    fun `applier strips disabled extensions and records the quirk`() {
        val quirks = parseQuirksJson(sampleJson)
        val main = camera(
            extensions = listOf(
                OemExtension.AUTO,
                OemExtension.NIGHT,
                OemExtension.HDR,
                OemExtension.BOKEH,
            ),
        )
        val result = QuirkApplier.apply(
            cameras = listOf(main),
            quirks = quirks,
            environment = environment("samsung", "SM-A528B"),
        )
        assertEquals(
            listOf(OemExtension.AUTO, OemExtension.NIGHT),
            result[0].extensions,
        )
        assertEquals(
            listOf("SAMSUNG_A52S_BROKEN_EXTENSIONS"),
            result[0].appliedQuirks,
        )
    }

    @Test
    fun `applier scopes camera quirks to matching cameras only`() {
        val quirks = parseQuirksJson(sampleJson)
        val wide = camera(id = "0", label = LensLabel.WIDE)
        val tele = camera(id = "2", label = LensLabel.TELE)
        val result = QuirkApplier.apply(
            cameras = listOf(wide, tele),
            quirks = quirks,
            environment = environment("samsung", "SM-S938B"),
        )
        assertEquals(emptyList<String>(), result[0].appliedQuirks)
        assertEquals(
            listOf("SAMSUNG_S25U_TELE_RAW_STRIPE_GUARD"),
            result[1].appliedQuirks,
        )
    }

    @Test
    fun `applier records device level quirks on every camera`() {
        val quirks = parseQuirksJson(sampleJson)
        val result = QuirkApplier.apply(
            cameras = listOf(camera(id = "0"), camera(id = "1", facing = LensFacing.FRONT)),
            quirks = quirks,
            environment = environment("vivo", "V2245A"),
        )
        assertEquals(listOf("VIVO_LARGE_ZERO_PADDED_JPEG"), result[0].appliedQuirks)
        assertEquals(listOf("VIVO_LARGE_ZERO_PADDED_JPEG"), result[1].appliedQuirks)
    }

    @Test
    fun `applier leaves non-matching devices untouched`() {
        val quirks = parseQuirksJson(sampleJson)
        val main = camera(extensions = listOf(OemExtension.HDR))
        val result = QuirkApplier.apply(
            cameras = listOf(main),
            quirks = quirks,
            environment = environment("google", "Pixel 9"),
        )
        assertEquals(listOf(main), result)
    }
}
