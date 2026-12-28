package com.example.jarvisroamie

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

// ============================================================================
// OG J.A.R.V.I.S. HUD VIEW
// ============================================================================

class JarvisHudView(context: Context) : View(context) {

    private var spin = 0f
    private var pulse = 0f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val smallTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    var batteryPercent = 0
    var timeText = ""
    var storageText = ""
    var ramText = ""
    var networkText = ""

    var theme: JarvisTheme = JarvisTheme.JARVIS_BLUE
        set(value) {
            field = value
            invalidate()
        }

    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 8000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()

        addUpdateListener {
            spin = it.animatedValue as Float
            pulse = (
                sin(Math.toRadians(spin * 3.0)).toFloat() + 1f
                ) / 2f
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val centerX = width / 2f
        val centerY = height / 2f
        val radius = minOf(width, height) * 0.42f
        val primary = Color.parseColor(theme.primary)

        strokePaint.color = primary
        strokePaint.strokeWidth = 2f
        strokePaint.alpha = 80

        for (index in 0 until 60) {
            val angle = Math.toRadians((index * 6).toDouble())
            val tickLength = if (index % 5 == 0) {
                radius * 0.1f
            } else {
                radius * 0.05f
            }

            canvas.drawLine(
                centerX + (radius - tickLength) * cos(angle).toFloat(),
                centerY + (radius - tickLength) * sin(angle).toFloat(),
                centerX + radius * cos(angle).toFloat(),
                centerY + radius * sin(angle).toFloat(),
                strokePaint
            )
        }

        strokePaint.strokeWidth = 3f
        strokePaint.alpha = (100 + pulse * 80).toInt()

        canvas.save()
        canvas.rotate(spin, centerX, centerY)
        canvas.drawArc(
            centerX - radius, centerY - radius,
            centerX + radius, centerY + radius,
            0f, 70f, false, strokePaint
        )
        canvas.drawArc(
            centerX - radius, centerY - radius,
            centerX + radius, centerY + radius,
            120f, 40f, false, strokePaint
        )
        canvas.drawArc(
            centerX - radius, centerY - radius,
            centerX + radius, centerY + radius,
            200f, 90f, false, strokePaint
        )
        canvas.restore()

        val innerRadius = radius * 0.78f
        strokePaint.strokeWidth = 2f
        strokePaint.alpha = (60 + pulse * 50).toInt()

        canvas.save()
        canvas.rotate(-spin * 1.3f, centerX, centerY)
        canvas.drawArc(
            centerX - innerRadius,
            centerY - innerRadius,
            centerX + innerRadius,
            centerY + innerRadius,
            30f, 100f, false, strokePaint
        )
        canvas.drawArc(
            centerX - innerRadius,
            centerY - innerRadius,
            centerX + innerRadius,
            centerY + innerRadius,
            210f, 60f, false, strokePaint
        )
        canvas.restore()

        strokePaint.strokeWidth = 1.5f
        strokePaint.alpha = 80
        canvas.drawCircle(
            centerX, centerY, radius * 0.55f, strokePaint
        )

        fillPaint.color = primary
        fillPaint.alpha = (20 + pulse * 30).toInt()
        canvas.drawCircle(
            centerX, centerY, radius * 0.44f, fillPaint
        )

        fillPaint.alpha = (60 + pulse * 60).toInt()
        canvas.drawCircle(
            centerX, centerY, radius * 0.19f, fillPaint
        )

        fillPaint.alpha = 200
        for (index in 0 until 3) {
            val angle = Math.toRadians(
                (spin * 2 + index * 120).toDouble()
            )
            canvas.drawCircle(
                centerX + innerRadius * cos(angle).toFloat(),
                centerY + innerRadius * sin(angle).toFloat(),
                4f,
                fillPaint
            )
        }

        smallTextPaint.color = primary
        smallTextPaint.alpha = 160
        smallTextPaint.textSize = minOf(width, height) * 0.04f

        textPaint.color = primary
        textPaint.textSize = minOf(width, height) * 0.055f

        canvas.drawText(
            timeText,
            centerX,
            centerY - radius + 20f,
            textPaint
        )
        canvas.drawText(
            "$batteryPercent%",
            centerX,
            centerY + radius - 8f,
            textPaint
        )
        canvas.drawText(
            networkText,
            centerX - radius + 10f,
            centerY,
            smallTextPaint
        )
        canvas.drawText(
            storageText,
            centerX + radius - 10f,
            centerY - 10f,
            smallTextPaint
        )
        canvas.drawText(
            ramText,
            centerX + radius - 10f,
            centerY + 14f,
            smallTextPaint
        )
    }
}

