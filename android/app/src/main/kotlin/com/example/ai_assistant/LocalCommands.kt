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
    /** Dùng cho kiểm thử: thay việc thực thi thật (mở app, đặt báo thức...) bằng hàm ghi lại. */
    internal var executor: ((String, Map<String, Any?>) -> Map<String, Any>)? = null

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
        "ke hoach", "len lich hoc", "len lich lam", "sap xep lich", "lap lich", "on thi", "giai bai",
        "huong dan", "cach nao", "bang cach nao", "lam sao", "lam the nao", "cach lam", "cach cai", "why", "how to", "how do", "what is", "who is", "explain", "summarize", "translate", "compare", "write an", "write a", "plan my", "schedule my")

    // ---------- Số / giờ / thời lượng ----------
    private val WORD_NUM = mapOf("mot" to 1, "hai" to 2, "ba" to 3, "bon" to 4, "nam" to 5, "sau" to 6, "bay" to 7,
        "tam" to 8, "chin" to 9, "muoi" to 10, "muoi mot" to 11, "muoi hai" to 12, "muoi lam" to 15, "hai muoi" to 20,
        "ba muoi" to 30, "bon muoi" to 40, "nam muoi" to 50, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "fifteen" to 15,
        "twenty" to 20, "thirty" to 30)
    private val N = "(\\d{1,3}|" + WORD_NUM.keys.sortedByDescending { it.length }.joinToString("|") + ")"
    private fun num(s: String?) = s?.trim()?.let { it.toIntOrNull() ?: WORD_NUM[it] }

    internal fun parseTime(p: String): LocalTime? {
        val m = Regex("(?<![\\d/])$N\\s*(?:gio|h|:|o'?clock)\\s*(ruoi|kem\\s*$N|$N)?\\s*(?:phut)?\\s*(sang|trua|chieu|toi|dem|am|pm)?(?![\\d/])").find(p)
            ?: Regex("(?<![\\d/])$N\\s*(am|pm)").find(p)?.let { mm ->
                return fix(num(mm.groupValues[1]) ?: return null, 0, mm.groupValues[2])
            } ?: Regex("(?<![\\d/])$N\\s+ruoi(?:\\s*(sang|trua|chieu|toi|dem))?(?![a-z0-9])").find(p)?.let { mm ->
                return fix(num(mm.groupValues[1]) ?: return null, 30, mm.groupValues[2])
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

    internal fun parseSeconds(p: String): Int? {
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

    internal fun parseDate(p: String): LocalDate? {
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
    /** Từ đệm có dấu: tránh nhầm "hồ"/"hộ", "tối"/"tôi" khi đã bỏ dấu. */
    private val FILLERS_VI = Regex("^(?:(?:cho|giúp|dùm|hộ|giùm|với|nhé|nha|đi|tôi|mình|em|anh|chị|bạn|là|rằng|:|,|-)\\s+)+")
    /** Chọn bộ từ đệm: câu có dấu thì so trên chữ gốc, câu gõ không dấu thì so trên chữ đã bỏ dấu. */
    private fun fillerSource(text: String, p: String): Pair<String, Regex> {
        val low = text.lowercase()
        return if (low.length == p.length && low != p) low to FILLERS_VI else p to FILLERS
    }
    /** Cắt phần nội dung sau mốc (giữ chữ gốc có dấu), bỏ các từ đệm đầu câu. */
    private fun contentAfter(text: String, p: String, from: Int): String {
        var start = from.coerceIn(0, text.length)
        // Cắt sau ":" / "là" / "rằng" / "nội dung" chỉ khi phía trước toàn là từ đệm
        // ("ghi chú là mua sữa" -> "mua sữa"; nhưng "nhớ số phòng là 302" giữ nguyên "số phòng là 302").
        Regex(":|(?<=\\s|^)(la|rang|noi dung(?: la)?|that|saying)(?=\\s)").find(p, start)?.let { m ->
            val (src0, fl0) = fillerSource(text, p)
            val before = src0.substring(start, m.range.first).trim()
            if (before.isEmpty() || fl0.replace("$before ", "").isBlank()) start = m.range.last + 1
        }
        while (start < p.length && (p[start].isWhitespace() || p[start] == ',')) start++
        val (src, fl) = fillerSource(text, p)
        var rest = src.substring(start)
        while (true) {
            val m = fl.find(rest) ?: break
            start += m.range.last + 1; rest = src.substring(start)
        }
        return text.substring(start).trim().trimEnd('.', '!', '?')
    }

    /** Bỏ các cụm chỉ thời gian khỏi câu gốc để lấy nội dung lời nhắc / việc. */
    internal fun stripTime(s: String): String = s
        .replace(Regex("(?i)\\b(sau|trong)\\s+(\\d+|nửa)\\s*(tiếng|giờ|phút|giây)(\\s*rưỡi)?(\\s*\\d+\\s*phút)?"), " ")
        .replace(Regex("(?i)(lúc|vào lúc|vào|khoảng)?\\s*\\d{1,2}\\s*(giờ|h|:)\\s*(\\d{1,2}|rưỡi|kém\\s*\\d+)?\\s*(phút)?"), " ")
        .replace(Regex("(?i)\\b\\d{1,2}\\s*(am|pm)\\b"), " ")
        .replace(Regex("(?i)(ngày mai|ngày kia|ngày mốt|hôm nay|tối nay|chiều nay|sáng nay|tuần sau|tuần tới|chủ nhật|thứ\\s*(hai|ba|tư|năm|sáu|bảy|\\d))"), " ")
        .replace(Regex("(?i)(?<=^|\\s)(mai|sáng|trưa|chiều|tối|đêm|ngày\\s*\\d{1,2}(\\s*(tháng|/)\\s*\\d{1,2})?)(?=\\s|$|[,.])"), " ")
        .replace(Regex("\\s+"), " ").trim()
    internal fun cleanLead(s: String): String = s
        .replace(Regex("(?i)^((hãy|giúp|giùm|hộ|cho|tôi|mình|em|anh|chị|là|rằng|để|phải|việc|về|nhé|nha|với|:|,|-)\\s+)+"), "")
        .replace(Regex("(?i)\\s+(nhé|nha|nhé bạn|giúp tôi|giùm tôi|với)$"), "").trim().trimEnd('.', '!', '?', ',')

    /** Kiểu lặp lại của lời nhắc: "daily", "weekdays", "weekly" hoặc "" (một lần). */
    internal fun repeatKind(p: String): String = when {
        has(p, "ngay lam viec", "cac ngay trong tuan", "thu hai den thu sau", "thu 2 den thu 6", "weekdays", "every weekday") -> "weekdays"
        has(p, "hang tuan", "moi tuan", "every week", "weekly") ||
            Regex("moi (thu (hai|ba|tu|nam|sau|bay|[2-7])|chu nhat)|every (monday|tuesday|wednesday|thursday|friday|saturday|sunday)").containsMatchIn(p) -> "weekly"
        has(p, "moi ngay", "hang ngay", "moi sang", "moi trua", "moi chieu", "moi toi", "moi dem", "every day", "everyday", "daily",
            "every morning", "every evening", "every night") -> "daily"
        else -> ""
    }
    /** Bỏ cụm chỉ sự lặp lại khỏi nội dung lời nhắc (giữ chữ có dấu). */
    internal fun stripRepeat(s: String): String = s
        .replace(Regex("(?i)(vào\\s+)?(các ngày trong tuần|ngày làm việc|(từ\\s+)?thứ\\s*(hai|2)\\s+đến\\s+thứ\\s*(sáu|6))"), " ")
        .replace(Regex("(?i)(vào\\s+)?mỗi\\s+(thứ\\s*(hai|ba|tư|năm|sáu|bảy|[2-7])|chủ nhật)"), " ")
        .replace(Regex("(?i)(vào\\s+)?(mỗi|hàng|hằng)\\s+(ngày|tuần|sáng|trưa|chiều|tối|đêm)"), " ")
        .replace(Regex("(?i)\\b(every\\s+(day|week|weekday|morning|evening|night|monday|tuesday|wednesday|thursday|friday|saturday|sunday)|everyday|daily|weekly|on weekdays|weekdays)\\b"), " ")
        .replace(Regex("\\s+"), " ").trim()
    /** Đưa thời điểm nhắc lặp lại về lần gần nhất trong tương lai, đúng kiểu lặp. */
    internal fun alignRepeat(at: Long, repeat: String, time: LocalTime?): Long {
        val zone = java.time.ZoneId.systemDefault()
        var t = java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDateTime()
        // Hằng ngày / ngày làm việc: tính từ hôm nay theo giờ đã nói (bỏ qua "thứ hai" trong "thứ hai đến thứ sáu").
        if (time != null && (repeat == "daily" || repeat == "weekdays")) t = LocalDate.now().atTime(time)
        val now = LocalDateTime.now()
        while (!t.isAfter(now)) t = if (repeat == "weekly") t.plusWeeks(1) else t.plusDays(1)
        if (repeat == "weekdays") while (t.dayOfWeek.value >= 6) t = t.plusDays(1)
        return t.atZone(zone).toInstant().toEpochMilli()
    }

    /** Thời điểm nhắc từ câu nói: "sau 10 phút", "8 giờ tối", "mai 7 giờ"... */
    internal fun reminderTime(p: String): Long? {
        val zone = java.time.ZoneId.systemDefault()
        if (Regex("\\b(sau|trong|in)\\b").containsMatchIn(p)) parseSeconds(p)?.let { return System.currentTimeMillis() + it * 1000L }
        val time = parseTime(p) ?: return null
        val date = parseDate(p)
        var at = LocalDateTime.of(date ?: LocalDate.now(), time)
        if (date == null && at.isBefore(LocalDateTime.now())) at = at.plusDays(1)
        return at.atZone(zone).toInstant().toEpochMilli()
    }

    private fun dayRange(p: String): Pair<LocalDate, String>? = when {
        has(p, "ngay kia", "ngay mot") -> LocalDate.now().plusDays(2) to "ngày kia"
        has(p, "mai", "ngay mai", "tomorrow") -> LocalDate.now().plusDays(1) to "ngày mai"
        has(p, "hom nay", "today") -> LocalDate.now() to "hôm nay"
        else -> null
    }

    // ---------- Ý định đang chờ bổ sung ----------
    private var pending: String? = null
    private var pendingData: String = ""
    private var pendingAt = 0L
    private var pendingRepeat = ""
    private fun ask(intent: String, question: String, data: String = ""): String {
        pending = intent; pendingData = data; pendingAt = SystemClock.elapsedRealtime(); return question
    }

    fun handle(context: Context, original: String, vietnamese: Boolean): String? {
        val text = original.trim()
        val p = plain(text)
        fun t(vi: String, en: String) = if (vietnamese) vi else en
        fun act(name: String, args: Map<String, Any?>) = executor?.invoke(name, args) ?: ActionHandler.run(context, name, args)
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
                "reminder_time" -> reminderTime(p)?.let { val r = pendingRepeat.ifEmpty { repeatKind(p) }
                    return saveReminder(context, pendingData, if (r.isEmpty()) it else alignRepeat(it, r, parseTime(p)), vietnamese, r) }
                "reminder_text" -> if (text.length >= 2) return saveReminder(context, cleanLead(stripRepeat(text)), pendingData.toLong(), vietnamese, pendingRepeat)
                "todo" -> if (text.length >= 2) return todoAdd(context, cleanLead(text), vietnamese)
                "call_pick", "sms_pick" -> {
                    // Chọn theo số thứ tự ("số 2", "người thứ hai") hoặc theo tên.
                    val options = pendingData.split("\n").map { it.split("|") }.filter { it.size >= 2 }
                    val idx = Regex("\\b(\\d)\\b").find(p)?.groupValues?.get(1)?.toIntOrNull()
                        ?: listOf("mot", "hai", "ba", "bon", "nam").indexOfFirst { has(p, "thu $it", "so $it", "nguoi $it") }.let { if (it >= 0) it + 1 else null }
                    val chosen = idx?.let { options.getOrNull(it - 1) } ?: options.firstOrNull { plain(it[0]).contains(p) || p.contains(plain(it[0])) }
                    if (chosen != null) {
                        return if (waiting == "call_pick") say(act("dial_phone", mapOf("phone_number" to chosen[1])))
                        else say(act("compose_sms", mapOf("phone_number" to chosen[1], "message" to chosen.getOrElse(2) { "" })))
                    }
                }
                "map" -> if (text.length >= 2) return say(act("open_map", mapOf("place" to text)))
            }
        }

        val aiLike = AI_MARKERS.any { has(p, it) }

        // 0b) Chế độ một câu lệnh (ngủ / làm việc / buổi sáng)
        if (!aiLike) routine(context, p, vietnamese, ::act)?.let { return it }

        // 1) Giờ / ngày
        if (has(p, "may gio roi", "bay gio la may gio", "bay gio may gio", "gio la may gio", "what time is it", "whats the time")) {
            val n = LocalDateTime.now(); return t("Bây giờ là ${n.hour} giờ ${n.minute} phút.", "It's %d:%02d.".format(n.hour, n.minute))
        }
        if (Regex("hom nay (la )?(ngay|thu) (may|bao nhieu|gi)|what day is|whats the date|what is the date").containsMatchIn(p)) {
            val n = LocalDate.now()
            val thu = listOf("thứ Hai", "thứ Ba", "thứ Tư", "thứ Năm", "thứ Sáu", "thứ Bảy", "Chủ nhật")[n.dayOfWeek.value - 1]
            return t("Hôm nay là $thu, ngày ${n.dayOfMonth} tháng ${n.monthValue} năm ${n.year}.", "Today is ${n.dayOfWeek.name.lowercase()}, $n.")
        }

        // 1b) Máy tính
        if (!has(p, "bao thuc", "hen gio", "nhac")) Calculator.tryEvaluate(p)?.let { return t("Kết quả là $it.", "The result is $it.") }

        // 1c) Pin
        if (has(p, "pin con", "con bao nhieu pin", "phan tram pin", "muc pin", "pin bao nhieu", "pin dang", "battery level", "how much battery")) {
            return say(act("battery", emptyMap()))
        }

        // 1d) Điều khiển nhạc đang phát
        if (has(p, "nhac", "bai hat", "music", "song", "bai")) {
            val action = when {
                has(p, "bai tiep", "bai sau", "chuyen bai", "next song", "next track", "skip") -> "next"
                has(p, "bai truoc", "quay lai bai", "previous song", "previous track") -> "previous"
                has(p, "dung nhac", "tam dung", "ngung nhac", "tat nhac", "pause", "stop the music") -> "pause"
                has(p, "phat tiep", "tiep tuc phat", "bat lai nhac", "resume", "continue playing") -> "play"
                else -> null
            }
            if (action != null) return say(act("media", mapOf("action" to action)))
        }

        // 1e) Tóm tắt ngày: lịch + lời nhắc + việc cần làm
        if (has(p, "co gi", "co lich gi", "lich hom nay", "lich ngay mai", "lich cua toi", "tom tat ngay", "ke hoach hom nay", "what's on", "whats on", "my day", "briefing")
            && (dayRange(p) != null || has(p, "lich cua toi", "my day", "briefing")) && !has(p, "tin tuc", "news", "the gioi", "moi nhat")) {
            return briefing(context, dayRange(p) ?: (LocalDate.now() to "hôm nay"), vietnamese)
        }

        // 1f) Lời nhắc
        if (has(p, "xem nhac nho", "cac loi nhac", "danh sach nhac", "loi nhac cua toi", "nhung loi nhac", "my reminders", "list reminders")) {
            val list = PersonalStore.reminders(context).filter { it.getLong("at") > System.currentTimeMillis() }
            return if (list.isEmpty()) t("Bạn chưa có lời nhắc nào sắp tới.", "No upcoming reminders.")
            else t("Bạn có ${list.size} lời nhắc: ", "You have ${list.size} reminders: ") +
                list.take(5).joinToString("; ") { "${it.getString("text")} lúc ${PersonalStore.fmt(it.getLong("at"))}" } + "."
        }
        if (has(p, "huy nhac", "xoa nhac", "bo nhac", "xoa loi nhac", "huy loi nhac", "cancel reminder", "delete reminder")) {
            val list = PersonalStore.reminders(context)
            val all = has(p, "tat ca", "het", "all")
            val hit = if (all) list else list.filter { r -> plain(r.getString("text")).split(' ').filter { it.length > 2 }.any { has(p, it) } }
            if (hit.isEmpty()) return t("Mình không tìm thấy lời nhắc đó. Bạn có thể xóa trong tab Việc của tôi.", "I couldn't find that reminder; you can delete it in My tasks.")
            hit.forEach { PersonalStore.deleteReminder(context, it.getLong("id")) }
            return t("Đã hủy ${hit.size} lời nhắc.", "Cancelled ${hit.size} reminder(s).")
        }
        find(p, "nhac toi", "nhac minh", "nhac em", "nhac anh", "nhac chi", "nhac nho", "nho nhac", "dat loi nhac", "tao loi nhac", "remind me", "set a reminder")?.let { r ->
            if (aiLike) return@let
            val repeat = repeatKind(p)
            val at = reminderTime(p)?.let { if (repeat.isEmpty()) it else alignRepeat(it, repeat, parseTime(p)) }
            val content = cleanLead(stripTime(stripRepeat(text.substring(minOf(text.length, r.last + 1)))))
            pendingRepeat = repeat
            if (at == null) return ask("reminder_time", t("Bạn muốn mình nhắc lúc nào? Ví dụ: 8 giờ tối, hoặc sau 15 phút.", "When should I remind you? E.g. 8 pm, or in 15 minutes."), content.ifEmpty { "Lời nhắc" })
            if (content.length < 2) return ask("reminder_text", t("Nhắc bạn việc gì?", "What should I remind you about?"), at.toString())
            return saveReminder(context, content, at, vietnamese, repeat)
        }

        // 1g) Việc cần làm
        if (has(p, "danh sach viec", "viec can lam", "con viec gi", "co viec gi", "nhung viec", "cac viec", "my tasks", "to do list", "todo list", "my to do")
            && !has(p, "them", "add")) {
            val open = PersonalStore.todos(context).filter { !it.getBoolean("done") }
            return if (open.isEmpty()) t("Bạn không còn việc nào cần làm.", "Nothing left on your list.")
            else t("Bạn còn ${open.size} việc: ", "You have ${open.size} tasks: ") +
                open.take(7).mapIndexed { i, o -> "${i + 1}. ${o.getString("text")}" }.joinToString("; ") + "."
        }
        find(p, "xong viec", "da xong", "lam xong", "hoan thanh", "danh dau xong", "xoa viec", "bo viec", "mark done", "completed", "finished")?.let { r ->
            if (aiLike) return@let
            val open = PersonalStore.todos(context).filter { !it.getBoolean("done") }
            if (open.isEmpty()) return@let
            val delete = has(p, "xoa viec", "bo viec")
            val idx = Regex("\\b(?:so|viec|thu)?\\s*(\\d{1,2})\\b").find(p.substring(r.first))?.groupValues?.get(1)?.toIntOrNull()
            val target = idx?.let { open.getOrNull(it - 1) } ?: open.firstOrNull { o ->
                plain(o.getString("text")).split(' ').filter { it.length > 2 }.let { w -> w.isNotEmpty() && w.count { has(p, it) } * 2 >= w.size }
            } ?: return t("Việc nào vậy bạn? Nói số thứ tự, ví dụ \"xong việc 2\".", "Which task? Say its number, e.g. \"done task 2\".")
            PersonalStore.updateTodo(context, target.getLong("id"), done = if (delete) null else true, delete = delete)
            return t(if (delete) "Đã xóa việc: ${target.getString("text")}." else "Tuyệt! Đã đánh dấu xong: ${target.getString("text")}.",
                if (delete) "Deleted: ${target.getString("text")}." else "Done: ${target.getString("text")}.")
        }
        find(p, "them viec", "them vao danh sach", "them cong viec", "viec can lam la", "can phai lam", "nho lam", "add task", "add to my list", "add to do")?.let { r ->
            if (aiLike) return@let
            val content = cleanLead(text.substring(minOf(text.length, r.last + 1)).replace(Regex("(?i)^\\s*(việc|công việc|cần làm|vào danh sách( việc)?)\\s*"), ""))
            return if (content.length >= 2) todoAdd(context, content, vietnamese) else ask("todo", t("Bạn muốn thêm việc gì?", "What task should I add?"))
        }

        // 2) Tin nhắn (đặt trước ghi chú: "ghi giúp tôi tin nhắn" là soạn tin)
        val noteFirst = has(p, "ghi chu", "ghi lai", "ghi nho", "nho giup", "nho gium", "nho dum", "them viec", "nhac toi", "nhac minh")
        (find(p, "tin nhan", "nhan tin", "nhan cho", "soan tin", "sms", "text message", "send a text", "message")
            ?: Regex("^(?:hay |ban |lam on )?nhan(?= )").find(p)?.range)?.let { r ->
            if (aiLike && !has(p, "gui", "nhan cho", "send")) return@let
            if (noteFirst && !has(p, "ghi giup", "ghi gium", "ghi dum")) return@let
            val number = phone(p)
            val numberEnd = Regex("(?<!\\d)\\+?\\d[\\d .-]{7,}\\d").find(p)?.range?.last?.plus(1)
            val body = contentAfter(text, p, maxOf(r.last + 1, numberEnd ?: 0))
                .let { if (number == null) it.replace(Regex("(?i)^(cho|tới|đến)\\s+"), "") else it }.trim()
            if (number == null && body.isBlank()) {
                if (Regex("^(?:mo|vao|open)\\b").containsMatchIn(p)) return@let // "vào tin nhắn" = mở app Tin nhắn
                return say(act("compose_sms", mapOf("phone_number" to "", "message" to "")))
            }
            if (number == null) {
                // "nhắn cho Nam là mai họp" -> tìm Nam trong danh bạ
                val m = Regex("(?:cho|toi|den|to)\\s+(.+?)(?:\\s+(?:la|rang|noi dung|that|saying)\\b|:|$)").find(p, r.last + 1)
                val who = m?.let { text.substring(it.groups[1]!!.range.first, it.groups[1]!!.range.last + 1).trim() }
                val msgBody = m?.let { contentAfter(text, p, it.groups[1]!!.range.last + 1) } ?: body
                if (!who.isNullOrBlank()) {
                    if (!Contacts.granted(context)) return t("Để nhắn theo tên, hãy cấp quyền Danh bạ trong tab Điều khiển. Hoặc đọc số điện thoại giúp mình.", "To text by name, allow Contacts in Controls, or tell me the number.")
                    val found = Contacts.find(context, who)
                    if (found.size == 1) return say(act("compose_sms", mapOf("phone_number" to found[0].number, "message" to msgBody)))
                    if (found.size > 1) return ask("sms_pick", t("Có ${found.size} người tên $who: ", "There are ${found.size} contacts named $who: ") +
                        found.mapIndexed { i, f -> "${i + 1}. ${f.name}" }.joinToString(", ") + t(". Bạn chọn số mấy?", ". Which one?"),
                        found.joinToString("\n") { "${it.name}|${it.number}|$msgBody" })
                    return t("Mình không thấy \"$who\" trong danh bạ. Bạn đọc số giúp mình nhé.", "I can't find \"$who\" in contacts. Please tell me the number.").also { ask("sms_number", it, msgBody) }
                }
                return ask("sms_number", t("Bạn muốn gửi cho ai? Nói tên trong danh bạ hoặc số điện thoại. Nói \"thôi\" nếu muốn bỏ qua.", "Who should I text? Say a contact name or number. Say \"cancel\" to skip."), body)
            }
            return say(act("compose_sms", mapOf("phone_number" to number, "message" to body)))
        }

        // 3) Gọi điện
        if (!noteFirst && (has(p, "goi dien", "goi cho", "goi so", "quay so", "call", "dial") || Regex("^goi\\s").containsMatchIn(p))) {
            if (!(aiLike && phone(p) == null)) {
                phone(p)?.let { return say(act("dial_phone", mapOf("phone_number" to it))) }
                val who = Regex("(?:goi dien cho|goi dien toi|goi cho|goi toi|goi|call|dial)\\s+(?:cho\\s+)?(.{2,40}?)(?:\\s+(?:nhe|nha|giup toi|di|ngay))*$").find(p)
                    ?.let { m -> text.substring(m.groups[1]!!.range.first, m.groups[1]!!.range.last + 1).trim() }
                if (who.isNullOrBlank() || has(plain(who), "dien")) return ask("call", t("Bạn muốn gọi cho ai? Nói tên trong danh bạ hoặc số điện thoại.", "Who should I call? Say a contact name or number."))
                if (!Contacts.granted(context)) return t("Để gọi theo tên, hãy cấp quyền Danh bạ trong tab Điều khiển. Hoặc đọc số điện thoại giúp mình.", "To call by name, allow Contacts in Controls, or tell me the number.")
                val found = Contacts.find(context, who)
                if (found.size == 1) return say(act("dial_phone", mapOf("phone_number" to found[0].number))).let { t("Đang mở cuộc gọi tới ${found[0].name}. Bạn bấm gọi nhé.", "Opening a call to ${found[0].name}. Tap call.") }
                if (found.size > 1) return ask("call_pick", t("Có ${found.size} người tên $who: ", "There are ${found.size} contacts named $who: ") +
                    found.mapIndexed { i, f -> "${i + 1}. ${f.name}" }.joinToString(", ") + t(". Bạn chọn số mấy?", ". Which one?"),
                    found.joinToString("\n") { "${it.name}|${it.number}" })
                return ask("call", t("Mình không thấy \"$who\" trong danh bạ. Bạn đọc số giúp mình nhé.", "I can't find \"$who\" in contacts. Please tell me the number."))
            }
        }

        // 4) Ghi chú
        if (has(p, "doc ghi chu", "xem ghi chu", "mo lai ghi chu", "liet ke ghi chu", "cac ghi chu", "nhung ghi chu", "ghi chu cua toi",
                "read my notes", "show my notes", "list notes", "my notes")) {
            @Suppress("UNCHECKED_CAST") val notes = (act("list_notes", emptyMap())["notes"] as? List<String>).orEmpty()
            return if (notes.isEmpty()) t("Bạn chưa có ghi chú nào.", "You have no notes yet.")
            else t("Ghi chú gần nhất: ", "Recent notes: ") + notes.takeLast(5).joinToString("; ") { it.substringAfter(": ") } + "."
        }
        find(p, "ghi chu", "ghi lai", "ghi nho", "ghi giup", "ghi gium", "ghi dum", "nho giup", "nho gium", "nho dum", "nho ho", "luu lai", "so tay", "take a note", "note that", "make a note", "jot down")?.let { r ->
            if (aiLike && !has(p, "ghi chu", "note")) return@let
            if (has(p, "bao thuc", "hen gio", "lich hop")) return@let
            var from = r.last + 1
            find(p.substring(from), "viet", "ghi")?.let { v -> if (v.first < 25) from += v.last + 1 }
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
        if (has(p, "hen gio", "dem nguoc", "bam gio", "timer", "countdown")) {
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
        if (!aiLike) if (has(p, "cai dat", "thiet lap", "setting", "settings") || (has(p, "mo", "open", "bat", "tat") && settings.any { (k, _) -> k.any { has(p, it) } } && !has(p, "den pin"))) {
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

    /** Một câu lệnh làm nhiều việc. Trả về null nếu không phải câu chế độ. */
    private fun routine(context: Context, p: String, vietnamese: Boolean, act: (String, Map<String, Any?>) -> Map<String, Any>): String? {
        fun t(vi: String, en: String) = if (vietnamese) vi else en
        // Câu đặt lời nhắc / ghi chú có chứa "chào buổi sáng"... thì không phải câu chế độ.
        if (has(p, "nhac toi", "nhac minh", "nhac nho", "remind me", "ghi chu", "them viec", "nhan tin", "soan tin")) return null
        val sleep = has(p, "che do ngu", "di ngu day", "toi di ngu", "minh di ngu", "em di ngu", "chuc ngu ngon", "sleep mode", "good night", "goodnight", "bedtime", "going to bed")
        val endWork = has(p, "ket thuc lam viec", "tat che do lam viec", "tat che do tap trung", "het gio lam", "nghi lam thoi", "end work", "stop focus", "focus off")
        val focusMin = Regex("tap trung(?: trong)? $N\\s*(phut|tieng|gio)|focus (?:for )?$N\\s*(minutes?|mins?|hours?)").find(p)?.let { parseSeconds(it.value) }
        val work = !endWork && (has(p, "che do lam viec", "bat dau lam viec", "vao lam viec", "che do tap trung", "work mode", "focus mode", "start work") || focusMin != null)
        val morning = has(p, "chao buoi sang", "toi thuc day roi", "minh thuc day roi", "che do buoi sang", "good morning", "morning mode")
        if (!sleep && !work && !endWork && !morning) return null

        val done = mutableListOf<String>()
        var tip = ""
        fun step(name: String, args: Map<String, Any?>, vi: String, en: String): Boolean {
            val ok = try { act(name, args)["ok"] == true } catch (_: Exception) { false }
            if (ok) done += t(vi, en)
            return ok
        }
        fun dnd(on: Boolean) {
            if (!step("dnd", mapOf("on" to on), if (on) "bật Không làm phiền" else "tắt Không làm phiền", if (on) "turned on Do Not Disturb" else "turned off Do Not Disturb") && on)
                tip = t(" Muốn mình tự bật Không làm phiền, hãy cấp quyền trong tab Điều khiển.", " To let me turn on Do Not Disturb, allow it in Controls.")
        }
        fun day(offset: Long) = try { briefing(context, if (offset == 0L) LocalDate.now() to "hôm nay" else LocalDate.now().plusDays(offset) to "ngày mai", vietnamese) } catch (_: Exception) { null }
        fun list() = if (done.isEmpty()) "" else t("Mình đã ", "I ") + done.joinToString(", ") + "."

        return when {
            sleep -> {
                step("media", mapOf("action" to "pause"), "tạm dừng nhạc", "paused the music")
                step("volume", mapOf("direction" to "low"), "giảm âm lượng nhỏ", "lowered the volume")
                dnd(true)
                parseTime(p)?.let { tm -> step("set_alarm", mapOf("hour" to tm.hour, "minute" to tm.minute, "label" to ""), "đặt báo thức ${tm.hour} giờ ${"%02d".format(tm.minute)}", "set an alarm for %d:%02d".format(tm.hour, tm.minute)) }
                listOfNotNull(t("Chúc bạn ngủ ngon!", "Good night!"), list(), day(1)).filter { it.isNotBlank() }.joinToString(" ") + tip
            }
            endWork -> {
                dnd(false)
                listOf(t("Bạn làm việc vất vả rồi, nghỉ ngơi chút nhé.", "Great work, time to rest."), list()).filter { it.isNotBlank() }.joinToString(" ")
            }
            work -> {
                step("media", mapOf("action" to "pause"), "tạm dừng nhạc", "paused the music")
                dnd(true)
                focusMin?.let { s -> step("set_timer", mapOf("seconds" to s, "label" to t("Tập trung", "Focus")), "hẹn giờ tập trung ${s / 60} phút", "started a ${s / 60}-minute focus timer") }
                listOfNotNull(t("Bắt đầu làm việc thôi!", "Let's get to work!"), list(), day(0)).filter { it.isNotBlank() }.joinToString(" ") + tip
            }
            else -> {
                dnd(false)
                val n = LocalDateTime.now()
                listOfNotNull(t("Chào buổi sáng! Bây giờ là ${n.hour} giờ ${n.minute} phút.", "Good morning! It's %d:%02d.".format(n.hour, n.minute)), list(), day(0))
                    .filter { it.isNotBlank() }.joinToString(" ")
            }
        }
    }

    private fun saveReminder(context: Context, content: String, at: Long, vietnamese: Boolean, repeat: String = ""): String {
        PersonalStore.ensureChannel(context)
        PersonalStore.addReminder(context, content.replaceFirstChar { it.uppercase() }, at, repeat)
        pendingRepeat = ""
        val again = PersonalStore.repeatLabel(repeat).let { if (it.isEmpty()) "" else if (vietnamese) ", lặp lại $it" else ", repeating ($repeat)" }
        return if (vietnamese) "Được rồi, mình sẽ nhắc bạn \"$content\" lúc ${PersonalStore.fmt(at)}$again." else "Okay, I'll remind you to \"$content\" at ${PersonalStore.fmt(at)}$again."
    }

    private fun todoAdd(context: Context, content: String, vietnamese: Boolean): String {
        PersonalStore.addTodo(context, content.replaceFirstChar { it.uppercase() })
        val count = PersonalStore.todos(context).count { !it.getBoolean("done") }
        return if (vietnamese) "Đã thêm việc: $content. Bạn đang có $count việc cần làm." else "Added: $content. You have $count open tasks."
    }

    private fun briefing(context: Context, day: Pair<LocalDate, String>, vietnamese: Boolean): String {
        val (date, label) = day
        val zone = java.time.ZoneId.systemDefault()
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli(); val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val parts = mutableListOf<String>()
        @Suppress("UNCHECKED_CAST")
        val cal = ActionHandler.run(context, "list_calendar_events", mapOf("start" to date.atStartOfDay().toString(), "end" to date.plusDays(1).atStartOfDay().toString()))
        @Suppress("UNCHECKED_CAST") val events = (cal["events"] as? List<Map<String, Any>>).orEmpty()
        if (cal["ok"] == false) parts += "chưa xem được Lịch vì chưa cấp quyền"
        else if (events.isEmpty()) parts += "không có sự kiện trong Lịch"
        else parts += "${events.size} sự kiện: " + events.take(5).joinToString(", ") { e ->
            val time = (e["start"] as? String)?.substringAfter('T')?.take(5)?.replace(":", " giờ ") ?: ""
            "${e["title"]}${if (e["all_day"] == true) " (cả ngày)" else " lúc $time"}"
        }
        val rem = PersonalStore.reminders(context).filter { it.getLong("at") in start until end && it.getLong("at") > System.currentTimeMillis() }
        if (rem.isNotEmpty()) parts += "${rem.size} lời nhắc: " + rem.take(5).joinToString(", ") { "${it.getString("text")} lúc ${PersonalStore.fmt(it.getLong("at")).substringBefore(" hôm").substringBefore(" ngày")}" }
        val todo = PersonalStore.todos(context).filter { !it.getBoolean("done") }
        if (todo.isNotEmpty()) parts += "${todo.size} việc cần làm, ví dụ: " + todo.take(3).joinToString(", ") { it.getString("text") }
        return if (vietnamese) "Lịch $label của bạn: " + parts.joinToString("; ") + "."
        else "Your ${if (label == "hôm nay") "day" else label}: " + parts.joinToString("; ") + "."
    }

    private fun noteSave(context: Context, content: String, vietnamese: Boolean): String {
        val args = mapOf<String, Any?>("text" to content)
        val r = executor?.invoke("save_note", args) ?: ActionHandler.run(context, "save_note", args)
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
