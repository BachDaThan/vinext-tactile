package com.vinext.tactile

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.vinext.tactile.core.NativeTactileEngine
import com.vinext.tactile.core.TactileConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.O, Build.VERSION_CODES.R, Build.VERSION_CODES.UPSIDE_DOWN_CAKE, 35])
class TactileSafetyRobolectricTest {

    @Test
    fun smartPresetsDifferentiateFivePointAndOemPanels() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val cfg = TactileConfig(ctx)

        cfg.applySmartPreset(isReplacement5Pt = true)
        assertEquals(NativeTactileEngine.FEAT_ALL, cfg.featuresMask)
        assertTrue(cfg.floatingDischargeEnabled)

        cfg.applySmartPreset(isReplacement5Pt = false)
        assertTrue(cfg.isFeatureEnabled(NativeTactileEngine.FEAT_ONE_EURO))
        assertTrue(cfg.isFeatureEnabled(NativeTactileEngine.FEAT_PALM_WET))
        assertFalse(cfg.floatingDischargeEnabled)
    }

    @Test
    fun featureBitmaskToggleIsIsolated() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val cfg = TactileConfig(ctx)
        cfg.featuresMask = NativeTactileEngine.FEAT_ALL
        cfg.setFeatureEnabled(NativeTactileEngine.FEAT_DBSCAN, false)
        assertFalse(cfg.isFeatureEnabled(NativeTactileEngine.FEAT_DBSCAN))
        assertTrue(cfg.isFeatureEnabled(NativeTactileEngine.FEAT_LIF_FIFO))
        assertTrue(cfg.isFeatureEnabled(NativeTactileEngine.FEAT_AFK_GUARD))
    }

    @Test
    fun legacyPreferencesCannotRegisterBackgroundComponents() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        TactileConfig(ctx).masterEnabled = true
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.GET_SERVICES)
        assertTrue(info.services.orEmpty().isEmpty())
    }
}
