package com.example.jarvisroamie

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

/** Foreground floating assistant. All UI stays inside this service's overlay. */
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

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var inputVisible = false
    private var dragging = false
    private var screenWidth = 1080
    private var screenHeight = 2200

    private val hideBubble = Runnable {
        if (::bubble.isInitialized) bubble.visibility = View.GONE
    }

    private val reminderRunnable = object : Runnable {
        override fun run() {
            if (::memory.isInitialized) {
                memory.getDueReminders().forEach { item ->
                    memory.markReminded(item.id)
                    showBubble("Reminder: ${item.task}")
                    speak("Reminder: ${item.task}")
                }
            }
            handler.postDelayed(this, 15_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        memory = MemoryStore(this)
        brain = AiBrain(this, memory)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val metrics = resources.displayMetrics
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
        try {
            startOverlayForeground()
            if (!Settings.canDrawOverlays(this)) {
                stopSelf()
                return
            }
            textToSpeech = TextToSpeech(this, this)
            setupSpeechRecognizer()
            createOverlay()
            handler.postDelayed(reminderRunnable, 5_000L)
        } catch (_: Exception) {
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY
    override fun onBind(intent: Intent?): IBinder? = null

    private fun startOverlayForeground() {
        val channel = "jarvis_overlay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channel, "Floating sidekick", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channel)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setSmallIcon(R.drawable.ic_jarvis)
            .setContentTitle("J.A.R.V.I.S. is active")
            .setContentText("Tap the orb to type or speak.")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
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
            maxWidth = dp(250)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(0xE6061820.toInt())
                setStroke(dp(1), Color.parseColor(theme.primary))
                cornerRadius = dp(14).toFloat()
            }
            visibility = View.GONE
        }
        inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply {
                setColor(0xF00C1A2E.toInt())
                setStroke(dp(1), Color.parseColor(theme.primary))
                cornerRadius = dp(20).toFloat()
            }
            visibility = View.GONE
        }
        commandInput = EditText(this).apply {
            hint = "Type a command…"
            setHintTextColor(Color.parseColor(theme.border))
            setTextColor(Color.WHITE)
            textSize = 13f
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEND
            setWidth(dp(150))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    submitTypedCommand()
                    true
                } else false
            }
        }
        inputRow.addView(commandInput)
        inputRow.addView(overlayButton("Send") { submitTypedCommand() })
        inputRow.addView(overlayButton("Mic") { startVoice() })
        avatar = JarvisAvatarView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(88), dp(88))
            character = memory.getCharacter()
            this.theme = memory.getTheme()
        }
        root.addView(bubble)
        root.addView(inputRow)
        root.addView(avatar)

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
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenWidth - dp(100)).coerceAtLeast(0)
            y = (screenHeight / 3).coerceAtLeast(0)
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        avatar.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = true
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging) return@setOnTouchListener false
                    layoutParams.x = (initialX + (event.rawX - initialTouchX).toInt())
                        .coerceIn(0, (screenWidth - dp(88)).coerceAtLeast(0))
                    layoutParams.y = (initialY + (event.rawY - initialTouchY).toInt())
                        .coerceIn(0, (screenHeight - dp(88)).coerceAtLeast(0))
                    updateLayout()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    dragging = false
                    if (abs(event.rawX - initialTouchX) < 18 && abs(event.rawY - initialTouchY) < 18) {
                        toggleInput()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    true
                }
                else -> false
            }
        }
        windowManager.addView(root, layoutParams)
    }

    private fun overlayButton(text: String, action: () -> Unit) = Button(this).apply {
        this.text = text
        setAllCaps(false)
        setTextColor(Color.parseColor(memory.getTheme().primary))
        setPadding(dp(6), dp(4), dp(6), dp(4))
        setOnClickListener { action() }
    }

    private fun updateLayout() {
        try { windowManager.updateViewLayout(root, layoutParams) } catch (_: Exception) { }
    }

    private fun toggleInput() {
        if (inputVisible) {
            inputVisible = false
            inputRow.visibility = View.GONE
            layoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            hideKeyboard()
        } else {
            inputVisible = true
            inputRow.visibility = View.VISIBLE
            commandInput.text.clear()
            layoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            handler.postDelayed({
                commandInput.requestFocus()
                getSystemService(InputMethodManager::class.java)?.showSoftInput(
                    commandInput, InputMethodManager.SHOW_IMPLICIT
                )
            }, 180L)
        }
        updateLayout()
    }

    private fun submitTypedCommand() {
        val command = commandInput.text.toString().trim()
        if (command.isEmpty()) return
        commandInput.text.clear()
        inputVisible = false
        inputRow.visibility = View.GONE
        layoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        updateLayout()
        hideKeyboard()
        processCommand(command)
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(commandInput.windowToken, 0)
    }

    private fun startVoice() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            showBubble("Microphone permission is needed for voice.")
            return
        }
        if (speechRecognizer == null) {
            showBubble("Voice is unavailable. Please type instead.")
            return
        }
        hideKeyboard()
        textToSpeech?.stop()
        try {
            speechRecognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            })
        } catch (_: Exception) {
            showBubble("I couldn't start listening.")
        }
    }

    private fun setupSpeechRecognizer() {
        try {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) return
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        avatar.state = JarvisAvatarView.State.LISTENING
                        showBubble("Listening…")
                    }
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() {
                        avatar.state = JarvisAvatarView.State.THINKING
                    }
                    override fun onError(error: Int) {
                        avatar.state = JarvisAvatarView.State.IDLE
                        showBubble("I missed that. Please try again.")
                    }
                    override fun onResults(results: Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        if (!spoken.isNullOrBlank()) processCommand(spoken)
                        else avatar.state = JarvisAvatarView.State.IDLE
                    }
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
            }
        } catch (_: Exception) {
            speechRecognizer = null
        }
    }

    private fun processCommand(text: String) {
        if (startScreenExplain(this, text)) return
        avatar.state = JarvisAvatarView.State.THINKING
        showBubble("YOU: $text")
        executor.execute {
            val response = try { brain.think(text) } catch (e: Exception) {
                BrainResponse("I couldn't process that command: ${e.message}")
            }
            handler.post {
                if (!::avatar.isInitialized) return@post
                when {
                    response.screenExplain -> startScreenExplain(this@JarvisOverlayService, text)
                    response.walkthroughGoal != null ->
                        startScreenExplain(this@JarvisOverlayService, "walk me through ${response.walkthroughGoal}")
                    response.launchCamera -> {
                        showBubble(response.speech)
                        try {
                            startActivity(Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Exception) {
                            showBubble("The camera is unavailable.")
                        }
                    }
                    else -> {
                        response.pointExactXY?.let { (x, y) -> pointAt(x, y) }
                            ?: response.pointTarget?.let { moveDirection(it) }
                        showBubble(response.speech)
                        speak(response.speech)
                    }
                }
                avatar.state = JarvisAvatarView.State.IDLE
                hideBubbleDelayed(6_000L)
            }
        }
    }

    private fun moveDirection(target: String) {
        when (target.uppercase(Locale.ROOT)) {
            "TOP" -> glideTo(screenWidth / 2 - dp(44), dp(100))
            "BOTTOM" -> glideTo(screenWidth / 2 - dp(44), screenHeight - dp(220))
            "LEFT" -> glideTo(dp(20), screenHeight / 2 - dp(44))
            "RIGHT" -> glideTo(screenWidth - dp(108), screenHeight / 2 - dp(44))
            "CENTER" -> glideTo(screenWidth / 2 - dp(44), screenHeight / 2 - dp(44))
        }
        avatar.pointDir = when (target.uppercase(Locale.ROOT)) {
            "TOP" -> JarvisAvatarView.PointDir.TOP
            "BOTTOM" -> JarvisAvatarView.PointDir.BOTTOM
            "LEFT" -> JarvisAvatarView.PointDir.LEFT
            "RIGHT" -> JarvisAvatarView.PointDir.RIGHT
            else -> JarvisAvatarView.PointDir.NONE
        }
    }

    private fun pointAt(buttonX: Int, buttonY: Int) {
        val size = dp(88)
        val targetX = if (buttonX > screenWidth / 2) buttonX - size - dp(28) else buttonX + dp(28)
        glideTo(
            targetX.coerceIn(0, (screenWidth - size).coerceAtLeast(0)),
            (buttonY - size / 2).coerceIn(0, (screenHeight - size).coerceAtLeast(0))
        )
        avatar.pointDir = if (buttonX > screenWidth / 2) JarvisAvatarView.PointDir.RIGHT
        else JarvisAvatarView.PointDir.LEFT
    }

    private fun glideTo(targetX: Int, targetY: Int) {
        val startX = layoutParams.x.toFloat()
        val startY = layoutParams.y.toFloat()
        android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 450L
            addUpdateListener { animation ->
                val fraction = animation.animatedValue as Float
                layoutParams.x = (startX + (targetX - startX) * fraction).toInt()
                layoutParams.y = (startY + (targetY - startY) * fraction).toInt()
                updateLayout()
            }
            start()
        }
    }

    private fun showBubble(text: String) {
        if (!::bubble.isInitialized) return
        handler.removeCallbacks(hideBubble)
        bubble.text = text
        bubble.visibility = View.VISIBLE
    }

    private fun hideBubbleDelayed(delayMillis: Long) {
        handler.removeCallbacks(hideBubble)
        handler.postDelayed(hideBubble, delayMillis)
    }

    private fun speak(text: String) {
        if (!ttsReady || text.isBlank()) return
        textToSpeech?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_overlay_response")
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val result = textToSpeech?.setLanguage(Locale.getDefault())
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            textToSpeech?.setLanguage(Locale.US)
        }
        ttsReady = true
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        brain.cancel()
        executor.shutdownNow()
        speechRecognizer?.destroy()
        speechRecognizer = null
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        if (::root.isInitialized) {
            try { windowManager.removeView(root) } catch (_: Exception) { }
        }
        super.onDestroy()
    }
}
