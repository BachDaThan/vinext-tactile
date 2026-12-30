package com.vinext.tactile.ui

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.vinext.tactile.R
import com.vinext.tactile.gate.DeviceGateState
import com.vinext.tactile.gate.GateEnvironment
import com.vinext.tactile.gate.GatePolicy
import com.vinext.tactile.gate.GateSession
import com.vinext.tactile.gate.GateScanTask
import com.vinext.tactile.gate.ProtectedTarget
import com.vinext.tactile.gate.ProxyStatus
import com.vinext.tactile.gate.TargetLauncher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A point-in-time pre-flight check, NOT a VPN, packet firewall or background monitor. */
class VpnGateActivity : AppCompatActivity() {
    private var target: ProtectedTarget? = null
    private var checkedNetwork: Network? = null
    private val session = GateSession()
    private var scan: Job? = null
    private var deadline: Job? = null
    private var expiry: Job? = null
    private var task: GateScanTask? = null
    private var registered = false
    private var resumed = false
    private lateinit var confirm: MaterialButton
    private lateinit var warningOverride: MaterialSwitch
    private val connectivity get() = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = networkChanged()
        override fun onLost(network: Network) {
            if (network == checkedNetwork) invalidate("VPN/kết nối đã mất; hãy Quét lại")
        }
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = networkChanged()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setFinishOnTouchOutside(false)
        setContentView(R.layout.activity_vpn_gate)
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.9f).toInt())
        target = ProtectedTarget.fromIntent(intent)
        confirm = findViewById(R.id.confirm_open)
        confirm.isSaveEnabled = false
        confirm.isEnabled = false
        warningOverride = findViewById(R.id.override_warnings)
        warningOverride.isSaveEnabled = false
        warningOverride.isChecked = false
        warningOverride.setOnCheckedChangeListener { _, _ -> render(GateEnvironment.read(this)) }
        findViewById<TextView>(R.id.gate_title).text = target?.let { "Kiểm tra · ${it.name}" } ?: "Mục tiêu không hợp lệ"
        findViewById<TextView>(R.id.gate_destination).text = target?.let {
            "Đích: ${it.value}" + if (it.type == ProtectedTarget.WEB) "\nTrình duyệt: ${it.browserPackage.ifEmpty { "Mặc định" }}" else ""
        } ?: "Không có đích hợp lệ"
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                Toast.makeText(this@VpnGateActivity, "Dùng nút Chưa xong / Thoát để đóng", Toast.LENGTH_SHORT).show()
            }
        })
        findViewById<View>(R.id.exit_gate).setOnClickListener { finishAffinity() }
        findViewById<View>(R.id.refresh_gate).setOnClickListener { refresh() }
        findViewById<View>(R.id.open_vpn).setOnClickListener {
            val proton = runCatching { packageManager.getLaunchIntentForPackage("ch.protonvpn.android") }.getOrNull()
            openSettings(proton ?: Intent(Settings.ACTION_VPN_SETTINGS))
        }
        findViewById<View>(R.id.open_date_settings).setOnClickListener { openSettings(Intent(Settings.ACTION_DATE_SETTINGS)) }
        findViewById<View>(R.id.open_location_settings).setOnClickListener { openSettings(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
        confirm.setOnClickListener { launchIfVerified() }
    }

    override fun onStart() {
        super.onStart()
        registered = runCatching {
            connectivity.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
            true
        }.getOrDefault(false)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        refresh() // Returning from VPN/settings or recreation never reuses an approval/override.
    }

    override fun onPause() {
        resumed = false
        invalidate("Màn hình đã tạm dừng; cần quét lại")
        super.onPause()
    }

    override fun onStop() {
        invalidate("Màn hình đã dừng; cần quét lại")
        if (registered) runCatching { connectivity.unregisterNetworkCallback(callback) }
        registered = false
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (::confirm.isInitialized) {
            if (hasFocus && resumed) render(GateEnvironment.read(this)) else confirm.isEnabled = false
        }
    }

    private fun networkChanged() {
        val previous = checkedNetwork ?: return
        val now = GateEnvironment.read(this)
        if (now.network != previous || !now.vpn) invalidate("VPN/kết nối đã đổi; hãy Quét lại")
    }

    private fun invalidate(message: String) {
        session.invalidate()
        checkedNetwork = null
        scan?.cancel(); scan = null
        deadline?.cancel(); deadline = null
        expiry?.cancel(); expiry = null
        task?.close(); task = null
        if (::confirm.isInitialized) {
            confirm.isEnabled = false
            warningOverride.isChecked = false
            diagnostics(message)
            render(GateEnvironment.read(this))
        }
    }

    private fun refresh() {
        invalidate("Đang quét…")
        if (!resumed) return
        val initial = GateEnvironment.read(this)
        checkedNetwork = initial.network
        render(initial)
        if (target == null) { diagnostics("Dữ liệu lối tắt không hợp lệ. Xóa và ghim lại từ Core."); return }
        if (!registered) { diagnostics("Không đăng ký được giám sát kết nối; cổng vẫn khóa."); return }
        val network = initial.network
        if (!initial.vpn || network == null) {
            diagnostics("Bật VPN rồi Quét lại. Chưa gửi yêu cầu kiểm IP trên kết nối không VPN.")
            return
        }
        val ticket = session.begin(network.networkHandle)
        val operation = GateScanTask(applicationContext, network)
        task = operation
        // UI deadline is independent of blocking OS DNS. A late worker cannot publish its result.
        deadline = lifecycleScope.launch {
            delay(20_000L)
            if (session.isCurrent(ticket)) invalidate("Hết 20 giây kiểm tra; hãy Quét lại")
        }
        scan = lifecycleScope.launch {
            try {
                val reply = operation.await()
                if (!session.isCurrent(ticket) || !resumed) return@launch
                val current = GateEnvironment.read(this@VpnGateActivity)
                if (current.network != network || !current.vpn) {
                    invalidate("Kết nối đổi trong lúc kiểm tra; hãy Quét lại")
                    return@launch
                }
                if (!session.accept(ticket, current.network?.networkHandle, reply.evidence, SystemClock.elapsedRealtime())) return@launch
                deadline?.cancel(); deadline = null
                diagnostics(reply.attempts.joinToString("\n").ifEmpty { "Không có kết quả IP hợp lệ" })
                render(current)
                expiry = lifecycleScope.launch {
                    delay(GateSession.TTL_MS)
                    if (session.isCurrent(ticket)) invalidate("Kết quả hết hạn sau 60 giây; hãy Quét lại")
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                if (session.isCurrent(ticket)) invalidate("Không đọc được cấu hình/kết quả IP; cổng vẫn khóa")
            } finally {
                operation.close()
                if (task === operation) task = null
            }
        }
    }

    private fun mayOpen(now: DeviceGateState): Boolean = target != null && resumed && registered &&
        session.mayOpen(now.network?.networkHandle, now.facts(null), warningOverride.isChecked, SystemClock.elapsedRealtime())

    private fun row(id: Int, ok: Boolean, text: String) {
        findViewById<TextView>(id).text = "${if (ok) "✅" else "❌"} $text"
    }

    private fun render(now: DeviceGateState) {
        val ip = session.evidence
        row(R.id.criterion_vpn, now.vpn, "1. Kết nối VPN: ${if (now.vpn) "Đang bật" else "Chưa có VPN trên mạng hiện tại"}")
        row(R.id.criterion_country, ip != null && GatePolicy.supported(ip.country),
            "2. Quốc gia IP: ${ip?.country ?: "Chưa xác định"}${ip?.let { " · ${it.source}" } ?: ""}")
        row(R.id.criterion_proxy, ip?.proxy == ProxyStatus.CLEAN, "3. Proxy: " + when (ip?.proxy) {
            ProxyStatus.CLEAN -> "false (API báo không proxy)"
            ProxyStatus.DETECTED -> "true — bị khóa kể cả bật ngoại lệ"
            else -> "N/A — API không có dữ liệu; KHÔNG đồng nghĩa sạch"
        })
        row(R.id.criterion_timezone, now.timeZoneOk, "4. Múi giờ: ${now.timeZoneDescription} · phải khác VN/UTC+7")
        row(R.id.criterion_gps, now.locationOff == true, "5. GPS / định vị mạng: " + when (now.locationOff) {
            true -> "Đã tắt cả hai provider"; false -> "Đang bật"; null -> "Không đọc được trạng thái"
        })
        confirm.isEnabled = hasWindowFocus() && mayOpen(now)
    }

    private fun launchIfVerified() {
        val current = GateEnvironment.read(this)
        val item = target ?: return
        // Recheck local facts, exact VPN Network and TTL at click, not just the last render.
        if (!hasWindowFocus() || !mayOpen(current)) { refresh(); return }
        confirm.isEnabled = false
        try {
            startActivity(TargetLauncher.destinationIntent(this, item))
            session.invalidate()
            finish()
        } catch (_: Exception) {
            diagnostics("Không mở được đích/không có App xử lý. Hãy xóa và thêm lại mục hoặc trình duyệt trong Core.")
            render(current)
        }
    }

    private fun openSettings(intent: Intent) {
        try { startActivity(intent) }
        catch (_: Exception) { diagnostics("Thiết bị không có màn hình cài đặt/ứng dụng này") }
    }
    private fun diagnostics(text: String) { findViewById<TextView>(R.id.gate_diagnostics).text = text }
}
