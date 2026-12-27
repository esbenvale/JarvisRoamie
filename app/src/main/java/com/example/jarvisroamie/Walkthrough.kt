// SPDX-License-Identifier: AGPL-3.0-only
// snap() and the 0-1000 grid are ported from KenKaiii/Roamies (showcase/tauri/sidecar/pointing.mjs),
// modified for Android, December 2026.
package com.example.jarvisroamie

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.*

/** The real control a model's box was meant for: best overlap among controls of about the same size. */
fun snap(box: Rect, controls: List<Rect>): Rect {
    val area = box.width().toFloat() * box.height()
    var best = box
    var bestFit = 0.35f
    for (c in controls) {
        val other = c.width().toFloat() * c.height()
        if (area <= 0 || other / area !in 0.4f..2.5f) continue
        val overlap = Rect()
        if (!overlap.setIntersect(box, c)) continue
        val shared = overlap.width().toFloat() * overlap.height()
        val fit = shared / (area + other - shared)
        if (fit > bestFit) {
            bestFit = fit
            best = c
        }
    }
    return best
}

private class LoopView(context: Context, private val target: Rect) : View(context) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.CYAN
        style = Paint.Style.STROKE
        strokeWidth = 8f
    }

    override fun onDraw(canvas: Canvas) {
        val at = IntArray(2)
        getLocationOnScreen(at)
        val loop = RectF(target)
        loop.offset(-at[0].toFloat(), -at[1].toFloat())
        loop.inset(-24f, -24f)
        canvas.drawOval(loop, pen)
    }
}

/** Labelled controls in other apps, even while our orb has the focus. */
fun appControls(service: AccessibilityService): List<Pair<String, Rect>> {
    val found = mutableListOf<Pair<String, Rect>>()
    fun visit(node: AccessibilityNodeInfo?) {
        if (node == null || found.size >= 400) return
        val label = listOfNotNull(node.text, node.contentDescription).joinToString(" ")
        if (node.isVisibleToUser && label.isNotBlank()) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (!bounds.isEmpty) found.add(label to bounds)
        }
        for (i in 0 until node.childCount) visit(node.getChild(i))
    }
    val roots = service.windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { it.root }
    val others = roots.filter { it.packageName != service.packageName }
    others.ifEmpty { roots }.forEach { visit(it) }
    return found
}

private val POINT = Regex("^(where is|point to|point at|find button|show me)\\s+(the\\s+)?", RegexOption.IGNORE_CASE)

fun startPointing(command: String): Boolean {
    val text = command.trim().trimEnd('?', '.', '!')
    val match = POINT.find(text) ?: return false
    val target = text.substring(match.value.length).replace(" button", "", true).trim()
    val service = JarvisAccessibilityService.instance ?: return false
    Guide.clear()
    // Give the keyboard time to close before reading positions.
    Handler(Looper.getMainLooper()).postDelayed({
        val hits = appControls(service).filter { it.first.contains(target, true) }
        val hit = hits.minByOrNull { it.first.length }
        Guide.show(service, hit?.second, if (hit != null) "Right here, sir: ${hit.first}" else
            "I can't see '$target' on this screen, sir.", null)
    }, 600)
    return true
}

object Guide {
    private val views = mutableListOf<View>()

    fun clear() {
        val service = JarvisAccessibilityService.instance
        val manager = service?.getSystemService(WindowManager::class.java)
        views.forEach { try { manager?.removeView(it) } catch (_: Exception) {} }
        views.clear()
    }

    fun show(service: AccessibilityService, box: Rect?, message: String, goal: String?) {
        clear()
        val manager = service.getSystemService(WindowManager::class.java)
        fun params(width: Int, height: Int, flags: Int) = WindowManager.LayoutParams(
            width, height, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        )
        if (box != null) {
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
        if (goal != null) panel.addView(Button(service).apply {
            text = "Next step"
            setOnClickListener {
                clear()
                startScreenExplain(service, "walk me through $goal")
            }
        })
        panel.addView(Button(service).apply {
            text = "Stop"
            setOnClickListener { clear() }
        })
        // Keep the panel at the opposite end from the loop.
        val low = box != null && box.centerY() > service.resources.displayMetrics.heightPixels / 2
        manager.addView(panel, params(-1, -2, 0).apply { gravity = if (low) Gravity.TOP else Gravity.BOTTOM })
        views.add(panel)
    }
}
