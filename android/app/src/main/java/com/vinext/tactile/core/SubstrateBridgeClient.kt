package com.vinext.tactile.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * Signature-level IPC client communicating with optional Guard Plugin APK
 * (com.vinext.tactile.plugin). Both APKs must share the exact same PKCS12 release
 * signature under android:protectionLevel="signature" (SUBSTRATE_BRIDGE).
 */
object SubstrateBridgeClient {

    const val PLUGIN_PACKAGE = "com.vinext.tactile.plugin"
    const val ACTION_SAFE_NULL_FLUSH = "com.vinext.tactile.action.SAFE_NULL_FLUSH"
    const val ACTION_EMERGENCY_CHORD = "com.vinext.tactile.action.EMERGENCY_CHORD"
    const val PERMISSION_BRIDGE = "com.vinext.tactile.permission.SUBSTRATE_BRIDGE"
    const val EXTRA_WIDTH = "screen_width"
    const val EXTRA_HEIGHT = "screen_height"
    const val PLUGIN_DOWNLOAD_URL =
        "https://github.com/BachDaThan/vinext-tactile/releases/latest/download/ViNext-Tactile-GuardPlugin-release.apk"

    fun isPluginInstalled(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    PLUGIN_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(PLUGIN_PACKAGE, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    /** Verify Core and Guard Plugin share the same signing certificate. */
    fun hasMatchingSignature(context: Context): Boolean {
        if (!isPluginInstalled(context)) return false
        return try {
            context.packageManager.checkSignatures(context.packageName, PLUGIN_PACKAGE) ==
                PackageManager.SIGNATURE_MATCH
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Send signature-verified Safe-Null Kernel InputDispatcher Flush request
     * to the Guard Plugin (geometric blind spot: w-1, h/2, 0px, 1ms).
     */
    fun sendSafeNullFlush(context: Context, screenWidth: Int, screenHeight: Int): Boolean {
        if (!hasMatchingSignature(context)) return false
        val intent = Intent(ACTION_SAFE_NULL_FLUSH).apply {
            setPackage(PLUGIN_PACKAGE)
            putExtra(EXTRA_WIDTH, screenWidth)
            putExtra(EXTRA_HEIGHT, screenHeight)
        }
        return runCatching {
            context.sendBroadcast(intent, PERMISSION_BRIDGE)
            true
        }.getOrDefault(false)
    }
}
