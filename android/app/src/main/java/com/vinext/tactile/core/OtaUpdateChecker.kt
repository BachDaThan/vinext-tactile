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
 * GitHub Releases OTA checker + optional SLH-DSA-SHAKE-128f (VNVC 48B header)
 * post-quantum certificate verifier. Runs strictly off the main/touch hot path.
 */
object OtaUpdateChecker {

    const val RELEASES_API = "https://api.github.com/repos/BachDaThan/vinext-tactile/releases/latest"
    const val CORE_APK_ASSET = "ViNext-Tactile-Core-release.apk"
    const val PLUGIN_APK_ASSET = "ViNext-Tactile-GuardPlugin-release.apk"
    const val CORE_CERT_ASSET = "ViNext-Tactile-Core-release.apk.vnvc"
    const val PLUGIN_CERT_ASSET = "ViNext-Tactile-GuardPlugin-release.apk.vnvc"

    data class OtaInfo(
        val tagName: String,
        val releaseUrl: String,
        val coreApkUrl: String?,
        val pluginApkUrl: String?,
        val coreCertUrl: String?,
        val pluginCertUrl: String?,
        val pqVerifiedNote: String,
    )

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun checkLatest(callback: (Result<OtaInfo>) -> Unit) {
        executor.execute {
            val result = runCatching {
                val conn = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6000
                    readTimeout = 6000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "ViNext-Tactile/${BuildConfig.VERSION_NAME}")
                }
                val body = conn.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(4096)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                    out.toString("UTF-8")
                }
                val json = JSONObject(body)
                val tag = json.optString("tag_name", "latest")
                val htmlUrl = json.optString("html_url", "https://github.com/BachDaThan/vinext-tactile/releases/latest")
                var coreApk: String? = null
                var pluginApk: String? = null
                var coreCert: String? = null
                var pluginCert: String? = null
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val name = a.optString("name")
                        val url = a.optString("browser_download_url")
                        when (name) {
                            CORE_APK_ASSET -> coreApk = url
                            PLUGIN_APK_ASSET -> pluginApk = url
                            CORE_CERT_ASSET -> coreCert = url
                            PLUGIN_CERT_ASSET -> pluginCert = url
                        }
                    }
                }
                val note = if (coreCert != null || pluginCert != null) {
                    "Có chứng thư hậu lượng tử VNVC SLH-DSA-SHAKE-128f"
                } else {
                    "Chưa đính kèm chứng thư .vnvc trên bản phát hành này"
                }
                OtaInfo(tag, htmlUrl, coreApk, pluginApk, coreCert, pluginCert, note)
            }
            mainHandler.post { callback(result) }
        }
    }

    /** Fail-closed verification wrapper around native FIPS 205 SLH-DSA-SHAKE-128f VNVC check. */
    fun verifyVnvcBytes(payload: ByteArray, certBytes: ByteArray, pkBytes: ByteArray): Boolean {
        if (pkBytes.size != 32 || certBytes.size < 48 + 17088) return false
        return NativeTactileEngine.verifyVnvcCertSafe(payload, certBytes, pkBytes)
    }

    fun getReleasePageUrl(@Suppress("UNUSED_PARAMETER") context: Context): String =
        "https://github.com/BachDaThan/vinext-tactile/releases/latest"
}
