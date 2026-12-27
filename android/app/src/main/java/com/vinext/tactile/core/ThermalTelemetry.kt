package com.vinext.tactile.core

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

data class ThermalReading(
    val tempC: Float,
    val currentMa: Float,
    val charging: Boolean,
)

object ThermalTelemetry {

    fun read(context: Context): ThermalReading {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val rawTemp = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || plugged != 0

        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val rawCurrentUa = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
        // Some OEMs return mA instead of uA; normalize safely.
        val currentMa = if (kotlin.math.abs(rawCurrentUa) > 15000) rawCurrentUa / 1000f else rawCurrentUa.toFloat()

        return ThermalReading(
            tempC = (rawTemp / 10f).coerceIn(-10f, 75f),
            currentMa = currentMa.coerceIn(-15000f, 15000f),
            charging = charging,
        )
    }
}
