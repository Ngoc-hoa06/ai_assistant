package com.example.ai_assistant

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Nhận chữ được chia sẻ từ app khác (Chrome, Zalo, Messenger...) và lưu ngay trên máy:
 * ghi chú, việc cần làm, hoặc lời nhắc. Không mở Flutter, không dùng AI, không gửi đi đâu.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = sharedText(intent)
        if (text.isBlank()) { toast("Không có nội dung chữ để lưu."); finish(); return }
        val name = try { AssistantConfig.load(this).name } catch (_: Exception) { "Trợ lý" }

        val now = LocalDateTime.now()
        val tonight = LocalDate.now().atTime(20, 0)
        val morning = LocalDate.now().plusDays(1).atTime(LocalTime.of(8, 0))
        data class Choice(val label: String, val run: () -> String)
        val choices = buildList {
            add(Choice("Lưu thành ghi chú") {
                val r = ActionHandler.run(this@ShareActivity, "save_note", mapOf("text" to text))
                if (r["ok"] == true) "Đã lưu ghi chú." else r["message"] as? String ?: "Không lưu được."
            })
            add(Choice("Thêm vào việc cần làm") { PersonalStore.addTodo(this@ShareActivity, short(text)); "Đã thêm vào Việc của tôi." })
            add(Choice("Nhắc sau 1 giờ") { remind(text, now.plusHours(1)) })
            if (now.isBefore(tonight.minusMinutes(30))) add(Choice("Nhắc tối nay lúc 20:00") { remind(text, tonight) })
            add(Choice("Nhắc sáng mai lúc 8:00") { remind(text, morning) })
        }
        AlertDialog.Builder(this)
            .setTitle("Lưu vào $name\n“${short(text).take(80)}${if (text.length > 80) "…" else ""}”")
            .setItems(choices.map { it.label }.toTypedArray()) { _, which ->
                toast(try { choices[which].run() } catch (e: Exception) { "Không lưu được: ${e.message}" })
                finish()
            }
            .setNegativeButton("Hủy") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun sharedText(i: Intent?): String {
        if (i?.action != Intent.ACTION_SEND) return ""
        val subject = i.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().trim()
        val body = i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty().trim()
        return when {
            subject.isEmpty() -> body
            body.isEmpty() || body.contains(subject) -> body.ifEmpty { subject }
            else -> "$subject\n$body"
        }
    }

    /** Việc cần làm / lời nhắc chỉ giữ một dòng ngắn; ghi chú giữ nguyên văn. */
    private fun short(text: String) = text.replace(Regex("\\s+"), " ").trim().take(300)

    private fun remind(text: String, at: LocalDateTime): String {
        PersonalStore.ensureChannel(this)
        val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        PersonalStore.addReminder(this, short(text), ms)
        return "Sẽ nhắc lúc ${PersonalStore.fmt(ms)}."
    }

    private fun toast(msg: String) = Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()
}
