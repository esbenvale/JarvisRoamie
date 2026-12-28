package com.example.jarvisroamie

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.max

/** A lightweight, dependency-free bar/line chart for AI-generated numeric answers. */
class GraphView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val labels = mutableListOf<String>()
    private val values = mutableListOf<Double>()

    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF31516B.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF18354D.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00D4FF.toInt()
        style = Paint.Style.FILL
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00E676.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFB8D4E8.toInt()
        textSize = 28f
        textAlign = Paint.Align.CENTER
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 26f
        textAlign = Paint.Align.CENTER
    }

    var primaryColor: Int = 0xFF00D4FF.toInt()
        set(value) {
            field = value
            barPaint.color = value
            invalidate()
        }

    init {
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun setData(newLabels: List<String>, newValues: List<Double>) {
        val count = minOf(newLabels.size, newValues.size, 12)
        labels.clear()
        values.clear()
        for (index in 0 until count) {
            val value = newValues[index]
            if (!value.isFinite()) continue
            labels.add(newLabels.getOrNull(index).orEmpty().take(24).ifBlank { "Item ${index + 1}" })
            values.add(value)
        }
        contentDescription = values.indices.joinToString("; ") { index ->
            "${labels[index]}: ${formatValue(values[index])}"
        }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = (220 * resources.displayMetrics.density).toInt()
        setMeasuredDimension(
            resolveSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(max(desiredHeight, suggestedMinimumHeight), heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (values.isEmpty() || width <= 0 || height <= 0) return

        val density = resources.displayMetrics.density
        val left = 56f * density
        val right = width - 20f * density
        val top = 30f * density
        val bottom = height - 58f * density
        if (right <= left || bottom <= top) return

        val minValue = values.minOrNull() ?: 0.0
        val maxValue = values.maxOrNull() ?: 0.0
        val includeZero = minValue < 0 || maxValue > 0
        val rawMin = if (includeZero) minOf(0.0, minValue) else minValue
        val rawMax = if (includeZero) maxOf(0.0, maxValue) else maxValue
        val padding = if (rawMax == rawMin) maxOf(1.0, abs(rawMax) * 0.2) else (rawMax - rawMin) * 0.12
        val minimum = rawMin - padding
        val maximum = rawMax + padding
        val range = if (maximum == minimum) 1.0 else maximum - minimum

        fun yFor(value: Double): Float =
            bottom - ((value - minimum) / range * (bottom - top)).toFloat()

        // Horizontal guides make the chart readable without external libraries.
        repeat(4) { index ->
            val y = top + (bottom - top) * index / 3f
            canvas.drawLine(left, y, right, y, gridPaint)
        }
        canvas.drawLine(left, top, left, bottom, axisPaint)
        canvas.drawLine(left, bottom, right, bottom, axisPaint)

        val slot = (right - left) / values.size
        val barWidth = (slot * 0.52f).coerceAtMost(70f * density)
        val zeroY = yFor(0.0).coerceIn(top, bottom)
        val points = mutableListOf<Float>()

        values.forEachIndexed { index, value ->
            val centerX = left + slot * index + slot / 2f
            val valueY = yFor(value)
            val barTop = minOf(zeroY, valueY)
            val barBottom = maxOf(zeroY, valueY)
            val bar = RectF(
                centerX - barWidth / 2f,
                barTop,
                centerX + barWidth / 2f,
                maxOf(barTop + 2f, barBottom)
            )
            canvas.drawRect(bar, barPaint)
            points.add(centerX)
            points.add(valueY)

            val displayValue = formatValue(value)
            val valueYLabel = (valueY - 10f * density).coerceAtLeast(labelPaint.textSize + 4f)
            canvas.drawText(displayValue, centerX, valueYLabel, valuePaint)

            val label = labels[index]
            val labelY = bottom + 30f * density
            canvas.drawText(label, centerX, labelY, labelPaint)
        }

        if (points.size >= 4) {
            val path = android.graphics.Path()
            for (index in 0 until values.size) {
                val x = points[index * 2]
                val y = points[index * 2 + 1]
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, linePaint)
            for (index in 0 until values.size) {
                canvas.drawCircle(points[index * 2], points[index * 2 + 1], 5f * density, pointPaint)
            }
        }
    }

    private fun formatValue(value: Double): String {
        if (value % 1.0 == 0.0) return value.toLong().toString()
        return String.format(java.util.Locale.ROOT, "%.2f", value).trimEnd('0').trimEnd('.')
    }
}
