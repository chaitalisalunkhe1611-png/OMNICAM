package org.omnicam.profiler

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Writes a 32 MiB probe file through a [java.nio.channels.FileChannel] and
 * forces it to storage with `force(true)` before stopping the timer and
 * deleting the file (DESIGN.md section 3, probe #2). Measuring through the
 * force makes cheap eMMC storage report honestly instead of page-cache speeds.
 */
@Singleton
class AndroidStorageBenchmark @Inject constructor(
    @ApplicationContext private val context: Context,
) : StorageBenchmark {

    override suspend fun measureWriteSpeedMBps(): Double? = withContext(Dispatchers.IO) {
        runCatching { probeOnce() }
            .onFailure {
                Log.w(TAG, "Storage write probe failed; continuing without a measurement.", it)
            }
            .getOrNull()
            ?.takeIf { it > 0.0 }
    }

    private fun probeOnce(): Double {
        val directory = context.cacheDir ?: context.filesDir
        if (!directory.exists()) directory.mkdirs()
        val file = File(directory, PROBE_FILE_NAME)
        try {
            val chunk = ByteBuffer.wrap(ByteArray(CHUNK_BYTES) { PATTERN_BYTE })
            val startedNs = System.nanoTime()
            file.outputStream().use { output ->
                val channel = output.channel
                repeat(CHUNK_COUNT) {
                    chunk.rewind()
                    while (chunk.hasRemaining()) {
                        channel.write(chunk)
                    }
                }
                channel.force(true)
            }
            val elapsedNs = System.nanoTime() - startedNs
            val mbps = writeSpeedMBps(TOTAL_BYTES, elapsedNs)
            Log.d(
                TAG,
                "Storage write probe: $TOTAL_BYTES bytes in ${elapsedNs / 1_000_000} ms = $mbps MiB/s"
            )
            return mbps
        } finally {
            runCatching { if (file.exists()) file.delete() }
        }
    }

    private companion object {
        const val TAG = "OmniCamProfiler"
        const val PROBE_FILE_NAME = "omnicam_storage_probe.tmp"
        const val CHUNK_BYTES = 1024 * 1024
        const val CHUNK_COUNT = 32
        const val TOTAL_BYTES = CHUNK_BYTES.toLong() * CHUNK_COUNT
        const val PATTERN_BYTE: Byte = 0x5A
    }
}
