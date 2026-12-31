package com.vinext.tactile

import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.materialswitch.MaterialSwitch
import com.vinext.tactile.core.*
import com.vinext.tactile.gate.*
import com.vinext.tactile.service.TactileOverlayService
import com.vinext.tactile.ui.*
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.time.Duration
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSettings

/** Real production views/config/manifest and framework shadows; no replacement app implementations. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 30, 31, 35])
@LooperMode(LooperMode.Mode.PAUSED)
class TactileGateIntegrationTest {
    private val app get() = ApplicationProvider.getApplicationContext<ViNextTactileApp>()

    @Before fun isolatePreferences() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        app.getSharedPreferences(TactileConfig.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("vpn_gate_v1", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun restoreOverlayFixture() { ShadowSettings.setCanDrawOverlays(false) }

    @Test fun homeKeepsOriginalDashboardTuningAndSeparateVpnNavigation() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        activity.supportFragmentManager.executePendingTransactions()
        assertNotNull(activity.findViewById<View>(R.id.pressure_gauge))
        assertNotNull(activity.findViewById<View>(R.id.switch_master))
        val nav = activity.findViewById<BottomNavigationView>(R.id.bottom_nav)
        nav.selectedItemId = R.id.nav_tuning
        activity.supportFragmentManager.executePendingTransactions()
        assertNotNull(activity.findViewById<View>(R.id.btn_multitouch_probe))
        assertNotNull(activity.findViewById<View>(R.id.switch_heat_hyst))
        nav.selectedItemId = R.id.nav_vpn_gate
        assertEquals(VpnLauncherActivity::class.java.name, shadowOf(activity).nextStartedActivity.component!!.className)
        assertEquals(R.id.nav_tuning, nav.selectedItemId)
        assertNull("Merely opening Tactile must not enable its service", shadowOf(app).nextStartedService)
        controller.pause().stop().destroy()
    }

    @Test fun directVpnLauncherNeverInitializesTactileEvenWithStoredEnabledChoice() {
        app.config.masterEnabled = true
        assertFalse(app.tactileInitialized)
        val controller = Robolectric.buildActivity(VpnLauncherActivity::class.java).setup()
        assertNotNull(controller.get().findViewById<View>(R.id.add_target))
        assertFalse(app.tactileInitialized)
        assertNull(shadowOf(app).nextStartedService)
        assertNull("No permission/settings activity may be opened automatically", shadowOf(controller.get()).nextStartedActivity)
        assertTrue(app.config.masterEnabled)
        controller.pause().stop().destroy()
    }

    @Test fun directGateCannotInheritTactileApprovalOrStartItsService() {
        app.config.masterEnabled = true
        val target = ProtectedTarget.create("Settings", ProtectedTarget.APP, "com.android.settings")
        val intent = TargetLauncher.gateIntent(app, target).putExtra("approved", true)
        val controller = Robolectric.buildActivity(VpnGateActivity::class.java, intent).setup()
        val activity = controller.get()
        activity.findViewById<MaterialSwitch>(R.id.override_warnings).isChecked = true
        assertFalse(activity.findViewById<Button>(R.id.confirm_open).isEnabled)
        assertFalse(app.tactileInitialized)
        assertNull(shadowOf(app).nextStartedService)
        assertTrue(app.config.masterEnabled)
        controller.pause().stop().destroy()
    }

    @Test fun newInstallIsOptInAndExistingUserChoiceIsNotOverwritten() {
        assertFalse(TactileConfig(app).masterEnabled)
        app.config.masterEnabled = true
        assertTrue(TactileConfig(app).masterEnabled)
        app.config.masterEnabled = false
        assertFalse(TactileConfig(app).masterEnabled)
        assertFalse(app.tactileInitialized)
    }

    @Test fun vpnScreenLifecycleDoesNotReplaceTactileConfigOrTargetBackup() {
        app.config.featuresMask = NativeTactileEngine.FEAT_HEAT_HYST
        app.config.detectedMaxPointers = 5
        val settings = LauncherSettings(listOf(ProtectedTarget.create("Muse", "web", "https://muse.ai")))
        TargetStore(app).save(settings)
        val controller = Robolectric.buildActivity(VpnLauncherActivity::class.java).setup()
        controller.pause().stop().destroy()
        assertEquals(settings, TargetStore(app).load())
        assertEquals(NativeTactileEngine.FEAT_HEAT_HYST, app.config.featuresMask)
        assertEquals(5, app.config.detectedMaxPointers)
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun dashboardDismissesOwnedAppPickerWhenItsViewStops() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        controller.get().supportFragmentManager.executePendingTransactions()
        controller.get().findViewById<View>(R.id.btn_add_app).performClick()
        val dialog = ShadowDialog.getLatestDialog()
        assertNotNull(dialog)
        assertTrue(dialog.isShowing)
        controller.pause().stop()
        assertFalse("Detached Dashboard must not retain its dialog window", dialog.isShowing)
        controller.destroy()
    }

    @Test fun probeRequiresAnObservedTouchBeforeSavingTheHardwareProfile() {
        val controller = Robolectric.buildActivity(MultiTouchProbeActivity::class.java).setup()
        val activity = controller.get()
        val save = activity.findViewById<Button>(R.id.btn_probe_save)
        assertFalse(save.isEnabled)
        assertEquals(-1, app.config.detectedMaxPointers)
        val event = MotionEvent.obtain(1L, 1L, MotionEvent.ACTION_DOWN, 100f, 100f, 0)
        try { activity.findViewById<View>(R.id.probe_touch_surface).dispatchTouchEvent(event) }
        finally { event.recycle() }
        assertTrue(save.isEnabled)
        save.performClick()
        assertEquals(1, app.config.detectedMaxPointers)
        assertTrue(activity.isFinishing)
        controller.pause().stop().destroy()
    }

    @Test fun revokingOverlayPermissionRemovesViewsWithoutErasingUserPreference() {
        ShadowSettings.setCanDrawOverlays(true)
        app.config.masterEnabled = true
        app.config.rippleEnabled = true
        app.config.floatingDischargeEnabled = true
        val controller = Robolectric.buildService(TactileOverlayService::class.java).create()
        val service = controller.get()
        fun field(name: String): Any? = TactileOverlayService::class.java.getDeclaredField(name).apply { isAccessible = true }.get(service)
        assertNotNull(field("floatingBtn"))
        assertNotNull(field("rippleOverlay"))
        val params = (field("rippleOverlay") as View).layoutParams as android.view.WindowManager.LayoutParams
        val expectedAlpha = OverlayWindowPolicy.passThroughAlpha(app)
        assertTrue("The fixture must permit visible overlays", expectedAlpha > 0f)
        assertEquals("Ripple must reserve opacity for one pulse", expectedAlpha, params.alpha, 0f)
        assertTrue(1.0 - (1.0 - params.alpha) * (1.0 - params.alpha) < 0.8)
        ShadowSettings.setCanDrawOverlays(false)
        service.onStartCommand(Intent(app, TactileOverlayService::class.java).setAction(TactileOverlayService.ACTION_SYNC), 0, 1)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(field("floatingBtn"))
        assertNull(field("rippleOverlay"))
        assertTrue(app.config.rippleEnabled)
        assertTrue(app.config.floatingDischargeEnabled)
        controller.destroy()
    }

    @Test fun simultaneousPolarityPulsesCannotExceedTheTwoWindowBudget() {
        ShadowSettings.setCanDrawOverlays(true)
        var first: Boolean? = null
        var second: Boolean? = null
        PolarityInversionOverlay.flash33ms(app) { first = it }
        assertNull("First visual pulse must still own its cleanup slot", first)
        val main = shadowOf(Looper.getMainLooper())
        try {
            PolarityInversionOverlay.flash33ms(app) { second = it }
            assertEquals("Overlapping visual pulse must reject immediately", false, second)
            main.idleFor(Duration.ofMillis(32))
            assertNull("Cleanup must not fire before its deadline", first)
            main.idleFor(Duration.ofMillis(1))
            assertEquals("Cleanup must not wait for a paused traversal/frame barrier", true, first)
            var next: Boolean? = null
            PolarityInversionOverlay.flash33ms(app) { next = it }
            assertNull("Cleanup must release the slot for the next pulse", next)
            main.idleFor(Duration.ofMillis(33))
            assertEquals(true, next)
        } finally {
            // Teardown only, AFTER deadline assertions; never turns failure into PASS.
            main.idleFor(Duration.ofMillis(200))
        }
    }

    @Test fun disabledSyncStopAndDirectServiceCreationCannotBootstrapTactile() {
        assertFalse(app.config.masterEnabled)
        assertFalse(TactileOverlayService.start(app, TactileOverlayService.ACTION_SYNC))
        TactileOverlayService.start(app, TactileOverlayService.ACTION_STOP)
        assertFalse(app.tactileInitialized)
        assertNull(shadowOf(app).nextStartedService)
        val controller = Robolectric.buildService(TactileOverlayService::class.java).create()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(app.tactileInitialized)
            assertFalse(TactileOverlayService.status.running)
        } finally { controller.destroy() }
    }

    @Test fun liveAfkDisableActuallyStopsTheRegisteredController() {
        app.config.masterEnabled = true
        app.config.featuresMask = NativeTactileEngine.FEAT_AFK_GUARD
        app.config.rippleEnabled = false
        app.config.floatingDischargeEnabled = false
        val controller = Robolectric.buildService(TactileOverlayService::class.java).create()
        try {
            val service = controller.get()
            val afk = TactileOverlayService::class.java.getDeclaredField("afkController").apply { isAccessible = true }.get(service)!!
            fun started() = afk.javaClass.getDeclaredField("started").apply { isAccessible = true }.getBoolean(afk)
            assertTrue(started())
            app.config.setFeatureEnabled(NativeTactileEngine.FEAT_AFK_GUARD, false)
            service.onStartCommand(Intent(app, TactileOverlayService::class.java).setAction(TactileOverlayService.ACTION_SYNC), 0, 1)
            assertFalse("Disabling AFK must unregister/release immediately, not wait for screen-off", started())
        } finally { controller.destroy() }
    }

    @Test fun stoppingDashboardDuringTheVisualPulseCannotAccessADetachedView() {
        ShadowSettings.setCanDrawOverlays(true)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        controller.get().supportFragmentManager.executePendingTransactions()
        controller.get().findViewById<View>(R.id.btn_discharge_now).performClick()
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertNull(shadowOf(app).nextStartedService)
    }
}
