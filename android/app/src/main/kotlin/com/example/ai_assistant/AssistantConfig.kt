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
    val english: Boolean = false
) {
    fun map(): Map<String, Any> = mapOf(
        "name" to name, "wake" to wake, "stopListening" to stopListening,
        "stopSpeaking" to stopSpeaking, "stopSearching" to stopSearching,
        "standby" to standby, "language" to language, "english" to english
    )
    fun validate(): String? {
        if (name.isBlank() || name.length > 24) return "name"
        if (language !in listOf("vi-VN", "en-US")) return "language"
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
    fun classify(text: String): String {
        val key = normalize(text)
        if (key == "dừng" || key == "stop") return "clarify"
        fun matches(items: List<String>) = items.any { normalize(it) == key }
        return when {
            matches(standby) -> "standby"
            matches(stopListening) -> "stopListening"
            matches(stopSpeaking) -> "stopSpeaking"
            matches(stopSearching) -> "stopSearching"
            matches(wake) -> "wake"
            else -> "text"
        }
    }
    companion object {
        // Preserve accents to avoid treating different Vietnamese words alike.
        fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFC)
            .lowercase(Locale.ROOT).replace(Regex("[\\p{P}\\p{S}]"), " ")
            .trim().replace(Regex("\\s+"), " ")
        fun fromMap(value: Map<*, *>): AssistantConfig {
            fun list(key: String): List<String> = (value[key] as? List<*>)
                ?.map { (it as? String ?: throw IllegalArgumentException("phrases")).trim() }
                ?: throw IllegalArgumentException("phrases")
            return AssistantConfig(
                name = (value["name"] as? String ?: "").trim(), wake = list("wake"),
                stopListening = list("stopListening"), stopSpeaking = list("stopSpeaking"),
                stopSearching = list("stopSearching"), standby = list("standby"),
                language = value["language"] as? String ?: "vi-VN", english = value["english"] == true
            )
        }
        fun load(context: Context): AssistantConfig {
            val raw = context.getSharedPreferences("assistant_native_v1", Context.MODE_PRIVATE)
                .getString("config", null) ?: return AssistantConfig()
            val json = JSONObject(raw)
            val values = AssistantConfig().map().mapValues { (key, default) ->
                when (default) {
                    is List<*> -> {
                        val array = json.getJSONArray(key)
                        (0 until array.length()).map { array.getString(it) }
                    }
                    is Boolean -> json.getBoolean(key)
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
