package com.vinext.tactile

import com.vinext.tactile.core.OverlayWindowPolicy
import org.junit.Assert.*
import org.junit.Test

/** Pure arithmetic of the production two-window budget; no device-policy claim. */
class OverlayWindowPolicyTest {
    private fun combined(alpha: Float): Double = 1.0 - (1.0 - alpha) * (1.0 - alpha)

    @Test fun twoPassThroughWindowsStayBelowTheDefaultPlatformLimit() {
        val alpha = OverlayWindowPolicy.alphaForBudget(0.8f)
        assertTrue(alpha > 0f)
        assertTrue(alpha < 0.55f)
        assertTrue(combined(alpha) < 0.8)
        assertTrue("Old per-window alpha0.7 exceeded the combined budget", combined(0.7f) > 0.8)
    }

    @Test fun smallerLimitsIncludingZeroRemainConservative() {
        for (limit in listOf(0f, Float.MIN_VALUE, 0.001f, 0.01f, 0.25f, 0.7f, 0.8f)) {
            val alpha = OverlayWindowPolicy.alphaForBudget(limit)
            assertTrue(alpha >= 0f)
            assertTrue("limit=$limit alpha=$alpha", combined(alpha) <= limit.toDouble())
        }
    }

    @Test fun invalidLimitsNeverCreateAVisiblePassThroughWindow() {
        for (limit in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -1f, -Float.MIN_VALUE, 1.01f)) {
            assertEquals(0f, OverlayWindowPolicy.alphaForBudget(limit), 0f)
        }
    }

    @Test fun aMorePermissivePlatformDoesNotMakeTheOverlayOpaque() {
        val alpha = OverlayWindowPolicy.alphaForBudget(1f)
        assertEquals(OverlayWindowPolicy.alphaForBudget(0.8f), alpha, 0f)
        assertTrue(combined(alpha) < 0.8)
    }
}
