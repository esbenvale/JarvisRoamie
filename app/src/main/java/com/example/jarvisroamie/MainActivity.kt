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
                BrainResponse("Right here, sir. Pointing at '${el.label}'.", pointExactXY = el.centerX to el.centerY)
            } else {
                BrainResponse("I scanned the screen, sir, but don't see '$target' right now.")
            }
        }

        if (cmd.startsWith("click ") || cmd.startsWith("tap ") || cmd.startsWith("press ")) {
            val target = cmd.replace(Regex("^(click|tap|press)\\s+(on\\s+)?(the\\s+)?"), "").trim()
            if (acc == null) return BrainResponse("Please enable J.A.R.V.I.S. On-Screen Helper so I can tap buttons for you, sir.")
            return if (acc.clickElementByLabel(target)) BrainResponse("Tapped '$target', sir.")
            else BrainResponse("I couldn't find a clickable '$target' button on this screen.")
        }

        if (cmd == "go back" || cmd == "back") { acc?.goBack(); return BrainResponse("Going back, sir.") }
        if (cmd == "go home" || cmd == "home screen") { acc?.goHome(); return BrainResponse("Returning home, sir.") }
        if (cmd.contains("recent apps")) { acc?.openRecents(); return BrainResponse("Opening recent applications, sir.") }
        if (cmd.contains("scroll down")) { acc?.scrollScreen(true); return BrainResponse("Scrolling down, sir.") }
        if (cmd.contains("scroll up")) { acc?.scrollScreen(false); return BrainResponse("Scrolling up, sir.") }
        if (cmd.contains("screenshot")) {
            val ok = acc?.takeScreenshotAction() == true
            return BrainResponse(if (ok) "Screenshot captured, sir." else "Enable On-Screen Helper to let me take screenshots.")
        }

        if (cmd.contains("flashlight on") || cmd.contains("torch on") || cmd.contains("turn on light") || cmd.contains("turn on the light")) {
            return BrainResponse(actions.toggleFlashlight(true))
        }
        if (cmd.contains("flashlight off") || cmd.contains("torch off") || cmd.contains("turn off light") || cmd.contains("turn off the light")) {
            return BrainResponse(actions.toggleFlashlight(false))
        }
        if (cmd.contains("volume up") || cmd.contains("louder")) return BrainResponse(actions.adjustVolume("UP"))
        if (cmd.contains("volume down") || cmd.contains("quieter")) return BrainResponse(actions.adjustVolume("DOWN"))
        if (cmd.contains("unmute")) return BrainResponse(actions.adjustVolume("UNMUTE"))
        if (cmd.contains("mute")) return BrainResponse(actions.adjustVolume("MUTE"))
        if (cmd.contains("max volume")) return BrainResponse(actions.adjustVolume("MAX"))

        if (cmd == "pause" || cmd == "play" || cmd.contains("pause music") || cmd.contains("resume music")) {
            return BrainResponse(actions.mediaControl("PLAY_PAUSE"))
        }
        if (cmd.contains("next song") || cmd.contains("next track") || cmd == "skip") return BrainResponse(actions.mediaControl("NEXT"))
        if (cmd.contains("previous song") || cmd.contains("previous track")) return BrainResponse(actions.mediaControl("PREV"))

        if (cmd.contains("timer")) return BrainResponse(actions.setTimer(cmd))
        if (cmd.contains("alarm")) return BrainResponse(actions.setAlarm(cmd))
        if (cmd.startsWith("add event ") || cmd.startsWith("schedule ")) {
            val title = cmd.replace(Regex("^(add event|schedule)\\s+"), "")
            return BrainResponse(actions.addCalendarEvent(title))
        }
        if (cmd.startsWith("copy ") && trimmedRaw.length > 5) {
            return BrainResponse(actions.copyToClipboard(trimmedRaw.substring(5).trim()))
        }
        if (cmd.startsWith("navigate to ") || cmd.startsWith("directions to ")) {
            val place = cmd.replace(Regex("^(navigate to|directions to)\\s+"), "")
            return BrainResponse(actions.navigateTo(place))
        }
        if (cmd.startsWith("call ")) return BrainResponse(actions.dialNumber(cmd.removePrefix("call ")))
        if (cmd.startsWith("text ") || cmd.startsWith("message ")) {
            return BrainResponse(actions.composeSms("", cmd.removePrefix("text ").removePrefix("message ")))
        }
        if (cmd.startsWith("email ") || cmd.startsWith("send email")) {
            return BrainResponse(actions.composeEmail(cmd.removePrefix("email ").removePrefix("send email").trim()))
        }
        if (cmd.contains("youtube")) {
            val q = cmd.replace(Regex("(play|search|on youtube|youtube)"), "").trim()
            actions.openUrl("https://www.youtube.com/results?search_query=${URLEncoder.encode(q, "UTF-8")}")
            return BrainResponse("Searching YouTube for $q, sir.")
        }
        if (cmd.startsWith("search ") || cmd.startsWith("google ")) {
            val q = cmd.removePrefix("search ").removePrefix("google ").trim()
            actions.openUrl("https://www.google.com/search?q=${URLEncoder.encode(q, "UTF-8")}")
            return BrainResponse("Searching the web for $q, sir.")
        }

        tryQuickMath(cmd)?.let { return BrainResponse(it) }

        if (cmd.contains("battery") || cmd.contains("system status") || cmd.contains("diagnostics")) {
            return BrainResponse(actions.getFullSystemDiagnostics())
        }
        if (cmd == "time" || cmd.contains("what time")) {
            val t = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
            return BrainResponse("The time is $t, sir.")
        }
        if (cmd == "date" || cmd.contains("what day") || cmd.contains("today's date")) {
            val d = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(Date())
            return BrainResponse("Today is $d, sir.")
        }

        if (cmd.startsWith("remind me to ") || cmd.startsWith("i need to ") || cmd.startsWith("i'm going to ") || cmd.startsWith("i will ")) {
            val mins = Regex("in (\\d+) minute").find(cmd)?.groupValues?.get(1)?.toIntOrNull() ?: 10
            val task = trimmedRaw
                .replace(Regex("(?i)^(remind me to|i need to|i'm going to|i will)\\s+"), "")
                .replace(Regex("(?i)\\s+in \\d+ minutes?"), "")
                .trim()
            if (task.isNotEmpty()) {
                memory.addCommitment(task, mins)
                return BrainResponse("Noted, sir. I'll remember you said you'd $task, and remind you in $mins minutes.")
            }
        }
        if (cmd.contains("what did i say") || cmd.contains("my reminders") || cmd.contains("my tasks")) {
            val active = memory.getActiveCommitments()
            return if (active.isEmpty()) BrainResponse("No active commitments, sir.")
            else BrainResponse("You committed to: ${active.joinToString("; ") { it.task }}.")
        }
        if (cmd.startsWith("i finished ") || cmd.startsWith("done with ")) {
            val target = cmd.removePrefix("i finished ").removePrefix("done with ").trim()
            val ok = memory.markDoneByKeyword(target)
            return BrainResponse(if (ok) "Marked '$target' complete, sir." else "Good job, sir.")
        }

        return null
    }

    private fun tryQuickMath(cmd: String): String? {
        val normalized = cmd
            .replace("what is ", "")
            .replace("calculate ", "")
            .replace("plus", "+")
            .replace("minus", "-")
            .replace("times", "*")
            .replace("multiplied by", "*")
            .replace("x", "*")
            .replace("divided by", "/")
            .trim()
        val m = Regex("^(-?\\d+(?:\\.\\d+)?)\\s*([+\\-*/])\\s*(-?\\d+(?:\\.\\d+)?)$").find(normalized) ?: return null
        val a = m.groupValues[1].toDoubleOrNull() ?: return null
        val op = m.groupValues[2]
        val b = m.groupValues[3].toDoubleOrNull() ?: return null
        val res = when (op) {
            "+" -> a + b
            "-" -> a - b
            "*" -> a * b
            "/" -> if (b == 0.0) return "Cannot divide by zero, sir." else a / b
            else -> return null
        }
        val formatted = if (res % 1.0 == 0.0) res.toLong().toString() else "%.2f".format(res)
        return "The answer is $formatted, sir."
    }

    private fun handleOfflineHelpOrFallback(userInput: String): BrainResponse {
        val cmd = userInput.lowercase(Locale.getDefault())
        if (cmd.contains("help") || cmd.contains("do this") || cmd.contains("what's on my screen") || cmd.contains("how do i")) {
            val acc = JarvisAccessibilityService.instance
                ?: return BrainResponse("Turn on J.A.R.V.I.S. On-Screen Helper in my control panel so I can see your screen and help you, sir.")

            val elements = acc.readScreenElements(45)
            val words = cmd.split(Regex("\\s+")).filter { it.length >= 3 && it !in setOf("pls", "please", "help", "this", "how", "what", "the", "with") }
            for (w in words) {
                val match = elements.firstOrNull { it.clickable && it.label.lowercase(Locale.getDefault()).contains(w) }
                    ?: elements.firstOrNull { it.label.lowercase(Locale.getDefault()).contains(w) }
                if (match != null) {
                    return BrainResponse(
                        speech = "Try '${match.label}' right here, sir. Say 'click ${match.label}' if you want me to tap it.",
                        pointExactXY = match.centerX to match.centerY
                    )
                }
            }

            val clickables = elements.filter { it.clickable }
            if (clickables.isEmpty()) {
                return BrainResponse("I see the screen, sir, but no labeled buttons stand out. Connect a free Groq or Gemini key in my panel for deeper guidance.")
            }
            val topButtons = clickables.take(4).joinToString(", ") { it.label }
            val first = clickables.first()
            return BrainResponse(
                speech = "On this screen I see buttons like: $topButtons. Tell me 'click' or 'point to' any of them, sir.",
                pointExactXY = first.centerX to first.centerY
            )
        }

        return BrainResponse("I heard '$userInput', sir. Say 'open [app or file]', 'pls help me do this', 'where is [button]', or connect a free AI key in my panel.")
    }

    private fun callAiWithScreenVision(userInput: String, config: AiConfig): BrainResponse {
        val activeTasks = memory.getActiveCommitments().joinToString("\n") { "- ${it.task}" }.ifBlank { "None" }
        val acc = JarvisAccessibilityService.instance
        val screenSummary = if (acc != null) {
            val items = acc.readScreenElements(35)
            "Current app: ${acc.getCurrentPackageName()}\nVisible UI elements [label | clickable | center (x,y)]:\n" +
                items.joinToString("\n") { "- \"${it.label}\" | click=${it.clickable} | (${it.centerX},${it.centerY})" }
        } else {
            "On-screen vision not enabled."
        }

        val systemPrompt = """
            You are J.A.R.V.I.S., a witty, loyal floating AI sidekick on the user's Android screen.
            Keep replies short (1-2 clear spoken sentences) and address the user as "sir".
            
            User's remembered tasks:
            $activeTasks
            
            Live screen elements right now:
            $screenSummary
            
            When the user asks "pls help to do this" or asks how to do something on screen, look at the Live screen elements above, explain the exact next step, and attach an action tag at the END:
            - Point directly at a button using its exact coordinates: [[POINT_XY: x, y]]
            - Tap a button automatically if asked: [[CLICK: exact label]]
            - Open an app or file: [[OPEN: name]]
            - Remember a task: [[REMEMBER: short task | minutes]]
        """.trimIndent()

        val payload = JSONObject().apply {
            put("model", config.model)
            put("temperature", 0.5)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
                put(JSONObject().put("role", "user").put("content", userInput))
            })
        }

        val conn = (URL(config.endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            if (config.apiKey.isNotBlank()) setRequestProperty("Authorization", "Bearer ${config.apiKey}")
        }

        OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val body = BufferedReader(InputStreamReader(stream)).use { it.readText() }
        if (conn.responseCode !in 200..299) throw RuntimeException("HTTP ${conn.responseCode}")

        var reply = JSONObject(body)
            .getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content").trim()

        var exactPoint: Pair<Int, Int>? = null
        Regex("\\[\\[POINT_XY:\\s*(\\d+)\\s*,\\s*(\\d+)\\s*]]").find(reply)?.let { m ->
            exactPoint = m.groupValues[1].toInt() to m.groupValues[2].toInt()
        }
        Regex("\\[\\[CLICK:\\s*([^\\]]+)\\s*]]").find(reply)?.let { m ->
            acc?.clickElementByLabel(m.groupValues[1].trim())
        }
        Regex("\\[\\[OPEN:\\s*([^\\]]+)\\s*]]").find(reply)?.let { m ->
            actions.openAppOrFile(m.groupValues[1].trim())
        }
        Regex("\\[\\[REMEMBER:\\s*([^|\\]]+)\\|?\\s*(\\d*)\\s*]]").findAll(reply).forEach { m ->
            memory.addCommitment(m.groupValues[1].trim(), m.groupValues[2].toIntOrNull() ?: 15)
        }

        reply = reply.replace(Regex("\\[\\[[^\\]]+]]"), "").trim()
        return BrainResponse(speech = reply, pointExactXY = exactPoint)
    }
}
// ============================================================================
// 6. ANIMATED FLOATING ORB & POINTER VIEW
// ============================================================================

class JarvisAvatarView(context: Context) : View(context) {

    enum class State { IDLE, LISTENING, THINKING, SPEAKING }
    enum class PointDir { NONE, TOP, BOTTOM, LEFT, RIGHT }

    var state: State = State.IDLE
        set(value) { field = value; invalidate() }

    var pointDir: PointDir = PointDir.NONE
        set(value) { field = value; invalidate() }

    private var pulse = 0f
    private var spinAngle = 0f

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val pointerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#FFAB00")
    }

    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 2800L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            spinAngle = it.animatedValue as Float
            pulse = (sin(Math.toRadians(spinAngle * 2.0)).toFloat() + 1f) / 2f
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
        val cx = width / 2f
        val cy = height / 2f
        val baseRadius = minOf(width, height) * 0.28f

        val primaryColor = when (state) {
            State.IDLE -> Color.parseColor("#00E5FF")
            State.LISTENING -> Color.parseColor("#FF1744")
            State.THINKING -> Color.parseColor("#FFAB00")
            State.SPEAKING -> Color.parseColor("#00E676")
        }

        corePaint.color = primaryColor
        corePaint.alpha = (60 + pulse * 70).toInt()
        canvas.drawCircle(cx, cy, baseRadius * (1.25f + pulse * 0.18f), corePaint)

        corePaint.color = Color.parseColor("#061320")
        corePaint.alpha = 235
        canvas.drawCircle(cx, cy, baseRadius, corePaint)

        ringPaint.color = primaryColor
        canvas.save()
        canvas.rotate(spinAngle, cx, cy)
        val r = baseRadius * 0.88f
        canvas.drawArc(cx - r, cy - r, cx + r, cy + r, 0f, 110f, false, ringPaint)
        canvas.drawArc(cx - r, cy - r, cx + r, cy + r, 180f, 110f, false, ringPaint)
        canvas.restore()

        corePaint.color = primaryColor
        corePaint.alpha = 255
        canvas.drawCircle(cx, cy, baseRadius * (0.35f + pulse * 0.1f), corePaint)

        if (pointDir != PointDir.NONE) {
            drawPointerArrow(canvas, cx, cy, baseRadius)
        }
    }

    private fun drawPointerArrow(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val bounce = pulse * 14f
        val path = Path()
        val dist = radius * 1.35f + bounce
        val size = 22f

        when (pointDir) {
            PointDir.TOP -> {
                path.moveTo(cx, cy - dist - size)
                path.lineTo(cx - size, cy - dist + 6f)
                path.lineTo(cx + size, cy - dist + 6f)
            }
            PointDir.BOTTOM -> {
                path.moveTo(cx, cy + dist + size)
                path.lineTo(cx - size, cy + dist - 6f)
                path.lineTo(cx + size, cy + dist - 6f)
            }
            PointDir.LEFT -> {
                path.moveTo(cx - dist - size, cy)
                path.lineTo(cx - dist + 6f, cy - size)
                path.lineTo(cx - dist + 6f, cy + size)
            }
            PointDir.RIGHT -> {
                path.moveTo(cx + dist + size, cy)
                path.lineTo(cx + dist - 6f, cy - size)
                path.lineTo(cx + dist - 6f, cy + size)
            }
            PointDir.NONE -> return
        }
        path.close()
        canvas.drawPath(path, pointerPaint)
    }
}
// ============================================================================
// 7. FLOATING OVERLAY SERVICE (ANDROID 6.0+ COMPATIBLE)
// ============================================================================

class JarvisOverlayService : Service(), TextToSpeech.OnInitListener {

    private lateinit var windowManager: WindowManager
    private lateinit var overlayRoot: LinearLayout
    private lateinit var avatarView: JarvisAvatarView
    private lateinit var speechBubble: TextView
    private lateinit var layoutParams: WindowManager.LayoutParams

    private lateinit var memory: MemoryStore
    private lateinit var brain: AiBrain
    private lateinit var tts: TextToSpeech
    private var speechRecognizer: SpeechRecognizer? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val aiExecutor = Executors.newSingleThreadExecutor()

    private var screenWidth = 1080
    private var screenHeight = 2200
    private var isDragging = false

    private val hideBubbleRunnable = Runnable {
        if (::speechBubble.isInitialized) speechBubble.visibility = View.GONE
        if (::avatarView.isInitialized) avatarView.pointDir = JarvisAvatarView.PointDir.NONE
    }

    private val roamRunnable = object : Runnable {
        override fun run() {
            if (!isDragging && avatarView.state == JarvisAvatarView.State.IDLE) {
                val targetX = if (Random.nextBoolean()) dp(12) else (screenWidth - dp(116)).coerceAtLeast(dp(12))
                val targetY = Random.nextInt(dp(120), (screenHeight - dp(260)).coerceAtLeast(dp(200)))
                glideTo(targetX, targetY)
            }
            mainHandler.postDelayed(this, 16_000L)
        }
    }

    private val reminderCheckRunnable = object : Runnable {
        override fun run() {
            val due = memory.getDueReminders()
            if (due.isNotEmpty() && avatarView.state == JarvisAvatarView.State.IDLE) {
                val item = due.first()
                memory.markReminded(item.id)
                glideTo(screenWidth / 2 - dp(48), dp(160))
                avatarView.pointDir = JarvisAvatarView.PointDir.BOTTOM
                speak("Pardon me, sir. Earlier you said you would ${item.task}. How is it coming along?")
            }
            mainHandler.postDelayed(this, 30_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        startAsForeground()

        memory = MemoryStore(this)
        brain = AiBrain(this, memory)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val metrics = resources.displayMetrics
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels

        tts = TextToSpeech(this, this)
        setupSpeechRecognizer()
        createFloatingOverlay()

        mainHandler.postDelayed(roamRunnable, 12_000L)
        mainHandler.postDelayed(reminderCheckRunnable, 15_000L)
    }

    private fun startAsForeground() {
        val channelId = "jarvis_roamie_channel"
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "J.A.R.V.I.S. Floating Sidekick", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
            .setContentTitle("J.A.R.V.I.S. is living on your screen")
            .setContentText("Tap the floating orb anytime to talk.")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(101, notification)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createFloatingOverlay() {
        overlayRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        speechBubble = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            maxWidth = dp(220)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6071726"))
                setStroke(dp(1), Color.parseColor("#00E5FF"))
                cornerRadius = dp(14).toFloat()
            }
            visibility = View.GONE
        }

        avatarView = JarvisAvatarView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(96), dp(96))
        }

        overlayRoot.addView(speechBubble)
        overlayRoot.addView(avatarView)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenWidth - dp(116)
            y = screenHeight / 3
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        avatarView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    isDragging = true
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    layoutParams.x = (initialX + (event.rawX - initialTouchX).toInt()).coerceIn(0, (screenWidth - dp(96)).coerceAtLeast(0))
                    layoutParams.y = (initialY + (event.rawY - initialTouchY).toInt()).coerceIn(0, (screenHeight - dp(96)).coerceAtLeast(0))
                    windowManager.updateViewLayout(overlayRoot, layoutParams)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    isDragging = false
                    if (abs(event.rawX - initialTouchX) < 18 && abs(event.rawY - initialTouchY) < 18) {
                        onAvatarTapped()
                    }
                    true
                }
                else -> false
            }
        }

        windowManager.addView(overlayRoot, layoutParams)
    }

    private fun onAvatarTapped() {
        avatarView.pointDir = JarvisAvatarView.PointDir.NONE
        if (speechRecognizer == null) {
            speak("Voice recognition service is unavailable on this device, sir. Please use the type bar inside my app.")
            return
        }
        if (avatarView.state == JarvisAvatarView.State.LISTENING) {
            speechRecognizer?.stopListening()
            avatarView.state = JarvisAvatarView.State.IDLE
            hideBubbleDelayed(1500)
            return
        }
        tts.stop()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
        }
        speechRecognizer?.startListening(intent)
    }

    private fun setupSpeechRecognizer() {
        try {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) return
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        avatarView.state = JarvisAvatarView.State.LISTENING
                        showBubble("Listening, sir...")
                    }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {
                        avatarView.state = JarvisAvatarView.State.THINKING
                        showBubble("Thinking...")
                    }
                    override fun onError(error: Int) {
                        avatarView.state = JarvisAvatarView.State.IDLE
                        showBubble("Didn't catch that, sir.")
                        hideBubbleDelayed(2500)
                    }
                    override fun onResults(results: Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        if (!spoken.isNullOrBlank()) handleUserSpeech(spoken)
                        else {
                            avatarView.state = JarvisAvatarView.State.IDLE
                            hideBubbleDelayed(1500)
                        }
                    }
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
        } catch (_: Exception) {
            speechRecognizer = null
        }
    }

    private fun handleUserSpeech(spokenText: String) {
        avatarView.state = JarvisAvatarView.State.THINKING
        showBubble("“$spokenText”")

        aiExecutor.execute {
            val response = brain.think(spokenText)
            mainHandler.post {
                response.pointExactXY?.let { (bx, by) -> moveAndPointAtExactCoordinates(bx, by) }
                    ?: response.pointTarget?.let { moveAndPoint(it) }
                speak(response.speech)
            }
        }
    }

    private fun moveAndPoint(target: String) {
        when (target) {
            "TOP" -> { glideTo(screenWidth / 2 - dp(48), dp(140)); avatarView.pointDir = JarvisAvatarView.PointDir.TOP }
            "BOTTOM" -> { glideTo(screenWidth / 2 - dp(48), screenHeight - dp(260)); avatarView.pointDir = JarvisAvatarView.PointDir.BOTTOM }
            "LEFT" -> { glideTo(dp(32), screenHeight / 2 - dp(48)); avatarView.pointDir = JarvisAvatarView.PointDir.LEFT }
            "RIGHT" -> { glideTo(screenWidth - dp(128), screenHeight / 2 - dp(48)); avatarView.pointDir = JarvisAvatarView.PointDir.RIGHT }
            "CENTER" -> { glideTo(screenWidth / 2 - dp(48), screenHeight / 2 - dp(48)); avatarView.pointDir = JarvisAvatarView.PointDir.NONE }
        }
    }

    private fun moveAndPointAtExactCoordinates(buttonX: Int, buttonY: Int) {
        val orbSize = dp(96)
        if (buttonX > screenWidth / 2) {
            val tx = (buttonX - orbSize - dp(36)).coerceAtLeast(dp(12))
            val ty = (buttonY - orbSize / 2).coerceIn(dp(80), (screenHeight - orbSize - dp(80)).coerceAtLeast(dp(80)))
            glideTo(tx, ty)
            avatarView.pointDir = JarvisAvatarView.PointDir.RIGHT
        } else {
            val tx = (buttonX + dp(36)).coerceAtMost((screenWidth - orbSize - dp(12)).coerceAtLeast(dp(12)))
            val ty = (buttonY - orbSize / 2).coerceIn(dp(80), (screenHeight - orbSize - dp(80)).coerceAtLeast(dp(80)))
            glideTo(tx, ty)
            avatarView.pointDir = JarvisAvatarView.PointDir.LEFT
        }
    }

    private fun glideTo(targetX: Int, targetY: Int) {
        val startX = layoutParams.x
        val startY = layoutParams.y
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 650L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                layoutParams.x = (startX + (targetX - startX) * f).toInt()
                layoutParams.y = (startY + (targetY - startY) * f).toInt()
                if (overlayRoot.isAttachedToWindow) {
                    windowManager.updateViewLayout(overlayRoot, layoutParams)
                }
            }
            start()
        }
    }

    private fun speak(text: String) {
        avatarView.state = JarvisAvatarView.State.SPEAKING
        showBubble(text)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_speech")
    }

    private fun showBubble(text: String) {
        mainHandler.removeCallbacks(hideBubbleRunnable)
        speechBubble.text = text
        speechBubble.visibility = View.VISIBLE
    }

    private fun hideBubbleDelayed(delayMs: Long) {
        mainHandler.removeCallbacks(hideBubbleRunnable)
        mainHandler.postDelayed(hideBubbleRunnable, delayMs)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = tts.setLanguage(Locale.UK)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale.US)
            }
            tts.setPitch(0.92f)
            tts.setSpeechRate(1.05f)
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        avatarView.state = JarvisAvatarView.State.IDLE
                        hideBubbleDelayed(3500)
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post { avatarView.state = JarvisAvatarView.State.IDLE }
                }
            })
            speak("J.A.R.V.I.S. online and at your side, sir. Tap me anytime.")
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        aiExecutor.shutdownNow()
        speechRecognizer?.destroy()
        tts.stop()
        tts.shutdown()
        if (::overlayRoot.isInitialized && overlayRoot.isAttachedToWindow) {
            windowManager.removeView(overlayRoot)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
// ============================================================================
// 8. MAIN CONTROL PANEL + IN-APP FALLBACK CONSOLE
// ============================================================================

class MainActivity : Activity(), TextToSpeech.OnInitListener {

    private lateinit var memory: MemoryStore
    private lateinit var brain: AiBrain
    private lateinit var statusView: TextView
    private lateinit var consoleOutput: TextView
    private lateinit var memoryListView: TextView
    private var inAppTts: TextToSpeech? = null
    private var ttsReady = false
    private val inAppExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        memory = MemoryStore(this)
        brain = AiBrain(this, memory)
        inAppTts = TextToSpeech(this, this)

        val root = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#040A12")) }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 56, 44, 56)
        }
        root.addView(layout)

        fun label(text: String, size: Float = 14f, color: String = "#00E5FF") = TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(Color.parseColor(color))
            setPadding(0, 20, 0, 8)
        }

        fun input(hintText: String, initial: String) = EditText(this).apply {
            hint = hintText
            setText(initial)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setBackgroundColor(Color.parseColor("#0A1929"))
            setPadding(24, 20, 24, 20)
        }

        fun styledButton(text: String, bgHex: String, onClick: () -> Unit) = Button(this).apply {
            this.text = text
            setTextColor(Color.BLACK)
            setBackgroundColor(Color.parseColor(bgHex))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 16 }
            setOnClickListener { onClick() }
        }

        layout.addView(label("J.A.R.V.I.S. • ANDROID", 24f, "#00E5FF"))
        statusView = label("", 12f, "#B0BEC5")
        layout.addView(statusView)

        layout.addView(label("DIRECT COMMAND CONSOLE (VOICE OR TYPE)", 14f, "#00E5FF"))
        val commandInput = input("e.g. open spotify / open file resume / system status", "")
        layout.addView(commandInput)

        layout.addView(styledButton("RUN COMMAND", "#00E676") {
            val txt = commandInput.text.toString().trim()
            if (txt.isNotEmpty()) {
                executeInAppCommand(txt)
                commandInput.setText("")
            }
        })

        layout.addView(styledButton("TAP TO SPEAK (IN-APP)", "#29B6F6") {
            launchVoicePopup()
        })

        consoleOutput = label("Ready, sir. Summon the floating orb below or enter a command above.", 13f, "#FFFFFF")
        layout.addView(consoleOutput)

        layout.addView(label("FLOATING ROAMIE CONTROLS", 14f, "#00E5FF"))
        layout.addView(styledButton("SUMMON FLOATING J.A.R.V.I.S.", "#00E5FF") { summonJarvis() })
        layout.addView(styledButton("DISMISS J.A.R.V.I.S.", "#FF5252") {
            stopService(Intent(this, JarvisOverlayService::class.java))
            Toast.makeText(this, "J.A.R.V.I.S. dismissed.", Toast.LENGTH_SHORT).show()
        })

        layout.addView(styledButton("GRANT ALL FILES ACCESS (OPEN ANY FILE)", "#FFD54F") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            } else {
                requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 201)
            }
        })

        layout.addView(styledButton("ENABLE ON-SCREEN HELPER (PLS HELP MODE)", "#B388FF") {
            Toast.makeText(this, "Turn ON 'J.A.R.V.I.S. On-Screen Helper'", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        layout.addView(label("YOUR CHOICE OF AI (OPTIONAL • 100% FREE)", 14f, "#00E5FF"))
        val presets = listOf(
            "OFFLINE (Built-in, No Key Needed)",
            "GROQ (Free Fast Cloud - Llama 3.3)",
            "GEMINI (Google Free Tier - 2.0 Flash)",
            "OLLAMA (100% Free Local PC via Wi-Fi)",
            "CUSTOM (OpenRouter / Any OpenAI API)"
        )
        val spinner = Spinner(this).apply {
            setBackgroundColor(Color.parseColor("#0A1929"))
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, presets)
        }
        layout.addView(spinner)

        val currentConfig = memory.getAiConfig()
        val endpointInput = input("API Endpoint URL", currentConfig.endpoint)
        val modelInput = input("Model Name", currentConfig.model)
        val keyInput = input("API Key (blank for Offline/Ollama)", currentConfig.apiKey)

        layout.addView(styledButton("AUTO-FILL SELECTED PROVIDER", "#80CBC4") {
            when (spinner.selectedItemPosition) {
                0 -> { endpointInput.setText(""); modelInput.setText("") }
                1 -> {
                    endpointInput.setText("https://api.groq.com/openai/v1/chat/completions")
                    modelInput.setText("llama-3.3-70b-versatile")
                }
                2 -> {
                    endpointInput.setText("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions")
                    modelInput.setText("gemini-2.0-flash")
                }
                3 -> {
                    endpointInput.setText("http://192.168.1.100:11434/v1/chat/completions")
                    modelInput.setText("llama3.2")
                }
                4 -> {
                    endpointInput.setText("https://openrouter.ai/api/v1/chat/completions")
                    modelInput.setText("meta-llama/llama-3.3-70b-instruct:free")
                }
            }
        })

        layout.addView(label("Endpoint URL", 12f, "#90A4AE"))
        layout.addView(endpointInput)
        layout.addView(label("Model", 12f, "#90A4AE"))
        layout.addView(modelInput)
        layout.addView(label("API Key", 12f, "#90A4AE"))
        layout.addView(keyInput)

        layout.addView(styledButton("SAVE AI CONFIGURATION", "#00E676") {
            val mode = when (spinner.selectedItemPosition) {
                0 -> "OFFLINE"
                1 -> "GROQ"
                2 -> "GEMINI"
                3 -> "OLLAMA"
                else -> "CUSTOM"
            }
            memory.saveAiConfig(
                AiConfig(mode, endpointInput.text.toString(), keyInput.text.toString(), modelInput.text.toString())
            )
            Toast.makeText(this, "AI Brain saved ($mode)!", Toast.LENGTH_SHORT).show()
        })

        layout.addView(label("REMEMBERED COMMITMENTS", 14f, "#00E5FF"))
        memoryListView = label("", 13f, "#FFFFFF")
        layout.addView(memoryListView)

        layout.addView(styledButton("CLEAR ALL COMMITMENTS", "#FFAB00") {
            memory.clearAllCommitments()
            refreshDashboard()
        })

        setContentView(root)
        refreshDashboard()
    }

    private fun executeInAppCommand(text: String) {
        consoleOutput.text = "YOU: $text\nJ.A.R.V.I.S.: Processing..."
        inAppExecutor.execute {
            val response = brain.think(text)
            runOnUiThread {
                consoleOutput.text = "YOU: $text\nJ.A.R.V.I.S.: ${response.speech}"
                if (ttsReady) {
                    inAppTts?.speak(response.speech, TextToSpeech.QUEUE_FLUSH, null, "in_app_tts")
                }
                refreshDashboard()
            }
        }
    }

    private fun launchVoicePopup() {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to J.A.R.V.I.S.")
            }
            @Suppress("DEPRECATION")
            startActivityForResult(intent, 300)
        } catch (_: Exception) {
            Toast.makeText(this, "Voice input unavailable—type your command above instead!", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 300 && resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) executeInAppCommand(spoken)
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = inAppTts?.setLanguage(Locale.UK)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                inAppTts?.setLanguage(Locale.US)
            }
            inAppTts?.setPitch(0.92f)
            inAppTts?.setSpeechRate(1.05f)
            ttsReady = true
        }
    }

    override fun onResume() {
        super.onResume()
        refreshDashboard()
    }

    private fun refreshDashboard() {
        val overlayOk = Settings.canDrawOverlays(this)
        val micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val filesOk = FileFinder(this).hasStorageAccess()
        val helperOk = JarvisAccessibilityService.instance != null

        fun mark(ok: Boolean) = if (ok) "ON" else "OFF"
        statusView.text = "Overlay: ${mark(overlayOk)}  •  Mic: ${mark(micOk)}  •  All Files: ${mark(filesOk)}  •  Screen Helper: ${mark(helperOk)}"

        val active = memory.getActiveCommitments()
        memoryListView.text = if (active.isEmpty()) {
            "No active reminders.\nSay: “I'm going to stretch in 5 minutes”"
        } else {
            active.joinToString("\n") { "• ${it.task}" }
        }
    }

    private fun summonJarvis() {
        if (!Settings.canDrawOverlays(this)) {
            try {
                Toast.makeText(this, "Enable 'Display over other apps' for J.A.R.V.I.S.", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                Toast.makeText(this, "Floating overlays aren't allowed on this phone—use the in-app console above!", Toast.LENGTH_LONG).show()
            }
            return
        }

        val needed = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isNotEmpty()) {
            requestPermissions(needed.toTypedArray(), 200)
            return
        }

        inAppTts?.stop()
        val serviceIntent = Intent(this, JarvisOverlayService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
        moveTaskToBack(true)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshDashboard()
        if (requestCode == 200 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            summonJarvis()
        }
    }

    override fun onDestroy() {
        inAppExecutor.shutdownNow()
        inAppTts?.stop()
        inAppTts?.shutdown()
        super.onDestroy()
    }
}

                
