package com.example.ai_assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

// Settings only. Audio and transcripts are never persisted here.
data class AssistantConfig(
    val name: String = "KiKi",
    val wake: List<String> = listOf("Hey KiKi"),
    val stopListening: List<String> = listOf("Dừng nghe", "Stop listening"),
    val stopSpeaking: List<String> = listOf("Dừng đọc", "Stop speaking"),
    val stopSearching: List<String> = listOf("Dừng tìm kiếm", "Stop searching"),
    val standby: List<String> = listOf("Tạm biệt KiKi", "Tắt KiKi"),
    val language: String = "vi-VN",
    val english: Boolean = false,
    /** Tự nghe câu gọi (xử lý trên máy) khi phiên đang bật và màn hình mở. */
    val wakeAuto: Boolean = false,
    /** Tốc độ đọc theo %, 100 = bình thường. */
    val speechRate: Int = 95,
    /** Cao độ giọng theo %, 100 = bình thường. */
    val pitch: Int = 100,
    /** Đã qua màn hình chào lần đầu. */
    val onboarded: Boolean = false
) {
    fun map(): Map<String, Any> = mapOf(
        "name" to name, "wake" to wake, "stopListening" to stopListening,
        "stopSpeaking" to stopSpeaking, "stopSearching" to stopSearching,
        "standby" to standby, "language" to language, "english" to english,
        "wakeAuto" to wakeAuto, "speechRate" to speechRate, "pitch" to pitch, "onboarded" to onboarded
    )

    /** Câu gọi luôn bám theo tên trợ lý người dùng đặt, cộng các câu tự thêm. */
    fun wakePhrases(): List<String> = (wake + listOf("Hey $name", "Hây $name", "$name ơi", "Ok $name", "Này $name", "Ê $name"))
        .map { normalize(it) }.filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }
    private fun standbyPhrases(): List<String> = standby + listOf("Tạm biệt $name", "Tắt $name", "Bye $name", "Goodbye $name")

    /**
     * Phân tích câu nói: (loại, phần còn lại).
     * - "Hey X, mai trời thế nào" -> ("text", "mai trời thế nào")
     * - "Hey X" -> ("wake", "")
     * - "X ơi dừng đọc đi" -> ("stopSpeaking", "")
     * - câu khác -> ("text", nguyên câu) để gửi cho AI.
     */
    fun interpret(text: String): Pair<String, String> {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        var rest = text.trim()
        var key = normalize(text)
        var woke = false
        for (phrase in wakePhrases()) {
            if (key == phrase) return "wake" to ""
            if (key.startsWith("$phrase ")) {
                woke = true
                val count = phrase.split(' ').size
                rest = words.drop(count).joinToString(" ").trimStart(',', '.', ' ', '!', '?')
                key = normalize(rest)
                break
            }
        }
        if (key.isEmpty()) return "wake" to ""
        val command = key.split(' ').filterNot { it in FILLERS }.joinToString(" ")
        if (command == "dừng" || command == "stop") return "clarify" to ""
        fun matches(items: List<String>) = items.any {
            val p = normalize(it)
            p.isNotEmpty() && (command == p || (command.startsWith("$p ") && command.split(' ').size <= p.split(' ').size + 2))
        }
        return when {
            matches(standbyPhrases()) -> "standby" to ""
            matches(stopListening) -> "stopListening" to ""
            matches(stopSpeaking) -> "stopSpeaking" to ""
            matches(stopSearching) -> "stopSearching" to ""
            matches(wake) && !woke -> "wake" to ""
            else -> "text" to rest
        }
    }

    /** Dò câu gọi trong một đoạn nghe tự động; trả về phần nói sau câu gọi, hoặc null. */
    fun findWake(text: String): String? {
        val key = normalize(text)
        for (phrase in wakePhrases()) {
            val index = " $key ".indexOf(" $phrase ")
            if (index >= 0) return key.substring(minOf(key.length, index + phrase.length)).trim()
        }
        return null
    }
    fun validate(): String? {
        if (name.isBlank() || name.length > 24) return "name"
        if (language !in listOf("vi-VN", "en-US")) return "language"
        if (speechRate !in 50..200 || pitch !in 50..200) return "voice"
        val used = mutableSetOf<String>()
        for (group in listOf(wake, stopListening, stopSpeaking, stopSearching, standby)) {
            if (group.isEmpty() || group.size > 6) return "phrases"
            for (phrase in group) {
                val key = normalize(phrase)
                if (phrase.length > 80 || key.isEmpty()) return "phrases"
                if (key == "dừng" || key == "stop") return "bare_stop"
                if (!used.add(key)) return "duplicate"
            }
        }
        if ((stopListening + stopSpeaking + stopSearching).any { normalize(it).split(' ').size < 2 }) return "target"
        return null
    }
    fun classify(text: String): String = interpret(text).first
    companion object {
        private val FILLERS = setOf("đi", "nhé", "nha", "giùm", "giúp", "hộ", "lại", "ngay", "luôn", "ạ", "please", "now", "đã")
        // Preserve accents to avoid treating different Vietnamese words alike.
        fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFC)
            .lowercase(Locale.ROOT).replace(Regex("[\\p{P}\\p{S}]"), " ")
            .trim().replace(Regex("\\s+"), " ")
        private fun percent(v: Any?, default: Int): Int =
            ((v as? Number)?.toInt() ?: (v as? String)?.toIntOrNull() ?: default).coerceIn(50, 200)
        fun fromMap(value: Map<*, *>): AssistantConfig {
            fun list(key: String): List<String> = (value[key] as? List<*>)
                ?.map { (it as? String ?: throw IllegalArgumentException("phrases")).trim() }
                ?: throw IllegalArgumentException("phrases")
            return AssistantConfig(
                name = (value["name"] as? String ?: "").trim(), wake = list("wake"),
                stopListening = list("stopListening"), stopSpeaking = list("stopSpeaking"),
                stopSearching = list("stopSearching"), standby = list("standby"),
                language = value["language"] as? String ?: "vi-VN", english = value["english"] == true,
                wakeAuto = value["wakeAuto"] == true,
                speechRate = percent(value["speechRate"], 95), pitch = percent(value["pitch"], 100),
                onboarded = value["onboarded"] == true
            )
        }
        fun load(context: Context): AssistantConfig {
            val raw = context.getSharedPreferences("assistant_native_v1", Context.MODE_PRIVATE)
                .getString("config", null) ?: return AssistantConfig()
            val json = JSONObject(raw)
            val values = AssistantConfig().map().mapValues { (key, default) ->
                // Bản cũ chưa có khóa mới (ví dụ wakeAuto): dùng giá trị mặc định.
                if (!json.has(key)) return@mapValues default
                when (default) {
                    is List<*> -> {
                        val array = json.getJSONArray(key)
                        (0 until array.length()).map { array.getString(it) }
                    }
                    is Boolean -> json.getBoolean(key)
                    is Int -> json.getInt(key)
                    else -> json.getString(key)
                }
            }
            return fromMap(values).also { require(it.validate() == null) }
        }
        fun save(context: Context, config: AssistantConfig): Boolean {
            require(config.validate() == null)
            val json = JSONObject()
            config.map().forEach { (key, value) -> json.put(key, if (value is List<*>) JSONArray(value) else value) }
            return context.getSharedPreferences("assistant_native_v1", Context.MODE_PRIVATE)
                .edit().putString("config", json.toString()).commit()
        }
    }
}
