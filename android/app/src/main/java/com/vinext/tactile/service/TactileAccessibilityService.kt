package com.vinext.tactile.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import com.vinext.tactile.core.NativeTactileEngine
import com.vinext.tactile.core.ShizukuDisplayBridge

/**
 * Zero-Root fail-open safety guard.
 * - Never reads screen text or game memory (canRetrieveWindowContent="false").
 * - Listens exclusively to Volume Up + Volume Down held 1.5s to immediately
 *   disable all tactile filters and restore normal touch behavior.
 */
class TactileAccessibilityService : AccessibilityService() {

    private var volUpPressed = false
    private var volDownPressed = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Optional soft flush on major window transition while returning from AFK
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val snap = NativeTactileEngine.getTelemetrySnapshot()
            if (snap.afkActive) {
                ShizukuDisplayBridge.triggerDischarge(150L) {}
            }
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return super.onKeyEvent(event)
        }
        val isDown = event.action == KeyEvent.ACTION_DOWN
        if (code == KeyEvent.KEYCODE_VOLUME_UP) {
            volUpPressed = isDown
        } else {
            volDownPressed = isDown
        }

        val triggered = NativeTactileEngine.updateVolumeKeysSafe(
            SystemClock.uptimeMillis(),
            volUpPressed,
            volDownPressed,
        )
        if (triggered) {
            Toast.makeText(
                this,
                "ViNext Tactile: Đã kích hoạt chế độ thoát hiểm khẩn cấp (Vol+ & Vol-)",
                Toast.LENGTH_LONG,
            ).show()
            sendBroadcast(Intent(TactileOverlayService.ACTION_SAFETY_CHANGED).setPackage(packageName))
        }
        // Always return false so hardware volume controls still function normally.
        return false
    }

    override fun onInterrupt() = Unit
}
