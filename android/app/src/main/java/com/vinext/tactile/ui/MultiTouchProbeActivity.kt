package com.vinext.tactile.ui

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.vinext.tactile.R
import com.vinext.tactile.ViNextTactileApp
import com.vinext.tactile.core.HardwareProfiler
import com.vinext.tactile.core.NativeTactileEngine

/**
 * Interactive multi-touch diagnostic screen that records the peak simultaneous
 * hardware touch pointers to classify <=5-point replacement vs 10-point OEM panels.
 */
class MultiTouchProbeActivity : AppCompatActivity() {

    private var peakPointers = 0

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        (application as ViNextTactileApp).initializeTactile()
        setContentView(R.layout.activity_multitouch_probe)
        findViewById<View>(R.id.probe_root).fitSystemBars()

        val tvResult = findViewById<TextView>(R.id.tv_probe_result)
        val surface = findViewById<FrameLayout>(R.id.probe_touch_surface)
        val btnSave = findViewById<MaterialButton>(R.id.btn_probe_save).apply { isEnabled = false }

        surface.setOnTouchListener { _, event ->
            val current = when (event.actionMasked) {
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 0
                else -> event.pointerCount
            }
            if (current > peakPointers) {
                peakPointers = current
                btnSave.isEnabled = true
            }
            val type = if (peakPointers <= 5) {
                "Màn linh kiện (≤5 điểm) — Đề xuất chế độ Cứu nguy FIFO"
            } else {
                "Màn zin (≥6–10 điểm) — Đề xuất chế độ Pro-Gaming"
            }
            tvResult.text = "Đang chạm: $current · Đỉnh ghi nhận: $peakPointers điểm\n$type"
            true
        }

        btnSave.setOnClickListener {
            if (peakPointers == 0) return@setOnClickListener
            val saved = peakPointers.coerceIn(1, 10)
            val cfg = (application as ViNextTactileApp).config
            cfg.detectedMaxPointers = saved
            val profile = HardwareProfiler.scan(this, saved)
            cfg.applySmartPreset(profile.isReplacement5Pt)
            NativeTactileEngine.initSafe(
                profile = profile.profileCode,
                width = profile.widthPx.toFloat(),
                height = profile.heightPx.toFloat(),
                refreshHz = profile.refreshHz,
                statusBarPx = profile.statusBarPx,
                navBarPx = profile.navBarPx,
                maxPointers = profile.maxPointers,
                fifoBytes = profile.estimatedFifoBytes,
            )
            NativeTactileEngine.configureSafe(cfg.masterEnabled, cfg.featuresMask,
                profile.recommendedDeadBandPx, profile.recommendedPredictionMs, profile.recommendedPalmMajorPx, 15f)
            Toast.makeText(this, "Đã lưu hồ sơ: $saved điểm chạm", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
