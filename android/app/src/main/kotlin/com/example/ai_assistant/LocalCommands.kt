package com.example.ai_assistant

import android.content.Context
import java.text.Normalizer
import java.time.LocalDateTime

/**
 * Hiểu các lệnh đơn giản NGAY TRÊN MÁY, không cần AI (không tốn lượt Gemini, chạy cả khi hết hạn mức).
 * Trả về câu trả lời nếu đã xử lý, hoặc null để chuyển cho AI.
 */
object LocalCommands {
    // Bỏ dấu từng ký tự (giữ nguyên độ dài để cắt lại được chữ gốc có dấu).
    private fun fold(c: Char): Char {
        if (c == 'đ' || c == 'Đ') return 'd'
        val n = Normalizer.normalize(c.toString(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return (n.firstOrNull() ?: c).lowercaseChar()
    }
    private fun plain(s: String) = buildString { s.forEach { append(fold(it)) } }

    private val NUMBER_WORDS = mapOf("mot" to 1, "hai" to 2, "ba" to 3, "bon" to 4, "tu" to 4, "nam" to 5, "sau" to 6,
        "bay" to 7, "tam" to 8, "chin" to 9, "muoi" to 10, "muoi mot" to 11, "muoi hai" to 12,
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8,
        "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "fifteen" to 15, "twenty" to 20, "thirty" to 30)
    private fun number(s: String?): Int? = s?.trim()?.let { it.toIntOrNull() ?: NUMBER_WORDS[it] }
    private const val NUM = "(\\d{1,3}|muoi mot|muoi hai|mot|hai|ba|bon|tu|nam|sau|bay|tam|chin|muoi|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|fifteen|twenty|thirty)"

    private val APP_SYNONYMS = mapOf(
        "tin nhan" to listOf("Messages", "Tin nhắn", "Messaging"), "danh ba" to listOf("Contacts", "Danh bạ"),
        "dien thoai" to listOf("Phone", "Điện thoại"), "may anh" to listOf("Camera", "Máy ảnh"),
        "camera" to listOf("Camera"), "cai dat" to listOf("Settings", "Cài đặt"), "dong ho" to listOf("Clock", "Đồng hồ"),
        "lich" to listOf("Calendar", "Lịch"), "anh" to listOf("Photos", "Gallery", "Ảnh"), "thu vien anh" to listOf("Photos", "Gallery"),
        "ban do" to listOf("Maps", "Bản đồ"), "trinh duyet" to listOf("Chrome", "Browser"), "cua hang" to listOf("Play Store"),
        "nhac" to listOf("YouTube Music", "Music"), "email" to listOf("Gmail"), "thu" to listOf("Gmail"),
    )

    fun handle(context: Context, original: String, vietnamese: Boolean): String? {
        val text = original.trim().trimEnd('.', '!', '?')
        val p = plain(text)
        fun run(name: String, args: Map<String, Any?>): Map<String, Any> = ActionHandler.run(context, name, args)
        fun msg(r: Map<String, Any>) = r["message"] as? String ?: ""

        // --- Giờ / ngày ---
        if (Regex("\\b(bay gio la may gio|may gio roi|bay gio may gio|gio la may gio|what time is it|what'?s the time)\\b").containsMatchIn(p)) {
            val n = LocalDateTime.now()
            return if (vietnamese) "Bây giờ là ${n.hour} giờ ${n.minute} phút." else "It's %d:%02d.".format(n.hour, n.minute)
        }
        if (Regex("\\b(hom nay (la )?(ngay|thu) (may|bao nhieu)|what('?s| is) (the )?date|what day)\\b").containsMatchIn(p)) {
            val n = LocalDateTime.now()
            val thu = listOf("thứ Hai", "thứ Ba", "thứ Tư", "thứ Năm", "thứ Sáu", "thứ Bảy", "Chủ nhật")[n.dayOfWeek.value - 1]
            return if (vietnamese) "Hôm nay là $thu, ngày ${n.dayOfMonth} tháng ${n.monthValue} năm ${n.year}." else "Today is ${n.dayOfWeek.name.lowercase()}, ${n.toLocalDate()}."
        }

        // --- Ghi chú ---
        if (Regex("\\b(doc|xem|liet ke|mo lai) (cac |nhung )?ghi chu\\b|\\b(read|show|list) (my )?notes\\b").containsMatchIn(p)) {
            val r = run("list_notes", emptyMap())
            @Suppress("UNCHECKED_CAST") val notes = (r["notes"] as? List<String>).orEmpty()
            if (notes.isEmpty()) return if (vietnamese) "Bạn chưa có ghi chú nào." else "You have no notes yet."
            return (if (vietnamese) "Ghi chú gần nhất của bạn: " else "Your recent notes: ") +
                notes.takeLast(5).joinToString("; ") { it.substringAfter(": ") } + "."
        }
        Regex("\\b(ghi chu|ghi lai|ghi nho|nho giup|luu ghi chu|take a note|note that|make a note)\\b").find(p)?.let { m ->
            // Lấy phần nội dung sau các cụm như "viết cho tôi", "là", "rằng", ":".
            var start = m.range.last + 1
            Regex("\\b(viet (cho toi|giup toi|giup|cho minh)?|la|rang|noi dung( la)?|that)\\b|:").findAll(p, start).firstOrNull()
                ?.let { if (it.range.first - start < 25) start = it.range.last + 1 }
            val content = text.substring(minOf(start, text.length)).trim().trimStart(':', ',', ' ', '-')
            if (content.length >= 2) {
                val r = run("save_note", mapOf("text" to content))
                return if (r["ok"] == true) (if (vietnamese) "Đã ghi chú: $content." else "Noted: $content.") else msg(r)
            }
        }

        // --- Báo thức ---
        Regex("\\b(bao thuc|danh thuc|alarm|wake me)\\b.*?\\b$NUM\\s*(gio|h|:|o'?clock|am|pm)?\\s*(ruoi|$NUM)?\\s*(phut)?\\s*(sang|trua|chieu|toi|dem|am|pm)?").find(p)?.let { m ->
            var hour = number(m.groupValues[2]) ?: return@let
            val minute = if (m.groupValues[4] == "ruoi") 30 else number(m.groupValues[4]) ?: 0
            val part = m.groupValues[7].ifEmpty { m.groupValues[3] }
            if (part in listOf("chieu", "toi", "pm") && hour in 1..11) hour += 12
            if (part == "dem" && hour == 12) hour = 0
            if (part == "trua" && hour in 1..5) hour += 12
            if (hour !in 0..23 || minute !in 0..59) return@let
            return msg(run("set_alarm", mapOf("hour" to hour, "minute" to minute, "label" to "")))
        }

        // --- Hẹn giờ ---
        Regex("\\b(hen gio|dem nguoc|bam gio|timer|countdown)\\b.*?\\b$NUM\\s*(giay|phut|tieng|gio|seconds?|minutes?|hours?|secs?|mins?)\\b").find(p)?.let { m ->
            val n = number(m.groupValues[2]) ?: return@let
            val seconds = when (m.groupValues[3]) {
                "giay", "second", "seconds", "sec", "secs" -> n
                "tieng", "gio", "hour", "hours" -> n * 3600
                else -> n * 60
            }
            return msg(run("set_timer", mapOf("seconds" to seconds, "label" to "")))
        }

        // --- Gọi điện / nhắn tin (chỉ khi có số) ---
        Regex("\\b(goi|call|dial)\\b(?: cho| so| den| toi)?\\s*([+\\d][\\d .-]{6,})").find(p)?.let { m ->
            return msg(run("dial_phone", mapOf("phone_number" to m.groupValues[2].replace(Regex("[ .-]"), ""))))
        }
        Regex("\\b(nhan tin|nhan|sms|text|message)\\b(?: cho| toi| den)?\\s*([+\\d][\\d .-]{6,}\\d)\\s*(?:la|noi dung|rang|:|that|saying)?\\s*(.*)").find(p)?.let { m ->
            val body = text.substring(minOf(m.groups[3]!!.range.first, text.length)).trim()
            return msg(run("compose_sms", mapOf("phone_number" to m.groupValues[2].replace(Regex("[ .-]"), ""), "message" to body)))
        }

        // --- Chỉ đường ---
        Regex("\\b(chi duong|duong di|dan duong|navigate|directions?)\\b\\s*(?:den|toi|ve|to)?\\s+(.+)").find(p)?.let { m ->
            val place = text.substring(m.groups[2]!!.range.first).trim()
            return msg(run("open_map", mapOf("place" to place)))
        }

        // --- YouTube / tìm kiếm ---
        if (p.contains("youtube")) {
            Regex("\\b(?:mo|phat|bat|tim|nghe|xem|play|search|open)\\b\\s+(?:nhac|bai hat|bai|video|clip)?\\s*(.+?)\\s+(?:tren|on|o)\\s+youtube").find(p)?.let { m ->
                val q = text.substring(m.groups[1]!!.range.first, m.groups[1]!!.range.last + 1).trim()
                if (q.isNotEmpty()) return msg(run("search_youtube", mapOf("query" to q)))
            }
        }
        Regex("\\b(?:tim tren google|tra google|tim google|google giup toi|search google for|search the web for)\\b\\s+(.+)").find(p)?.let { m ->
            return msg(run("search_web", mapOf("query" to text.substring(m.groups[1]!!.range.first).trim())))
        }

        // --- Mở ứng dụng ---
        Regex("^(?:(?:hay|ban|lam on|please)\\s+)?(?:mo|open|launch)\\s+(?:cho toi |giup toi |giup |giùm |ung dung |app |phan |muc )*(.{2,40})$").find(p)?.let { m ->
            val key = m.groupValues[1].trim().removeSuffix(" len").removeSuffix(" ra").trim()
            val name = text.substring(m.groups[1]!!.range.first, m.groups[1]!!.range.first + key.length).trim()
            val candidates = listOf(name) + (APP_SYNONYMS[key] ?: emptyList())
            for (c in candidates) {
                val r = run("open_app", mapOf("app_name" to c))
                if (r["ok"] == true) return msg(r)
            }
            return if (vietnamese) "Mình không tìm thấy ứng dụng \"$name\" trên máy." else "I couldn't find an app called \"$name\"."
        }
        return null
    }
}
