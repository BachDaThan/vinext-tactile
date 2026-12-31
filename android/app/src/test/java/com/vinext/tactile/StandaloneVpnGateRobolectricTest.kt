package com.vinext.tactile

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.vinext.tactile.gate.*
import com.vinext.tactile.ui.VpnGateActivity
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.TimeZone

/** Real policy/parsers/preferences/Intents/UI. Response strings are format fixtures, not app mocks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 30, 31, 35])
@LooperMode(LooperMode.Mode.PAUSED)
class StandaloneVpnGateRobolectricTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val good = IpEvidence("US", ProxyStatus.CLEAN, "fixture")
    private fun facts(ip: IpEvidence? = good) = GateFacts(true, true, true, ip)
    private fun rejects(block: () -> Unit) {
        var rejected = false
        try { block() } catch (_: Exception) { rejected = true }
        assertTrue("Untrusted input must be rejected", rejected)
    }
    @Before fun clean() { context.getSharedPreferences("vpn_gate_v1", Context.MODE_PRIVATE).edit().clear().commit() }

    @Test fun countryAllowlistIncludesAll27EuMembersAndNeverVn() {
        val eu = "AT BE BG HR CY CZ DK EE FI FR DE GR HU IE IT LV LT LU MT NL PL PT RO SK SI ES SE".split(' ')
        assertEquals(27, eu.size)
        assertTrue(eu.all(GatePolicy::supported))
        assertTrue(listOf("US", "CA", "JP", "SG", "GB").all(GatePolicy::supported))
        assertFalse(GatePolicy.supported("VN")); assertFalse(GatePolicy.supported("XX"))
    }
    @Test fun timezoneDeniesVietnamAliasesAndAnyCurrentUtcPlusSevenOffset() {
        for (id in listOf("Asia/Saigon", "Asia/Ho_Chi_Minh", "Asia/Bangkok", "GMT+07:00"))
            assertFalse(id, GatePolicy.timeZoneAllowed(TimeZone.getTimeZone(id), 0L))
        assertTrue(GatePolicy.timeZoneAllowed(TimeZone.getTimeZone("America/New_York"), 0L))
        assertTrue(GatePolicy.timeZoneAllowed(TimeZone.getTimeZone("UTC"), 0L))
    }
    @Test fun allFiveKnownGoodConditionsPermitOpening() { assertTrue(GatePolicy.mayOpen(facts(), false)) }
    @Test fun vpnCountryAndTimezoneCanNeverBeOverridden() {
        for (override in listOf(false, true)) {
            assertFalse(GatePolicy.mayOpen(facts().copy(vpn = false), override))
            assertFalse(GatePolicy.mayOpen(facts().copy(timeZoneOk = false), override))
            assertFalse(GatePolicy.mayOpen(facts(good.copy(country = "VN")), override))
            assertFalse(GatePolicy.mayOpen(facts(good.copy(country = "CN")), override))
            assertFalse(GatePolicy.mayOpen(facts(null), override))
        }
    }
    @Test fun unknownProxyNeedsExplicitOverrideButKnownProxyTrueNeverPasses() {
        assertFalse(GatePolicy.mayOpen(facts(good.copy(proxy = ProxyStatus.UNKNOWN)), false))
        assertTrue(GatePolicy.mayOpen(facts(good.copy(proxy = ProxyStatus.UNKNOWN)), true))
        assertFalse(GatePolicy.mayOpen(facts(good.copy(proxy = ProxyStatus.DETECTED)), true))
    }
    @Test fun gpsOnOrUnreadableNeverPassesWithoutExplicitOverride() {
        for (off in listOf(false, null)) {
            assertFalse(GatePolicy.mayOpen(facts().copy(locationOff = off), false))
            assertTrue(GatePolicy.mayOpen(facts().copy(locationOff = off), true))
        }
    }
    @Test fun ipapiReadsNestedCountryAndStrictBooleanProxy() {
        val parsed = IpResponses.parse("""{"location":{"country_code":"us"},"is_proxy":false}""", IpResponses.Format.IPAPI_IS, "1")!!
        assertEquals("US", parsed.country); assertEquals(ProxyStatus.CLEAN, parsed.proxy)
        assertEquals(ProxyStatus.UNKNOWN, IpResponses.parse("""{"location":{"country_code":"US"},"is_proxy":"false"}""", IpResponses.Format.IPAPI_IS, "1")!!.proxy)
    }
    @Test fun ipApiRequiresSuccessAndKeepsNegativeEvidence() {
        assertNull(IpResponses.parse("""{"status":"fail","countryCode":"US","proxy":false}""", IpResponses.Format.IP_API, "2"))
        val negative = IpResponses.parse("""{"status":"success","countryCode":"VN","proxy":true}""", IpResponses.Format.IP_API, "2")!!
        assertEquals("VN", negative.country); assertEquals(ProxyStatus.DETECTED, negative.proxy)
    }
    @Test fun ipwhoCountryOnlyCannotAssertCleanlinessEvenWithProxyField() {
        val result = IpResponses.parse("""{"success":true,"country_code":"JP","proxy":false}""", IpResponses.Format.IPWHO, "3")!!
        assertEquals(ProxyStatus.UNKNOWN, result.proxy)
        assertNull(IpResponses.parse("""{"success":false,"country_code":"JP"}""", IpResponses.Format.IPWHO, "3"))
    }
    @Test fun traceParsesOneLocLineOnlyAndAlwaysUnknownProxy() {
        val result = IpResponses.parse("ip=203.0.113.1\nloc=SG\ntls=TLSv1.3\n", IpResponses.Format.TRACE, "4")!!
        assertEquals("SG", result.country); assertEquals(ProxyStatus.UNKNOWN, result.proxy)
        assertNull(IpResponses.parse("loc=US\nloc=VN", IpResponses.Format.TRACE, "4"))
        assertNull(IpResponses.parse("loc=XX", IpResponses.Format.TRACE, "4"))
    }
    @Test fun customResponseUsesDocumentedCountryAndOptionalStrictProxy() {
        assertEquals(ProxyStatus.CLEAN, IpResponses.parse("""{"country_code":"GB","proxy":false}""", IpResponses.Format.CUSTOM, "5")!!.proxy)
        assertEquals(ProxyStatus.UNKNOWN, IpResponses.parse("""{"country_code":"GB"}""", IpResponses.Format.CUSTOM, "5")!!.proxy)
    }
    @Test fun malformedAndIncompleteResponsesDoNotCreateEvidence() {
        for (body in listOf("", "<html>429</html>", "{}", "{\"country_code\":true}", "{\"country_code\":\"USA\"}"))
            assertNull(IpResponses.parse(body, IpResponses.Format.CUSTOM, "bad"))
    }
    @Test fun unsafeTargetSchemesCredentialsAndApiLocalHostsAreRejected() {
        for (url in listOf("javascript:alert(1)", "file:///a", "intent://x", "http://muse.ai", "https://u:p@example.com", "https://example.com/#x"))
            rejects { SafeUrls.https(url) }
        for (url in listOf("https://localhost", "https://192.168.1.1", "https://api.local")) rejects { SafeUrls.https(url, true) }
        assertEquals("https://muse.ai", SafeUrls.https("https://muse.ai"))
        assertEquals("https://muse.ai/path", SafeUrls.https("HTTPS://muse.ai/path"))
    }
    @Test fun shortcutIntentRoundTripValidatesEveryTargetExtra() {
        val target = ProtectedTarget.create("Muse AI", ProtectedTarget.WEB, "https://muse.ai", "com.brave.browser")
        val intent = TargetLauncher.gateIntent(context, target)
        assertEquals(VpnGateActivity::class.java.name, intent.component!!.className)
        assertEquals(target, ProtectedTarget.fromIntent(intent))
        intent.putExtra("target_value", "intent://bypass")
        assertNull(ProtectedTarget.fromIntent(intent))
    }
    @Test fun jsonRoundTripPreservesBrowserPreferenceAndCustomApi() {
        val settings = LauncherSettings(listOf(ProtectedTarget.create("Muse", "web", "https://muse.ai", "com.android.chrome")), listOf("https://example.com/ip"))
        assertEquals(settings, TargetStore.decode(TargetStore.encode(settings)))
        TargetStore(context).save(settings)
        assertEquals(settings, TargetStore(context).load())
    }
    @Test fun failedImportNeverOverwritesTheCurrentPreferences() {
        val store = TargetStore(context)
        val settings = LauncherSettings(listOf(ProtectedTarget.create("App", "app", "com.example.target")))
        store.save(settings)
        rejects { store.importJson("{\"version\":99}") }
        rejects { store.importJson(TargetStore.encode(settings).replace("com.example.target", "bad:package")) }
        val unsafe = org.json.JSONObject(store.exportJson()).apply {
            getJSONArray("targets").getJSONObject(0).put("target_type", ProtectedTarget.WEB)
                .put("target_value", "intent://bypass")
        }.toString()
        assertEquals("intent://bypass", org.json.JSONObject(unsafe).getJSONArray("targets")
            .getJSONObject(0).getString("target_value"))
        rejects { store.importJson(unsafe) }
        assertEquals(settings, store.load())
    }
    @Test fun duplicateIdsOversizedBackupAndExcessiveApisAreRejected() {
        val item = ProtectedTarget.create("Muse", "web", "https://muse.ai")
        rejects { TargetStore.encode(LauncherSettings(listOf(item, item))) }
        rejects { TargetStore.decode("x".repeat(TargetStore.MAX_BYTES + 1)) }
        rejects { TargetStore.encode(LauncherSettings(customApis = (1..4).map { "https://example.com/$it" })) }
        rejects { ProtectedTarget.create("Core", "app", "com.vinext.tactile") }
    }
    @Test fun appTargetCannotSmuggleBrowserOrIntentSchemes() {
        rejects { ProtectedTarget.create("Bad", "app", "com.example.target", "com.android.chrome") }
        rejects { ProtectedTarget.create("Bad", "app", "com.example.target/.OtherActivity") }
        rejects { ProtectedTarget.create("Bad", "other", "https://example.com") }
        assertNull(ProtectedTarget.fromIntent(Intent().putExtra("approved", true)))
    }
    @Test fun defaultWebIntentIsBrowsableButMissingExplicitBrowserOrAppNeverFallsBack() {
        val web = ProtectedTarget.create("Muse", ProtectedTarget.WEB, "https://muse.ai")
        val intent = TargetLauncher.destinationIntent(context, web)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("https://muse.ai", intent.dataString)
        assertTrue(intent.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertNull(intent.`package`)
        assertNull(intent.component)
        rejects { TargetLauncher.destinationIntent(context, web.copy(browserPackage = "com.notinstalled.browser")) }
        rejects { TargetLauncher.destinationIntent(context, ProtectedTarget.create("Missing", "app", "com.notinstalled.app")) }
    }
    @Suppress("DEPRECATION")
    @Test fun explicitlySelectedInstalledBrowserPackageIsForced() {
        val browser = "com.brave.browser"
        val resolved = android.content.pm.ResolveInfo().apply {
            activityInfo = android.content.pm.ActivityInfo().apply {
                packageName = browser; name = "$browser.BrowserActivity"; exported = true; enabled = true
                applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = browser; enabled = true }
            }
        }
        val expected = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://muse.ai"))
            .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(browser)
        shadowOf(context.packageManager).addResolveInfoForIntent(expected, resolved)
        val target = ProtectedTarget.create("Muse", "web", "https://muse.ai", browser)
        val destination = TargetLauncher.destinationIntent(context, target)
        assertEquals(browser, destination.`package`)
        assertEquals("https://muse.ai", destination.dataString)
        assertNull(destination.component)
    }
    @Test fun pinningUsesGateActivityAndExactValidatedSnapshotNotDestination() {
        val manager = context.getSystemService(android.content.pm.ShortcutManager::class.java)
        val target = ProtectedTarget.create("Muse", "web", "https://muse.ai", "com.brave.browser")
        shadowOf(manager).setIsRequestPinShortcutSupported(false)
        assertFalse(TargetLauncher.pin(context, target))
        assertTrue(manager.pinnedShortcuts.isEmpty())
        shadowOf(manager).setIsRequestPinShortcutSupported(true)
        assertTrue(TargetLauncher.pin(context, target))
        val shortcut = manager.pinnedShortcuts.single()
        assertEquals("vpn-${target.id}", shortcut.id)
        assertEquals(VpnGateActivity::class.java.name, shortcut.intent!!.component!!.className)
        assertEquals(target, ProtectedTarget.fromIntent(shortcut.intent!!))
    }
    @Test fun vpnEntriesCoexistWithOnlyTheExplicitProtectedTactileComponents() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS)
        assertEquals(setOf("com.vinext.tactile.service.TactileOverlayService", "com.vinext.tactile.service.DischargeTileService"), info.services.orEmpty().map { it.name }.toSet())
        val emergency = info.receivers.orEmpty().single()
        assertEquals("com.vinext.tactile.permission.SUBSTRATE_BRIDGE", emergency.permission)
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
    }
    @Test fun launcherClosesOwnedDialogsWhenNoLongerVisible() {
        val controller = Robolectric.buildActivity(com.vinext.tactile.ui.VpnLauncherActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<android.view.View>(R.id.add_target).performClick()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertNotNull(dialog)
        assertTrue(dialog.isShowing)
        controller.pause().stop()
        assertFalse("Launcher must dismiss its dialogs when stopped", dialog.isShowing)
        controller.destroy()
    }
    @Test fun dialogIsLockedWithInvalidOrUnverifiedShortcutAndBackDoesNotBypass() {
        val controller = Robolectric.buildActivity(VpnGateActivity::class.java, Intent(context, VpnGateActivity::class.java)).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(activity.findViewById<android.widget.Button>(R.id.confirm_open).isEnabled)
        activity.onBackPressedDispatcher.onBackPressed()
        assertFalse(activity.isFinishing)
        val outside = android.view.MotionEvent.obtain(0L, 0L, android.view.MotionEvent.ACTION_OUTSIDE, 0f, 0f, 0)
        try { activity.onTouchEvent(outside) } finally { outside.recycle() }
        assertFalse("Outside touch must not close the gate", activity.isFinishing)
        assertNotNull(activity.findViewById<android.view.View>(R.id.exit_gate))
        assertNotNull(activity.findViewById<android.view.View>(R.id.criterion_gps))
        controller.pause().stop().destroy()
    }
}
