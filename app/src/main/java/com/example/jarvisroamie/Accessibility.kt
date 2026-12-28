package com.example.jarvisroamie

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.Locale

data class ScreenElement(
    val label: String,
    val clickable: Boolean,
    val bounds: Rect
) {
    val centerX: Int get() = bounds.centerX()
    val centerY: Int get() = bounds.centerY()
}

/** Screen reader and safe, explicit UI automation bridge. */
class JarvisAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: JarvisAccessibilityService? = null
            private set
    }

    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var cachedElements: List<ScreenElement> = emptyList()
    private val cacheRefresh = Runnable { refreshCache() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        refreshCache()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType in setOf(
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
                AccessibilityEvent.TYPE_VIEW_CLICKED,
                AccessibilityEvent.TYPE_VIEW_SCROLLED
            )) {
            handler.removeCallbacks(cacheRefresh)
            handler.postDelayed(cacheRefresh, 120L)
        }
    }

    override fun onInterrupt() {
        handler.removeCallbacks(cacheRefresh)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (instance === this) instance = null
        cachedElements = emptyList()
        super.onDestroy()
    }

    /** Return a bounded snapshot; no unbounded accessibility tree traversal. */
    fun readScreenElements(maxItems: Int = 50): List<ScreenElement> {
        val limit = maxItems.coerceIn(1, 200)
        val result = mutableListOf<ScreenElement>()
        val visited = HashSet<Int>()
        val state = TraversalState()
        val roots = applicationRoots()
        for (root in roots) {
            if (result.size >= limit || state.count >= 600) break
            if (!visited.add(System.identityHashCode(root))) continue
            traverse(root, result, limit, state)
        }
        cachedElements = result
        return result
    }

    fun cachedScreenElements(): List<ScreenElement> = cachedElements

    private fun applicationRoots(): List<AccessibilityNodeInfo> {
        val active = rootInActiveWindow
        val windows = try { windows } catch (_: Exception) { emptyList() }
        val applicationWindows = windows.filter {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        }
        val ordered = if (active != null) {
            listOf(active) + applicationWindows.mapNotNull { it.root }.filter { it !== active }
        } else applicationWindows.mapNotNull { it.root }
        return ordered
    }

    private class TraversalState(var count: Int = 0)

    private fun traverse(
        node: AccessibilityNodeInfo?,
        output: MutableList<ScreenElement>,
        limit: Int,
        state: TraversalState
    ) {
        if (node == null || output.size >= limit || state.count >= 600) return
        state.count++
        if (node.isVisibleToUser) {
            val text = node.text?.toString()?.trim().orEmpty()
            val description = node.contentDescription?.toString()?.trim().orEmpty()
            val label = when {
                text.isNotBlank() && description.isNotBlank() && text != description -> "$text $description"
                text.isNotBlank() -> text
                else -> description
            }
            if (label.isNotBlank()) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                if (!bounds.isEmpty && bounds.width() > 0 && bounds.height() > 0) {
                    output.add(ScreenElement(label.take(160), node.isClickable, bounds))
                }
            }
        }
        for (index in 0 until node.childCount) {
            if (output.size >= limit || state.count >= 600) break
            traverse(node.getChild(index), output, limit, state)
        }
    }

    fun findElement(query: String): ScreenElement? {
        val normalized = normalize(query)
        if (normalized.isBlank()) return null
        val items = readScreenElements(120)
        return items.firstOrNull { normalize(it.label) == normalized }
            ?: items.filter { it.clickable && normalize(it.label).contains(normalized) }
                .minByOrNull { it.label.length }
            ?: items.filter { normalize(it.label).contains(normalized) }
                .minByOrNull { it.label.length }
    }

    fun clickElementByLabel(query: String): Boolean {
        val normalized = normalize(query)
        if (normalized.isBlank()) return false
        // Prefer an exact label across every window before accepting a partial match.
        for (exact in listOf(true, false)) {
            val state = TraversalState()
            val visited = HashSet<Int>()
            for (root in applicationRoots()) {
                if (!visited.add(System.identityHashCode(root))) continue
                if (findAndClick(root, normalized, state, exact)) return true
                if (state.count >= 600) break
            }
        }
        return false
    }

    private fun findAndClick(node: AccessibilityNodeInfo?, query: String, state: TraversalState, exact: Boolean): Boolean {
        if (node == null || state.count >= 600) return false
        state.count++
        val text = node.text?.toString().orEmpty()
        val description = node.contentDescription?.toString().orEmpty()
        val label = normalize(when {
            text.isBlank() -> description
            description.isBlank() || text == description -> text
            else -> "$text $description"
        })
        if (label.isNotBlank() && (label == query || (!exact && label.contains(query)))) {
            var target: AccessibilityNodeInfo? = node
            var guard = 0
            while (target != null && guard++ < 20) {
                if (target.isClickable && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                target = target.parent
            }
            if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        }
        for (index in 0 until node.childCount) {
            if (state.count >= 600) break
            if (findAndClick(node.getChild(index), query, state, exact)) return true
        }
        return false
    }

    fun scrollScreen(forward: Boolean): Boolean {
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val state = TraversalState()
        val visited = HashSet<Int>()
        for (root in applicationRoots()) {
            if (!visited.add(System.identityHashCode(root))) continue
            if (scrollRecursive(root, action, state)) return true
            if (state.count >= 600) break
        }
        return false
    }

    private fun scrollRecursive(node: AccessibilityNodeInfo?, action: Int, state: TraversalState): Boolean {
        if (node == null || state.count >= 600) return false
        state.count++
        if (node.isScrollable && node.performAction(action)) return true
        for (index in 0 until node.childCount) {
            if (state.count >= 600) break
            if (scrollRecursive(node.getChild(index), action, state)) return true
        }
        return false
    }

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun openRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun openNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun openQuickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)

    fun takeScreenshotAction(): Boolean = performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)

    fun getCurrentPackageName(): String {
        val activePackage = try { rootInActiveWindow?.packageName?.toString() } catch (_: Exception) { null }
        if (!activePackage.isNullOrBlank()) return activePackage
        val windowsPackage = try {
            windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                ?.root?.packageName?.toString()
        } catch (_: Exception) { null }
        return windowsPackage?.ifBlank { null } ?: "unknown"
    }

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()

    private fun refreshCache() {
        if (instance === this) readScreenElements(120)
    }
}
