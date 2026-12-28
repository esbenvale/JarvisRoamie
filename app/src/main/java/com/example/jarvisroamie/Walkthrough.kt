// SPDX-License-Identifier: AGPL-3.0-only
// snap() and the 0-1000 grid are adapted from KenKaiii/Roamies for Android.
package com.example.jarvisroamie

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/** Snap a model's box to the best overlapping real control of a similar size. */
fun snap(box: Rect, controls: List<Rect>): Rect {
    if (box.isEmpty) return box
    val area = box.width().toDouble() * box.height().toDouble()
    if (area <= 0.0) return box
    var best = box
    var bestFit = 0.35
    for (control in controls) {
        if (control.isEmpty) continue
        val other = control.width().toDouble() * control.height().toDouble()
        if (other <= 0.0 || other / area !in 0.4..2.5) continue
        val overlap = Rect()
        if (!overlap.setIntersect(box, control)) continue
        val shared = overlap.width().toDouble() * overlap.height().toDouble()
        val union = area + other - shared
        if (union <= 0.0) continue
        val fit = shared / union
        if (fit > bestFit) {
            bestFit = fit
            best = control
        }
    }
    return best
}

private class LoopView(context: android.content.Context, private val target: Rect) : View(context) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.CYAN
        style = Paint.Style.STROKE
        strokeWidth = 8f
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        val at = IntArray(2)
        getLocationOnScreen(at)
        val loop = RectF(target)
        loop.offset(-at[0].toFloat(), -at[1].toFloat())
        loop.inset(-24f, -24f)
        canvas.drawOval(loop, pen)
    }
}

/** Labelled controls from application windows, including while the orb has focus. */
fun appControls(service: AccessibilityService): List<Pair<String, Rect>> {
    return if (service is JarvisAccessibilityService) {
        service.readScreenElements(400).map { it.label to it.bounds }
    } else emptyList()
}

fun startPointing(command: String): Boolean {
    val target = Commands.parsePointTarget(command) ?: return false
    val service = JarvisAccessibilityService.instance ?: return false
    Guide.clear()
    Handler(Looper.getMainLooper()).postDelayed({
        val hits = appControls(service).filter { it.first.contains(target, true) }
        val hit = hits.firstOrNull { it.first.equals(target, true) }
            ?: hits.minByOrNull { it.first.length }
        Guide.show(
            service,
            hit?.second,
            if (hit != null) "Right here: ${hit.first}" else "I can't see '$target' on this screen.",
            null
        )
    }, 350L)
    return true
}

object Guide {
    private val views = mutableListOf<View>()

    fun clear() {
        val service = JarvisAccessibilityService.instance
        val manager = service?.getSystemService(WindowManager::class.java)
        views.forEach { view ->
            try { manager?.removeView(view) } catch (_: Exception) { }
        }
        views.clear()
    }

    fun show(service: AccessibilityService, box: Rect?, message: String, goal: String?) {
        clear()
        val manager = service.getSystemService(WindowManager::class.java) ?: return
        fun params(width: Int, height: Int, flags: Int) = WindowManager.LayoutParams(
            width,
            height,
            overlayType(),
            flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        if (box != null && !box.isEmpty) {
            val controls = appControls(service).map { it.second }
            val loop = LoopView(service, snap(box, controls))
            manager.addView(loop, params(-1, -1,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS))
            views.add(loop)
        }
        val panel = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xF0061820.toInt())
            setPadding(24, 16, 24, 16)
        }
        panel.addView(TextView(service).apply {
            text = message
            textSize = 16f
            setTextColor(Color.WHITE)
        })
        if (goal != null) {
            panel.addView(Button(service).apply {
                text = "Next step"
                setOnClickListener {
                    clear()
                    startScreenExplain(service, "walk me through $goal")
                }
            })
        }
        panel.addView(Button(service).apply {
            text = "Stop"
            setOnClickListener { clear() }
        })
        val low = box != null && box.centerY() > service.resources.displayMetrics.heightPixels / 2
        manager.addView(panel, params(-1, -2, 0).apply {
            gravity = if (low) Gravity.TOP else Gravity.BOTTOM
        })
        views.add(panel)
    }

    private fun overlayType(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }
}
