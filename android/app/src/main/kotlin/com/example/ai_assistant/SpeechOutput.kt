package com.example.ai_assistant

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Main-thread API. Generation IDs discard delayed callbacks after stop/shutdown. */
class SpeechOutput(context: Context, private val changed: (String) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var ready = false
    private var failed = false
    private var closed = false
    private var sequence = 0
    private var current: String? = null
    private var completion: (() -> Unit)? = null
    private var pending: Pair<String, String>? = null
    private var watchdog: Runnable? = null
    private var lastChunk: String? = null
    /** Tốc độ và cao độ (1.0 = bình thường), lấy từ cài đặt người dùng. */
    var rate = 0.95f
    var pitch = 1.0f

    private fun base(id: String?) = id?.substringBefore('#')

    init {
        try {
            engine = TextToSpeech(context.applicationContext) { status ->
                handler.post {
                    if (!closed) {
                        ready = status == TextToSpeech.SUCCESS
                        failed = !ready
                        if (ready) {
                            engine?.setAudioAttributes(AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                            engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                override fun onStart(id: String?) { handler.post { if (base(id) == current && !closed) changed("speaking") } }
                                // Chỉ kết thúc khi đọc xong câu cuối cùng.
                                override fun onDone(id: String?) { handler.post { if (id != null && id == lastChunk) finish(base(id), "ready") } }
                                @Deprecated("Deprecated in Android")
                                override fun onError(id: String?) { handler.post { finish(base(id), "error") } }
                                override fun onError(id: String?, code: Int) { handler.post { finish(base(id), "error") } }
                            })
                            pending?.let { (text, language) -> pending = null; play(text, language) }
                        } else if (current != null) finish(current, "unavailable")
                    }
                }
            }
        } catch (_: Exception) { failed = true }
    }

    fun speak(text: String, language: String, done: () -> Unit) {
        stop()
        if (closed) return
        current = (++sequence).toString()
        completion = done
        changed("preparing")
        watchdog = Runnable {
            val id = current
            try { engine?.stop() } catch (_: Exception) { }
            finish(id, "timeout")
        }.also {
            // Thời gian chờ theo độ dài: ~90 ms/ký tự + 15 s, tối đa 5 phút (trước đây cố định 20 s nên câu dài bị cắt).
            handler.postDelayed(it, (15000L + text.length * 90L).coerceAtMost(300000L))
        }
        when {
            failed -> finish(current, "unavailable")
            ready -> play(text, language)
            else -> pending = text to language
        }
    }

    private fun play(text: String, language: String) {
        val id = current ?: return
        try {
            val tts = engine ?: run { finish(id, "unavailable"); return }
            val locale = Locale.forLanguageTag(language)
            // Never silently select a network voice or a different language.
            // Ưu tiên: đúng quốc gia > chất lượng cao > độ trễ thấp.
            val voice = tts.voices?.filter {
                it.locale.language == locale.language && !it.isNetworkConnectionRequired &&
                    !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
            }?.sortedWith(compareByDescending<android.speech.tts.Voice> { it.locale.country == locale.country }
                .thenByDescending { it.quality }
                .thenBy { it.latency }
                .thenBy { it.name })?.firstOrNull()
            if (voice == null) { finish(id, "missingVoice"); return }
            if (tts.setVoice(voice) != TextToSpeech.SUCCESS) { finish(id, "error"); return }
            tts.setSpeechRate(rate)
            tts.setPitch(pitch)
            val chunks = SpeechText.chunks(SpeechText.normalize(text, locale.language == "vi"))
            if (chunks.isEmpty()) { finish(id, "ready"); return }
            lastChunk = "$id#${chunks.size - 1}"
            chunks.forEachIndexed { index, chunk ->
                val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                if (tts.speak(chunk, mode, null, "$id#$index") != TextToSpeech.SUCCESS) { finish(id, "error"); return }
            }
        } catch (_: Exception) { finish(id, "error") }
    }

    private fun finish(id: String?, status: String) {
        if (closed || id == null || id != current) return
        current = null
        pending = null
        lastChunk = null
        watchdog?.let { handler.removeCallbacks(it) }; watchdog = null
        val done = completion; completion = null
        changed(status)
        done?.invoke()
    }

    fun stop() {
        current = null
        pending = null
        completion = null
        watchdog?.let { handler.removeCallbacks(it) }; watchdog = null
        try { engine?.stop() } catch (_: Exception) { }
        if (!closed) changed("ready")
    }

    fun close() {
        stop()
        closed = true
        try { engine?.shutdown() } catch (_: Exception) { }
        engine = null
    }
}


/** Chuẩn bị văn bản cho bộ đọc: bỏ ký hiệu/link, đọc giờ tự nhiên, tách câu. */
object SpeechText {
    fun normalize(input: String, vietnamese: Boolean): String {
        var t = input
        t = t.replace(Regex("https?://\\S+|www\\.\\S+"), if (vietnamese) "đường link" else "a link")
        t = t.replace(Regex("[*_`#>|~]"), " ")
        t = t.replace(Regex("[\\p{So}\\p{Cn}\\x{1F000}-\\x{1FFFF}\\x{2600}-\\x{27BF}]"), " ") // emoji, biểu tượng
        if (vietnamese) {
            // 6h30 / 6:30 -> 6 giờ 30 ; 6h -> 6 giờ
            t = t.replace(Regex("\\b(\\d{1,2})[h:](\\d{2})\\b"), "$1 giờ $2")
            t = t.replace(Regex("\\b(\\d{1,2})h\\b"), "$1 giờ")
            t = t.replace("%", " phần trăm").replace("&", " và ")
        } else {
            t = t.replace("&", " and ")
        }
        t = t.replace(Regex("\\s*/\\s*"), ", ")
        t = t.replace(Regex("[()\\[\\]{}]"), ", ")
        t = t.replace("…", ". ").replace(Regex("\\.{2,}"), ". ")
        t = t.replace(Regex("\\s*[-–—]\\s+"), ", ")
        t = t.replace(Regex("\\s*,(\\s*,)+"), ",")
        t = t.replace(Regex("[ \\t]+"), " ")
        return t.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(". ").replace(Regex("([.!?])\\s*\\.\\s"), "$1 ").trim()
    }

    /** Tách theo câu, mỗi đoạn tối đa ~280 ký tự để đọc mượt và có nghỉ tự nhiên. */
    fun chunks(text: String, max: Int = 280): List<String> {
        val sentences = text.split(Regex("(?<=[.!?;])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
        val out = mutableListOf<String>()
        for (sentence in sentences) {
            var rest = sentence
            while (rest.length > max) {
                val cut = rest.lastIndexOf(',', max).takeIf { it > max / 2 } ?: rest.lastIndexOf(' ', max).takeIf { it > 0 } ?: max
                out += rest.substring(0, cut + 1).trim()
                rest = rest.substring(cut + 1).trim()
            }
            if (rest.isNotEmpty()) out += rest
        }
        return out
    }
}
