package com.vinext.tactile.plugin

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Minimal zero-dependency status screen for the Guard Plugin APK.
 */
class PluginStatusActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        val active = TactileAccessibilityService.instance != null
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
            setBackgroundColor(0xFF0B1120.toInt())
        }
        val title = TextView(this).apply {
            text = "ViNext Tactile Guard Plugin v$version"
            textSize = 20f
            setTextColor(0xFFF1F5F9.toInt())
        }
        val status = TextView(this).apply {
            text = if (active) {
                "Trạng thái: Đã bật (Safe-Null Flush & Phím cứng Vol+/Vol- sẵn sàng)"
            } else {
                "Trạng thái: Chưa bật quyền Hỗ trợ cho Guard Plugin"
            }
            textSize = 14f
            setTextColor(0xFF38BDF8.toInt())
            setPadding(0, 24, 0, 32)
        }
        val btn = Button(this).apply {
            text = "Mở cài đặt Hỗ trợ (Accessibility)"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        root.addView(title)
        root.addView(status)
        root.addView(btn)
        setContentView(root)
    }
}
