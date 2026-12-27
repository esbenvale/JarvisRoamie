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

