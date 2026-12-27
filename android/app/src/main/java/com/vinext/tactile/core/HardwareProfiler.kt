package com.vinext.tactile.core

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager

data class HardwareReport(
    val sdkInt: Int,
    val widthPx: Int,
    val heightPx: Int,
    val refreshHz: Float,
    val statusBarPx: Float,
    val navBarPx: Float,
    val maxPointers: Int,
    val estimatedFifoBytes: Int,
    val profileCode: Int,
    val profileTitle: String,
    val recommendedDeadBandPx: Float,
    val recommendedPredictionMs: Float,
    val recommendedPalmMajorPx: Float,
    val batteryTempC: Float,
    val batteryCurrentMa: Float,
    val charging: Boolean,
) {
    val isReplacement5Pt: Boolean
        get() = profileCode == NativeTactileEngine.PROFILE_REPLACEMENT_5PT
}

/**
 * Scans display specs, Android API level (26..36), battery thermal telemetry,
 * and classifies <=5-point replacement panels vs 10-point / high-Hz OEM panels.
 */
object HardwareProfiler {

    fun classifyPanel(maxPointers: Int, refreshHz: Float): Int {
        return if (maxPointers <= 5 || refreshHz <= 62f && maxPointers < 10) {
            NativeTactileEngine.PROFILE_REPLACEMENT_5PT
        } else {
            NativeTactileEngine.PROFILE_OEM_10PT
        }
    }

    @Suppress("DEPRECATION")
    fun scan(context: Context, probedMaxPointers: Int = -1): HardwareReport {
        val metrics = DisplayMetrics()
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        var refreshHz = 60f

        if (wm != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = wm.currentWindowMetrics.bounds
                metrics.widthPixels = bounds.width()
                metrics.heightPixels = bounds.height()
                refreshHz = context.display?.refreshRate ?: wm.defaultDisplay?.refreshRate ?: 60f
            } else {
                wm.defaultDisplay?.getRealMetrics(metrics)
                refreshHz = wm.defaultDisplay?.refreshRate ?: 60f
            }
        }
        val width = if (metrics.widthPixels > 0) metrics.widthPixels else 1080
        val height = if (metrics.heightPixels > 0) metrics.heightPixels else 2400

        val pm = context.packageManager
        val hasDistinct = pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH_DISTINCT)
        val hasJazzhand = pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH_JAZZHAND)
        val inferredPointers = when {
            probedMaxPointers in 1..10 -> probedMaxPointers
            hasJazzhand -> 10
            hasDistinct -> 5
            else -> 5
        }

        val profileCode = classifyPanel(inferredPointers, refreshHz)
        val is5Pt = profileCode == NativeTactileEngine.PROFILE_REPLACEMENT_5PT

        val statusBarPx = getDimenPx(context, "status_bar_height", (height * 0.035f).toInt()).toFloat()
        val navBarPx = getDimenPx(context, "navigation_bar_height", (height * 0.052f).toInt()).toFloat()
        val thermal = ThermalTelemetry.read(context)

        return HardwareReport(
            sdkInt = Build.VERSION.SDK_INT,
            widthPx = width,
            heightPx = height,
            refreshHz = refreshHz.coerceIn(30f, 240f),
            statusBarPx = statusBarPx,
            navBarPx = navBarPx,
            maxPointers = inferredPointers,
            estimatedFifoBytes = if (is5Pt) 320 else 1024,
            profileCode = profileCode,
            profileTitle = if (is5Pt) {
                "Màn linh kiện (≤5 điểm) — Chế độ Cứu nguy & Quản trị FIFO"
            } else {
                "Màn zin (10 điểm / ${refreshHz.toInt()}Hz) — Chế độ Pro-Gaming"
            },
            recommendedDeadBandPx = if (is5Pt) 2.6f else 1.5f,
            recommendedPredictionMs = if (is5Pt) 11.0f else if (refreshHz >= 115f) 6.5f else 8.5f,
            recommendedPalmMajorPx = if (is5Pt) 82f else 96f,
            batteryTempC = thermal.tempC,
            batteryCurrentMa = thermal.currentMa,
            charging = thermal.charging,
        )
    }

    private fun getDimenPx(context: Context, name: String, fallback: Int): Int {
        val id = context.resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else fallback
    }
}
