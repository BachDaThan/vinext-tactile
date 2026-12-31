package com.vinext.tactile.core

import android.content.Context
import org.json.JSONObject
import java.net.URL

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

    suspend fun checkLatest(): OtaInfo = parseRelease(
        ReleaseHttpClient.bytes(RELEASES_API, 131_072).toString(Charsets.UTF_8),
    )

    internal fun parseRelease(body: String): OtaInfo {
        val json = JSONObject(body)
        val assets = json.optJSONArray("assets")
        val urls = mutableMapOf<String, String>()
        if (assets != null) for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            val name = asset.optString("name")
            if (name in setOf(CORE_APK_ASSET, PLUGIN_APK_ASSET, CORE_CERT_ASSET, PLUGIN_CERT_ASSET,
                    OtaUpdateManager.WASM_VNM1_ASSET, OtaUpdateManager.WASM_PUB_ASSET)) {
                val address = asset.getString("browser_download_url")
                require(ReleaseHttpClient.allowed(URL(address))) { "Untrusted release asset URL" }
                require(urls.put(name, address) == null) { "Duplicate release asset" }
            }
        }
        val page = json.getString("html_url")
        require(ReleaseHttpClient.allowed(URL(page))) { "Untrusted release page" }
        val hasCertificates = urls[CORE_CERT_ASSET] != null || urls[PLUGIN_CERT_ASSET] != null
        return OtaInfo(json.getString("tag_name"), page, urls[CORE_APK_ASSET], urls[PLUGIN_APK_ASSET],
            urls[CORE_CERT_ASSET], urls[PLUGIN_CERT_ASSET],
            if (hasCertificates) "Có đính kèm chứng thư VNVC; chưa xác minh payload tải về"
            else "Bản phát hành chưa đính kèm chứng thư .vnvc")
    }

    /** Fail-closed verification wrapper around native FIPS 205 SLH-DSA-SHAKE-128f VNVC check. */
    fun verifyVnvcBytes(payload: ByteArray, certBytes: ByteArray, pkBytes: ByteArray): Boolean {
        if (pkBytes.size != 32 || certBytes.size < 48 + 17088) return false
        return NativeTactileEngine.verifyVnvcCertSafe(payload, certBytes, pkBytes)
    }

    fun getReleasePageUrl(@Suppress("UNUSED_PARAMETER") context: Context): String =
        "https://github.com/BachDaThan/vinext-tactile/releases/latest"
}
