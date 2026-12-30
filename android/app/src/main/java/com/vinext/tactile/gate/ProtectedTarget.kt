package com.vinext.tactile.gate

import android.content.Intent
import java.util.UUID

/** No arbitrary Intent URI/component/flags can enter the launcher through a backup or shortcut. */
data class ProtectedTarget(
    val id: String,
    val name: String,
    val type: String,
    val value: String,
    val browserPackage: String = "",
) {
    fun validated(): ProtectedTarget {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "ID mục không hợp lệ" }
        require(name.trim().length in 1..120 && name.none { it.isISOControl() }) { "Tên phải có 1–120 ký tự" }
        require(type == WEB || type == APP) { "Loại mục không hợp lệ" }
        val cleanValue = if (type == WEB) SafeUrls.https(value) else packageName(value)
        val browser = if (browserPackage.isBlank()) "" else packageName(browserPackage)
        require(type == WEB || browser.isEmpty()) { "Mục App không có trình duyệt" }
        require(cleanValue != "com.vinext.tactile") { "Không thể tạo lối tắt vòng về Core" }
        return copy(name = name.trim(), value = cleanValue, browserPackage = browser)
    }

    fun putInto(intent: Intent): Intent = validated().let { item ->
        intent.putExtra("target_id", item.id).putExtra("target_name", item.name)
            .putExtra("target_type", item.type).putExtra("target_value", item.value)
            .putExtra("browser_pkg", item.browserPackage)
    }

    companion object {
        const val WEB = "web"
        const val APP = "app"
        fun create(name: String, type: String, value: String, browser: String = "") =
            ProtectedTarget(UUID.randomUUID().toString(), name, type, value, browser).validated()

        fun fromIntent(intent: Intent): ProtectedTarget? = runCatching {
            ProtectedTarget(intent.getStringExtra("target_id") ?: UUID.randomUUID().toString(),
                intent.getStringExtra("target_name") ?: "Mục được bảo vệ",
                intent.getStringExtra("target_type") ?: "", intent.getStringExtra("target_value") ?: "",
                intent.getStringExtra("browser_pkg") ?: "").validated()
        }.getOrNull()

        fun packageName(value: String): String {
            require(value.length <= 255 && value.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"))) {
                "Tên gói Android không hợp lệ"
            }
            return value
        }
    }
}
