package com.vinext.tactile

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.vinext.tactile.core.ContextModeSwitcher
import com.vinext.tactile.core.NativeTactileEngine
import com.vinext.tactile.core.OtaUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.O, Build.VERSION_CODES.R, Build.VERSION_CODES.UPSIDE_DOWN_CAKE, 35])
class V21WasmAndContextTest {

    @Test
    fun contextModeSwitcherTransitionsAllThreeModesCleanly() {
        val allowlist = setOf("com.garena.game.kgvn")

        val ranked = ContextModeSwitcher.resolve(
            screenOn = true,
            foregroundPackage = "com.garena.game.kgvn",
            allowlist = allowlist,
            userFeaturesMask = NativeTactileEngine.FEAT_ALL,
        )
        assertEquals(ContextModeSwitcher.Mode.RANKED_GAME, ranked.mode)
        assertTrue(ranked.enableVsyncAndMirror)
        assertTrue(ranked.enableWifiLock)
        assertTrue(ranked.showFloatingDischarge)
        assertFalse(ranked.zeroCpuHibernate)

        val reading = ContextModeSwitcher.resolve(
            screenOn = true,
            foregroundPackage = "com.android.chrome",
            allowlist = allowlist,
            userFeaturesMask = NativeTactileEngine.FEAT_ALL,
        )
        assertEquals(ContextModeSwitcher.Mode.DAILY_READING, reading.mode)
        assertFalse(reading.enableVsyncAndMirror)
        assertFalse(reading.enableWifiLock)
        assertFalse(reading.showFloatingDischarge)
        assertFalse(reading.zeroCpuHibernate)

        val hibernate = ContextModeSwitcher.resolve(
            screenOn = false,
            foregroundPackage = "com.garena.game.kgvn",
            allowlist = allowlist,
            userFeaturesMask = NativeTactileEngine.FEAT_ALL,
        )
        assertEquals(ContextModeSwitcher.Mode.HIBERNATE_AUDIO, hibernate.mode)
        assertTrue(hibernate.zeroCpuHibernate)
        assertEquals(0, hibernate.featuresMask)
    }

    @Test
    fun bundledWasmAssetsAndHexParserAreValid() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val vnm1 = ctx.assets.open(OtaUpdateManager.WASM_VNM1_ASSET).use { it.readBytes() }
        val pubHex = ctx.assets.open(OtaUpdateManager.WASM_PUB_ASSET).bufferedReader().use { it.readText() }
        assertTrue("Expected VNM1 capsule >= 17144 bytes", vnm1.size >= 17144)
        assertEquals('V'.code.toByte(), vnm1[0])
        assertEquals('N'.code.toByte(), vnm1[1])
        assertEquals('M'.code.toByte(), vnm1[2])
        assertEquals('1'.code.toByte(), vnm1[3])

        val parsed = OtaUpdateManager.parseHexKey(pubHex)
        assertNotNull(parsed)
        assertEquals(32, parsed!!.size)
        assertNull(OtaUpdateManager.parseHexKey("not-a-hex-key"))
    }
}
