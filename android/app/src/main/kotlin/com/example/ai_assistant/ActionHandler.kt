package com.example.ai_assistant

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Thực hiện các "chức năng" mà Gemini yêu cầu (function calling).
 * Nguyên tắc an toàn: việc có hậu quả (gọi điện, nhắn tin, thêm lịch) chỉ MỞ SẴN
 * màn hình của app hệ thống với nội dung điền trước; người dùng tự bấm xác nhận.
 * Kết quả trả về là Map để gửi lại cho Gemini.
 */
object ActionHandler {
    private const val NOTES = "kiki_notes_v1"

    fun run(context: Context, name: String, args: Map<*, *>): Map<String, Any> = try {
        when (name) {
            "get_current_time" -> currentTime()
            "set_alarm" -> setAlarm(context, int(args["hour"]), int(args["minute"]), str(args["label"]))
            "set_timer" -> setTimer(context, int(args["seconds"]), str(args["label"]))
            "create_calendar_event" -> calendar(context, str(args["title"]), str(args["start"]), str(args["end"]), str(args["location"]), str(args["description"]))
            "open_app" -> openApp(context, str(args["app_name"]))
            "dial_phone" -> start(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(str(args["phone_number"])))), "Đã mở màn hình gọi với số đã điền. Người dùng tự bấm gọi.")
            "compose_sms" -> start(context, Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(str(args["phone_number"])))).putExtra("sms_body", str(args["message"])), "Đã mở ứng dụng tin nhắn với nội dung điền sẵn. Người dùng tự bấm gửi.")
            "open_map" -> start(context, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(str(args["place"])))), "Đã mở bản đồ.")
            "search_youtube" -> start(context, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(str(args["query"])))), "Đã mở kết quả tìm trên YouTube.")
            "search_web" -> start(context, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(str(args["query"])))), "Đã mở kết quả tìm trên Google trong trình duyệt.")
            "save_note" -> saveNote(context, str(args["text"]))
            "list_notes" -> listNotes(context)
            else -> fail("Chức năng không tồn tại: $name")
        }
    } catch (e: Exception) {
        fail("Không thực hiện được: ${e.message ?: e.javaClass.simpleName}")
    }

    private fun ok(message: String, extra: Map<String, Any> = emptyMap()) = mapOf("ok" to true, "message" to message) + extra
    private fun fail(message: String) = mapOf("ok" to false, "message" to message)
    private fun str(v: Any?) = (v as? String)?.trim().orEmpty()
    private fun int(v: Any?): Int = when (v) { is Number -> v.toInt(); is String -> v.trim().toIntOrNull() ?: -1; else -> -1 }

    private fun start(context: Context, intent: Intent, message: String): Map<String, Any> {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return ok(message)
    }

    private fun currentTime(): Map<String, Any> {
        val now = LocalDateTime.now()
        return ok("Thời gian hiện tại", mapOf(
            "datetime" to now.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            "weekday" to now.dayOfWeek.toString(),
            "timezone" to ZoneId.systemDefault().id,
        ))
    }

    private fun setAlarm(context: Context, hour: Int, minute: Int, label: String): Map<String, Any> {
        if (hour !in 0..23 || minute !in 0..59) return fail("Giờ hoặc phút không hợp lệ")
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        if (label.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        return start(context, intent, "Đã mở ứng dụng Đồng hồ để đặt báo thức %02d:%02d.".format(hour, minute))
    }

    private fun setTimer(context: Context, seconds: Int, label: String): Map<String, Any> {
        if (seconds !in 1..86400) return fail("Thời gian hẹn giờ phải từ 1 giây đến 24 giờ")
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        if (label.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        return start(context, intent, "Đã bắt đầu hẹn giờ $seconds giây.")
    }

    private fun millis(value: String): Long? = try {
        LocalDateTime.parse(value.take(19)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    } catch (_: Exception) { null }

    private fun calendar(context: Context, title: String, start: String, end: String, location: String, description: String): Map<String, Any> {
        val begin = millis(start) ?: return fail("Thời gian bắt đầu phải có dạng YYYY-MM-DDTHH:MM:SS")
        val finish = millis(end) ?: (begin + 60 * 60 * 1000)
        val intent = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title.ifEmpty { "Sự kiện" })
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, finish)
        if (location.isNotEmpty()) intent.putExtra(CalendarContract.Events.EVENT_LOCATION, location)
        if (description.isNotEmpty()) intent.putExtra(CalendarContract.Events.DESCRIPTION, description)
        return start(context, intent, "Đã mở Lịch với sự kiện điền sẵn. Người dùng tự bấm Lưu.")
    }

    private fun plain(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace("đ", "d").trim()

    private fun openApp(context: Context, appName: String): Map<String, Any> {
        if (appName.isEmpty()) return fail("Thiếu tên ứng dụng")
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
        val target = plain(appName)
        val match = apps.firstOrNull { plain(it.loadLabel(pm).toString()) == target }
            ?: apps.firstOrNull { plain(it.loadLabel(pm).toString()).contains(target) }
            ?: apps.firstOrNull { target.contains(plain(it.loadLabel(pm).toString())) && it.loadLabel(pm).length >= 3 }
            ?: return fail("Không tìm thấy ứng dụng \"$appName\" trên máy")
        val intent = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return fail("Không mở được ứng dụng")
        return start(context, intent, "Đã mở ${match.loadLabel(pm)}.")
    }

    private fun notes(context: Context): JSONArray =
        JSONArray(context.getSharedPreferences(NOTES, Context.MODE_PRIVATE).getString("items", "[]"))

    private fun saveNote(context: Context, text: String): Map<String, Any> {
        if (text.isEmpty()) return fail("Ghi chú trống")
        val items = notes(context)
        items.put(JSONObject().put("text", text.take(1000)).put("time", LocalDateTime.now().withNano(0).toString()))
        while (items.length() > 200) items.remove(0)
        context.getSharedPreferences(NOTES, Context.MODE_PRIVATE).edit().putString("items", items.toString()).apply()
        return ok("Đã lưu ghi chú trên máy.")
    }

    private fun listNotes(context: Context): Map<String, Any> {
        val items = notes(context)
        val list = (maxOf(0, items.length() - 20) until items.length()).map {
            val o = items.getJSONObject(it); "${o.optString("time")}: ${o.optString("text")}"
        }
        return ok(if (list.isEmpty()) "Chưa có ghi chú nào." else "Các ghi chú gần nhất", mapOf("notes" to list))
    }
}
