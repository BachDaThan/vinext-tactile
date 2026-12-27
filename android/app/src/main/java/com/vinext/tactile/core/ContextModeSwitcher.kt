package com.vinext.tactile.core

/**
 * Context-Aware 3-Mode Switcher (ViNext Tactile v2.1.0):
 *  1. RANKED_GAME: User-selected game in foreground -> VSync + Ghost-Mirror + WifiLock + Floating button.
 *  2. DAILY_READING: Everyday apps -> lightweight FIFO/LIF protection, floating button hidden.
 *  3. HIBERNATE_AUDIO: SCREEN_OFF (audio/music playback) -> both C11 core & Wasm VM at 0% CPU.
 */
object ContextModeSwitcher {

    enum class Mode(val labelVi: String) {
        RANKED_GAME("Chế độ Leo Rank (VSync + Ghost-Mirror + WifiLock)"),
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
    )

    fun resolve(
        screenOn: Boolean,
        foregroundPackage: String?,
        allowlist: Set<String>,
        userFeaturesMask: Int,
    ): ModePolicy {
        if (!screenOn) {
            return ModePolicy(
                mode = Mode.HIBERNATE_AUDIO,
                enableVsyncAndMirror = false,
                enableWifiLock = false,
                showFloatingDischarge = false,
                zeroCpuHibernate = true,
                featuresMask = 0,
            )
        }
        val inGame = foregroundPackage != null && allowlist.contains(foregroundPackage)
        return if (inGame) {
            ModePolicy(
                mode = Mode.RANKED_GAME,
                enableVsyncAndMirror = true,
                enableWifiLock = true,
                showFloatingDischarge = true,
                zeroCpuHibernate = false,
                featuresMask = userFeaturesMask or
                    NativeTactileEngine.FEAT_VSYNC_LOCK or
                    NativeTactileEngine.FEAT_GHOST_MIRROR,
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
            )
        }
    }
}
