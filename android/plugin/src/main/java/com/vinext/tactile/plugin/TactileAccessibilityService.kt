package com.vinext.tactile.plugin

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Split-Substrate Guard Plugin AccessibilityService (< 300 KB APK, zero native bloat).
 * - android:canRetrieveWindowContent="false" — never inspects text/content on screen.
 * - Executes Safe-Null Kernel InputDispatcher Flush at geometric blind spot (w-1, h/2, 0px, 1ms).
 * - Listens exclusively to Volume Up + Volume Down held 1.5s to broadcast emergency bypass to Core.
 */
class TactileAccessibilityService : AccessibilityService() {

    private var volUpDown = false
    private var volDownDown = false
    private var chordStartMs = 0L
    private var chordFired = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return false
        }
        val pressed = event.action == KeyEvent.ACTION_DOWN
        if (code == KeyEvent.KEYCODE_VOLUME_UP) volUpDown = pressed else volDownDown = pressed

        if (volUpDown && volDownDown) {
            val now = SystemClock.uptimeMillis()
            if (chordStartMs == 0L) {
                chordStartMs = now
                chordFired = false
            } else if (!chordFired && (now - chordStartMs) >= EMERGENCY_HOLD_MS) {
                chordFired = true
                val alert = Intent(ACTION_EMERGENCY_CHORD).apply {
                    setPackage(CORE_PACKAGE)
                }
                sendBroadcast(alert, PERMISSION_BRIDGE)
            }
        } else {
            chordStartMs = 0L
            chordFired = false
        }
        // Always return false so hardware volume controls work normally.
        return false
    }

    /**
     * Dispatches a zero-displacement 1ms gesture at geometric blind spot (screenWidth - 1, screenHeight / 2)
     * forcing Android InputDispatcher to cancel/drain stuck multi-touch queues without locking the screen
     * or risking accidental Back/Menu presses.
     */
    fun performSafeNullFlush(screenWidth: Int, screenHeight: Int): Boolean {
        val safeX = (screenWidth - 1).coerceAtLeast(1).toFloat()
        val safeY = (screenHeight / 2).coerceAtLeast(1).toFloat()
        val path = Path().apply {
            moveTo(safeX, safeY)
            lineTo(safeX, safeY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 1L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    companion object {
        const val CORE_PACKAGE = "com.vinext.tactile"
        const val ACTION_SAFE_NULL_FLUSH = "com.vinext.tactile.action.SAFE_NULL_FLUSH"
        const val ACTION_EMERGENCY_CHORD = "com.vinext.tactile.action.EMERGENCY_CHORD"
        const val PERMISSION_BRIDGE = "com.vinext.tactile.permission.SUBSTRATE_BRIDGE"
        const val EXTRA_WIDTH = "screen_width"
        const val EXTRA_HEIGHT = "screen_height"
        const val EMERGENCY_HOLD_MS = 1500L

        @Volatile
        var instance: TactileAccessibilityService? = null
            private set
    }
}
