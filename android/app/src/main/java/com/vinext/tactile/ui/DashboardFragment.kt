package com.vinext.tactile.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.vinext.tactile.R
import com.vinext.tactile.ViNextTactileApp
import com.vinext.tactile.core.HardwareProfiler
import com.vinext.tactile.core.NativeTactileEngine
import com.vinext.tactile.core.ShizukuDisplayBridge
import com.vinext.tactile.core.ThermalTelemetry
import com.vinext.tactile.service.TactileOverlayService

class DashboardFragment : Fragment() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var gauge: PressureGaugeView
    private lateinit var tvStatus: TextView
    private lateinit var tvSummary: TextView
    private lateinit var tvBadge: TextView
    private lateinit var btnResetSafety: MaterialButton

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

        gauge = view.findViewById(R.id.pressure_gauge)
        tvStatus = view.findViewById(R.id.tv_shield_status)
        tvSummary = view.findViewById(R.id.tv_telemetry_summary)
        tvBadge = view.findViewById(R.id.tv_profile_badge)
        btnResetSafety = view.findViewById(R.id.btn_reset_safety)

        tvBadge.text = if (profile.isReplacement5Pt) {
            "0-Root · Hồ sơ ≤5 điểm chạm"
        } else {
            "0-Root · Pro-Gaming ${profile.refreshHz.toInt()}Hz"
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
                requireContext().startService(
                    Intent(requireContext(), TactileOverlayService::class.java)
                        .setAction(TactileOverlayService.ACTION_STOP),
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
            ShizukuDisplayBridge.triggerDischarge(150L) { res ->
                val msg = when (res) {
                    is ShizukuDisplayBridge.DischargeResult.HardwarePulse ->
                        "Đã xả tụ phần cứng ${res.durationMs}ms qua Shizuku"
                    is ShizukuDisplayBridge.DischargeResult.SoftRollback ->
                        res.reason
                }
                Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
            }
        }

        btnResetSafety.setOnClickListener {
            NativeTactileEngine.resetSafetySafe()
            Toast.makeText(requireContext(), "Đã khôi phục lá chắn an toàn", Toast.LENGTH_SHORT).show()
            refreshTelemetry()
        }

        // Game auto-activation allowlist
        val rv = view.findViewById<RecyclerView>(R.id.rv_games)
        rv.layoutManager = LinearLayoutManager(requireContext())
        val gameItems = listOf(
            "Liên Quân Mobile" to "com.garena.game.kgvn",
            "PUBG Mobile" to "com.tencent.ig",
            "Free Fire" to "com.dts.freefireth",
            "Mobile Legends" to "com.mobile.legends",
            "Genshin Impact" to "com.miHoYo.GenshinImpact",
            "Tốc Chiến (Wild Rift)" to "com.riotgames.league.wildrift",
        )
        rv.adapter = GameListAdapter(gameItems, cfg.autoActivatePackages) { pkg, checked ->
            val updated = cfg.autoActivatePackages.toMutableSet()
            if (checked) updated.add(pkg) else updated.remove(pkg)
            cfg.autoActivatePackages = updated
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(telemetryRunnable)
    }

    override fun onPause() {
        handler.removeCallbacks(telemetryRunnable)
        super.onPause()
    }

    private fun refreshTelemetry() {
        val ctx = context ?: return
        val cfg = (requireActivity().application as ViNextTactileApp).config
        val reading = ThermalTelemetry.read(ctx)
        val snap = NativeTactileEngine.getTelemetrySnapshot()

        val icTemp = if (snap.icTempC > 1f) snap.icTempC else reading.tempC
        gauge.bufferPressure = snap.bufferPressure
        gauge.icTempC = icTemp

        val bypass = snap.emergencyBypass || snap.watchdogOpen
        btnResetSafety.visibility = if (bypass) View.VISIBLE else View.GONE

        tvStatus.text = when {
            snap.emergencyBypass -> "Thoát hiểm khẩn cấp (Vol+ & Vol-)"
            snap.watchdogOpen -> "Watchdog 200ms đang mở (Fail-Open)"
            !cfg.masterEnabled -> getString(R.string.shield_paused)
            snap.afkActive -> "Chống AFK đang giữ sáng màn hình"
            else -> getString(R.string.shield_active)
        }

        val stateBytes = if (snap.stateSizeBytes > 0) "${snap.stateSizeBytes} B" else "N/A (JVM)"
        tvSummary.text = String.format(
            "Pin: %.1f°C · IC dự báo: %.1f°C · Chặn nhiễu: %d · RAM lõi: %s",
            reading.tempC,
            icTemp,
            snap.droppedDuplicates + snap.droppedGhosts + snap.droppedPalms,
            stateBytes,
        )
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
