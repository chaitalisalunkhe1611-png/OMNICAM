package org.omnicam.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.omnicam.settings.model.MemoryState
import org.omnicam.settings.model.ThermalState

/**
 * One thermal sample from the platform: ADPF headroom (null when the API
 * is unavailable or returned NaN) plus the raw thermal status code
 * (`PowerManager.THERMAL_STATUS_*`, 0 = none … 6 = shutdown).
 */
data class ThermalSample(
    val headroom: Float?,
    val status: Int,
)

/** Source of thermal samples; the Android implementation lives in `:camera-core`. */
fun interface ThermalSampler {
    fun sample(): ThermalSample
}

/** One memory snapshot in megabytes. */
data class MemorySample(
    val availableMemoryMb: Int,
    val totalMemoryMb: Int,
)

/** Source of memory snapshots; the Android implementation lives in `:camera-core`. */
fun interface MemorySampler {
    fun sample(): MemorySample
}

/**
 * Maps a memory sample + the profile's MemoryLimiter-kill flag onto the
 * engine's [MemoryState]. Over budget when the process was previously
 * killed by Android 17's MemoryLimiter (strongest signal) or when less
 * than [LOW_MEMORY_RATIO] of total memory is available.
 */
fun memoryStateFor(sample: MemorySample, hadMemoryLimiterKill: Boolean): MemoryState {
    val ratio = if (sample.totalMemoryMb > 0) {
        sample.availableMemoryMb.toFloat() / sample.totalMemoryMb
    } else {
        1f
    }
    return MemoryState(
        availableMemoryMb = sample.availableMemoryMb,
        isOverBudget = hadMemoryLimiterKill || ratio < LOW_MEMORY_RATIO,
    )
}

/**
 * Fallback headroom for devices without `getThermalHeadroom` (API < 31 or
 * NaN), derived from the thermal status code so older devices still step
 * down: SEVERE (3) maps just above the engine's 0.95 step-down threshold,
 * CRITICAL+ (4–6) above the 1.0 tier-0 threshold.
 */
internal fun headroomForStatus(status: Int): Float = when {
    status >= STATUS_CRITICAL -> HEADROOM_CRITICAL_STATUS
    status == STATUS_SEVERE -> HEADROOM_SEVERE_STATUS
    status == STATUS_MODERATE -> HEADROOM_MODERATE_STATUS
    status == STATUS_LIGHT -> HEADROOM_LIGHT_STATUS
    else -> 0f
}

/** Effective headroom for a sample: ADPF value when usable, else status-derived. */
internal fun headroomFor(sample: ThermalSample): Float {
    val headroom = sample.headroom
    if (headroom != null && !headroom.isNaN() && headroom >= 0f) {
        return headroom
    }
    return headroomForStatus(sample.status)
}

/**
 * Polls thermals every [pollIntervalMs] (default 10 s per DESIGN.md §7/§11)
 * and publishes the latest [ThermalState] for the settings engine and UI.
 * Pure-Kotlin: sampling is injected via [ThermalSampler] so the mapping is
 * fully unit-testable. [start]/[stop] are idempotent.
 */
class ThermalGovernor(
    private val sampler: ThermalSampler,
    private val scope: CoroutineScope,
    private val pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS,
) {
    private val _thermalState = MutableStateFlow(ThermalState())
    val thermalState: StateFlow<ThermalState> = _thermalState.asStateFlow()

    private var pollJob: Job? = null

    fun start() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                refresh()
                delay(pollIntervalMs)
            }
        }
    }

    fun stop() {
        pollJob?.cancel()
        pollJob = null
    }

    /** Samples once and publishes. Equal samples are conflated by the StateFlow. */
    internal fun refresh() {
        val sample = sampler.sample()
        _thermalState.value = ThermalState(
            headroom = headroomFor(sample),
            status = sample.status.coerceAtLeast(STATUS_NONE),
        )
    }
}

const val DEFAULT_POLL_INTERVAL_MS = 10_000L

private const val LOW_MEMORY_RATIO = 0.15f

private const val STATUS_NONE = 0
private const val STATUS_LIGHT = 1
private const val STATUS_MODERATE = 2
private const val STATUS_SEVERE = 3
private const val STATUS_CRITICAL = 4

private const val HEADROOM_LIGHT_STATUS = 0.3f
private const val HEADROOM_MODERATE_STATUS = 0.7f
private const val HEADROOM_SEVERE_STATUS = 0.96f
private const val HEADROOM_CRITICAL_STATUS = 1.05f
