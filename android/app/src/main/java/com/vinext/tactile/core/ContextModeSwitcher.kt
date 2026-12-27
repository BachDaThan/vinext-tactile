package com.vinext.tactile.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build

/**
 * Context-Aware 3-Mode Switcher (ViNext Tactile v2.1.1 — Galaxy M51 Hotfix):
 *  1. RANKED_GAME: User allowlist OR ApplicationInfo.CATEGORY_GAME OR known game package prefix
 *     (e.g., com.garena.game.*) -> max Ghost-Mirror + VSync + WifiLock + Safe-Null auto-flush.
 *  2. DAILY_READING: Everyday apps -> lightweight FIFO/LIF protection, floating button hidden.
 *  3. HIBERNATE_AUDIO: SCREEN_OFF (audio/music playback) -> both C11 core & Wasm VM at 0% CPU.
 */
object ContextModeSwitcher {

    private val KNOWN_GAME_PREFIXES = listOf(
        "com.garena.game.",
        "com.dts.freefire",
        "com.tencent.ig",
        "com.tencent.tmgp.",
        "com.mobile.legends",
        "com.miHoYo.",
        "com.riotgames.league.",
        "com.vng.pubgmobile",
        "com.netease.",
    )

    enum class Mode(val labelVi: String) {
        RANKED_GAME("Chế độ Leo Rank (Lọc tối đa)"),
        DAILY_READING("Chế độ Lướt Web / Đọc Truyện (Lọc nhẹ)"),
        HIBERNATE_AUDIO("Chế độ Ngủ Đông SCREEN_OFF (0% CPU)"),
    }

    data class ModePolicy(
        val mode: Mode,
        val enableVsyncAndMirror: Boolean,
        val enableWifiLock: Boolean,
        val showFloatingDischarge: Boolean,
        val zeroCpuHibernate: Boolean,
        val featuresMask: Int,
        val detectedGameReason: String = "",
    )

    fun isKnownGamePackage(packageName: String?, context: Context? = null): Boolean {
        if (packageName.isNullOrBlank()) return false
        if (KNOWN_GAME_PREFIXES.any { packageName.startsWith(it, ignoreCase = true) }) {
            return true
        }
        if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val isCategoryGame = runCatching {
                val ai = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getApplicationInfo(
                        packageName,
                        PackageManager.ApplicationInfoFlags.of(0),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getApplicationInfo(packageName, 0)
                }
                ai.category == ApplicationInfo.CATEGORY_GAME
            }.getOrDefault(false)
            if (isCategoryGame) return true
        }
        return false
    }

    fun resolve(
        screenOn: Boolean,
        foregroundPackage: String?,
        allowlist: Set<String>,
        userFeaturesMask: Int,
        context: Context? = null,
    ): ModePolicy {
        if (!screenOn) {
            return ModePolicy(
                mode = Mode.HIBERNATE_AUDIO,
                enableVsyncAndMirror = false,
                enableWifiLock = false,
                showFloatingDischarge = false,
                zeroCpuHibernate = true,
                featuresMask = 0,
                detectedGameReason = "screen_off",
            )
        }
        val inAllowlist = foregroundPackage != null && allowlist.contains(foregroundPackage)
        val isGamePkg = inAllowlist || isKnownGamePackage(foregroundPackage, context)
        return if (isGamePkg) {
            val reason = if (inAllowlist) "allowlist" else "category_or_prefix"
            ModePolicy(
                mode = Mode.RANKED_GAME,
                enableVsyncAndMirror = true,
                enableWifiLock = true,
                showFloatingDischarge = true,
                zeroCpuHibernate = false,
                featuresMask = userFeaturesMask or
                    NativeTactileEngine.FEAT_VSYNC_LOCK or
                    NativeTactileEngine.FEAT_GHOST_MIRROR or
                    NativeTactileEngine.FEAT_HEAT_HYST or
                    NativeTactileEngine.FEAT_LIF_FIFO or
                    NativeTactileEngine.FEAT_PINO_THERMAL,
                detectedGameReason = reason,
            )
        } else {
            val lightMask = (NativeTactileEngine.FEAT_LIF_FIFO or
                NativeTactileEngine.FEAT_PINO_THERMAL or
                NativeTactileEngine.FEAT_HEAT_HYST or
                NativeTactileEngine.FEAT_ONE_EURO) and userFeaturesMask
            ModePolicy(
                mode = Mode.DAILY_READING,
                enableVsyncAndMirror = false,
                enableWifiLock = false,
                showFloatingDischarge = false,
                zeroCpuHibernate = false,
                featuresMask = lightMask,
                detectedGameReason = "non_game",
            )
        }
    }
}
