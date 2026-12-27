package com.example.jarvisroamie

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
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
import android.graphics.Bitmap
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
import android.util.Base64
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
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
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
// DATA MODELS AND SMART MEMORY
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

enum class OrbCharacter {
    ARC_REACTOR,
    HAL_EYE,
    CUTE_BOT,
    PULSE_DOT,
    TRIANGLE
}

enum class JarvisTheme(
    val primary: String,
    val background: String,
    val panel: String,
    val border: String,
    val label: String
) {
    JARVIS_BLUE("#00D4FF", "#060D1A", "#0C1A2E", "#1A3A5C", "JARVIS Blue"),
    FRIDAY_ORANGE("#FF9100", "#1A0F00", "#2E1A0C", "#5C3A1A", "FRIDAY Orange"),
    EDITH_RED("#FF1744", "#1A0008", "#2E0C14", "#5C1A2A", "EDITH Red"),
    ULTRON_DARK("#B388FF", "#0A0014", "#1A0C2E", "#3A1A5C", "ULTRON Dark")
}

class MemoryStore(context: Context) {
    private val prefs = context.getSharedPreferences(
        "jarvis_prefs",
        Context.MODE_PRIVATE
    )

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

    fun saveCharacter(character: OrbCharacter) {
        prefs.edit().putString("orb_character", character.name).apply()
    }

    fun getCharacter(): OrbCharacter = try {
        OrbCharacter.valueOf(
            prefs.getString(
                "orb_character",
                OrbCharacter.ARC_REACTOR.name
            ) ?: OrbCharacter.ARC_REACTOR.name
        )
    } catch (_: Exception) {
        OrbCharacter.ARC_REACTOR
    }

    fun saveTheme(theme: JarvisTheme) {
        prefs.edit().putString("theme", theme.name).apply()
    }

    fun getTheme(): JarvisTheme = try {
        JarvisTheme.valueOf(
            prefs.getString(
                "theme",
                JarvisTheme.JARVIS_BLUE.name
            ) ?: JarvisTheme.JARVIS_BLUE.name
        )
    } catch (_: Exception) {
        JarvisTheme.JARVIS_BLUE
    }

    fun saveUserName(name: String) {
        prefs.edit().putString("user_name", name.trim()).apply()
    }

    fun getUserName(): String = prefs.getString("user_name", "") ?: ""

       fun savePreference(key: String, value: String) {
        val preferences = getPreferences().toMutableMap()

        preferences[
            key.lowercase(Locale.getDefault()).trim()
        ] = value.trim()

        val preferencesJson = JSONObject()

        preferences.forEach { (preferenceKey, preferenceValue) ->
            preferencesJson.put(preferenceKey, preferenceValue)
        }

        prefs.edit()
            .putString(
                "user_preferences",
                preferencesJson.toString()
            )
            .apply()
       }

    fun getPreferences(): Map<String, String> {
        val json = JSONObject(
            prefs.getString("user_preferences", "{}") ?: "{}"
        )
        val result = mutableMapOf<String, String>()

        json.keys().forEach { key ->
            result[key] = json.getString(key)
        }

        return result
    }

    fun getPreferencesSummary(): String {
        val preferences = getPreferences()
        if (preferences.isEmpty()) return "No saved preferences."

        return preferences.entries.joinToString("; ") {
            "${it.key}: ${it.value}"
        }
    }

    fun addCommitment(
        task: String,
        delayMinutes: Int = 10
    ): Commitment {
        val list = getCommitments().toMutableList()

        val commitment = Commitment(
            id = UUID.randomUUID().toString(),
            task = task.trim(),
            remindAtMillis = System.currentTimeMillis() +
                delayMinutes.coerceAtLeast(1) * 60_000L
        )

        list.add(commitment)
        saveCommitments(list)
        return commitment
    }

    fun getCommitments(): List<Commitment> {
        val array = JSONArray(
            prefs.getString("commitments", "[]") ?: "[]"
        )

        return List(array.length()) { index ->
            val item = array.getJSONObject(index)

            Commitment(
                id = item.getString("id"),
                task = item.getString("task"),
                remindAtMillis = item.getLong("remindAtMillis"),
                reminded = item.optBoolean("reminded"),
                done = item.optBoolean("done")
            )
        }
    }

    fun getActiveCommitments(): List<Commitment> =
        getCommitments().filter { !it.done }

    fun getDueReminders(): List<Commitment> {
        val now = System.currentTimeMillis()
        return getCommitments().filter {
            !it.done &&
                !it.reminded &&
                it.remindAtMillis <= now
        }
    }

    fun markReminded(id: String) {
        saveCommitments(
            getCommitments().map {
                if (it.id == id) it.copy(reminded = true) else it
            }
        )
    }

    fun markDoneByKeyword(keyword: String): Boolean {
        val key = keyword.lowercase(Locale.getDefault()).trim()
        var matched = false

        val updated = getCommitments().map {
            if (
                !it.done &&
                (key == "all" ||
                    it.task.lowercase(Locale.getDefault()).contains(key))
            ) {
                matched = true
                it.copy(done = true)
            } else {
                it
            }
        }

        if (matched) saveCommitments(updated)
        return matched
    }

    fun clearAllCommitments() {
        saveCommitments(emptyList())
    }

    private fun saveCommitments(list: List<Commitment>) {
        val array = JSONArray()

        list.forEach {
            array.put(
                JSONObject()
                    .put("id", it.id)
                    .put("task", it.task)
                    .put("remindAtMillis", it.remindAtMillis)
                    .put("reminded", it.reminded)
                    .put("done", it.done)
            )
        }

        prefs.edit()
            .putString("commitments", array.toString())
            .apply()
    }
}

// ============================================================================
// FILE FINDER
// ============================================================================

class FileFinder(private val context: Context) {

    fun hasStorageAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            context.checkSelfPermission(
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun findAndOpenFile(rawQuery: String): String {
        if (!hasStorageAccess()) {
            return "I need All Files Access first, sir."
        }

        val tokens = rawQuery
            .lowercase(Locale.getDefault())
            .replace(Regex("[^a-z0-9. ]"), " ")
            .split(Regex("\\s+"))
            .filter {
                it.isNotBlank() && it !in setOf(
                    "file", "document", "doc", "open", "my",
                    "the", "a", "find"
                )
            }

        if (tokens.isEmpty()) return "Tell me the file name, sir."

        val root = Environment.getExternalStorageDirectory()
        val directories = mutableListOf<File>()

        listOf(
            "Download", "Documents", "Pictures", "DCIM",
            "Music", "Movies", "Recordings"
        ).forEach { name ->
            val directory = File(root, name)
            if (directory.exists() && directory.isDirectory) {
                directories.add(directory)
            }
        }

        directories.add(root)

     
    }

    private fun searchDirectory(
        directory: File,
        tokens: List<String>,
        private fun searchDirectory(
        directory: File,
        tokens: List<String>,
        visited: HashSet<String>,
        maxDepth: Int,
        depth: Int = 0
    ): Pair<File, Int>? {
        if (depth > maxDepth || !visited.add(directory.absolutePath)) {
            return null
        }

        if (
            directory.name.startsWith(".") ||
            directory.name.equals("Android", ignoreCase = true)
        ) {
            return null
        }

        val children = directory.listFiles() ?: return null
        var best: Pair<File, Int>? = null

        children.forEach { file ->
            if (file.isFile) {
                val name = file.name.lowercase(Locale.getDefault())
                var score = 0

                tokens.forEach { token ->
                    when {
                        name == token ||
                            name.substringBeforeLast('.') == token ->
                            score += 3

                        name.contains(token) ->
                            score += 1
                    }
                }

                if (score > 0) {
                    val currentBest = best

                    if (currentBest == null || score > currentBest.second) {
                        best = file to score
                    }
                }
            } else if (file.isDirectory) {
                val result = searchDirectory(
                    directory = file,
                    tokens = tokens,
                    visited = visited,
                    maxDepth = maxDepth,
                    depth = depth + 1
                )

                if (result != null) {
                    val currentBest = best

                    if (currentBest == null || result.second > currentBest.second) {
                        best = result
                    }
                }
            }
        }

        return best
        }    visited: HashSet<String>,
        maxDepth: Int,
        depth: Int = 0
    ): Pair<File, Int>? {
        if (depth > maxDe        var bestFile: File? = null
        var bestScore = 0
        val visited = HashSet<String>()

        directories.forEach { directory ->
            val result = searchDirectory(
                directory = directory,
                tokens = tokens,
                visited = visited,
                maxDepth = if (directory == root) 2 else 4
            )

            if (result != null && result.second > bestScore) {
                bestFile = result.first
                bestScore = result.second
            }
        }

        val selectedFile = bestFile

        return if (selectedFile != null) {
    File): String {
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )

            val mimeType =
                MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(
                        file.extension.lowercase(Locale.getDefault())
                    ) ?: "*/*"

            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }

            context.startActivity(
                Intent.createChooser(
                    viewIntent,
                    "Open ${file.name}"
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )

            "Opening ${file.name}, sir."
        } catch (_: Exception) {
            "I found ${file.name}, but no app can open it."
        }
    }
}

// ============================================================================
// DEVICE ACTIONS
// ============================================================================

class DeviceActions(private val context: Context) {
    val fileFinder = FileFinder(context)

    fun openAppOrFile(targetName: String): String {
        val clean = targetName.lowercase(Locale.getDefault()).trim()

        if (
            Regex(
                ".*\\.(pdf|docx?|xlsx?|pptx?|txt|csv|jpg|jpeg|png|" +
                    "gif|mp4|mp3|wav|zip|apk)$"
            ).matches(clean)
        ) {
            return fileFinder.findAndOpenFile(clean)
        }

        val packageManager = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val apps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcherIntent, 0)
        }

        val match = apps.firstOrNull {
            it.loadLabel(packageManager).toString()
                .lowercase(Locale.getDefault()) == clean
        } ?: apps.firstOrNull {
            it.loadLabel(packageManager).toString()
                .lowercase(Locale.getDefault()).contains(clean)
        }

        return if (match != null) {
            val launchIntent =
                packageManager.getLaunchIntentForPackage(
                    match.activityInfo.packageName
                )?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

            if (launchIntent != null) {
                context.startActivity(launchIntent)
                "Opening ${match.loadLabel(packageManager)}, sir."
            } else {
                "I found ${match.loadLabel(packageManager)}, but couldn't launch it."
            }
        } else {
            fileFinder.findAndOpenFile(clean)
        }
    }

    fun openDownloads(): String {
        return try {
            context.startActivity(
                Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            "Opening Downloads, sir."
        } catch (_: Exception) {
            "No Downloads application was found."
        }
    }

    fun openCamera(): String {
        return try {
            context.startActivity(
                Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            "Camera engaged, sir."
        } catch (_: Exception) {
            openAppOrFile("camera")
        }
    }

    fun toggleFlashlight(on: Boolean): String {
        return try {
            val cameraManager = context.getSystemService(
                Context.CAMERA_SERVICE
            ) as CameraManager

            val cameraId = cameraManager.cameraIdList.firstOrNull {
                cameraManager.getCameraCharacteristics(it).get(
                    CameraCharacteristics.FLASH_INFO_AVAILABLE
                ) == true
            } ?: return "No flashlight hardware was detected."

            cameraManager.setTorchMode(cameraId, on)
            if (on) "Flashlight engaged, sir." else "Flashlight disengaged."
        } catch (_: Exception) {
            "The flashlight is unavailable right now."
        }
    }

    fun adjustVolume(action: String): String {
        val audioManager = context.getSystemService(
            Context.AUDIO_SERVICE
        ) as AudioManager

        return when (action) {
            "UP" -> {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_RAISE,
                    AudioManager.FLAG_SHOW_UI
                )
                "Volume raised, sir."
            }

            "DOWN" -> {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_LOWER,
                    AudioManager.FLAG_SHOW_UI
                )
                "Volume lowered, sir."
            }

            "MUTE" -> {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_MUTE,
                    AudioManager.FLAG_SHOW_UI
                )
                "Audio muted, sir."
            }

            "UNMUTE" -> {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_UNMUTE,
                    AudioManager.FLAG_SHOW_UI
                )
                "Audio restored, sir."
            }

            "MAX" -> {
                audioManager.setStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    audioManager.getStreamMaxVolume(
                        AudioManager.STREAM_MUSIC
                    ),
                    AudioManager.FLAG_SHOW_UI
                )
                "Volume set to maximum, sir."
            }

            else -> "Audio unchanged."
        }
    }

    fun mediaControl(command: String): String {
        val audioManager = context.getSystemService(
            Context.AUDIO_SERVICE
        ) as AudioManager

        val keyCode = when (command) {
            "PLAY_PAUSE" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "NEXT" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "PREV" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return "Unknown media command."
        }

        audioManager.dispatchMediaKeyEvent(
            KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
        )
        audioManager.dispatchMediaKeyEvent(
            KeyEvent(KeyEvent.ACTION_UP, keyCode)
        )

        return when (command) {
            "NEXT" -> "Skipping to the next track, sir."
            "PREV" -> "Returning to the previous track."
            else -> "Playback toggled, sir."
        }
    }

    fun setTimer(command: String): String {
        val number = Regex("\\d+").find(command)?.value?.toIntOrNull()
            ?: return "Please specify the timer duration, sir."

        val seconds = when {
            command.contains("hour") -> number * 3600
            command.contains("minute") -> number * 60
            else -> number
        }

        return try {
            context.startActivity(
                Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                    putExtra(
                        AlarmClock.EXTRA_MESSAGE,
                        "J.A.R.V.I.S. Timer"
                    )
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )

            "Timer set for $number seconds."
        } catch (_: Exception) {
            "No compatible clock application was found."
        }
    }

    fun setAlarm(command: String): String {
        val numbers = Regex("\\d+")
            .findAll(command)
            .map { it.value.toInt() }
            .toList()

        if (numbers.isEmpty()) {
            return "What time should I set the alarm for, sir?"
        }

        var hour = numbers[0]
        val minute = if (numbers.size > 1) numbers[1] else 0

        if (
            (command.contains("pm") || command.contains("p.m.")) &&
            hour < 12
        ) {
            hour += 12
        }

        if (
            (command.contains("am") || command.contains("a.m.")) &&
            hour == 12
        ) {
            hour = 0
        }

        return try {
            context.startActivity(
                Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(
                        AlarmClock.EXTRA_HOUR,
                        hour.coerceIn(0, 23)
                    )
                    putExtra(
                        AlarmClock.EXTRA_MINUTES,
                        minute.coerceIn(0, 59)
                    )
                    putExtra(
                        AlarmClock.EXTRA_MESSAGE,
                        "J.A.R.V.I.S. Alarm"
                    )
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )

            "Alarm set for %02d:%02d, sir.".format(
                hour.coerceIn(0, 23),
                minute.coerceIn(0, 59)
            )
        } catch (_: Exception) {
            "Unable to set the alarm."
        }
    }

    fun addCalendarEvent(title: String): String {
        return try {
            context.startActivity(
                Intent(Intent.ACTION_INSERT).apply {
                    data = CalendarContract.Events.CONTENT_URI
                    putExtra(
                        CalendarContract.Events.TITLE,
                        title.ifBlank { "New Event" }
                    )
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            "Opening the calendar for '$title', sir."
        } catch (_: Exception) {
            "No calendar application was found."
        }
    }

    fun copyToClipboard(text: String): String {
        val clipboard = context.getSystemService(
            Context.CLIPBOARD_SERVICE
        ) as ClipboardManager

        clipboard.setPrimaryClip(
            ClipData.newPlainText("J.A.R.V.I.S.", text)
        )

        return "Copied, sir."
    }

    fun openSettingsPanel(type: String): String {
        val action = when (type) {
            "WIFI" ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                } else {
                    Settings.ACTION_WIFI_SETTINGS
                }

            "BLUETOOTH" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "DISPLAY" -> Settings.ACTION_DISPLAY_SETTINGS
            "SOUND" -> Settings.ACTION_SOUND_SETTINGS
            "LOCATION" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "BATTERY" -> Intent.ACTION_POWER_USAGE_SUMMARY
            else -> Settings.ACTION_SETTINGS
        }

        context.startActivity(
            Intent(action).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )

        return "Opening $type settings, sir."
    }

    fun openUrl(url: String) {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }

    fun navigateTo(place: String): String {
        return try {
            val uri = Uri.parse(
                "google.navigation:q=" +
                    URLEncoder.encode(place, "UTF-8")
            )

            context.startActivity(
                Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )

            "Plotting navigation to $place, sir."
        } catch (_: Exception) {
            openUrl(
                "https://www.google.com/maps/search/?api=1&query=" +
                    URLEncoder.encode(place, "UTF-8")
            )
            "Opening maps for $place, sir."
        }
    }

    fun dialNumber(rawNumber: String): String {
        val number = rawNumber.replace(Regex("[^0-9+*#]"), "")
        if (number.isEmpty()) return "I didn't catch a valid number."

        context.startActivity(
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )

        return "Opening the dialer for $number, sir."
    }

    fun composeSms(target: String, message: String): String {
        context.startActivity(
            Intent(
                Intent.ACTION_SENDTO,
                Uri.parse("smsto:$target")
            ).apply {
                putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )

        return "Drafting your message, sir."
    }

    fun composeEmail(subject: String): String {
        return try {
            context.startActivity(
                Intent(
                    Intent.ACTION_SENDTO,
                    Uri.parse("mailto:")
                ).apply {
                    putExtra(Intent.EXTRA_SUBJECT, subject)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            "Opening your email client, sir."
        } catch (_: Exception) {
            "No email application is configured."
        }
    }

    fun getFullSystemDiagnostics(): String {
        val batteryManager = context.getSystemService(
            Context.BATTERY_SERVICE
        ) as BatteryManager

        val batteryPercent = batteryManager.getIntProperty(
            BatteryManager.BATTERY_PROPERTY_CAPACITY
        )
        val chargingStatus = if (batteryManager.isCharging) {
            "charging"
        } else {
            "on battery"
        }

        val storageStats = StatFs(
            Environment.getDataDirectory().path
        )
        val freeStorageGb = (
            storageStats.availableBlocksLong *
                storageStats.blockSizeLong
            ) / (1024L * 1024L * 1024L)

        val activityManager = context.getSystemService(
            Context.ACTIVITY_SERVICE
        ) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        val availableRamMb = memoryInfo.availMem / (1024L * 1024L)

        val networkStatus = try {
            val connectivityManager = context.getSystemService(
                Context.CONNECTIVITY_SERVICE
            ) as ConnectivityManager
            val capabilities = connectivityManager.getNetworkCapabilities(
                connectivityManager.activeNetwork
            )

            when {
                capabilities == null -> "offline"
                capabilities.hasTransport(
                    NetworkCapabilities.TRANSPORT_WIFI
                ) -> "connected to Wi-Fi"
                capabilities.hasTransport(
                    NetworkCapabilities.TRANSPORT_CELLULAR
                ) -> "using mobile data"
                else -> "online"
            }
        } catch (_: Exception) {
            "network active"
        }

        val time = SimpleDateFormat(
            "h:mm a",
            Locale.getDefault()
        ).format(Date())

        return "Systems nominal, sir. It is $time, power is at " +
            "$batteryPercent percent ($chargingStatus), $networkStatus, " +
            "with $freeStorageGb gigabytes free storage and " +
            "$availableRamMb megabytes free RAM."
    }
}

// ============================================================================
// ACCESSIBILITY SCREEN VISION
// ============================================================================

data class ScreenElement(
    val label: String,
    val clickable: Boolean,
    val bounds: Rect
) {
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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun readScreenElements(maxItems: Int = 50): List<ScreenElement> {
        val root = rootInActiveWindow ?: return emptyList()
        val result = mutableListOf<ScreenElement>()
        traverse(root, result, maxItems)
        return result
    }

    private fun traverse(
        node: AccessibilityNodeInfo?,
        output: MutableList<ScreenElement>,
        limit: Int
    ) {
        if (node == null || output.size >= limit) return

        if (node.isVisibleToUser) {
            val text = node.text?.toString()?.trim()
            val description =
                node.contentDescription?.toString()?.trim()

            val label = when {
                !text.isNullOrEmpty() -> text
                !description.isNullOrEmpty() -> description
                else -> ""
            }

            if (label.isNotEmpty()) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)

                if (bounds.width() > 0 && bounds.height() > 0) {
                    output.add(
                        ScreenElement(
                            label = label,
                            clickable = node.isClickable,
                            bounds = bounds
                        )
                    )
                }
            }
        }

        for (index in 0 until node.childCount) {
            traverse(node.getChild(index), output, limit)
        }
    }

    fun findElement(query: String): ScreenElement? {
        val normalized = query.lowercase(Locale.getDefault()).trim()
        if (normalized.isEmpty()) return null

        val items = readScreenElements(80)

        return items.firstOrNull {
            it.label.lowercase(Locale.getDefault()) == normalized
        } ?: items.firstOrNull {
            it.clickable &&
                it.label.lowercase(Locale.getDefault()).contains(normalized)
        } ?: items.firstOrNull {
            it.label.lowercase(Locale.getDefault()).contains(normalized)
        }
    }

    fun clickElementByLabel(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        return findAndClick(
            root,
            query.lowercase(Locale.getDefault()).trim()
        )
    }

    private fun findAndClick(
        node: AccessibilityNodeInfo?,
        query: String
    ): Boolean {
        if (node == null || query.isEmpty()) return false

        val label = (
            node.text?.toString()
                ?: node.contentDescription?.toString()
                ?: ""
            ).lowercase(Locale.getDefault())

        if (label.contains(query) && label.isNotBlank()) {
            var target: AccessibilityNodeInfo? = node

            while (target != null) {
                if (target.isClickable) {
                    return target.performAction(
                        AccessibilityNodeInfo.ACTION_CLICK
                    )
                }
                target = target.parent
            }
        }

        for (index in 0 until node.childCount) {
            if (findAndClick(node.getChild(index), query)) {
                return true
            }
        }

        return false
    }

    fun scrollScreen(forward: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val action = if (forward) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }

        return scrollRecursive(root, action)
    }

    private fun scrollRecursive(
        node: AccessibilityNodeInfo?,
        action: Int
    ): Boolean {
        if (node == null) return false
        if (node.isScrollable) return node.performAction(action)

        for (index in 0 until node.childCount) {
            if (scrollRecursive(node.getChild(index), action)) {
                return true
            }
        }

        return false
    }

    fun goBack() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome() = performGlobalAction(GLOBAL_ACTION_HOME)
    fun openRecents() = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun openNotifications() =
        performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun openQuickSettings() =
        performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)

    fun takeScreenshotAction(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
        } else {
            false
        }

    fun getCurrentPackageName(): String =
        rootInActiveWindow?.packageName?.toString() ?: "unknown"
}

// ============================================================================
// AI BRAIN
// ============================================================================

data class BrainResponse(
    val speech: String,
    val pointTarget: String? = null,
    val pointExactXY: Pair<Int, Int>? = null,
    val launchCamera: Boolean = false
)

class AiBrain(
    private val context: Context,
    private val memory: MemoryStore
) {
    private val actions = DeviceActions(context)

    fun think(userInput: String): BrainResponse {
        val config = memory.getAiConfig()

        tryBuiltInCommand(userInput)?.let { return it }

        if (config.mode == "OFFLINE" || config.endpoint.isBlank()) {
            return offlineHelp(userInput)
        }

        return try {
            callAi(userInput, config)
        } catch (exception: Exception) {
            BrainResponse(
                "The AI connection failed: ${exception.message}. " +
                    "Local controls remain active."
            )
        }
    }

    private fun tryBuiltInCommand(rawInput: String): BrainResponse? {
        val original = rawInput.trim()
        val command = original.lowercase(Locale.getDefault())
        val accessibility = JarvisAccessibilityService.instance
        val userName = memory.getUserName()
        val nameSuffix = if (userName.isNotBlank()) ", $userName" else ""

        if (
            command in listOf(
                "jarvis", "hey jarvis", "hello", "hello jarvis",
                "hi", "hi jarvis"
            )
        ) {
            return BrainResponse(
                "At your service$nameSuffix. How may I assist you?"
            )
        }

        if (
            command.startsWith("my name is ") ||
            command.startsWith("call me ")
        ) {
            val name = original.replace(
                Regex("^(?i)(my name is|call me)\\s+"),
                ""
            ).trim()

            if (name.isNotBlank() && name.length < 40) {
                memory.saveUserName(name)
                return BrainResponse(
                    "I'll remember that, $name. A pleasure."
                )
            }
        }

        if (
            command == "what is my name" ||
            command == "what's my name" ||
            command == "who am i"
        ) {
            return if (userName.isNotBlank()) {
                BrainResponse("You are $userName, sir.")
            } else {
                BrainResponse(
                    "You have not told me your name yet. " +
                        "Say, 'my name is...'"
                )
            }
        }

        if (
            command.startsWith("remember that ") ||
            command.startsWith("remember i ") ||
            command.startsWith("i like ") ||
            command.startsWith("i prefer ")
        ) {
            val fact = original.replace(
                Regex("^(?i)(remember that|remember)\\s+"),
                ""
            ).trim()

            if (fact.isNotBlank()) {
                memory.savePreference(fact.take(40), fact)
                return BrainResponse(
                    "Noted$nameSuffix. I will remember that."
                )
            }
        }

        if (
            command == "what do you remember" ||
            command == "what do you know about me" ||
            command == "my preferences"
        ) {
            val rememberedName = if (userName.isNotBlank()) {
                "Your name is $userName. "
            } else {
                ""
            }

            return BrainResponse(
                rememberedName + memory.getPreferencesSummary()
            )
        }

        if (
            command.contains("what do you see") ||
            command.contains("describe what") ||
            command == "vision" ||
            command == "camera vision"
        ) {
            return BrainResponse(
                "Opening the camera for visual analysis, sir.",
                launchCamera = true
            )
        }

        if (
            command.startsWith("open file ") ||
            command.startsWith("find file ") ||
            command.startsWith("open document ") ||
            command.startsWith("open pdf ")
        ) {
            val query = command.replace(
                Regex(
                    "^(open file|find file|open document|open pdf)\\s+"
                ),
                ""
            )
            return BrainResponse(actions.fileFinder.findAndOpenFile(query))
        }

        if (
            command in listOf(
                "open downloads", "open my files", "open file manager"
            )
        ) {
            return BrainResponse(actions.openDownloads())
        }

        if (
            command in listOf(
                "open camera", "take a photo", "take a picture"
            )
        ) {
            return BrainResponse(actions.openCamera())
        }

        if (
            command.startsWith("open ") ||
            command.startsWith("launch ")
        ) {
            val target = command
                .removePrefix("open ")
                .removePrefix("launch ")
                .trim()

            return when {
                target.contains("wifi") ||
                    target.contains("wi-fi") ->
                    BrainResponse(actions.openSettingsPanel("WIFI"))

                target.contains("bluetooth") ->
                    BrainResponse(
                        actions.openSettingsPanel("BLUETOOTH")
                    )

                target.contains("display") ->
                    BrainResponse(
                        actions.openSettingsPanel("DISPLAY")
                    )

                target.contains("sound") ->
                    BrainResponse(actions.openSettingsPanel("SOUND"))

                target.contains("location") ->
                    BrainResponse(
                        actions.openSettingsPanel("LOCATION")
                    )

                target == "settings" ->
                    BrainResponse(actions.openSettingsPanel("MAIN"))

                target.contains("notification") -> {
                    accessibility?.openNotifications()
                    BrainResponse("Opening notifications, sir.")
                }

                target.contains("quick settings") -> {
                    accessibility?.openQuickSettings()
                    BrainResponse("Opening quick settings, sir.")
                }

                else ->
                    BrainResponse(actions.openAppOrFile(target))
            }
        }

        if (
            command.startsWith("where is ") ||
            command.startsWith("point to ") ||
            command.startsWith("find button ") ||
            command.startsWith("show me ")
        ) {
            val target = command
                .replace(
                    Regex(
                        "^(where is|point to|find button|show me)\\s+" +
                            "(the\\s+)?"
                    ),
                    ""
                )
                .replace(" button", "")
                .trim()

            if (accessibility == null) {
                return BrainResponse(
                    "Enable J.A.R.V.I.S. On-Screen Helper first, sir."
                )
            }

            val element = accessibility.findElement(target)

            return if (element != null) {
                BrainResponse(
                    "Right here, sir. Pointing at '${element.label}'.",
                    pointExactXY = element.centerX to element.centerY
                )
            } else {
                BrainResponse(
                    "I scanned the screen, sir, but I do not see '$target'."
                )
            }
        }

        if (
            command.startsWith("click ") ||
            command.startsWith("tap ") ||
            command.startsWith("press ")
        ) {
            val target = command
                .replace(
                    Regex(
                        "^(click|tap|press)\\s+(on\\s+)?(the\\s+)?"
                    ),
                    ""
                )
                .trim()

            if (accessibility == null) {
                return BrainResponse(
                    "Enable J.A.R.V.I.S. On-Screen Helper first, sir."
                )
            }

            return if (accessibility.clickElementByLabel(target)) {
                BrainResponse("Tapped '$target', sir.")
            } else {
                BrainResponse(
                    "I could not find a clickable '$target' button."
                )
            }
        }

        if (command == "go back" || command == "back") {
            accessibility?.goBack()
            return BrainResponse("Going back, sir.")
        }

        if (command == "go home" || command == "home screen") {
            accessibility?.goHome()
            return BrainResponse("Returning to the home screen.")
        }

        if (command.contains("recent apps")) {
            accessibility?.openRecents()
            return BrainResponse("Opening recent applications.")
        }

        if (command.contains("scroll down")) {
            accessibility?.scrollScreen(true)
            return BrainResponse("Scrolling down, sir.")
        }

        if (command.contains("scroll up")) {
            accessibility?.scrollScreen(false)
            return BrainResponse("Scrolling up, sir.")
        }

        if (command.contains("screenshot")) {
            return BrainResponse(
                if (accessibility?.takeScreenshotAction() == true) {
                    "Screenshot captured, sir."
                } else {
                    "Enable On-Screen Helper to let me take screenshots."
                }
            )
        }
                if (
            command.contains("flashlight on") ||
            command.contains("torch on") ||
            command.contains("turn on light")
        ) {
            return BrainResponse(actions.toggleFlashlight(true))
        }

        if (
            command.contains("flashlight off") ||
            command.contains("torch off") ||
            command.contains("turn off light")
        ) {
            return BrainResponse(actions.toggleFlashlight(false))
        }

        if (command.contains("volume up") || command.contains("louder")) {
            return BrainResponse(actions.adjustVolume("UP"))
        }

        if (command.contains("volume down") || command.contains("quieter")) {
            return BrainResponse(actions.adjustVolume("DOWN"))
        }

        if (command.contains("unmute")) {
            return BrainResponse(actions.adjustVolume("UNMUTE"))
        }

        if (command.contains("mute")) {
            return BrainResponse(actions.adjustVolume("MUTE"))
        }

        if (command.contains("max volume")) {
            return BrainResponse(actions.adjustVolume("MAX"))
        }

        if (
            command == "pause" ||
            command == "play" ||
            command.contains("pause music") ||
            command.contains("resume music")
        ) {
            return BrainResponse(actions.mediaControl("PLAY_PAUSE"))
        }

        if (
            command.contains("next song") ||
            command.contains("next track") ||
            command == "skip"
        ) {
            return BrainResponse(actions.mediaControl("NEXT"))
        }

        if (
            command.contains("previous song") ||
            command.contains("previous track")
        ) {
            return BrainResponse(actions.mediaControl("PREV"))
        }

        if (command.contains("timer")) {
            return BrainResponse(actions.setTimer(command))
        }

        if (command.contains("alarm")) {
            return BrainResponse(actions.setAlarm(command))
        }

        if (
            command.startsWith("add event ") ||
            command.startsWith("schedule ")
        ) {
            val title = command.replace(
                Regex("^(add event|schedule)\\s+"),
                ""
            )
            return BrainResponse(actions.addCalendarEvent(title))
        }

        if (command.startsWith("copy ") && original.length > 5) {
            return BrainResponse(
                actions.copyToClipboard(original.substring(5).trim())
            )
        }

        if (
            command.startsWith("navigate to ") ||
            command.startsWith("directions to ")
        ) {
            val place = command.replace(
                Regex("^(navigate to|directions to)\\s+"),
                ""
            )
            return BrainResponse(actions.navigateTo(place))
        }

        if (command.startsWith("call ")) {
            return BrainResponse(
                actions.dialNumber(command.removePrefix("call "))
            )
        }

        if (
            command.startsWith("text ") ||
            command.startsWith("message ")
        ) {
            return BrainResponse(
                actions.composeSms(
                    "",
                    command
                        .removePrefix("text ")
                        .removePrefix("message ")
                )
            )
        }

        if (
            command.startsWith("email ") ||
            command.startsWith("send email")
        ) {
            return BrainResponse(
                actions.composeEmail(
                    command.replace(
                        Regex("^(email|send email)\\s*"),
                        ""
                    )
                )
            )
        }

        if (command.contains("youtube")) {
            val query = command
                .replace(
                    Regex("(play|search|on youtube|youtube)"),
                    ""
                )
                .trim()

            actions.openUrl(
                "https://www.youtube.com/results?search_query=" +
                    URLEncoder.encode(query, "UTF-8")
            )

            return BrainResponse("Searching YouTube for $query, sir.")
        }

        if (
            command.startsWith("search ") ||
            command.startsWith("google ")
        ) {
            val query = command
                .removePrefix("search ")
                .removePrefix("google ")
                .trim()

            actions.openUrl(
                "https://www.google.com/search?q=" +
                    URLEncoder.encode(query, "UTF-8")
            )

            return BrainResponse("Searching the web for $query, sir.")
        }

        tryQuickMath(command)?.let { return BrainResponse(it) }

        if (
            command.contains("battery") ||
            command.contains("system status") ||
            command.contains("diagnostics")
        ) {
            return BrainResponse(actions.getFullSystemDiagnostics())
        }

        if (command == "time" || command.contains("what time")) {
            return BrainResponse(
                "It is " +
                    SimpleDateFormat(
                        "h:mm a",
                        Locale.getDefault()
                    ).format(Date()) +
                    ", sir."
            )
        }

        if (
            command == "date" ||
            command.contains("what day") ||
            command.contains("today's date")
        ) {
            return BrainResponse(
                "Today is " +
                    SimpleDateFormat(
                        "EEEE, MMMM d, yyyy",
                        Locale.getDefault()
                    ).format(Date()) +
                    "."
            )
        }

        if (
            command.startsWith("remind me to ") ||
            command.startsWith("i need to ") ||
            command.startsWith("i'm going to ") ||
            command.startsWith("i will ")
        ) {
            val minutes = Regex("in (\\d+) minute")
                .find(command)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull() ?: 10

            val task = original
                .replace(
                    Regex(
                        "(?i)^(remind me to|i need to|" +
                            "i'm going to|i will)\\s+"
                    ),
                    ""
                )
                .replace(
                    Regex("(?i)\\s+in \\d+ minutes?"),
                    ""
                )
                .trim()

            if (task.isNotEmpty()) {
                memory.addCommitment(task, minutes)
                return BrainResponse(
                    "Noted, sir. I will remind you to $task " +
                        "in $minutes minutes."
                )
            }
        }

        if (
            command.contains("what did i say") ||
            command.contains("my reminders") ||
            command.contains("my tasks")
        ) {
            val active = memory.getActiveCommitments()

            return if (active.isEmpty()) {
                BrainResponse("No active commitments, sir.")
            } else {
                BrainResponse(
                    "You said: " +
                        active.joinToString("; ") { it.task }
                )
            }
        }

        if (
            command.startsWith("i finished ") ||
            command.startsWith("done with ")
        ) {
            val target = command
                .removePrefix("i finished ")
                .removePrefix("done with ")
                .trim()

            return BrainResponse(
                if (memory.markDoneByKeyword(target)) {
                    "Marked '$target' complete, sir."
                } else {
                    "Well done, sir."
                }
            )
        }

        return null
    }

    private fun tryQuickMath(command: String): String? {
        val normalized = command
            .replace("what is ", "")
            .replace("calculate ", "")
            .replace("plus", "+")
            .replace("minus", "-")
            .replace("times", "*")
            .replace("multiplied by", "*")
            .replace("x", "*")
            .replace("divided by", "/")
            .trim()

        val match = Regex(
            "^(-?\\d+(?:\\.\\d+)?)\\s*([+\\-*/])\\s*" +
                "(-?\\d+(?:\\.\\d+)?)$"
        ).find(normalized) ?: return null

        val first = match.groupValues[1].toDoubleOrNull() ?: return null
        val operator = match.groupValues[2]
        val second = match.groupValues[3].toDoubleOrNull() ?: return null

        val result = when (operator) {
            "+" -> first + second
            "-" -> first - second
            "*" -> first * second
            "/" -> if (second == 0.0) {
                return "I cannot divide by zero, sir."
            } else {
                first / second
            }
            else -> return null
        }

        val formatted = if (result % 1.0 == 0.0) {
            result.toLong().toString()
        } else {
            "%.2f".format(result)
        }

        return "The answer is $formatted, sir."
    }

        private fun offlineHelp(userInput: String): BrainResponse {
        val command = userInput.lowercase(Locale.getDefault())

        if (
            command.contains("help") ||
            command.contains("do this") ||
            command.contains("what's on my screen") ||
            command.contains("how do i")
        ) {
            val accessibility =
                JarvisAccessibilityService.instance
                    ?: return BrainResponse(
                        "Enable J.A.R.V.I.S. On-Screen Helper first, sir."
                    )

            val elements = accessibility.readScreenElements(45)

            val words = command
                .split(Regex("\\s+"))
                .filter {
                    it.length >= 3 && it !in setOf(
                        "pls", "please", "help", "this", "how",
                        "what", "the", "with"
                    )
                }

            words.forEach { word ->
                val match =
                    elements.firstOrNull {
                        it.clickable &&
                            it.label.lowercase(Locale.getDefault())
                                .contains(word)
                    } ?: elements.firstOrNull {
                        it.label.lowercase(Locale.getDefault())
                            .contains(word)
                    }

                if (match != null) {
                    return BrainResponse(
                        "Try '${match.label}' here, sir. " +
                            "Say 'click ${match.label}' to tap it.",
                        pointExactXY = match.centerX to match.centerY
                    )
                }
            }

            val clickable = elements.filter { it.clickable }

            if (clickable.isEmpty()) {
                return BrainResponse(
                    "I can see the screen, sir, but no labeled buttons " +
                        "stand out. Add a free AI key for deeper guidance."
                )
            }

            return BrainResponse(
                "I see buttons like: " +
                    clickable.take(4).joinToString(", ") { it.label } +
                    ". Tell me 'click' or 'point to' one.",
                pointExactXY =
                    clickable.first().centerX to clickable.first().centerY
            )
        }

        return BrainResponse(
            "I heard '$userInput', sir. Try 'open [app or file]', " +
                "'help me do this', 'my name is...', or add a free AI key."
        )
    }

    private fun callAi(
        userInput: String,
        config: AiConfig
    ): BrainResponse {
        val tasks = memory.getActiveCommitments()
            .joinToString("\n") { "- ${it.task}" }
            .ifBlank { "None" }

        val userName = memory.getUserName()
        val preferences = memory.getPreferencesSummary()
        val accessibility = JarvisAccessibilityService.instance

        val screenSummary = if (accessibility != null) {
            val elements = accessibility.readScreenElements(35)

            "App: ${accessibility.getCurrentPackageName()}\n" +
                elements.joinToString("\n") {
                    "- \"${it.label}\" clickable=${it.clickable} " +
                        "(${it.centerX},${it.centerY})"
                }
        } else {
            "On-screen vision is not enabled."
        }

        val systemPrompt = """
            You are J.A.R.V.I.S., a witty and loyal floating AI sidekick.
            Keep replies to one or two short spoken sentences.
            Address the user as "sir".
            The user's name is ${userName.ifBlank { "unknown" }}.
            The user's saved preferences are: $preferences.

            Active commitments:
            $tasks

            Current visible screen:
            $screenSummary

            Use these action tags only when appropriate:
            [[POINT_XY: x, y]]
            [[CLICK: exact visible label]]
            [[OPEN: app or file name]]
            [[REMEMBER: short task | minutes]]
            [[NAME: user's name]]
            [[PREF: key=value]]
        """.trimIndent()

        val payload = JSONObject()
            .put("model", config.model)
            .put("temperature", 0.5)
            .put(
                "messages",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("role", "system")
                            .put("content", systemPrompt)
                    )
                    .put(
                        JSONObject()
                            .put("role", "user")
                            .put("content", userInput)
                    )
            )

        val connection = (
            URL(config.endpoint).openConnection() as HttpURLConnection
            ).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")

            if (config.apiKey.isNotBlank()) {
                setRequestProperty(
                    "Authorization",
                    "Bearer ${config.apiKey}"
                )
            }
        }

        OutputStreamWriter(connection.outputStream).use {
            it.write(payload.toString())
        }

        val responseStream = if (connection.responseCode in 200..299) {
            connection.inputStream
        } else {
            connection.errorStream
        }

        val body = BufferedReader(
            InputStreamReader(responseStream)
        ).use { it.readText() }

        if (connection.responseCode !in 200..299) {
            throw RuntimeException("HTTP ${connection.responseCode}")
        }

        var reply = JSONObject(body)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
            .trim()

        var exactPoint: Pair<Int, Int>? = null

        Regex(
            "\\[\\[POINT_XY:\\s*(\\d+)\\s*,\\s*(\\d+)\\s*]]"
        ).find(reply)?.let {
            exactPoint = it.groupValues[1].toInt() to
                it.groupValues[2].toInt()
        }

        Regex(
            "\\[\\[CLICK:\\s*([^\\]]+)]]"
        ).find(reply)?.let {
            accessibility?.clickElementByLabel(
                it.groupValues[1].trim()
            )
        }

        Regex(
            "\\[\\[OPEN:\\s*([^\\]]+)]]"
        ).find(reply)?.let {
            actions.openAppOrFile(it.groupValues[1].trim())
        }

        Regex(
            "\\[\\[REMEMBER:\\s*([^|\\]]+)\\|?\\s*(\\d*)]]"
        ).findAll(reply).forEach {
            memory.addCommitment(
                it.groupValues[1].trim(),
                it.groupValues[2].toIntOrNull() ?: 15
            )
        }

        Regex(
            "\\[\\[NAME:\\s*([^\\]]+)]]"
        ).find(reply)?.let {
            memory.saveUserName(it.groupValues[1].trim())
        }

        Regex(
            "\\[\\[PREF:\\s*([^=\\]]+)=([^\\]]+)]]"
        ).find(reply)?.let {
            memory.savePreference(
                it.groupValues[1].trim(),
                it.groupValues[2].trim()
            )
        }

        reply = reply.replace(
            Regex("\\[\\[[^\\]]+]]"),
            ""
        ).trim()

        return BrainResponse(
            speech = reply,
            pointExactXY = exactPoint
        )
    }

    fun describePhoto(bitmap: Bitmap): String {
        val config = memory.getAiConfig()

        if (
            config.apiKey.isBlank() ||
            (
                !config.endpoint.contains("gemini") &&
                    !config.endpoint.contains("google")
                )
        ) {
            return "Camera vision requires a free Gemini API key, sir. " +
                "Add one in AI Brain settings."
        }

        return try {
            val output = ByteArrayOutputStream()
            bitmap.compress(
                Bitmap.CompressFormat.JPEG,
                70,
                output
            )

            val encodedImage = Base64.encodeToString(
                output.toByteArray(),
                Base64.NO_WRAP
            )

            val url =
                "https://generativelanguage.googleapis.com/" +
                    "v1beta/models/gemini-2.0-flash:generateContent" +
                    "?key=${config.apiKey}"

            val payload = JSONObject().put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray()
                            .put(
                                JSONObject().put(
                                    "text",
                                    "You are J.A.R.V.I.S. from Iron Man. " +
                                        "Describe what you see in this photo " +
                                        "in one or two short sentences. " +
                                        "Address the user as sir."
                                )
                            )
                            .put(
                                JSONObject().put(
                                    "inlineData",
                                    JSONObject()
                                        .put("mimeType", "image/jpeg")
                                        .put("data", encodedImage)
                                )
                            )
                    )
                )
            )

            val connection = (
                URL(url).openConnection() as HttpURLConnection
                ).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 30_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }

            OutputStreamWriter(connection.outputStream).use {
                it.write(payload.toString())
            }

            val stream = if (connection.responseCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val body = BufferedReader(
                InputStreamReader(stream)
            ).use { it.readText() }

            if (connection.responseCode !in 200..299) {
                return "The vision service returned an error, sir."
            }

            JSONObject(body)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
                .trim()
        } catch (exception: Exception) {
            "Vision analysis failed: ${exception.message}, sir."
        }
    }
}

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

// ============================================================================
// FLOATING OVERLAY WITH TYPED COMMANDS
// ============================================================================

class JarvisOverlayService : Service(), TextToSpeech.OnInitListener {

    private lateinit var windowManager: WindowManager
    private lateinit var root: LinearLayout
    private lateinit var avatar: JarvisAvatarView
    private lateinit var bubble: TextView
    private lateinit var inputRow: LinearLayout
    private lateinit var commandInput: EditText
    private lateinit var layoutParams: WindowManager.LayoutParams
    private lateinit var memory: MemoryStore
    private lateinit var brain: AiBrain
    private lateinit var textToSpeech: TextToSpeech
    private var speechRecognizer: SpeechRecognizer? = null

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private var screenWidth = 1080
    private var screenHeight = 2200
    private var dragging = false
    private var inputVisible = false

    private val hideBubble = Runnable {
        if (::bubble.isInitialized) bubble.visibility = View.GONE
        if (::avatar.isInitialized) {
            avatar.pointDir = JarvisAvatarView.PointDir.NONE
        }
    }

    private val roamingRunnable = object : Runnable {
        override fun run() {
            if (
                !dragging &&
                avatar.state == JarvisAvatarView.State.IDLE &&
                !inputVisible
            ) {
                val targetX = if (Random.nextBoolean()) {
                    dp(12)
                } else {
                    (screenWidth - dp(116)).coerceAtLeast(dp(12))
                }

                val targetY = Random.nextInt(
                    dp(120),
                    (screenHeight - dp(260)).coerceAtLeast(dp(200))
                )

                glideTo(targetX, targetY)
            }

            handler.postDelayed(this, 16_000L)
        }
    }

    private val reminderRunnable = object : Runnable {
        override fun run() {
            val due = memory.getDueReminders()

            if (
                due.isNotEmpty() &&
                avatar.state == JarvisAvatarView.State.IDLE
            ) {
                val item = due.first()
                memory.markReminded(item.id)
                glideTo(screenWidth / 2 - dp(100), dp(160))
                avatar.pointDir = JarvisAvatarView.PointDir.BOTTOM

                speak(
                    "Pardon me, sir. You said you would " +
                        "${item.task}. How is it going?"
                )
            }

            handler.postDelayed(this, 30_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()

        try {
            startJarvisForegroundService()
        } catch (_: Exception) {
        }

        memory = MemoryStore(this)
        brain = AiBrain(this, memory)

        windowManager = getSystemService(
            WINDOW_SERVICE
        ) as WindowManager

        val metrics = resources.displayMetrics
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels

        textToSpeech = TextToSpeech(this, this)
        setupSpeechRecognizer()

        try {
            createOverlay()
        } catch (_: Exception) {
            stopSelf()
            return
        }

        handler.postDelayed(roamingRunnable, 12_000L)
        handler.postDelayed(reminderRunnable, 15_000L)
    }

    private fun startJarvisForegroundService() {
        val channelId = "jarvis_overlay_channel"

        val builder = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        ) {
            val channel = NotificationChannel(
                channelId,
                "J.A.R.V.I.S. Floating Sidekick",
                NotificationManager.IMPORTANCE_LOW
            )

            getSystemService(
                NotificationManager::class.java
            ).createNotificationChannel(channel)

            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notification = builder
            .setContentTitle("J.A.R.V.I.S. is active")
            .setContentText("Tap the orb to type a command.")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()

        if (
            Build.VERSION.SDK_INT >=
            Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        ) {
            startForeground(
                101,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(101, notification)
        }
    }
    @SuppressLint("ClickableViewAccessibility")
    private fun createOverlay() {
        val theme = memory.getTheme()

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        bubble = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            maxWidth = dp(240)
            setPadding(dp(12), dp(8), dp(12), dp(8))

            background = GradientDrawable().apply {
                setColor(
                    Color.parseColor(
                        "#E6" + theme.background.removePrefix("#")
                    )
                )
                setStroke(dp(1), Color.parseColor(theme.primary))
                cornerRadius = dp(14).toFloat()
            }

            visibility = View.GONE
        }

        inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))

            background = GradientDrawable().apply {
                setColor(
                    Color.parseColor(
                        "#F0" + theme.panel.removePrefix("#")
                    )
                )
                setStroke(dp(1), Color.parseColor(theme.primary))
                cornerRadius = dp(20).toFloat()
            }

            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }

            visibility = View.GONE
        }

        commandInput = EditText(this).apply {
            hint = "Type command..."
            setHintTextColor(Color.parseColor("#446688"))
            setTextColor(Color.WHITE)
            textSize = 12f
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(10), dp(6), dp(6), dp(6))
            setSingleLine(true)
            imeOptions =
                android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            setWidth(dp(160))

            setOnEditorActionListener { _, actionId, _ ->
                if (
                    actionId ==
                    android.view.inputmethod.EditorInfo.IME_ACTION_SEND
                ) {
                    submitTypedCommand()
                    true
                } else {
                    false
                }
            }
        }

        val sendButton = TextView(this).apply {
            text = "▶"
            setTextColor(Color.parseColor(theme.primary))
            textSize = 18f
            setPadding(dp(6), dp(4), dp(6), dp(4))
            setOnClickListener { submitTypedCommand() }
        }

        val microphoneButton = TextView(this).apply {
            text = "🎤"
            textSize = 14f
            setPadding(dp(4), dp(4), dp(8), dp(4))
            setOnClickListener { startVoice() }
        }

        inputRow.addView(commandInput)
        inputRow.addView(sendButton)
        inputRow.addView(microphoneButton)

        avatar = JarvisAvatarView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(96), dp(96))
            character = memory.getCharacter()
            this.theme = theme
        }

        root.addView(bubble)
        root.addView(inputRow)
        root.addView(avatar)

        val overlayType = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        ) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenWidth - dp(120)
            y = screenHeight / 3
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        avatar.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = true
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    layoutParams.x = (
                        initialX + (event.rawX - initialTouchX).toInt()
                        ).coerceIn(
                        0,
                        (screenWidth - dp(96)).coerceAtLeast(0)
                    )

                    layoutParams.y = (
                        initialY + (event.rawY - initialTouchY).toInt()
                        ).coerceIn(
                        0,
                        (screenHeight - dp(96)).coerceAtLeast(0)
                    )

                    windowManager.updateViewLayout(root, layoutParams)
                    true
                }

                MotionEvent.ACTION_UP -> {
                    dragging = false

                    if (
                        abs(event.rawX - initialTouchX) < 18 &&
                        abs(event.rawY - initialTouchY) < 18
                    ) {
                        toggleInput()
                    }
                    true
                }

                else -> false
            }
        }

        windowManager.addView(root, layoutParams)
    }

    private fun toggleInput() {
        if (inputVisible) {
            inputRow.visibility = View.GONE
            inputVisible = false

            layoutParams.flags =
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL

            windowManager.updateViewLayout(root, layoutParams)
        } else {
            inputRow.visibility = View.VISIBLE
            inputVisible = true
            commandInput.text.clear()

            layoutParams.flags =
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL

            windowManager.updateViewLayout(root, layoutParams)

            handler.postDelayed({
                commandInput.requestFocus()

                val inputManager = getSystemService(
                    INPUT_METHOD_SERVICE
                ) as android.view.inputmethod.InputMethodManager

                inputManager.showSoftInput(
                    commandInput,
                    android.view.inputmethod.InputMethodManager
                        .SHOW_IMPLICIT
                )
            }, 200L)

            showBubble("Type your command, sir.")
        }
    }

    private fun submitTypedCommand() {
        val command = commandInput.text.toString().trim()
        if (command.isEmpty()) return

        commandInput.text.clear()

        val inputManager = getSystemService(
            INPUT_METHOD_SERVICE
        ) as android.view.inputmethod.InputMethodManager

        inputManager.hideSoftInputFromWindow(
            commandInput.windowToken,
            0
        )

        processCommand(command)
    }
        private fun startVoice() {
        if (speechRecognizer == null) {
            showBubble("Voice is unavailable. Please type instead.")
            return
        }

        val inputManager = getSystemService(
            INPUT_METHOD_SERVICE
        ) as android.view.inputmethod.InputMethodManager

        inputManager.hideSoftInputFromWindow(
            commandInput.windowToken,
            0
        )

        textToSpeech.stop()

        speechRecognizer?.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE,
                    Locale.getDefault()
                )
            }
        )
    }

    private fun setupSpeechRecognizer() {
        try {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) return

            speechRecognizer =
                SpeechRecognizer.createSpeechRecognizer(this).apply {
                    setRecognitionListener(
                        object : RecognitionListener {
                            override fun onReadyForSpeech(params: Bundle?) {
                                avatar.state =
                                    JarvisAvatarView.State.LISTENING
                                showBubble("Listening, sir...")
                            }

                            override fun onBeginningOfSpeech() = Unit
                            override fun onRmsChanged(rmsdB: Float) = Unit
                            override fun onBufferReceived(buffer: ByteArray?) =
                                Unit

                            override fun onEndOfSpeech() {
                                avatar.state =
                                    JarvisAvatarView.State.THINKING
                                showBubble("Thinking...")
                            }

                            override fun onError(error: Int) {
                                avatar.state =
                                    JarvisAvatarView.State.IDLE
                                showBubble(
                                    "I missed that. Please try typing."
                                )
                                hideBubbleDelayed(3000)
                            }

                            override fun onResults(results: Bundle?) {
                                val spoken = results
                                    ?.getStringArrayList(
                                        SpeechRecognizer
                                            .RESULTS_RECOGNITION
                                    )
                                    ?.firstOrNull()

                                if (!spoken.isNullOrBlank()) {
                                    processCommand(spoken)
                                } else {
                                    avatar.state =
                                        JarvisAvatarView.State.IDLE
                                    hideBubbleDelayed(1500)
                                }
                            }

                            override fun onPartialResults(
                                partialResults: Bundle?
                            ) = Unit

                            override fun onEvent(
                                eventType: Int,
                                params: Bundle?
                            ) = Unit
                        }
                    )
                }
        } catch (_: Exception) {
            speechRecognizer = null
        }
    }

    private fun processCommand(text: String) {
        avatar.state = JarvisAvatarView.State.THINKING
        showBubble("YOU: $text")

        executor.execute {
            val response = brain.think(text)

            handler.post {
                response.pointExactXY?.let { (buttonX, buttonY) ->
                    pointAt(buttonX, buttonY)
                } ?: response.pointTarget?.let {
                    moveDirection(it)
                }

                speak(response.speech)
            }
        }
    }

    private fun moveDirection(target: String) {
        when (target) {
            "TOP" -> {
                glideTo(screenWidth / 2 - dp(48), dp(140))
                avatar.pointDir = JarvisAvatarView.PointDir.TOP
            }

            "BOTTOM" -> {
                glideTo(
                    screenWidth / 2 - dp(48),
                    screenHeight - dp(260)
                )
                avatar.pointDir = JarvisAvatarView.PointDir.BOTTOM
            }

            "LEFT" -> {
                glideTo(dp(32), screenHeight / 2 - dp(48))
                avatar.pointDir = JarvisAvatarView.PointDir.LEFT
            }

            "RIGHT" -> {
                glideTo(
                    screenWidth - dp(128),
                    screenHeight / 2 - dp(48)
                )
                avatar.pointDir = JarvisAvatarView.PointDir.RIGHT
            }

            "CENTER" -> {
                glideTo(
                    screenWidth / 2 - dp(48),
                    screenHeight / 2 - dp(48)
                )
                avatar.pointDir = JarvisAvatarView.PointDir.NONE
            }
        }
    }

    private fun pointAt(buttonX: Int, buttonY: Int) {
        val orbSize = dp(96)

        if (buttonX > screenWidth / 2) {
            glideTo(
                (buttonX - orbSize - dp(36)).coerceAtLeast(dp(12)),
                (buttonY - orbSize / 2).coerceIn(
                    dp(80),
                    (screenHeight - orbSize - dp(80))
                        .coerceAtLeast(dp(80))
                )
            )

            avatar.pointDir = JarvisAvatarView.PointDir.RIGHT
        } else {
            glideTo(
                (buttonX + dp(36)).coerceAtMost(
                    (screenWidth - orbSize - dp(12))
                        .coerceAtLeast(dp(12))
                ),
                (buttonY - orbSize / 2).coerceIn(
                    dp(80),
                    (screenHeight - orbSize - dp(80))
                        .coerceAtLeast(dp(80))
                )
            )

            avatar.pointDir = JarvisAvatarView.PointDir.LEFT
        }
    }

    private fun glideTo(targetX: Int, targetY: Int) {
        val startX = layoutParams.x
        val startY = layoutParams.y

        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 650L
            interpolator = DecelerateInterpolator()

            addUpdateListener { animator ->
                val fraction = animator.animatedValue as Float

                layoutParams.x = (
                    startX + (targetX - startX) * fraction
                    ).toInt()
                layoutParams.y = (
                    startY + (targetY - startY) * fraction
                    ).toInt()

                if (root.isAttachedToWindow) {
                    windowManager.updateViewLayout(
                        root,
                        layoutParams
                    )
                }
            }

            start()
        }
    }

    private fun speak(text: String) {
        avatar.state = JarvisAvatarView.State.SPEAKING
        showBubble(text)

        textToSpeech.speak(
            text,
            TextToSpeech.QUEUE_FLUSH,
            null,
            "jarvis_utterance"
        )
    }

    private fun showBubble(text: String) {
        handler.removeCallbacks(hideBubble)
        bubble.text = text
        bubble.visibility = View.VISIBLE
    }

    private fun hideBubbleDelayed(delayMillis: Long) {
        handler.removeCallbacks(hideBubble)
        handler.postDelayed(hideBubble, delayMillis)
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return

        if (
            textToSpeech.setLanguage(Locale.UK) ==
            TextToSpeech.LANG_MISSING_DATA
        ) {
            textToSpeech.setLanguage(Locale.US)
        }

        textToSpeech.setPitch(0.92f)
        textToSpeech.setSpeechRate(1.05f)

        textToSpeech.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) {
                    handler.post {
                        avatar.state =
                            JarvisAvatarView.State.IDLE
                        hideBubbleDelayed(3500)
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    handler.post {
                        avatar.state =
                            JarvisAvatarView.State.IDLE
                    }
                }
            }
        )

        speak("J.A.R.V.I.S. online. Tap me to type a command.")
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        executor.shutdownNow()

        speechRecognizer?.destroy()
        textToSpeech.stop()
        textToSpeech.shutdown()

        if (
            ::root.isInitialized &&
            root.isAttachedToWindow
        ) {
            windowManager.removeView(root)
        }

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

// ============================================================================
// MAIN ACTIVITY
// ============================================================================

class MainActivity :
    ComponentActivity(),
    TextToSpeech.OnInitListener {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        refreshDashboard()

        val microphoneGranted = permissions[
            Manifest.permission.RECORD_AUDIO
        ] ?: (
            checkSelfPermission(
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            )

        if (microphoneGranted) {
            summonOverlay()
        }
    }

    private lateinit var memory: MemoryStore
    private lateinit var brain: AiBrain
    private lateinit var hudView: JarvisHudView
    private lateinit var consoleOutput: TextView
    private lateinit var memoryList: TextView
    private lateinit var smartMemoryText: TextView
    private lateinit var statusLine: TextView

    private var textToSpeech: TextToSpeech? = null
    private var textToSpeechReady = false
    private var cameraAnalysisPending = false

    private val executor = Executors.newSingleThreadExecutor()
    private val hudHandler = Handler(Looper.getMainLooper())

    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bitmap ->
        if (bitmap == null) {
            setConsole(
                "J.A.R.V.I.S.: No photograph was captured, sir."
            )
            cameraAnalysisPending = false
            return@registerForActivityResult
        }

        setConsole(
            "J.A.R.V.I.S.: Analyzing the photograph, sir..."
        )

        executor.execute {
            val description = brain.describePhoto(bitmap)

            runOnUiThread {
                setConsole("J.A.R.V.I.S.: $description")

                if (textToSpeechReady) {
                    textToSpeech?.speak(
                        description,
                        TextToSpeech.QUEUE_FLUSH,
                        null,
                        "camera_description"
                    )
                }

                cameraAnalysisPending = false
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        memory = MemoryStore(this)
        brain = AiBrain(this, memory)
        textToSpeech = TextToSpeech(this, this)

        val theme = memory.getTheme()
        val primary = Color.parseColor(theme.primary)
        val background = Color.parseColor(theme.background)
        val panelColor = Color.parseColor(theme.panel)
        val border = Color.parseColor(theme.border)

        val scrollView = ScrollView(this).apply {
            setBackgroundColor(background)
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(32), dp(40), dp(32), dp(40))
        }

        scrollView.addView(layout)

        fun label(
            text: String,
            size: Float = 13f,
            color: Int = primary
        ): TextView = TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            setPadding(0, dp(16), 0, dp(6))
        }

        fun input(hint: String): EditText = EditText(this).apply {
            this.hint = hint
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#6688AA"))
            setBackgroundColor(panelColor)
            setPadding(dp(20), dp(18), dp(20), dp(18))
        }

        fun button(
            text: String,
            backgroundColor: String,
            action: () -> Unit
        ): Button = Button(this).apply {
            this.text = text
            setTextColor(Color.BLACK)
            setBackgroundColor(Color.parseColor(backgroundColor))

            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(12)
            }

            setOnClickListener { action() }
        }

              fun panel(): LinearLayout {
            val panelLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(16), dp(20), dp(16))

                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(16)
                }
            }

            panelLayout.background = GradientDrawable().apply {
                setColor(panelColor)
                setStroke(dp(1), border)
                cornerRadius = dp(16).toFloat()
            }

            return panelLayout
              }
                // Header and status.
        layout.addView(
            label(
                "J . A . R . V . I . S .",
                22f,
                primary
            )
        )

        statusLine = label(
            "",
            11f,
            Color.parseColor("#6688AA")
        )
        layout.addView(statusLine)

        // Central HUD.
        hudView = JarvisHudView(this).apply {
            theme = this@MainActivity.memory.getTheme()

            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(260)
            ).apply {
                topMargin = dp(12)
            }
        }
        layout.addView(hudView)

        // Command console.
        val commandPanel = panel()
        commandPanel.addView(
            label("COMMAND CONSOLE", 14f, primary)
        )

        val commandField = input(
            "open spotify / help me / system status..."
        )
        commandPanel.addView(commandField)

        val commandButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL

            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }

        commandButtons.addView(
            button("RUN", theme.primary) {
                runCommand(commandField.text.toString())
                commandField.setText("")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                )
            }
        )

        commandButtons.addView(
            button("🎤 SPEAK", "#00E676") {
                startVoiceInput()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    marginStart = dp(8)
                }
            }
        )

        commandPanel.addView(commandButtons)

        consoleOutput = label(
            "Systems online, sir. Awaiting your command.",
            12f,
            Color.WHITE
        )
        commandPanel.addView(consoleOutput)
        layout.addView(commandPanel)

        // Quick actions.
        val quickPanel = panel()
        quickPanel.addView(
            label("QUICK ACTIONS", 14f, primary)
        )

        val quickActions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        fun quickRow(
            vararg actions: Triple<String, String, () -> Unit>
        ) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL

                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(6)
                }
            }

            actions.forEach { action ->
                row.addView(
                    Button(this).apply {
                        text = action.first
                        textSize = 11f
                        setTextColor(Color.WHITE)
                        setBackgroundColor(
                            Color.parseColor(action.second)
                        )

                        layoutParams = LinearLayout.LayoutParams(
                            0,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            1f
                        ).apply {
                            marginEnd = dp(4)
                        }

                        setOnClickListener {
                            action.third()
                        }
                    }
                )
            }

            quickActions.addView(row)
        }

        quickRow(
            Triple("⚡ FLASH", "#1A3A5C") {
                runCommand("flashlight on")
            },
            Triple("⏱ TIMER", "#1A3A5C") {
                runCommand("set timer for 5 minutes")
            },
            Triple("📷 CAM", "#1A3A5C") {
                runCommand("open camera")
            }
        )

        quickRow(
            Triple("📱 SCREEN", "#2A1A5C") {
                readCurrentScreen()
            },
            Triple("🗺 NAV", "#1A3A5C") {
                runCommand("navigate to nearest gas station")
            },
            Triple("🔊 VOL+", "#1A3A5C") {
                runCommand("volume up")
            }
        )

        quickRow(
            Triple("👁 VISION", "#503A1A") {
                runCommand("what do you see")
            },
            Triple("👤 NAME", "#503A1A") {
                runCommand("what is my name")
            },
            Triple("🧠 REMEMBER", "#503A1A") {
                runCommand("what do you remember")
            }
        )

        quickPanel.addView(quickActions)
        layout.addView(quickPanel)
                // Orb selector.
        val characterPanel = panel()
        characterPanel.addView(
            label("ORB CHARACTER", 14f, primary)
        )

        val characterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val characterOptions = listOf(
            "⚛️ ARC" to OrbCharacter.ARC_REACTOR,
            "👁️ HAL" to OrbCharacter.HAL_EYE,
            "🤖 BOT" to OrbCharacter.CUTE_BOT,
            "● DOT" to OrbCharacter.PULSE_DOT,
            "△ TRI" to OrbCharacter.TRIANGLE
        )

        characterOptions.forEach { entry ->
            val active = memory.getCharacter() == entry.second

            characterRow.addView(
                Button(this).apply {
                    text = entry.first
                    textSize = 10f

                    setTextColor(
                        if (active) Color.BLACK else primary
                    )
                    setBackgroundColor(
                        if (active) primary else panelColor
                    )

                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply {
                        marginEnd = dp(4)
                    }

                    setOnClickListener {
                        memory.saveCharacter(entry.second)

                        Toast.makeText(
                            this@MainActivity,
                            "Orb changed to ${entry.second.name}",
                            Toast.LENGTH_SHORT
                        ).show()

                        recreate()
                    }
                }
            )
        }

        characterPanel.addView(characterRow)
        layout.addView(characterPanel)

        // Theme selector.
        val themePanel = panel()
        themePanel.addView(
            label("J.A.R.V.I.S. THEME", 14f, primary)
        )

        val themeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val themeOptions = listOf(
            JarvisTheme.JARVIS_BLUE,
            JarvisTheme.FRIDAY_ORANGE,
            JarvisTheme.EDITH_RED,
            JarvisTheme.ULTRON_DARK
        )

        themeOptions.forEach { option ->
            val active = memory.getTheme() == option

            themeRow.addView(
                Button(this).apply {
                    text = option.label
                    textSize = 9f

                    setTextColor(
                        if (active) Color.BLACK else primary
                    )
                    setBackgroundColor(
                        if (active) {
                            Color.parseColor(option.primary)
                        } else {
                            panelColor
                        }
                    )

                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply {
                        marginEnd = dp(4)
                    }

                    setOnClickListener {
                        memory.saveTheme(option)
                        recreate()
                    }
                }
            )
        }

        themePanel.addView(themeRow)
        layout.addView(themePanel)

        // Overlay controls.
        val overlayPanel = panel()
        overlayPanel.addView(
            label("FLOATING OVERLAY (OPTIONAL)", 14f, primary)
        )
        overlayPanel.addView(
            label(
                "If your phone blocks overlays, use the console above.",
                11f,
                Color.parseColor("#6688AA")
            )
        )
        overlayPanel.addView(
            button("SUMMON OVERLAY", theme.primary) {
                summonOverlay()
            }
        )
        overlayPanel.addView(
            button("DISMISS OVERLAY", "#FF5252") {
                stopService(
                    Intent(
                        this,
                        JarvisOverlayService::class.java
                    )
                )
            }
        )
        layout.addView(overlayPanel)

        // Permissions.
        val permissionPanel = panel()
        permissionPanel.addView(
            label("PERMISSIONS", 14f, primary)
        )
        permissionPanel.addView(
            button("📁 ALL FILES ACCESS", "#FFD54F") {
                if (
                    Build.VERSION.SDK_INT >=
                    Build.VERSION_CODES.R
                ) {
                    try {
                        startActivity(
                            Intent(
                                Settings
                                    .ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:$packageName")
                            )
                        )
                    } catch (_: Exception) {
                        startActivity(
                            Intent(
                                Settings
                                    .ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION
                            )
                        )
                    }
                } else {
                    requestPermissions(
                        arrayOf(
                            Manifest.permission.READ_EXTERNAL_STORAGE
                        ),
                        201
                    )
                }
            }
        )
        permissionPanel.addView(
            button("♿ ON-SCREEN HELPER", "#B388FF") {
                Toast.makeText(
                    this,
                    "Turn on J.A.R.V.I.S. On-Screen Helper.",
                    Toast.LENGTH_LONG
                ).show()

                startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                )
            }
        )
        layout.addView(permissionPanel)
                // AI configuration.
        val aiPanel = panel()
        aiPanel.addView(
            label("AI BRAIN (OPTIONAL • FREE)", 14f, primary)
        )

        val aiPresets = listOf(
            "OFFLINE",
            "GROQ",
            "GEMINI",
            "OLLAMA",
            "CUSTOM"
        )

        val aiSpinner = Spinner(this).apply {
            setBackgroundColor(panelColor)
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                aiPresets
            )
        }
        aiPanel.addView(aiSpinner)

        val currentConfig = memory.getAiConfig()
        val endpointInput = input("API endpoint")
        val modelInput = input("Model")
        val keyInput = input("API key")

        endpointInput.setText(currentConfig.endpoint)
        modelInput.setText(currentConfig.model)
        keyInput.setText(currentConfig.apiKey)

        aiPanel.addView(
            button("AUTO-FILL PROVIDER", "#80CBC4") {
                when (aiSpinner.selectedItemPosition) {
                    0 -> {
                        endpointInput.setText("")
                        modelInput.setText("")
                    }

                    1 -> {
                        endpointInput.setText(
                            "https://api.groq.com/openai/v1/chat/completions"
                        )
                        modelInput.setText(
                            "llama-3.3-70b-versatile"
                        )
                    }

                    2 -> {
                        endpointInput.setText(
                            "https://generativelanguage.googleapis.com/" +
                                "v1beta/openai/chat/completions"
                        )
                        modelInput.setText("gemini-2.0-flash")
                    }

                    3 -> {
                        endpointInput.setText(
                            "http://192.168.1.100:11434/v1/chat/completions"
                        )
                        modelInput.setText("llama3.2")
                    }

                    4 -> {
                        endpointInput.setText(
                            "https://openrouter.ai/api/v1/chat/completions"
                        )
                        modelInput.setText(
                            "meta-llama/llama-3.3-70b-instruct:free"
                        )
                    }
                }
            }
        )

        aiPanel.addView(
            label("Endpoint", 11f, Color.parseColor("#6688AA"))
        )
        aiPanel.addView(endpointInput)

        aiPanel.addView(
            label("Model", 11f, Color.parseColor("#6688AA"))
        )
        aiPanel.addView(modelInput)

        aiPanel.addView(
            label("API key", 11f, Color.parseColor("#6688AA"))
        )
        aiPanel.addView(keyInput)

        aiPanel.addView(
            button("SAVE AI BRAIN", "#00E676") {
                val selectedMode = aiPresets[
                    aiSpinner.selectedItemPosition
                ]

                memory.saveAiConfig(
                    AiConfig(
                        mode = selectedMode,
                        endpoint = endpointInput.text.toString(),
                        apiKey = keyInput.text.toString(),
                        model = modelInput.text.toString()
                    )
                )

                Toast.makeText(
                    this,
                    "AI Brain saved: $selectedMode",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )

        layout.addView(aiPanel)

        // Smart memory.
        val smartMemoryPanel = panel()
        smartMemoryPanel.addView(
            label("SMART MEMORY", 14f, primary)
        )

        smartMemoryText = label(
            memory.getPreferencesSummary(),
            12f,
            Color.WHITE
        )
        smartMemoryPanel.addView(smartMemoryText)

        smartMemoryPanel.addView(
            button("SAVE MY NAME", "#80CBC4") {
                val nameField = input("Your name")

                android.app.AlertDialog.Builder(this)
                    .setTitle("What should I call you?")
                    .setView(nameField)
                    .setPositiveButton("Save") { _, _ ->
                        val name = nameField.text.toString().trim()

                        if (name.isNotEmpty()) {
                            memory.saveUserName(name)
                            smartMemoryText.text =
                                memory.getPreferencesSummary()
                            refreshDashboard()
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        )

        layout.addView(smartMemoryPanel)

        // Commitments.
        val commitmentsPanel = panel()
        commitmentsPanel.addView(
            label("COMMITMENTS", 14f, primary)
        )

        memoryList = label(
            "",
            12f,
            Color.WHITE
        )
        commitmentsPanel.addView(memoryList)

        commitmentsPanel.addView(
            button("CLEAR ALL", "#FFAB00") {
                memory.clearAllCommitments()
                refreshDashboard()
            }
        )

        layout.addView(commitmentsPanel)

        setContentView(scrollView)
        startHudUpdater()
        refreshDashboard()
    }
        private fun startHudUpdater() {
        hudHandler.postDelayed(object : Runnable {
            override fun run() {
                try {
                    val batteryManager = getSystemService(
                        BATTERY_SERVICE
                    ) as BatteryManager

                    hudView.batteryPercent =
                        batteryManager.getIntProperty(
                            BatteryManager.BATTERY_PROPERTY_CAPACITY
                        )

                    hudView.timeText = SimpleDateFormat(
                        "HH:mm:ss",
                        Locale.getDefault()
                    ).format(Date())

                    val storageStats = StatFs(
                        Environment.getDataDirectory().path
                    )

                    val freeStorageGb = (
                        storageStats.availableBlocksLong *
                            storageStats.blockSizeLong
                        ) / (1024L * 1024L * 1024L)

                    hudView.storageText = "${freeStorageGb}GB"

                    val activityManager = getSystemService(
                        ACTIVITY_SERVICE
                    ) as ActivityManager
                    val memoryInfo = ActivityManager.MemoryInfo()
                    activityManager.getMemoryInfo(memoryInfo)

                    hudView.ramText =
                        "${memoryInfo.availMem / (1024L * 1024L)}MB"

                    try {
                        val connectivityManager = getSystemService(
                            CONNECTIVITY_SERVICE
                        ) as ConnectivityManager

                        val capabilities =
                            connectivityManager.getNetworkCapabilities(
                                connectivityManager.activeNetwork
                            )

                        hudView.networkText = when {
                            capabilities == null -> "OFF"
                            capabilities.hasTransport(
                                NetworkCapabilities.TRANSPORT_WIFI
                            ) -> "WiFi"
                            capabilities.hasTransport(
                                NetworkCapabilities.TRANSPORT_CELLULAR
                            ) -> "4G"
                            else -> "NET"
                        }
                    } catch (_: Exception) {
                        hudView.networkText = "NET"
                    }
                } catch (_: Exception) {
                }

                hudHandler.postDelayed(this, 2000L)
            }
        }, 500L)
    }

    private fun runCommand(text: String) {
        val command = text.trim()
        if (command.isEmpty()) return

        setConsole(
            "YOU: $command\nJ.A.R.V.I.S.: Processing..."
        )

        executor.execute {
            val response = brain.think(command)

            runOnUiThread {
                if (response.launchCamera) {
                    setConsole(
                        "J.A.R.V.I.S.: ${response.speech}"
                    )
                    launchCamera()
                } else {
                    setConsole(
                        "YOU: $command\n" +
                            "J.A.R.V.I.S.: ${response.speech}"
                    )
                }

                if (textToSpeechReady) {
                    textToSpeech?.speak(
                        response.speech,
                        TextToSpeech.QUEUE_FLUSH,
                        null,
                        "app_response"
                    )
                }

                refreshDashboard()
            }
        }
    }

    private fun launchCamera() {
        if (cameraAnalysisPending) {
            Toast.makeText(
                this,
                "A camera analysis is already in progress.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        cameraAnalysisPending = true

        try {
            cameraLauncher.launch(null)
        } catch (_: Exception) {
            cameraAnalysisPending = false

            setConsole(
                "J.A.R.V.I.S.: The camera is unavailable, sir."
            )
        }
    }

    private fun readCurrentScreen() {
        val accessibility = JarvisAccessibilityService.instance

        if (accessibility == null) {
            setConsole(
                "J.A.R.V.I.S.: Enable On-Screen Helper in " +
                    "Permissions first, sir."
            )
            return
        }

        val elements = accessibility.readScreenElements(30)

        if (elements.isEmpty()) {
            setConsole(
                "J.A.R.V.I.S.: I can see the screen, sir, but there " +
                    "are no labeled elements."
            )
            return
        }

        val list = elements.joinToString("\n") { element ->
            val type = if (element.clickable) {
                "[BTN]"
            } else {
                "[TXT]"
            }

            "$type ${element.label}"
        }

        setConsole(
            "J.A.R.V.I.S.: I found ${elements.size} elements:\n\n$list"
        )

        if (textToSpeechReady) {
            textToSpeech?.speak(
                "I found ${elements.size} elements on your " +
                    "current screen, sir.",
                TextToSpeech.QUEUE_FLUSH,
                null,
                "screen_summary"
            )
        }
    }

        private fun startVoiceInput() {
        try {
            val intent = Intent(
                RecognizerIntent.ACTION_RECOGNIZE_SPEECH
            ).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE,
                    Locale.getDefault()
                )
                putExtra(
                    RecognizerIntent.EXTRA_PROMPT,
                    "Speak to J.A.R.V.I.S."
                )
            }

            @Suppress("DEPRECATION")
            startActivityForResult(intent, 300)
        } catch (_: Exception) {
            Toast.makeText(
                this,
                "Voice input is unavailable. Please type instead.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == 300 && resultCode == RESULT_OK) {
            val spoken = data
                ?.getStringArrayListExtra(
                    RecognizerIntent.EXTRA_RESULTS
                )
                ?.firstOrNull()

            if (!spoken.isNullOrBlank()) {
                runCommand(spoken)
            }
        }
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return

        if (
            textToSpeech?.setLanguage(Locale.UK) ==
            TextToSpeech.LANG_MISSING_DATA
        ) {
            textToSpeech?.setLanguage(Locale.US)
        }

        textToSpeech?.setPitch(0.92f)
        textToSpeech?.setSpeechRate(1.05f)
        textToSpeechReady = true
    }

    override fun onResume() {
        super.onResume()
        refreshDashboard()
    }

    private fun refreshDashboard() {
        val overlayEnabled = Settings.canDrawOverlays(this)

        val microphoneEnabled =
            checkSelfPermission(
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

        val filesEnabled = FileFinder(this).hasStorageAccess()
        val screenHelperEnabled =
            JarvisAccessibilityService.instance != null

        fun marker(enabled: Boolean): String =
            if (enabled) "●" else "○"

        statusLine.text =
            "${marker(overlayEnabled)} Overlay  " +
            "${marker(microphoneEnabled)} Mic  " +
            "${marker(filesEnabled)} Files  " +
            "${marker(screenHelperEnabled)} Screen"

        val active = memory.getActiveCommitments()

        memoryList.text = if (active.isEmpty()) {
            "No active reminders."
        } else {
            active.joinToString("\n") { commitment ->
                "• ${commitment.task}"
            }
        }
    }

    private fun setConsole(text: String) {
        consoleOutput.text = text
    }

    private fun summonOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (_: Exception) {
                setConsole(
                    "J.A.R.V.I.S.: Your phone blocks floating " +
                        "overlays, sir. Use the command console above."
                )
            }
            return
        }

        val requiredPermissions = mutableListOf<String>()

        if (
            checkSelfPermission(
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            requiredPermissions.add(
                Manifest.permission.RECORD_AUDIO
            )
        }

        if (
            Build.VERSION.SDK_INT >=
            Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            requiredPermissions.add(
                Manifest.permission.POST_NOTIFICATIONS
            )
        }

        if (requiredPermissions.isNotEmpty()) {
            requestPermissions(
                requiredPermissions.toTypedArray(),
                200
            )
            return
        }

        textToSpeech?.stop()

        val serviceIntent = Intent(
            this,
            JarvisOverlayService::class.java
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }

        moveTaskToBack(true)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        refreshDashboard()

        if (
            requestCode == 200 &&
            checkSelfPermission(
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            summonOverlay()
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        hudHandler.removeCallbacksAndMessages(null)
        executor.shutdownNow()

        textToSpeech?.stop()
        textToSpeech?.shutdown()

        super.onDestroy()
    }
    }
    
