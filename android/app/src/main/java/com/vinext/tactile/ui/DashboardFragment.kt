package com.vinext.tactile.ui

import android.Manifest
import android.content.Intent
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import java.lang.ref.WeakReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.vinext.tactile.BuildConfig
import com.vinext.tactile.R
import com.vinext.tactile.ViNextTactileApp
import com.vinext.tactile.core.ContextModeSwitcher
import com.vinext.tactile.core.ForegroundGameMonitor
import com.vinext.tactile.core.HardwareProfiler
import com.vinext.tactile.core.NativeTactileEngine
import com.vinext.tactile.core.NotificationPermissionGate
import com.vinext.tactile.core.HeatGuardHysteresis
import com.vinext.tactile.core.BatteryThermalWarningGate
import com.vinext.tactile.core.OtaUpdateChecker
import com.vinext.tactile.core.OtaUpdateManager
import com.vinext.tactile.core.SubstrateBridgeClient
import com.vinext.tactile.core.ThermalTelemetry
import com.vinext.tactile.core.ZeroShizukuFlushCoordinator
import com.vinext.tactile.service.TactileOverlayService

class DashboardFragment : Fragment() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var gauge: PressureGaugeView
    private lateinit var tvStatus: TextView
    private lateinit var tvSummary: TextView
    private lateinit var tvMezo: TextView
    private lateinit var tvBadge: TextView
    private lateinit var tvPluginStatus: TextView
    private lateinit var tvContextMode: TextView
    private lateinit var tvWasmStatus: TextView
    private lateinit var btnInstallPlugin: MaterialButton
    private lateinit var btnResetSafety: MaterialButton
    private lateinit var rvGames: RecyclerView
    private var profilePoints = 10
    private var otaWork: Job? = null
    private var appPicker: androidx.appcompat.app.AlertDialog? = null
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { refreshNotificationPermission() }

    private val telemetryRunnable = object : Runnable {
        override fun run() {
            refreshTelemetry()
            handler.postDelayed(this, 800L)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_dashboard, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val app = requireActivity().application as ViNextTactileApp
        val cfg = app.config
        val profile = HardwareProfiler.scan(requireContext(), cfg.detectedMaxPointers)

        profilePoints = profile.maxPointers
        view.findViewById<MaterialButton>(R.id.btn_notification_permission).setOnClickListener {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                    requireContext(), Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else openScreen(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().packageName))
        }
        refreshNotificationPermission()
        gauge = view.findViewById(R.id.pressure_gauge)
        tvStatus = view.findViewById(R.id.tv_shield_status)
        tvSummary = view.findViewById(R.id.tv_telemetry_summary)
        tvMezo = view.findViewById(R.id.tv_mezo_telemetry)
        tvBadge = view.findViewById(R.id.tv_profile_badge)
        tvPluginStatus = view.findViewById(R.id.tv_plugin_status)
        tvContextMode = view.findViewById(R.id.tv_context_mode)
        tvWasmStatus = view.findViewById(R.id.tv_wasm_status)
        btnInstallPlugin = view.findViewById(R.id.btn_install_plugin)

        OtaUpdateManager.loadBundledRules(requireContext())
        view.findViewById<MaterialButton>(R.id.btn_hot_swap_wasm).setOnClickListener {
            Toast.makeText(requireContext(), "Đang tải & xác minh chữ ký hậu lượng tử .vnm1...", Toast.LENGTH_SHORT).show()
            val appContext = requireContext().applicationContext
            runOta {
                val result = OtaUpdateManager.checkAndHotSwapRemote(appContext)
                Toast.makeText(requireContext(), result.message, Toast.LENGTH_LONG).show()
                refreshTelemetry()
            }
        }
        btnResetSafety = view.findViewById(R.id.btn_reset_safety)
        rvGames = view.findViewById(R.id.rv_games)

        tvBadge.text = if (profile.isReplacement5Pt) {
            "v${BuildConfig.VERSION_NAME} · ≤5 điểm · 35,8/36,2°C"
        } else {
            "v${BuildConfig.VERSION_NAME} · Pro-Gaming ${profile.refreshHz.toInt()}Hz"
        }

        val switchMaster = view.findViewById<MaterialSwitch>(R.id.switch_master)
        val switchRipple = view.findViewById<MaterialSwitch>(R.id.switch_ripple)
        switchMaster.isChecked = cfg.masterEnabled
        switchRipple.isChecked = cfg.rippleEnabled

        switchMaster.setOnCheckedChangeListener { _, isChecked ->
            cfg.masterEnabled = isChecked
            NativeTactileEngine.configureSafe(
                enabled = isChecked,
                featuresMask = cfg.featuresMask,
                deadBandPx = profile.recommendedDeadBandPx,
                predictionMs = profile.recommendedPredictionMs,
                palmMajorPx = profile.recommendedPalmMajorPx,
                maxTapRateCps = 15f,
            )
            if (isChecked) {
                TactileOverlayService.start(requireContext(), TactileOverlayService.ACTION_SYNC)
            } else {
                requireContext().stopService(
                    Intent(requireContext(), TactileOverlayService::class.java),
                )
            }
            refreshTelemetry()
        }

        switchRipple.setOnCheckedChangeListener { _, isChecked ->
            cfg.rippleEnabled = isChecked
            if (cfg.masterEnabled) {
                TactileOverlayService.start(requireContext(), TactileOverlayService.ACTION_SYNC)
            }
        }

        view.findViewById<MaterialButton>(R.id.btn_smart_preset).setOnClickListener {
            cfg.applySmartPreset(profile.isReplacement5Pt)
            NativeTactileEngine.configureSafe(
                enabled = cfg.masterEnabled,
                featuresMask = cfg.featuresMask,
                deadBandPx = profile.recommendedDeadBandPx,
                predictionMs = profile.recommendedPredictionMs,
                palmMajorPx = profile.recommendedPalmMajorPx,
                maxTapRateCps = 15f,
            )
            Toast.makeText(
                requireContext(),
                "Đã áp dụng: ${profile.profileTitle}",
                Toast.LENGTH_SHORT,
            ).show()
        }

        view.findViewById<MaterialButton>(R.id.btn_discharge_now).setOnClickListener {
            val owner = WeakReference(this)
            ZeroShizukuFlushCoordinator.execute(requireContext().applicationContext, manualTrigger = true) { out ->
                val fragment = owner.get()
                if (fragment?.viewLifecycleOwnerLiveData?.value?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true) {
                    fragment.context?.let { Toast.makeText(it, out.summary, Toast.LENGTH_SHORT).show() }
                    fragment.refreshTelemetry()
                }
            }
        }

        btnResetSafety.setOnClickListener {
            NativeTactileEngine.resetSafetySafe()
            Toast.makeText(requireContext(), "Đã khôi phục lá chắn an toàn", Toast.LENGTH_SHORT).show()
            refreshTelemetry()
        }

        btnInstallPlugin.setOnClickListener {
            val ctx = requireContext()
            if (SubstrateBridgeClient.isPluginInstalled(ctx)) {
                val launch = ctx.packageManager.getLaunchIntentForPackage(SubstrateBridgeClient.PLUGIN_PACKAGE)
                if (launch != null) {
                    openScreen(launch)
                    return@setOnClickListener
                }
            }
            openScreen(Intent(Intent.ACTION_VIEW, Uri.parse(SubstrateBridgeClient.PLUGIN_DOWNLOAD_URL)))
        }

        view.findViewById<MaterialButton>(R.id.btn_check_ota).setOnClickListener {
            Toast.makeText(requireContext(), "Đang kiểm tra bản phát hành GitHub...", Toast.LENGTH_SHORT).show()
            runOta {
                val info = OtaUpdateChecker.checkLatest()
                Toast.makeText(requireContext(), "Bản mới nhất: ${info.tagName} · ${info.pqVerifiedNote}", Toast.LENGTH_LONG).show()
            }
        }

        rvGames.layoutManager = LinearLayoutManager(requireContext())
        refreshGameList()

        view.findViewById<MaterialButton>(R.id.btn_add_app).setOnClickListener {
            appPicker?.dismiss()
            appPicker = AppPickerDialog.show(requireContext(), cfg.autoActivatePackages) { updated ->
                cfg.autoActivatePackages = updated
                refreshGameList()
                Toast.makeText(requireContext(), "Đã lưu ${updated.size} ứng dụng tự kích hoạt", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun runOta(block: suspend () -> Unit) {
        otaWork?.cancel()
        otaWork = viewLifecycleOwner.lifecycleScope.launch {
            try { withTimeout(20_000L) { block() } }
            catch (_: TimeoutCancellationException) {
                otaMessage("Hết thời gian kiểm tra GitHub; hãy thử lại sau")
            }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { otaMessage("Không đọc được GitHub Releases") }
        }
    }

    private fun otaMessage(text: String) {
        if (viewLifecycleOwnerLiveData.value?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true) {
            context?.let { Toast.makeText(it, text, Toast.LENGTH_SHORT).show() }
        }
    }

    override fun onStop() {
        otaWork?.cancel(); otaWork = null
        appPicker?.dismiss(); appPicker = null
        super.onStop()
    }

    override fun onDestroyView() {
        handler.removeCallbacks(telemetryRunnable)
        otaWork?.cancel(); otaWork = null
        appPicker?.dismiss(); appPicker = null
        rvGames.adapter = null
        super.onDestroyView()
    }

    private fun refreshGameList() {
        val ctx = context ?: return
        val cfg = (requireActivity().application as ViNextTactileApp).config
        val pm = ctx.packageManager
        val knownLabels = mapOf(
            "com.garena.game.kgvn" to "Liên Quân Mobile",
            "com.tencent.ig" to "PUBG Mobile",
            "com.dts.freefireth" to "Free Fire",
            "com.mobile.legends" to "Mobile Legends",
            "com.miHoYo.GenshinImpact" to "Genshin Impact",
            "com.riotgames.league.wildrift" to "Tốc Chiến (Wild Rift)",
        )
        val pkgs = (knownLabels.keys + cfg.autoActivatePackages).distinct().sorted()
        val gameItems = pkgs.map { pkg ->
            val label = knownLabels[pkg] ?: runCatching {
                val ai = pm.getApplicationInfo(pkg, 0)
                pm.getApplicationLabel(ai).toString()
            }.getOrDefault(pkg)
            label to pkg
        }
        rvGames.adapter = GameListAdapter(gameItems, cfg.autoActivatePackages) { pkg, checked ->
            val updated = cfg.autoActivatePackages.toMutableSet()
            if (checked) updated.add(pkg) else updated.remove(pkg)
            cfg.autoActivatePackages = updated
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPluginCard()
        refreshNotificationPermission()
        handler.post(telemetryRunnable)
    }

    override fun onPause() {
        handler.removeCallbacks(telemetryRunnable)
        super.onPause()
    }

    private fun refreshNotificationPermission() {
        val label = view?.findViewById<TextView>(R.id.tv_notification_permission) ?: return
        label.setText(if (NotificationPermissionGate.canPost(requireContext()))
            R.string.notification_permission_granted else R.string.notification_permission_missing)
    }

    private fun refreshPluginCard() {
        val ctx = context ?: return
        val installed = SubstrateBridgeClient.isPluginInstalled(ctx)
        val matched = SubstrateBridgeClient.hasMatchingSignature(ctx)
        when {
            installed && matched -> {
                tvPluginStatus.text = "Guard Plugin: Đã cài & khớp chữ ký SUBSTRATE_BRIDGE (Safe-Null Flush & Phím cứng sẵn sàng)"
                btnInstallPlugin.text = "Mở Guard Plugin (Kiểm tra trạng thái)"
            }
            installed && !matched -> {
                tvPluginStatus.text = "Guard Plugin: Cảnh báo — chữ ký APK không khớp với Core!"
                btnInstallPlugin.text = getString(R.string.install_plugin_btn)
            }
            else -> {
                tvPluginStatus.text = "Guard Plugin: Chưa cài — HeatGuard + Rollback; tự bảo vệ không chớp. Cần Plugin để gửi Safe-Null 1ms."
                btnInstallPlugin.text = getString(R.string.install_plugin_btn)
            }
        }
    }

    private fun refreshTelemetry() {
        val ctx = context ?: return
        val cfg = (requireActivity().application as ViNextTactileApp).config
        val reading = ThermalTelemetry.read(ctx)
        val snap = NativeTactileEngine.getTelemetrySnapshot()

        val icTemp = if (NativeTactileEngine.isNativeLoaded && snap.icTempC > 1f) snap.icTempC else reading.tempC
        gauge.bufferPressure = snap.bufferPressure
        gauge.icTempC = icTemp

        val bypass = snap.emergencyBypass || snap.watchdogOpen
        btnResetSafety.visibility = if (bypass) View.VISIBLE else View.GONE

        tvStatus.text = when {
            snap.emergencyBypass -> "Thoát hiểm khẩn cấp (Vol+ & Vol-)"
            snap.watchdogOpen -> "Watchdog 200ms đang mở (Fail-Open)"
            !cfg.masterEnabled -> getString(R.string.shield_paused)
            !TactileOverlayService.status.running -> "Lá chắn chưa chạy · kiểm tra quyền/hạn chế hệ thống"
            snap.afkActive -> "Chống AFK đang giữ sáng màn hình"
            TactileOverlayService.status.protection?.autoEco == true -> "Auto-Eco · Ripple/VSync dừng · kiểm tra theo trạng thái"
            snap.predictiveActive -> "ADPF ≥0,75 · Bảo vệ đón đầu (không chớp)"
            snap.heatHystEngaged -> "HeatGuard theo hồ sơ · Rollback/Plugin tùy chọn (không chớp)"
            else -> getString(R.string.shield_active)
        }

        val stateBytes = if (snap.stateSizeBytes > 0) "${snap.stateSizeBytes} B" else "N/A (JVM)"
        val totalBlocked = snap.droppedDuplicates + snap.droppedGhosts + snap.droppedPalms + snap.droppedMirrors
        tvSummary.text = String.format(
            "Pin: %.1f°C · IC: %.1f°C · Chặn: %d (Bóng ma: %d) · RAM: %s",
            reading.tempC,
            icTemp,
            totalBlocked,
            snap.droppedMirrors,
            stateBytes,
        )
        val thresholds = HeatGuardHysteresis.forPanel(profilePoints)
        val hystLabel = if (snap.heatHystEngaged) "KHÓA ≥${thresholds.engageTempC}°C"
            else "Siết từ ${thresholds.preheatTempC}°C; nhả <${thresholds.releaseTempC}°C"
        tvMezo.text = String.format(
            "MeZO: β=%.4f · τ=%.1fms (%d lần) · HeatGuard: %s · Lão hóa nhiệt ~%.2f×",
            snap.tunedBeta,
            snap.tunedTauMs,
            snap.mezoUpdates,
            hystLabel,
            BatteryThermalWarningGate.agingFactor(reading.tempC),
        )

        val liveFgPkg = if (!snap.zeroDrain) ForegroundGameMonitor.getForegroundPackage(ctx) else null
        val modePolicy = ContextModeSwitcher.resolve(
            screenOn = !snap.zeroDrain,
            foregroundPackage = liveFgPkg,
            allowlist = cfg.autoActivatePackages,
            userFeaturesMask = cfg.featuresMask,
            context = ctx,
        )
        tvContextMode.text = "Ngữ cảnh: ${modePolicy.mode.labelVi}"
        val wt = NativeTactileEngine.getWasmTelemetry()
        val mult = NativeTactileEngine.evalWasmFilterSafe(icTemp, 0.8f, profilePoints)
        tvWasmStatus.text = if (wt.activeVersion > 0) {
            "bo_loc_cam_ung.vn v${wt.activeVersion} · hash ${wt.hashPrefixHex.take(8)} · hệ số=${String.format("%.2f", mult)} · swap=${wt.swapCount} · reject=${wt.rejectCount} · fuelTrap=${wt.fuelTrips}"
        } else {
            "bo_loc_cam_ung.vn · Chưa nạp Wasm (JVM hoặc đang dùng lõi C11 dự phòng)"
        }
    }

    private fun openScreen(intent: Intent) {
        try { startActivity(intent) }
        catch (_: ActivityNotFoundException) {
            context?.let { Toast.makeText(it, "Không có ứng dụng/màn hình cài đặt xử lý yêu cầu này", Toast.LENGTH_SHORT).show() }
        } catch (_: SecurityException) {
            context?.let { Toast.makeText(it, "Hệ thống từ chối quyền mở màn hình này", Toast.LENGTH_SHORT).show() }
        }
    }

    private class GameListAdapter(
        private val items: List<Pair<String, String>>,
        private val selected: Set<String>,
        private val onToggle: (String, Boolean) -> Unit,
    ) : RecyclerView.Adapter<GameListAdapter.VH>() {

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val name: TextView = v.findViewById(R.id.tv_app_name)
            val pkg: TextView = v.findViewById(R.id.tv_app_pkg)
            val sw: MaterialSwitch = v.findViewById(R.id.switch_app_enabled)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_game_app, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val (label, pkg) = items[position]
            holder.name.text = label
            holder.pkg.text = pkg
            holder.sw.setOnCheckedChangeListener(null)
            holder.sw.isChecked = selected.contains(pkg)
            holder.sw.setOnCheckedChangeListener { _, isChecked -> onToggle(pkg, isChecked) }
        }

        override fun getItemCount(): Int = items.size
    }
}
