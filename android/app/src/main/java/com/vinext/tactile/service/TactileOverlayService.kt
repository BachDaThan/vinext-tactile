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
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.vinext.tactile.BuildConfig
import com.vinext.tactile.R
import com.vinext.tactile.ViNextTactileApp
import com.vinext.tactile.core.AfkGuardController
import com.vinext.tactile.core.ContextModeSwitcher
import com.vinext.tactile.core.ForegroundGameMonitor
import com.vinext.tactile.core.HardwareProfiler
import com.vinext.tactile.core.NativeTactileEngine
import com.vinext.tactile.core.TactileConfig
import com.vinext.tactile.core.SubstrateBridgeClient
import com.vinext.tactile.core.ThermalTelemetry
import com.vinext.tactile.core.ThermalHeadroomReader
import com.vinext.tactile.core.ThermalProtectionController
import com.vinext.tactile.core.ThermalProtectionState
import com.vinext.tactile.core.ThermalWarningNotifier
import com.vinext.tactile.core.NotificationPermissionGate
import com.vinext.tactile.core.OtaUpdateManager
import com.vinext.tactile.core.OverlayWindowPolicy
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
    private var runtimeStarted = false
    private var receiverRegistered = false
    private var screenOn = true
    private var currentAfkActive = false
    private var activeMode = ContextModeSwitcher.Mode.DAILY_READING
    private val protection = ThermalProtectionController()
    private lateinit var headroomReader: ThermalHeadroomReader
    private var autoEcoActive = false
    private var profiledPoints = -1
    private var polls = 0L
    private var autoSafeNullRequests = 0L
    private var batteryHeatWarnings = 0L

    private val autoDimRunnable = Runnable {
        floatingBtn?.animate()?.alpha(0.28f)?.setDuration(300L)?.start()
    }

    private val thermalPollRunnable = object : Runnable {
        override fun run() {
            val ctx = this@TactileOverlayService
            val cfg = (application as ViNextTactileApp).config
            if (!runtimeStarted || !cfg.masterEnabled) { stopSelf(); return }
            val reading = ThermalTelemetry.read(ctx)
            val nowMs = SystemClock.elapsedRealtime()
            val nowUs = SystemClock.elapsedRealtimeNanos() / 1000L
            val headroom = if (screenOn) headroomReader.read(nowMs) else Float.NaN
            val fgPkg = if (screenOn) ForegroundGameMonitor.getForegroundPackage(ctx) else null
            val policy = ContextModeSwitcher.resolve(
                screenOn, fgPkg, cfg.autoActivatePackages, cfg.featuresMask, ctx,
            )
            val isRanked = policy.mode == ContextModeSwitcher.Mode.RANKED_GAME
            activeMode = policy.mode
            val profile = HardwareProfiler.scan(ctx, cfg.detectedMaxPointers)
            if (profiledPoints != profile.maxPointers) {
                profiledPoints = profile.maxPointers
                NativeTactileEngine.initSafe(
                    profile.profileCode, profile.widthPx.toFloat(), profile.heightPx.toFloat(),
                    profile.refreshHz, profile.statusBarPx, profile.navBarPx,
                    profile.maxPointers, profile.estimatedFifoBytes,
                )
            }
            // Configure the initial DAILY_READING policy too, and apply live settings
            // without waiting for a foreground-package transition.
            NativeTactileEngine.configureSafe(
                enabled = cfg.masterEnabled && !policy.zeroCpuHibernate,
                featuresMask = policy.featuresMask,
                deadBandPx = profile.recommendedDeadBandPx,
                predictionMs = profile.recommendedPredictionMs,
                palmMajorPx = profile.recommendedPalmMajorPx,
                maxTapRateCps = 15f,
            )
            NativeTactileEngine.setScreenOnSafe(screenOn)
            val state = protection.update(reading, headroom, profile.maxPointers, isRanked, screenOn, nowMs)
            if (screenOn || reading.charging) {
                NativeTactileEngine.updateThermalSafe(nowUs, reading.tempC, reading.currentMa, reading.charging, headroom)
            }
            val snap = NativeTactileEngine.getTelemetrySnapshot()
            val nativeHeat = snap.heatHystEngaged || snap.predictiveActive
            if (screenOn && cfg.masterEnabled &&
                (policy.featuresMask and NativeTactileEngine.FEAT_HEAT_HYST) != 0 &&
                (state.requestSafeNull || nativeHeat)
            ) {
                if (ZeroShizukuFlushCoordinator.executeAutoSafeNullInGame(
                        context = ctx, nowMs = nowMs, isRankedGame = isRanked,
                    )) autoSafeNullRequests++
            }
            if (cfg.masterEnabled && state.warnBatteryHeat) {
                ThermalWarningNotifier.show(ctx, state.agingFactor)
                batteryHeatWarnings++
            }
            if (autoEcoActive != state.autoEco) {
                autoEcoActive = state.autoEco
            }
            // Reconcile revocation/live AFK toggles even without an Activity callback.
            syncOverlayViews()
            polls++
            val interval = if (screenOn && nativeHeat) 2_500L else state.pollIntervalMs
            status = ProtectionStatus(true, polls, profile.maxPointers, reading.tempC,
                state.copy(pollIntervalMs = interval), autoSafeNullRequests, batteryHeatWarnings)
            updateNotification(when {
                !screenOn -> getString(R.string.notif_zero_drain)
                autoEcoActive -> getString(R.string.notif_auto_eco)
                else -> getString(R.string.notif_running_text)
            })
            handler.postDelayed(this, interval)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    NativeTactileEngine.setScreenOnSafe(false)
                    afkController?.stop()
                    syncOverlayViews()
                    scheduleThermalPoll()
                    updateNotification(getString(R.string.notif_zero_drain))
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOn = true
                    NativeTactileEngine.setScreenOnSafe(true)
                    val cfg = (application as ViNextTactileApp).config
                    if (screenOn && cfg.isFeatureEnabled(NativeTactileEngine.FEAT_AFK_GUARD)) {
                        afkController?.start()
                    }
                    syncOverlayViews()
                    scheduleThermalPoll()
                    updateNotification(getString(R.string.notif_running_text))
                }
                ACTION_SAFETY_CHANGED -> { syncOverlayViews(); scheduleThermalPoll() }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val app = application as ViNextTactileApp
        if (!app.config.masterEnabled) { stopSelf(); return }
        app.initializeTactile()
        createNotificationChannel()
        try { startForegroundSafe(getString(R.string.notif_running_text)) }
        catch (_: SecurityException) { stopSelf(); return }
        catch (_: IllegalStateException) { stopSelf(); return }
        runtimeStarted = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val power = getSystemService(Context.POWER_SERVICE) as? PowerManager
        screenOn = power?.isInteractive ?: true
        headroomReader = ThermalHeadroomReader(power)
        OtaUpdateManager.loadBundledRules(this)
        status = ProtectionStatus(running = true)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(ACTION_SAFETY_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(screenReceiver, filter, SubstrateBridgeClient.PERMISSION_BRIDGE, handler)
        }

        receiverRegistered = true
        afkController = AfkGuardController(
            context = this,
            onAfkChanged = { active ->
                currentAfkActive = active
                updateFloatingKeepScreenOn(active)
            },
            onPickupDischarge = {
                ZeroShizukuFlushCoordinator.execute(this, manualTrigger = false,
                    suppressFlashInGame = activeMode == ContextModeSwitcher.Mode.RANKED_GAME)
            },
        )

        syncOverlayViews()
        scheduleThermalPoll()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!runtimeStarted || !(application as ViNextTactileApp).config.masterEnabled) {
            stopSelf(); return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_DISCHARGE -> {
                ZeroShizukuFlushCoordinator.execute(this, manualTrigger = true,
                    suppressFlashInGame = activeMode == ContextModeSwitcher.Mode.RANKED_GAME)
            }
            ACTION_SYNC -> { syncOverlayViews(); scheduleThermalPoll() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        status = status.copy(running = false)
        handler.removeCallbacksAndMessages(null)
        afkController?.stop()
        removeFloatingButton()
        removeRippleOverlay()
        afkController = null
        if (receiverRegistered) {
            unregisterReceiver(screenReceiver)
            receiverRegistered = false
        }
        if (runtimeStarted) {
            NativeTactileEngine.setScreenOnSafe(false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            runtimeStarted = false
        }
        windowManager = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun scheduleThermalPoll() {
        if (!runtimeStarted) return
        handler.removeCallbacks(thermalPollRunnable)
        handler.post(thermalPollRunnable)
    }

    private fun syncOverlayViews() {
        if (!runtimeStarted) return
        val cfg = (application as ViNextTactileApp).config
        if (screenOn && cfg.masterEnabled && cfg.isFeatureEnabled(NativeTactileEngine.FEAT_AFK_GUARD)) afkController?.start()
        else afkController?.stop()
        if (!Settings.canDrawOverlays(this)) {
            removeFloatingButton()
            removeRippleOverlay()
            return
        }
        if (screenOn && cfg.floatingDischargeEnabled && cfg.masterEnabled) {
            showFloatingButton()
        } else {
            removeFloatingButton()
        }
        if (screenOn && !autoEcoActive && cfg.rippleEnabled && cfg.masterEnabled) {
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
                    try { windowManager?.updateViewLayout(v, lp) }
                    catch (_: RuntimeException) { removeFloatingButton() }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        v.performClick()
                        ZeroShizukuFlushCoordinator.execute(this, manualTrigger = true,
                    suppressFlashInGame = activeMode == ContextModeSwitcher.Mode.RANKED_GAME)
                    }
                    // Auto-dim after 3 seconds so it never blocks the mini-map
                    handler.postDelayed(autoDimRunnable, 3000L)
                    true
                }
                else -> false
            }
        }

        try { windowManager?.addView(view, lp) }
        catch (_: RuntimeException) { return }
        floatingParams = lp
        floatingBtn = view
        updateFloatingKeepScreenOn(currentAfkActive)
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
        } catch (_: RuntimeException) {
            removeFloatingButton()
        }
    }

    private fun removeFloatingButton() {
        handler.removeCallbacks(autoDimRunnable)
        floatingBtn?.animate()?.cancel()
        floatingBtn?.let {
            try {
                windowManager?.removeView(it)
            } catch (_: RuntimeException) {
                // Already removed
            }
        }
        floatingBtn = null
        floatingParams = null
    }

    private fun showRippleOverlay() {
        if (windowManager == null) return
        val alpha = OverlayWindowPolicy.passThroughAlpha(this)
        if (alpha <= 0f) { removeRippleOverlay(); return }
        rippleOverlay?.let { view ->
            val lp = view.layoutParams as? WindowManager.LayoutParams
            if (lp != null && lp.alpha != alpha) {
                lp.alpha = alpha
                try { windowManager?.updateViewLayout(view, lp) }
                catch (_: RuntimeException) { removeRippleOverlay() }
            }
            return
        }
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
            // Reserve opacity for one simultaneous visual pulse. Window alpha,
            // not Canvas/View alpha, participates in the combined per-UID policy.
            this.alpha = alpha
            y = profile.statusBarPx.toInt()
        }
        try { windowManager?.addView(view, lp) }
        catch (_: RuntimeException) { view.setRenderingEnabled(false); return }
        rippleOverlay = view
    }

    private fun removeRippleOverlay() {
        rippleOverlay?.let {
            it.setRenderingEnabled(false)
            try {
                windowManager?.removeView(it)
            } catch (_: RuntimeException) {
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
            .setContentTitle(getString(R.string.notif_running_title, BuildConfig.VERSION_NAME))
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
        if (!NotificationPermissionGate.canPost(this)) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        try { nm.notify(NOTIF_ID, buildNotification(text)) } catch (_: SecurityException) { /* Revoked mid-poll. */ }
    }

    data class ProtectionStatus(
        val running: Boolean = false,
        val thermalPolls: Long = 0L,
        val maxPointers: Int = 0,
        val batteryTempC: Float = Float.NaN,
        val protection: ThermalProtectionState? = null,
        val autoSafeNullRequests: Long = 0L,
        val batteryHeatWarnings: Long = 0L,
    )

    companion object {
        @Volatile
        var status = ProtectionStatus()
            private set

        const val CHANNEL_ID = "vinext_tactile_shield"
        const val NOTIF_ID = 1001
        const val ACTION_START = "com.vinext.tactile.action.START"
        const val ACTION_STOP = "com.vinext.tactile.action.STOP"
        const val ACTION_SYNC = "com.vinext.tactile.action.SYNC"
        const val ACTION_DISCHARGE = "com.vinext.tactile.action.DISCHARGE"
        const val ACTION_SAFETY_CHANGED = "com.vinext.tactile.action.SAFETY_CHANGED"

        fun start(context: Context, action: String = ACTION_START): Boolean {
            if (action == ACTION_STOP) {
                return context.stopService(Intent(context, TactileOverlayService::class.java))
            }
            if (!TactileConfig(context.applicationContext).masterEnabled) return false
            val intent = Intent(context, TactileOverlayService::class.java).setAction(action)
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                else context.startService(intent)
                true
            } catch (_: SecurityException) { false }
            catch (_: IllegalStateException) { false } // OS background-start restriction, not a retry/poller.
        }
    }
}
