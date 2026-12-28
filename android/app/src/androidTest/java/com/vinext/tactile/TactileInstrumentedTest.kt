package com.vinext.tactile

import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vinext.tactile.core.HardwareProfiler
import com.vinext.tactile.core.NativeTactileEngine
import com.vinext.tactile.core.OtaUpdateManager
import com.vinext.tactile.core.ThermalTelemetry
import com.vinext.tactile.core.ThermalWarningNotifier
import com.vinext.tactile.core.ZeroShizukuFlushCoordinator
import com.vinext.tactile.service.TactileOverlayService
import com.vinext.tactile.ui.MainActivity
import com.vinext.tactile.ui.TouchRippleOverlayView
import org.junit.Before
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tier 3 Instrumented Test executed on a real Android KVM emulator in GitHub Actions.
 * Exercises libvinext_tactile.so via JNI, the 8 KB state budget, v220 rules,
 * 35.8/36.2/36.4C protection, ADPF handoff and a 39.2C warning with OS battery injection.
 * Retains the 41C storm, 200ms watchdog, 1.5s chord and AFK pickup regression.
 */
@RunWith(AndroidJUnit4::class)
class TactileInstrumentedTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val automation get() = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val power get() = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val keyguard get() = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

    private fun await(
        message: String,
        timeoutMs: Long = 12_000L,
        diagnostics: () -> String = { "" },
        condition: () -> Boolean,
    ) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (!condition() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50L)
        val ready = condition()
        val detail = if (ready) "" else diagnostics()
        if (!ready) Log.e("ViNextKvm", "$message; $detail")
        assertTrue("$message; $detail", ready)
    }

    private fun shell(command: String): String = automation.executeShellCommand(command).use {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { reader -> reader.readText() }
    }

    private fun wakeAndUnlockDisplay() {
        // ActivityScenario waits for lifecycle, NOT display wake/unlock or window focus.
        // These shell actions affect only the disposable emulator, never production UI.
        shell("input keyevent KEYCODE_WAKEUP")
        await("Emulator display did not wake", diagnostics = { "interactive=${power.isInteractive}" }) {
            power.isInteractive
        }
        shell("wm dismiss-keyguard")
        await("Emulator keyguard was not dismissed", diagnostics = { "keyguard=${keyguard.isKeyguardLocked}" }) {
            !keyguard.isKeyguardLocked
        }
    }

    private data class TouchWindowState(
        val interactive: Boolean,
        val keyguardLocked: Boolean,
        val resumed: Boolean,
        val focused: Boolean,
        val attached: Boolean,
        val shown: Boolean,
        val bounds: Rect,
    ) {
        val ready: Boolean get() = interactive && !keyguardLocked && resumed && focused &&
            attached && shown && !bounds.isEmpty
    }

    private fun touchWindowState(
        scenario: ActivityScenario<MainActivity>,
        ripple: TouchRippleOverlayView,
    ): TouchWindowState {
        lateinit var state: TouchWindowState
        scenario.onActivity { activity ->
            val bounds = Rect()
            val visible = ripple.getGlobalVisibleRect(bounds)
            state = TouchWindowState(
                power.isInteractive, keyguard.isKeyguardLocked,
                activity.lifecycle.currentState == Lifecycle.State.RESUMED,
                activity.hasWindowFocus(), ripple.isAttachedToWindow,
                visible && ripple.isShown, bounds,
            )
        }
        return state
    }

    private fun awaitTouchWindow(
        scenario: ActivityScenario<MainActivity>,
        ripple: TouchRippleOverlayView,
        phase: String,
    ): TouchWindowState {
        var state = touchWindowState(scenario, ripple)
        await("Touch window must own focus before OS injection ($phase)", diagnostics = { state.toString() }) {
            state = touchWindowState(scenario, ripple)
            state.ready
        }
        Log.i("ViNextKvm", "[v220-focus] sdk=${Build.VERSION.SDK_INT} phase=$phase $state")
        return state
    }

    @Before
    fun isolateFromOtherForegroundScenarios() {
        instrumentation.runOnMainSync { context.stopService(Intent(context, TactileOverlayService::class.java)) }
        await("Previous foreground service did not stop") { !TactileOverlayService.status.running }
        ZeroShizukuFlushCoordinator.resetAutoCooldownForTest()
        wakeAndUnlockDisplay()
    }

    @After
    fun restoreBatteryAndStopScenario() {
        instrumentation.runOnMainSync { context.stopService(Intent(context, TactileOverlayService::class.java)) }
        await("Scenario service did not stop") { !TactileOverlayService.status.running }
        shell("dumpsys battery reset")
        // Restore display readiness even if the explicit sleep/wake regression failed.
        wakeAndUnlockDisplay()
    }

    private fun setBatteryTemperature(tenths: Int) {
        shell("dumpsys battery unplug")
        shell("dumpsys battery set status 3")
        shell("dumpsys battery set temp $tenths")
        await("BatteryManager did not receive injected ${tenths / 10f}C") {
            kotlin.math.abs(ThermalTelemetry.read(context).tempC - tenths / 10f) < 0.01f
        }
    }

    private fun configureM51() {
        val cfg = (context.applicationContext as ViNextTactileApp).config
        cfg.detectedMaxPointers = 5
        cfg.masterEnabled = true
        cfg.featuresMask = NativeTactileEngine.FEAT_ALL
        cfg.rippleEnabled = false
        cfg.floatingDischargeEnabled = false
    }

    private fun requestPoll() {
        instrumentation.runOnMainSync { TactileOverlayService.start(context, TactileOverlayService.ACTION_SYNC) }
    }


    @Test
    fun nativeLibraryLoadsAndRespectsEightKilobyteBudget() {
        assertTrue("libvinext_tactile.so failed to load", NativeTactileEngine.isNativeLoaded)
        val stateBytes = NativeTactileEngine.getStateSizeBytesSafe()
        assertTrue("Expected stateBytes in (0, 8192], got $stateBytes", stateBytes in 1..8192)
    }

    @Test
    fun fullStormWatchdogAndThermalScenarioOnEmulator() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val report = HardwareProfiler.scan(ctx, probedMaxPointers = 5)
        NativeTactileEngine.initSafe(
            profile = NativeTactileEngine.PROFILE_REPLACEMENT_5PT,
            width = report.widthPx.toFloat(),
            height = report.heightPx.toFloat(),
            refreshHz = 60f,
            statusBarPx = report.statusBarPx,
            navBarPx = report.navBarPx,
            maxPointers = 5,
            fifoBytes = 320,
        )

        // Warm phone to 41C over 8 simulated seconds
        for (s in 1..8) {
            NativeTactileEngine.updateThermalSafe(s * 1_000_000L, 41.0f, 2500f, false)
        }

        val outBuf = FloatArray(8)
        var dropped = 0
        var tUs = 9_000_000L
        for (i in 0 until 100) {
            if (i % 3 == 0) {
                NativeTactileEngine.processTouchSafe(
                    tUs, 0, if (i == 0) 0 else 2, 220f + (i % 10) * 3f, 1600f, 0.65f, 24f, outBuf,
                )
            }
            val dec = NativeTactileEngine.processTouchSafe(
                tUs + 2_000L, 1 + (i % 4), 0, 880f, 520f, 0.3f, 16f, outBuf,
            )
            if (dec == NativeTactileEngine.DECISION_DROP_GHOST_SPIKE ||
                dec == NativeTactileEngine.DECISION_DROP_DUPLICATE
            ) {
                dropped++
            }
            tUs += 10_000L
        }
        assertTrue("Expected storm suppression >= 85%, got $dropped/100", dropped >= 85)

        // Sustained lockup triggers Watchdog 200ms Fail-Open
        var watchdogTripped = false
        for (i in 0..30) {
            val dec = NativeTactileEngine.processTouchSafe(
                tUs + i * 10_000L, 0, 2, 540f, 1000f, 1.4f, 180f, outBuf,
            )
            val flags = outBuf[1].toInt()
            if (dec == NativeTactileEngine.DECISION_BYPASS_FAIL_OPEN &&
                (flags and NativeTactileEngine.OUT_FLAG_WATCHDOG_TRIPPED) != 0
            ) {
                watchdogTripped = true
                break
            }
        }
        assertTrue("Watchdog 200ms did not trip fail-open!", watchdogTripped)

        // Emergency VolUp + VolDown chord 1.5s
        NativeTactileEngine.resetSafetySafe()
        assertFalse(NativeTactileEngine.updateVolumeKeysSafe(1000L, true, true))
        assertTrue(NativeTactileEngine.updateVolumeKeysSafe(2600L, true, true))
        val bypassDec = NativeTactileEngine.processTouchSafe(tUs + 500_000L, 0, 0, 500f, 1000f, 1.5f, 180f, outBuf)
        assertEquals(NativeTactileEngine.DECISION_BYPASS_FAIL_OPEN, bypassDec)

        // AFK flat table -> pickup 150ms discharge
        NativeTactileEngine.resetSafetySafe()
        var imuT = 1_000_000L
        for (i in 0 until 45) {
            NativeTactileEngine.updateImuSafe(imuT, 0f, 0f, 9.8f, 0f, 0f, 0f, false)
            imuT += 100_000L
        }
        assertTrue("AFK state should be active after flat table", NativeTactileEngine.getTelemetrySnapshot().afkActive)

        var pickupTriggered = false
        for (i in 0 until 12) {
            if (NativeTactileEngine.updateImuSafe(imuT, 4.0f, 3.8f, 6.2f, 1.3f, 1.0f, 0.5f, false)) {
                pickupTriggered = true
                break
            }
            imuT += 50_000L
        }
        assertTrue("Pickup should trigger 150ms discharge!", pickupTriggered)

        // v2.0 Chrono-Phase verification: ABI == 2, MeZO updates, Ghost-Mirror & HeatGuard Hysteresis
        val snapBefore = NativeTactileEngine.getTelemetrySnapshot()
        assertEquals(2, snapBefore.abiVersion)
        NativeTactileEngine.notifyManualDischargeSafe(imuT + 100_000L)
        val snapAfter = NativeTactileEngine.getTelemetrySnapshot()
        assertTrue("MeZO should record manual discharge tuning", snapAfter.mezoUpdates > snapBefore.mezoUpdates)

        // v2.2.0 WebAssembly 1.0 0-libc Hot-Swap & PQ VNM1 fail-closed test on real KVM emulator
        val vnm1 = ctx.assets.open("tactile_rules.wasm.vnm1").use { it.readBytes() }
        val pubHex = ctx.assets.open("tactile_rules.slhdsa.pub").bufferedReader().use { it.readText() }
        val pk = com.vinext.tactile.core.OtaUpdateManager.parseHexKey(pubHex)!!
        assertEquals("Bundled PQ VNM1 hot-swap must succeed", 0, NativeTactileEngine.hotSwapWasmSafe(vnm1, pk))
        assertEquals(220, NativeTactileEngine.getWasmTelemetry().activeVersion)
        val hotMult = NativeTactileEngine.evalWasmFilterSafe(40.0f, 0.5f, 5)
        assertTrue("Expected adaptive filter multiplier ~1.64, got $hotMult", hotMult in 1.58f..1.72f)

        // Flip 1 bit in SLH-DSA signature -> MUST reject fail-closed & keep v220 active
        val bad = vnm1.copyOf()
        bad[bad.size - 12] = (bad[bad.size - 12].toInt() xor 1).toByte()
        assertTrue("Tampered VNM1 must fail closed", NativeTactileEngine.hotSwapWasmSafe(bad, pk) != 0)
        assertEquals(220, NativeTactileEngine.getWasmTelemetry().activeVersion)
    }

    @Test
    fun serviceProtectsMildHeatAndProcessesActualWindowMotionEvents() {
        assertTrue(NativeTactileEngine.isNativeLoaded)
        configureM51()
        setBatteryTemperature(358)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            await("Initial 35.8C service poll missing") {
                val status = TactileOverlayService.status
                status.running && status.maxPointers == 5 && status.thermalPolls > 0 &&
                    kotlin.math.abs(status.batteryTempC - 35.8f) < 0.01f
            }
            var snap = NativeTactileEngine.getTelemetrySnapshot()
            assertTrue("C11 must tighten at exactly 35.8C", snap.preheatTighten > 0f)
            assertFalse("Measured latch must not engage below 36.2C", snap.heatHystEngaged)
            assertEquals(220, NativeTactileEngine.getWasmTelemetry().activeVersion)
            setBatteryTemperature(362)
            requestPoll()
            await("36.2C did not request automatic Tier-1 Safe-Null") {
                TactileOverlayService.status.autoSafeNullRequests >= 1L &&
                    NativeTactileEngine.getTelemetrySnapshot().heatHystEngaged
            }
            setBatteryTemperature(364)
            requestPoll()
            await("36.4C telemetry not delivered") { TactileOverlayService.status.batteryTempC == 36.4f }
            assertTrue(NativeTactileEngine.evalWasmDischargeSafe(0f, 36.2f, false, 5))
            assertFalse(NativeTactileEngine.evalWasmDischargeSafe(0f, 36.4f, false, 10))
            assertTrue(NativeTactileEngine.evalWasmFilterSafe(36.4f, 0.5f, 5) in 1.63f..1.65f)

            // Use the production MotionEvent adapter as the actual Activity window's
            // touch listener. UiAutomation injects through Android InputDispatcher
            // without disabling the real GuardPlugin accessibility service.
            val received = AtomicInteger()
            lateinit var ripple: TouchRippleOverlayView
            scenario.onActivity { activity ->
                ripple = TouchRippleOverlayView(activity)
                // Test-only View flag; do not add a wakelock/lockscreen bypass to MainActivity.
                ripple.keepScreenOn = true
                ripple.setOnTouchListener { _, event ->
                    ripple.recordMotionEvent(event)
                    received.incrementAndGet()
                    true
                }
                activity.setContentView(ripple)
            }
            awaitTouchWindow(scenario, ripple, "before-sleep")
            // Deterministically exercise the previously missing display precondition.
            // A resumed/attached Activity alone must not count as an input-ready window.
            shell("input keyevent KEYCODE_SLEEP")
            await("KEYCODE_SLEEP did not turn off the emulator display") { !power.isInteractive }
            val sleeping = touchWindowState(scenario, ripple)
            assertFalse("A sleeping display must not pass touch readiness: $sleeping", sleeping.ready)
            Log.i("ViNextKvm", "[v220-focus] sdk=${Build.VERSION.SDK_INT} phase=sleeping $sleeping")
            wakeAndUnlockDisplay()
            scenario.moveToState(Lifecycle.State.RESUMED)
            val ready = awaitTouchWindow(scenario, ripple, "after-wake")
            assertTrue("All 22 screen coordinates must lie inside the visible View: $ready",
                ready.bounds.contains(250, 800) && ready.bounds.contains(418, 800))
            instrumentation.waitForIdleSync()
            val before = NativeTactileEngine.getTelemetrySnapshot()
            val downTime = SystemClock.uptimeMillis()
            for (i in 0 until 22) {
                val action = when (i) { 0 -> MotionEvent.ACTION_DOWN; 21 -> MotionEvent.ACTION_UP; else -> MotionEvent.ACTION_MOVE }
                val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, 250f + i * 8f, 800f, 0)
                // Unlike sendPointerSync, UiAutomation does not supply a default
                // SOURCE_TOUCHSCREEN. Do not rely on API-specific routing of
                // SOURCE_UNKNOWN, or on a fixed sleep to defeat move batching.
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                assertTrue("OS rejected MotionEvent injection", automation.injectInputEvent(event, true))
                event.recycle()
                await("Window did not receive OS sample ${i + 1}; received=${received.get()}", timeoutMs = 2_000L) {
                    received.get() >= i + 1
                }
                SystemClock.sleep(25L)
            }
            instrumentation.waitForIdleSync()
            snap = NativeTactileEngine.getTelemetrySnapshot()
            assertTrue("All 22 OS events must reach the actual View", received.get() >= 22)
            assertTrue("Window events must actually reach JNI; received=${snap.totalEvents - before.totalEvents}",
                snap.totalEvents - before.totalEvents >= 22L)
            assertEquals("No genuine gesture should be rejected", 0L,
                (snap.droppedDuplicates + snap.droppedGhosts + snap.droppedPalms + snap.droppedMirrors) -
                    (before.droppedDuplicates + before.droppedGhosts + before.droppedPalms + before.droppedMirrors))
            assertEquals(0L, snap.watchdogTrips)
            Log.i("ViNextKvm", "[v220-focus] sdk=${Build.VERSION.SDK_INT} phase=injected " +
                "samples=${received.get()} jniEvents=${snap.totalEvents - before.totalEvents} sleepWakeRegression=true")
            val requests = TactileOverlayService.status.autoSafeNullRequests
            val polls = TactileOverlayService.status.thermalPolls
            shell("input keyevent KEYCODE_HOME")
            await("Foreground service stopped polling after HOME", timeoutMs = 10_000L) {
                TactileOverlayService.status.running && TactileOverlayService.status.thermalPolls >= polls + 2L
            }
            assertEquals("18s cooldown must prevent another flush", requests, TactileOverlayService.status.autoSafeNullRequests)
        }
    }

    @Test
    fun serviceWarnsAt39CWithoutRepeatedPulsesAndSurvivesBackground() {
        configureM51()
        setBatteryTemperature(392)
        ActivityScenario.launch(MainActivity::class.java).use {
            await("39.2C battery warning missing") { TactileOverlayService.status.batteryHeatWarnings == 1L }
            val snap = NativeTactileEngine.getTelemetrySnapshot()
            assertTrue(snap.heatHystEngaged)
            assertTrue("Native Q10 factor must match 2^1.42", snap.batteryAgingFactor in 2.65f..2.72f)
            assertEquals(220, NativeTactileEngine.getWasmTelemetry().activeVersion)
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            assertTrue("Permission is granted in KVM setup; warning must be posted",
                manager.activeNotifications.any { it.id == ThermalWarningNotifier.NOTIFICATION_ID })
            val polls = TactileOverlayService.status.thermalPolls
            shell("input keyevent KEYCODE_HOME")
            await("Hot foreground service did not survive HOME", timeoutMs = 10_000L) {
                TactileOverlayService.status.running && TactileOverlayService.status.thermalPolls >= polls + 2L
            }
            assertEquals("Must wait three minutes before another pulse", 1L, TactileOverlayService.status.batteryHeatWarnings)
        }
    }

    @Test
    fun adpfPredictionReachesC11WithoutChangingMeasuredLatch() {
        val report = HardwareProfiler.scan(context, 5)
        NativeTactileEngine.initSafe(0, report.widthPx.toFloat(), report.heightPx.toFloat(),
            60f, report.statusBarPx, report.navBarPx, 5, 320)
        NativeTactileEngine.updateThermalSafe(SystemClock.elapsedRealtimeNanos() / 1000L, 32f, -300f, false, 0.75f)
        val snap = NativeTactileEngine.getTelemetrySnapshot()
        assertTrue(snap.predictiveActive && snap.headroomValid)
        assertFalse(snap.heatHystEngaged)
        assertTrue(snap.preheatTighten >= 0.45f)
        NativeTactileEngine.updateThermalSafe(SystemClock.elapsedRealtimeNanos() / 1000L, 32f, -300f, false, Float.NaN)
        assertFalse(NativeTactileEngine.getTelemetrySnapshot().predictiveActive)
    }

}
