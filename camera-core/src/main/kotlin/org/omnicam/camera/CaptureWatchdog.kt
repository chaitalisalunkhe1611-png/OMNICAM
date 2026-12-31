package org.omnicam.camera

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/**
 * Capture watchdog (DESIGN.md section 7.4): every capture request gets a
 * 10-second coroutine timeout. If the HAL hangs without firing
 * `onImageSaved`/`onError`, the block is cancelled and a
 * [CameraCaptureException] with `isWatchdogTimeout = true` is thrown so
 * the controller can reset the camera session and the UI can notify the
 * user (instead of spinning forever on a dead HAL).
 */
class CaptureWatchdog(
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    suspend fun <T> run(block: suspend () -> T): T {
        try {
            return withTimeout(timeoutMs) { block() }
        } catch (e: TimeoutCancellationException) {
            throw CameraCaptureException(
                message = "Capture timed out after ${timeoutMs}ms (watchdog).",
                cause = e,
                isWatchdogTimeout = true,
            )
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 10_000L
    }
}
