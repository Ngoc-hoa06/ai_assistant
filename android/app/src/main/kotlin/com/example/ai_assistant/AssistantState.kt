package com.example.ai_assistant

// Main-thread state shared by Activity and Service. No transcript persistence.
object AssistantState {
    var running = false
    var listening = false
    var speaking = false
    var voiceStatus = "ready"
    var reply = ""
    var message = "off"
    var transcript = ""
    /** off | waiting | unavailable : trạng thái tự nghe câu gọi */
    var wake = "off"
    private val messages = mutableListOf<Map<String, Any>>()
    private var sequence = 0L
    fun addMessage(role: String, text: String, extra: Map<String, Any> = emptyMap()) {
        if (text.isBlank()) return
        messages.add(extra + mapOf("id" to ++sequence, "role" to role, "text" to text.take(4000)))
        while (messages.size > 100) messages.removeAt(0)
    }
    /** Lịch trình đang chờ người dùng xác nhận (xem trước). */
    var plan: Map<String, Any>? = null
    fun clearMessages() { messages.clear(); plan = null }
    fun snapshot(): Map<String, Any> = mapOf(
        "messages" to messages.toList(), "running" to running, "listening" to listening,
        "message" to message, "transcript" to transcript,
        "speaking" to speaking, "voiceStatus" to voiceStatus, "reply" to reply, "wake" to wake
    ) + (plan?.let { mapOf("plan" to it) } ?: emptyMap())
}
