package com.vinext.tactile

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.vinext.tactile.core.ZeroShizukuFlushCoordinator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies the v2.1.1 Galaxy M51 hotfix:
 * - In-game automatic Safe-Null Flush respects 18s cooldown and NEVER flashes the 33ms OLED overlay
 *   during RANKED_GAME combat.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.O, Build.VERSION_CODES.R, Build.VERSION_CODES.S, 35])
class ZeroShizukuFlushCoordinatorTest {

    @Before
    fun setUp() {
        ZeroShizukuFlushCoordinator.resetAutoCooldownForTest()
    }

    @Test
    fun autoSafeNullFlushInRankedGameSuppresses33msFlashAndEnforcesCooldown() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()

        var firstOutcome: ZeroShizukuFlushCoordinator.FlushOutcome? = null
        val fired1 = ZeroShizukuFlushCoordinator.executeAutoSafeNullInGame(
            context = ctx,
            nowMs = 10_000L,
            isRankedGame = true,
        ) { firstOutcome = it }
        assertTrue(fired1)
        assertFalse("33ms flash must NOT trigger in RANKED_GAME", firstOutcome!!.flashedPolarity33ms)
        assertFalse(firstOutcome!!.skippedByCooldown)

        // Within 18s cooldown -> MUST skip
        var secondOutcome: ZeroShizukuFlushCoordinator.FlushOutcome? = null
        val fired2 = ZeroShizukuFlushCoordinator.executeAutoSafeNullInGame(
            context = ctx,
            nowMs = 15_000L,
            isRankedGame = true,
        ) { secondOutcome = it }
        assertFalse(fired2)
        assertTrue(secondOutcome!!.skippedByCooldown)

        // After 18s cooldown elapsed -> MUST fire again without flashing
        var thirdOutcome: ZeroShizukuFlushCoordinator.FlushOutcome? = null
        val fired3 = ZeroShizukuFlushCoordinator.executeAutoSafeNullInGame(
            context = ctx,
            nowMs = 28_500L,
            isRankedGame = true,
        ) { thirdOutcome = it }
        assertTrue(fired3)
        assertFalse("33ms flash must NOT trigger in RANKED_GAME", thirdOutcome!!.flashedPolarity33ms)
    }
}
