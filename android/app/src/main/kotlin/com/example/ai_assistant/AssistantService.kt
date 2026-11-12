package com.example.ai_assistant

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.*
import android.widget.*
import kotlin.math.abs
import kotlin.math.min

/** User-started microphone session. No continuous ASR loop or hidden recording. */
class AssistantService : Service() {
    companion object {
        const val SUBMIT_TEXT = "kiki.SUBMIT_TEXT"
        const val ENABLE = "kiki.ENABLE"
        const val STOP_SPEAKING = "kiki.STOP_SPEAKING"
        const val TEST_VOICE = "kiki.TEST_VOICE"
        const val LISTEN = "kiki.LISTEN"
        const val STOP_LISTENING = "kiki.STOP_LISTENING"
        const val STANDBY = "kiki.STANDBY"
        const val SHUTDOWN = "kiki.SHUTDOWN"
        const val CLEAR = "kiki.CLEAR"
        private const val CHANNEL = "kiki_voice_session"
        private const val NOTIFICATION = 708
    }
    private lateinit var config: AssistantConfig
    private lateinit var windows: WindowManager
    private var overlay: LinearLayout? = null
    private var panel: LinearLayout? = null
    private var statusView: TextView? = null
    private var transcriptView: TextView? = null
    private var titleView: TextView? = null
    private var listenButton: Button? = null
    private var params: WindowManager.LayoutParams? = null
    private var speechOutput: SpeechOutput? = null
    private var standbyAfterSpeech = false
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var generation = 0
    private var timeout: Runnable? = null
    private var receiverRegistered = false
    private var destroyed = false
    // --- Tự nghe câu gọi (chỉ nhận dạng TRÊN MÁY, không gửi âm thanh lên mạng) ---
    private var wakeRecognizer: SpeechRecognizer? = null
    private var wakeFailures = 0
    private var wakeNotBefore = 0L
    private val wakeSupervisor = object : Runnable {
        override fun run() {
            if (destroyed) return
            try { maybeStartWake() } catch (_: Exception) { stopWake() }
            handler.postDelayed(this, 2000)
        }
    }
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                AiBridge.reset()
                stopWake()
                AssistantState.clearMessages()
                stopSpeaking()
                cancelRecognition()
                AssistantState.reply = ""
                AssistantState.transcript = ""
                AssistantState.message = "screenLocked"
                panel?.visibility = View.GONE
                render()
            }
        }
    }
    override fun onBind(intent: Intent?): IBinder? = null
    private fun t(vi: String, en: String) = if (config.english) en else vi
    private fun v(vi: String, en: String) = if (config.language.startsWith("vi")) vi else en
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onCreate() {
        super.onCreate()
        windows = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == SHUTDOWN) { stopSelf(); return START_NOT_STICKY }
        if (!AssistantState.running) {
            // Never resurrect a microphone session from a stale notification.
            if (action != ENABLE) { stopSelf(); return START_NOT_STICKY }
            try {
                config = AssistantConfig.load(this)
                check(Settings.canDrawOverlays(this))
                check(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                createChannel()
                if (Build.VERSION.SDK_INT >= 30) {
                    startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                } else {
                    startForeground(NOTIFICATION, notification())
                }
                AssistantState.running = true
                AssistantState.message = "ready"
                AssistantState.transcript = ""
                speechOutput = SpeechOutput(this) { status ->
                    AssistantState.voiceStatus = status
                    AssistantState.speaking = status == "preparing" || status == "speaking"
                    render()
                }
                createOverlay()
                handler.postDelayed(wakeSupervisor, 1500)
                if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
                else registerReceiver(screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
                receiverRegistered = true
            } catch (_: Exception) {
                AssistantState.message = "startFailed"
                stopSelf()
                return START_NOT_STICKY
            }
        }
        when (action) {
            SUBMIT_TEXT -> acceptWords(intent?.getStringExtra("text").orEmpty().take(4000))
            STOP_SPEAKING -> stopSpeaking()
            TEST_VOICE -> say(v("Xin chào, mình là trợ lý của bạn. Bạn có thể bấm Dừng đọc để ngắt lời. Sau đó bấm Nghe để nói yêu cầu tiếp theo.", "Hello, I am your assistant. Tap Stop speaking to interrupt me, then tap Listen for your next request."))
            LISTEN -> listen()
            STOP_LISTENING -> { cancelRecognition(); AssistantState.message = "stopped"; render() }
            STANDBY -> standby()
            CLEAR -> { AiBridge.reset(); AssistantState.clearMessages(); stopSpeaking(); AssistantState.reply = ""; cancelRecognition(); AssistantState.transcript = ""; AssistantState.message = "ready"; render() }
        }
        render()
        return START_NOT_STICKY
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "Assistant voice session", NotificationManager.IMPORTANCE_LOW)
            channel.description = "User-enabled assistant controls"
            channel.setSound(null, null)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun servicePending(action: String, code: Int): PendingIntent = PendingIntent.getService(
        this, code, Intent(this, AssistantService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    @Suppress("DEPRECATION")
    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        return builder.setSmallIcon(R.drawable.ic_assistant_notification)
            .setContentTitle("${config.name} · " + t("Phiên trợ lý", "Assistant session"))
            .setContentText(if (AssistantState.speaking) t("Đang đọc · Micro tắt", "Speaking · Microphone off") else if (AssistantState.listening) t("Micro đang nghe", "Microphone listening") else t("Micro tắt · Bấm Nghe để nói", "Microphone off · Tap Listen"))
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(0, t("Nghe", "Listen"), servicePending(LISTEN, 1))
            .addAction(0, if (AssistantState.speaking) t("Dừng đọc", "Stop speaking") else t("Dừng nghe", "Stop listening"), servicePending(if (AssistantState.speaking) STOP_SPEAKING else STOP_LISTENING, 2))
            .addAction(0, t("Tắt hoàn toàn", "Shut down"), servicePending(SHUTDOWN, 3))
            .build()
    }

    private fun statusText(): String = when (AssistantState.message) {
        "listening" -> t("Đang nghe…", "Listening…")
        "processing" -> t("Đang nhận kết quả…", "Finalizing…")
        "ready", "standby" -> if (AssistantState.wake == "waiting") t("Đang chờ câu gọi “Hey ${config.name}”…", "Waiting for “Hey ${config.name}”…") else t("Micro tắt. Bấm Nghe để gọi.", "Microphone off. Tap Listen.")
        "stopped" -> t("Đã dừng nghe.", "Listening stopped.")
        "wake" -> t("Đã nhận câu gọi. Bấm Nghe để nói yêu cầu.", "Call phrase recognized. Tap Listen for your request.")
        "clarify" -> t("Bạn muốn dừng tác vụ nào? Ví dụ: Dừng nghe.", "Which task should stop? For example: Stop listening.")
        "noTask" -> t("Tác vụ đó chưa chạy trong bản demo.", "That task is not running in this demo.")
        "result" -> t("Đã trả lời.", "Answered.")
        "thinking" -> t("Đang hỏi AI…", "Asking the AI…")
        "wakeHeard" -> t("Đã nghe câu gọi.", "Wake phrase heard.")
        "noSpeech" -> t("Chưa nghe rõ. Hãy bấm Nghe và thử lại.", "No clear speech. Tap Listen to retry.")
        "network" -> t("Lỗi mạng của dịch vụ giọng nói.", "Speech service network error.")
        "permission" -> t("Thiếu quyền micro. Mở cài đặt ứng dụng.", "Microphone permission missing. Open app settings.")
        "unavailable" -> t("Thiết bị thiếu dịch vụ nhận giọng nói.", "Speech recognition service unavailable.")
        "screenLocked" -> t("Đã dừng nghe khi màn hình khóa.", "Listening stopped when screen locked.")
        "language" -> t("Dịch vụ chưa hỗ trợ ngôn ngữ này.", "This language is unavailable in the speech service.")
        else -> t("Chưa nhận được giọng nói. Thử lại.", "Speech recognition failed. Try again.")
    }

    private fun render() {
        if (!AssistantState.running || destroyed) return
        titleView?.text = "${config.name}  ${if (AssistantState.listening) "●" else "○"}"
        statusView?.text = if (AssistantState.speaking) t("Đang đọc · Micro tắt", "Speaking · Microphone off") else statusText()
        transcriptView?.text = listOf(AssistantState.transcript, AssistantState.reply,
            when (AssistantState.voiceStatus) {
                "missingVoice" -> t("Thiếu giọng đọc ngoại tuyến. Cài dữ liệu giọng nói trong cài đặt Android.", "Offline voice missing. Install voice data in Android settings.")
                "unavailable", "error", "timeout" -> t("Chưa phát được giọng nói. Kiểm tra bộ đọc của Android.", "Speech output unavailable. Check Android TTS settings.")
                else -> ""
            }).filter { it.isNotBlank() }.joinToString("\n\n")
        listenButton?.isEnabled = !AssistantState.speaking && !AssistantState.listening && AssistantState.message != "processing" && AssistantState.message != "thinking"
        try { getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification()) }
        catch (_: SecurityException) { /* Notification permission revoked by user. */ }
    }

    private fun button(text: String, action: () -> Unit): Button = Button(this).apply {
        this.text = text; isAllCaps = false; textSize = 13f
        setOnClickListener { action() }
    }

    @Suppress("DEPRECATION", "ClickableViewAccessibility")
    private fun createOverlay() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply { setColor(Color.rgb(243, 246, 255)); cornerRadius = dp(20).toFloat(); setStroke(dp(1), Color.rgb(66, 99, 235)) }
            elevation = dp(8).toFloat()
        }
        val header = TextView(this).apply {
            textSize = 17f; setTextColor(Color.rgb(40, 55, 140)); setTypeface(null, Typeface.BOLD)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            contentDescription = t("Mở hoặc thu gọn trợ lý. Kéo để di chuyển.", "Expand or collapse assistant. Drag to move.")
        }
        titleView = header
        root.addView(header)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(min(dp(270), resources.displayMetrics.widthPixels - dp(40)), LinearLayout.LayoutParams.WRAP_CONTENT)
            visibility = View.GONE
        }
        panel = content
        statusView = TextView(this).apply { textSize = 14f; setTextColor(Color.DKGRAY); setPadding(dp(6), dp(4), dp(6), dp(4)) }
        content.addView(statusView)
        transcriptView = TextView(this).apply { textSize = 15f; setTextColor(Color.BLACK); setPadding(dp(6), dp(8), dp(6), dp(8)) }
        val scroll = ScrollView(this).apply { addView(transcriptView) }
        content.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(100)))
        val row = LinearLayout(this)
        listenButton = button(t("Nghe", "Listen")) { listen() }
        row.addView(listenButton, LinearLayout.LayoutParams(0, dp(50), 1f))
        row.addView(button(t("Dừng nghe", "Stop listening")) { cancelRecognition(); AssistantState.message = "stopped"; render() }, LinearLayout.LayoutParams(0, dp(50), 1f))
        content.addView(row)
        content.addView(button(t("Dừng đọc", "Stop speaking")) { stopSpeaking() })
        content.addView(button(t("Kết thúc phiên nói → Chờ", "End conversation → Standby")) { standby() })
        content.addView(button(t("Tắt micro và nút nổi", "Shut down microphone & overlay")) { stopSelf() })
        val note = TextView(this).apply { text = if (config.wakeAuto) t("AI: Gemini qua Firebase. Nói “Hey ${config.name}” để gọi (nhận dạng trên máy).", "AI: Gemini via Firebase. Say “Hey ${config.name}” (on-device).") else t("AI: Gemini qua Firebase. Bấm Nghe để nói.", "AI: Gemini via Firebase. Tap Listen to talk."); textSize = 11f; setTextColor(Color.DKGRAY) }
        content.addView(note)
        root.addView(content)
        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_SECURE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(12); y = dp(120) }
        params = layout
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var dragged = false
        header.setOnClickListener { content.visibility = if (content.visibility == View.VISIBLE) View.GONE else View.VISIBLE; clampOverlay() }
        header.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { downX = event.rawX; downY = event.rawY; startX = layout.x; startY = layout.y; dragged = false; true }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.rawX - downX) + abs(event.rawY - downY) > dp(8)) dragged = true
                    if (dragged) {
                        layout.x = startX + (event.rawX - downX).toInt(); layout.y = startY + (event.rawY - downY).toInt()
                        clampOverlay()
                    }; true
                }
                MotionEvent.ACTION_UP -> { if (!dragged) view.performClick(); true }
                else -> false
            }
        }
        overlay = root
        windows.addView(root, layout)
    }

    private fun clampOverlay() {
        val root = overlay ?: return
        val layout = params ?: return
        root.post {
            if (destroyed || !root.isAttachedToWindow) return@post
            layout.x = layout.x.coerceIn(0, (resources.displayMetrics.widthPixels - root.width).coerceAtLeast(0))
            layout.y = layout.y.coerceIn(0, (resources.displayMetrics.heightPixels - root.height - dp(32)).coerceAtLeast(0))
            try { windows.updateViewLayout(root, layout) } catch (_: Exception) { stopSelf() }
        }
    }

    private fun cancelRecognition() {
        generation++
        timeout?.let { handler.removeCallbacks(it) }; timeout = null
        val old = recognizer; recognizer = null
        AssistantState.listening = false
        try { old?.cancel() } catch (_: Exception) { }
        try { old?.destroy() } catch (_: Exception) { }
    }

    private fun standby() {
        AiBridge.cancel()
        stopSpeaking()
        AssistantState.reply = ""
        cancelRecognition()
        AssistantState.transcript = ""
        AssistantState.message = "standby"
        panel?.visibility = View.GONE
        render()
    }

    private fun listen() {
        if (destroyed || !AssistantState.running || AssistantState.listening) return
        // Cho phép ngắt lời: bấm Nghe khi đang đọc / đang chờ AI / đang kẹt xử lý.
        if (AssistantState.speaking) stopSpeaking()
        if (AssistantState.message == "thinking" || AssistantState.message == "processing") {
            AiBridge.cancel(); AssistantState.message = "ready"
        }
        stopWake()
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            AssistantState.message = "screenLocked"; render(); return
        }
        cancelRecognition()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            AssistantState.message = "permission"; render(); return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            AssistantState.message = "unavailable"; render(); return
        }
        val ticket = generation
        fun valid() = !destroyed && ticket == generation && AssistantState.running
        try {
            val speech = SpeechRecognizer.createSpeechRecognizer(this)
            recognizer = speech
            speech.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { if (valid()) { AssistantState.message = "listening"; render() } }
                override fun onBeginningOfSpeech() { }
                override fun onRmsChanged(rmsdB: Float) { }
                override fun onBufferReceived(buffer: ByteArray?) { /* Never store audio. */ }
                override fun onEndOfSpeech() {
                    if (!valid()) return
                    AssistantState.listening = false; AssistantState.message = "processing"; render()
                    // Một số máy không trả kết quả cuối: sau 6 giây dùng phần đã nghe được.
                    timeout?.let { handler.removeCallbacks(it) }
                    timeout = Runnable {
                        if (valid() && AssistantState.message == "processing") {
                            val partial = AssistantState.transcript
                            cancelRecognition()
                            if (partial.isNotBlank()) acceptWords(partial) else { AssistantState.message = "noSpeech"; render() }
                        }
                    }.also { handler.postDelayed(it, 6000) }
                }
                override fun onEvent(eventType: Int, params: Bundle?) { }
                override fun onPartialResults(partialResults: Bundle?) {
                    if (valid()) {
                        AssistantState.transcript = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
                        render()
                    }
                }
                override fun onResults(results: Bundle?) {
                    if (!valid()) return
                    val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        ?.takeIf { it.isNotBlank() } ?: AssistantState.transcript
                    cancelRecognition()
                    acceptWords(words)
                }
                override fun onError(error: Int) {
                    if (!valid()) return
                    val partial = AssistantState.transcript
                    cancelRecognition()
                    // Bị ngắt giữa chừng nhưng đã nghe được một phần: vẫn xử lý phần đó.
                    if (partial.isNotBlank() && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                        acceptWords(partial); return
                    }
                    AssistantState.message = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "noSpeech"
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "network"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "permission"
                        12, 13 -> "language"
                        else -> "recognition"
                    }
                    render()
                }
            })
            AssistantState.listening = true
            AssistantState.message = "listening"
            AssistantState.transcript = ""
            AssistantState.reply = ""
            panel?.visibility = View.VISIBLE
            clampOverlay()
            render()
            timeout = Runnable {
                if (valid()) { cancelRecognition(); AssistantState.message = "stopped"; render() }
            }.also { handler.postDelayed(it, 30000) }
            speech.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, config.language)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            })
        } catch (_: Exception) {
            cancelRecognition(); AssistantState.message = "recognition"; render()
        }
    }


    private fun stopWake() {
        val old = wakeRecognizer ?: return
        wakeRecognizer = null
        try { old.cancel() } catch (_: Exception) { }
        try { old.destroy() } catch (_: Exception) { }
        if (AssistantState.wake == "waiting") { AssistantState.wake = "off" }
    }

    private fun maybeStartWake() {
        if (!config.wakeAuto || !AssistantState.running) { stopWake(); AssistantState.wake = "off"; return }
        if (AssistantState.wake == "unavailable") return
        val busy = AssistantState.speaking || AssistantState.listening || recognizer != null ||
            AssistantState.message == "processing" || AssistantState.message == "thinking"
        val screenOn = getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (busy || !screenOn) { stopWake(); return }
        if (wakeRecognizer != null || SystemClock.elapsedRealtime() < wakeNotBefore) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            // Không có nhận dạng trên máy: KHÔNG chuyển sang gửi âm thanh lên mạng liên tục.
            AssistantState.wake = "unavailable"; render(); return
        }
        val engine = SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        wakeRecognizer = engine
        fun mine() = wakeRecognizer === engine && !destroyed
        fun heard(text: String, final: Boolean): Boolean {
            val after = config.findWake(text) ?: return false
            stopWake()
            wakeFailures = 0
            if (final && after.isNotBlank()) acceptWords(after)
            else { AssistantState.message = "wakeHeard"; say(v("Dạ, mình nghe đây.", "Yes, I'm listening."), afterSpeech = { listen() }) }
            return true
        }
        engine.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { if (mine()) { AssistantState.wake = "waiting"; render() } }
            override fun onBeginningOfSpeech() { }
            override fun onRmsChanged(rmsdB: Float) { }
            override fun onBufferReceived(buffer: ByteArray?) { /* Không lưu âm thanh. */ }
            override fun onEndOfSpeech() { }
            override fun onEvent(eventType: Int, params: Bundle?) { }
            override fun onPartialResults(partialResults: Bundle?) {
                // Chỉ phản ứng sớm khi câu gọi đứng một mình; nếu có câu hỏi phía sau thì đợi kết quả cuối.
                val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                if (mine() && config.findWake(text)?.isEmpty() == true) { /* chờ thêm, có thể còn câu hỏi */ }
            }
            override fun onResults(results: Bundle?) {
                if (!mine()) return
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (!heard(text, true)) { stopWake(); wakeFailures = 0; wakeNotBefore = SystemClock.elapsedRealtime() + 300 }
            }
            override fun onError(error: Int) {
                if (!mine()) return
                stopWake()
                when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, 12, 13 -> { AssistantState.wake = "unavailable"; render() }
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> { wakeFailures = 0; wakeNotBefore = SystemClock.elapsedRealtime() + 300 }
                    else -> { wakeFailures++; wakeNotBefore = SystemClock.elapsedRealtime() + minOf(10000L, 1000L * wakeFailures) }
                }
            }
        })
        engine.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, config.language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        })
    }

    private fun acceptWords(words: String) {
        if (words.isBlank()) { AssistantState.message = "noSpeech"; render(); return }
        AssistantState.transcript = words
        AssistantState.addMessage("user", words)
                    val (kind, rest) = config.interpret(words)
                    when (kind) {
                        "standby" -> { say(v("Tạm biệt. Mình sẽ chờ bạn bấm gọi lại.", "Goodbye. Tap Listen when you need me again."), true); return }
                        "stopListening" -> { AssistantState.message = "stopped"; say(v("Đã dừng nghe.", "Listening stopped.")) }
                        "stopSpeaking" -> { stopSpeaking(); AssistantState.message = "ready"; AssistantState.reply = v("Đã dừng đọc.", "Speech stopped."); AssistantState.addMessage("assistant", AssistantState.reply) }
                        "stopSearching" -> { AssistantState.message = "noTask"; say(v("Hiện không có tác vụ tìm kiếm đang chạy.", "No search task is running.")) }
                        // Chỉ gọi tên: đáp ngắn rồi tự mở micro nghe yêu cầu.
                        "wake" -> { AssistantState.message = "wake"; say(v("Dạ, mình nghe đây.", "Yes, I'm listening."), afterSpeech = { listen() }) }
                        "clarify" -> { AssistantState.message = "clarify"; say(v("Bạn muốn dừng tác vụ nào?", "Which task would you like to stop?")) }
                        else -> {
                            // Lệnh đơn giản: làm ngay trên máy, không cần AI.
                            val local = try { LocalCommands.handle(this, rest.ifBlank { words }, config.language.startsWith("vi")) } catch (_: Exception) { null }
                            if (local != null) { AssistantState.message = "result"; say(local); return }
                            // Gửi câu hỏi cho Gemini (qua Dart). Câu trả lời được đọc khi về tới.
                            AssistantState.message = "thinking"
                            render()
                            val ticket = AiBridge.cancel()
                            val vietnamese = config.language.startsWith("vi")
                            AiBridge.ask(rest.ifBlank { words }, !vietnamese, config.name) { reply, error ->
                                if (destroyed || !AssistantState.running || ticket != AiBridge.ticket) return@ask
                                AssistantState.message = "result"
                                if (reply != null) say(reply.text, extra = reply.extra)
                                else say(AiBridge.errorText(error, vietnamese))
                            }
                            return
                        }
                    }
        render()
    }

    private fun say(text: String, endConversation: Boolean = false, extra: Map<String, Any> = emptyMap(), afterSpeech: (() -> Unit)? = null) {
        if (destroyed || !AssistantState.running) return
        stopWake()
        stopSpeaking()
        cancelRecognition()
        if (AssistantState.message == "processing" || AssistantState.message == "listening") AssistantState.message = "ready"
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        standbyAfterSpeech = endConversation
        AssistantState.reply = text
        AssistantState.addMessage("assistant", text, extra)
        panel?.visibility = View.VISIBLE
        clampOverlay()
        speechOutput?.rate = config.speechRate / 100f
        speechOutput?.pitch = config.pitch / 100f
        speechOutput?.speak(text, config.language) {
            if (standbyAfterSpeech) {
                standbyAfterSpeech = false
                AssistantState.transcript = ""
                AssistantState.reply = ""
                AssistantState.message = "standby"
                panel?.visibility = View.GONE
            }
            render()
            if (afterSpeech != null && !destroyed && AssistantState.running) handler.postDelayed({ afterSpeech() }, 250)
        }
        render()
    }

    private fun stopSpeaking() {
        val finishStandby = standbyAfterSpeech
        standbyAfterSpeech = false
        speechOutput?.stop()
        AssistantState.speaking = false
        if (finishStandby) {
            AssistantState.transcript = ""
            AssistantState.reply = ""
            AssistantState.message = "standby"
            panel?.visibility = View.GONE
        }
        render()
    }

    override fun onTaskRemoved(rootIntent: Intent?) { stopSelf(); super.onTaskRemoved(rootIntent) }
    @Suppress("DEPRECATION")
    override fun onDestroy() {
        destroyed = true
        handler.removeCallbacks(wakeSupervisor)
        stopWake()
        AssistantState.wake = "off"
        AiBridge.reset()
        AssistantState.clearMessages()
        standbyAfterSpeech = false
        speechOutput?.close(); speechOutput = null
        AssistantState.speaking = false
        AssistantState.reply = ""
        AssistantState.voiceStatus = "ready"
        cancelRecognition()
        if (receiverRegistered) unregisterReceiver(screenReceiver)
        overlay?.let { try { windows.removeView(it) } catch (_: Exception) { } }
        overlay = null
        AssistantState.running = false
        AssistantState.transcript = ""
        if (AssistantState.message != "startFailed") AssistantState.message = "off"
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
        else stopForeground(true)
        super.onDestroy()
    }
}
