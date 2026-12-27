package com.vinext.tactile

import android.os.Build
import com.vinext.tactile.ui.MainActivity
import com.vinext.tactile.ui.PressureGaugeView
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.O, Build.VERSION_CODES.UPSIDE_DOWN_CAKE, 35])
class PressureGaugeAndUiTest {

    @Test
    fun mainActivityInflatesDashboardAndGauge() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val gauge = activity.findViewById<PressureGaugeView>(R.id.pressure_gauge)
        assertNotNull(gauge)
        gauge.bufferPressure = 0.65f
        gauge.icTempC = 39.2f
        controller.pause().stop().destroy()
    }
}
