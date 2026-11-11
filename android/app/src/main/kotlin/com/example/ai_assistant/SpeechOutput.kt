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
                                override fun onStart(id: String?) { handler.post { if (id == current && !closed) changed("speaking") } }
                                override fun onDone(id: String?) { handler.post { finish(id, "ready") } }
                                @Deprecated("Deprecated in Android")
                                override fun onError(id: String?) { handler.post { finish(id, "error") } }
                                override fun onError(id: String?, code: Int) { handler.post { finish(id, "error") } }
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
        }.also { handler.postDelayed(it, 20000) }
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
            val voice = tts.voices?.filter {
                it.locale.language == locale.language && !it.isNetworkConnectionRequired &&
                    !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
            }?.sortedWith(compareByDescending<android.speech.tts.Voice> { it.locale.country == locale.country }.thenBy { it.name })?.firstOrNull()
            if (voice == null) { finish(id, "missingVoice"); return }
            if (tts.setVoice(voice) != TextToSpeech.SUCCESS || tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
                finish(id, "error")
            }
        } catch (_: Exception) { finish(id, "error") }
    }

    private fun finish(id: String?, status: String) {
        if (closed || id == null || id != current) return
        current = null
        pending = null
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
