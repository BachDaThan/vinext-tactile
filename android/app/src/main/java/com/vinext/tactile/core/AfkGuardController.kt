package com.vinext.tactile.core

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock

/**
 * Monitors Accelerometer + Gyroscope + Proximity sensors to detect when the phone
 * is placed flat on a table mid-game (AFK). Keeps CPU/Wi-Fi alive with WakeLock/WifiLock
 * and requests the existing optional flush/rollback path on pickup.
 * Neither sensor detection nor a visual pulse proves an electrical capacitor reset.
 */
class AfkGuardController(
    private val context: Context,
    private val onAfkChanged: (active: Boolean) -> Unit,
    private val onPickupDischarge: () -> Unit,
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private var lastAx = 0f
    private var lastAy = 0f
    private var lastAz = 9.81f
    private var lastGx = 0f
    private var lastGy = 0f
    private var lastGz = 0f
    private var proximityCovered = false
    private var lastAfkState = false
    private var started = false

    fun start() {
        if (started || sensorManager == null) return
        started = true
        try {
            for (type in intArrayOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE, Sensor.TYPE_PROXIMITY)) {
                sensorManager.getDefaultSensor(type)?.let {
                    sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
                }
            }
        } catch (_: RuntimeException) { stop() } // Revoked/unavailable OEM sensor access.
    }

    fun stop() {
        try { if (started) sensorManager?.unregisterListener(this) }
        catch (_: RuntimeException) { /* Still release locks after an OEM/revocation failure. */ }
        started = false
        releaseLocks()
        if (lastAfkState) {
            lastAfkState = false
            onAfkChanged(false)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!started || event.values.isEmpty()) return
        if (event.sensor.type != Sensor.TYPE_PROXIMITY && event.values.size < 3) return
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                lastAx = event.values[0]
                lastAy = event.values[1]
                lastAz = event.values[2]
            }
            Sensor.TYPE_GYROSCOPE -> {
                lastGx = event.values[0]
                lastGy = event.values[1]
                lastGz = event.values[2]
            }
            Sensor.TYPE_PROXIMITY -> {
                val maxRange = event.sensor.maximumRange
                proximityCovered = event.values[0] < maxRange.coerceAtMost(3.5f)
            }
            else -> return
        }

        val nowUs = SystemClock.elapsedRealtimeNanos() / 1000L
        val triggerDischarge = NativeTactileEngine.updateImuSafe(
            nowUs, lastAx, lastAy, lastAz, lastGx, lastGy, lastGz, proximityCovered,
        )
        val snap = NativeTactileEngine.getTelemetrySnapshot()
        if (snap.afkActive != lastAfkState) {
            lastAfkState = snap.afkActive
            if (snap.afkActive) acquireLocks() else releaseLocks()
            onAfkChanged(snap.afkActive)
        }
        if (triggerDischarge) {
            onPickupDischarge()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        try {
            if (wakeLock == null) {
                wakeLock = powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ViNextTactile::AfkGuard")
            }
            wakeLock?.let { if (!it.isHeld) it.acquire(30 * 60 * 1000L) }
            if (wifiLock == null) {
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                else WifiManager.WIFI_MODE_FULL_HIGH_PERF
                wifiLock = wifiManager?.createWifiLock(mode, "ViNextTactile::AfkWifi")
            }
            wifiLock?.let { if (!it.isHeld) it.acquire() }
        } catch (_: RuntimeException) {
            // Do not leak the first lock if the second acquisition is rejected.
            releaseLocks()
        }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: RuntimeException) {
            // Already released
        }
        try {
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (_: RuntimeException) {
            // Already released
        }
    }
}
