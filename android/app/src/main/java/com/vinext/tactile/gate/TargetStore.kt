package com.vinext.tactile.gate

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** A single preference entry makes import all-or-nothing (parse/validate before edit). */
data class LauncherSettings(val targets: List<ProtectedTarget> = emptyList(), val customApis: List<String> = emptyList())

class TargetStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("vpn_gate_v1", Context.MODE_PRIVATE)
    fun load(): LauncherSettings = decode(prefs.getString("settings", null) ?: EMPTY)
    fun save(settings: LauncherSettings) {
        val json = encode(settings)
        check(prefs.edit().putString("settings", json).commit()) { "Không lưu được cấu hình" }
    }
    fun importJson(json: String): LauncherSettings = decode(json).also { save(it) }
    fun exportJson(): String = encode(load())

    companion object {
        const val MAX_BYTES = 262_144
        const val MAX_TARGETS = 200
        const val EMPTY = "{\"version\":1,\"targets\":[],\"custom_apis\":[]}"
        private fun JSONObject.string(key: String) = (get(key) as? String)
            ?: throw IllegalArgumentException("Trường $key phải là chuỗi")

        fun decode(json: String): LauncherSettings {
            require(json.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "JSON vượt quá 256 KiB" }
            val root = JSONObject(json)
            require(root.get("version") == 1) { "Phiên bản JSON không hỗ trợ" }
            val array = root.getJSONArray("targets")
            require(array.length() <= MAX_TARGETS) { "Tối đa $MAX_TARGETS mục" }
            val targets = (0 until array.length()).map { index ->
                val o = array.getJSONObject(index)
                ProtectedTarget(o.string("id"), o.string("name"), o.string("target_type"),
                    o.string("target_value"), o.string("browser_pkg")).validated()
            }
            require(targets.map { it.id }.distinct().size == targets.size) { "ID mục trùng nhau" }
            val apiArray = root.getJSONArray("custom_apis")
            require(apiArray.length() <= 3) { "Tối đa 3 API tùy chỉnh" }
            val apis = (0 until apiArray.length()).map {
                val text = apiArray.get(it) as? String ?: throw IllegalArgumentException("API phải là chuỗi")
                SafeUrls.https(text, api = true)
            }
            require(apis.distinct().size == apis.size) { "API bị trùng" }
            return LauncherSettings(targets, apis)
        }

        fun encode(settings: LauncherSettings): String {
            val entries = JSONArray()
            require(settings.targets.size <= MAX_TARGETS && settings.customApis.size <= 3) { "Danh sách vượt giới hạn" }
            settings.targets.map { it.validated() }.forEach { t -> entries.put(JSONObject().put("id", t.id).put("name", t.name)
                .put("target_type", t.type).put("target_value", t.value).put("browser_pkg", t.browserPackage)) }
            val text = JSONObject().put("version", 1).put("targets", entries)
                .put("custom_apis", JSONArray(settings.customApis.map { SafeUrls.https(it, api = true) })).toString(2)
            decode(text) // One validation contract for UI, backup, and shortcuts.
            return text
        }
    }
}
