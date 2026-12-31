package org.omnicam.camera

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CaptureWatchdogTest {

    @Test
    fun run_fastBlock_returnsValue() = runTest {
        val watchdog = CaptureWatchdog()
        val result = watchdog.run {
            delay(1_000)
            42
        }
        assertEquals(42, result)
    }

    @Test
    fun run_slowBlock_throwsWatchdogTimeout() = runTest {
        val watchdog = CaptureWatchdog()
        try {
            watchdog.run { delay(11_000) }
            fail("expected watchdog timeout")
        } catch (e: CameraCaptureException) {
            assertTrue(e.isWatchdogTimeout)
        }
    }

    @Test
    fun run_blockException_propagatesUnchanged() = runTest {
        val watchdog = CaptureWatchdog()
        try {
            watchdog.run { throw IllegalStateException("boom") }
            fail("expected IllegalStateException")
        } catch (e: IllegalStateException) {
            assertEquals("boom", e.message)
        }
    }

    @Test
    fun run_customTimeout_firesEarlier() = runTest {
        val watchdog = CaptureWatchdog(timeoutMs = 500)
        try {
            watchdog.run { delay(1_000) }
            fail("expected watchdog timeout")
        } catch (e: CameraCaptureException) {
            assertTrue(e.isWatchdogTimeout)
        }
    }
}

class CrashSentinelTest {

    @Test
    fun blacklistKey_includesProbeAndFingerprint() {
        assertEquals(
            "blacklisted_raw_capture_fp1",
            CrashSentinel.blacklistKey("raw_capture", "fp1"),
        )
    }

    @Test
    fun blacklistKey_differsAcrossFingerprints() {
        val a = CrashSentinel.blacklistKey("extension_NIGHT", "fpA")
        val b = CrashSentinel.blacklistKey("extension_NIGHT", "fpB")
        assertEquals(a != b, true)
    }
}
