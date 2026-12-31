package com.vinext.tactile.core

import android.content.Context
import android.os.SystemClock
import com.vinext.tactile.ui.PolarityInversionOverlay

/**
 * Zero-Shizuku 3-Tier Bio-Capacitive Flush coordinator (v2.2.0 profile-aware protection):
 *  - Manual flush: Tier 1 (Safe-Null 1ms Plugin) + Tier 2 (33ms OLED Polarity Inversion) + Rollback/MeZO.
 *  - Automatic in-game HeatGuard flush (>= 36.2°C (<=5pt) / 38.5°C (OEM), or ADPF >= .75):
 *      STRICTLY Tier 1 (Safe-Null 1ms at blind spot w-1, h/2) with 18s cooldown.
 *      NEVER flashes the 33ms black-white OLED overlay during ranked combat!
 */
object ZeroShizukuFlushCoordinator {

    const val AUTO_FLUSH_COOLDOWN_MS = 18_000L

    @Volatile
    private var lastAutoFlushMs: Long? = null

    data class FlushOutcome(
        val usedSafeNullPlugin: Boolean,
        val flashedPolarity33ms: Boolean,
        val skippedByCooldown: Boolean = false,
        val summary: String,
    )

    /** Reset cooldown (for unit tests). */
    fun resetAutoCooldownForTest() {
        lastAutoFlushMs = null
    }

    /**
     * Automatic profile/ADPF HeatGuard flush; Tier 1 ONLY in every context.
     * In RANKED_GAME mode, strictly suppresses Tier-2 33ms screen flash to protect combat visibility.
     */
    fun executeAutoSafeNullInGame(
        context: Context,
        nowMs: Long = SystemClock.uptimeMillis(),
        isRankedGame: Boolean = true,
        onComplete: (FlushOutcome) -> Unit = {},
    ): Boolean {
        val last = lastAutoFlushMs
        if (last != null && (nowMs < last || nowMs - last < AUTO_FLUSH_COOLDOWN_MS)) {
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

        // All automatic thermal flushes are Tier 1 ONLY, including typing.
        // A broadcast being sent is not proof that Android accepted the gesture.
        val summary = if (pluginSent) {
            if (isRankedGame) "Auto Safe-Null 1ms (không chớp 33ms khi Leo Rank)"
            else "Auto Safe-Null 1ms (không chớp khi nhắn tin)"
        } else "Auto Rollback C11 · Guard Plugin chưa sẵn sàng (không chớp)"
        onComplete(FlushOutcome(pluginSent, flashedPolarity33ms = false, summary = summary))
        return true
    }

    fun execute(
        context: Context,
        manualTrigger: Boolean,
        suppressFlashInGame: Boolean = isRankedGame(context),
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

        // A service's last polled mode may be stale after an app switch.
        // Never allow an explicit false hint to override a newly detected game.
        if (suppressFlashInGame || isRankedGame(context)) {
            val msg = buildSummary(pluginSent, false, false)
            onComplete(FlushOutcome(pluginSent, false, summary = msg))
            return
        }

        // Tier 2: 33ms OLED polarity inversion pulse
        PolarityInversionOverlay.flash33ms(context) { flashed ->
            if (ShizukuDisplayBridge.hasShizukuPermission()) {
                ShizukuDisplayBridge.triggerDischarge(150L) { result ->
                    val pulse = result is ShizukuDisplayBridge.DischargeResult.HardwarePulse
                    val msg = buildSummary(pluginSent, flashed, pulse)
                    onComplete(FlushOutcome(pluginSent, flashed, summary = msg))
                }
            } else {
                val msg = buildSummary(pluginSent, flashed, false)
                onComplete(FlushOutcome(pluginSent, flashed, summary = msg))
            }
        }
    }

    private fun isRankedGame(context: Context): Boolean {
        val cfg = TactileConfig(context)
        return ContextModeSwitcher.resolve(
            screenOn = true,
            foregroundPackage = ForegroundGameMonitor.getForegroundPackage(context),
            allowlist = cfg.autoActivatePackages,
            userFeaturesMask = cfg.featuresMask,
            context = context,
        ).mode == ContextModeSwitcher.Mode.RANKED_GAME
    }

    private fun buildSummary(pluginSent: Boolean, flashed: Boolean, shizuku: Boolean): String {
        val parts = mutableListOf<String>()
        if (pluginSent) parts.add("Safe-Null 1ms (Plugin)")
        if (flashed) parts.add("Đảo cực 33ms OLED")
        if (shizuku) parts.add("Shizuku 150ms")
        parts.add("Rollback + MeZO")
        return "Đã yêu cầu: ${parts.joinToString(" · ")}"
    }
}
