package com.vinext.tactile

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.vinext.tactile.core.ContextModeSwitcher
import com.vinext.tactile.core.ForegroundGameMonitor
import com.vinext.tactile.core.NativeTactileEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies the v2.1.1 Galaxy M51 hotfix:
 * - Opening Liên Quân Mobile (com.garena.game.kgvn) directly or any com.garena.game.* / allowlist
 *   package immediately resolves to RANKED_GAME with Ghost-Mirror & VSync forced ON.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.O, Build.VERSION_CODES.R, Build.VERSION_CODES.S, 35])
class ContextModeSwitcherTest {

    @Before
    fun setUp() {
        ForegroundGameMonitor.clearCacheForTest()
    }

    @Test
    fun lienQuanAndGarenaPrefixAlwaysEnterRankedGameEvenIfNotInCustomAllowlist() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val emptyAllowlist = emptySet<String>()

        val lq = ContextModeSwitcher.resolve(
            screenOn = true,
            foregroundPackage = "com.garena.game.kgvn",
            allowlist = emptyAllowlist,
            userFeaturesMask = NativeTactileEngine.FEAT_ONE_EURO,
            context = ctx,
        )
        assertEquals(ContextModeSwitcher.Mode.RANKED_GAME, lq.mode)
        assertTrue(lq.enableVsyncAndMirror)
        assertTrue((lq.featuresMask and NativeTactileEngine.FEAT_GHOST_MIRROR) != 0)
        assertTrue((lq.featuresMask and NativeTactileEngine.FEAT_HEAT_HYST) != 0)
        assertEquals("category_or_prefix", lq.detectedGameReason)

        val other = ContextModeSwitcher.resolve(
            screenOn = true,
            foregroundPackage = "com.garena.game.codm",
            allowlist = emptyAllowlist,
            userFeaturesMask = NativeTactileEngine.FEAT_ALL,
            context = ctx,
        )
        assertEquals(ContextModeSwitcher.Mode.RANKED_GAME, other.mode)
    }

    @Test
    fun nonGameBrowserResolvesToDailyReadingAndScreenOffHibernates() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val browser = ContextModeSwitcher.resolve(
            screenOn = true,
            foregroundPackage = "com.android.chrome",
            allowlist = setOf("com.garena.game.kgvn"),
            userFeaturesMask = NativeTactileEngine.FEAT_ALL,
            context = ctx,
        )
        assertEquals(ContextModeSwitcher.Mode.DAILY_READING, browser.mode)
        assertFalse(browser.enableVsyncAndMirror)

        val sleep = ContextModeSwitcher.resolve(
            screenOn = false,
            foregroundPackage = "com.garena.game.kgvn",
            allowlist = setOf("com.garena.game.kgvn"),
            userFeaturesMask = NativeTactileEngine.FEAT_ALL,
            context = ctx,
        )
        assertEquals(ContextModeSwitcher.Mode.HIBERNATE_AUDIO, sleep.mode)
        assertTrue(sleep.zeroCpuHibernate)
    }
}
