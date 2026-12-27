package com.vinext.tactile.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.vinext.tactile.R
import com.vinext.tactile.ViNextTactileApp
import com.vinext.tactile.core.AfkGuardController
import com.vinext.tactile.core.ContextModeSwitcher
import com.vinext.tactile.core.ForegroundGameMonitor
import com.vinext.tactile.core.HardwareProfiler
import com.vinext.tactile.core.NativeTactileEngine
import com.vinext.tactile.core.ThermalTelemetry
import com.vinext.tactile.core.ZeroShizukuFlushCoordinator
import com.vinext.tactile.ui.MainActivity
import com.vinext.tactile.ui.TouchRippleOverlayView

class TactileOverlayService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var floatingBtn: View? = null
    private var floatingParams: WindowManager.LayoutParams? = null
    private var rippleOverlay: TouchRippleOverlayView? = null
    private var afkController: AfkGuardController? = null
    private var screenOn = true
    private var currentAfkActive = false
    private var activeMode = ContextModeSwitcher.Mode.DAILY_READING

    private val autoDimRunnable = Runnable {
        floatingBtn?.animate()?.alpha(0.28f)?.setDuration(300L)?.start()
    }

    private val thermalPollRunnable = object : Runnable {
        override fun run() {
            val ctx = this@TactileOverlayService
            val cfg = (application as ViNextTactileApp).config
            val reading = ThermalTelemetry.read(ctx)
            val nowUs = SystemClock.elapsedRealtimeNanos() / 1000L
            val fgPkg = if (screenOn) ForegroundGameMonitor.getForegroundPackage(ctx) else null
            val policy = ContextModeSwitcher.resolve(
                screenOn = screenOn,
                foregroundPackage = fgPkg,
                allowlist = cfg.autoActivatePackages,
                userFeaturesMask = cfg.featuresMask,
                context = ctx,
            )
            val isRanked = policy.mode == ContextModeSwitcher.Mode.RANKED_GAME
            if (policy.mode != activeMode) {
                activeMode = policy.mode
                val profile = HardwareProfiler.scan(ctx, cfg.detectedMaxPointers)
                val tightDeadBand = if (isRanked && reading.tempC >= 37.0f) {
                    profile.recommendedDeadBandPx * 1.25f
                } else {
                    profile.recommendedDeadBandPx
                }
                NativeTactileEngine.configureSafe(
                    enabled = cfg.masterEnabled && !policy.zeroCpuHibernate,
                    featuresMask = policy.featuresMask,
                    deadBandPx = tightDeadBand,
                    predictionMs = profile.recommendedPredictionMs,
                    palmMajorPx = profile.recommendedPalmMajorPx,
                    maxTapRateCps = 15f,
                )
            }

            // In SCREEN_OFF zero-drain mode, skip non-charging thermal polling to save battery
            if (screenOn || reading.charging) {
                NativeTactileEngine.updateThermalSafe(
                    nowUs,
                    reading.tempC,
                    reading.currentMa,
                    reading.charging,
                )
                val snap = NativeTactileEngine.getTelemetrySnapshot()
                // Early tightening & Auto Safe-Null Flush (18s cooldown, NO 33ms flash in RANKED_GAME!)
                if (screenOn && cfg.masterEnabled && (snap.heatHystEngaged || reading.tempC >= 38.5f)) {
                    ZeroShizukuFlushCoordinator.executeAutoSafeNullInGame(
                        context = ctx,
                        nowMs = SystemClock.uptimeMillis(),
                        isRankedGame = isRanked,
                    )
                }
            }
            handler.postDelayed(this, if (screenOn) 2500L else 15_000L)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    NativeTactileEngine.setScreenOnSafe(false)
                    afkController?.stop()
                    updateNotification(getString(R.string.notif_zero_drain))
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOn = true
                    NativeTactileEngine.setScreenOnSafe(true)
                    val cfg = (application as ViNextTactileApp).config
                    if (cfg.isFeatureEnabled(NativeTactileEngine.FEAT_AFK_GUARD)) {
                        afkController?.start()
                    }
                    updateNotification(getString(R.string.notif_running_text))
                }
                ACTION_SAFETY_CHANGED -> syncOverlayViews()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        createNotificationChannel()
        startForegroundSafe(getString(R.string.notif_running_text))

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(ACTION_SAFETY_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(screenReceiver, filter)
        }

        afkController = AfkGuardController(
            context = this,
            onAfkChanged = { active ->
                currentAfkActive = active
                updateFloatingKeepScreenOn(active)
            },
            onPickupDischarge = {
                ZeroShizukuFlushCoordinator.execute(this, manualTrigger = false)
            },
        )

        val cfg = (application as ViNextTactileApp).config
        if (cfg.isFeatureEnabled(NativeTactileEngine.FEAT_AFK_GUARD)) {
            afkController?.start()
        }

        syncOverlayViews()
        handler.post(thermalPollRunnable)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_DISCHARGE -> {
                ZeroShizukuFlushCoordinator.execute(this, manualTrigger = true)
            }
            ACTION_SYNC -> syncOverlayViews()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        afkController?.stop()
        removeFloatingButton()
        removeRippleOverlay()
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: IllegalArgumentException) {
            // Receiver not registered
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun syncOverlayViews() {
        val cfg = (application as ViNextTactileApp).config
        if (!Settings.canDrawOverlays(this)) {
            removeFloatingButton()
            removeRippleOverlay()
            return
        }
        if (cfg.floatingDischargeEnabled && cfg.masterEnabled) {
            showFloatingButton()
        } else {
            removeFloatingButton()
        }
        if (cfg.rippleEnabled && cfg.masterEnabled) {
            showRippleOverlay()
        } else {
            removeRippleOverlay()
        }
    }

    private fun showFloatingButton() {
        if (floatingBtn != null || windowManager == null) return
        val profile = HardwareProfiler.scan(this)
        val view = LayoutInflater.from(this).inflate(R.layout.view_floating_discharge, null)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 24
            // Keep strictly clear of inviolable top status bar & bottom nav bar zones
            y = (profile.statusBarPx + 180f).toInt().coerceAtLeast(160)
        }

        var initialX = 0
        var initialY = 0
        var downRawX = 0f
        var downRawY = 0f
        var moved = false

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    handler.removeCallbacks(autoDimRunnable)
                    v.alpha = 0.96f
                    initialX = lp.x
                    initialY = lp.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (downRawX - event.rawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (kotlin.math.abs(dx) > 10 || kotlin.math.abs(dy) > 10) moved = true
                    val minY = (profile.statusBarPx + 16f).toInt()
                    val maxY = (profile.heightPx - profile.navBarPx - 140f).toInt().coerceAtLeast(minY + 100)
                    lp.x = (initialX + dx).coerceIn(8, profile.widthPx - 120)
                    lp.y = (initialY + dy).coerceIn(minY, maxY)
                    windowManager?.updateViewLayout(v, lp)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        v.performClick()
                        ZeroShizukuFlushCoordinator.execute(this, manualTrigger = true)
                    }
                    // Auto-dim after 3 seconds so it never blocks the mini-map
                    handler.postDelayed(autoDimRunnable, 3000L)
                    true
                }
                else -> false
            }
        }

        floatingParams = lp
        floatingBtn = view
        windowManager?.addView(view, lp)
        handler.postDelayed(autoDimRunnable, 3000L)
    }

    private fun updateFloatingKeepScreenOn(keepOn: Boolean) {
        val btn = floatingBtn ?: return
        val lp = floatingParams ?: return
        if (keepOn) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        } else {
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        }
        try {
            windowManager?.updateViewLayout(btn, lp)
        } catch (_: IllegalArgumentException) {
            // Detached view
        }
    }

    private fun removeFloatingButton() {
        handler.removeCallbacks(autoDimRunnable)
        floatingBtn?.let {
            try {
                windowManager?.removeView(it)
            } catch (_: IllegalArgumentException) {
                // Already removed
            }
        }
        floatingBtn = null
        floatingParams = null
    }

    private fun showRippleOverlay() {
        if (rippleOverlay != null || windowManager == null) return
        val profile = HardwareProfiler.scan(this)
        val view = TouchRippleOverlayView(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val overlayHeight = (profile.heightPx - profile.statusBarPx - profile.navBarPx).toInt().coerceAtLeast(400)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayHeight,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            y = profile.statusBarPx.toInt()
        }
        rippleOverlay = view
        windowManager?.addView(view, lp)
    }

    private fun removeRippleOverlay() {
        rippleOverlay?.let {
            try {
                windowManager?.removeView(it)
            } catch (_: IllegalArgumentException) {
                // Already removed
            }
        }
        rippleOverlay = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            )
            (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                ?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_discharge)
            .setContentTitle(getString(R.string.notif_running_title))
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun startForegroundSafe(text: String) {
        val notif = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    companion object {
        const val CHANNEL_ID = "vinext_tactile_shield"
        const val NOTIF_ID = 1001
        const val ACTION_START = "com.vinext.tactile.action.START"
        const val ACTION_STOP = "com.vinext.tactile.action.STOP"
        const val ACTION_SYNC = "com.vinext.tactile.action.SYNC"
        const val ACTION_DISCHARGE = "com.vinext.tactile.action.DISCHARGE"
        const val ACTION_SAFETY_CHANGED = "com.vinext.tactile.action.SAFETY_CHANGED"

        fun start(context: Context, action: String = ACTION_START) {
            val intent = Intent(context, TactileOverlayService::class.java).setAction(action)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
