package com.vinext.tactile.gate

import android.content.Context
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.util.Locale
import java.util.TimeZone

data class DeviceGateState(
    val network: Network?,
    val vpn: Boolean,
    val timeZoneOk: Boolean,
    val timeZoneDescription: String,
    val locationOff: Boolean?,
) {
    fun facts(ip: IpEvidence?) = GateFacts(vpn, timeZoneOk, locationOff, ip)
}

object GateEnvironment {
    fun read(context: Context): DeviceGateState {
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val network = runCatching { connectivity?.activeNetwork }.getOrNull()
        val vpn = runCatching { network != null && connectivity?.getNetworkCapabilities(network)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }.getOrDefault(false)
        val zone = TimeZone.getDefault()
        val now = System.currentTimeMillis()
        val locationOff = runCatching {
            val location = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val gpsEnabled = location.isProviderEnabled(LocationManager.GPS_PROVIDER)
            val networkEnabled = location.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            !gpsEnabled && !networkEnabled
        }.getOrNull()
        val minutes = zone.getOffset(now) / 60_000
        val offset = String.format(Locale.ROOT, "UTC%s%02d:%02d", if (minutes >= 0) "+" else "−",
            kotlin.math.abs(minutes) / 60, kotlin.math.abs(minutes) % 60)
        return DeviceGateState(network, vpn, GatePolicy.timeZoneAllowed(zone, now), "${zone.id} ($offset)", locationOff)
    }
}
