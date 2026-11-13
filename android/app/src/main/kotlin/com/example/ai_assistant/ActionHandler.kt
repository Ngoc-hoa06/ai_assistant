package com.example.ai_assistant

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDateTime
import java.util.TimeZone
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
            "media" -> media(context, str(args["action"]))
            "battery" -> battery(context)
            "delete_note" -> deleteNote(context, int(args["index"]))
            "open_settings" -> openSettings(context, str(args["section"]))
            "flashlight" -> flashlight(context, args["on"] != false)
            "dnd" -> dnd(context, args["on"] != false)
            "volume" -> volume(context, str(args["direction"]))
            "list_calendar_events" -> listEvents(context, str(args["start"]), str(args["end"]))
            "propose_schedule" -> proposeSchedule(args["events"])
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

    private fun media(context: Context, action: String): Map<String, Any> {
        val am = context.getSystemService(android.media.AudioManager::class.java)
        val (code, msg) = when (action) {
            "pause" -> android.view.KeyEvent.KEYCODE_MEDIA_PAUSE to "Đã tạm dừng nhạc."
            "play" -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY to "Đã phát tiếp."
            "next" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT to "Đã chuyển bài tiếp theo."
            "previous" -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS to "Đã quay lại bài trước."
            else -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to "Đã bật hoặc tắt nhạc."
        }
        am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
        return ok(msg)
    }

    private fun battery(context: Context): Map<String, Any> {
        val bm = context.getSystemService(android.os.BatteryManager::class.java)
        val level = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = bm.isCharging
        return ok("Pin còn $level phần trăm" + if (charging) ", đang sạc." else ".", mapOf("level" to level, "charging" to charging))
    }

    private fun deleteNote(context: Context, index: Int): Map<String, Any> {
        val items = notes(context)
        if (index !in 0 until items.length()) return fail("Không tìm thấy ghi chú")
        items.remove(index)
        context.getSharedPreferences(NOTES, Context.MODE_PRIVATE).edit().putString("items", items.toString()).apply()
        return ok("Đã xóa ghi chú.")
    }

    /** Danh sách ghi chú (mới nhất cuối) cho màn hình "Việc của tôi". */
    fun allNotes(context: Context): List<String> {
        val items = notes(context)
        return (0 until items.length()).map { items.getJSONObject(it).optString("text") }
    }

    private fun openSettings(context: Context, section: String): Map<String, Any> {
        val (action, label) = when (section) {
            "wifi" -> android.provider.Settings.ACTION_WIFI_SETTINGS to "Wi-Fi"
            "bluetooth" -> android.provider.Settings.ACTION_BLUETOOTH_SETTINGS to "Bluetooth"
            "display" -> android.provider.Settings.ACTION_DISPLAY_SETTINGS to "Màn hình"
            "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY to "Pin"
            "sound" -> android.provider.Settings.ACTION_SOUND_SETTINGS to "Âm thanh"
            "location" -> android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS to "Vị trí"
            "accounts" -> android.provider.Settings.ACTION_SYNC_SETTINGS to "Tài khoản"
            "apps" -> android.provider.Settings.ACTION_APPLICATION_SETTINGS to "Ứng dụng"
            else -> android.provider.Settings.ACTION_SETTINGS to "Cài đặt"
        }
        return try { start(context, Intent(action), "Đã mở cài đặt $label.") }
        catch (_: Exception) { start(context, Intent(android.provider.Settings.ACTION_SETTINGS), "Đã mở Cài đặt.") }
    }

    private fun flashlight(context: Context, on: Boolean): Map<String, Any> {
        val cm = context.getSystemService(android.hardware.camera2.CameraManager::class.java) ?: return fail("Máy không có đèn pin")
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return fail("Máy không có đèn flash")
        cm.setTorchMode(id, on)
        return ok(if (on) "Đã bật đèn pin." else "Đã tắt đèn pin.")
    }

    private fun volume(context: Context, direction: String): Map<String, Any> {
        val am = context.getSystemService(android.media.AudioManager::class.java)
        val stream = android.media.AudioManager.STREAM_MUSIC
        val (adj, msg) = when (direction) {
            "up" -> android.media.AudioManager.ADJUST_RAISE to "Đã tăng âm lượng."
            "down" -> android.media.AudioManager.ADJUST_LOWER to "Đã giảm âm lượng."
            "mute" -> android.media.AudioManager.ADJUST_MUTE to "Đã tắt tiếng nhạc và video."
            "unmute" -> android.media.AudioManager.ADJUST_UNMUTE to "Đã bật lại tiếng."
            "low" -> {
                // Đặt âm lượng nhạc khoảng 20% (chế độ ngủ).
                val max = am.getStreamMaxVolume(stream)
                am.setStreamVolume(stream, maxOf(1, max / 5).coerceAtMost(am.getStreamVolume(stream).coerceAtLeast(1)), 0)
                return ok("Đã giảm âm lượng nhỏ.")
            }
            else -> return fail("Không rõ tăng hay giảm âm lượng")
        }
        am.adjustStreamVolume(stream, adj, android.media.AudioManager.FLAG_SHOW_UI)
        if (direction == "up" || direction == "down") am.adjustStreamVolume(stream, adj, 0)
        return ok(msg)
    }

    /** Bật/tắt Không làm phiền (cần người dùng cấp quyền truy cập Không làm phiền). */
    private fun dnd(context: Context, on: Boolean): Map<String, Any> {
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) return fail("Chưa có quyền bật Không làm phiền. Cấp trong tab Điều khiển.")
        nm.setInterruptionFilter(if (on) android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY else android.app.NotificationManager.INTERRUPTION_FILTER_ALL)
        return ok(if (on) "Đã bật Không làm phiền." else "Đã tắt Không làm phiền.")
    }

    private fun granted(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun local(ms: Long): String =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()).withNano(0).withSecond(0).toString()

    private fun listEvents(context: Context, start: String, end: String): Map<String, Any> {
        if (!granted(context, Manifest.permission.READ_CALENDAR))
            return fail("Chưa có quyền đọc Lịch. Hãy vào tab Điều khiển, mục Quyền, bấm Cấp quyền cho Lịch.")
        val begin = millis(start) ?: return fail("Thời gian bắt đầu phải có dạng YYYY-MM-DDTHH:MM:SS")
        val finish = millis(end) ?: (begin + 24L * 60 * 60 * 1000)
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, begin); ContentUris.appendId(it, finish)
        }.build()
        val projection = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.ALL_DAY)
        val events = mutableListOf<Map<String, Any>>()
        context.contentResolver.query(uri, projection, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext() && events.size < 50) {
                events += mapOf("title" to (c.getString(0) ?: "(không tên)"), "start" to local(c.getLong(1)),
                    "end" to local(c.getLong(2)), "location" to (c.getString(3) ?: ""), "all_day" to (c.getInt(4) == 1))
            }
        }
        return ok(if (events.isEmpty()) "Không có sự kiện nào trong khoảng này." else "Có ${events.size} sự kiện.", mapOf("events" to events))
    }

    private var planSequence = 0L

    /** Chỉ hiển thị bản xem trước; KHÔNG ghi vào Lịch cho tới khi người dùng bấm xác nhận. */
    private fun proposeSchedule(raw: Any?): Map<String, Any> {
        val items = (raw as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }
        if (items.isEmpty()) return fail("Danh sách sự kiện trống")
        val events = items.take(30).mapNotNull { e ->
            val title = str(e["title"]).ifEmpty { return@mapNotNull null }
            val begin = millis(str(e["start"])) ?: return@mapNotNull null
            val finish = millis(str(e["end"]))?.takeIf { it > begin } ?: (begin + 60L * 60 * 1000)
            mapOf("title" to title.take(200), "start" to local(begin), "end" to local(finish),
                "description" to str(e["description"]).take(500))
        }
        if (events.isEmpty()) return fail("Không có sự kiện hợp lệ (cần tên và giờ bắt đầu dạng YYYY-MM-DDTHH:MM:SS)")
        AssistantState.plan = mapOf("id" to ++planSequence, "events" to events)
        return ok("Đã hiển thị bản xem trước ${events.size} sự kiện trên màn hình. Lịch CHƯA được lưu: người dùng cần xem và bấm \"Thêm vào Lịch\".")
    }

    /** Gọi khi người dùng bấm "Thêm vào Lịch". */
    fun insertPlan(context: Context): Map<String, Any> {
        val plan = AssistantState.plan ?: return fail("Không có lịch trình nào đang chờ")
        if (!granted(context, Manifest.permission.WRITE_CALENDAR))
            return fail("Chưa có quyền ghi Lịch. Hãy cấp quyền Lịch trong tab Điều khiển.")
        val calendarId = writableCalendar(context) ?: return fail("Máy chưa có tài khoản Lịch có thể ghi. Hãy đăng nhập tài khoản Google trên máy rồi thử lại.")
        val resolver = context.contentResolver
        var added = 0
        for (e in (plan["events"] as? List<*>).orEmpty()) {
            val m = e as? Map<*, *> ?: continue
            val begin = millis(str(m["start"])) ?: continue
            val finish = millis(str(m["end"])) ?: (begin + 60L * 60 * 1000)
            val values = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calendarId)
                put(CalendarContract.Events.TITLE, str(m["title"]))
                put(CalendarContract.Events.DESCRIPTION, str(m["description"]))
                put(CalendarContract.Events.DTSTART, begin)
                put(CalendarContract.Events.DTEND, finish)
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                put(CalendarContract.Events.HAS_ALARM, 1)
            }
            val uri = resolver.insert(CalendarContract.Events.CONTENT_URI, values) ?: continue
            resolver.insert(CalendarContract.Reminders.CONTENT_URI, ContentValues().apply {
                put(CalendarContract.Reminders.EVENT_ID, ContentUris.parseId(uri))
                put(CalendarContract.Reminders.MINUTES, 10)
                put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            })
            added++
        }
        AssistantState.plan = null
        return if (added > 0) ok("Đã thêm $added sự kiện vào Lịch, mỗi sự kiện có nhắc trước 10 phút.", mapOf("added" to added))
        else fail("Chưa thêm được sự kiện nào vào Lịch.")
    }

    private fun writableCalendar(context: Context): Long? {
        val projection = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY)
        val selection = "${CalendarContract.Calendars.VISIBLE} = 1 AND ${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}"
        var fallback: Long? = null
        context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, projection, selection, null, null)?.use { c ->
            while (c.moveToNext()) {
                if (c.getInt(1) == 1) return c.getLong(0)
                if (fallback == null) fallback = c.getLong(0)
            }
        }
        return fallback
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
