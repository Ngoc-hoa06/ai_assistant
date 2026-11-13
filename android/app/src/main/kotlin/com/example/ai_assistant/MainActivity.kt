package com.example.ai_assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import io.flutter.embedding.android.FlutterFragmentActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterFragmentActivity() {
    private var visible = false
    private var preview: SpeechOutput? = null
    private var permissionResult: MethodChannel.Result? = null
    override fun onResume() { super.onResume(); visible = true }
    override fun onPause() { visible = false; super.onPause() }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val channel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "kiki/assistant")
        AiBridge.channel = channel
        PersonalStore.ensureChannel(applicationContext)
        try { PersonalStore.rescheduleAll(applicationContext) } catch (_: Exception) { }
        AiBridge.debug = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        channel
            .setMethodCallHandler { call, result ->
                try {
                    when (call.method) {
                        "guideSeen" -> result.success(getSharedPreferences("assistant_guide_v1", MODE_PRIVATE).getBoolean("seen", false))
                        "completeGuide" -> {
                            check(getSharedPreferences("assistant_guide_v1", MODE_PRIVATE).edit().putBoolean("seen", true).commit())
                            result.success(null)
                        }
                        "sendText" -> {
                            val text = call.argument<String>("text")?.trim().orEmpty()
                            require(text.isNotEmpty() && text.length <= 4000) { "Message must contain 1–4000 characters" }
                            check(visible) { "Open the app to send a message" }
                            if (AssistantState.running) {
                                check(!AssistantState.listening && !AssistantState.speaking && AssistantState.message != "processing" && AssistantState.message != "thinking") { "Stop listening or speaking first" }
                                startService(Intent(this, AssistantService::class.java).setAction(AssistantService.SUBMIT_TEXT).putExtra("text", text))
                            } else {
                                // Chưa bật phiên: chỉ trả lời bằng chữ, không đọc thành tiếng.
                                check(AssistantState.message != "thinking") { "Wait for the current answer" }
                                AssistantState.addMessage("user", text)
                                AssistantState.transcript = text
                                AssistantState.reply = ""
                                val english = call.argument<Boolean>("english") == true
                                // Lệnh đơn giản: làm ngay trên máy, không cần AI.
                                val local = try { LocalCommands.handle(applicationContext, text, !english) } catch (_: Exception) { null }
                                if (local != null) {
                                    AssistantState.addMessage("assistant", local)
                                    AssistantState.reply = local
                                    AssistantState.message = "result"
                                    result.success(null)
                                    return@setMethodCallHandler
                                }
                                AssistantState.message = "thinking"
                                val ticket = AiBridge.cancel()
                                AiBridge.ask(text, english, AssistantConfig.load(this).name) { reply, error ->
                                    if (ticket != AiBridge.ticket || AssistantState.running) return@ask
                                    val answer = reply?.text ?: AiBridge.errorText(error, !english)
                                    AssistantState.addMessage("assistant", answer, reply?.extra ?: emptyMap())
                                    AssistantState.reply = answer
                                    AssistantState.message = if (reply != null) "result" else "aiError"
                                }
                            }
                            result.success(null)
                        }
                        "clearChat" -> {
                            if (AssistantState.running) startService(Intent(this, AssistantService::class.java).setAction(AssistantService.CLEAR))
                            else {
                                AiBridge.reset()
                                AssistantState.clearMessages(); AssistantState.transcript = ""; AssistantState.reply = ""
                                if (AssistantState.message == "thinking") AssistantState.message = "off"
                            }
                            result.success(null)
                        }
                        "calendarPermission" -> requestCalendar(result)
                        "dndPermission" -> {
                            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                            result.success(null)
                        }
                        "contactsPermission" -> {
                            if (permissionResult != null) result.error("BUSY", "Permission dialog open", null)
                            else { permissionResult = result; requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 806) }
                        }
                        "personal" -> result.success(PersonalStore.snapshot(applicationContext, ActionHandler.allNotes(applicationContext)))
                        "todoAdd" -> {
                            val text = call.argument<String>("text")?.trim().orEmpty()
                            require(text.isNotEmpty()) { "Empty task" }
                            PersonalStore.addTodo(applicationContext, text); result.success(null)
                        }
                        "todoToggle" -> {
                            val id = (call.argument<Number>("id") ?: 0).toLong()
                            PersonalStore.updateTodo(applicationContext, id, done = call.argument<Boolean>("done") == true); result.success(null)
                        }
                        "todoDelete" -> { PersonalStore.updateTodo(applicationContext, (call.argument<Number>("id") ?: 0).toLong(), delete = true); result.success(null) }
                        "reminderDelete" -> { PersonalStore.deleteReminder(applicationContext, (call.argument<Number>("id") ?: 0).toLong()); result.success(null) }
                        "noteDelete" -> { result.success(ActionHandler.run(applicationContext, "delete_note", mapOf("index" to (call.argument<Number>("index") ?: -1).toInt()))) }
                        "confirmPlan" -> {
                            val outcome = ActionHandler.insertPlan(applicationContext)
                            AssistantState.addMessage("assistant", outcome["message"] as String)
                            result.success(outcome)
                        }
                        "discardPlan" -> {
                            AssistantState.plan = null
                            AssistantState.addMessage("assistant", "Đã bỏ lịch trình đề xuất.")
                            result.success(null)
                        }
                        "runAction" -> {
                            val name = call.argument<String>("name").orEmpty()
                            val args = call.argument<Map<*, *>>("args") ?: emptyMap<String, Any>()
                            result.success(ActionHandler.run(applicationContext, name, args))
                        }
                        "state" -> result.success(AssistantState.snapshot() + permissionState())
                        "config" -> result.success(AssistantConfig.load(this).map())
                        "saveConfig" -> {
                            check(!AssistantState.running) { "Stop the session before editing settings" }
                            val config = AssistantConfig.fromMap(call.arguments as Map<*, *>)
                            val error = config.validate()
                            if (error != null) result.error("CONFIG", error, null)
                            else if (!AssistantConfig.save(this, config)) result.error("SAVE", "Could not save", null)
                            else result.success(config.map())
                        }
                        "previewVoice" -> {
                            // Nghe thử giọng với tốc độ/cao độ đang chỉnh (chưa cần lưu).
                            val out = preview ?: SpeechOutput(this) { }.also { preview = it }
                            out.rate = (call.argument<Int>("speechRate") ?: 95).coerceIn(50, 200) / 100f
                            out.pitch = (call.argument<Int>("pitch") ?: 100).coerceIn(50, 200) / 100f
                            out.speak(call.argument<String>("text").orEmpty(), call.argument<String>("language") ?: "vi-VN") { }
                            result.success(null)
                        }
                        "overlaySettings" -> {
                            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                            result.success(null)
                        }
                        "appSettings" -> {
                            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                            result.success(null)
                        }
                        "permissions" -> requestNeededPermissions(result)
                        "start" -> {
                            check(visible) { "Open the app to enable a session" }
                            check(Settings.canDrawOverlays(this)) { "Overlay permission required" }
                            check(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { "Microphone permission required" }
                            if (Build.VERSION.SDK_INT >= 33) check(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) { "Notification permission required" }
                            val intent = Intent(this, AssistantService::class.java).setAction(AssistantService.ENABLE)
                            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
                            result.success(null)
                        }
                        "listen", "stopListening", "stopSpeaking", "testVoice", "standby", "clear" -> {
                            check(AssistantState.running) { "Enable a session first" }
                            val action = when (call.method) {
                                "stopSpeaking" -> AssistantService.STOP_SPEAKING
                                "testVoice" -> AssistantService.TEST_VOICE
                                "listen" -> AssistantService.LISTEN
                                "stopListening" -> AssistantService.STOP_LISTENING
                                "standby" -> AssistantService.STANDBY
                                else -> AssistantService.CLEAR
                            }
                            startService(Intent(this, AssistantService::class.java).setAction(action))
                            result.success(null)
                        }
                        "shutdown" -> {
                            stopService(Intent(this, AssistantService::class.java))
                            result.success(null)
                        }
                        else -> result.notImplemented()
                    }
                } catch (error: Exception) {
                    result.error("ASSISTANT", error.message ?: "Operation failed", null)
                }
            }
    }
    private fun permissionState(): Map<String, Boolean> = mapOf(
        "overlay" to Settings.canDrawOverlays(this),
        "microphone" to (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED),
        "notifications" to (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED),
        "contacts" to (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED),
        "dnd" to getSystemService(android.app.NotificationManager::class.java).isNotificationPolicyAccessGranted,
        "calendar" to (checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED)
    )
    private fun requestCalendar(result: MethodChannel.Result) {
        if (permissionResult != null) { result.error("BUSY", "Permission dialog open", null); return }
        permissionResult = result
        requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR), 805)
    }
    private fun requestNeededPermissions(result: MethodChannel.Result) {
        if (permissionResult != null) { result.error("BUSY", "Permission dialog open", null); return }
        val needed = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) needed += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) needed += Manifest.permission.POST_NOTIFICATIONS
        if (needed.isEmpty()) { result.success(permissionState()); return }
        permissionResult = result
        requestPermissions(needed.toTypedArray(), 804)
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 804 || requestCode == 805 || requestCode == 806) {
            permissionResult?.success(permissionState())
            permissionResult = null
        }
    }
    override fun onDestroy() {
        preview?.close(); preview = null
        AiBridge.channel = null
        permissionResult?.error("CLOSED", "Activity closed", null)
        permissionResult = null
        super.onDestroy()
    }
}
