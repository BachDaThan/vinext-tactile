package com.vinext.tactile

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.vinext.tactile.core.HeatGuardHysteresis
import com.vinext.tactile.core.InstalledAppCatalog
import com.vinext.tactile.core.InstalledAppItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.O, Build.VERSION_CODES.R, Build.VERSION_CODES.UPSIDE_DOWN_CAKE, 35])
class V2SubstrateAndFoldTest {

    @Test
    fun vietnameseFoldSearchIsDiacriticAndCaseInsensitiveAndFast() {
        assertEquals("lien quan mobile", InstalledAppCatalog.fold("Liên Quân Mobile"))
        assertEquals("dieu khien dien thoai", InstalledAppCatalog.fold("Điều Khiển Điện Thoại"))
        assertEquals("toc chien", InstalledAppCatalog.fold("Tốc Chiến!"))

        val apps = ArrayList<InstalledAppItem>(300)
        for (i in 0 until 298) {
            val label = "Ứng dụng thử nghiệm $i"
            val pkg = "com.example.app$i"
            apps.add(InstalledAppItem(label, pkg, "${InstalledAppCatalog.fold(label)} $pkg", null))
        }
        apps.add(
            InstalledAppItem(
                "Liên Quân Mobile",
                "com.garena.game.kgvn",
                "${InstalledAppCatalog.fold("Liên Quân Mobile")} com.garena.game.kgvn",
                null,
            ),
        )
        apps.add(
            InstalledAppItem(
                "Đấu Trường Chân Lý",
                "com.riotgames.league.teamfighttacticsvn",
                "${InstalledAppCatalog.fold("Đấu Trường Chân Lý")} com.riotgames.league.teamfighttacticsvn",
                null,
            ),
        )

        val t0 = System.nanoTime()
        val res1 = InstalledAppCatalog.filter(apps, "lien quan")
        val res2 = InstalledAppCatalog.filter(apps, "dau truong")
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0

        assertEquals(1, res1.size)
        assertEquals("com.garena.game.kgvn", res1[0].packageName)
        assertEquals(1, res2.size)
        assertEquals("com.riotgames.league.teamfighttacticsvn", res2[0].packageName)
        assertTrue("Expected fold search < 5ms even on JVM CI, got ${elapsedMs}ms", elapsedMs < 5.0)
    }

    @Test
    fun heatGuardHysteresisPreventsOscillation() {
        val h = HeatGuardHysteresis(38.5f, 36.5f)
        assertFalse(h.update(37.0f))
        assertFalse(h.update(38.4f))
        assertTrue(h.update(38.5f))
        assertTrue(h.update(37.2f))
        assertTrue(h.update(36.5f))
        assertFalse(h.update(36.4f))
        assertFalse(h.update(Float.NaN))
    }

    @Test
    fun standaloneCoreHasNoBackgroundServiceOrBridgePermission() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val pkgInfo = ctx.packageManager.getPackageInfo(
            ctx.packageName,
            android.content.pm.PackageManager.GET_SERVICES,
        )
        val services = pkgInfo.services ?: emptyArray()
        for (svc in services) {
            assertFalse(
                "Core APK must NOT declare BIND_ACCESSIBILITY_SERVICE (Play Protect Clean!)",
                svc.permission == "android.permission.BIND_ACCESSIBILITY_SERVICE",
            )
        }
        assertTrue(services.isEmpty())
        val permissions = ctx.packageManager.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertFalse(permissions.any { it.contains("SUBSTRATE_BRIDGE") || it.endsWith("QUERY_ALL_PACKAGES") })
    }
}
