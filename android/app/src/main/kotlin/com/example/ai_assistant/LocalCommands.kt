package com.example.ai_assistant

import android.content.Context
import android.os.SystemClock
import java.text.Normalizer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/**
 * Bộ hiểu lệnh TRÊN MÁY theo ý định (không cần AI, không tốn lượt Gemini).
 * - Nhận ý định bằng từ khóa + từ đồng nghĩa, không cần nói đúng mẫu.
 * - Thiếu thông tin (giờ báo thức, số điện thoại...) thì hỏi lại và nhớ ý định trong 90 giây.
 * - Câu hỏi kiến thức / viết / dịch / lên lịch trình... trả về null để chuyển cho AI.
 */
object LocalCommands {
    // ---------- Chuẩn hóa ----------
    private fun fold(c: Char): Char {
        if (c == 'đ' || c == 'Đ') return 'd'
        val n = Normalizer.normalize(c.toString(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return (n.firstOrNull() ?: c).lowercaseChar()
    }
    /** Bỏ dấu, giữ nguyên độ dài để cắt lại chữ gốc có dấu theo vị trí. */
    private fun plain(s: String) = buildString { s.forEach { append(fold(it)) } }
    private fun has(p: String, vararg words: String) = words.any { Regex("(^|[^a-z0-9])${Regex.escape(it)}($|[^a-z0-9])").containsMatchIn(p) }
    private fun find(p: String, vararg words: String): IntRange? = words.mapNotNull {
        Regex("(?<=^|[^a-z0-9])${Regex.escape(it)}(?=$|[^a-z0-9])").find(p)?.range
    }.minByOrNull { it.first }

    // ---------- Câu cần AI ----------
    private val AI_MARKERS = arrayOf("tai sao", "vi sao", "nhu the nao", "the nao la", "la gi", "la ai", "giai thich", "phan tich",
        "so sanh", "tom tat", "dich sang", "dich cau", "dich doan", "dich giup", "viet bai", "viet doan", "viet email", "viet thu",
        "viet loi", "soan bai", "soan email", "sang tac", "lam tho", "ke chuyen", "ke cho", "goi y", "tu van", "co nen", "lich trinh",
        "ke hoach", "len lich hoc", "len lich lam", "sap xep lich", "lap lich", "on thi", "giai bai", "tinh giup", "bao nhieu tien",
        "huong dan", "cach nao", "bang cach nao", "lam sao", "lam the nao", "cach lam", "cach cai", "why", "how to", "how do", "what is", "who is", "explain", "summarize", "translate", "compare", "write an", "write a", "plan my", "schedule my")

    // ---------- Số / giờ / thời lượng ----------
    private val WORD_NUM = mapOf("mot" to 1, "hai" to 2, "ba" to 3, "bon" to 4, "nam" to 5, "sau" to 6, "bay" to 7,
        "tam" to 8, "chin" to 9, "muoi" to 10, "muoi mot" to 11, "muoi hai" to 12, "muoi lam" to 15, "hai muoi" to 20,
        "ba muoi" to 30, "bon muoi" to 40, "nam muoi" to 50, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "fifteen" to 15,
        "twenty" to 20, "thirty" to 30)
    private val N = "(\\d{1,3}|" + WORD_NUM.keys.sortedByDescending { it.length }.joinToString("|") + ")"
    private fun num(s: String?) = s?.trim()?.let { it.toIntOrNull() ?: WORD_NUM[it] }

    private fun parseTime(p: String): LocalTime? {
        val m = Regex("(?<![\\d/])$N\\s*(?:gio|h|:|o'?clock)\\s*(ruoi|kem\\s*$N|$N)?\\s*(?:phut)?\\s*(sang|trua|chieu|toi|dem|am|pm)?(?![\\d/])").find(p)
            ?: Regex("(?<![\\d/])$N\\s*(am|pm)").find(p)?.let { mm ->
                return fix(num(mm.groupValues[1]) ?: return null, 0, mm.groupValues[2])
            } ?: return null
        val h = num(m.groupValues[1]) ?: return null
        val g2 = m.groupValues[2]
        var minute = when {
            g2 == "ruoi" -> 30
            g2.startsWith("kem") -> -(num(m.groupValues[3]) ?: 0)
            else -> num(m.groupValues[4]) ?: 0
        }
        var hour = h
        if (minute < 0) { hour -= 1; minute += 60 }
        return fix(hour, minute, m.groupValues[5])
    }
    private fun fix(h0: Int, m: Int, part: String): LocalTime? {
        var h = h0
        if (part in listOf("chieu", "toi", "pm") && h in 1..11) h += 12
        if (part == "trua" && h in 1..4) h += 12
        if ((part == "dem" || part == "am") && h == 12) h = 0
        return if (h in 0..23 && m in 0..59) LocalTime.of(h, m) else null
    }

    private fun parseSeconds(p: String): Int? {
        if (has(p, "nua tieng", "nua gio", "half an hour")) return 1800
        var total = 0; var found = false
        Regex("$N\\s*(tieng|gio|hours?|phut|minutes?|mins?|giay|seconds?|secs?)(\\s*ruoi)?").findAll(p).forEach { m ->
            val n = num(m.groupValues[1]) ?: return@forEach
            val unit = m.groupValues[2]
            val base = when { unit.startsWith("tieng") || unit.startsWith("gio") || unit.startsWith("hour") -> 3600
                unit.startsWith("phut") || unit.startsWith("min") -> 60; else -> 1 }
            total += n * base + if (m.groupValues[3].isNotBlank()) base / 2 else 0
            found = true
        }
        return if (found && total in 1..86400) total else null
    }

    private fun parseDate(p: String): LocalDate? {
        val today = LocalDate.now()
        if (has(p, "ngay kia", "ngay mot")) return today.plusDays(2)
        if (has(p, "mai", "ngay mai", "tomorrow")) return today.plusDays(1)
        if (has(p, "hom nay", "today", "toi nay", "chieu nay", "sang nay")) return today
        Regex("ngay\\s*(\\d{1,2})(?:\\s*(?:thang|/)\\s*(\\d{1,2}))?|(\\d{1,2})/(\\d{1,2})").find(p)?.let { m ->
            val d = (m.groupValues[1].ifEmpty { m.groupValues[3] }).toIntOrNull() ?: return@let
            val mo = (m.groupValues[2].ifEmpty { m.groupValues[4] }).toIntOrNull() ?: today.monthValue
            return try { LocalDate.of(today.year, mo, d).let { if (it.isBefore(today)) it.plusYears(1) else it } } catch (_: Exception) { null }
        }
        val days = listOf("thu hai" to DayOfWeek.MONDAY, "thu 2" to DayOfWeek.MONDAY, "thu ba" to DayOfWeek.TUESDAY, "thu 3" to DayOfWeek.TUESDAY,
            "thu tu" to DayOfWeek.WEDNESDAY, "thu 4" to DayOfWeek.WEDNESDAY, "thu nam" to DayOfWeek.THURSDAY, "thu 5" to DayOfWeek.THURSDAY,
            "thu sau" to DayOfWeek.FRIDAY, "thu 6" to DayOfWeek.FRIDAY, "thu bay" to DayOfWeek.SATURDAY, "thu 7" to DayOfWeek.SATURDAY,
            "chu nhat" to DayOfWeek.SUNDAY, "cn" to DayOfWeek.SUNDAY)
        for ((w, d) in days) if (has(p, w)) return today.with(TemporalAdjusters.nextOrSame(d)).let { if (has(p, "tuan sau", "tuan toi")) it.plusWeeks(1) else it }
        return null
    }

    private fun phone(p: String) = Regex("(?<!\\d)(\\+?\\d[\\d .-]{7,}\\d)").find(p)?.groupValues?.get(1)?.replace(Regex("[ .-]"), "")

    private val FILLERS = Regex("^(?:(?:cho|giup|dum|ho|giùm|voi|nhe|nha|di|toi|minh|em|anh|chi|ban|la|rang|:|,|-)\\s+)+")
    /** Cắt phần nội dung sau mốc (giữ chữ gốc có dấu), bỏ các từ đệm đầu câu. */
    private fun contentAfter(text: String, p: String, from: Int): String {
        var start = from.coerceIn(0, text.length)
        // Ưu tiên nội dung sau dấu ":" hoặc " là " / " rằng " / "nội dung".
        Regex(":|(?<=\\s)(la|rang|noi dung(?: la)?|that|saying)(?=\\s)").find(p, start)?.let { start = it.range.last + 1 }
        var rest = p.substring(start)
        while (true) {
            val m = FILLERS.find(rest) ?: break
            if (m.range.last < 0) break
            start += m.range.last + 1; rest = p.substring(start)
        }
        return text.substring(start).trim().trimEnd('.', '!', '?')
    }

    // ---------- Ý định đang chờ bổ sung ----------
    private var pending: String? = null
    private var pendingData: String = ""
    private var pendingAt = 0L
    private fun ask(intent: String, question: String, data: String = ""): String {
        pending = intent; pendingData = data; pendingAt = SystemClock.elapsedRealtime(); return question
    }

    fun handle(context: Context, original: String, vietnamese: Boolean): String? {
        val text = original.trim()
        val p = plain(text)
        fun t(vi: String, en: String) = if (vietnamese) vi else en
        fun act(name: String, args: Map<String, Any?>) = ActionHandler.run(context, name, args)
        fun say(r: Map<String, Any>) = r["message"] as? String ?: ""

        // 0) Hủy / bổ sung cho câu hỏi lại trước đó
        val waiting = pending?.takeIf { SystemClock.elapsedRealtime() - pendingAt < 90_000 }
        pending = null
        if (waiting != null) {
            if (has(p, "thoi", "huy", "khong can", "bo qua", "cancel", "never mind")) return t("Được, mình bỏ qua nhé.", "Okay, cancelled.")
            when (waiting) {
                "alarm" -> parseTime(p)?.let { return say(act("set_alarm", mapOf("hour" to it.hour, "minute" to it.minute, "label" to ""))) }
                "timer" -> parseSeconds(p)?.let { return say(act("set_timer", mapOf("seconds" to it, "label" to ""))) }
                "call" -> phone(p)?.let { return say(act("dial_phone", mapOf("phone_number" to it))) }
                "sms_number" -> phone(p)?.let { return say(act("compose_sms", mapOf("phone_number" to it, "message" to pendingData))) }
                "note" -> if (text.length >= 2) return noteSave(context, text, vietnamese)
                "map" -> if (text.length >= 2) return say(act("open_map", mapOf("place" to text)))
            }
        }

        val aiLike = AI_MARKERS.any { has(p, it) }

        // 1) Giờ / ngày
        if (has(p, "may gio roi", "bay gio la may gio", "bay gio may gio", "gio la may gio", "what time is it", "whats the time")) {
            val n = LocalDateTime.now(); return t("Bây giờ là ${n.hour} giờ ${n.minute} phút.", "It's %d:%02d.".format(n.hour, n.minute))
        }
        if (Regex("hom nay (la )?(ngay|thu) (may|bao nhieu|gi)|what day is|whats the date|what is the date").containsMatchIn(p)) {
            val n = LocalDate.now()
            val thu = listOf("thứ Hai", "thứ Ba", "thứ Tư", "thứ Năm", "thứ Sáu", "thứ Bảy", "Chủ nhật")[n.dayOfWeek.value - 1]
            return t("Hôm nay là $thu, ngày ${n.dayOfMonth} tháng ${n.monthValue} năm ${n.year}.", "Today is ${n.dayOfWeek.name.lowercase()}, $n.")
        }

        // 2) Tin nhắn (đặt trước ghi chú: "ghi giúp tôi tin nhắn" là soạn tin)
        find(p, "tin nhan", "nhan tin", "soan tin", "sms", "text message", "send a text", "message")?.let { r ->
            if (aiLike && !has(p, "gui", "nhan cho", "send")) return@let
            val number = phone(p)
            val body = contentAfter(text, p, r.last + 1).let { b -> number?.let { n -> b.replace(Regex("\\+?" + n.toCharArray().joinToString("[ .-]?")), "").trim() } ?: b }
                .removePrefix("cho").trim()
            if (number == null && body.isBlank()) return say(act("compose_sms", mapOf("phone_number" to "", "message" to "")))
            if (number == null) return ask("sms_number", t("Bạn muốn gửi cho số nào? Mình chưa đọc được danh bạ. Nói \"thôi\" nếu muốn bỏ qua.", "Which number? I can't read contacts yet. Say \"cancel\" to skip."), body)
            return say(act("compose_sms", mapOf("phone_number" to number, "message" to body)))
        }

        // 3) Gọi điện
        if (has(p, "goi dien", "goi cho", "goi so", "quay so", "call", "dial") || Regex("^goi\\s").containsMatchIn(p)) {
            if (!(aiLike && phone(p) == null)) {
                val number = phone(p) ?: return ask("call", t("Bạn đọc số điện thoại giúp mình nhé, mình chưa đọc được danh bạ.", "Please tell me the number; I can't read contacts yet."))
                return say(act("dial_phone", mapOf("phone_number" to number)))
            }
        }

        // 4) Ghi chú
        if (has(p, "doc ghi chu", "xem ghi chu", "mo lai ghi chu", "liet ke ghi chu", "cac ghi chu", "nhung ghi chu", "ghi chu cua toi",
                "read my notes", "show my notes", "list notes", "my notes")) {
            @Suppress("UNCHECKED_CAST") val notes = (act("list_notes", emptyMap())["notes"] as? List<String>).orEmpty()
            return if (notes.isEmpty()) t("Bạn chưa có ghi chú nào.", "You have no notes yet.")
            else t("Ghi chú gần nhất: ", "Recent notes: ") + notes.takeLast(5).joinToString("; ") { it.substringAfter(": ") } + "."
        }
        find(p, "ghi chu", "ghi lai", "ghi nho", "ghi giup", "ghi dum", "nho giup", "nho dum", "nho ho", "luu lai", "so tay", "take a note", "note that", "make a note", "jot down")?.let { r ->
            if (aiLike && !has(p, "ghi chu", "note")) return@let
            if (has(p, "bao thuc", "hen gio", "lich hop")) return@let
            var from = r.last + 1
            find(p.substring(from), "viet", "ghi", "rang", "la")?.let { v -> if (v.first < 25) from += v.last + 1 }
            val content = contentAfter(text, p, from)
            return if (content.length >= 2) noteSave(context, content, vietnamese)
            else ask("note", t("Bạn muốn ghi chú nội dung gì?", "What should I note?"))
        }

        // 5) Báo thức
        if (has(p, "bao thuc", "danh thuc", "goi day", "dat chuong", "alarm", "wake me")) {
            val time = parseTime(p) ?: return ask("alarm", t("Bạn muốn đặt báo thức lúc mấy giờ?", "What time should the alarm be?"))
            return say(act("set_alarm", mapOf("hour" to time.hour, "minute" to time.minute, "label" to "")))
        }

        // 6) Hẹn giờ
        if (has(p, "hen gio", "dem nguoc", "bam gio", "timer", "countdown") || Regex("nhac (toi|minh|em)? ?sau").containsMatchIn(p)) {
            val s = parseSeconds(p) ?: return ask("timer", t("Bạn muốn hẹn giờ bao lâu?", "How long should the timer be?"))
            return say(act("set_timer", mapOf("seconds" to s, "label" to "")))
        }

        // 7) Đèn pin / âm lượng / cài đặt nhanh
        if (has(p, "den pin", "flashlight", "torch")) {
            val on = !has(p, "tat", "off", "turn off")
            return say(act("flashlight", mapOf("on" to on)))
        }
        if (has(p, "am luong", "volume", "to len", "im lang", "tat tieng", "bat tieng", "mute", "unmute")) {
            val dir = when { has(p, "tang", "to len", "lon", "up", "louder") -> "up"; has(p, "giam", "nho", "down", "quieter") -> "down"
                has(p, "im lang", "tat tieng", "mute") -> "mute"; has(p, "bat tieng", "unmute") -> "unmute"; else -> "" }
            if (dir.isNotEmpty()) return say(act("volume", mapOf("direction" to dir)))
        }
        val settings = listOf(listOf("wifi", "wi fi", "mang khong day") to "wifi", listOf("bluetooth", "blu tooth") to "bluetooth",
            listOf("do sang", "man hinh", "brightness", "display") to "display", listOf("pin", "battery") to "battery",
            listOf("am thanh", "chuong", "sound") to "sound", listOf("vi tri", "dinh vi", "location", "gps") to "location",
            listOf("tai khoan", "accounts") to "accounts", listOf("ung dung", "apps") to "apps")
        if (has(p, "cai dat", "thiet lap", "setting", "settings") || (has(p, "mo", "open", "bat", "tat") && settings.any { (k, _) -> k.any { has(p, it) } } && !has(p, "den pin"))) {
            val section = settings.firstOrNull { (k, _) -> k.any { has(p, it) } }?.second ?: "main"
            return say(act("open_settings", mapOf("section" to section)))
        }

        // 8) Chỉ đường / bản đồ
        find(p, "chi duong", "duong den", "duong toi", "duong di", "dan duong", "ban do", "navigate", "directions", "how do i get to")?.let { r ->
            val place = contentAfter(text, p, r.last + 1).replace(Regex("^(đến|tới|về|to|ở)\\s+", RegexOption.IGNORE_CASE), "").trim()
            return if (place.length >= 2) say(act("open_map", mapOf("place" to place))) else ask("map", t("Bạn muốn đi đến đâu?", "Where do you want to go?"))
        }

        // 9) Lịch: một sự kiện đơn giản (lịch trình nhiều buổi -> AI)
        if (!aiLike && has(p, "them lich", "dat lich", "tao lich", "lich hop", "cuoc hen", "hen gap", "su kien", "add event", "add a meeting")) {
            val date = parseDate(p) ?: LocalDate.now()
            val time = parseTime(p)
            if (time != null) {
                var title = text
                listOf("thêm lịch", "đặt lịch", "tạo lịch", "thêm", "đặt", "tạo", "giúp tôi", "cho tôi", "vào lịch", "lúc", "vào").forEach {
                    title = title.replace(Regex("\\b${Regex.escape(it)}\\b", RegexOption.IGNORE_CASE), " ")
                }
                title = title.replace(Regex("\\d{1,2}\\s*(giờ|h|:)\\s*\\d{0,2}\\s*(phút)?|sáng|trưa|chiều|tối|ngày mai|mai|hôm nay|ngày kia|thứ\\s*\\S+|chủ nhật|tuần sau", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("\\s+"), " ").trim().ifEmpty { t("Sự kiện", "Event") }
                val start = LocalDateTime.of(date, time)
                return say(act("create_calendar_event", mapOf("title" to title.replaceFirstChar { it.uppercase() },
                    "start" to start.toString(), "end" to start.plusHours(1).toString(), "location" to "", "description" to "")))
            }
        }

        // 10) YouTube / tìm kiếm web
        if (has(p, "youtube")) {
            val q = text.replace(Regex("(?i)you\\s*tube"), " ")
                .replace(Regex("(?i)(^|\\s)(mở|mo|phát|bật|nghe|xem|tìm|tìm kiếm|play|open|search|nhạc|bài hát|bài|video|clip|trên|on|ở|giúp tôi|cho tôi|giúp|giùm|cho|tôi|mình|đi|nhé|nha|hãy)(?=\\s|$)"), " ")
                .replace(Regex("\\s+"), " ").trim()
            return if (q.length >= 2) say(act("search_youtube", mapOf("query" to q))) else say(act("open_app", mapOf("app_name" to "YouTube")))
        }
        find(p, "tim tren mang", "tim tren google", "tra google", "tim google", "google giup", "search google for", "search the web for", "tra cuu")?.let { r ->
            val q = contentAfter(text, p, r.last + 1)
            if (q.length >= 2) return say(act("search_web", mapOf("query" to q)))
        }

        // 11) Mở ứng dụng
        Regex("^(?:(?:hay|ban|lam on|please|ok|nay)\\s+)?(?:mo|vao|khoi dong|open|launch)\\s+(?:(?:cho toi|giup toi|giup|ung dung|app|phan|muc|trang)\\s+)*(.{2,40}?)(?:\\s+(?:len|ra|di|nhe|nha|giup toi|cho toi))*$").find(p)?.let { m ->
            if (aiLike) return@let
            val key = m.groupValues[1].trim()
            val name = text.substring(m.groups[1]!!.range.first, m.groups[1]!!.range.first + key.length).trim()
            for (c in listOf(name) + (APP_SYNONYMS[key] ?: emptyList())) {
                val r = act("open_app", mapOf("app_name" to c)); if (r["ok"] == true) return say(r)
            }
            return t("Mình không tìm thấy ứng dụng \"$name\" trên máy.", "I couldn't find an app called \"$name\".")
        }
        return null // -> AI
    }

    private fun noteSave(context: Context, content: String, vietnamese: Boolean): String {
        val r = ActionHandler.run(context, "save_note", mapOf("text" to content))
        return if (r["ok"] == true) (if (vietnamese) "Đã ghi chú: $content." else "Noted: $content.") else (r["message"] as? String ?: "")
    }

    private val APP_SYNONYMS = mapOf(
        "tin nhan" to listOf("Messages", "Messaging"), "danh ba" to listOf("Contacts"), "dien thoai" to listOf("Phone"),
        "may anh" to listOf("Camera"), "chup anh" to listOf("Camera"), "cai dat" to listOf("Settings"), "dong ho" to listOf("Clock"),
        "lich" to listOf("Calendar"), "anh" to listOf("Photos", "Gallery"), "thu vien anh" to listOf("Photos", "Gallery"),
        "ban do" to listOf("Maps"), "trinh duyet" to listOf("Chrome"), "cua hang" to listOf("Play Store"), "nhac" to listOf("YouTube Music"),
        "email" to listOf("Gmail"), "thu" to listOf("Gmail"), "may tinh" to listOf("Calculator"), "ghi am" to listOf("Recorder"),
        "tep" to listOf("Files"), "file" to listOf("Files"), "zalo" to listOf("Zalo"), "facebook" to listOf("Facebook"), "fb" to listOf("Facebook"),
    )
}
