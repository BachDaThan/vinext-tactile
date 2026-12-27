package com.vinext.tactile.core

import android.content.Context
import android.os.SystemClock
import com.vinext.tactile.ui.PolarityInversionOverlay

/**
 * Zero-Shizuku 3-Tier Bio-Capacitive Flush coordinator (v2.1.1 Galaxy M51 Hotfix):
 *  - Manual flush: Tier 1 (Safe-Null 1ms Plugin) + Tier 2 (33ms OLED Polarity Inversion) + Rollback/MeZO.
 *  - Automatic in-game HeatGuard flush (>= 38.5°C during RANKED_GAME):
 *      STRICTLY Tier 1 (Safe-Null 1ms at blind spot w-1, h/2) with 18s cooldown.
 *      NEVER flashes the 33ms black-white OLED overlay during ranked combat!
 */
object ZeroShizukuFlushCoordinator {

    const val AUTO_FLUSH_COOLDOWN_MS = 18_000L

    @Volatile
    private var lastAutoFlushMs: Long = 0L

    data class FlushOutcome(
        val usedSafeNullPlugin: Boolean,
        val flashedPolarity33ms: Boolean,
        val skippedByCooldown: Boolean = false,
        val summary: String,
    )

    /** Reset cooldown (for unit tests). */
    fun resetAutoCooldownForTest() {
        lastAutoFlushMs = 0L
    }

    /**
     * Automatic HeatGuard flush invoked from TactileOverlayService when temp >= 38.5°C.
     * In RANKED_GAME mode, strictly suppresses Tier-2 33ms screen flash to protect combat visibility.
     */
    fun executeAutoSafeNullInGame(
        context: Context,
        nowMs: Long = SystemClock.uptimeMillis(),
        isRankedGame: Boolean = true,
        onComplete: (FlushOutcome) -> Unit = {},
    ): Boolean {
        val last = lastAutoFlushMs
        if (last != 0L && (nowMs - last) < AUTO_FLUSH_COOLDOWN_MS) {
            onComplete(
                FlushOutcome(
                    usedSafeNullPlugin = false,
                    flashedPolarity33ms = false,
                    skippedByCooldown = true,
                    summary = "Bỏ qua xả tụ tự động (đang hồi chiêu ${(AUTO_FLUSH_COOLDOWN_MS - (nowMs - last)) / 1000L}s)",
                ),
            )
            return false
        }
        lastAutoFlushMs = nowMs

        val report = HardwareProfiler.scan(context)
        NativeTactileEngine.forceRollbackSafe()
        val pluginSent = SubstrateBridgeClient.sendSafeNullFlush(
            context,
            report.widthPx,
            report.heightPx,
        )

        // NEVER flash the 33ms black-white OLED overlay during RANKED_GAME combat!
        if (isRankedGame) {
            val summary = if (pluginSent) {
                "Auto Safe-Null 1ms (không chớp 33ms khi Leo Rank)"
            } else {
                "Auto Rollback lõi C11 (không chớp 33ms khi Leo Rank)"
            }
            onComplete(FlushOutcome(pluginSent, flashedPolarity33ms = false, summary = summary))
            return true
        }

        PolarityInversionOverlay.flash33ms(context) {
            onComplete(
                FlushOutcome(
                    usedSafeNullPlugin = pluginSent,
                    flashedPolarity33ms = true,
                    summary = buildSummary(pluginSent, true, false),
                ),
            )
        }
        return true
    }

    fun execute(
        context: Context,
        manualTrigger: Boolean,
        suppressFlashInGame: Boolean = false,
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

        if (suppressFlashInGame) {
            val msg = buildSummary(pluginSent, false, false)
            onComplete(FlushOutcome(pluginSent, false, summary = msg))
            return
        }

        // Tier 2: 33ms OLED polarity inversion pulse
        PolarityInversionOverlay.flash33ms(context) {
            if (ShizukuDisplayBridge.hasShizukuPermission()) {
                ShizukuDisplayBridge.triggerDischarge(150L) {
                    val msg = buildSummary(pluginSent, true, true)
                    onComplete(FlushOutcome(pluginSent, true, summary = msg))
                }
            } else {
                val msg = buildSummary(pluginSent, true, false)
                onComplete(FlushOutcome(pluginSent, true, summary = msg))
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
