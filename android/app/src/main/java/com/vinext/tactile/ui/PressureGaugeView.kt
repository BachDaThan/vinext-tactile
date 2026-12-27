package com.vinext.tactile.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.vinext.tactile.R

/**
 * Custom glowing circular gauge displaying real-time FIFO buffer pressure
 * and PINO-predicted display IC temperature (Green / Yellow / Red).
 */
class PressureGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var bufferPressure: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var icTempC: Float = 30f
        set(value) {
            field = value
            invalidate()
        }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(context, R.color.vt_stroke)
    }

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        alpha = 72
    }

    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = ContextCompat.getColor(context, R.color.vt_on_surface)
        isFakeBoldText = true
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = ContextCompat.getColor(context, R.color.vt_on_surface_variant)
    }

    private val oval = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val size = minOf(w, h)
        if (size <= 16f) return

        val strokeW = size * 0.085f
        val pad = strokeW * 1.1f
        oval.set(
            (w - size) / 2f + pad,
            (h - size) / 2f + pad,
            (w + size) / 2f - pad,
            (h + size) / 2f - pad,
        )

        val statusColor = when {
            bufferPressure >= 0.78f || icTempC >= 40f ->
                ContextCompat.getColor(context, R.color.vt_status_danger)
            bufferPressure >= 0.45f || icTempC >= 37f ->
                ContextCompat.getColor(context, R.color.vt_status_warn)
            else ->
                ContextCompat.getColor(context, R.color.vt_status_ok)
        }

        trackPaint.strokeWidth = strokeW
        canvas.drawArc(oval, 135f, 270f, false, trackPaint)

        // Blend pressure & thermal load into sweep arc so gauge responds immediately
        val thermalLoad = ((icTempC - 28f) / 16f).coerceIn(0f, 1f)
        val visualLoad = maxOf(bufferPressure, thermalLoad * 0.85f).coerceIn(0.04f, 1f)
        val sweep = 270f * visualLoad

        glowPaint.strokeWidth = strokeW * 1.9f
        glowPaint.color = statusColor
        glowPaint.alpha = 56
        canvas.drawArc(oval, 135f, sweep, false, glowPaint)

        arcPaint.strokeWidth = strokeW
        arcPaint.color = statusColor
        canvas.drawArc(oval, 135f, sweep, false, arcPaint)

        val cx = w / 2f
        val cy = h / 2f
        valuePaint.textSize = size * 0.19f
        canvas.drawText(String.format("%.1f°C", icTempC), cx, cy + size * 0.03f, valuePaint)

        labelPaint.textSize = size * 0.075f
        val pct = (bufferPressure * 100f).toInt()
        canvas.drawText("FIFO $pct%", cx, cy + size * 0.15f, labelPaint)
    }
}
