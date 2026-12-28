package com.example.jarvisroamie

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

// ============================================================================
// CUSTOM ORB
// ============================================================================

class JarvisAvatarView(context: Context) : View(context) {

    enum class State { IDLE, LISTENING, THINKING, SPEAKING }
    enum class PointDir { NONE, TOP, BOTTOM, LEFT, RIGHT }

    var state: State = State.IDLE
        set(value) {
            field = value
            invalidate()
        }

    var pointDir: PointDir = PointDir.NONE
        set(value) {
            field = value
            invalidate()
        }

    var character: OrbCharacter = OrbCharacter.ARC_REACTOR
        set(value) {
            field = value
            invalidate()
        }

    var theme: JarvisTheme = JarvisTheme.JARVIS_BLUE
        set(value) {
            field = value
            invalidate()
        }

    private var pulse = 0f
    private var spin = 0f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val pointerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#FFAB00")
    }

    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 3000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()

        addUpdateListener {
            spin = it.animatedValue as Float
            pulse = (
                sin(Math.toRadians(spin * 2.0)).toFloat() + 1f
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

    private fun stateColor(): Int = when (state) {
        State.IDLE -> Color.parseColor(theme.primary)
        State.LISTENING -> Color.parseColor("#FF1744")
        State.THINKING -> Color.parseColor("#FFAB00")
        State.SPEAKING -> Color.parseColor("#00E676")
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val centerX = width / 2f
        val centerY = height / 2f
        val radius = minOf(width, height) * 0.38f
        val color = stateColor()

        when (character) {
            OrbCharacter.ARC_REACTOR ->
                drawArcReactor(canvas, centerX, centerY, radius, color)

            OrbCharacter.HAL_EYE ->
                drawHalEye(canvas, centerX, centerY, radius, color)

            OrbCharacter.CUTE_BOT ->
                drawCuteBot(canvas, centerX, centerY, radius, color)

            OrbCharacter.PULSE_DOT ->
                drawPulseDot(canvas, centerX, centerY, radius, color)

            OrbCharacter.TRIANGLE ->
                drawTriangle(canvas, centerX, centerY, radius, color)
        }

        if (pointDir != PointDir.NONE) {
            drawPointer(canvas, centerX, centerY, radius)
        }
    }

    private fun drawArcReactor(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        radius: Float,
        color: Int
    ) {
        fillPaint.color = color
        fillPaint.alpha = (50 + pulse * 60).toInt()
        canvas.drawCircle(
            centerX, centerY, radius * 1.2f, fillPaint
        )

        fillPaint.color = Color.parseColor(theme.background)
        fillPaint.alpha = 230
        canvas.drawCircle(centerX, centerY, radius, fillPaint)

        strokePaint.color = color
        strokePaint.strokeWidth = 5f

        canvas.save()
        canvas.rotate(spin, centerX, centerY)
        canvas.drawArc(
            centerX - radius * 0.85f,
            centerY - radius * 0.85f,
            centerX + radius * 0.85f,
            centerY + radius * 0.85f,
            0f, 100f, false, strokePaint
        )
        canvas.drawArc(
            centerX - radius * 0.85f,
            centerY - radius * 0.85f,
            centerX + radius * 0.85f,
            centerY + radius * 0.85f,
            180f, 100f, false, strokePaint
        )
        canvas.restore()

        canvas.save()
        canvas.rotate(-spin * 0.7f, centerX, centerY)
        strokePaint.strokeWidth = 3f
        strokePaint.alpha = 160
        canvas.drawArc(
            centerX - radius * 0.65f,
            centerY - radius * 0.65f,
            centerX + radius * 0.65f,
            centerY + radius * 0.65f,
            40f, 80f, false, strokePaint
        )
        canvas.drawArc(
            centerX - radius * 0.65f,
            centerY - radius * 0.65f,
            centerX + radius * 0.65f,
            centerY + radius * 0.65f,
            220f, 80f, false, strokePaint
        )
        canvas.restore()

        fillPaint.color = color
        fillPaint.alpha = 255
        canvas.drawCircle(
            centerX,
            centerY,
            radius * (0.30f + pulse * 0.08f),
            fillPaint
        )
    }

    private fun drawHalEye(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        radius: Float,
        color: Int
    ) {
        val eyeColor = if (state == State.IDLE) {
            Color.parseColor("#FF1744")
        } else {
            color
        }

        fillPaint.color = eyeColor
        fillPaint.alpha = (80 + pulse * 80).toInt()
        canvas.drawCircle(
            centerX, centerY, radius * 1.1f, fillPaint
        )

        fillPaint.color = Color.parseColor("#1A0000")
        fillPaint.alpha = 240
        canvas.drawCircle(
            centerX, centerY, radius * 0.85f, fillPaint
        )

        fillPaint.color = eyeColor
        fillPaint.alpha = 255
        canvas.drawCircle(
            centerX,
            centerY,
            radius * (0.45f + pulse * 0.10f),
            fillPaint
        )

        fillPaint.color = Color.BLACK
        fillPaint.alpha = 200
        canvas.drawCircle(
            centerX, centerY, radius * 0.18f, fillPaint
        )
    }

    private fun drawCuteBot(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        radius: Float,
        color: Int
    ) {
        fillPaint.color = color
        fillPaint.alpha = (60 + pulse * 50).toInt()
        canvas.drawCircle(
            centerX, centerY, radius * 1.1f, fillPaint
        )

        fillPaint.color = Color.parseColor(theme.panel)
        fillPaint.alpha = 240
        canvas.drawCircle(
            centerX, centerY, radius * 0.9f, fillPaint
        )

        fillPaint.color = Color.WHITE
        fillPaint.alpha = 255
        val eyeOffset = radius * 0.3f
        val eyeRadius = radius * 0.14f

        canvas.drawCircle(
            centerX - eyeOffset,
            centerY - radius * 0.1f,
            eyeRadius,
            fillPaint
        )
        canvas.drawCircle(
            centerX + eyeOffset,
            centerY - radius * 0.1f,
            eyeRadius,
            fillPaint
        )

        fillPaint.color = color
        fillPaint.alpha = 255
        canvas.drawCircle(
            centerX - eyeOffset,
            centerY - radius * 0.1f,
            eyeRadius * 0.5f,
            fillPaint
        )
        canvas.drawCircle(
            centerX + eyeOffset,
            centerY - radius * 0.1f,
            eyeRadius * 0.5f,
            fillPaint
        )

        strokePaint.color = color
        strokePaint.strokeWidth = 3f
        strokePaint.alpha = 200
        canvas.drawArc(
            centerX - radius * 0.25f,
            centerY + radius * 0.05f,
            centerX + radius * 0.25f,
            centerY + radius * 0.35f,
            0f, 180f, false, strokePaint
        )
    }

    private fun drawPulseDot(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        radius: Float,
        color: Int
    ) {
        fillPaint.color = color
        fillPaint.alpha = (30 + pulse * 40).toInt()
        canvas.drawCircle(
            centerX,
            centerY,
            radius * (1f + pulse * 0.3f),
            fillPaint
        )

        fillPaint.alpha = (80 + pulse * 80).toInt()
        canvas.drawCircle(
            centerX,
            centerY,
            radius * (0.5f + pulse * 0.15f),
            fillPaint
        )

        fillPaint.alpha = 255
        canvas.drawCircle(
            centerX,
            centerY,
            radius * (0.2f + pulse * 0.05f),
            fillPaint
        )
    }

    private fun drawTriangle(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        radius: Float,
        color: Int
    ) {
        fillPaint.color = color
        fillPaint.alpha = (40 + pulse * 50).toInt()
        canvas.drawCircle(
            centerX, centerY, radius * 1.1f, fillPaint
        )

        strokePaint.color = color
        strokePaint.strokeWidth = 4f
        strokePaint.alpha = 220

        canvas.save()
        canvas.rotate(spin, centerX, centerY)

        val path = Path()
        for (index in 0..2) {
            val angle = Math.toRadians((index * 120 - 90).toDouble())
            val x = centerX + radius * 0.75f * cos(angle).toFloat()
            val y = centerY + radius * 0.75f * sin(angle).toFloat()

            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }

        path.close()
        canvas.drawPath(path, strokePaint)
        canvas.restore()

        fillPaint.color = color
        fillPaint.alpha = 255
        canvas.drawCircle(
            centerX, centerY, radius * 0.15f, fillPaint
        )
    }

    private fun drawPointer(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        radius: Float
    ) {
        val bounce = pulse * 12f
        val distance = radius * 1.3f + bounce
        val size = 18f
        val path = Path()

        when (pointDir) {
            PointDir.TOP -> {
                path.moveTo(centerX, centerY - distance - size)
                path.lineTo(
                    centerX - size, centerY - distance + 5f
                )
                path.lineTo(
                    centerX + size, centerY - distance + 5f
                )
            }

            PointDir.BOTTOM -> {
                path.moveTo(centerX, centerY + distance + size)
                path.lineTo(
                    centerX - size, centerY + distance - 5f
                )
                path.lineTo(
                    centerX + size, centerY + distance - 5f
                )
            }

            PointDir.LEFT -> {
                path.moveTo(centerX - distance - size, centerY)
                path.lineTo(
                    centerX - distance + 5f, centerY - size
                )
                path.lineTo(
                    centerX - distance + 5f, centerY + size
                )
            }

            PointDir.RIGHT -> {
                path.moveTo(centerX + distance + size, centerY)
                path.lineTo(
                    centerX + distance - 5f, centerY - size
                )
                path.lineTo(
                    centerX + distance - 5f, centerY + size
                )
            }

            PointDir.NONE -> return
        }

        path.close()
        canvas.drawPath(path, pointerPaint)
    }
}
