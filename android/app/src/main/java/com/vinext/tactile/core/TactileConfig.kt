package com.vinext.tactile.core

import android.content.Context
import android.content.SharedPreferences

class TactileConfig(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var masterEnabled: Boolean
        get() = prefs.getBoolean(KEY_MASTER_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_MASTER_ENABLED, value).apply()

    var rippleEnabled: Boolean
        get() = prefs.getBoolean(KEY_RIPPLE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_RIPPLE_ENABLED, value).apply()

    var floatingDischargeEnabled: Boolean
        get() = prefs.getBoolean(KEY_FLOATING_DISCHARGE, true)
        set(value) = prefs.edit().putBoolean(KEY_FLOATING_DISCHARGE, value).apply()

    var featuresMask: Int
        get() = prefs.getInt(KEY_FEATURES_MASK, NativeTactileEngine.FEAT_ALL)
        set(value) = prefs.edit().putInt(KEY_FEATURES_MASK, value).apply()

    var detectedMaxPointers: Int
        get() = prefs.getInt(KEY_MAX_POINTERS, -1)
        set(value) = prefs.edit().putInt(KEY_MAX_POINTERS, value).apply()

    var shizukuPreferred: Boolean
        get() = prefs.getBoolean(KEY_SHIZUKU_PREFERRED, false)
        set(value) = prefs.edit().putBoolean(KEY_SHIZUKU_PREFERRED, value).apply()

    var autoActivatePackages: Set<String>
        get() = prefs.getStringSet(KEY_GAME_PACKAGES, DEFAULT_GAME_ALLOWLIST) ?: DEFAULT_GAME_ALLOWLIST
        set(value) = prefs.edit().putStringSet(KEY_GAME_PACKAGES, HashSet(value)).apply()

    fun isFeatureEnabled(flag: Int): Boolean = (featuresMask and flag) != 0

    fun setFeatureEnabled(flag: Int, enabled: Boolean) {
        featuresMask = if (enabled) (featuresMask or flag) else (featuresMask and flag.inv())
    }

    fun applySmartPreset(isReplacement5Pt: Boolean) {
        if (isReplacement5Pt) {
            featuresMask = NativeTactileEngine.FEAT_ALL
            floatingDischargeEnabled = true
        } else {
            // OEM 10pt / 120Hz Pro-Gaming: prioritize micro-jitter, VSync prediction, ghost-mirror, MeZO, wet/palm reject, AFK guard
            featuresMask = NativeTactileEngine.FEAT_ONE_EURO or
                NativeTactileEngine.FEAT_PREDICTOR or
                NativeTactileEngine.FEAT_LIF_FIFO or
                NativeTactileEngine.FEAT_PINO_THERMAL or
                NativeTactileEngine.FEAT_PALM_WET or
                NativeTactileEngine.FEAT_AFK_GUARD or
                NativeTactileEngine.FEAT_VSYNC_LOCK or
                NativeTactileEngine.FEAT_GHOST_MIRROR or
                NativeTactileEngine.FEAT_MEZO_TUNE or
                NativeTactileEngine.FEAT_HEAT_HYST
            floatingDischargeEnabled = false
        }
    }

    companion object {
        const val PREFS_NAME = "vinext_tactile_prefs"
        private const val KEY_MASTER_ENABLED = "master_enabled"
        private const val KEY_RIPPLE_ENABLED = "ripple_enabled"
        private const val KEY_FLOATING_DISCHARGE = "floating_discharge"
        private const val KEY_FEATURES_MASK = "features_mask"
        private const val KEY_MAX_POINTERS = "max_pointers"
        private const val KEY_SHIZUKU_PREFERRED = "shizuku_preferred"
        private const val KEY_GAME_PACKAGES = "game_packages"

        val DEFAULT_GAME_ALLOWLIST = setOf(
            "com.garena.game.kgvn",
            "com.tencent.ig",
            "com.dts.freefireth",
            "com.mobile.legends",
            "com.miHoYo.GenshinImpact",
            "com.riotgames.league.wildrift",
        )
    }
}
