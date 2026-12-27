package com.example.jarvisroamie

import android.Manifest
import androidx.activity.ComponentActivity
import android.app.ActivityManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {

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
        ) = TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            setPadding(0, dp(16), 0, dp(6))
        }

        fun input(hint: String) = EditText(this).apply {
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
        ) = Button(this).apply {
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

        fun panel() = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))

            background = GradientDrawable().apply {
                setColor(panelColor)
                setStroke(dp(1), border)
                cornerRadius = dp(16).toFloat()
            }

            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(16)
            }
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

        // Central animated HUD.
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

                        setOnClickListener { action.third() }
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

        // Orb character selector.
        val characterPanel = panel()
        characterPanel.addView(
            label("ORB CHARACTER", 14f, primary)
        )

        val characterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        listOf(
            "⚛️ ARC" to OrbCharacter.ARC_REACTOR,
            "👁️ HAL" to OrbCharacter.HAL_EYE,
            "🤖 BOT" to OrbCharacter.CUTE_BOT,
            "● DOT" to OrbCharacter.PULSE_DOT,
            "△ TRI" to OrbCharacter.TRIANGLE
        ).forEach { entry ->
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

        // Theme switcher.
        val themePanel = panel()
        themePanel.addView(
            label("J.A.R.V.I.S. THEME", 14f, primary)
        )

        val themeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        JarvisTheme.values().forEach { option ->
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
                // Floating overlay controls.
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
                    Intent(this, JarvisOverlayService::class.java)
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

        val presets = listOf(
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
                presets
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
                val mode = listOf(
                    "OFFLINE", "GROQ", "GEMINI", "OLLAMA", "CUSTOM"
                )[aiSpinner.selectedItemPosition]

                memory.saveAiConfig(
                    AiConfig(
                        mode = mode,
                        endpoint = endpointInput.text.toString(),
                        apiKey = keyInput.text.toString(),
                        model = modelInput.text.toString()
                    )
                )

                Toast.makeText(
                    this,
                    "AI Brain saved: $mode",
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

        setConsole("YOU: $command\nJ.A.R.V.I.S.: Processing...")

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

        val list = elements.joinToString("\n") {
            "${if (it.clickable) "[BTN]" else "[TXT]"} ${it.label}"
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

        fun marker(enabled: Boolean) = if (enabled) "●" else "○"

        statusLine.text =
            "${marker(overlayEnabled)} Overlay  " +
            "${marker(microphoneEnabled)} Mic  " +
            "${marker(filesEnabled)} Files  " +
            "${marker(screenHelperEnabled)} Screen"

        val active = memory.getActiveCommitments()

        memoryList.text = if (active.isEmpty()) {
            "No active reminders."
        } else {
            active.joinToString("\n") { "• ${it.task}" }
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
