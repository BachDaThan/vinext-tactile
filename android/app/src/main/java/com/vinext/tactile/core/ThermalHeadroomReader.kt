package com.vinext.tactile.core

import android.os.Build
import android.os.PowerManager

/** ADPF recommends at least ten seconds between calls; faster calls may yield NaN.
 * The 30-second argument is a forecast horizon, not a measured temperature slope. */
class ThermalHeadroomReader(private val powerManager: PowerManager?) {
    private var lastReadMs: Long? = null
    private var cached = Float.NaN

    fun read(nowMs: Long): Float {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || powerManager == null) return Float.NaN
        val last = lastReadMs
        if (last != null) {
            if (nowMs < last) {
                lastReadMs = nowMs
                cached = Float.NaN
                return cached
            }
            if (nowMs - last < SAMPLE_INTERVAL_MS) return cached
        }
        lastReadMs = nowMs
        cached = try {
            powerManager.getThermalHeadroom(FORECAST_SECONDS).takeIf { it.isFinite() && it >= 0f } ?: Float.NaN
        } catch (_: RuntimeException) {
            // Unsupported OEM HAL / binder / permission errors: retain temperature-only protection.
            Float.NaN
        } catch (_: LinkageError) {
            Float.NaN
        }
        return cached
    }

    companion object {
        const val FORECAST_SECONDS = 30
        const val SAMPLE_INTERVAL_MS = 10_000L
        const val PREEMPTIVE_THRESHOLD = 0.75f
    }
}
