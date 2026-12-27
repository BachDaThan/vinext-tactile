package com.vinext.tactile.plugin

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Signature-locked BroadcastReceiver accepting commands exclusively from
 * com.vinext.tactile (signed with the identical PKCS12 release keystore).
 */
class SubstrateBridgeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TactileAccessibilityService.ACTION_SAFE_NULL_FLUSH) return
        val svc = TactileAccessibilityService.instance ?: return
        val w = intent.getIntExtra(TactileAccessibilityService.EXTRA_WIDTH, 1080)
        val h = intent.getIntExtra(TactileAccessibilityService.EXTRA_HEIGHT, 2400)
        svc.performSafeNullFlush(w, h)
    }
}
