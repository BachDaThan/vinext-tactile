package com.vinext.tactile.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import androidx.input.motionprediction.MotionEventPredictor
import com.vinext.tactile.core.NativeTactileEngine

/**
 * Lightweight glowing trajectory visualizer with Choreographer VSync-Locked Extrapolation.
 * Supplies exact upcoming display VSync timestamp (us) into the C11 1€ engine so flick
 * predictions land precisely at scanout time with zero overshoot and zero per-frame heap alloc.
 */
class TouchRippleOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr), Choreographer.FrameCallback {

    private val trailCapacity = 32
    private val xs = FloatArray(trailCapacity)
    private val ys = FloatArray(trailCapacity)
    private var count = 0
    private var head = 0
    private var predX = -1f
    private var predY = -1f
    private var lastTouchMs = 0L

    @Volatile
    private var nextVsyncUs: Long = 0L
    private var vsyncRunning = false
    var renderingEnabled = true
        private set
    val isVsyncRunning: Boolean get() = vsyncRunning
    private var framePeriodUs = 16667L

    private val outBuf = FloatArray(8)
    private val path = Path()
    private val predictor: MotionEventPredictor? = try {
        MotionEventPredictor.newInstance(this)
    } catch (_: Throwable) {
        null
    }

    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 7f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = 0xAA38BDF8.toInt()
    }

    private val predPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xDDE0F2FE.toInt()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        framePeriodUs = (1_000_000f / (display?.refreshRate ?: 60f).coerceIn(30f, 240f)).toLong()
        startVsyncIfNeeded()
    }

    override fun onDetachedFromWindow() {
        vsyncRunning = false
        Choreographer.getInstance().removeFrameCallback(this)
        super.onDetachedFromWindow()
    }

    fun setRenderingEnabled(enabled: Boolean) {
        renderingEnabled = enabled
        setWillNotDraw(!enabled)
        if (!enabled) {
            vsyncRunning = false
            Choreographer.getInstance().removeFrameCallback(this)
            count = 0
            predX = -1f
            predY = -1f
        } else startVsyncIfNeeded()
    }

    private fun startVsyncIfNeeded() {
        if (renderingEnabled && isAttachedToWindow && !vsyncRunning) {
            vsyncRunning = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!renderingEnabled || !vsyncRunning) return
        nextVsyncUs = (frameTimeNanos / 1000L) + framePeriodUs
        if (vsyncRunning) {
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun recordMotionEvent(event: MotionEvent) {
        if (!renderingEnabled) return
        try {
            predictor?.record(event)
        } catch (_: RuntimeException) {
            // Optional predictor: the native filter still processes the event.
        } catch (_: LinkageError) {
            // OEM lacks the platform predictor implementation.
        }
        val tsUs = SystemClock.elapsedRealtimeNanos() / 1000L
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> 0
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> 1
            MotionEvent.ACTION_CANCEL -> 3
            else -> 2
        }
        val decision = NativeTactileEngine.processTouchSafe(
            timestampUs = tsUs,
            pointerId = event.getPointerId(event.actionIndex),
            action = action,
            x = event.x,
            y = event.y,
            pressure = event.pressure,
            touchMajor = event.touchMajor,
            outBuf = outBuf,
            nextVsyncUs = nextVsyncUs,
        )
        if (decision == NativeTactileEngine.DECISION_PASS) {
            xs[head] = outBuf[2]
            ys[head] = outBuf[3]
            head = (head + 1) % trailCapacity
            if (count < trailCapacity) count++
            predX = outBuf[4]
            predY = outBuf[5]

            val platformPrediction = try {
                predictor?.predict()
            } catch (_: RuntimeException) {
                null
            } catch (_: LinkageError) {
                null
            }
            platformPrediction?.let { predicted ->
                predX = (predX + predicted.x) * 0.5f
                predY = (predY + predicted.y) * 0.5f
                predicted.recycle()
            }
            lastTouchMs = SystemClock.uptimeMillis()
            postInvalidateOnAnimation()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!renderingEnabled) return
        super.onDraw(canvas)
        val age = SystemClock.uptimeMillis() - lastTouchMs
        if (count < 2 || age > 900L) return

        val fade = (1f - age / 900f).coerceIn(0f, 1f)
        trailPaint.alpha = (180f * fade).toInt()
        predPaint.alpha = (225f * fade).toInt()

        path.reset()
        val start = if (count < trailCapacity) 0 else head
        for (i in 0 until count) {
            val idx = (start + i) % trailCapacity
            if (i == 0) path.moveTo(xs[idx], ys[idx]) else path.lineTo(xs[idx], ys[idx])
        }
        canvas.drawPath(path, trailPaint)

        if (predX >= 0f && predY >= 0f) {
            canvas.drawCircle(predX, predY, 10f, predPaint)
        }
        postInvalidateOnAnimation()
    }
}
