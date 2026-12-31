package com.vinext.tactile.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.vinext.tactile.ViNextTactileApp
import com.vinext.tactile.core.NativeTactileEngine
import com.vinext.tactile.core.SubstrateBridgeClient

/**
 * Receives hardware Volume Up + Volume Down (1.5s) emergency bypass signals
 * strictly from the signature-matched Guard Plugin APK.
 */
class EmergencyChordReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != SubstrateBridgeClient.ACTION_EMERGENCY_CHORD) return
        val app = context.applicationContext as ViNextTactileApp
        if (!app.tactileInitialized || !app.config.masterEnabled) return
        // Latch native emergency bypass via instant 1.5s chord trigger sequence
        NativeTactileEngine.updateVolumeKeysSafe(0L, true, true)
        NativeTactileEngine.updateVolumeKeysSafe(1600L, true, true)
        Toast.makeText(
            context,
            "ViNext Tactile: Đã tắt khẩn cấp qua phím cứng (Vol+ & Vol-)",
            Toast.LENGTH_LONG,
        ).show()
        context.sendBroadcast(
            Intent(TactileOverlayService.ACTION_SAFETY_CHANGED).setPackage(context.packageName),
        )
    }
}
