package com.vinext.tactile.core

import android.content.Context
import android.os.SystemClock
import com.vinext.tactile.ui.PolarityInversionOverlay

/**
 * Zero-Shizuku 3-Tier Bio-Capacitive Flush coordinator:
 *  Tier 1: Safe-Null Kernel InputDispatcher Flush via signature-locked Guard Plugin (w-1, h/2, 0px, 1ms).
 *  Tier 2: 33ms OLED Polarity Inversion (#000000 16ms -> #FFFFFF 16ms).
 *  Tier 3: Native state rollback + O(1) MeZO micro-tuner update + optional Shizuku fallback.
 */
object ZeroShizukuFlushCoordinator {

    data class FlushOutcome(
        val usedSafeNullPlugin: Boolean,
        val flashedPolarity33ms: Boolean,
        val summary: String,
    )

    fun execute(
        context: Context,
        manualTrigger: Boolean,
        onComplete: (FlushOutcome) -> Unit = {},
    ) {
        val report = HardwareProfiler.scan(context)
        val nowUs = SystemClock.elapsedRealtimeNanos() / 1000L

        if (manualTrigger) {
            NativeTactileEngine.notifyManualDischargeSafe(nowUs)
        } else {
            NativeTactileEngine.forceRollbackSafe()
        }

        // Tier 1: Safe-Null InputDispatcher flush via signature-matched Guard Plugin
        val pluginSent = SubstrateBridgeClient.sendSafeNullFlush(
            context,
            report.widthPx,
            report.heightPx,
        )

        // Tier 2: 33ms OLED polarity inversion pulse
        PolarityInversionOverlay.flash33ms(context) {
            // Optional secondary power pulse only if user explicitly enabled & authorized Shizuku
            if (ShizukuDisplayBridge.hasShizukuPermission()) {
                ShizukuDisplayBridge.triggerDischarge(150L) {
                    val msg = buildSummary(pluginSent, true, true)
                    onComplete(FlushOutcome(pluginSent, true, msg))
                }
            } else {
                val msg = buildSummary(pluginSent, true, false)
                onComplete(FlushOutcome(pluginSent, true, msg))
            }
        }
    }

    private fun buildSummary(pluginSent: Boolean, flashed: Boolean, shizuku: Boolean): String {
        val parts = mutableListOf<String>()
        if (pluginSent) parts.add("Safe-Null 1ms (Plugin)")
        if (flashed) parts.add("Đảo cực 33ms OLED")
        if (shizuku) parts.add("Shizuku 150ms")
        parts.add("Rollback + MeZO")
        return "Đã xả tụ: ${parts.joinToString(" · ")}"
    }
}
