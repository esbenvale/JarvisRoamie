package com.example.jarvisroamie

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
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
import java.util.Locale
import java.util.concurrent.Executors

/** The dashboard is intentionally a thin UI layer over the feature modules. */
class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {
    private lateinit var memory: MemoryStore
    private lateinit var brain: AiBrain
    private lateinit var avatar: JarvisAvatarView
    private lateinit var statusLine: TextView
    private lateinit var memoryText: TextView
    private lateinit var chatLog: LinearLayout
    private lateinit var commandField: EditText

    private val executor = Executors.newSingleThreadExecutor()
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshDashboard()
    }

    private val folderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: Exception) {
            // The grant still works for this session on providers that do not support persistence.
        }
        memory.saveSelectedFolder(uri.toString())
        appendChat("assistant", "Files folder selected. I can search it without All Files Access.")
        refreshDashboard()
    }

    private val voiceLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) runCommand(spoken)
    }

    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bitmap ->
        if (bitmap == null) {
            appendChat("assistant", "No photo was captured.")
            return@registerForActivityResult
        }
        appendChat("assistant", "Analysing the photo…")
        executor.execute {
            val description = brain.describePhoto(bitmap)
            runOnUiThread {
                appendChat("assistant", description)
                speak(description)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        memory = MemoryStore(this)
        brain = AiBrain(this, memory)
        textToSpeech = TextToSpeech(this, this)
        setContentView(buildDashboard())
    }

    private fun buildDashboard() = ScrollView(this).apply {
        setBackgroundColor(Color.parseColor(memory.getTheme().background))
        setFillViewport(true)
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(32))
            layoutParams = android.widget.FrameLayout.LayoutParams(-1, -2)

            val header = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            avatar = JarvisAvatarView(this@MainActivity).apply {
                character = memory.getCharacter()
                theme = memory.getTheme()
                layoutParams = LinearLayout.LayoutParams(dp(88), dp(88))
            }
            header.addView(avatar)
            header.addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) }
                addView(label("J.A.R.V.I.S.", 25f, primaryColor(), true))
                addView(label("ROAMIES FOR ANDROID", 10f, secondaryColor(), true))
                statusLine = label("Starting systems…", 11f, secondaryColor())
                addView(statusLine)
            })
            addView(header)

            addView(section {
                addView(label("YOUR AI SIDEKICK", 12f, primaryColor(), true))
                addView(label("Ask about your screen, get a walkthrough, or just say hello.", 14f, textColor()))
                val actions = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }
                }
                actions.addView(actionButton("Summon sidekick") { summonOverlay() })
                actions.addView(actionButton("Explain screen") { explainScreen() })
                addView(actions)
            })

            addView(section {
                addView(label("COMMAND CONSOLE", 12f, primaryColor(), true))
                commandField = input("Try ‘open spotify’ or ‘explain this’…")
                commandField.setOnEditorActionListener { _, actionId, event ->
                    if (actionId == EditorInfo.IME_ACTION_SEND ||
                        (event?.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_ENTER)) {
                        runCommand(commandField.text.toString())
                        true
                    } else false
                }
                addView(commandField)
                val inputRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
                }
                inputRow.addView(actionButton("Send") { runCommand(commandField.text.toString()) })
                inputRow.addView(actionButton("Speak") { startVoiceInput() })
                inputRow.addView(actionButton("New chat") { runCommand("new chat") })
                addView(inputRow)
                chatLog = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
                }
                addView(chatLog)
                memory.getConversation().takeLast(6).forEach { message ->
                    appendChat(message.role, message.content)
                }
                if (chatLog.childCount == 0) {
                    appendChat("assistant", "Systems online. What would you like to do?")
                }
            })

            addView(label("QUICK ACTIONS", 12f, primaryColor(), true).apply {
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) }
            })
            val quick = section {
                addQuickRow(
                    "Read screen" to { runCommand("read this screen") },
                    "Point a control" to { promptPoint() }
                )
                addQuickRow(
                    "Walkthrough" to { promptWalkthrough() },
                    "Find files" to { chooseFolder() }
                )
                addQuickRow(
                    "System status" to { runCommand("system status") },
                    "AI settings" to { showAiSettings() }
                )
                addQuickRow(
                    "Appearance" to { showAppearanceSettings() },
                    "Permissions" to { showPermissions() }
                )
            }
            addView(quick)

            addView(section {
                addView(label("PERMISSIONS & FILES", 12f, primaryColor(), true))
                memoryText = label("", 12f, secondaryColor())
                addView(memoryText)
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
                }
                row.addView(actionButton("Grant access") { requestRuntimePermissions(true) })
                row.addView(actionButton("Choose folder") { chooseFolder() })
                addView(row)
            })

            addView(label("Built for Android · screen-aware · private by default", 10f, secondaryColor()).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22) }
            })
        })
    }

    private fun section(content: LinearLayout.() -> Unit): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(16))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }
        background = panelBackground()
        content()
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false): TextView = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(3), 0, dp(3))
    }

    private fun input(hint: String): EditText = EditText(this).apply {
        this.hint = hint
        setTextColor(Color.WHITE)
        setHintTextColor(secondaryColor())
        setSingleLine()
        imeOptions = EditorInfo.IME_ACTION_SEND
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = panelBackground()
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
    }

    private fun actionButton(text: String, action: () -> Unit): Button = Button(this).apply {
        this.text = text
        setAllCaps(false)
        setTextColor(if (text == "Summon sidekick" || text == "Send") Color.BLACK else primaryColor())
        background = buttonBackground(text == "Summon sidekick" || text == "Send")
        setPadding(dp(10), dp(8), dp(10), dp(8))
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) }
        setOnClickListener { action() }
    }

    private fun LinearLayout.addQuickRow(
        first: Pair<String, () -> Unit>,
        second: Pair<String, () -> Unit>
    ) {
        val row = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        }
        row.addView(quickButton(first.first, first.second))
        row.addView(quickButton(second.first, second.second))
        addView(row)
    }

    private fun quickButton(text: String, action: () -> Unit): Button = Button(this).apply {
        this.text = text
        setAllCaps(false)
        setTextColor(primaryColor())
        background = buttonBackground(false)
        setPadding(dp(10), dp(10), dp(10), dp(10))
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) }
        setOnClickListener { action() }
    }

    private fun panelBackground(): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.parseColor(memory.getTheme().panel))
            setStroke(dp(1), Color.parseColor(memory.getTheme().border))
            cornerRadius = dp(16).toFloat()
        }

    private fun buttonBackground(filled: Boolean): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(if (filled) Color.parseColor(memory.getTheme().primary) else Color.TRANSPARENT)
            setStroke(dp(1), Color.parseColor(memory.getTheme().border))
            cornerRadius = dp(12).toFloat()
        }

    private fun primaryColor(): Int = Color.parseColor(memory.getTheme().primary)
    private fun secondaryColor(): Int = Color.parseColor(memory.getTheme().border)
    private fun textColor(): Int = Color.WHITE

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun appendChat(role: String, content: String): TextView? {
        if (!::chatLog.isInitialized || content.isBlank()) return null
        val bubble = TextView(this).apply {
            text = content
            textSize = 14f
            setTextColor(Color.WHITE)
            setTextIsSelectable(true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            val isUser = role == "user"
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(if (isUser) Color.parseColor("#173A55") else Color.parseColor("#102A3D"))
                cornerRadius = dp(12).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(8)
                marginStart = if (isUser) dp(28) else 0
                marginEnd = if (isUser) 0 else dp(28)
            }
        }
        chatLog.addView(bubble)
        while (chatLog.childCount > 30) chatLog.removeViewAt(0)
        return bubble
    }

    private fun runCommand(text: String) {
        val command = text.trim()
        if (command.isBlank()) return
        commandField.setText("")
        appendChat("user", command)
        if (startScreenExplain(this, command)) return
        val thinking = appendChat("assistant", "Thinking…")
        executor.execute {
            val response = try { brain.think(command) } catch (e: Exception) {
                BrainResponse("I couldn't process that command: ${e.message}")
            }
            runOnUiThread {
                thinking?.let { if (::chatLog.isInitialized) chatLog.removeView(it) }
                if (response.screenExplain) {
                    if (!startScreenExplain(this@MainActivity, command)) {
                        appendChat("assistant", response.speech)
                    }
                } else if (response.walkthroughGoal != null) {
                    startScreenExplain(this@MainActivity, "walk me through ${response.walkthroughGoal}")
                } else if (response.launchCamera) {
                    appendChat("assistant", response.speech)
                    launchCamera()
                } else {
                    response.pointExactXY?.let { (x, y) -> showPoint(x, y, response.speech) }
                    appendChat("assistant", response.speech)
                    speak(response.speech)
                }
                refreshDashboard()
            }
        }
    }

    private fun showPoint(x: Int, y: Int, message: String) {
        val service = JarvisAccessibilityService.instance ?: return
        val box = Rect((x - 48).coerceAtLeast(0), (y - 48).coerceAtLeast(0), x + 48, y + 48)
        Guide.show(service, box, message, null)
    }

    private fun explainScreen() {
        if (!startScreenExplain(this, "explain this")) {
            appendChat("assistant", "Screen capture needs the accessibility helper and a vision-capable AI provider.")
        }
    }

    private fun promptWalkthrough() {
        val field = EditText(this).apply { hint = "For example: send a message"; setPadding(dp(16), dp(12), dp(16), dp(12)) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Start a walkthrough")
            .setView(field)
            .setPositiveButton("Start") { _, _ ->
                val goal = field.text.toString().trim()
                if (goal.isNotBlank()) startScreenExplain(this, "walk me through $goal")
            }
            .setNegativeButton("Cancel", null)
            .create()
        dialog.show()
    }

    private fun promptPoint() {
        val field = EditText(this).apply { hint = "Button or label"; setPadding(dp(16), dp(12), dp(16), dp(12)) }
        AlertDialog.Builder(this)
            .setTitle("Point to a control")
            .setView(field)
            .setPositiveButton("Point") { _, _ -> runCommand("point to ${field.text}") }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun startVoiceInput() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            return
        }
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to J.A.R.V.I.S.")
            }
            voiceLauncher.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Voice input is unavailable. Please type instead.", Toast.LENGTH_LONG).show()
        }
    }

    private fun launchCamera() {
        try {
            cameraLauncher.launch(null)
        } catch (_: Exception) {
            appendChat("assistant", "The camera is unavailable.")
        }
    }

    private fun summonOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                appendChat("assistant", "Your phone blocks floating overlays. Use the dashboard instead.")
            }
            return
        }
        val required = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            required.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            required.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (required.isNotEmpty()) {
            permissionLauncher.launch(required.toTypedArray())
            return
        }
        try {
            val intent = Intent(this, JarvisOverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            moveTaskToBack(true)
        } catch (e: Exception) {
            appendChat("assistant", "Couldn't start the sidekick: ${e.message}")
        }
    }

    private fun requestRuntimePermissions(includeMedia: Boolean) {
        val required = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            required.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            required.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (includeMedia) {
            if (Build.VERSION.SDK_INT >= 33) {
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
                    .forEach { if (checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED) required.add(it) }
            } else if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                required.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
        if (required.isEmpty()) {
            Toast.makeText(this, "Requested permissions are already granted.", Toast.LENGTH_SHORT).show()
            return
        }
        permissionLauncher.launch(required.distinct().toTypedArray())
    }

    private fun chooseFolder() = folderLauncher.launch(null)

    private fun showPermissions() {
        val overlay = if (Settings.canDrawOverlays(this)) "granted" else "not granted"
        val accessibility = if (JarvisAccessibilityService.instance != null) "connected" else "not connected"
        AlertDialog.Builder(this)
            .setTitle("Permissions")
            .setMessage("Overlay: $overlay\nAccessibility: $accessibility\nMicrophone and media access are requested only when needed.")
            .setPositiveButton("Accessibility") { _, _ -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .setNeutralButton("Overlay") { _, _ ->
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showAiSettings() {
        val config = memory.getAiConfig()
        val modes = listOf("OFFLINE", "OPENAI", "GEMINI")
        val labels = listOf("Offline / local commands", "OpenAI-compatible", "Google Gemini")
        val fields = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(8)) }
        val provider = Spinner(this)
        provider.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        provider.setSelection(modes.indexOf(config.mode).coerceAtLeast(0))
        fields.addView(label("AI provider", 12f, primaryColor()))
        fields.addView(provider)
        val endpoint = input(config.endpoint.ifBlank { defaultEndpoint(config.mode) })
        endpoint.hint = "HTTPS endpoint"
        val key = input(config.apiKey)
        key.hint = "API key (optional for local servers)"
        key.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        val model = input(config.model.ifBlank { defaultModel(config.mode) })
        model.hint = "Model ID"
        fields.addView(label("Endpoint", 12f, primaryColor()))
        fields.addView(endpoint)
        fields.addView(label("API key", 12f, primaryColor()))
        fields.addView(key)
        fields.addView(label("Model", 12f, primaryColor()))
        fields.addView(model)
        val dialog = AlertDialog.Builder(this).setTitle("AI settings").setView(fields)
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val mode = modes[provider.selectedItemPosition]
                val endpointValue = endpoint.text.toString().trim()
                val keyValue = key.text.toString().trim()
                val modelValue = model.text.toString().trim()
                if (mode != "OFFLINE" && endpointValue.isBlank()) {
                    endpoint.error = "Endpoint is required"
                    return@setOnClickListener
                }
                if (mode == "GEMINI" && keyValue.isBlank()) {
                    key.error = "Gemini requires an API key"
                    return@setOnClickListener
                }
                memory.saveAiConfig(AiConfig(
                    mode = if (mode == "OFFLINE") "OFFLINE" else mode,
                    endpoint = if (mode == "OFFLINE") "" else endpointValue,
                    apiKey = if (mode == "OFFLINE") "" else keyValue,
                    model = if (mode == "OFFLINE") "" else modelValue
                ))
                dialog.dismiss()
                appendChat("assistant", "AI settings saved. $mode · ${if (modelValue.isBlank()) defaultModel(mode) else modelValue}")
                refreshDashboard()
            }
        }
        dialog.show()
    }

    private fun defaultEndpoint(mode: String): String = when (mode) {
        "GEMINI" -> "https://generativelanguage.googleapis.com/v1beta"
        "OPENAI" -> "https://api.openai.com/v1"
        else -> ""
    }

    private fun defaultModel(mode: String): String = when (mode) {
        "GEMINI" -> "gemini-3.8-flash"
        else -> "gpt-4o-mini"
    }

    private fun showAppearanceSettings() {
        val themes = JarvisTheme.values()
        val characters = OrbCharacter.values()
        val fields = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(8)) }
        fields.addView(label("Theme", 12f, primaryColor()))
        val themeSpinner = Spinner(this)
        themeSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, themes.map { it.label })
        themeSpinner.setSelection(themes.indexOf(memory.getTheme()))
        fields.addView(themeSpinner)
        fields.addView(label("Orb character", 12f, primaryColor()))
        val characterSpinner = Spinner(this)
        characterSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, characters.map { it.name.replace('_', ' ') })
        characterSpinner.setSelection(characters.indexOf(memory.getCharacter()))
        fields.addView(characterSpinner)
        AlertDialog.Builder(this)
            .setTitle("Appearance")
            .setView(fields)
            .setPositiveButton("Save") { _, _ ->
                memory.saveTheme(themes[themeSpinner.selectedItemPosition])
                memory.saveCharacter(characters[characterSpinner.selectedItemPosition])
                recreate()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun speak(text: String) {
        if (!ttsReady || text.isBlank()) return
        textToSpeech?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_response")
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val language = Locale.getDefault()
        val result = textToSpeech?.setLanguage(language)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            textToSpeech?.setLanguage(Locale.US)
        }
        textToSpeech?.setSpeechRate(1.0f)
        ttsReady = true
    }

    override fun onResume() {
        super.onResume()
        if (::memory.isInitialized) refreshDashboard()
    }

    private fun refreshDashboard() {
        if (!::statusLine.isInitialized) return
        val overlay = Settings.canDrawOverlays(this)
        val microphone = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val files = FileFinder(this).hasStorageAccess()
        val screen = JarvisAccessibilityService.instance != null
        statusLine.text = "${if (overlay) "●" else "○"} Overlay   ${if (microphone) "●" else "○"} Mic   ${if (files) "●" else "○"} Files   ${if (screen) "●" else "○"} Screen"
        val active = memory.getActiveCommitments()
        memoryText.text = if (active.isEmpty()) "No active reminders. Files use SAF or media permission." else
            active.joinToString("\n") { "• ${it.task}" }
        if (::avatar.isInitialized) {
            avatar.character = memory.getCharacter()
            avatar.theme = memory.getTheme()
        }
    }

    override fun onDestroy() {
        if (::brain.isInitialized) brain.cancel()
        executor.shutdownNow()
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        super.onDestroy()
    }
}
