package com.example.ai_assistant

import android.os.Handler
import android.os.Looper
import io.flutter.plugin.common.MethodChannel

/**
 * Cầu nối Android -> Dart cho câu trả lời AI (Gemini qua Firebase AI Logic).
 * MainActivity gắn kênh khi Flutter engine sẵn sàng. Dịch vụ và Activity gọi [ask].
 * Mọi callback chạy trên main thread.
 */
object AiBridge {
    var channel: MethodChannel? = null
    /** Bản debug: hiện chi tiết lỗi AI để dễ sửa. MainActivity đặt giá trị. */
    var debug = false
    private var lastError = ""
    /** Tăng mỗi khi hủy để bỏ qua câu trả lời đến muộn. */
    var ticket = 0L
        private set
    private val main = Handler(Looper.getMainLooper())

    fun cancel(): Long = ++ticket

    fun reset() {
        cancel()
        main.post { try { channel?.invokeMethod("aiReset", null) } catch (_: Exception) { } }
    }

    /** Câu trả lời AI: chữ để đọc + nguồn/gợi ý Google Search để hiển thị. */
    data class Answer(val text: String, val extra: Map<String, Any>)

    /** onReply(answer, errorCode): đúng một trong hai khác null. */
    fun ask(text: String, english: Boolean, name: String, onReply: (Answer?, String?) -> Unit) {
        main.post {
            val target = channel
            if (target == null) { onReply(null, "unavailable"); return@post }
            try {
                target.invokeMethod("aiRequest", mapOf("text" to text, "english" to english, "name" to name), object : MethodChannel.Result {
                    override fun success(result: Any?) {
                        val map = result as? Map<*, *>
                        val reply = ((map?.get("text") ?: result) as? String)?.trim().orEmpty()
                        if (reply.isEmpty()) { onReply(null, "empty"); return }
                        val extra = mutableMapOf<String, Any>()
                        (map?.get("sources") as? List<*>)?.let { list ->
                            val sources = list.mapNotNull { item ->
                                val m = item as? Map<*, *> ?: return@mapNotNull null
                                val uri = m["uri"] as? String ?: return@mapNotNull null
                                mapOf("title" to ((m["title"] as? String) ?: uri), "uri" to uri)
                            }
                            if (sources.isNotEmpty()) extra["sources"] = sources
                        }
                        (map?.get("searchHtml") as? String)?.takeIf { it.isNotBlank() }?.let { extra["searchHtml"] = it }
                        onReply(Answer(reply.take(4000), extra), null)
                    }
                    override fun error(errorCode: String, errorMessage: String?, errorDetails: Any?) {
                        android.util.Log.w("KiKiAI", "AI error $errorCode: $errorMessage")
                        lastError = "$errorCode: ${errorMessage.orEmpty()}".take(300)
                        onReply(null, errorCode)
                    }
                    override fun notImplemented() { onReply(null, "unavailable") }
                })
            } catch (_: Exception) { onReply(null, "unavailable") }
        }
    }

    fun errorText(code: String?, vietnamese: Boolean): String {
        val base = baseErrorText(code, vietnamese)
        return if (debug && lastError.isNotBlank()) "$base\n[debug] $lastError" else base
    }

    private fun baseErrorText(code: String?, vietnamese: Boolean): String = when (code) {
        "unavailable" -> if (vietnamese) "AI chưa sẵn sàng. Hãy mở ứng dụng rồi thử lại." else "AI is not ready. Open the app and try again."
        "appcheck" -> if (vietnamese) "Firebase đang chặn yêu cầu AI (App Check). Cần đăng ký mã debug hoặc tạm tắt chặn App Check trong Firebase." else "Firebase blocked the AI request (App Check). Register a debug token or relax App Check enforcement."
        "quota" -> if (vietnamese) "Đã hết lượt AI miễn phí tạm thời, hãy thử lại sau. Các lệnh đơn giản như báo thức, hẹn giờ, ghi chú, mở ứng dụng, xem giờ vẫn dùng được." else "The free AI quota is used up for now; try again later. Simple commands (alarms, timers, notes, opening apps, time) still work."
        "network" -> if (vietnamese) "Không kết nối được AI. Kiểm tra mạng rồi thử lại." else "Could not reach the AI. Check your connection and retry."
        "timeout" -> if (vietnamese) "AI phản hồi quá lâu nên mình đã dừng. Bạn hỏi lại giúp mình nhé." else "The AI took too long, so I stopped. Please ask again."
        "model" -> if (vietnamese) "Không tìm thấy model AI. Cần đổi tên model trong ai_service.dart." else "AI model not found. Update the model name in ai_service.dart."
        "api" -> if (vietnamese) "Gemini API chưa được bật trong Firebase AI Logic." else "The Gemini API is not enabled in Firebase AI Logic."
        "location" -> if (vietnamese) "AI chưa hỗ trợ khu vực của bạn." else "The AI is not available in your region."
        else -> if (vietnamese) "AI chưa trả lời được. Hãy thử lại." else "The AI could not answer. Please try again."
    }
}
