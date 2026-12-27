package com.vinext.tactile

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.vinext.tactile.core.HardwareProfiler
import com.vinext.tactile.core.NativeTactileEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.O, Build.VERSION_CODES.R, Build.VERSION_CODES.UPSIDE_DOWN_CAKE, 35])
class HardwareProfilerRobolectricTest {

    @Test
    fun classifiesReplacementFivePointPanel() {
        val code = HardwareProfiler.classifyPanel(maxPointers = 5, refreshHz = 60f)
        assertEquals(NativeTactileEngine.PROFILE_REPLACEMENT_5PT, code)
    }

    @Test
    fun classifiesOemHighRefreshPanel() {
        val code = HardwareProfiler.classifyPanel(maxPointers = 10, refreshHz = 120f)
        assertEquals(NativeTactileEngine.PROFILE_OEM_10PT, code)
    }

    @Test
    fun scanProducesSafeInviolableBounds() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val report = HardwareProfiler.scan(ctx, probedMaxPointers = 5)
        assertTrue(report.widthPx > 0)
        assertTrue(report.heightPx > 0)
        assertTrue(report.refreshHz in 30f..240f)
        assertTrue(report.estimatedFifoBytes == 320)
        assertTrue(report.statusBarPx >= 0f)
        assertTrue(report.navBarPx >= 0f)
    }

    @Test
    fun scanProducesOemProfileForTenPointers() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val report = HardwareProfiler.scan(ctx, probedMaxPointers = 10)
        assertEquals(10, report.maxPointers)
        assertTrue(report.recommendedDeadBandPx <= 2.0f)
    }
}
