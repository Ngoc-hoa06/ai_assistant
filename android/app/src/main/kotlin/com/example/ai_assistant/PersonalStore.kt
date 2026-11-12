package com.example.ai_assistant

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Lưu việc cần làm và lời nhắc trên máy (SharedPreferences, không gửi đi đâu). */
object PersonalStore {
    private const val PREFS = "kiki_personal_v1"
    const val CHANNEL = "kiki_reminders"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun read(c: Context, key: String) = JSONArray(prefs(c).getString(key, "[]"))
    private fun write(c: Context, key: String, a: JSONArray) { prefs(c).edit().putString(key, a.toString()).apply() }
    private fun nextId(c: Context): Long { val id = prefs(c).getLong("seq", 0) + 1; prefs(c).edit().putLong("seq", id).apply(); return id }
    private fun list(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }

    // ---------- Việc cần làm ----------
    fun todos(c: Context): List<JSONObject> = list(read(c, "todos"))
    fun addTodo(c: Context, text: String): JSONObject {
        val a = read(c, "todos")
        val o = JSONObject().put("id", nextId(c)).put("text", text.take(300)).put("done", false)
            .put("created", LocalDateTime.now().withNano(0).toString())
        a.put(o); while (a.length() > 300) a.remove(0); write(c, "todos", a); return o
    }
    fun updateTodo(c: Context, id: Long, done: Boolean? = null, delete: Boolean = false): Boolean {
        val a = read(c, "todos"); val out = JSONArray(); var hit = false
        for (o in list(a)) {
            if (o.getLong("id") == id) { hit = true; if (delete) continue; if (done != null) o.put("done", done) }
            out.put(o)
        }
        write(c, "todos", out); return hit
    }

    // ---------- Lời nhắc ----------
    fun reminders(c: Context): List<JSONObject> = list(read(c, "reminders")).sortedBy { it.getLong("at") }
    fun addReminder(c: Context, text: String, at: Long): JSONObject {
        val a = read(c, "reminders")
        val o = JSONObject().put("id", nextId(c)).put("text", text.take(300)).put("at", at)
        a.put(o); write(c, "reminders", a); schedule(c, o); return o
    }
    fun deleteReminder(c: Context, id: Long): Boolean {
        val a = read(c, "reminders"); val out = JSONArray(); var hit = false
        for (o in list(a)) { if (o.getLong("id") == id) { hit = true; cancel(c, id) } else out.put(o) }
        write(c, "reminders", out); return hit
    }
    fun pruneFired(c: Context) {
        val now = System.currentTimeMillis()
        val out = JSONArray(); list(read(c, "reminders")).filter { it.getLong("at") > now - 24 * 3600_000L }.forEach { out.put(it) }
        write(c, "reminders", out)
    }

    private fun pending(c: Context, id: Long, text: String = ""): PendingIntent = PendingIntent.getBroadcast(
        c, id.toInt(), Intent(c, ReminderReceiver::class.java).putExtra("id", id).putExtra("text", text),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun schedule(c: Context, o: JSONObject) {
        val at = o.getLong("at"); if (at <= System.currentTimeMillis()) return
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = pending(c, o.getLong("id"), o.getString("text"))
        // Nhắc đúng giờ nếu được phép; nếu không, Android có thể trễ vài phút.
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }
    private fun cancel(c: Context, id: Long) { c.getSystemService(AlarmManager::class.java).cancel(pending(c, id)) }
    fun rescheduleAll(c: Context) { pruneFired(c); reminders(c).forEach { schedule(c, it) } }

    fun fmt(ms: Long): String {
        val t = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault())
        val day = when (t.toLocalDate()) { LocalDate.now() -> "hôm nay"; LocalDate.now().plusDays(1) -> "ngày mai"; else -> "ngày ${t.dayOfMonth}/${t.monthValue}" }
        return "${t.hour} giờ ${"%02d".format(t.minute)} $day"
    }

    fun ensureChannel(c: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "Lời nhắc", NotificationManager.IMPORTANCE_HIGH)
            ch.description = "Lời nhắc do bạn đặt cho trợ lý"
            c.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    // ---------- Gói dữ liệu cho màn hình "Việc của tôi" ----------
    fun snapshot(c: Context, notes: List<String>): Map<String, Any> = mapOf(
        "todos" to todos(c).map { mapOf("id" to it.getLong("id"), "text" to it.getString("text"), "done" to it.getBoolean("done")) },
        "reminders" to reminders(c).filter { it.getLong("at") > System.currentTimeMillis() - 3600_000L }
            .map { mapOf("id" to it.getLong("id"), "text" to it.getString("text"), "at" to it.getLong("at"), "when" to fmt(it.getLong("at"))) },
        "notes" to notes,
    )
}

/** Hiện thông báo khi tới giờ nhắc; khởi động lại máy thì đặt lại các lời nhắc. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.MY_PACKAGE_REPLACED") {
            PersonalStore.rescheduleAll(context); return
        }
        val text = intent.getStringExtra("text").orEmpty().ifBlank { "Bạn có một lời nhắc" }
        val id = intent.getLongExtra("id", 0)
        PersonalStore.ensureChannel(context)
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(context, PersonalStore.CHANNEL)
            else @Suppress("DEPRECATION") android.app.Notification.Builder(context)
        val name = try { AssistantConfig.load(context).name } catch (_: Exception) { "Trợ lý" }
        val n = builder.setSmallIcon(R.drawable.ic_assistant_notification).setContentTitle("$name nhắc bạn")
            .setContentText(text).setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).setCategory(android.app.Notification.CATEGORY_REMINDER).build()
        try { context.getSystemService(NotificationManager::class.java).notify(10_000 + id.toInt(), n) } catch (_: SecurityException) { }
    }
}
