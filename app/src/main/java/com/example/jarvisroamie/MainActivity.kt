package com.example.jarvisroamie

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.webkit.MimeTypeMap
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

// ============================================================================
// 1. MEMORY, AI CONFIG, ORB CHARACTERS
// ============================================================================

data class Commitment(
    val id: String, val task: String, val remindAtMillis: Long,
    val reminded: Boolean = false, val done: Boolean = false
)

data class AiConfig(
    val mode: String, val endpoint: String, val apiKey: String, val model: String
)

enum class OrbCharacter { ARC_REACTOR, HAL_EYE, CUTE_BOT, PULSE_DOT, TRIANGLE }

class MemoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("jarvis_roamie_prefs", Context.MODE_PRIVATE)

    fun saveAiConfig(c: AiConfig) {
        prefs.edit().putString("ai_mode", c.mode).putString("ai_endpoint", c.endpoint.trim())
            .putString("ai_key", c.apiKey.trim()).putString("ai_model", c.model.trim()).apply()
    }

    fun getAiConfig(): AiConfig = AiConfig(
        prefs.getString("ai_mode", "OFFLINE") ?: "OFFLINE",
        prefs.getString("ai_endpoint", "") ?: "",
        prefs.getString("ai_key", "") ?: "",
        prefs.getString("ai_model", "") ?: ""
    )

    fun saveCharacter(c: OrbCharacter) = prefs.edit().putString("orb_char", c.name).apply()
    fun getCharacter(): OrbCharacter = try {
        OrbCharacter.valueOf(prefs.getString("orb_char", "ARC_REACTOR") ?: "ARC_REACTOR")
    } catch (_: Exception) { OrbCharacter.ARC_REACTOR }

    fun addCommitment(task: String, delayMinutes: Int = 10): Commitment {
        val list = getCommitments().toMutableList()
        val item = Commitment(UUID.randomUUID().toString(), task.trim(),
            System.currentTimeMillis() + delayMinutes.coerceAtLeast(1) * 60_000L)
        list.add(item); saveCommitments(list); return item
    }

    fun getCommitments(): List<Commitment> {
        val arr = JSONArray(prefs.getString("commitments_json", "[]") ?: "[]")
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Commitment(o.getString("id"), o.getString("task"), o.getLong("remindAtMillis"),
                o.optBoolean("reminded"), o.optBoolean("done"))
        }
    }

    fun getActiveCommitments() = getCommitments().filter { !it.done }
    fun getDueReminders() = getCommitments().filter { !it.done && !it.reminded && it.remindAtMillis <= System.currentTimeMillis() }

    fun markReminded(id: String) =
        saveCommitments(getCommitments().map { if (it.id == id) it.copy(reminded = true) else it })

    fun markDoneByKeyword(keyword: String): Boolean {
        val key = keyword.lowercase(Locale.getDefault()).trim(); var matched = false
        val u = getCommitments().map {
            if (!it.done && (key == "all" || it.task.lowercase(Locale.getDefault()).contains(key))) {
                matched = true; it.copy(done = true)
            } else it
        }
        if (matched) saveCommitments(u); return matched
    }

    fun clearAllCommitments() = saveCommitments(emptyList())

    private fun saveCommitments(list: List<Commitment>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("task", it.task)
                .put("remindAtMillis", it.remindAtMillis).put("reminded", it.reminded).put("done", it.done))
        }
        prefs.edit().putString("commitments_json", arr.toString()).apply()
    }
}

// ============================================================================
// 2. FILE FINDER
// ============================================================================

class FileFinder(private val context: Context) {
    fun hasStorageAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun findAndOpenFile(rawQuery: String): String {
        if (!hasStorageAccess()) return "I need All Files Access first, sir. Tap Grant All Files Access in the app."
        val tokens = rawQuery.lowercase(Locale.getDefault()).replace(Regex("[^a-z0-9. ]"), " ")
            .split(Regex("\\s+")).filter { it.isNotBlank() && it !in setOf("file","document","doc","open","my","the","a","find") }
        if (tokens.isEmpty()) return "Tell me the file name, sir."
        val root = Environment.getExternalStorageDirectory()
        val dirs = listOf("Download","Documents","Pictures","DCIM","Music","Movies","Recordings")
            .map { File(root, it) }.filter { it.exists() } + root
        var best: File? = null; var bestScore = 0; val visited = HashSet<String>()
        for (d in dirs) {
            val m = searchDir(d, tokens, visited, if (d == root) 2 else 4)
            if (m != null && m.second > bestScore) { best = m.first; bestScore = m.second; if (bestScore >= tokens.size * 3) break }
        }
        return if (best != null) openFile(best) else "No file matching '${tokens.joinToString(" ")}' found, sir."
    }

    private fun searchDir(dir: File, tokens: List<String>, visited: HashSet<String>, maxD: Int, depth: Int = 0): Pair<File, Int>? {
        if (depth > maxD || !visited.add(dir.absolutePath)) return null
        if (dir.name.startsWith(".") || dir.name.equals("Android", true)) return null
        val children = dir.listFiles() ?: return null; var best: Pair<File, Int>? = null
        for (f in children) {
            if (f.isFile) {
                val n = f.name.lowercase(Locale.getDefault()); var s = 0
                for (t in tokens) { if (n == t || n.substringBeforeLast('.') == t) s += 3 else if (n.contains(t)) s += 1 }
                if (s > 0 && (best == null || s > best.second)) best = f to s
            } else if (f.isDirectory) {
                val sub = searchDir(f, tokens, visited, maxD, depth + 1)
                if (sub != null && (best == null || sub.second > best.second)) best = sub
            }
        }
        return best
    }

    private fun openFile(file: File): String = try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase(Locale.getDefault())) ?: "*/*"
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Open ${file.name}").apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        "Opening ${file.name}, sir."
    } catch (e: Exception) { "Found ${file.name} but no app can open it, sir." }
}
// ============================================================================
// 3. DEVICE ACTIONS
// ============================================================================

class DeviceActions(private val context: Context) {
    val fileFinder = FileFinder(context)

    fun openAppOrFile(target: String): String {
        val c = target.lowercase(Locale.getDefault()).trim()
        if (Regex(".*\\.(pdf|docx?|xlsx?|pptx?|txt|csv|jpg|jpeg|png|gif|mp4|mp3|wav|zip|apk)$").matches(c))
            return fileFinder.findAndOpenFile(c)
        val pm = context.packageManager
        val apps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.ResolveInfoFlags.of(0))
        else @Suppress("DEPRECATION") pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val m = apps.firstOrNull { it.loadLabel(pm).toString().lowercase(Locale.getDefault()) == c }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase(Locale.getDefault()).contains(c) }
        return if (m != null) {
            val li = pm.getLaunchIntentForPackage(m.activityInfo.packageName)?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            if (li != null) { context.startActivity(li); "Opening ${m.loadLabel(pm)}, sir." }
            else "Found ${m.loadLabel(pm)} but couldn't launch it."
        } else fileFinder.findAndOpenFile(c)
    }

    fun openDownloads(): String = try {
        context.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        "Opening Downloads, sir."
    } catch (_: Exception) { "No Downloads app found." }

    fun openCamera(): String = try {
        context.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        "Camera engaged, sir."
    } catch (_: Exception) { openAppOrFile("camera") }

    fun toggleFlashlight(on: Boolean): String = try {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: return "No flashlight hardware."
        cm.setTorchMode(id, on); if (on) "Flashlight on, sir." else "Flashlight off."
    } catch (_: Exception) { "Flashlight unavailable." }

    fun adjustVolume(action: String): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return when (action) {
            "UP" -> { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI); "Volume up, sir." }
            "DOWN" -> { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI); "Volume down, sir." }
            "MUTE" -> { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI); "Muted, sir." }
            "UNMUTE" -> { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI); "Unmuted, sir." }
            "MAX" -> { am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), AudioManager.FLAG_SHOW_UI); "Max volume, sir." }
            else -> "Audio unchanged."
        }
    }

    fun mediaControl(cmd: String): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val k = when (cmd) { "PLAY_PAUSE" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE; "NEXT" -> KeyEvent.KEYCODE_MEDIA_NEXT; "PREV" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS; else -> return "Unknown." }
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, k)); am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, k))
        return when (cmd) { "NEXT" -> "Next track, sir."; "PREV" -> "Previous track."; else -> "Playback toggled." }
    }

    fun setTimer(cmd: String): String {
        val n = Regex("\\d+").find(cmd)?.value?.toIntOrNull() ?: return "Specify a duration, sir."
        val s = when { cmd.contains("hour") -> n * 3600; cmd.contains("minute") -> n * 60; else -> n }
        return try { context.startActivity(Intent(AlarmClock.ACTION_SET_TIMER).apply { putExtra(AlarmClock.EXTRA_LENGTH, s); putExtra(AlarmClock.EXTRA_SKIP_UI, true); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
            "Timer set for $n ${if (cmd.contains("hour")) "hours" else if (cmd.contains("minute")) "minutes" else "seconds"}." } catch (_: Exception) { "No clock app found." }
    }

    fun setAlarm(cmd: String): String {
        val nums = Regex("\\d+").findAll(cmd).map { it.value.toInt() }.toList()
        if (nums.isEmpty()) return "What time, sir?"
        var h = nums[0]; val m = if (nums.size > 1) nums[1] else 0
        if ((cmd.contains("pm") || cmd.contains("p.m.")) && h < 12) h += 12
        if ((cmd.contains("am") || cmd.contains("a.m.")) && h == 12) h = 0
        return try { context.startActivity(Intent(AlarmClock.ACTION_SET_ALARM).apply { putExtra(AlarmClock.EXTRA_HOUR, h.coerceIn(0,23)); putExtra(AlarmClock.EXTRA_MINUTES, m.coerceIn(0,59)); putExtra(AlarmClock.EXTRA_SKIP_UI, true); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
            "Alarm set for %02d:%02d, sir.".format(h.coerceIn(0,23), m.coerceIn(0,59)) } catch (_: Exception) { "Can't set alarm." }
    }

    fun addCalendarEvent(title: String): String = try {
        context.startActivity(Intent(Intent.ACTION_INSERT).apply { data = CalendarContract.Events.CONTENT_URI; putExtra(CalendarContract.Events.TITLE, title.ifBlank { "Event" }); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        "Opening calendar for '$title', sir."
    } catch (_: Exception) { "No calendar app." }

    fun copyToClipboard(text: String): String {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("J", text))
        return "Copied, sir."
    }

    fun openSettingsPanel(type: String): String {
        val a = when (type) {
            "WIFI" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS
            "BLUETOOTH" -> Settings.ACTION_BLUETOOTH_SETTINGS; "DISPLAY" -> Settings.ACTION_DISPLAY_SETTINGS
            "SOUND" -> Settings.ACTION_SOUND_SETTINGS; "LOCATION" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "BATTERY" -> Intent.ACTION_POWER_USAGE_SUMMARY; else -> Settings.ACTION_SETTINGS
        }
        context.startActivity(Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return "Opening $type settings."
    }

    fun openUrl(url: String) { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    fun navigateTo(place: String): String {
        return try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${URLEncoder.encode(place,"UTF-8")}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); "Navigating to $place, sir." }
        catch (_: Exception) { openUrl("https://www.google.com/maps/search/?api=1&query=${URLEncoder.encode(place,"UTF-8")}"); "Opening maps for $place." }
    }

    fun dialNumber(raw: String): String {
        val c = raw.replace(Regex("[^0-9+*#]"), ""); if (c.isEmpty()) return "No valid number."
        context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$c")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return "Dialing $c."
    }

    fun composeSms(target: String, msg: String): String {
        context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$target")).apply { putExtra("sms_body", msg); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }); return "Drafting message."
    }

    fun composeEmail(subj: String): String = try {
        context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply { putExtra(Intent.EXTRA_SUBJECT, subj); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }); "Opening email."
    } catch (_: Exception) { "No email app." }

    fun getFullSystemDiagnostics(): String {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val ch = if (bm.isCharging) "charging" else "on battery"
        val st = StatFs(Environment.getDataDirectory().path)
        val gb = (st.availableBlocksLong * st.blockSizeLong) / (1024L * 1024L * 1024L)
        val mi = ActivityManager.MemoryInfo(); (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        val ram = mi.availMem / (1024L * 1024L)
        val net = try { val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager; val c = cm.getNetworkCapabilities(cm.activeNetwork)
            when { c == null -> "offline"; c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WiFi"; c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"; else -> "online" }
        } catch (_: Exception) { "active" }
        val t = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
        return "Systems nominal. $t, $pct% ($ch), $net, ${gb}GB free, ${ram}MB RAM."
    }
}

// ============================================================================
// 4. ACCESSIBILITY VISION
// ============================================================================

data class ScreenElement(val label: String, val clickable: Boolean, val bounds: Rect) {
    val centerX: Int get() = bounds.centerX(); val centerY: Int get() = bounds.centerY()
}

class JarvisAccessibilityService : AccessibilityService() {
    companion object { @Volatile var instance: JarvisAccessibilityService? = null; private set }
    override fun onServiceConnected() { super.onServiceConnected(); instance = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { instance = null; super.onDestroy() }

    fun readScreenElements(max: Int = 50): List<ScreenElement> {
        val root = rootInActiveWindow ?: return emptyList(); val list = mutableListOf<ScreenElement>(); traverse(root, list, max); return list
    }

    private fun traverse(n: AccessibilityNodeInfo?, out: MutableList<ScreenElement>, limit: Int) {
        if (n == null || out.size >= limit) return
        if (n.isVisibleToUser) {
            val t = n.text?.toString()?.trim(); val d = n.contentDescription?.toString()?.trim()
            val l = when { !t.isNullOrEmpty() -> t; !d.isNullOrEmpty() -> d; else -> "" }
            if (l.isNotEmpty()) { val r = Rect(); n.getBoundsInScreen(r); if (r.width() > 0 && r.height() > 0) out.add(ScreenElement(l, n.isClickable, r)) }
        }
        for (i in 0 until n.childCount) traverse(n.getChild(i), out, limit)
    }

    fun findElement(q: String): ScreenElement? {
        val ql = q.lowercase(Locale.getDefault()).trim(); if (ql.isEmpty()) return null
        val items = readScreenElements(80)
        return items.firstOrNull { it.label.lowercase(Locale.getDefault()) == ql }
            ?: items.firstOrNull { it.clickable && it.label.lowercase(Locale.getDefault()).contains(ql) }
            ?: items.firstOrNull { it.label.lowercase(Locale.getDefault()).contains(ql) }
    }

    fun clickElementByLabel(q: String): Boolean {
        val root = rootInActiveWindow ?: return false; return findClick(root, q.lowercase(Locale.getDefault()).trim())
    }

    private fun findClick(n: AccessibilityNodeInfo?, q: String): Boolean {
        if (n == null || q.isEmpty()) return false
        val l = (n.text?.toString() ?: n.contentDescription?.toString() ?: "").lowercase(Locale.getDefault())
        if (l.contains(q) && l.isNotBlank()) { var t: AccessibilityNodeInfo? = n; while (t != null) { if (t.isClickable) return t.performAction(AccessibilityNodeInfo.ACTION_CLICK); t = t.parent } }
        for (i in 0 until n.childCount) if (findClick(n.getChild(i), q)) return true; return false
    }

    fun scrollScreen(fwd: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        return scrollRec(root, if (fwd) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    private fun scrollRec(n: AccessibilityNodeInfo?, a: Int): Boolean {
        if (n == null) return false; if (n.isScrollable) return n.performAction(a)
        for (i in 0 until n.childCount) if (scrollRec(n.getChild(i), a)) return true; return false
    }

    fun goBack() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome() = performGlobalAction(GLOBAL_ACTION_HOME)
    fun openRecents() = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun openNotifications() = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun openQuickSettings() = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
    fun takeScreenshotAction() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) else false
    fun getCurrentPackageName() = rootInActiveWindow?.packageName?.toString() ?: "unknown"
}
// ============================================================================
// 5. AI BRAIN
// ============================================================================

data class BrainResponse(val speech: String, val pointTarget: String? = null, val pointExactXY: Pair<Int, Int>? = null)

class AiBrain(private val context: Context, private val memory: MemoryStore) {
    private val actions = DeviceActions(context)

    fun think(input: String): BrainResponse {
        val cfg = memory.getAiConfig()
        val q = tryBuiltIn(input); if (q != null) return q
        if (cfg.mode == "OFFLINE" || cfg.endpoint.isBlank()) return offlineHelp(input)
        return try { callAi(input, cfg) } catch (e: Exception) { BrainResponse("AI error (${e.message}). Local controls active.") }
    }

    private fun tryBuiltIn(raw: String): BrainResponse? {
        val tr = raw.trim(); val cmd = tr.lowercase(Locale.getDefault()); val acc = JarvisAccessibilityService.instance
        if (cmd in listOf("jarvis","hey jarvis","hello","hi jarvis")) return BrainResponse("At your service, sir.")
        if (cmd.startsWith("open file ") || cmd.startsWith("find file ") || cmd.startsWith("open document ") || cmd.startsWith("open pdf "))
            return BrainResponse(actions.fileFinder.findAndOpenFile(cmd.replace(Regex("^(open file|find file|open document|open pdf)\\s+"), "")))
        if (cmd in listOf("open downloads","open my files","open file manager")) return BrainResponse(actions.openDownloads())
        if (cmd in listOf("open camera","take a photo","take a picture")) return BrainResponse(actions.openCamera())
        if (cmd.startsWith("open ") || cmd.startsWith("launch ")) {
            val t = cmd.removePrefix("open ").removePrefix("launch ").trim()
            return when {
                t.contains("wifi") || t.contains("wi-fi") -> BrainResponse(actions.openSettingsPanel("WIFI"))
                t.contains("bluetooth") -> BrainResponse(actions.openSettingsPanel("BLUETOOTH"))
                t.contains("display") -> BrainResponse(actions.openSettingsPanel("DISPLAY"))
                t.contains("sound") -> BrainResponse(actions.openSettingsPanel("SOUND"))
                t.contains("location") -> BrainResponse(actions.openSettingsPanel("LOCATION"))
                t == "settings" -> BrainResponse(actions.openSettingsPanel("MAIN"))
                t.contains("notification") -> { acc?.openNotifications(); BrainResponse("Opening notifications.") }
                t.contains("quick settings") -> { acc?.openQuickSettings(); BrainResponse("Quick settings opened.") }
                else -> BrainResponse(actions.openAppOrFile(t))
            }
        }
        if (cmd.startsWith("where is ") || cmd.startsWith("point to ") || cmd.startsWith("find button ") || cmd.startsWith("show me ")) {
            val t = cmd.replace(Regex("^(where is|point to|find button|show me)\\s+(the\\s+)?"), "").replace(" button","").trim()
            if (acc == null) return BrainResponse("Enable On-Screen Helper in Accessibility settings first, sir.")
            val el = acc.findElement(t)
            return if (el != null) BrainResponse("Pointing at '${el.label}'.", pointExactXY = el.centerX to el.centerY)
            else BrainResponse("I don't see '$t' on screen right now.")
        }
        if (cmd.startsWith("click ") || cmd.startsWith("tap ") || cmd.startsWith("press ")) {
            val t = cmd.replace(Regex("^(click|tap|press)\\s+(on\\s+)?(the\\s+)?"), "").trim()
            if (acc == null) return BrainResponse("Enable On-Screen Helper first, sir.")
            return if (acc.clickElementByLabel(t)) BrainResponse("Tapped '$t'.") else BrainResponse("No clickable '$t' found.")
        }
        if (cmd == "go back" || cmd == "back") { acc?.goBack(); return BrainResponse("Going back.") }
        if (cmd == "go home" || cmd == "home screen") { acc?.goHome(); return BrainResponse("Home screen.") }
        if (cmd.contains("recent apps")) { acc?.openRecents(); return BrainResponse("Recent apps.") }
        if (cmd.contains("scroll down")) { acc?.scrollScreen(true); return BrainResponse("Scrolling down.") }
        if (cmd.contains("scroll up")) { acc?.scrollScreen(false); return BrainResponse("Scrolling up.") }
        if (cmd.contains("screenshot")) { return BrainResponse(if (acc?.takeScreenshotAction() == true) "Screenshot captured." else "Enable On-Screen Helper for screenshots.") }
        if (cmd.contains("flashlight on") || cmd.contains("torch on") || cmd.contains("turn on light")) return BrainResponse(actions.toggleFlashlight(true))
        if (cmd.contains("flashlight off") || cmd.contains("torch off") || cmd.contains("turn off light")) return BrainResponse(actions.toggleFlashlight(false))
        if (cmd.contains("volume up") || cmd.contains("louder")) return BrainResponse(actions.adjustVolume("UP"))
        if (cmd.contains("volume down") || cmd.contains("quieter")) return BrainResponse(actions.adjustVolume("DOWN"))
        if (cmd.contains("unmute")) return BrainResponse(actions.adjustVolume("UNMUTE"))
        if (cmd.contains("mute")) return BrainResponse(actions.adjustVolume("MUTE"))
        if (cmd.contains("max volume")) return BrainResponse(actions.adjustVolume("MAX"))
        if (cmd == "pause" || cmd == "play" || cmd.contains("pause music") || cmd.contains("resume")) return BrainResponse(actions.mediaControl("PLAY_PAUSE"))
        if (cmd.contains("next song") || cmd.contains("next track") || cmd == "skip") return BrainResponse(actions.mediaControl("NEXT"))
        if (cmd.contains("previous song") || cmd.contains("previous track")) return BrainResponse(actions.mediaControl("PREV"))
        if (cmd.contains("timer")) return BrainResponse(actions.setTimer(cmd))
        if (cmd.contains("alarm")) return BrainResponse(actions.setAlarm(cmd))
        if (cmd.startsWith("add event ") || cmd.startsWith("schedule ")) return BrainResponse(actions.addCalendarEvent(cmd.replace(Regex("^(add event|schedule)\\s+"), "")))
        if (cmd.startsWith("copy ") && tr.length > 5) return BrainResponse(actions.copyToClipboard(tr.substring(5).trim()))
        if (cmd.startsWith("navigate to ") || cmd.startsWith("directions to ")) return BrainResponse(actions.navigateTo(cmd.replace(Regex("^(navigate to|directions to)\\s+"), "")))
        if (cmd.startsWith("call ")) return BrainResponse(actions.dialNumber(cmd.removePrefix("call ")))
        if (cmd.startsWith("text ") || cmd.startsWith("message ")) return BrainResponse(actions.composeSms("", cmd.removePrefix("text ").removePrefix("message ")))
        if (cmd.startsWith("email ") || cmd.startsWith("send email")) return BrainResponse(actions.composeEmail(cmd.replace(Regex("^(email|send email)\\s*"), "")))
        if (cmd.contains("youtube")) { val q = cmd.replace(Regex("(play|search|on youtube|youtube)"), "").trim(); actions.openUrl("https://www.youtube.com/results?search_query=${URLEncoder.encode(q,"UTF-8")}"); return BrainResponse("YouTube: $q") }
        if (cmd.startsWith("search ") || cmd.startsWith("google ")) { val q = cmd.removePrefix("search ").removePrefix("google ").trim(); actions.openUrl("https://www.google.com/search?q=${URLEncoder.encode(q,"UTF-8")}"); return BrainResponse("Searching: $q") }
        tryMath(cmd)?.let { return BrainResponse(it) }
        if (cmd.contains("battery") || cmd.contains("system status") || cmd.contains("diagnostics")) return BrainResponse(actions.getFullSystemDiagnostics())
        if (cmd == "time" || cmd.contains("what time")) return BrainResponse("It is ${SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())}, sir.")
        if (cmd == "date" || cmd.contains("what day")) return BrainResponse("Today is ${SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(Date())}.")
        if (cmd.startsWith("remind me to ") || cmd.startsWith("i need to ") || cmd.startsWith("i'm going to ") || cmd.startsWith("i will ")) {
            val mins = Regex("in (\\d+) minute").find(cmd)?.groupValues?.get(1)?.toIntOrNull() ?: 10
            val task = tr.replace(Regex("(?i)^(remind me to|i need to|i'm going to|i will)\\s+"), "").replace(Regex("(?i)\\s+in \\d+ minutes?"), "").trim()
            if (task.isNotEmpty()) { memory.addCommitment(task, mins); return BrainResponse("Noted. I'll remind you to $task in $mins min.") }
        }
        if (cmd.contains("what did i say") || cmd.contains("my reminders") || cmd.contains("my tasks")) {
            val a = memory.getActiveCommitments()
            return if (a.isEmpty()) BrainResponse("No active commitments.") else BrainResponse("You said: ${a.joinToString("; "){it.task}}")
        }
        if (cmd.startsWith("i finished ") || cmd.startsWith("done with ")) {
            val t = cmd.removePrefix("i finished ").removePrefix("done with ").trim()
            return BrainResponse(if (memory.markDoneByKeyword(t)) "Marked '$t' done." else "Good job, sir.")
        }
        return null
    }

    private fun tryMath(cmd: String): String? {
        val n = cmd.replace("what is ","").replace("calculate ","").replace("plus","+").replace("minus","-")
            .replace("times","*").replace("multiplied by","*").replace("x","*").replace("divided by","/").trim()
        val m = Regex("^(-?\\d+(?:\\.\\d+)?)\\s*([+\\-*/])\\s*(-?\\d+(?:\\.\\d+)?)$").find(n) ?: return null
        val a = m.groupValues[1].toDoubleOrNull() ?: return null; val op = m.groupValues[2]; val b = m.groupValues[3].toDoubleOrNull() ?: return null
        val r = when (op) { "+" -> a+b; "-" -> a-b; "*" -> a*b; "/" -> if (b==0.0) return "Can't divide by zero." else a/b; else -> return null }
        return "The answer is ${if (r%1.0==0.0) r.toLong() else "%.2f".format(r)}, sir."
    }

    private fun offlineHelp(input: String): BrainResponse {
        val cmd = input.lowercase(Locale.getDefault())
        if (cmd.contains("help") || cmd.contains("do this") || cmd.contains("screen") || cmd.contains("how do i")) {
            val acc = JarvisAccessibilityService.instance ?: return BrainResponse("Enable On-Screen Helper in my panel first, sir.")
            val els = acc.readScreenElements(45)
            val words = cmd.split(Regex("\\s+")).filter { it.length >= 3 && it !in setOf("pls","please","help","this","how","what","the","with") }
            for (w in words) { val m = els.firstOrNull { it.clickable && it.label.lowercase(Locale.getDefault()).contains(w) } ?: els.firstOrNull { it.label.lowercase(Locale.getDefault()).contains(w) }
                if (m != null) return BrainResponse("Try '${m.label}' here. Say 'click ${m.label}' to tap it.", pointExactXY = m.centerX to m.centerY) }
            val cl = els.filter { it.clickable }
            if (cl.isEmpty()) return BrainResponse("No labeled buttons visible. Add a free AI key for deeper help.")
            return BrainResponse("I see: ${cl.take(4).joinToString(", "){it.label}}. Say 'click' or 'point to' any.", pointExactXY = cl.first().centerX to cl.first().centerY)
        }
        return BrainResponse("I heard '$input'. Say 'open [app/file]', 'help me', 'where is [button]', or add a free AI key.")
    }

    private fun callAi(input: String, cfg: AiConfig): BrainResponse {
        val tasks = memory.getActiveCommitments().joinToString("\n"){"- ${it.task}"}.ifBlank{"None"}
        val acc = JarvisAccessibilityService.instance
        val screen = if (acc != null) { val items = acc.readScreenElements(35)
            "App: ${acc.getCurrentPackageName()}\nElements:\n" + items.joinToString("\n"){"- \"${it.label}\" click=${it.clickable} (${it.centerX},${it.centerY})"}
        } else "Vision off."
        val sys = "You are J.A.R.V.I.S., a witty AI sidekick. Short replies, call user 'sir'.\nTasks:\n$tasks\nScreen:\n$screen\nTags: [[POINT_XY: x,y]] [[CLICK: label]] [[OPEN: name]] [[REMEMBER: task|min]]"
        val payload = JSONObject().put("model", cfg.model).put("temperature", 0.5)
            .put("messages", JSONArray().put(JSONObject().put("role","system").put("content",sys)).put(JSONObject().put("role","user").put("content",input)))
        val conn = (URL(cfg.endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 15000; readTimeout = 20000; doOutput = true
            setRequestProperty("Content-Type","application/json")
            if (cfg.apiKey.isNotBlank()) setRequestProperty("Authorization","Bearer ${cfg.apiKey}")
        }
        OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
        val body = BufferedReader(InputStreamReader(if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream)).use { it.readText() }
        if (conn.responseCode !in 200..299) throw RuntimeException("HTTP ${conn.responseCode}")
        var reply = JSONObject(body).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
        var pt: Pair<Int,Int>? = null
        Regex("\\[\\[POINT_XY:\\s*(\\d+)\\s*,\\s*(\\d+)\\s*]]").find(reply)?.let { pt = it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        Regex("\\[\\[CLICK:\\s*([^\\]]+)]]").find(reply)?.let { acc?.clickElementByLabel(it.groupValues[1].trim()) }
        Regex("\\[\\[OPEN:\\s*([^\\]]+)]]").find(reply)?.let { actions.openAppOrFile(it.groupValues[1].trim()) }
        Regex("\\[\\[REMEMBER:\\s*([^|\\]]+)\\|?\\s*(\\d*)]]").findAll(reply).forEach { memory.addCommitment(it.groupValues[1].trim(), it.groupValues[2].toIntOrNull() ?: 15) }
        reply = reply.replace(Regex("\\[\\[[^\\]]+]]"), "").trim()
        return BrainResponse(reply, pointExactXY = pt)
    }
}
// ============================================================================
// 6. ORB (5 CHARS) + HUD VIEW
// ============================================================================

class JarvisAvatarView(context: Context) : View(context) {
    enum class State { IDLE, LISTENING, THINKING, SPEAKING }
    enum class PointDir { NONE, TOP, BOTTOM, LEFT, RIGHT }
    var state = State.IDLE; set(v) { field = v; invalidate() }
    var pointDir = PointDir.NONE; set(v) { field = v; invalidate() }
    var character = OrbCharacter.ARC_REACTOR; set(v) { field = v; invalidate() }
    private var pulse = 0f; private var spin = 0f
    private val p1 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val p2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f }
    private val pP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.parseColor("#FFAB00") }
    private val anim = ValueAnimator.ofFloat(0f,360f).apply { duration=3000L; repeatCount=ValueAnimator.INFINITE; interpolator=LinearInterpolator()
        addUpdateListener { spin=it.animatedValue as Float; pulse=(sin(Math.toRadians(spin*2.0)).toFloat()+1f)/2f; invalidate() } }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
    private fun sc() = when(state) { State.IDLE->Color.parseColor("#00D4FF"); State.LISTENING->Color.parseColor("#FF1744"); State.THINKING->Color.parseColor("#FFAB00"); State.SPEAKING->Color.parseColor("#00E676") }
    override fun onDraw(c: Canvas) {
        super.onDraw(c); val cx=width/2f; val cy=height/2f; val r=minOf(width,height)*.38f; val col=sc()
        when(character) {
            OrbCharacter.ARC_REACTOR -> { p1.color=col; p1.alpha=(50+pulse*60).toInt(); c.drawCircle(cx,cy,r*1.2f,p1); p1.color=Color.parseColor("#061320"); p1.alpha=230; c.drawCircle(cx,cy,r,p1)
                p2.color=col; p2.strokeWidth=5f; c.save(); c.rotate(spin,cx,cy); c.drawArc(cx-r*.85f,cy-r*.85f,cx+r*.85f,cy+r*.85f,0f,100f,false,p2); c.drawArc(cx-r*.85f,cy-r*.85f,cx+r*.85f,cy+r*.85f,180f,100f,false,p2); c.restore()
                c.save(); c.rotate(-spin*.7f,cx,cy); p2.strokeWidth=3f; p2.alpha=160; c.drawArc(cx-r*.65f,cy-r*.65f,cx+r*.65f,cy+r*.65f,40f,80f,false,p2); c.drawArc(cx-r*.65f,cy-r*.65f,cx+r*.65f,cy+r*.65f,220f,80f,false,p2); c.restore()
                p1.color=col; p1.alpha=255; c.drawCircle(cx,cy,r*(.3f+pulse*.08f),p1) }
            OrbCharacter.HAL_EYE -> { val ec=if(state==State.IDLE) Color.parseColor("#FF1744") else col; p1.color=ec; p1.alpha=(80+pulse*80).toInt(); c.drawCircle(cx,cy,r*1.1f,p1)
                p1.color=Color.parseColor("#1A0000"); p1.alpha=240; c.drawCircle(cx,cy,r*.85f,p1); p1.color=ec; p1.alpha=255; c.drawCircle(cx,cy,r*(.45f+pulse*.1f),p1); p1.color=Color.BLACK; p1.alpha=200; c.drawCircle(cx,cy,r*.18f,p1) }
            OrbCharacter.CUTE_BOT -> { p1.color=col; p1.alpha=(60+pulse*50).toInt(); c.drawCircle(cx,cy,r*1.1f,p1); p1.color=Color.parseColor("#0A1929"); p1.alpha=240; c.drawCircle(cx,cy,r*.9f,p1)
                p1.color=Color.WHITE; p1.alpha=255; val eo=r*.3f; val er=r*.14f; c.drawCircle(cx-eo,cy-r*.1f,er,p1); c.drawCircle(cx+eo,cy-r*.1f,er,p1)
                p1.color=col; p1.alpha=255; c.drawCircle(cx-eo,cy-r*.1f,er*.5f,p1); c.drawCircle(cx+eo,cy-r*.1f,er*.5f,p1)
                p2.color=col; p2.strokeWidth=3f; p2.alpha=200; c.drawArc(cx-r*.25f,cy+r*.05f,cx+r*.25f,cy+r*.35f,0f,180f,false,p2) }
            OrbCharacter.PULSE_DOT -> { p1.color=col; p1.alpha=(30+pulse*40).toInt(); c.drawCircle(cx,cy,r*(1f+pulse*.3f),p1); p1.alpha=(80+pulse*80).toInt(); c.drawCircle(cx,cy,r*(.5f+pulse*.15f),p1); p1.alpha=255; c.drawCircle(cx,cy,r*(.2f+pulse*.05f),p1) }
            OrbCharacter.TRIANGLE -> { p1.color=col; p1.alpha=(40+pulse*50).toInt(); c.drawCircle(cx,cy,r*1.1f,p1)
                p2.color=col; p2.strokeWidth=4f; p2.alpha=220; c.save(); c.rotate(spin,cx,cy); val path=Path()
                for(i in 0..2) { val a=Math.toRadians((i*120-90).toDouble()); val px=cx+r*.75f*cos(a).toFloat(); val py=cy+r*.75f*sin(a).toFloat(); if(i==0) path.moveTo(px,py) else path.lineTo(px,py) }
                path.close(); c.drawPath(path,p2); c.restore(); p1.color=col; p1.alpha=255; c.drawCircle(cx,cy,r*.15f,p1) }
        }
        if (pointDir != PointDir.NONE) { val b=pulse*12f; val d=r*1.3f+b; val s=18f; val path=Path()
            when(pointDir) { PointDir.TOP->{path.moveTo(cx,cy-d-s);path.lineTo(cx-s,cy-d+5f);path.lineTo(cx+s,cy-d+5f)}; PointDir.BOTTOM->{path.moveTo(cx,cy+d+s);path.lineTo(cx-s,cy+d-5f);path.lineTo(cx+s,cy+d-5f)}
                PointDir.LEFT->{path.moveTo(cx-d-s,cy);path.lineTo(cx-d+5f,cy-s);path.lineTo(cx-d+5f,cy+s)}; PointDir.RIGHT->{path.moveTo(cx+d+s,cy);path.lineTo(cx+d-5f,cy-s);path.lineTo(cx+d-5f,cy+s)}; PointDir.NONE->return }
            path.close(); c.drawPath(path,pP) }
    }
}

class JarvisHudView(context: Context) : View(context) {
    private var spin=0f; private var pulse=0f
    private val p=Paint(Paint.ANTI_ALIAS_FLAG); private val ps=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE}
    private val pt=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.parseColor("#B0E0FF");textAlign=Paint.Align.CENTER}
    private val pts=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.parseColor("#5599BB");textAlign=Paint.Align.CENTER}
    var batteryPct=0; var timeText=""; var storageText=""; var ramText=""; var netText=""
    private val anim=ValueAnimator.ofFloat(0f,360f).apply{duration=8000L;repeatCount=ValueAnimator.INFINITE;interpolator=LinearInterpolator()
        addUpdateListener{spin=it.animatedValue as Float;pulse=(sin(Math.toRadians(spin*3.0)).toFloat()+1f)/2f;invalidate()}}
    override fun onAttachedToWindow(){super.onAttachedToWindow();anim.start()}
    override fun onDetachedFromWindow(){anim.cancel();super.onDetachedFromWindow()}
    override fun onDraw(c:Canvas){
        super.onDraw(c); val cx=width/2f; val cy=height/2f; val r=minOf(width,height)*.42f
        val cyan=Color.parseColor("#00D4FF"); val dk=Color.parseColor("#005577")
        ps.color=dk; ps.strokeWidth=2f; ps.alpha=120
        for(i in 0 until 60){val a=Math.toRadians((i*6).toDouble()); val l=if(i%5==0)r*.1f else r*.05f
            c.drawLine(cx+(r-l)*cos(a).toFloat(),cy+(r-l)*sin(a).toFloat(),cx+r*cos(a).toFloat(),cy+r*sin(a).toFloat(),ps)}
        ps.color=cyan; ps.strokeWidth=3f; ps.alpha=(100+pulse*80).toInt()
        c.save(); c.rotate(spin,cx,cy); c.drawArc(cx-r,cy-r,cx+r,cy+r,0f,70f,false,ps); c.drawArc(cx-r,cy-r,cx+r,cy+r,120f,40f,false,ps); c.drawArc(cx-r,cy-r,cx+r,cy+r,200f,90f,false,ps); c.restore()
        val r2=r*.78f; ps.strokeWidth=2f; ps.alpha=(60+pulse*50).toInt()
        c.save(); c.rotate(-spin*1.3f,cx,cy); c.drawArc(cx-r2,cy-r2,cx+r2,cy+r2,30f,100f,false,ps); c.drawArc(cx-r2,cy-r2,cx+r2,cy+r2,210f,60f,false,ps); c.restore()
        ps.strokeWidth=1.5f; ps.alpha=80; c.drawCircle(cx,cy,r*.55f,ps)
        p.color=cyan; p.alpha=(20+pulse*30).toInt(); c.drawCircle(cx,cy,r*.44f,p); p.alpha=(60+pulse*60).toInt(); c.drawCircle(cx,cy,r*.19f,p)
        p.color=cyan; p.alpha=200; for(i in 0 until 3){val a=Math.toRadians((spin*2+i*120).toDouble()); c.drawCircle(cx+r2*cos(a).toFloat(),cy+r2*sin(a).toFloat(),4f,p)}
        pts.textSize=minOf(width,height)*.04f; pt.textSize=minOf(width,height)*.055f
        c.drawText(timeText,cx,cy-r+20f,pt); c.drawText("${batteryPct}%",cx,cy+r-8f,pt)
        c.drawText(netText,cx-r+10f,cy,pts); c.drawText(storageText,cx+r-10f,cy-10f,pts); c.drawText(ramText,cx+r-10f,cy+14f,pts)
    }
}

// ============================================================================
// 7. OVERLAY SERVICE — TYPED COMMANDS + VOICE
// ============================================================================

class JarvisOverlayService : Service(), TextToSpeech.OnInitListener {
    private lateinit var wm:WindowManager; private lateinit var root:LinearLayout; private lateinit var avatar:JarvisAvatarView
    private lateinit var bubble:TextView; private lateinit var inputRow:LinearLayout; private lateinit var cmdIn:EditText
    private lateinit var lp:WindowManager.LayoutParams; private lateinit var memory:MemoryStore; private lateinit var brain:AiBrain
    private lateinit var tts:TextToSpeech; private var sr:SpeechRecognizer?=null
    private val h=Handler(Looper.getMainLooper()); private val exec=Executors.newSingleThreadExecutor()
    private var sw=1080; private var sh=2200; private var dragging=false; private var inputVis=false
    private val hideR=Runnable{if(::bubble.isInitialized)bubble.visibility=View.GONE;if(::avatar.isInitialized)avatar.pointDir=JarvisAvatarView.PointDir.NONE}
    private val roamR=object:Runnable{override fun run(){if(!dragging&&avatar.state==JarvisAvatarView.State.IDLE&&!inputVis)glideTo(if(Random.nextBoolean())dp(12)else(sw-dp(116)).coerceAtLeast(12),Random.nextInt(dp(120),(sh-dp(260)).coerceAtLeast(200)));h.postDelayed(this,16000L)}}
    private val remR=object:Runnable{override fun run(){val d=memory.getDueReminders();if(d.isNotEmpty()&&avatar.state==JarvisAvatarView.State.IDLE){val i=d.first();memory.markReminded(i.id);glideTo(sw/2-dp(100),dp(160));avatar.pointDir=JarvisAvatarView.PointDir.BOTTOM;speak("You said you'd ${i.task}. How's it going?")};h.postDelayed(this,30000L)}}

    override fun onCreate(){super.onCreate();try{startFG()}catch(_:Exception){};memory=MemoryStore(this);brain=AiBrain(this,memory)
        wm=getSystemService(WINDOW_SERVICE)as WindowManager;val m=resources.displayMetrics;sw=m.widthPixels;sh=m.heightPixels
        tts=TextToSpeech(this,this);setupSR();try{createOverlay()}catch(_:Exception){stopSelf();return};h.postDelayed(roamR,12000L);h.postDelayed(remR,15000L)}

    private fun startFG(){val ch="jch";val n=if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.O){getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(ch,"J",NotificationManager.IMPORTANCE_LOW));Notification.Builder(this,ch)}else @Suppress("DEPRECATION")Notification.Builder(this)
        n.setContentTitle("J.A.R.V.I.S.").setContentText("Tap to type").setSmallIcon(android.R.drawable.ic_btn_speak_now)
        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.UPSIDE_DOWN_CAKE)startForeground(101,n.build(),ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)else startForeground(101,n.build())}

    @SuppressLint("ClickableViewAccessibility")
    private fun createOverlay(){
        root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER_HORIZONTAL}
        bubble=TextView(this).apply{setTextColor(Color.WHITE);textSize=13f;maxWidth=dp(240);setPadding(dp(12),dp(8),dp(12),dp(8))
            background=GradientDrawable().apply{setColor(Color.parseColor("#E6071726"));setStroke(dp(1),Color.parseColor("#00D4FF"));cornerRadius=dp(14).toFloat()};visibility=View.GONE}
        inputRow=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(4),dp(4),dp(4),dp(4))
            background=GradientDrawable().apply{setColor(Color.parseColor("#F00A1929"));setStroke(dp(1),Color.parseColor("#00D4FF"));cornerRadius=dp(20).toFloat()}
            layoutParams=LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,LinearLayout.LayoutParams.WRAP_CONTENT).apply{bottomMargin=dp(6)};visibility=View.GONE}
        cmdIn=EditText(this).apply{hint="Type command...";setHintTextColor(Color.parseColor("#446688"));setTextColor(Color.WHITE);textSize=12f
            setBackgroundColor(Color.TRANSPARENT);setPadding(dp(10),dp(6),dp(6),dp(6));setSingleLine(true)
            imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEND;setWidth(dp(160))
            setOnEditorActionListener{_,a,_->if(a==android.view.inputmethod.EditorInfo.IME_ACTION_SEND){submitCmd();true}else false}}
        val send=TextView(this).apply{text="▶";setTextColor(Color.parseColor("#00D4FF"));textSize=18f;setPadding(dp(6),dp(4),dp(6),dp(4));setOnClickListener{submitCmd()}}
        val mic=TextView(this).apply{text="🎤";textSize=14f;setPadding(dp(4),dp(4),dp(8),dp(4));setOnClickListener{startVoice()}}
        inputRow.addView(cmdIn);inputRow.addView(send);inputRow.addView(mic)
        avatar=JarvisAvatarView(this).apply{layoutParams=LinearLayout.LayoutParams(dp(96),dp(96));character=memory.getCharacter()}
        root.addView(bubble);root.addView(inputRow);root.addView(avatar)
        val ot=if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.O)WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION")WindowManager.LayoutParams.TYPE_PHONE
        lp=WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.WRAP_CONTENT,ot,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,PixelFormat.TRANSLUCENT)
            .apply{gravity=Gravity.TOP or Gravity.START;x=sw-dp(120);y=sh/3}
        var ix=0;iy=0;var tx=0f;var ty=0f
        avatar.setOnTouchListener{_,e->when(e.action){
            MotionEvent.ACTION_DOWN->{dragging=true;ix=lp.x;iy=lp.y;tx=e.rawX;ty=e.rawY;true}
            MotionEvent.ACTION_MOVE->{lp.x=(ix+(e.rawX-tx).toInt()).coerceIn(0,(sw-dp(96)).coerceAtLeast(0));lp.y=(iy+(e.rawY-ty).toInt()).coerceIn(0,(sh-dp(96)).coerceAtLeast(0));wm.updateViewLayout(root,lp);true}
            MotionEvent.ACTION_UP->{dragging=false;if(abs(e.rawX-tx)<18&&abs(e.rawY-ty)<18)toggleInput();true};else->false}}
        wm.addView(root,lp)}

    private fun toggleInput(){
        if(inputVis){inputRow.visibility=View.GONE;inputVis=false;lp.flags=WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;wm.updateViewLayout(root,lp)}
        else{inputRow.visibility=View.VISIBLE;inputVis=true;cmdIn.text.clear()
            lp.flags=WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;wm.updateViewLayout(root,lp)
            h.postDelayed({cmdIn.requestFocus();(getSystemService(INPUT_METHOD_SERVICE)as android.view.inputmethod.InputMethodManager).showSoftInput(cmdIn,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)},200L)
            showB("Type your command, sir...")}}

    private fun submitCmd(){val t=cmdIn.text.toString().trim();if(t.isEmpty())return;cmdIn.text.clear()
        (getSystemService(INPUT_METHOD_SERVICE)as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(cmdIn.windowToken,0);process(t)}

    private fun startVoice(){if(sr==null){showB("Voice unavailable. Type instead.");return}
        (getSystemService(INPUT_METHOD_SERVICE)as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(cmdIn.windowToken,0)
        tts.stop();sr?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply{putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);putExtra(RecognizerIntent.EXTRA_LANGUAGE,Locale.getDefault())})}

    private fun setupSR(){try{if(!SpeechRecognizer.isRecognitionAvailable(this))return
        sr=SpeechRecognizer.createSpeechRecognizer(this).apply{setRecognitionListener(object:RecognitionListener{
            override fun onReadyForSpeech(p:Bundle?){avatar.state=JarvisAvatarView.State.LISTENING;showB("Listening...")}
            override fun onBeginningOfSpeech(){};override fun onRmsChanged(r:Float){};override fun onBufferReceived(b:ByteArray?){}
            override fun onEndOfSpeech(){avatar.state=JarvisAvatarView.State.THINKING;showB("Thinking...")}
            override fun onError(e:Int){avatar.state=JarvisAvatarView.State.IDLE;showB("Missed that. Try typing.");hideB(3000)}
            override fun onResults(r:Bundle?){val s=r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull();if(!s.isNullOrBlank())process(s)else{avatar.state=JarvisAvatarView.State.IDLE;hideB(1500)}}
            override fun onPartialResults(p:Bundle?){};override fun onEvent(t:Int,p:Bundle?){}})}}catch(_:Exception){sr=null}}

    private fun process(text:String){avatar.state=JarvisAvatarView.State.THINKING;showB("YOU: $text")
        exec.execute{val r=brain.think(text);h.post{r.pointExactXY?.let{(bx,by)->pointAt(bx,by)}?:r.pointTarget?.let{moveDir(it)};speak(r.speech)}}}

    private fun moveDir(t:String){when(t){"TOP"->{glideTo(sw/2-dp(48),dp(140));avatar.pointDir=JarvisAvatarView.PointDir.TOP};"BOTTOM"->{glideTo(sw/2-dp(48),sh-dp(260));avatar.pointDir=JarvisAvatarView.PointDir.BOTTOM}
        "LEFT"->{glideTo(dp(32),sh/2-dp(48));avatar.pointDir=JarvisAvatarView.PointDir.LEFT};"RIGHT"->{glideTo(sw-dp(128),sh/2-dp(48));avatar.pointDir=JarvisAvatarView.PointDir.RIGHT}
        "CENTER"->{glideTo(sw/2-dp(48),sh/2-dp(48));avatar.pointDir=JarvisAvatarView.PointDir.NONE}}}

    private fun pointAt(bx:Int,by:Int){val o=dp(96);if(bx>sw/2){glideTo((bx-o-dp(36)).coerceAtLeast(12),(by-o/2).coerceIn(80,(sh-o-80).coerceAtLeast(80)));avatar.pointDir=JarvisAvatarView.PointDir.RIGHT}
        else{glideTo((bx+dp(36)).coerceAtMost((sw-o-12).coerceAtLeast(12)),(by-o/2).coerceIn(80,(sh-o-80).coerceAtLeast(80)));avatar.pointDir=JarvisAvatarView.PointDir.LEFT}}

    private fun glideTo(tx:Int,ty:Int){val sx=lp.x;val sy=lp.y;ValueAnimator.ofFloat(0f,1f).apply{duration=650L;interpolator=DecelerateInterpolator()
        addUpdateListener{val f=it.animatedValue as Float;lp.x=(sx+(tx-sx)*f).toInt();lp.y=(sy+(ty-sy)*f).toInt();if(root.isAttachedToWindow)wm.updateViewLayout(root,lp)};start()}}

    private fun speak(t:String){avatar.state=JarvisAvatarView.State.SPEAKING;showB(t);tts.speak(t,TextToSpeech.QUEUE_FLUSH,null,"j")}
    private fun showB(t:String){h.removeCallbacks(hideR);bubble.text=t;bubble.visibility=View.VISIBLE}
    private fun hideB(ms:Long){h.removeCallbacks(hideR);h.postDelayed(hideR,ms)}

    override fun onInit(s:Int){if(s==TextToSpeech.SUCCESS){if(tts.setLanguage(Locale.UK)==TextToSpeech.LANG_MISSING_DATA)tts.setLanguage(Locale.US)
        tts.setPitch(0.92f);tts.setSpeechRate(1.05f);tts.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
            override fun onStart(u:String?){};override fun onDone(u:String?){h.post{avatar.state=JarvisAvatarView.State.IDLE;hideB(3500)}}
            @Deprecated("")override fun onError(u:String?){h.post{avatar.state=JarvisAvatarView.State.IDLE}}});speak("J.A.R.V.I.S. online. Tap me to type.")}}

    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
    override fun onDestroy(){h.removeCallbacksAndMessages(null);exec.shutdownNow();sr?.destroy();tts.stop();tts.shutdown();if(::root.isInitialized&&root.isAttachedToWindow)wm.removeView(root);super.onDestroy()}
    override fun onBind(i:Intent?)=null
}
