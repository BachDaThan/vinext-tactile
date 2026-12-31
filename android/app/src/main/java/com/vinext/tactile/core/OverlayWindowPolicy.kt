package com.vinext.tactile.core

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import kotlin.math.sqrt

/** Ripple plus at most one visual pulse may overlap above another app.
 * Android 12+ compares their COMBINED window opacity, not Canvas/View alpha.
 * Respect the platform limit; this never grants an exemption from target policy. */
internal object OverlayWindowPolicy {
    fun passThroughAlpha(context: Context): Float {
        val limit = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                context.getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch ?: 0f
            } catch (_: RuntimeException) { 0f }
        } else 0.8f
        return alphaForBudget(limit)
    }

    internal fun alphaForBudget(maximumCombinedOpacity: Float): Float {
        if (!maximumCombinedOpacity.isFinite() || maximumCombinedOpacity !in 0f..1f) return 0f
        // 1 - (1 - alpha)^2 <= platform limit. Cap visual opacity even on more
        // permissive platforms and leave a margin for float conversion/rounding.
        val budget = maximumCombinedOpacity.coerceAtMost(0.8f).toDouble()
        return ((1.0 - sqrt(1.0 - budget)) * 0.99).toFloat()
    }
}
