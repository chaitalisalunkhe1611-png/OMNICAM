package org.omnicam.camera

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import org.omnicam.settings.ThermalSample
import org.omnicam.settings.ThermalSampler
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android [ThermalSampler] backed by ADPF (`PowerManager`):
 * - headroom via `getThermalHeadroom(10)` on API 31+ (NaN → null, the
 *   governor then falls back to the status-derived value);
 * - status kept fresh by a `ThermalStatusListener` (API 29+) and re-read
 *   on each sample.
 *
 * The governor polls every 10 s, comfortably above the ~1 s floor the
 * framework warns about (calling more often can return NaN). The listener
 * is registered once for the process lifetime.
 */
@Singleton
class AndroidThermalSampler @Inject constructor(
    @ApplicationContext context: Context,
) : ThermalSampler {

    private val powerManager: PowerManager? =
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager

    @Volatile
    private var cachedStatus: Int = STATUS_NONE

    init {
        val manager = powerManager
        if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                cachedStatus = manager.currentThermalStatus
                manager.addThermalStatusListener(
                    ContextCompat.getMainExecutor(context),
                    PowerManager.OnThermalStatusChangedListener { status ->
                        cachedStatus = status
                    },
                )
            }
        }
    }

    override fun sample(): ThermalSample {
        val manager = powerManager
        if (manager == null) return ThermalSample(headroom = null, status = STATUS_NONE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { cachedStatus = manager.currentThermalStatus }
        }
        val headroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { manager.getThermalHeadroom(HEADROOM_FORECAST_SECONDS) }
                .getOrNull()
                ?.takeIf { !it.isNaN() }
        } else {
            null
        }
        return ThermalSample(headroom = headroom, status = cachedStatus)
    }

    private companion object {
        const val STATUS_NONE = 0
        const val HEADROOM_FORECAST_SECONDS = 10
    }
}
