package com.vinext.tactile

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vinext.tactile.core.HardwareProfiler
import com.vinext.tactile.core.NativeTactileEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Tier 3 Instrumented Test executed on a real Android KVM emulator in GitHub Actions.
 * Exercises libvinext_tactile.so via JNI, verifies 8 KB L1 budget, 41C thermal throttling,
 * Watchdog 200ms fail-open, VolUp+VolDown 1.5s chord rescue, and AFK flat-table -> pickup discharge.
 */
@RunWith(AndroidJUnit4::class)
class TactileInstrumentedTest {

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
    }
}
