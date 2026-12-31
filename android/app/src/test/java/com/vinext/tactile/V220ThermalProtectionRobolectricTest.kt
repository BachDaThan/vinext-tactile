package com.vinext.tactile

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.BatteryManager
import android.os.Build
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.Vibrator
import android.view.MotionEvent
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.vinext.tactile.core.BackgroundDrainGuard
import com.vinext.tactile.core.BatteryThermalWarningGate
import com.vinext.tactile.core.HeatGuardHysteresis
import com.vinext.tactile.core.NativeTactileEngine
import com.vinext.tactile.core.NotificationPermissionGate
import com.vinext.tactile.core.TactileConfig
import com.vinext.tactile.core.ThermalHeadroomReader
import com.vinext.tactile.core.ThermalProtectionController
import com.vinext.tactile.core.ThermalProtectionState
import com.vinext.tactile.core.ThermalReading
import com.vinext.tactile.core.ThermalTelemetry
import com.vinext.tactile.core.ThermalWarningNotifier
import com.vinext.tactile.core.ZeroShizukuFlushCoordinator
import com.vinext.tactile.service.TactileOverlayService
import com.vinext.tactile.ui.TouchRippleOverlayView
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

/** Only the OS HAL is simulated by Robolectric. All readers, guards, service
 * scheduling, Canvas/VSync shutdown and notification/vibration code are real. */
@Implements(PowerManager::class)
class V220ThermalPowerShadow : ShadowPowerManager() {
    @Implementation(minSdk = 30)
    protected fun getThermalHeadroom(forecastSeconds: Int): Float {
        calls++
        horizon = forecastSeconds
        if (throwOnRead) throw UnsupportedOperationException("HAL does not implement ADPF")
        return sample
    }

    companion object {
        var calls = 0
        var horizon = -1
        var sample = Float.NaN
        var throwOnRead = false
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 30, 31, 35], shadows = [V220ThermalPowerShadow::class])
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class V220ThermalProtectionRobolectricTest {
    private lateinit var app: Application
    private var previousWindowVisibility: String? = null

    @Before
    fun setUp() {
        // Use visible window flags, as the upstream WindowManagerGlobal tests
        // do in LEGACY graphics. This does NOT synchronously attach a view:
        // attachment still requires its real ViewRoot traversal on a later frame.
        previousWindowVisibility = System.setProperty("robolectric.areWindowsMarkedVisible", "true")
        // PAUSED Looper alone is insufficient: Robolectric otherwise advances
        // the clock on every posted vsync. A real self-reposting FrameCallback
        // would then prevent idle() from ever returning. Advance frames only
        // through explicit idleFor calls; production VSync stays unchanged.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences(TactileConfig.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        V220ThermalPowerShadow.calls = 0
        V220ThermalPowerShadow.horizon = -1
        V220ThermalPowerShadow.sample = Float.NaN
        V220ThermalPowerShadow.throwOnRead = false
        ZeroShizukuFlushCoordinator.resetAutoCooldownForTest()
    }

    @After
    fun restoreWindowVisibility() {
        val previous = previousWindowVisibility
        if (previous == null) System.clearProperty("robolectric.areWindowsMarkedVisible")
        else System.setProperty("robolectric.areWindowsMarkedVisible", previous)
    }

    @Test
    fun callsRealAdpfReaderWithThirtySecondHorizonAtMostOncePerTenSeconds() {
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        val reader = ThermalHeadroomReader(pm)
        V220ThermalPowerShadow.sample = 0.75f
        val first = reader.read(0L)
        if (Build.VERSION.SDK_INT < 30) {
            assertTrue(first.isNaN())
            assertTrue(reader.read(30_000L).isNaN())
            assertEquals("API26 must never call an API30 method", 0, V220ThermalPowerShadow.calls)
        } else {
            assertEquals(0.75f, first, 0f)
            assertEquals(30, V220ThermalPowerShadow.horizon)
            V220ThermalPowerShadow.sample = 0.3f
            assertEquals(0.75f, reader.read(9_999L), 0f)
            assertEquals(1, V220ThermalPowerShadow.calls)
            assertEquals(0.3f, reader.read(10_000L), 0f)
            assertEquals(2, V220ThermalPowerShadow.calls)
            V220ThermalPowerShadow.throwOnRead = true
            assertTrue(reader.read(20_000L).isNaN())
            V220ThermalPowerShadow.throwOnRead = false
            V220ThermalPowerShadow.sample = Float.POSITIVE_INFINITY
            assertTrue(reader.read(30_000L).isNaN())
            V220ThermalPowerShadow.sample = -1f
            assertTrue(reader.read(40_000L).isNaN())
            assertTrue(reader.read(1L).isNaN()) // Clock rollback invalidates cache safely.
        }
    }

    @Test
    fun replacementBoundariesAndOemHysteresisRemainDistinct() {
        for (points in 1..5) {
            val heat = HeatGuardHysteresis.forPanel(points)
            assertEquals(0f, heat.preheatTighten(35.79f), 0f)
            assertTrue(heat.preheatTighten(35.8f) > 0f)
            assertFalse(heat.update(36.19f))
            assertTrue(heat.update(36.2f))
            assertTrue(heat.update(35.0f))
            assertTrue(heat.update(Float.NaN))
            assertFalse(heat.update(34.99f))
        }
        val oem = HeatGuardHysteresis.forPanel(10)
        assertEquals(0f, oem.preheatTighten(36.4f), 0f)
        assertTrue(oem.preheatTighten(37f) > 0f)
        assertFalse(oem.update(38.49f))
        assertTrue(oem.update(38.5f))
        assertTrue(oem.update(36.5f))
        assertFalse(oem.update(36.49f))
    }

    @Test
    fun currentUsesMicroampsEvenAtIdleAndDrainHasHysteresisAndGameChargingExemptions() {
        assertEquals(-12f, ThermalTelemetry.currentMicroampsToMilliamps(-12_000), 0f)
        assertEquals(-0.45f, ThermalTelemetry.currentMicroampsToMilliamps(-450), 0.00001f)
        assertEquals(0f, ThermalTelemetry.currentMicroampsToMilliamps(Int.MIN_VALUE), 0f)
        val drain = BackgroundDrainGuard()
        assertFalse(drain.update(-450f, false, false))
        assertTrue(drain.update(-450.01f, false, false))
        assertTrue(drain.update(-400f, false, false))
        assertFalse(drain.update(-350f, false, false))
        assertTrue(drain.update(451f, false, false)) // OEM sign convention fallback.
        assertFalse(drain.update(-900f, true, false))
        assertFalse(drain.update(-900f, false, true))
        assertFalse(drain.update(Float.NaN, false, false))
    }

    @Test
    fun ecoSlowsPollingButNeverSacrificesPreheatOrAdpfResponse() {
        val policy = ThermalProtectionController()
        fun state(temp: Float, headroom: Float, ranked: Boolean = false, on: Boolean = true) = policy.update(
            ThermalReading(temp, -700f, false), headroom, 5, ranked, on, 1_000L,
        )
        assertEquals(10_000L, state(33f, Float.NaN).pollIntervalMs)
        assertTrue(state(33f, Float.NaN).autoEco)
        assertEquals(2_500L, state(35.8f, Float.NaN).pollIntervalMs)
        val predicted = state(33f, 0.75f)
        assertTrue(predicted.predictive)
        assertTrue(predicted.requestSafeNull)
        assertFalse(predicted.heatEngaged)
        assertTrue(predicted.preheatTighten >= 0.45f)
        assertEquals(2_500L, predicted.pollIntervalMs)
        assertFalse(state(33f, 0.74f, ranked = true).autoEco)
        assertEquals(15_000L, state(33f, 0.9f, on = false).pollIntervalMs)
        assertFalse(state(33f, 0.9f, on = false).predictive)
    }

    @Test
    fun arrheniusWarningIsOneGentlePulseAndNotificationRespectsPermission() {
        assertEquals(1f, BatteryThermalWarningGate.agingFactor(25f), 0.00001f)
        assertEquals(2f, BatteryThermalWarningGate.agingFactor(35f), 0.00001f)
        assertEquals(4f, BatteryThermalWarningGate.agingFactor(45f), 0.00001f)
        val gate = BatteryThermalWarningGate()
        assertFalse(gate.shouldWarn(38.99f, 0L))
        assertTrue(gate.shouldWarn(39.0f, 0L))
        assertFalse(gate.shouldWarn(39.2f, 179_999L))
        assertFalse(gate.shouldWarn(Float.NaN, 180_000L))
        assertTrue(gate.shouldWarn(39.2f, 180_000L))
        val vibrator = app.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        shadowOf(vibrator).setHasVibrator(true)
        if (Build.VERSION.SDK_INT >= 33) {
            shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            assertFalse(NotificationPermissionGate.canPost(app))
            val denied = ThermalWarningNotifier.show(app, 2.7f)
            assertTrue(denied.vibrationRequested)
            assertFalse(denied.notificationPosted)
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        }
        val delivered = ThermalWarningNotifier.show(app, 2.7f)
        assertTrue(delivered.vibrationRequested)
        assertEquals(35L, shadowOf(vibrator).milliseconds)
        assertTrue(delivered.notificationPosted)
        val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = shadowOf(manager).getNotification(ThermalWarningNotifier.NOTIFICATION_ID)
        assertNotNull(notification)
        assertTrue(notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("3 phút"))
        assertEquals("ViNext Tactile v${BuildConfig.VERSION_NAME} đang bảo vệ", app.getString(R.string.notif_running_title, BuildConfig.VERSION_NAME))
    }

    @Test
    fun disablingRippleCancelsVsyncAndProducesZeroPathOrCircleDrawCalls() {
        val ripple = TouchRippleOverlayView(app)
        ripple.layout(0, 0, 800, 1600)
        val bitmap = Bitmap.createBitmap(800, 1600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val shadowCanvas = shadowOf(canvas)
        repeat(2) { i ->
            val event = MotionEvent.obtain(0L, i * 20L, MotionEvent.ACTION_MOVE, 200f + i * 40f, 700f, 0)
            ripple.recordMotionEvent(event)
            event.recycle()
        }
        ripple.draw(canvas)
        assertTrue("Positive control must really draw a trail", shadowCanvas.pathPaintHistoryCount > 0)
        shadowCanvas.resetCanvasHistory()
        ripple.setRenderingEnabled(false)
        repeat(120) { frame -> ripple.doFrame(frame * 16_666_667L); ripple.draw(canvas) }
        assertFalse(ripple.isVsyncRunning)
        assertTrue(ripple.willNotDraw())
        assertEquals(0, shadowCanvas.pathPaintHistoryCount)
        assertEquals(0, shadowCanvas.circlePaintHistoryCount)
        bitmap.recycle()
    }

    @Suppress("DEPRECATION")
    private fun battery(tempTenths: Int, currentUa: Int) {
        app.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED)
            .putExtra(BatteryManager.EXTRA_TEMPERATURE, tempTenths)
            .putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_DISCHARGING)
            .putExtra(BatteryManager.EXTRA_PLUGGED, 0))
        shadowOf(app.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
            .setIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW, currentUa)
    }

    @Test
    fun foregroundServiceActuallyRemovesEcoOverlayAndRestoresUserPreference() {
        val cfg = TactileConfig(app)
        cfg.detectedMaxPointers = 5
        cfg.masterEnabled = true
        cfg.rippleEnabled = true
        cfg.floatingDischargeEnabled = false
        cfg.featuresMask = NativeTactileEngine.FEAT_ALL and NativeTactileEngine.FEAT_AFK_GUARD.inv()
        ShadowSettings.setCanDrawOverlays(true)
        battery(330, -700_000)
        val controller = Robolectric.buildService(TactileOverlayService::class.java).create()
        val service = controller.get()
        val mainLooper = shadowOf(Looper.getMainLooper())
        // A single idleFor(48ms) is NOT three display frames. In PAUSED mode a
        // vsync is a clock-listener event, not necessarily a queued Message.
        // The final idle can run the poll that calls addView; that new ViewRoot
        // still needs a subsequent frame to dispatch attachment. Observe each
        // phase separately, ticking at most 8 real 16ms clock intervals/phase.
        // Never force attach callbacks or drain the self-reposting service/view.
        fun awaitFrameState(description: String, ready: () -> Boolean): Int {
            mainLooper.idle()
            repeat(8) { frames ->
                if (ready()) return frames
                mainLooper.idleFor(Duration.ofMillis(16))
            }
            val view = ReflectionHelpers.getField<TouchRippleOverlayView?>(service, "rippleOverlay")
            assertTrue("$description; sdk=${Build.VERSION.SDK_INT}, nowMs=${SystemClock.uptimeMillis()}, " +
                "nextVsyncMs=${ShadowChoreographer.getNextVsyncTime()}, " +
                "polls=${TactileOverlayService.status.thermalPolls}, " +
                "autoEco=${TactileOverlayService.status.protection?.autoEco}, " +
                "parent=${view?.parent?.javaClass?.simpleName}, attached=${view?.isAttachedToWindow}, " +
                "vsync=${view?.isVsyncRunning}", ready())
            return 8
        }
        fun runScheduledPoll(previousPolls: Long): ThermalProtectionState {
            awaitFrameState("A NEW service poll must run after the window traversal") {
                TactileOverlayService.status.thermalPolls > previousPolls
            }
            return requireNotNull(TactileOverlayService.status.protection) {
                "Scheduled service poll did not publish protection"
            }
        }
        try {
            val eco = runScheduledPoll(0L)
            val wm = requireNotNull(ReflectionHelpers.getField<WindowManager?>(service, "windowManager"))
            val windows = Shadow.extract<ShadowWindowManagerImpl>(wm)
            assertTrue(TactileOverlayService.status.running)
            assertTrue(eco.autoEco)
            assertEquals(10_000L, eco.pollIntervalMs)
            assertNull(ReflectionHelpers.getField<TouchRippleOverlayView?>(service, "rippleOverlay"))
            assertTrue("Eco must unregister its ripple window", windows.views.none { it is TouchRippleOverlayView })
            assertTrue("Eco must not overwrite the saved preference", cfg.rippleEnabled)
            var previousPolls = TactileOverlayService.status.thermalPolls
            battery(330, -100_000)
            service.onStartCommand(Intent(app, TactileOverlayService::class.java).setAction(TactileOverlayService.ACTION_SYNC), 0, 2)
            assertFalse(runScheduledPoll(previousPolls).autoEco)
            val restored = requireNotNull(ReflectionHelpers.getField<TouchRippleOverlayView?>(service, "rippleOverlay"))
            assertNotNull(restored)
            assertTrue(restored.renderingEnabled)
            assertTrue("Eco-off must call production WindowManager.addView", windows.views.contains(restored))
            assertNotNull("addView must assign the real ViewRoot parent", restored.parent)
            val attachedBefore = restored.isAttachedToWindow
            val nextVsyncBefore = ShadowChoreographer.getNextVsyncTime()
            val attachFrames = awaitFrameState("Restored production view must attach to WindowManager") {
                restored.isAttachedToWindow
            }
            assertTrue("Restored production view must attach to WindowManager", restored.isAttachedToWindow)
            assertTrue("Restored production view must restart VSync", restored.isVsyncRunning)
            println("[v220-overlay] sdk=${Build.VERSION.SDK_INT} phase=restored " +
                "registered=${windows.views.contains(restored)} parent=${restored.parent?.javaClass?.simpleName} " +
                "attachedBefore=$attachedBefore nextVsyncBeforeMs=$nextVsyncBefore frameSteps=$attachFrames " +
                "attached=${restored.isAttachedToWindow} vsync=${restored.isVsyncRunning}")
            previousPolls = TactileOverlayService.status.thermalPolls
            battery(330, -700_000)
            service.onStartCommand(Intent(app, TactileOverlayService::class.java).setAction(TactileOverlayService.ACTION_SYNC), 0, 3)
            assertTrue(runScheduledPoll(previousPolls).autoEco)
            assertNull(ReflectionHelpers.getField<TouchRippleOverlayView?>(service, "rippleOverlay"))
            assertFalse("Eco must call production WindowManager.removeView", windows.views.contains(restored))
            val detachFrames = awaitFrameState("Eco view must actually detach from WindowManager") {
                !restored.isAttachedToWindow
            }
            assertFalse("Removing Eco view must cancel its live frame callback", restored.isVsyncRunning)
            assertFalse("Eco view must actually detach from WindowManager", restored.isAttachedToWindow)
            assertTrue(cfg.rippleEnabled)
            println("[v220-overlay] sdk=${Build.VERSION.SDK_INT} phase=eco-reentered " +
                "registered=${windows.views.contains(restored)} frameSteps=$detachFrames " +
                "attached=${restored.isAttachedToWindow} vsync=${restored.isVsyncRunning} " +
                "preference=${cfg.rippleEnabled}")
        } finally { controller.destroy() }
        assertFalse(TactileOverlayService.status.running)
    }

    @Test
    fun serviceConsumesOsAdpfForecastWithoutPretendingTemperatureIsHot() {
        val cfg = TactileConfig(app)
        cfg.masterEnabled = true
        cfg.detectedMaxPointers = 5
        cfg.featuresMask = NativeTactileEngine.FEAT_ALL and NativeTactileEngine.FEAT_AFK_GUARD.inv()
        battery(330, -100_000)
        V220ThermalPowerShadow.sample = 0.75f
        val controller = Robolectric.buildService(TactileOverlayService::class.java).create()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(TactileOverlayService.status.protection!!.heatEngaged)
            assertEquals(Build.VERSION.SDK_INT >= 30, TactileOverlayService.status.protection!!.predictive)
            assertEquals(if (Build.VERSION.SDK_INT >= 30) 1L else 0L,
                TactileOverlayService.status.autoSafeNullRequests)
            assertEquals(if (Build.VERSION.SDK_INT >= 30) 30 else -1, V220ThermalPowerShadow.horizon)
        } finally { controller.destroy() }
    }

    @Test
    fun serviceUsesMildHeatThresholdAndDoesNotSpamBatteryWarningsAcrossPolls() {
        val cfg = TactileConfig(app)
        cfg.masterEnabled = true
        cfg.detectedMaxPointers = 5
        cfg.featuresMask = NativeTactileEngine.FEAT_ALL and NativeTactileEngine.FEAT_AFK_GUARD.inv()
        battery(364, -100_000)
        val controller = Robolectric.buildService(TactileOverlayService::class.java).create()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(TactileOverlayService.status.protection!!.heatEngaged)
            assertEquals(1L, TactileOverlayService.status.autoSafeNullRequests)
            battery(392, -100_000)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(8))
            assertTrue(TactileOverlayService.status.thermalPolls >= 4L)
            assertEquals(1L, TactileOverlayService.status.batteryHeatWarnings)
            assertEquals(1L, TactileOverlayService.status.autoSafeNullRequests)
        } finally { controller.destroy() }
    }
}
