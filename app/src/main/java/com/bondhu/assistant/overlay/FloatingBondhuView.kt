package com.bondhu.assistant.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import com.bondhu.assistant.model.BondhuState
import kotlin.math.sin

/**
 * Ultra-lightweight native View rendering the exact same cute Bondhu mascot
 * inside the draggable floating bubble (zero Compose overhead on 4 GB RAM).
 */
class FloatingBondhuView(context: Context) : View(context) {
    private var state: BondhuState = BondhuState.IDLE
    private var countdownProgress: Float = 0f
    private var tick: Long = 0L

    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFFDF7") }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()

    private val animRunnable = object : Runnable {
        override fun run() {
            tick += 60L
            invalidate()
            if (isAttachedToWindow) {
                postDelayed(this, 60L)
            }
        }
    }

    fun updateState(newState: BondhuState, countdown: Float) {
        state = newState
        countdownProgress = countdown
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(animRunnable)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(animRunnable)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val bob = sin(tick / 420.0).toFloat() * (h * 0.025f)
        val cy = h * 0.54f + bob
        val r = w * 0.36f

        // Soft outer ring halo
        val accent = when (state) {
            BondhuState.LISTENING -> Color.parseColor("#1F7A7A")
            BondhuState.THINKING -> Color.parseColor("#F0962C")
            BondhuState.WORKING -> Color.parseColor("#4F9A58")
            BondhuState.SPEAKING -> Color.parseColor("#F0962C")
            BondhuState.CONFIRMING -> Color.parseColor("#E07A22")
            BondhuState.ERROR -> Color.parseColor("#D65146")
            else -> Color.parseColor("#E9A04A")
        }

        // Glow disc
        fillPaint.color = Color.argb(65, Color.red(accent), Color.green(accent), Color.blue(accent))
        canvas.drawCircle(cx, cy, w * 0.46f, fillPaint)

        // Smart Hybrid patience countdown ring
        if (state == BondhuState.LISTENING && countdownProgress > 0.02f) {
            val ringR = w * 0.44f
            rect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
            strokePaint.color = Color.parseColor("#F0962C")
            strokePaint.strokeWidth = w * 0.055f
            canvas.drawArc(rect, -90f, 360f * (1f - countdownProgress), false, strokePaint)
        }

        // Twin sprout leaves
        fillPaint.color = Color.parseColor("#5FB867")
        path.reset()
        path.moveTo(cx, cy - r * 0.90f)
        path.cubicTo(cx + r * 0.16f, cy - r * 1.45f, cx + r * 0.62f, cy - r * 1.38f, cx + r * 0.60f, cy - r * 0.98f)
        path.cubicTo(cx + r * 0.40f, cy - r * 0.78f, cx + r * 0.15f, cy - r * 0.78f, cx, cy - r * 0.90f)
        canvas.drawPath(path, fillPaint)

        fillPaint.color = Color.parseColor("#7FD182")
        path.reset()
        path.moveTo(cx, cy - r * 0.85f)
        path.cubicTo(cx - r * 0.14f, cy - r * 1.35f, cx - r * 0.54f, cy - r * 1.28f, cx - r * 0.52f, cy - r * 0.92f)
        path.cubicTo(cx - r * 0.34f, cy - r * 0.74f, cx - r * 0.12f, cy - r * 0.74f, cx, cy - r * 0.85f)
        canvas.drawPath(path, fillPaint)

        // Chubby cream face body
        rect.set(cx - r * 1.05f, cy - r * 0.88f, cx + r * 1.05f, cy + r * 0.88f)
        canvas.drawRoundRect(rect, r * 0.85f, r * 0.85f, bodyPaint)

        strokePaint.color = accent
        strokePaint.strokeWidth = w * 0.042f
        canvas.drawRoundRect(rect, r * 0.85f, r * 0.85f, strokePaint)

        // Rosy cheeks
        fillPaint.color = Color.parseColor("#66FF9A91")
        canvas.drawOval(cx - r * 0.78f, cy + r * 0.08f, cx - r * 0.42f, cy + r * 0.32f, fillPaint)
        canvas.drawOval(cx + r * 0.42f, cy + r * 0.08f, cx + r * 0.78f, cy + r * 0.32f, fillPaint)

        // Eyes
        val blink = (tick % 3600L) > 3420L && state != BondhuState.LISTENING
        val eyeColor = Color.parseColor("#3A2B24")
        val eyeY = cy - r * 0.10f
        if (blink) {
            strokePaint.color = eyeColor
            strokePaint.strokeWidth = w * 0.04f
            canvas.drawLine(cx - r * 0.56f, eyeY, cx - r * 0.28f, eyeY, strokePaint)
            canvas.drawLine(cx + r * 0.28f, eyeY, cx + r * 0.56f, eyeY, strokePaint)
        } else {
            fillPaint.color = eyeColor
            canvas.drawOval(cx - r * 0.55f, eyeY - r * 0.18f, cx - r * 0.27f, eyeY + r * 0.18f, fillPaint)
            canvas.drawOval(cx + r * 0.27f, eyeY - r * 0.18f, cx + r * 0.55f, eyeY + r * 0.18f, fillPaint)
            fillPaint.color = Color.WHITE
            canvas.drawCircle(cx - r * 0.45f, eyeY - r * 0.07f, r * 0.06f, fillPaint)
            canvas.drawCircle(cx + r * 0.37f, eyeY - r * 0.07f, r * 0.06f, fillPaint)
        }

        // Smile / talking mouth
        if (state == BondhuState.SPEAKING) {
            val open = r * (0.14f + 0.10f * sin(tick / 120.0).toFloat())
            fillPaint.color = Color.parseColor("#5A372B")
            canvas.drawOval(cx - r * 0.18f, cy + r * 0.18f - open / 2f, cx + r * 0.18f, cy + r * 0.18f + open, fillPaint)
        } else if (state == BondhuState.LISTENING) {
            strokePaint.color = accent
            strokePaint.strokeWidth = w * 0.036f
            canvas.drawOval(cx - r * 0.12f, cy + r * 0.14f, cx + r * 0.12f, cy + r * 0.36f, strokePaint)
        } else {
            strokePaint.color = eyeColor
            strokePaint.strokeWidth = w * 0.04f
            path.reset()
            path.moveTo(cx - r * 0.24f, cy + r * 0.18f)
            path.quadTo(cx, cy + r * 0.40f, cx + r * 0.24f, cy + r * 0.18f)
            canvas.drawPath(path, strokePaint)
        }
    }
}
