package com.vinext.tactile.ui

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.vinext.tactile.R
import com.vinext.tactile.core.HardwareProfiler
import com.vinext.tactile.core.InstalledAppCatalog
import com.vinext.tactile.gate.LauncherSettings
import com.vinext.tactile.gate.ProtectedTarget
import com.vinext.tactile.gate.SafeUrls
import com.vinext.tactile.gate.SafJsonBackup
import com.vinext.tactile.gate.TargetLauncher
import com.vinext.tactile.gate.TargetStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

/** UI-only launcher: no service, alarm, broadcast subscription or background polling. */
class MainActivity : AppCompatActivity() {
    private lateinit var store: TargetStore
    private lateinit var adapter: ProtectedTargetAdapter
    private val edits = Mutex()
    private var settings = LauncherSettings()
    private val foregroundWork = mutableSetOf<Job>()
    private val dialogs = mutableSetOf<AlertDialog>()

    private val exportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) work {
            val localStore = store
            val json = withContext(Dispatchers.IO) { localStore.exportJson() }
            SafJsonBackup.write(applicationContext, uri, json)
            toast("Đã xuất JSON")
        }
    }
    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work {
            val json = SafJsonBackup.read(applicationContext, uri)
            val parsed = withContext(Dispatchers.IO) { TargetStore.decode(json) }
            MaterialAlertDialogBuilder(this@MainActivity).setTitle("Thay thế danh sách?")
                .setMessage("Nhập ${parsed.targets.size} mục và ${parsed.customApis.size} API. Danh sách hiện tại sẽ được thay thế toàn bộ. Lối tắt cũ giữ đích cũ; ghim lại nếu bạn đổi đích.")
                .setNegativeButton("Hủy", null).setPositiveButton("Nhập") { _, _ ->
                    work {
                        settings = edits.withLock { withContext(Dispatchers.IO) { store.importJson(json) } }
                        render()
                        toast("Đã nhập JSON")
                    }
                }.showManaged()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = TargetStore(this)
        val root = findViewById<View>(R.id.launcher_root)
        val padding = (16 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(padding + bars.left, padding + bars.top, padding + bars.right, padding + bars.bottom)
            insets
        }
        adapter = ProtectedTargetAdapter(
            open = { startActivity(TargetLauncher.gateIntent(this, it)) },
            pin = { target -> runCatching { TargetLauncher.pin(this, target) }.fold(
                { sent -> toast(if (sent) "Đã gửi yêu cầu ghim; hãy xác nhận trên launcher" else "Launcher không hỗ trợ ghim lối tắt") },
                { toast("Không gửi được yêu cầu ghim") }) },
            remove = { target -> MaterialAlertDialogBuilder(this).setTitle("Xóa ${target.name}?")
                .setMessage("Lối tắt đã ghim vẫn giữ dữ liệu cũ; xóa riêng trên màn hình chính nếu cần.")
                .setNegativeButton("Hủy", null).setPositiveButton("Xóa") { _, _ ->
                    modify { current -> current.copy(targets = current.targets.filterNot { it.id == target.id }) }
                }.showManaged() },
        )
        findViewById<RecyclerView>(R.id.target_list).also {
            it.layoutManager = LinearLayoutManager(this)
            it.adapter = adapter
        }
        findViewById<View>(R.id.add_target).setOnClickListener {
            MaterialAlertDialogBuilder(this).setTitle("+ Thêm mục mới")
                .setItems(arrayOf("Thêm URL Web", "Thêm App đã cài")) { _, which ->
                    if (which == 0) addWeb() else addApp()
                }.showManaged()
        }
        findViewById<View>(R.id.custom_api_settings).setOnClickListener { configureApis() }
        findViewById<View>(R.id.export_targets).setOnClickListener {
            MaterialAlertDialogBuilder(this).setTitle("Xuất JSON không mã hóa")
                .setMessage("Tệp có tên/đích App, Web và URL API (có thể chứa khóa API). Chỉ lưu ở nơi bạn tin cậy.")
                .setNegativeButton("Hủy", null).setPositiveButton("Chọn nơi lưu") { _, _ -> exportFile.launch("vinext-gate-backup.json") }.showManaged()
        }
        findViewById<View>(R.id.import_targets).setOnClickListener { importFile.launch(arrayOf("application/json", "text/plain")) }
    }

    override fun onResume() {
        super.onResume()
        val report = HardwareProfiler.scan(this)
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val percent = if (scale > 0 && level >= 0) "${level * 100 / scale}%" else "N/A"
        findViewById<TextView>(R.id.hardware_summary).text = String.format(Locale.getDefault(),
            "Pin %s · %.1f°C · %.0f mA · %s\n%d × %d · %.0f Hz · API %d",
            percent, report.batteryTempC, report.batteryCurrentMa, if (report.charging) "Đang sạc" else "Không sạc",
            report.widthPx, report.heightPx, report.refreshHz, report.sdkInt)
        work {
            settings = edits.withLock { withContext(Dispatchers.IO) { store.load() } }
            render()
        }
    }

    private fun render() {
        adapter.submitList(settings.targets.toList())
        findViewById<View>(R.id.empty_targets).visibility = if (settings.targets.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun modify(change: (LauncherSettings) -> LauncherSettings) = work {
        settings = edits.withLock { withContext(Dispatchers.IO) { change(store.load()).also { store.save(it) } } }
        render()
    }

    private fun addWeb() = work {
        val browsers = withContext(Dispatchers.IO) { InstalledAppCatalog.browsers(applicationContext) }
        val box = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 8, 32, 8) }
        val name = EditText(this@MainActivity).apply { hint = "Tên (ví dụ Muse AI)"; maxLines = 1 }
        val url = EditText(this@MainActivity).apply { hint = "https://muse.ai"; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI }
        val browser = Spinner(this@MainActivity).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Trình duyệt mặc định") + browsers.map { "${it.label} (${it.packageName})" })
        }
        box.addView(name); box.addView(url); box.addView(browser)
        validatedDialog("Thêm URL Web", box) {
            val pkg = if (browser.selectedItemPosition == 0) "" else browsers[browser.selectedItemPosition - 1].packageName
            val target = ProtectedTarget.create(name.text.toString(), ProtectedTarget.WEB, url.text.toString(), pkg)
            modify { it.copy(targets = it.targets + target) }
        }
    }

    private fun addApp() = work {
        val apps = withContext(Dispatchers.IO) { InstalledAppCatalog.loadLaunchableApps(applicationContext) }
        if (apps.isEmpty()) { toast("Không thấy App có màn hình khởi chạy"); return@work }
        MaterialAlertDialogBuilder(this@MainActivity).setTitle("Chọn App đã cài")
            .setItems(apps.map { "${it.label}\n${it.packageName}" }.toTypedArray()) { _, index ->
                runCatching {
                    val app = apps[index]
                    val label = app.label.filterNot { it.isISOControl() }.trim().ifEmpty { app.packageName }.take(120)
                    val target = ProtectedTarget.create(label, ProtectedTarget.APP, app.packageName)
                    modify { it.copy(targets = it.targets + target) }
                }.onFailure { toast("Không thêm được App có dữ liệu không hợp lệ") }
            }.setNegativeButton("Hủy", null).showManaged()
    }

    private fun configureApis() {
        val input = EditText(this).apply { minLines = 3; maxLines = 6; setText(settings.customApis.joinToString("\n")) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(32, 8, 32, 8)
            addView(TextView(context).apply { text = "Tối đa 3 URL HTTPS, mỗi dòng một API, sau 4 tầng mặc định. JSON: country_code (chuỗi), proxy (boolean tùy chọn). API nhận IP của bạn; không nhập URL chứa bí mật nếu định xuất backup." })
            addView(input)
        }
        validatedDialog(getString(R.string.custom_api_title), box) {
            val apis = input.text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.map { SafeUrls.https(it, api = true) }.toList()
            require(apis.size <= 3 && apis.distinct().size == apis.size) { "Tối đa 3 URL khác nhau" }
            modify { it.copy(customApis = apis) }
        }
    }

    private fun validatedDialog(title: String, view: View, save: () -> Unit) {
        val dialog = MaterialAlertDialogBuilder(this).setTitle(title).setView(view)
            .setNegativeButton("Hủy", null).setPositiveButton("Lưu", null).showManaged()
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            runCatching { save() }.onSuccess { dialog.dismiss() }.onFailure { toast(it.message ?: "Dữ liệu không hợp lệ") }
        }
    }

    override fun onStop() {
        foregroundWork.toList().forEach { it.cancel() }
        dialogs.toList().forEach { it.dismiss() }
        super.onStop()
    }

    private fun MaterialAlertDialogBuilder.showManaged(): AlertDialog {
        val dialog = create()
        dialogs.add(dialog)
        dialog.setOnDismissListener { dialogs.remove(dialog) }
        dialog.show()
        return dialog
    }

    private fun work(block: suspend () -> Unit) = lifecycleScope.launch {
        try { block() } catch (cancel: CancellationException) { throw cancel }
        catch (_: org.json.JSONException) { toast("JSON/cấu hình không hợp lệ; dữ liệu hiện tại chưa thay đổi") }
        catch (error: IllegalArgumentException) { toast(error.message ?: "Dữ liệu không hợp lệ") }
        catch (_: Exception) { toast("Không thực hiện được thao tác. Kiểm tra quyền truy cập tệp/dung lượng và thử lại.") }
    }.also { job ->
        foregroundWork.add(job)
        job.invokeOnCompletion { foregroundWork.remove(job) }
    }
    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
