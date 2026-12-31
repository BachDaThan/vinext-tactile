package com.vinext.tactile.core

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.vinext.tactile.R
import com.vinext.tactile.ui.MainActivity

object NotificationPermissionGate {
    fun canPost(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED) && NotificationManagerCompat.from(context).areNotificationsEnabled()
}

/** One explicit gentle pulse. The notification itself is silent, so the OS
 * cannot add a second vibration. Call only after BatteryThermalWarningGate. */
object ThermalWarningNotifier {
    const val CHANNEL_ID = "vinext_battery_heat"
    const val NOTIFICATION_ID = 1002
    const val PULSE_MS = 35L
    const val PULSE_AMPLITUDE = 50

    data class Delivery(val vibrationRequested: Boolean, val notificationPosted: Boolean)

    fun show(context: Context, agingFactor: Float): Delivery {
        val vibrated = try {
            val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (vibrator?.hasVibrator() == true) {
                vibrator.vibrate(VibrationEffect.createOneShot(PULSE_MS, PULSE_AMPLITUDE))
                true
            } else false
        } catch (_: RuntimeException) { false }
        if (!NotificationPermissionGate.canPost(context)) return Delivery(vibrated, false)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return Delivery(vibrated, false)
        return try {
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL_ID, context.getString(R.string.battery_heat_channel), NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { enableVibration(false); setSound(null, null) })
            val open = PendingIntent.getActivity(
                context, 2, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val text = context.getString(R.string.battery_heat_warning, agingFactor)
            manager.notify(NOTIFICATION_ID, NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_discharge)
                .setContentTitle(context.getString(R.string.battery_heat_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setSilent(true)
                .setAutoCancel(true)
                .build())
            Delivery(vibrated, true)
        } catch (_: RuntimeException) { Delivery(vibrated, false) }
    }
}
