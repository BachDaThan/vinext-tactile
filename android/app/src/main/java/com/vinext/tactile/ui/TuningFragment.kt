package com.vinext.tactile.ui

import android.content.Intent
import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.vinext.tactile.BuildConfig
import com.vinext.tactile.R
import com.vinext.tactile.ViNextTactileApp
import com.vinext.tactile.core.ForegroundGameMonitor
import com.vinext.tactile.core.HardwareProfiler
import com.vinext.tactile.core.NativeTactileEngine
import com.vinext.tactile.core.ShizukuDisplayBridge
import com.vinext.tactile.core.SubstrateBridgeClient
import com.vinext.tactile.service.TactileOverlayService

class TuningFragment : Fragment() {

    private lateinit var tvHwReport: TextView
    private lateinit var tvShizukuStatus: TextView
    private lateinit var btnOverlay: MaterialButton
    private lateinit var btnPlugin: MaterialButton
    private lateinit var btnUsage: MaterialButton
    private lateinit var btnBattery: MaterialButton

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_tuning, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val app = requireActivity().application as ViNextTactileApp
        val cfg = app.config

        tvHwReport = view.findViewById(R.id.tv_hardware_report)
        tvShizukuStatus = view.findViewById(R.id.tv_shizuku_status)
        btnOverlay = view.findViewById(R.id.btn_perm_overlay)
        btnPlugin = view.findViewById(R.id.btn_perm_accessibility)
        btnUsage = view.findViewById(R.id.btn_perm_usage)
        btnBattery = view.findViewById(R.id.btn_perm_battery)

        val swOneEuro = view.findViewById<MaterialSwitch>(R.id.switch_one_euro)
        val swVsync = view.findViewById<MaterialSwitch>(R.id.switch_vsync_lock)
        val swMirror = view.findViewById<MaterialSwitch>(R.id.switch_ghost_mirror)
        val swMezo = view.findViewById<MaterialSwitch>(R.id.switch_mezo_tune)
        val swHeatHyst = view.findViewById<MaterialSwitch>(R.id.switch_heat_hyst)
        val swLif = view.findViewById<MaterialSwitch>(R.id.switch_lif)
        val swPalm = view.findViewById<MaterialSwitch>(R.id.switch_palm_wet)
        val swDischarge = view.findViewById<MaterialSwitch>(R.id.switch_discharge_btn)
        val swAfk = view.findViewById<MaterialSwitch>(R.id.switch_afk_guard)

        swOneEuro.isChecked = cfg.isFeatureEnabled(NativeTactileEngine.FEAT_ONE_EURO)
        swVsync.isChecked = cfg.isFeatureEnabled(NativeTactileEngine.FEAT_VSYNC_LOCK)
        swMirror.isChecked = cfg.isFeatureEnabled(NativeTactileEngine.FEAT_GHOST_MIRROR)
        swMezo.isChecked = cfg.isFeatureEnabled(NativeTactileEngine.FEAT_MEZO_TUNE)
        swHeatHyst.isChecked = cfg.isFeatureEnabled(NativeTactileEngine.FEAT_HEAT_HYST)
        swLif.isChecked = cfg.isFeatureEnabled(NativeTactileEngine.FEAT_LIF_FIFO)
        swPalm.isChecked = cfg.isFeatureEnabled(NativeTactileEngine.FEAT_PALM_WET)
        swDischarge.isChecked = cfg.floatingDischargeEnabled
        swAfk.isChecked = cfg.isFeatureEnabled(NativeTactileEngine.FEAT_AFK_GUARD)

        fun pushConfig() {
            val profile = HardwareProfiler.scan(requireContext(), cfg.detectedMaxPointers)
            NativeTactileEngine.configureSafe(
                enabled = cfg.masterEnabled,
                featuresMask = cfg.featuresMask,
                deadBandPx = profile.recommendedDeadBandPx,
                predictionMs = profile.recommendedPredictionMs,
                palmMajorPx = profile.recommendedPalmMajorPx,
                maxTapRateCps = 15f,
            )
            if (cfg.masterEnabled) {
                TactileOverlayService.start(requireContext(), TactileOverlayService.ACTION_SYNC)
            }
        }

        swOneEuro.setOnCheckedChangeListener { _, checked ->
            cfg.setFeatureEnabled(NativeTactileEngine.FEAT_ONE_EURO, checked)
            cfg.setFeatureEnabled(NativeTactileEngine.FEAT_PREDICTOR, checked)
            pushConfig()
        }
        swVsync.setOnCheckedChangeListener { _, checked ->
            cfg.setFeatureEnabled(NativeTactileEngine.FEAT_VSYNC_LOCK, checked)
            pushConfig()
        }
        swMirror.setOnCheckedChangeListener { _, checked ->
            cfg.setFeatureEnabled(NativeTactileEngine.FEAT_GHOST_MIRROR, checked)
            pushConfig()
        }
        swMezo.setOnCheckedChangeListener { _, checked ->
            cfg.setFeatureEnabled(NativeTactileEngine.FEAT_MEZO_TUNE, checked)
            pushConfig()
        }
        swHeatHyst.setOnCheckedChangeListener { _, checked ->
            cfg.setFeatureEnabled(NativeTactileEngine.FEAT_HEAT_HYST, checked)
            pushConfig()
        }
        swLif.setOnCheckedChangeListener { _, checked ->
            cfg.setFeatureEnabled(NativeTactileEngine.FEAT_LIF_FIFO, checked)
            pushConfig()
        }
        swPalm.setOnCheckedChangeListener { _, checked ->
            cfg.setFeatureEnabled(NativeTactileEngine.FEAT_PALM_WET, checked)
            pushConfig()
        }
        swDischarge.setOnCheckedChangeListener { _, checked ->
            cfg.floatingDischargeEnabled = checked
            pushConfig()
        }
        swAfk.setOnCheckedChangeListener { _, checked ->
            cfg.setFeatureEnabled(NativeTactileEngine.FEAT_AFK_GUARD, checked)
            pushConfig()
        }

        view.findViewById<MaterialButton>(R.id.btn_reset_mezo).setOnClickListener {
            NativeTactileEngine.resetMezoSafe()
            Toast.makeText(requireContext(), "Đã đặt lại β=0.012 và τ=15.0ms", Toast.LENGTH_SHORT).show()
        }

        view.findViewById<MaterialButton>(R.id.btn_multitouch_probe).setOnClickListener {
            openScreen(Intent(requireContext(), MultiTouchProbeActivity::class.java))
        }

        btnOverlay.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${requireContext().packageName}"),
            )
            openScreen(intent)
        }
        btnPlugin.setOnClickListener {
            val ctx = requireContext()
            if (SubstrateBridgeClient.isPluginInstalled(ctx)) {
                openScreen(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                openScreen(Intent(Intent.ACTION_VIEW, Uri.parse(SubstrateBridgeClient.PLUGIN_DOWNLOAD_URL)))
            }
        }
        btnUsage.setOnClickListener {
            openScreen(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        btnBattery.setOnClickListener {
            val intent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${requireContext().packageName}"),
            )
            openScreen(intent)
        }
        view.findViewById<MaterialButton>(R.id.btn_perm_shizuku).setOnClickListener {
            when {
                !ShizukuDisplayBridge.isShizukuInstalled(requireContext()) -> {
                    Toast.makeText(
                        requireContext(),
                        "Không cần Shizuku cho rollback/overlay; GuardPlugin là tùy chọn riêng",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                ShizukuDisplayBridge.hasShizukuPermission() -> {
                    cfg.shizukuPreferred = true
                    Toast.makeText(requireContext(), "Shizuku đã sẵn sàng (tùy chọn phụ)", Toast.LENGTH_SHORT).show()
                }
                else -> {
                    val sent = ShizukuDisplayBridge.requestShizukuPermission()
                    if (!sent) {
                        Toast.makeText(requireContext(), "Hãy mở app Shizuku và bật dịch vụ trước", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            refreshStatus()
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

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        val ctx = context ?: return
        val cfg = (requireActivity().application as ViNextTactileApp).config
        val r = HardwareProfiler.scan(ctx, cfg.detectedMaxPointers)

        tvHwReport.text = buildString {
            appendLine("ViNext Tactile v${BuildConfig.VERSION_NAME} (ABI 2)")
            appendLine("Android SDK: API ${r.sdkInt} (hỗ trợ 26–36)")
            appendLine("Màn hình: ${r.widthPx}×${r.heightPx} @ ${r.refreshHz.toInt()}Hz")
            appendLine("Đa điểm chạm: ${r.maxPointers} điểm (FIFO ước tính ${r.estimatedFifoBytes} B)")
            appendLine("Nhiệt độ pin: ${String.format("%.1f", r.batteryTempC)}°C · Dòng: ${r.batteryCurrentMa.toInt()} mA ${if (r.charging) "(Đang sạc)" else "(Xả)"}")
            append("Đề xuất: ${r.profileTitle}")
        }

        val hasOverlay = Settings.canDrawOverlays(ctx)
        val hasPlugin = SubstrateBridgeClient.hasMatchingSignature(ctx)
        val hasUsage = ForegroundGameMonitor.hasUsageStatsPermission(ctx)
        val pm = ctx.getSystemService(PowerManager::class.java)
        val ignoringBat = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            (pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true)

        btnOverlay.text = "${if (hasOverlay) "✓ " else ""}${getString(R.string.perm_overlay)}"
        btnPlugin.text = "${if (hasPlugin) "✓ " else ""}${getString(R.string.perm_accessibility)}"
        btnUsage.text = "${if (hasUsage) "✓ " else ""}${getString(R.string.perm_usage)}"
        btnBattery.text = "${if (ignoringBat) "✓ " else ""}${getString(R.string.perm_battery)}"

        tvShizukuStatus.text = when {
            hasPlugin -> "Zero-Shizuku 3 tầng: Safe-Null 1ms (Plugin) + Đảo cực OLED 33ms + HeatGuard ≤5 điểm: 35,8/36,2/<35°C; OEM: 37/38,5/<36,5°C"
            ShizukuDisplayBridge.hasShizukuPermission() -> "Đang có Shizuku UID 2000 (tùy chọn phụ) + Đảo cực OLED 33ms"
            else -> "Zero-Shizuku: Rollback C11; pulse 33ms cần quyền Overlay, Safe-Null 1ms cần GuardPlugin"
        }
    }
}
