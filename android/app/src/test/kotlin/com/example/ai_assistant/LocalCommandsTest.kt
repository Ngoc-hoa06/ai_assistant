package com.example.ai_assistant

import android.content.ContextWrapper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * Kiểm thử bộ hiểu lệnh trên máy. Không thực thi thật: mọi hành động được ghi lại vào [calls].
 * Chạy: cấu hình "Kiểm thử hiểu lệnh" trong Android Studio (Gradle :app:testDebugUnitTest).
 */
class LocalCommandsTest {
    private val calls = mutableListOf<Pair<String, Map<String, Any?>>>()
    private val ctx = ContextWrapper(null)

    @Before fun setUp() {
        calls.clear()
        LocalCommands.executor = { name, args -> calls += name to args; mapOf("ok" to true, "message" to "OK:$name") }
    }
    @After fun tearDown() { LocalCommands.executor = null }

    private fun say(text: String) = LocalCommands.handle(ctx, text, true)
    private fun action(text: String): Pair<String, Map<String, Any?>> {
        calls.clear()
        val reply = say(text)
        assertNotNull("Không hiểu trên máy: \"$text\"", reply)
        assertTrue("Không gọi hành động nào: \"$text\" -> $reply", calls.isNotEmpty())
        return calls.last()
    }
    private fun assertAction(text: String, name: String, vararg expected: Pair<String, Any?>) {
        val (n, args) = action(text)
        assertEquals("Sai hành động cho \"$text\"", name, n)
        for ((k, v) in expected) assertEquals("Sai \"$k\" cho \"$text\"", v, args[k])
    }
    private fun assertAi(text: String) {
        calls.clear()
        assertNull("Lẽ ra phải chuyển cho AI: \"$text\"", say(text)); assertTrue(calls.isEmpty())
    }

    // ---------- Báo thức ----------
    @Test fun alarms() {
        assertAction("Đặt báo thức 6 giờ 30 sáng", "set_alarm", "hour" to 6, "minute" to 30)
        assertAction("đánh thức tôi lúc 6 rưỡi", "set_alarm", "hour" to 6, "minute" to 30)
        assertAction("báo thức 9 giờ tối", "set_alarm", "hour" to 21, "minute" to 0)
        assertAction("đặt chuông 7 giờ kém 15", "set_alarm", "hour" to 6, "minute" to 45)
        assertAction("set an alarm for 7 am", "set_alarm", "hour" to 7, "minute" to 0)
        assertAction("báo thức 5h45 chiều", "set_alarm", "hour" to 17, "minute" to 45)
    }
    @Test fun alarmAsksThenCompletes() {
        calls.clear()
        val q = say("đặt báo thức giúp tôi")
        assertNotNull(q); assertTrue(calls.isEmpty())
        assertAction("6 giờ sáng", "set_alarm", "hour" to 6, "minute" to 0)
    }

    // ---------- Hẹn giờ ----------
    @Test fun timers() {
        assertAction("hẹn giờ 10 phút", "set_timer", "seconds" to 600)
        assertAction("đếm ngược 1 tiếng rưỡi", "set_timer", "seconds" to 5400)
        assertAction("bấm giờ nửa tiếng", "set_timer", "seconds" to 1800)
        assertAction("đếm ngược 30 giây", "set_timer", "seconds" to 30)
        assertAction("timer 5 minutes", "set_timer", "seconds" to 300)
    }

    // ---------- Tin nhắn / gọi ----------
    @Test fun messages() {
        assertAction("ghi giúp tôi tin nhắn", "compose_sms", "phone_number" to "", "message" to "")
        assertAction("nhắn 0912345678 là tối nay đi ăn", "compose_sms", "phone_number" to "0912345678", "message" to "tối nay đi ăn")
        assertAction("soạn tin cho 0912 345 678 nội dung mai họp lúc 9 giờ", "compose_sms", "phone_number" to "0912345678", "message" to "mai họp lúc 9 giờ")
        assertAction("gọi 0912 345 678", "dial_phone", "phone_number" to "0912345678")
        assertAction("gọi điện cho số 0987654321 nhé", "dial_phone", "phone_number" to "0987654321")
    }

    // ---------- Ghi chú ----------
    @Test fun notes() {
        assertAction("mở ghi chú và viết cho tôi ngày mai mua dưa hấu", "save_note", "text" to "ngày mai mua dưa hấu")
        assertAction("ghi lại giúp tôi mua sữa", "save_note", "text" to "mua sữa")
        assertAction("ghi chú là gọi điện cho thầy", "save_note", "text" to "gọi điện cho thầy")
        assertAction("nhớ giùm tôi số phòng là 302", "save_note", "text" to "số phòng là 302")
        assertAction("đọc ghi chú", "list_notes")
    }

    // ---------- Điều khiển máy ----------
    @Test fun device() {
        assertAction("bật đèn pin", "flashlight", "on" to true)
        assertAction("tắt đèn pin đi", "flashlight", "on" to false)
        assertAction("tăng âm lượng", "volume", "direction" to "up")
        assertAction("tắt tiếng", "volume", "direction" to "mute")
        assertAction("mở cài đặt wifi", "open_settings", "section" to "wifi")
        assertAction("tắt bluetooth", "open_settings", "section" to "bluetooth")
        assertAction("dừng nhạc", "media", "action" to "pause")
        assertAction("chuyển bài tiếp theo", "media", "action" to "next")
        assertAction("pin còn bao nhiêu", "battery")
    }

    // ---------- Mở app / bản đồ / YouTube / Lịch ----------
    @Test fun appsAndNavigation() {
        assertAction("mở zalo", "open_app", "app_name" to "zalo")
        assertAction("vào tin nhắn", "open_app")
        assertAction("chỉ đường tới hồ Gươm", "open_map", "place" to "hồ Gươm")
        assertAction("phát nhạc Elysia Vale trên YouTube", "search_youtube", "query" to "Elysia Vale")
        assertAction("mở youtube", "open_app", "app_name" to "YouTube")
        val (_, args) = action("thêm lịch họp 3 giờ chiều mai")
        assertEquals(LocalDate.now().plusDays(1).atTime(15, 0).toString(), args["start"])
        assertEquals("Họp", args["title"])
    }

    // ---------- Máy tính / giờ ----------
    @Test fun calculatorAndTime() {
        assertEquals("Kết quả là 345.", say("15 nhân 23"))
        assertEquals("Kết quả là 70.", say("20 phần trăm của 350"))
        assertEquals("Kết quả là 12.", say("căn 144"))
        assertEquals("Kết quả là 4.", say("(3 cộng 5) chia 2"))
        assertEquals("Kết quả là 81.", say("9 bình phương bằng bao nhiêu"))
        assertTrue(say("mấy giờ rồi")!!.startsWith("Bây giờ là"))
        assertTrue(say("hôm nay thứ mấy")!!.startsWith("Hôm nay là"))
    }

    // ---------- Phải chuyển cho AI ----------
    @Test fun routesHardQuestionsToAi() {
        assertAi("tại sao bầu trời màu xanh")
        assertAi("viết email xin nghỉ học ngày mai")
        assertAi("dịch câu này sang tiếng Anh giúp tôi")
        assertAi("thủ đô của Pháp là gì")
        assertAi("hướng dẫn cài đặt python")
        assertAi("kể cho tôi nghe về lịch sử Hà Nội")
        assertAi("lên lịch ôn thi cho tuần này giúp tôi")
        assertAi("so sánh iPhone và Samsung")
    }

    // ---------- Hàm phân tích ----------
    @Test fun parsers() {
        assertEquals(LocalTime.of(20, 0), LocalCommands.parseTime("8 gio toi"))
        assertEquals(LocalTime.of(12, 15), LocalCommands.parseTime("12 gio 15"))
        assertEquals(LocalTime.of(13, 30), LocalCommands.parseTime("1 ruoi trua".replace("1 ", "1 gio ")))
        assertEquals(5400, LocalCommands.parseSeconds("1 tieng 30 phut"))
        assertEquals(LocalDate.now().plusDays(1), LocalCommands.parseDate("ngay mai"))
        assertEquals("uống thuốc", LocalCommands.cleanLead(LocalCommands.stripTime(" 8 giờ tối uống thuốc")))
        assertEquals("gọi lại cho Nam", LocalCommands.cleanLead(LocalCommands.stripTime(" sau 15 phút gọi lại cho Nam")))
        val inFifteen = LocalCommands.reminderTime("sau 15 phut goi lai")!!
        assertTrue(kotlin.math.abs(inFifteen - System.currentTimeMillis() - 15 * 60_000L) < 5_000)
    }

    @Test fun calculator() {
        assertEquals("7", Calculator.tryEvaluate("3 cong 4"))
        assertEquals("2,5", Calculator.tryEvaluate("5 chia 2"))
        assertNull(Calculator.tryEvaluate("nhan 0912345678"))
        assertNull(Calculator.tryEvaluate("goi 113"))
    }

    @Test fun routines() {
        calls.clear(); assertNotNull(say("chế độ ngủ, báo thức 6 giờ 30"))
        val names = calls.map { it.first }
        assertTrue("Thiếu bước chế độ ngủ: $names", names.containsAll(listOf("media", "volume", "dnd", "set_alarm")))
        assertEquals(6, calls.last().second["hour"]); assertEquals(30, calls.last().second["minute"])
        assertEquals("low", calls.first { it.first == "volume" }.second["direction"])

        assertAction("tập trung 25 phút", "set_timer", "seconds" to 1500)
        assertTrue(calls.any { it.first == "dnd" && it.second["on"] == true })
        assertAction("bật chế độ làm việc", "dnd", "on" to true)
        assertAction("kết thúc làm việc", "dnd", "on" to false)
        assertAction("chào buổi sáng", "dnd", "on" to false)
        assertAction("good night", "dnd", "on" to true)
        // Không nhầm với câu hỏi kiến thức.
        assertAi("tại sao ngủ đủ giấc lại quan trọng")
    }

    @Test fun repeatingReminders() {
        assertEquals("daily", LocalCommands.repeatKind("nhac toi uong thuoc luc 7 gio sang moi ngay"))
        assertEquals("daily", LocalCommands.repeatKind("hang ngay 9 gio toi nhac toi tap the duc"))
        assertEquals("weekdays", LocalCommands.repeatKind("nhac toi cham cong 8 gio cac ngay trong tuan"))
        assertEquals("weekdays", LocalCommands.repeatKind("tu thu hai den thu sau nhac toi di lam"))
        assertEquals("weekly", LocalCommands.repeatKind("moi thu hai nhac toi hop luc 9 gio"))
        assertEquals("weekly", LocalCommands.repeatKind("remind me weekly to water plants"))
        assertEquals("", LocalCommands.repeatKind("nhac toi goi me luc 8 gio toi"))
        assertEquals("uống thuốc lúc 7 giờ sáng", LocalCommands.stripRepeat("uống thuốc lúc 7 giờ sáng mỗi ngày"))
        assertEquals("họp", LocalCommands.stripRepeat("mỗi thứ hai họp"))
        assertEquals("đi làm", LocalCommands.stripRepeat("từ thứ hai đến thứ sáu đi làm"))
        // Ngày làm việc: luôn rơi vào thứ 2–6 và ở tương lai.
        val at = LocalCommands.alignRepeat(System.currentTimeMillis(), "weekdays", LocalTime.of(8, 0))
        val t = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
        assertTrue(t.dayOfWeek.value in 1..5); assertTrue(at > System.currentTimeMillis()); assertEquals(8, t.hour)
        // Lần kế tiếp của lời nhắc lặp.
        val fri = java.time.LocalDate.of(2026, 11, 13).atTime(8, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val next = java.time.Instant.ofEpochMilli(PersonalStore.nextAt(fri, "weekdays")).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        assertEquals(java.time.LocalDate.of(2026, 11, 16), next)
    }
}
