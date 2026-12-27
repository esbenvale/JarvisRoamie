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
import kotlin.math.sin
import kotlin.random.Random

// ============================================================================
// 1. MEMORY & AI SETTINGS STORE
// ============================================================================

data class Commitment(
    val id: String,
    val task: String,
    val remindAtMillis: Long,
    val reminded: Boolean = false,
    val done: Boolean = false
)

data class AiConfig(
    val mode: String,
    val endpoint: String,
    val apiKey: String,
    val model: String
)

class MemoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("jarvis_roamie_prefs", Context.MODE_PRIVATE)

    fun saveAiConfig(config: AiConfig) {
        prefs.edit()
            .putString("ai_mode", config.mode)
            .putString("ai_endpoint", config.endpoint.trim())
            .putString("ai_key", config.apiKey.trim())
            .putString("ai_model", config.model.trim())
            .apply()
    }

    fun getAiConfig(): AiConfig = AiConfig(
        mode = prefs.getString("ai_mode", "OFFLINE") ?: "OFFLINE",
        endpoint = prefs.getString("ai_endpoint", "") ?: "",
        apiKey = prefs.getString("ai_key", "") ?: "",
        model = prefs.getString("ai_model", "") ?: ""
    )

    fun addCommitment(task: String, delayMinutes: Int = 10): Commitment {
        val list = getCommitments().toMutableList()
        val item = Commitment(
            id = UUID.randomUUID().toString(),
            task = task.trim(),
            remindAtMillis = System.currentTimeMillis() + (delayMinutes.coerceAtLeast(1) * 60_000L)
        )
        list.add(item)
        saveCommitments(list)
        return item
    }

    fun getCommitments(): List<Commitment> {
        val arr = JSONArray(prefs.getString("commitments_json", "[]") ?: "[]")
        return List(arr.length()) { i ->
            val obj = arr.getJSONObject(i)
            Commitment(
                id = obj.getString("id"),
                task = obj.getString("task"),
                remindAtMillis = obj.getLong("remindAtMillis"),
                reminded = obj.optBoolean("reminded", false),
                done = obj.optBoolean("done", false)
            )
        }
    }

    fun getActiveCommitments(): List<Commitment> = getCommitments().filter { !it.done }

    fun getDueReminders(): List<Commitment> {
        val now = System.currentTimeMillis()
        return getCommitments().filter { !it.done && !it.reminded && it.remindAtMillis <= now }
    }

    fun markReminded(id: String) {
        saveCommitments(getCommitments().map { if (it.id == id) it.copy(reminded = true) else it })
    }

    fun markDoneByKeyword(keyword: String): Boolean {
        val key = keyword.lowercase(Locale.getDefault()).trim()
        var matched = false
        val updated = getCommitments().map {
            if (!it.done && (key == "all" || it.task.lowercase(Locale.getDefault()).contains(key))) {
                matched = true
                it.copy(done = true)
            } else it
        }
        if (matched) saveCommitments(updated)
        return matched
    }

    fun clearAllCommitments() = saveCommitments(emptyList())

    private fun saveCommitments(list: List<Commitment>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().apply {
                put("id", it.id)
                put("task", it.task)
                put("remindAtMillis", it.remindAtMillis)
                put("reminded", it.reminded)
                put("done", it.done)
            })
        }
        prefs.edit().putString("commitments_json", arr.toString()).apply()
    }
}

// ============================================================================
// 2. FILE FINDER (OPENS ANY SPECIFIED FILE FROM STORAGE)
// ============================================================================

class FileFinder(private val context: Context) {

    fun hasStorageAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun findAndOpenFile(rawQuery: String): String {
        if (!hasStorageAccess()) {
            return "I need All Files Access first, sir. Tap Grant All Files Access in the app."
        }

        val tokens = rawQuery.lowercase(Locale.getDefault())
            .replace(Regex("[^a-z0-9. ]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() && it !in setOf("file", "document", "doc", "open", "my", "the", "a", "find") }

        if (tokens.isEmpty()) return "Tell me the name of the file you want opened, sir."

        val root = Environment.getExternalStorageDirectory()
        val searchDirs = listOf(
            File(root, "Download"),
            File(root, "Documents"),
            File(root, "Pictures"),
            File(root, "DCIM"),
            File(root, "Music"),
            File(root, "Movies"),
            File(root, "Recordings"),
            root
        ).filter { it.exists() && it.isDirectory }

        var bestFile: File? = null
        var bestScore = 0
        val visited = HashSet<String>()

        for (dir in searchDirs) {
            val match = searchDir(dir, tokens, visited, maxDepth = if (dir == root) 2 else 4)
            if (match != null && match.second > bestScore) {
                bestFile = match.first
                bestScore = match.second
                if (bestScore >= tokens.size * 3) break
            }
        }

        return if (bestFile != null) openFile(bestFile)
        else "I searched your storage, sir, but couldn't find any file matching '${tokens.joinToString(" ")}'."
    }

    private fun searchDir(
        dir: File,
        tokens: List<String>,
        visited: HashSet<String>,
        maxDepth: Int,
        depth: Int = 0
    ): Pair<File, Int>? {
        if (depth > maxDepth) return null
        if (!visited.add(dir.absolutePath)) return null
        if (dir.name.startsWith(".") || dir.name.equals("Android", ignoreCase = true)) return null

        val children = dir.listFiles() ?: return null
        var best: Pair<File, Int>? = null

        for (file in children) {
            if (file.isFile) {
                val name = file.name.lowercase(Locale.getDefault())
                var score = 0
                for (t in tokens) {
                    if (name == t || name.substringBeforeLast('.') == t) score += 3
                    else if (name.contains(t)) score += 1
                }
                if (score > 0 && (best == null || score > best.second)) {
                    best = file to score
                }
            } else if (file.isDirectory) {
                val sub = searchDir(file, tokens, visited, maxDepth, depth + 1)
                if (sub != null && (best == null || sub.second > best.second)) {
                    best = sub
                }
            }
        }
        return best
    }

    private fun openFile(file: File): String {
        return try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val ext = file.extension.lowercase(Locale.getDefault())
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(viewIntent, "Open ${file.name}").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            "Opening ${file.name}, sir."
        } catch (e: Exception) {
            "I found ${file.name}, sir, but no installed app can open that format."
        }
    }
}

// ============================================================================
// 3. DEVICE ACTIONS (APPS, HARDWARE, MEDIA, ALARMS, NAV, DIAGNOSTICS)
// ============================================================================
// ============================================================================
// 3. DEVICE ACTIONS (APPS, HARDWARE, MEDIA, ALARMS, NAV, DIAGNOSTICS)
// ============================================================================

class DeviceActions(private val context: Context) {

    val fileFinder = FileFinder(context)

    fun openAppOrFile(targetName: String): String {
        val clean = targetName.lowercase(Locale.getDefault()).trim()
        if (Regex(".*\\.(pdf|docx?|xlsx?|pptx?|txt|csv|jpg|jpeg|png|gif|mp4|mp3|wav|zip|apk)$").matches(clean)) {
            return fileFinder.findAndOpenFile(clean)
        }

        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val apps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }

        val match = apps.firstOrNull { it.loadLabel(pm).toString().lowercase(Locale.getDefault()) == clean }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase(Locale.getDefault()).contains(clean) }

        return if (match != null) {
            val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launch != null) {
                context.startActivity(launch)
                "Opening ${match.loadLabel(pm)}, sir."
            } else "I found ${match.loadLabel(pm)}, sir, but couldn't launch it."
        } else {
            fileFinder.findAndOpenFile(clean)
        }
    }

    fun openDownloads(): String {
        return try {
            context.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening your Downloads folder, sir."
        } catch (e: Exception) {
            "Could not open the Downloads app, sir."
        }
    }

    fun openCamera(): String {
        return try {
            context.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Engaging camera optics, sir."
        } catch (e: Exception) {
            openAppOrFile("camera")
        }
    }

    fun toggleFlashlight(on: Boolean): String {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return "No flashlight hardware detected on this device."
            cm.setTorchMode(id, on)
            if (on) "Flashlight engaged, sir." else "Flashlight disengaged."
        } catch (e: Exception) {
            "Unable to access flashlight right now, sir."
        }
    }

    fun adjustVolume(action: String): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return when (action) {
            "UP" -> { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI); "Volume raised, sir." }
            "DOWN" -> { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI); "Volume lowered, sir." }
            "MUTE" -> { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI); "Media audio muted, sir." }
            "UNMUTE" -> { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI); "Media audio restored, sir." }
            "MAX" -> { am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), AudioManager.FLAG_SHOW_UI); "Volume set to maximum, sir." }
            else -> "Audio unchanged."
        }
    }

    fun mediaControl(cmd: String): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val key = when (cmd) {
            "PLAY_PAUSE" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "NEXT" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "PREV" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return "Unknown media command."
        }
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        return when (cmd) {
            "NEXT" -> "Skipping to next track, sir."
            "PREV" -> "Returning to previous track."
            else -> "Playback toggled, sir."
        }
    }

    fun setTimer(cmd: String): String {
        val num = Regex("\\d+").find(cmd)?.value?.toIntOrNull()
            ?: return "Please specify how long to set the timer for, sir."
        val sec = when {
            cmd.contains("hour") -> num * 3600
            cmd.contains("minute") -> num * 60
            else -> num
        }
        return try {
            context.startActivity(Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, sec)
                putExtra(AlarmClock.EXTRA_MESSAGE, "J.A.R.V.I.S. Timer")
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            "Timer set for $num ${if (cmd.contains("hour")) "hours" else if (cmd.contains("minute")) "minutes" else "seconds"}, sir."
        } catch (e: Exception) {
            "No compatible clock app found to set a timer."
        }
    }

    fun setAlarm(cmd: String): String {
        val nums = Regex("\\d+").findAll(cmd).map { it.value.toInt() }.toList()
        if (nums.isEmpty()) return "What time should I set the alarm for, sir?"
        var hour = nums[0]
        val min = if (nums.size > 1) nums[1] else 0
        if ((cmd.contains("pm") || cmd.contains("p.m.")) && hour < 12) hour += 12
        if ((cmd.contains("am") || cmd.contains("a.m.")) && hour == 12) hour = 0

        return try {
            context.startActivity(Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
                putExtra(AlarmClock.EXTRA_MINUTES, min.coerceIn(0, 59))
                putExtra(AlarmClock.EXTRA_MESSAGE, "J.A.R.V.I.S. Alarm")
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            "Alarm set for %02d:%02d, sir.".format(hour.coerceIn(0, 23), min.coerceIn(0, 59))
        } catch (e: Exception) {
            "Unable to set alarm on this device."
        }
    }

    fun addCalendarEvent(title: String): String {
        return try {
            context.startActivity(Intent(Intent.ACTION_INSERT).apply {
                data = CalendarContract.Events.CONTENT_URI
                putExtra(CalendarContract.Events.TITLE, title.ifBlank { "New Event" })
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            "Opening calendar to schedule '$title', sir."
        } catch (e: Exception) {
            "Could not find a calendar app, sir."
        }
    }

    fun copyToClipboard(text: String): String {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("J.A.R.V.I.S.", text))
        return "Copied '$text' to your clipboard, sir."
    }

    fun openSettingsPanel(type: String): String {
        val action = when (type) {
            "WIFI" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS
            "BLUETOOTH" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "DISPLAY" -> Settings.ACTION_DISPLAY_SETTINGS
            "SOUND" -> Settings.ACTION_SOUND_SETTINGS
            "LOCATION" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "BATTERY" -> Intent.ACTION_POWER_USAGE_SUMMARY
            else -> Settings.ACTION_SETTINGS
        }
        context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opening $type settings, sir."
    }

    fun openUrl(url: String) {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun navigateTo(place: String): String {
        val uri = Uri.parse("google.navigation:q=${URLEncoder.encode(place, "UTF-8")}")
        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Plotting navigation to $place, sir."
        } catch (e: Exception) {
            openUrl("https://www.google.com/maps/search/?api=1&query=${URLEncoder.encode(place, "UTF-8")}")
            "Opening maps for $place, sir."
        }
    }

    fun dialNumber(raw: String): String {
        val clean = raw.replace(Regex("[^0-9+*#]"), "")
        if (clean.isEmpty()) return "I didn't catch a valid phone number, sir."
        context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opening dialer for $clean, sir."
    }

    fun composeSms(target: String, message: String): String {
        context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$target")).apply {
            putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        return "Drafting your text message, sir."
    }

    fun composeEmail(subject: String): String {
        return try {
            context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
                putExtra(Intent.EXTRA_SUBJECT, subject)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            "Opening your email client, sir."
        } catch (e: Exception) {
            "No email app configured on this device, sir."
        }
    }

    fun getFullSystemDiagnostics(): String {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = if (bm.isCharging) "charging" else "on battery"

        val stat = StatFs(Environment.getDataDirectory().path)
        val freeGb = (stat.availableBlocksLong * stat.blockSizeLong) / (1024L * 1024L * 1024L)

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val availRamMb = memInfo.availMem / (1024L * 1024L)

        val netStatus = try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            when {
                caps == null -> "offline"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "connected to Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "on mobile data"
                else -> "online"
            }
        } catch (_: Exception) {
            "network active"
        }

        val time = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
        return "Systems nominal, sir. It is $time, power is at $pct percent ($charging), $netStatus, with $freeGb gigabytes free storage and $availRamMb megabytes free RAM."
    }
}

// ============================================================================
// 4. ON-SCREEN ACCESSIBILITY VISION ("PLS HELP TO DO THIS")
// ============================================================================

data class ScreenElement(val label: String, val clickable: Boolean, val bounds: Rect) {
    val centerX: Int get() = bounds.centerX()
    val centerY: Int get() = bounds.centerY()
}

class JarvisAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun readScreenElements(maxItems: Int = 50): List<ScreenElement> {
        val root = rootInActiveWindow ?: return emptyList()
        val list = mutableListOf<ScreenElement>()
        traverse(root, list, maxItems)
        return list
    }

    private fun traverse(node: AccessibilityNodeInfo?, out: MutableList<ScreenElement>, limit: Int) {
        if (node == null || out.size >= limit) return
        if (node.isVisibleToUser) {
            val text = node.text?.toString()?.trim()
            val desc = node.contentDescription?.toString()?.trim()
            val label = when {
                !text.isNullOrEmpty() -> text
                !desc.isNullOrEmpty() -> desc
                else -> ""
            }
            if (label.isNotEmpty()) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.width() > 0 && rect.height() > 0) {
                    out.add(ScreenElement(label, node.isClickable, rect))
                }
            }
        }
        for (i in 0 until node.childCount) {
            traverse(node.getChild(i), out, limit)
        }
    }

    fun findElement(query: String): ScreenElement? {
        val q = query.lowercase(Locale.getDefault()).trim()
        if (q.isEmpty()) return null
        val items = readScreenElements(80)
        return items.firstOrNull { it.label.lowercase(Locale.getDefault()) == q }
            ?: items.firstOrNull { it.clickable && it.label.lowercase(Locale.getDefault()).contains(q) }
            ?: items.firstOrNull { it.label.lowercase(Locale.getDefault()).contains(q) }
    }

    fun clickElementByLabel(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        return findAndClick(root, query.lowercase(Locale.getDefault()).trim())
    }

    private fun findAndClick(node: AccessibilityNodeInfo?, q: String): Boolean {
        if (node == null || q.isEmpty()) return false
        val label = (node.text?.toString() ?: node.contentDescription?.toString() ?: "").lowercase(Locale.getDefault())
        if (label.contains(q) && label.isNotBlank()) {
            var target: AccessibilityNodeInfo? = node
            while (target != null) {
                if (target.isClickable) return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                target = target.parent
            }
        }
        for (i in 0 until node.childCount) {
            if (findAndClick(node.getChild(i), q)) return true
        }
        return false
    }

    fun scrollScreen(forward: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        return scrollRecursive(
            root,
            if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        )
    }

    private fun scrollRecursive(node: AccessibilityNodeInfo?, action: Int): Boolean {
        if (node == null) return false
        if (node.isScrollable) return node.performAction(action)
        for (i in 0 until node.childCount) {
            if (scrollRecursive(node.getChild(i), action)) return true
        }
        return false
    }

    fun goBack() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome() = performGlobalAction(GLOBAL_ACTION_HOME)
    fun openRecents() = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun openNotifications() = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun openQuickSettings() = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
    fun takeScreenshotAction(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) else false

    fun getCurrentPackageName(): String = rootInActiveWindow?.packageName?.toString() ?: "unknown"
}

// ============================================================================
// 5. AI & COMMAND BRAIN
// ============================================================================

data class BrainResponse(
    val speech: String,
    val pointTarget: String? = null,
    val pointExactXY: Pair<Int, Int>? = null
)

class AiBrain(private val context: Context, private val memory: MemoryStore) {

    private val actions = DeviceActions(context)

    fun think(userInput: String): BrainResponse {
        val config = memory.getAiConfig()

        val quick = tryBuiltInCommand(userInput)
        if (quick != null) return quick

        if (config.mode == "OFFLINE" || config.endpoint.isBlank()) {
            return handleOfflineHelpOrFallback(userInput)
        }

        return try {
            callAiWithScreenVision(userInput, config)
        } catch (e: Exception) {
            BrainResponse("AI connection failed (${e.message}), sir. Local controls remain active.")
        }
    }

    private fun tryBuiltInCommand(raw: String): BrainResponse? {
        val trimmedRaw = raw.trim()
        val cmd = trimmedRaw.lowercase(Locale.getDefault())
        val acc = JarvisAccessibilityService.instance

        if (cmd == "jarvis" || cmd == "hey jarvis" || cmd == "hello" || cmd == "hi jarvis") {
            return BrainResponse("At your service, sir. How may I assist you?")
        }

        if (cmd.startsWith("open file ") || cmd.startsWith("find file ") ||
            cmd.startsWith("open document ") || cmd.startsWith("open pdf ") || cmd.startsWith("find document ")
        ) {
            val q = cmd.replace(Regex("^(open file|find file|open document|open pdf|find document)\\s+"), "")
            return BrainResponse(actions.fileFinder.findAndOpenFile(q))
        }

        if (cmd == "open downloads" || cmd == "open my files" || cmd == "open file manager") {
            return BrainResponse(actions.openDownloads())
        }
        if (cmd == "open camera" || cmd == "take a photo" || cmd == "take a picture") {
            return BrainResponse(actions.openCamera())
        }
        if (cmd.startsWith("open ") || cmd.startsWith("launch ")) {
            val target = cmd.removePrefix("open ").removePrefix("launch ").trim()
            return when {
                target.contains("wi-fi") || target.contains("wifi") -> BrainResponse(actions.openSettingsPanel("WIFI"))
                target.contains("bluetooth") -> BrainResponse(actions.openSettingsPanel("BLUETOOTH"))
                target.contains("display") -> BrainResponse(actions.openSettingsPanel("DISPLAY"))
                target.contains("sound") -> BrainResponse(actions.openSettingsPanel("SOUND"))
                target.contains("location") -> BrainResponse(actions.openSettingsPanel("LOCATION"))
                target == "settings" -> BrainResponse(actions.openSettingsPanel("MAIN"))
                target.contains("notification") -> { acc?.openNotifications(); BrainResponse("Opening notifications, sir.") }
                target.contains("quick settings") -> { acc?.openQuickSettings(); BrainResponse("Opening quick settings, sir.") }
                else -> BrainResponse(actions.openAppOrFile(target))
            }
        }

        if (cmd.startsWith("where is ") || cmd.startsWith("point to ") || cmd.startsWith("find button ") || cmd.startsWith("show me ")) {
            val target = cmd.replace(Regex("^(where is|point to|find button|show me)\\s+(the\\s+)?"), "")
                .replace(" button", "").trim()
            if (acc == null) return BrainResponse("Please enable J.A.R.V.I.S. On-Screen Helper in Accessibility settings first, sir.")
            val el = acc.findElement(target)
            return if (el != null) {
                Br
