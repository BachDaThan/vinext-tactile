package com.vinext.tactile.core

import android.content.Context
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

/**
 * Hot-Swap Wasm OTA Manager (ViNext Tactile v2.2.0):
 * - Loads bundled verified assets/tactile_rules.wasm.vnm1 at startup.
 * - Fetches latest tactile_rules.wasm.vnm1 + tactile_rules.slhdsa.pub (~17 KB) from GitHub Releases.
 * - Verifies VNM1 + SHA3-256 + SLH-DSA-SHAKE-128f in native C11 and atomically hot-swaps without restart.
 */
object OtaUpdateManager {

    const val BUNDLED_RULES_VERSION = 220
    const val WASM_VNM1_ASSET = "tactile_rules.wasm.vnm1"
    const val WASM_PUB_ASSET = "tactile_rules.slhdsa.pub"

    data class HotSwapResult(
        val success: Boolean,
        val source: String,
        val message: String,
        val activeVersion: Int,
        val hashPrefix: String,
    )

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
        // Reopening Dashboard must not replace a newer hot-swapped module, nor
        // repeatedly verify the same bundled signature on the main thread.
        if (NativeTactileEngine.getWasmTelemetry().activeVersion >= BUNDLED_RULES_VERSION) return true
        return runCatching {
            val vnm1 = context.assets.open(WASM_VNM1_ASSET).use { it.readBytes() }
            val pkHex = context.assets.open(WASM_PUB_ASSET).bufferedReader().use { it.readText() }
            val pkBytes = parseHexKey(pkHex) ?: return false
            NativeTactileEngine.hotSwapWasmSafe(vnm1, pkBytes) == 0
        }.getOrDefault(false)
    }

    /** Existing signed-capsule path, now bounded and owned by the caller's lifecycle. */
    suspend fun checkAndHotSwapRemote(context: Context): HotSwapResult {
        val app = context.applicationContext
        return try {
            val json = JSONObject(ReleaseHttpClient.bytes(OtaUpdateChecker.RELEASES_API, 131_072).toString(Charsets.UTF_8))
            val assets = json.optJSONArray("assets") ?: error("Bản phát hành chưa có assets")
            val urls = mutableMapOf<String, String>()
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name")
                if (name == WASM_VNM1_ASSET || name == WASM_PUB_ASSET) {
                    require(urls.put(name, asset.getString("browser_download_url")) == null) { "Duplicate capsule asset" }
                }
            }
            val address = urls[WASM_VNM1_ASSET] ?: error("Bản phát hành chưa có $WASM_VNM1_ASSET")
            val capsule = ReleaseHttpClient.bytes(address, 65_536)
            val anchor = app.assets.open(WASM_PUB_ASSET).bufferedReader().use { it.readText() }
            val key = parseHexKey(anchor) ?: error("Invalid bundled public key")
            urls[WASM_PUB_ASSET]?.let { remote ->
                val advertised = parseHexKey(ReleaseHttpClient.bytes(remote, 256).toString(Charsets.UTF_8))
                require(advertised != null && advertised.contentEquals(key)) { "Release public key differs from bundled trust anchor" }
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                kotlin.coroutines.coroutineContext.ensureActive()
                val rc = NativeTactileEngine.hotSwapWasmSafe(capsule, key)
                val telemetry = NativeTactileEngine.getWasmTelemetry()
                HotSwapResult(rc == 0, if (rc == 0) "GitHub verified" else "Rejected (fail-closed)",
                    if (rc == 0) "Đã nạp quy tắc v${telemetry.activeVersion} (${capsule.size} B)"
                    else "Từ chối quy tắc (mã $rc); giữ nguyên module đang chạy",
                    telemetry.activeVersion, telemetry.hashPrefixHex)
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            val telemetry = NativeTactileEngine.getWasmTelemetry()
            HotSwapResult(false, "Offline/rejected", "Không tải/xác minh được cập nhật; giữ nguyên module đang chạy",
                telemetry.activeVersion, telemetry.hashPrefixHex)
        }
    }
}
