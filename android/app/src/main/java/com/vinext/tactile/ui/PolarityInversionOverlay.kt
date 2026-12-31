package com.vinext.tactile.ui

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import com.vinext.tactile.core.OverlayWindowPolicy
import java.util.concurrent.atomic.AtomicBoolean

/** Legacy optional 33ms black/white visual overlay. It is not evidence of an
 * electrical capacitor reset or physical touchscreen repair. Never used by VPN. */
object PolarityInversionOverlay {
    private val active = AtomicBoolean(false)

    fun flash33ms(context: Context, onComplete: (Boolean) -> Unit = {}) {
        // A second pulse would exceed the Ripple + one-pulse opacity budget.
        if (!active.compareAndSet(false, true)) { onComplete(false); return }
        val app = context.applicationContext
        val handler = Handler(Looper.getMainLooper())
        if (Looper.myLooper() == Looper.getMainLooper()) startPulse(app, handler, onComplete)
        else if (!handler.post { startPulse(app, handler, onComplete) }) complete(onComplete, false)
    }

    private fun complete(onComplete: (Boolean) -> Unit, flashed: Boolean) {
        active.set(false)
        onComplete(flashed)
    }

    private fun startPulse(app: Context, handler: Handler, onComplete: (Boolean) -> Unit) {
        val alpha = OverlayWindowPolicy.passThroughAlpha(app)
        if (alpha <= 0f || !runCatching { Settings.canDrawOverlays(app) }.getOrDefault(false)) {
            complete(onComplete, false)
            return
        }
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: run {
            complete(onComplete, false)
            return
        }
        val view = View(app).apply {
            setBackgroundColor(Color.BLACK)
            this.alpha = 0.85f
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
        ).apply { this.alpha = alpha }
        val added = runCatching { wm.addView(view, lp); true }.getOrDefault(false)
        if (!added) {
            complete(onComplete, false)
            return
        }

        fun remove(completed: Boolean) {
            val removed = runCatching { wm.removeViewImmediate(view) }.isSuccess
            complete(onComplete, completed && removed)
        }
        // Window traversal inserts a synchronization barrier. Visual cleanup must
        // not wait for that traversal, or start a new17ms delay after a late frame.
        // Asynchronous messages still run on main, but bypass traversal barriers;
        // both deadlines are relative to the same start. Not physical timing proof.
        val start = SystemClock.uptimeMillis()
        val white = Runnable { view.setBackgroundColor(Color.WHITE) }
        val cleanup = Runnable {
            handler.removeCallbacks(white)
            remove(true)
        }
        fun schedule(task: Runnable, at: Long): Boolean = handler.sendMessageAtTime(
            Message.obtain(handler, task).apply { isAsynchronous = true }, at,
        )
        if (!schedule(cleanup, start + 33L)) { remove(false); return }
        if (!schedule(white, start + 16L)) {
            handler.removeCallbacks(cleanup)
            remove(false)
        }
    }
}
