package com.vinext.tactile.core

import android.content.Context

/** Legacy LOCAL capsule helpers only. No remote updater, executor, or automatic activation. */
object OtaUpdateManager {
    const val BUNDLED_RULES_VERSION = 220
    const val WASM_VNM1_ASSET = "tactile_rules.wasm.vnm1"
    const val WASM_PUB_ASSET = "tactile_rules.slhdsa.pub"

    fun parseHexKey(hex: String): ByteArray? {
        val clean = hex.trim()
        if (clean.length != 64) return null
        val out = ByteArray(32)
        for (i in 0 until 32) {
            val hi = Character.digit(clean[i * 2], 16)
            val lo = Character.digit(clean[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    /** Load & atomically activate the bundled verified ViNext (.vn -> .wasm) ruleset from APK assets. */
    fun loadBundledRules(context: Context): Boolean {
        // Explicit legacy regression entry only; not called by launcher/gate startup.
        if (NativeTactileEngine.getWasmTelemetry().activeVersion >= BUNDLED_RULES_VERSION) return true
        return runCatching {
            val vnm1 = context.assets.open(WASM_VNM1_ASSET).use { it.readBytes() }
            val pkHex = context.assets.open(WASM_PUB_ASSET).bufferedReader().use { it.readText() }
            val pkBytes = parseHexKey(pkHex) ?: return false
            NativeTactileEngine.hotSwapWasmSafe(vnm1, pkBytes) == 0
        }.getOrDefault(false)
    }

}
