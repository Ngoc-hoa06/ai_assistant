package com.example.ai_assistant

import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm thử câu gọi theo tên trợ lý và lệnh dừng linh hoạt. */
class AssistantConfigTest {
    private val kiki = AssistantConfig()
    private val lan = AssistantConfig(name = "Lan")

    @Test fun wakeOnly() {
        assertEquals("wake" to "", kiki.interpret("Hey KiKi"))
        assertEquals("wake", lan.interpret("Lan ơi").first)
        assertEquals("wake", lan.interpret("Ok Lan").first)
    }
    @Test fun wakeWithQuestion() {
        assertEquals("text" to "mai thời tiết thế nào", kiki.interpret("Hey KiKi, mai thời tiết thế nào"))
        assertEquals("text" to "mấy giờ rồi", lan.interpret("Lan ơi mấy giờ rồi"))
    }
    @Test fun flexibleStops() {
        assertEquals("stopSpeaking", kiki.interpret("KiKi ơi dừng đọc đi").first)
        assertEquals("stopListening", kiki.interpret("dừng nghe nhé").first)
        assertEquals("standby", lan.interpret("tạm biệt Lan").first)
        assertEquals("clarify", kiki.interpret("dừng").first)
    }
    @Test fun normalTextGoesThrough() {
        assertEquals("text" to "đặt báo thức 6 giờ", kiki.interpret("đặt báo thức 6 giờ"))
    }
    @Test fun findWakeInStream() {
        assertEquals("", lan.findWake("ờ hey lan"))
        assertEquals("bật đèn pin".let { AssistantConfig.normalize(it) }, lan.findWake("hey Lan bật đèn pin"))
        assertEquals(null, lan.findWake("hôm nay trời đẹp"))
    }
}
