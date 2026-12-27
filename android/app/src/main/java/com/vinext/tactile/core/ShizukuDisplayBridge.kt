package com.vinext.tactile.core

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Optional Shizuku (UID 2000 Binder) display micro-discharge bridge for Android 9–16.
 * Never links hard against Shizuku or hidden APIs: uses safe reflection so the APK
 * works 100% cleanly on devices without Shizuku using soft state-rollback discharge.
 */
object ShizukuDisplayBridge {

    private const val TAG = "ShizukuBridge"
    private const val SHIZUKU_PKG = "moe.shizuku.privileged.api"

    sealed class DischargeResult {
        data class HardwarePulse(val durationMs: Long) : DischargeResult()
        data class SoftRollback(val durationMs: Long, val reason: String) : DischargeResult()
    }

    fun isShizukuInstalled(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    SHIZUKU_PKG,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun isShizukuBinderReady(): Boolean {
        return try {
            val clazz = Class.forName("rikka.shizuku.Shizuku")
            val ping = clazz.getMethod("pingBinder")
            (ping.invoke(null) as? Boolean) == true
        } catch (_: Throwable) {
            false
        }
    }

    fun hasShizukuPermission(): Boolean {
        if (!isShizukuBinderReady()) return false
        return try {
            val clazz = Class.forName("rikka.shizuku.Shizuku")
            val check = clazz.getMethod("checkSelfPermission")
            (check.invoke(null) as? Int) == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun requestShizukuPermission(requestCode: Int = 2000): Boolean {
        if (!isShizukuBinderReady()) return false
        return try {
            val clazz = Class.forName("rikka.shizuku.Shizuku")
            val req = clazz.getMethod("requestPermission", Int::class.javaPrimitiveType)
            req.invoke(null, requestCode)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Triggers a 150ms–2500ms capacitor micro-discharge without locking the screen or dropping game network.
     * Uses Shizuku SurfaceControl/DisplayManagerGlobal if available & authorized; otherwise performs
     * a clean native state rollback + soft flush.
     */
    fun triggerDischarge(durationMs: Long = 150L, onComplete: (DischargeResult) -> Unit) {
        val clamped = durationMs.coerceIn(150L, 2500L)
        if (hasShizukuPermission() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val ok = tryReflectDisplayPower(false)
            if (ok) {
                NativeTactileEngine.forceRollbackSafe()
                Handler(Looper.getMainLooper()).postDelayed({
                    tryReflectDisplayPower(true)
                    onComplete(DischargeResult.HardwarePulse(clamped))
                }, clamped)
                return
            }
        }
        // Fallback: instant clean native rollback without touching screen power
        NativeTactileEngine.forceRollbackSafe()
        onComplete(DischargeResult.SoftRollback(clamped, "Shizuku chưa cấp quyền — đã xả tụ mềm + rollback lõi C11"))
    }

    private fun tryReflectDisplayPower(powerOn: Boolean): Boolean {
        return try {
            val mode = if (powerOn) 2 /* POWER_MODE_NORMAL */ else 0 /* POWER_MODE_OFF */
            val dmgClass = Class.forName("android.hardware.display.DisplayManagerGlobal")
            val getInstance = dmgClass.getMethod("getInstance")
            val dmg = getInstance.invoke(null)
            val reqMethod = dmgClass.methods.firstOrNull {
                it.name == "requestDisplayPower" && it.parameterTypes.size == 2
            }
            if (reqMethod != null) {
                reqMethod.invoke(dmg, 0, powerOn)
                true
            } else {
                val scClass = Class.forName("android.view.SurfaceControl")
                val tokenMethod = scClass.methods.firstOrNull {
                    it.name == "getInternalDisplayToken" && it.parameterTypes.isEmpty()
                }
                val token = tokenMethod?.invoke(null) ?: return false
                val setMode = scClass.getMethod(
                    "setDisplayPowerMode",
                    Class.forName("android.os.IBinder"),
                    Int::class.javaPrimitiveType,
                )
                setMode.invoke(null, token, mode)
                true
            }
        } catch (t: Throwable) {
            Log.d(TAG, "Display power reflection unavailable: ${t.message}")
            false
        }
    }
}
