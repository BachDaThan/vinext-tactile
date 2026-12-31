package com.vinext.tactile

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.materialswitch.MaterialSwitch
import com.vinext.tactile.core.ThermalTelemetry
import com.vinext.tactile.gate.*
import com.vinext.tactile.ui.VpnLauncherActivity
import com.vinext.tactile.ui.VpnGateActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/** Real OS UI/preferences/package visibility. No test VPN or fake IP provider grants approval. */
@RunWith(AndroidJUnit4::class)
class StandaloneVpnGateInstrumentedTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    @get:org.junit.Rule val failureReport = KvmFailureReporter()
    private val context get() = instrumentation.targetContext
    private val automation get() = instrumentation.uiAutomation
    private fun await(message: String, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 8_000L
        while (!condition() && SystemClock.elapsedRealtime() < end) SystemClock.sleep(40L)
        assertTrue(message, condition())
    }
    private fun backKey(action: Int, downTime: Long) = KeyEvent(
        downTime, SystemClock.uptimeMillis(), action, KeyEvent.KEYCODE_BACK, 0, 0,
        KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
        KeyEvent.FLAG_FROM_SYSTEM or KeyEvent.FLAG_VIRTUAL_HARD_KEY, InputDevice.SOURCE_KEYBOARD,
    )

    private fun shell(command: String) = automation.executeShellCommand(command).use {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { reader -> reader.readText() }
    }

    private fun awaitFocusedGate(scenario: ActivityScenario<VpnGateActivity>) {
        try {
            var focused = false
            await("Gate window must be resumed and focused before OS Back") {
                scenario.onActivity { focused = it.hasWindowFocus() && !it.isFinishing }
                focused && scenario.state == Lifecycle.State.RESUMED
            }
        } catch (failure: AssertionError) {
            // A TestWatcher runs AFTER use{} closes ActivityScenario. Capture the real
            // focus owner here, before cleanup can replace it with the launcher.
            runCatching {
                Log.i("ViNextKvm", "[v230-gate] focus timeout BEFORE scenario teardown: state=${scenario.state}")
                scenario.onActivity { activity ->
                    val decor = activity.window.decorView
                    val attributes = activity.window.attributes
                    val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                    val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                    Log.i("ViNextKvm", "[v230-gate] Gate focus=${activity.hasWindowFocus()} finishing=${activity.isFinishing}" +
                        " attached=${decor.isAttachedToWindow} shown=${decor.isShown} visibility=${decor.windowVisibility}" +
                        " size=${decor.width}x${decor.height} display=${decor.display?.displayId} displayState=${decor.display?.state}" +
                        " interactive=${power.isInteractive} keyguard=${keyguard.isKeyguardLocked}" +
                        " windowType=${attributes.type} flags=0x${Integer.toHexString(attributes.flags)}")
                }
                val selectors = mapOf(
                    // Display globals first: the old windows-head truncation kept
                    // ScreenDecor/Taskbar but dropped mCurrentFocus and the Gate.
                    "window displays" to Regex("mCurrentFocus|mFocusedApp|mTopFocusedDisplayId|mFocusedRootTask|mSleeping|mDisplayReady|mDisplayFrozen"),
                    "power" to Regex("mWakefulness=|mIsPowered=|mScreenOffTimeoutSetting=|mUserActivitySummary=|mDisplayPowerRequest=|mHoldingDisplaySuspendBlocker="),
                    "input" to Regex("FocusedApplications|FocusedWindows|VpnGateActivity|hasFocus=|hasFocus:|focusable=|FocusEvent|Awaited.*Window|mPendingEvent|dispatchEnabled|dispatchFrozen"),
                    "activity activities" to Regex("topResumedActivity|mResumedActivity|mLastPausedActivity|VpnGateActivity|mFocusedRootTask|InstrumentationActivityInvoker"),
                )
                val directory = java.io.File(context.cacheDir, "kvm-gate-focus").apply { mkdirs() }
                fun dump(service: String): String = shell("dumpsys -t 2 $service").also { text ->
                    // Full pre-teardown evidence survives logcat/annotation limits.
                    java.io.File(directory, service.replace(' ', '-') + ".txt").writeText(text)
                }
                for ((service, selected) in selectors) {
                    val summary = dump(service).lineSequence()
                        .filter { selected.containsMatchIn(it) }.take(18).joinToString(" | ") { it.trim() }
                    Log.i("ViNextKvm", "[v230-gate] BEFORE teardown $service: ${summary.take(1800)}")
                }
                val windows = dump("window windows")
                val gateWindow = windows.split(Regex("(?m)(?=^  Window #)"))
                    .firstOrNull { it.lineSequence().firstOrNull()?.contains("com.vinext.tactile.ui.VpnGateActivity") == true }
                    ?.replace(Regex("\\s+"), " ") ?: "not listed"
                gateWindow.take(9_600).chunked(1_600).forEachIndexed { index, text ->
                    Log.i("ViNextKvm", "[v230-gate] BEFORE teardown GateWindow[$index]: $text")
                }
            }.onFailure { Log.e("ViNextKvm", "[v230-gate] Focus diagnostic failed; original assertion retained", it) }
            throw failure
        }
    }

    @Before fun foregroundFixture() {
        context.getSharedPreferences("vpn_gate_v1", Context.MODE_PRIVATE).edit().clear().commit()
        // A stored Tactile choice must not become an implicit dependency of direct VPN entries.
        com.vinext.tactile.core.TactileConfig(context).masterEnabled = true
        assertVpnDidNotStartTactile()
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        await("Emulator must be interactive and unlocked") { power.isInteractive && !keyguard.isKeyguardLocked }
        assertFalse("CI gate tests require no VPN; they must not call live IP services", GateEnvironment.read(context).vpn)
    }

    @Suppress("DEPRECATION")
    private fun assertVpnDidNotStartTactile() {
        assertFalse("Direct VPN entry must not initialize Tactile", (context.applicationContext as ViNextTactileApp).tactileInitialized)
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        assertTrue(manager.getRunningServices(100).none { it.service.packageName == context.packageName })
        assertFalse(android.provider.Settings.canDrawOverlays(context))
        assertFalse(com.vinext.tactile.core.ForegroundGameMonitor.hasUsageStatsPermission(context))
        assertFalse(com.vinext.tactile.core.SubstrateBridgeClient.isPluginInstalled(context))
    }

    @Suppress("DEPRECATION")
    @Test fun installedCoreManifestRetainsProtectedTactileAndIndependentVpnEntries() {
        assertVpnDidNotStartTactile()
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS)
        assertEquals(setOf("com.vinext.tactile.service.TactileOverlayService", "com.vinext.tactile.service.DischargeTileService"), info.services.orEmpty().map { it.name }.toSet())
        assertEquals("com.vinext.tactile.permission.SUBSTRATE_BRIDGE", info.receivers.orEmpty().single().permission)
        assertTrue("No hidden startup provider may initialize runtime", info.providers.orEmpty().isEmpty())
        val permissions = info.requestedPermissions.orEmpty().toSet()
        assertEquals(setOf(
            "com.vinext.tactile.permission.SUBSTRATE_BRIDGE",
            "android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.SYSTEM_ALERT_WINDOW", "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE", "android.permission.POST_NOTIFICATIONS",
            "android.permission.WAKE_LOCK", "android.permission.VIBRATE", "android.permission.ACCESS_WIFI_STATE",
            "android.permission.CHANGE_WIFI_STATE", "android.permission.PACKAGE_USAGE_STATS",
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
        ), permissions)
        assertFalse(permissions.contains("android.permission.QUERY_ALL_PACKAGES"))
        assertFalse(permissions.contains("android.permission.BIND_ACCESSIBILITY_SERVICE"))
        val shortcut = context.getSystemService(android.content.pm.ShortcutManager::class.java).manifestShortcuts.single()
        assertEquals("vpn-launcher", shortcut.id)
        assertTrue(shortcut.isEnabled)
        assertEquals(VpnLauncherActivity::class.java.name, shortcut.intent!!.component!!.className)
        assertEquals(android.content.Intent.ACTION_VIEW, shortcut.intent!!.action)
        assertVpnDidNotStartTactile()
        Log.i("ViNextKvm", "[v230-gate] sdk=${android.os.Build.VERSION.SDK_INT} protectedTactileComponents=retained vpnRuntimeStarts=0 no-plugin/no-a11y/no-overlay-grants")
    }

    @Test fun hardwareCardReadsOsBatteryAndStartsNoBackgroundComponents() {
        val expected = InstrumentationRegistry.getArguments().getString("expected_temp")?.toFloat() ?: 36.4f
        await("Host must really inject BatteryManager temperature=$expected") {
            kotlin.math.abs(ThermalTelemetry.read(context).tempC - expected) < 0.01f
        }
        val target = ProtectedTarget.create("Muse AI", ProtectedTarget.WEB, "https://muse.ai")
        TargetStore(context).save(LauncherSettings(listOf(target)))
        ActivityScenario.launch(VpnLauncherActivity::class.java).useOwnedTask { scenario ->
            var populated = false
            await("Stored target did not reach RecyclerView") {
                scenario.onActivity { activity ->
                    populated = activity.findViewById<RecyclerView>(R.id.target_list).adapter!!.itemCount == 1
                }
                populated
            }
            scenario.onActivity { activity ->
                val text = activity.findViewById<TextView>(R.id.hardware_summary).text.toString()
                assertTrue(text, text.contains(String.format(Locale.getDefault(), "%.1f°C", expected)))
                assertNotNull(activity.findViewById<View>(R.id.add_target))
                assertVpnDidNotStartTactile()
            }
            shell("input keyevent KEYCODE_HOME")
            await("HOME must stop the launcher Activity") { scenario.state == Lifecycle.State.CREATED }
            assertVpnDidNotStartTactile()
        }
        Log.i("ViNextKvm", "[v230-gate] batteryTemp=$expected hardwareCard=true targets=1 tactileRuntimeStarts=0")
    }

    @Test fun unverifiedShortcutStaysLockedEvenWithOverrideAndRealOsBack() {
        val target = ProtectedTarget.create("Settings", ProtectedTarget.APP, "com.android.settings")
        val intent = TargetLauncher.gateIntent(context, target).putExtra("approved", true).putExtra("skip_gate", true)
        ActivityScenario.launch<VpnGateActivity>(intent).useOwnedTask { scenario ->
            awaitFocusedGate(scenario)
            scenario.onActivity { activity ->
                activity.findViewById<MaterialSwitch>(R.id.override_warnings).isChecked = true
                assertFalse(activity.findViewById<Button>(R.id.confirm_open).isEnabled)
                for (id in listOf(R.id.criterion_vpn, R.id.criterion_country, R.id.criterion_proxy, R.id.criterion_timezone, R.id.criterion_gps))
                    assertNotNull(activity.findViewById<TextView>(id))
            }
            // The two-argument KeyEvent constructor leaves time/source unset; OS
            // InputDispatcher rejects that stale event before it can reach the gate.
            val downTime = SystemClock.uptimeMillis()
            assertTrue("OS rejected a timestamped BACK DOWN", automation.injectInputEvent(backKey(KeyEvent.ACTION_DOWN, downTime), true))
            assertTrue("OS rejected a timestamped BACK UP", automation.injectInputEvent(backKey(KeyEvent.ACTION_UP, downTime), true))
            instrumentation.waitForIdleSync()
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            scenario.onActivity { activity ->
                assertFalse(activity.isFinishing)
                assertFalse(activity.findViewById<Button>(R.id.confirm_open).isEnabled)
            }
        }
        Log.i("ViNextKvm", "[v230-gate] unverifiedShortcut=blocked overrideCannotBypass=true osBack=blocked")
    }

    @Test fun recreationAndSettingsReturnNeverRestoreAnOverrideOrApproval() {
        val target = ProtectedTarget.create("Muse", ProtectedTarget.WEB, "https://muse.ai")
        ActivityScenario.launch<VpnGateActivity>(TargetLauncher.gateIntent(context, target)).useOwnedTask { scenario ->
            awaitFocusedGate(scenario)
            scenario.onActivity { it.findViewById<MaterialSwitch>(R.id.override_warnings).isChecked = true }
            scenario.recreate()
            awaitFocusedGate(scenario)
            scenario.onActivity { activity ->
                assertFalse(activity.findViewById<MaterialSwitch>(R.id.override_warnings).isChecked)
                assertFalse(activity.findViewById<Button>(R.id.confirm_open).isEnabled)
                // Exercise the real production Settings path, not ActivityScenario's
                // synthetic EmptyActivity stop/resume broadcasts.
                activity.findViewById<MaterialSwitch>(R.id.override_warnings).isChecked = true
                activity.findViewById<View>(R.id.open_date_settings).performClick()
            }
            await("Real Settings must stop the Gate") { scenario.state == Lifecycle.State.CREATED }
            await("Date Settings must own the window before OS Back") {
                shell("dumpsys -t 2 window displays").lineSequence().any {
                    it.contains("mCurrentFocus=Window{") && it.contains("com.android.settings/")
                }
            }
            val downTime = SystemClock.uptimeMillis()
            assertTrue("OS rejected Settings BACK DOWN", automation.injectInputEvent(backKey(KeyEvent.ACTION_DOWN, downTime), true))
            assertTrue("OS rejected Settings BACK UP", automation.injectInputEvent(backKey(KeyEvent.ACTION_UP, downTime), true))
            instrumentation.waitForIdleSync()
            awaitFocusedGate(scenario)
            scenario.onActivity { activity ->
                assertFalse(activity.findViewById<MaterialSwitch>(R.id.override_warnings).isChecked)
                assertFalse(activity.findViewById<Button>(R.id.confirm_open).isEnabled)
            }
            assertVpnDidNotStartTactile()
        }
    }

    @Test fun backupImportAndShortcutExtrasUseTheSameValidatedTargetOnDevice() {
        val store = TargetStore(context)
        val target = ProtectedTarget.create("Muse", ProtectedTarget.WEB, "https://muse.ai", "com.brave.browser")
        val settings = LauncherSettings(listOf(target), listOf("https://example.com/ip"))
        store.save(settings)
        val json = store.exportJson()
        // Real framework ParcelFileDescriptor + real file bytes. This checks the bounded
        // SAF IO path, not interoperability with an arbitrary remote DocumentsProvider.
        val file = java.io.File.createTempFile("gate-backup-", ".json", context.cacheDir)
        try {
            val uri = android.net.Uri.fromFile(file)
            val restored = runBlocking {
                SafJsonBackup.write(context, uri, json)
                SafJsonBackup.read(context, uri)
            }
            assertEquals(json, restored)
            assertEquals(settings, store.importJson(restored))
            file.outputStream().use { it.write(ByteArray(TargetStore.MAX_BYTES + 1) { 32 }) }
            var oversized = false
            try { runBlocking { SafJsonBackup.read(context, uri) } }
            catch (_: IllegalArgumentException) { oversized = true }
            assertTrue("SAF must reject oversized bytes before import", oversized)
            file.writeBytes(byteArrayOf(0xc3.toByte(), 0x28))
            var malformedUtf8 = false
            try { runBlocking { SafJsonBackup.read(context, uri) } }
            catch (_: java.nio.charset.CharacterCodingException) { malformedUtf8 = true }
            assertTrue("Malformed UTF-8 must not be silently replaced", malformedUtf8)
            // Android's JSON serializer escapes '/', unlike a plain-JVM serializer.
            // Mutate the actual field rather than silently failing a string replace.
            val unsafe = org.json.JSONObject(json).apply {
                getJSONArray("targets").getJSONObject(0).put("target_value", "intent://bypass")
            }.toString()
            assertEquals("intent://bypass", org.json.JSONObject(unsafe).getJSONArray("targets")
                .getJSONObject(0).getString("target_value"))
            var rejected = false
            try { store.importJson(unsafe) }
            catch (_: IllegalArgumentException) { rejected = true }
            assertTrue("Unsafe imported target must be rejected", rejected)
            assertEquals(settings, store.load())
        } finally { file.delete() }
        val intent = TargetLauncher.gateIntent(context, target)
        assertEquals(VpnGateActivity::class.java.name, intent.component!!.className)
        assertEquals("web", intent.getStringExtra("target_type"))
        assertEquals("https://muse.ai", intent.getStringExtra("target_value"))
        assertEquals("com.brave.browser", intent.getStringExtra("browser_pkg"))
        assertEquals(target, ProtectedTarget.fromIntent(intent))
        val app = ProtectedTarget.create("Settings", ProtectedTarget.APP, "com.android.settings")
        val appIntent = TargetLauncher.destinationIntent(context, app)
        assertEquals("com.android.settings", appIntent.component!!.packageName)
        assertEquals(android.content.Intent.ACTION_MAIN, appIntent.action)
    }
}
