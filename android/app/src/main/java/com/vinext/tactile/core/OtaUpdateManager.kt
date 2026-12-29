package com.vinext.tactile.core

import android.content.Context
import com.vinext.tactile.BuildConfig
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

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

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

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

    /** Download remote tactile_rules.wasm.vnm1 from GitHub Releases and hot-swap atomically. */
    fun checkAndHotSwapRemote(context: Context, callback: (HotSwapResult) -> Unit) {
        executor.execute {
            val res = runCatching {
                val apiConn = (URL(OtaUpdateChecker.RELEASES_API).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6000
                    readTimeout = 6000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "ViNext-Tactile/${BuildConfig.VERSION_NAME}")
                }
                val jsonText = apiConn.inputStream.use { readAllBytes(it).toString(Charsets.UTF_8) }
                val assets = JSONObject(jsonText).optJSONArray("assets")
                var vnm1Url: String? = null
                var pubUrl: String? = null
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        when (a.optString("name")) {
                            WASM_VNM1_ASSET -> vnm1Url = a.optString("browser_download_url")
                            WASM_PUB_ASSET -> pubUrl = a.optString("browser_download_url")
                        }
                    }
                }
                if (vnm1Url == null) {
                    return@runCatching HotSwapResult(
                        false, "GitHub", "Bản phát hành chưa có $WASM_VNM1_ASSET",
                        NativeTactileEngine.getWasmTelemetry().activeVersion,
                        NativeTactileEngine.getWasmTelemetry().hashPrefixHex,
                    )
                }
                val vnm1Bytes = downloadBytes(vnm1Url)
                val pkHex = if (pubUrl != null) {
                    downloadBytes(pubUrl).toString(Charsets.UTF_8)
                } else {
                    context.assets.open(WASM_PUB_ASSET).bufferedReader().use { it.readText() }
                }
                val pkBytes = parseHexKey(pkHex) ?: error("Invalid SLH-DSA public key")
                val rc = NativeTactileEngine.hotSwapWasmSafe(vnm1Bytes, pkBytes)
                val wt = NativeTactileEngine.getWasmTelemetry()
                if (rc == 0) {
                    HotSwapResult(
                        true, "GitHub PQ-Verified",
                        "Đã nạp nóng thành công v${wt.activeVersion} (${vnm1Bytes.size} B, hash ${wt.hashPrefixHex.take(8)})",
                        wt.activeVersion, wt.hashPrefixHex,
                    )
                } else {
                    HotSwapResult(
                        false, "Rejected (fail-closed)",
                        "Từ chối nạp nóng (mã lỗi $rc — giữ nguyên quy tắc cũ an toàn)",
                        wt.activeVersion, wt.hashPrefixHex,
                    )
                }
            }.getOrElse { err ->
                val wt = NativeTactileEngine.getWasmTelemetry()
                HotSwapResult(
                    false, "Offline",
                    "Không tải được bản cập nhật nóng (${err.message ?: "lỗi mạng"}) — đang chạy bản nội bộ v${wt.activeVersion}",
                    wt.activeVersion, wt.hashPrefixHex,
                )
            }
            mainHandler.post { callback(res) }
        }
    }

    private fun downloadBytes(url: String): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 6000
            readTimeout = 8000
            setRequestProperty("User-Agent", "ViNext-Tactile/${BuildConfig.VERSION_NAME}")
        }
        return conn.inputStream.use { readAllBytes(it) }
    }

    private fun readAllBytes(input: java.io.InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
