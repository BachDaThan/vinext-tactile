package com.vinext.tactile.gate

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import com.vinext.tactile.R
import com.vinext.tactile.ui.VpnGateActivity

object TargetLauncher {
    fun gateIntent(context: Context, target: ProtectedTarget): Intent = target.validated().putInto(
        Intent(context, VpnGateActivity::class.java).setAction(Intent.ACTION_VIEW))

    fun pin(context: Context, target: ProtectedTarget): Boolean {
        val item = target.validated()
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return false
        if (!manager.isRequestPinShortcutSupported) return false
        val shortcut = ShortcutInfo.Builder(context, "vpn-${item.id}").setShortLabel(item.name.take(40))
            .setLongLabel(item.name).setIcon(Icon.createWithResource(context, R.drawable.ic_discharge))
            .setIntent(gateIntent(context, item)).build()
        return manager.requestPinShortcut(shortcut, null)
    }

    /** Only a validated target is used; caller must still enforce the current gate state. */
    fun destinationIntent(context: Context, target: ProtectedTarget): Intent {
        val item = target.validated()
        if (item.type == ProtectedTarget.APP) {
            return context.packageManager.getLaunchIntentForPackage(item.value)
                ?: throw IllegalArgumentException("App không có màn hình khởi chạy hoặc đã bị gỡ")
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(item.value)).addCategory(Intent.CATEGORY_BROWSABLE)
        if (item.browserPackage.isNotEmpty()) {
            intent.setPackage(item.browserPackage)
            require(intent.resolveActivity(context.packageManager) != null) {
                "Trình duyệt đã chọn không khả dụng; hãy sửa mục trong Core"
            }
        }
        return intent
    }
}
