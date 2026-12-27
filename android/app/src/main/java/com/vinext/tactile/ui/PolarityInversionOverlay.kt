package com.vinext.tactile.ui

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowManager

/**
 * Tier 2 Zero-Shizuku Bio-Capacitive Flush:
 * 33ms OLED Polarity Inversion — flashes a single frame pair of pure black (#000000, 16ms)
 * followed by pure white (#FFFFFF, 16ms) inside a non-focusable, non-touchable overlay
 * to neutralize surface static charge on OLED/OCA laminations without blocking gameplay.
 */
object PolarityInversionOverlay {

    fun flash33ms(context: Context, onComplete: () -> Unit = {}) {
        if (!Settings.canDrawOverlays(context)) {
            onComplete()
            return
        }
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: run {
            onComplete()
            return
        }
        val handler = Handler(Looper.getMainLooper())
        val view = View(context).apply {
            setBackgroundColor(Color.BLACK)
            alpha = 0.85f
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        val added = runCatching { wm.addView(view, lp); true }.getOrDefault(false)
        if (!added) {
            onComplete()
            return
        }

        // Frame 1 (0..16ms): pure #000000 -> Frame 2 (16..33ms): pure #FFFFFF -> remove
        handler.postDelayed({
            view.setBackgroundColor(Color.WHITE)
            handler.postDelayed({
                runCatching { wm.removeView(view) }
                onComplete()
            }, 17L)
        }, 16L)
    }
}
