import 'dart:async';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import '../../core/platform/assistant_channel.dart';
import '../privacy/data_choices_page.dart';
import 'grounding_view.dart';
import 'welcome_page.dart';

class AssistantPage extends StatefulWidget {
  const AssistantPage({super.key});
  @override
  State<AssistantPage> createState() => _AssistantPageState();
}

class _AssistantPageState extends State<AssistantPage> with WidgetsBindingObserver {
  static const _channel = AssistantChannel.instance;
  final _name = TextEditingController();
  final _input = TextEditingController();
  final _chatScroll = ScrollController();
  int _tab = 0;
  bool _guideOpen = false;

  final Map<String, TextEditingController> _phrases = {
    for (final key in ['wake', 'stopListening', 'stopSpeaking', 'stopSearching', 'standby'])
      key: TextEditingController(),
  };
  Map<String, dynamic> _state = {};
  String _language = 'vi-VN';
  bool _english = false;
  bool _loading = true;
  bool _busy = false;
  bool _polling = false;
  bool _loadedConfig = false;
  bool _wakeAuto = false;
  double _speechRate = 95;
  double _pitch = 100;
  bool _onboarded = false;
  Map<String, dynamic> _personal = {};
  final _todoInput = TextEditingController();
  /// Tên trợ lý do người dùng đặt (mỗi người một tên).
  String get _assistant => _name.text.trim().isEmpty ? 'KiKi' : _name.text.trim();
  String? _error;
  Timer? _poll;
  bool get _android => !kIsWeb && defaultTargetPlatform == TargetPlatform.android;
  bool get _running => _state['running'] == true;
  bool get _listening => _state['listening'] == true || _state['message'] == 'processing';
  bool get _thinking => _state['message'] == 'thinking';
  String tr(String vi, String en) => _english ? en : vi;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _load();
    _poll = Timer.periodic(const Duration(seconds: 1), (_) {
      if (WidgetsBinding.instance.lifecycleState == AppLifecycleState.resumed) { _refresh(); if (_tab == 1) _loadPersonal(); }
    });
  }
  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _poll?.cancel();
    _name.dispose();
    _input.dispose();
    _todoInput.dispose();
    _chatScroll.dispose();
    for (final c in _phrases.values) { c.dispose(); }
    // Service belongs to the user-enabled session, not to this widget.
    super.dispose();
  }
  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) { _refresh(); }
    // Do not cancel the native microphone session when switching apps.
  }

  Future<void> _load() async {
    if (!_android) {
      setState(() { _loading = false; });
      return;
    }
    try {
      final config = await _channel.invokeMapMethod<String, dynamic>('config');
      if (!mounted || config == null) return;
      _name.text = config['name'] as String;
      for (final key in _phrases.keys) {
        _phrases[key]!.text = (config[key] as List).join('\n');
      }
      _language = config['language'] as String;
      _english = config['english'] == true;
      _wakeAuto = config['wakeAuto'] == true;
      _speechRate = ((config['speechRate'] as num?) ?? 95).toDouble();
      _pitch = ((config['pitch'] as num?) ?? 100).toDouble();
      _onboarded = config['onboarded'] == true;
      _loadedConfig = true;
      await _refresh();
      if (!_onboarded && mounted) await _welcome();
      final seen = await _channel.invokeMethod<bool>('guideSeen');
      if (mounted && seen == false) {
        WidgetsBinding.instance.addPostFrameCallback((_) { if (mounted) _showGuide(); });
      }
    } catch (_) {
      if (mounted) _error = tr('Không đọc được cấu hình. Hãy dừng và chạy lại app, kiểm tra đã chép đủ file Kotlin.', 'Could not load settings. Stop and run again; check that all Kotlin files were copied.');
    } finally {
      if (mounted) setState(() { _loading = false; });
    }
  }

  Future<void> _refresh() async {
    if (!_android || _polling) return;
    _polling = true;
    try {
      final value = await _channel.invokeMapMethod<String, dynamic>('state');
      if (mounted && value != null) {
        final oldMessages = _state['messages'] as List? ?? [];
        final newMessages = value['messages'] as List? ?? [];
        final changed = oldMessages.length != newMessages.length ||
            (oldMessages.isNotEmpty && newMessages.isNotEmpty && oldMessages.last['id'] != newMessages.last['id']);
        setState(() { _state = value; });
        if (changed) _scrollChat();
      }
    } catch (_) {
      // Explicit actions report errors. Avoid repeating banners every second.
    } finally { _polling = false; }
  }

  Map<String, dynamic> _config() => {
    'name': _name.text.trim(), 'english': _english, 'language': _language, 'wakeAuto': _wakeAuto,
    'speechRate': _speechRate.round(), 'pitch': _pitch.round(), 'onboarded': _onboarded,
    for (final entry in _phrases.entries)
      entry.key: entry.value.text.split('\n').map((s) => s.trim()).where((s) => s.isNotEmpty).toList(),
  };

  String _configError(String? code) => switch (code) {
    'duplicate' => tr('Câu lệnh bị trùng. Mỗi câu chỉ được gán cho một hành động.', 'Duplicate phrase. Use each phrase for one action only.'),
    'bare_stop' => tr('Không gán riêng “Dừng” hoặc “Stop”. Hãy nói rõ tác vụ.', 'Do not assign bare “Stop” or “Dừng”. Specify the task.'),
    'target' => tr('Lệnh dừng cần ít nhất hai từ, nêu rõ tác vụ.', 'Stop commands need at least two words identifying a task.'),
    'name' => tr('Tên trợ lý cần từ 1 đến 24 ký tự.', 'Assistant name must contain 1–24 characters.'),
    'voice' => tr('Tốc độ và cao độ cần trong khoảng 50–200%.', 'Speed and pitch must be 50–200%.'),
    _ => tr('Mỗi mục cần 1–6 câu, tối đa 80 ký tự mỗi câu.', 'Each group needs 1–6 phrases, up to 80 characters each.'),
  };

  Future<void> _action(String action) async {
    if (_busy) return;
    setState(() { _busy = true; _error = null; });
    try {
      if (action == 'saveConfig') {
        await _channel.invokeMethod('saveConfig', _config());
        if (mounted) {
          ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(tr('Đã lưu tên và câu lệnh.', 'Name and phrases saved.'))));
        }
      } else {
        await _channel.invokeMethod(action);
      }
      await _refresh();
    } on PlatformException catch (e) {
      if (mounted) setState(() {
        _error = e.code == 'CONFIG' ? _configError(e.message) : tr('Chưa thực hiện được. Kiểm tra quyền hoặc trở về app để bật phiên. Chi tiết: ', 'Unable to complete. Check permissions or open the app to enable a session. Details: ') + (e.message ?? e.code);
      });
    } catch (_) {
      if (mounted) setState(() { _error = tr('Chưa kết nối được phần Android. Hãy Stop rồi Run lại.', 'Android integration unavailable. Stop and run the app again.'); });
    } finally { if (mounted) setState(() { _busy = false; }); }
  }

  /// Lần đầu mở app: màn chào đặt tên, ngôn ngữ, giọng đọc.
  Future<void> _welcome() async {
    if (_running) return;
    final result = await Navigator.of(context).push<Map<String, dynamic>>(MaterialPageRoute(fullscreenDialog: true, builder: (_) => WelcomePage(
      initialName: _assistant, initialLanguage: _language, speechRate: _speechRate.round(), pitch: _pitch.round(),
    )));
    if (result == null || !mounted) return;
    setState(() {
      _name.text = result['name'] as String;
      _language = result['language'] as String;
      _english = result['english'] == true;
      _speechRate = (result['speechRate'] as int).toDouble();
      _pitch = (result['pitch'] as int).toDouble();
      _onboarded = true;
    });
    await _action('saveConfig');
  }

  Future<void> _previewVoice() async {
    try {
      await _channel.invokeMethod('previewVoice', {
        'text': tr('Xin chào, mình là $_assistant. Đây là giọng đọc với tốc độ hiện tại.', 'Hi, I am $_assistant. This is how I sound now.'),
        'language': _language, 'speechRate': _speechRate.round(), 'pitch': _pitch.round(),
      });
    } catch (_) {}
  }

  Future<void> _start() async {
    if (_busy || !_loadedConfig) return;
    final accepted = await showDialog<bool>(context: context, builder: (context) => AlertDialog(
      title: Text(tr('Bật trợ lý ngoài app', 'Enable assistant outside the app')),
      content: Text(tr(
        'Nút nổi và thông báo cho phép bạn bấm Nghe khi đang dùng app khác. Dịch vụ giọng nói của thiết bị có thể gửi âm thanh lên máy chủ. Câu bạn nói hoặc gõ được gửi tới Gemini (Google, qua Firebase) để tạo câu trả lời, rồi đọc bằng bộ đọc Android. Ứng dụng chỉ giữ tối đa 100 tin nhắn tạm trong bộ nhớ, không lưu audio hoặc hội thoại lên ổ đĩa; chưa có PIN. Nếu bật “Tự nghe câu gọi”, micro chờ câu gọi bằng nhận dạng trên máy khi màn hình mở. Khi đọc, micro tắt; dùng nút Dừng đọc để ngắt. Đừng nói mật khẩu hay thông tin nhạy cảm.',
        'The overlay and notification let you tap Listen while using other apps. Your device speech service may send audio to a server. What you say or type is sent to Gemini (Google, via Firebase) to generate a reply, which Android TTS reads aloud. The app keeps up to 100 messages temporarily in memory; it does not save audio or conversations to disk. PIN is not connected. With “Listen for wake phrase” on, the mic waits for it using on-device recognition while the screen is unlocked. Microphone is off during playback; use Stop speaking to interrupt. Do not share passwords or sensitive data.',
      )),
      actions: [
        TextButton(onPressed: () => Navigator.pop(context, false), child: Text(tr('Hủy', 'Cancel'))),
        FilledButton(onPressed: () => Navigator.pop(context, true), child: Text(tr('Bật phiên', 'Enable session'))),
      ],
    ));
    if (accepted == true && mounted) {
      // Save the visible settings first, so service and Flutter agree.
      await _action('saveConfig');
      if (mounted && _error == null) await _action('start');
    }
  }

  String _status() {
    if (_state['speaking'] == true) return tr('Đang đọc · Micro tắt', 'Speaking · Microphone off');
    if (_thinking) return tr('$_assistant đang suy nghĩ…', '$_assistant is thinking…');
    final value = _state['message'];
    if (value == 'startFailed') return tr('Không bật được dịch vụ. Kiểm tra quyền và log Run.', 'Service failed to start. Check permissions and Run logs.');
    if (!_running) return tr('Phiên giọng nói đang tắt · Vẫn trò chuyện bằng chữ với AI được', 'Voice session off · You can still chat with the AI by typing');
    return switch (value) {
      'listening' => tr('Micro đang nghe', 'Microphone listening'),
      'processing' => tr('Đang nhận kết quả', 'Finalizing speech'),
      'clarify' => tr('Bạn muốn dừng tác vụ nào?', 'Which task do you want to stop?'),
      'noTask' => tr('Tác vụ đó chưa chạy trong demo.', 'That task is not running in this demo.'),
      'wake' => tr('Đã nhận câu gọi sau khi bấm micro.', 'Call phrase recognized after tapping the microphone.'),
      'result' => tr('Đã trả lời.', 'Answered.'),
      'network' => tr('Lỗi mạng của dịch vụ giọng nói.', 'Speech service network error.'),
      'unavailable' => tr('Thiết bị thiếu dịch vụ nhận giọng nói.', 'Speech recognition unavailable on device.'),
      'permission' => tr('Thiếu quyền micro.', 'Microphone permission missing.'),
      'noSpeech' => tr('Chưa nghe rõ, hãy thử lại.', 'No clear speech; try again.'),
      'language' => tr('Dịch vụ chưa hỗ trợ ngôn ngữ đã chọn.', 'Selected language unavailable.'),
      'recognition' => tr('Lỗi nhận giọng nói, hãy thử lại.', 'Speech recognition error; retry.'),
      'screenLocked' => tr('Đã dừng nghe khi khóa màn hình.', 'Listening stopped when screen locked.'),
      'wakeHeard' => tr('Đã nghe câu gọi.', 'Wake phrase heard.'),
      _ => _state['wake'] == 'waiting'
          ? tr('Đang chờ câu gọi “Hey $_assistant” · hoặc bấm Nghe', 'Waiting for “Hey $_assistant” · or tap Listen')
          : _state['wake'] == 'unavailable'
              ? tr('Máy chưa có nhận dạng giọng nói trên thiết bị nên chưa tự nghe câu gọi được. Bấm Nghe để nói.', 'On-device speech recognition unavailable, so hands-free wake is off. Tap Listen.')
              : tr('Nút nổi đang bật · Micro tắt · Bấm Nghe để gọi', 'Overlay enabled · Microphone off · Tap Listen'),
    };
  }

  Widget _card(List<Widget> children) => Card(elevation: 0, color: Colors.white,
    child: Padding(padding: const EdgeInsets.all(18), child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: children)));

  Widget _permission(String title, String key, String action) => ListTile(
    contentPadding: EdgeInsets.zero,
    leading: Icon(_state[key] == true ? Icons.check_circle : Icons.radio_button_unchecked, color: _state[key] == true ? Colors.green : Colors.grey),
    title: Text(title),
    trailing: TextButton(onPressed: _busy || _running ? null : () => _action(action), child: Text(tr('Cấp quyền', 'Allow'))),
  );

  String _label(String key) => switch (key) {
    'wake' => tr('Câu gọi — lưu để tích hợp đánh thức sau', 'Call phrases — saved for future wake detection'),
    'stopListening' => tr('Dừng nghe', 'Stop listening'),
    'stopSpeaking' => tr('Dừng đọc — khi đang phát tiếng, dùng nút Dừng đọc', 'Stop speaking — use the button during playback'),
    'stopSearching' => tr('Dừng tìm kiếm — tác vụ chưa kết nối', 'Stop searching — task not connected'),
    _ => tr('Kết thúc phiên nói / trở về chờ', 'End conversation / return to standby'),
  };

  void _scrollChat() {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted && _chatScroll.hasClients) {
        _chatScroll.animateTo(_chatScroll.position.maxScrollExtent,
          duration: const Duration(milliseconds: 200), curve: Curves.easeOut);
      }
    });
  }

  Future<void> _send() async {
    final text = _input.text.trim();
    if (text.isEmpty || _busy || _listening || _thinking || _state['speaking'] == true) return;
    setState(() { _busy = true; _error = null; });
    try {
      await _channel.invokeMethod('sendText', {'text': text, 'english': _english});
      if (!mounted) return;
      _input.clear();
      FocusScope.of(context).unfocus();
      await _refresh();
    } catch (_) {
      if (mounted) setState(() { _error = tr('Chưa gửi được. Nội dung vẫn ở ô nhập; hãy thử lại.', 'Could not send. Your draft is still here; please retry.'); });
    } finally {
      if (mounted) setState(() { _busy = false; });
    }
  }

  Future<void> _clearChat() async {
    final yes = await showDialog<bool>(context: context, builder: (context) => AlertDialog(
      title: Text(tr('Xóa trò chuyện tạm?', 'Clear temporary chat?')),
      content: Text(tr('Xóa các tin nhắn trong phiên và dừng nghe, dừng đọc. Không thể khôi phục.', 'Delete session messages and stop listening and speaking. This cannot be undone.')),
      actions: [
        TextButton(onPressed: () => Navigator.pop(context, false), child: Text(tr('Hủy', 'Cancel'))),
        FilledButton(onPressed: () => Navigator.pop(context, true), child: Text(tr('Xóa', 'Clear'))),
      ],
    ));
    if (yes == true && mounted) await _action('clearChat');
  }

  Future<void> _showGuide() async {
    if (_guideOpen || !mounted) return;
    _guideOpen = true;
    var step = 0;
    final titles = [
      tr('Bạn ra lệnh, trợ lý giúp bạn thực hiện', 'You ask, your assistant helps'),
      tr('1. Trò chuyện bằng chữ', '1. Chat by typing'),
      tr('2. Nói và nghe phản hồi', '2. Speak and hear replies'),
      tr('3. Dùng ngoài ứng dụng', '3. Use outside the app'),
      tr('4. Bạn kiểm soát dữ liệu', '4. You control your data'),
    ];
    final descriptions = [
      tr('$_assistant hỗ trợ soạn và sửa văn bản, dịch thuật, giải đáp câu hỏi bằng AI Gemini. Hiện dùng được: trò chuyện bằng chữ, nhận giọng nói, đọc câu trả lời và nút nổi. Gmail, trang sinh viên, đặt lịch và thao tác app khác chưa kết nối.', '$_assistant helps with writing, translation and questions using Gemini AI. Available now: typed chat, speech recognition, spoken replies and overlay controls. Gmail, student portals, scheduling and actions in other apps are not connected.'),
      tr('Nhập nội dung ở tab Trò chuyện rồi bấm Gửi. Nhập chữ không cần quyền micro. Khi phiên trợ lý tắt, AI trả lời bằng chữ; khi bật phiên, câu trả lời còn được đọc thành tiếng.', 'Type in Chat and tap Send. Typing does not require microphone access. With the session off, the AI replies in text; with it on, replies are also spoken.'),
      tr('Mở tab Điều khiển, cấp quyền và bật phiên trợ lý. Sau đó bấm micro ở tab Trò chuyện hoặc nút Nghe trên bảng nổi. Khi $_assistant đọc, micro tắt; bấm Dừng đọc trước khi nói tiếp.', 'In Controls, grant permissions and enable a session. Then tap the Chat microphone or Listen on the overlay. While $_assistant speaks, the microphone is off. Tap Stop speaking before your next request.'),
      tr('Nút nổi dùng khi chuyển sang app khác. Bật “Tự nghe câu gọi” trong Điều khiển để gọi “Hey $_assistant” mà không cần bấm. “Dừng nghe”, “Dừng đọc” chỉ dừng tác vụ; “Kết thúc phiên nói” về chờ. “Tắt hoàn toàn” tắt micro và nút nổi. Sửa câu lệnh trong Điều khiển khi phiên đã tắt.', 'Use the overlay while in another app. Turn on “Listen for wake phrase” in Controls to say “Hey $_assistant” hands-free. Stop listening / Stop speaking stop a task; End conversation returns to standby. Full shutdown removes the microphone service and overlay. Edit phrases in Controls while the session is off.'),
      tr('Tin nhắn được gửi tới Gemini (Google, qua Firebase) để tạo câu trả lời. Ứng dụng chỉ giữ tối đa 100 tin nhắn tạm trong bộ nhớ, không tự lưu lịch sử lên máy chủ. Tin nhắn mất khi tiến trình app bị đóng; tắt dịch vụ hoặc khóa màn hình khi dịch vụ bật cũng xóa phiên. Nhà cung cấp nhận giọng nói có thể xử lý âm thanh qua mạng. Bấm ? bất cứ lúc nào để xem lại.', 'Messages are sent to Gemini (Google, via Firebase) to generate replies. Up to 100 messages stay temporarily in memory; the app keeps no server history. Messages disappear when the app process ends; shutting down the service or locking the screen with it active also clears the session. The speech provider may process audio online. Tap ? anytime to revisit this guide.'),
    ];
    try {
      await showDialog<void>(context: context, barrierDismissible: false, builder: (dialogContext) => StatefulBuilder(
        builder: (context, update) => AlertDialog(
          title: Text(titles[step]),
          content: SingleChildScrollView(child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
            Text('${step + 1} / ${titles.length}', style: const TextStyle(color: Colors.indigo)),
            const SizedBox(height: 12), Text(descriptions[step]),
          ])),
          actions: [
            TextButton(onPressed: () => Navigator.pop(dialogContext), child: Text(tr('Bỏ qua', 'Skip'))),
            if (step > 0) TextButton(onPressed: () => update(() { step--; }), child: Text(tr('Trước', 'Back'))),
            FilledButton(onPressed: () {
              if (step == titles.length - 1) { Navigator.pop(dialogContext); }
              else { update(() { step++; }); }
            }, child: Text(step == titles.length - 1 ? tr('Bắt đầu', 'Get started') : tr('Tiếp', 'Next'))),
          ],
        ),
      ));
      await _channel.invokeMethod('completeGuide');
    } catch (_) {
      // Guide remains available through Help if preference saving is unavailable.
    } finally { _guideOpen = false; }
  }

  String _when(String iso) {
    final t = DateTime.tryParse(iso);
    if (t == null) return iso;
    String two(int v) => v.toString().padLeft(2, '0');
    return '${two(t.hour)}:${two(t.minute)} ${two(t.day)}/${two(t.month)}';
  }

  Widget _planCard() {
    final plan = _state['plan'];
    if (plan is! Map) return const SizedBox.shrink();
    final events = (plan['events'] as List? ?? const []).whereType<Map>().toList();
    if (events.isEmpty) return const SizedBox.shrink();
    return Card(
      margin: const EdgeInsets.fromLTRB(12, 4, 12, 4),
      color: const Color(0xFFEFF3FF),
      elevation: 0,
      child: Padding(padding: const EdgeInsets.all(12), child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        Text(tr('Lịch trình đề xuất (${events.length} buổi) · chưa lưu', 'Proposed schedule (${events.length}) · not saved'), style: const TextStyle(fontWeight: FontWeight.bold)),
        const SizedBox(height: 6),
        ConstrainedBox(constraints: const BoxConstraints(maxHeight: 180), child: ListView(shrinkWrap: true, children: [
          for (final e in events) Padding(padding: const EdgeInsets.symmetric(vertical: 3), child: Text(
            '• ${_when(e['start'] as String? ?? '')}–${_when(e['end'] as String? ?? '').split(' ').first}  ${e['title'] ?? ''}',
            style: const TextStyle(fontSize: 13))),
        ])),
        Row(mainAxisAlignment: MainAxisAlignment.end, children: [
          TextButton(onPressed: _busy ? null : () => _action('discardPlan'), child: Text(tr('Bỏ', 'Discard'))),
          FilledButton.icon(onPressed: _busy ? null : () => _action('confirmPlan'), icon: const Icon(Icons.event_available), label: Text(tr('Thêm vào Lịch', 'Add to calendar'))),
        ]),
      ])),
    );
  }

  Future<void> _loadPersonal() async {
    if (!_android) return;
    try {
      final value = await _channel.invokeMapMethod<String, dynamic>('personal');
      if (mounted && value != null) setState(() { _personal = value; });
    } catch (_) {}
  }

  Future<void> _personalAction(String method, [Map<String, Object?>? args]) async {
    try { await _channel.invokeMethod(method, args); } catch (_) {}
    await _loadPersonal();
  }

  Widget _section(String title, IconData icon, List<Widget> children, String empty) => _card([
    Row(children: [Icon(icon, color: const Color(0xFF4263EB)), const SizedBox(width: 8),
      Text(title, style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 16))]),
    const SizedBox(height: 6),
    if (children.isEmpty) Text(empty, style: const TextStyle(color: Colors.black54)) else ...children,
  ]);

  Widget _tasks() {
    final todos = (_personal['todos'] as List? ?? const []).whereType<Map>().toList();
    final reminders = (_personal['reminders'] as List? ?? const []).whereType<Map>().toList();
    final notes = (_personal['notes'] as List? ?? const []).whereType<String>().toList();
    final open = todos.where((t) => t['done'] != true).toList();
    final done = todos.where((t) => t['done'] == true).toList();
    Widget todoTile(Map t) => CheckboxListTile(
      contentPadding: EdgeInsets.zero, controlAffinity: ListTileControlAffinity.leading,
      value: t['done'] == true,
      onChanged: (v) => _personalAction('todoToggle', {'id': t['id'], 'done': v == true}),
      title: Text(t['text'] as String? ?? '', style: TextStyle(decoration: t['done'] == true ? TextDecoration.lineThrough : null)),
      secondary: IconButton(tooltip: tr('Xóa', 'Delete'), icon: const Icon(Icons.delete_outline), onPressed: () => _personalAction('todoDelete', {'id': t['id']})),
    );
    return RefreshIndicator(onRefresh: _loadPersonal, child: Center(child: ConstrainedBox(constraints: const BoxConstraints(maxWidth: 620), child: ListView(padding: const EdgeInsets.all(16), children: [
      Text(tr('Việc của tôi', 'My tasks'), style: const TextStyle(fontSize: 24, fontWeight: FontWeight.bold)),
      const SizedBox(height: 4),
      Text(tr('Lưu trên máy, không cần AI. Bạn cũng có thể nói: “Nhắc tôi 8 giờ tối uống thuốc”, “Thêm việc mua sữa”, “Tôi còn việc gì”, “Xong việc 1”, “Hôm nay tôi có gì”, “Mỗi ngày 7 giờ sáng nhắc tôi uống nước”, “Chế độ ngủ, báo thức 6 giờ”. Từ app khác, bấm Chia sẻ → “Lưu vào trợ lý”.',
        'Stored on this device, no AI needed. You can also say: “Remind me at 8 pm to take medicine”, “Add task buy milk”, “What are my tasks”, “Done task 1”, “What’s my day”, “Remind me every day at 7 am to drink water”, “Good night, alarm at 6”. From other apps, tap Share → “Lưu vào trợ lý”.'),
        style: const TextStyle(color: Colors.black54, fontSize: 13)),
      const SizedBox(height: 12),
      _section(tr('Việc cần làm (${open.length})', 'To do (${open.length})'), Icons.check_circle_outline, [
        Row(children: [
          Expanded(child: TextField(controller: _todoInput, maxLength: 300, decoration: InputDecoration(hintText: tr('Thêm việc mới…', 'Add a task…'), counterText: '', isDense: true, border: const OutlineInputBorder()),
            onSubmitted: (v) { if (v.trim().isNotEmpty) { _personalAction('todoAdd', {'text': v.trim()}); _todoInput.clear(); } })),
          IconButton(tooltip: tr('Thêm', 'Add'), icon: const Icon(Icons.add_circle), onPressed: () {
            final v = _todoInput.text.trim(); if (v.isNotEmpty) { _personalAction('todoAdd', {'text': v}); _todoInput.clear(); }
          }),
        ]),
        for (final t in open) todoTile(t),
        if (done.isNotEmpty) Padding(padding: const EdgeInsets.only(top: 8), child: Text(tr('Đã xong', 'Done'), style: const TextStyle(color: Colors.black54))),
        for (final t in done.reversed.take(10)) todoTile(t),
      ], ''),
      _section(tr('Lời nhắc sắp tới (${reminders.length})', 'Upcoming reminders (${reminders.length})'), Icons.notifications_active_outlined, [
        for (final r in reminders) ListTile(contentPadding: EdgeInsets.zero, leading: const Icon(Icons.alarm),
          title: Text(r['text'] as String? ?? ''), subtitle: Text(r['when'] as String? ?? ''),
          trailing: IconButton(tooltip: tr('Hủy nhắc', 'Cancel'), icon: const Icon(Icons.delete_outline), onPressed: () => _personalAction('reminderDelete', {'id': r['id']}))),
      ], tr('Chưa có lời nhắc. Thử nói: “Nhắc tôi sau 10 phút uống nước”.', 'No reminders. Try: “Remind me in 10 minutes to drink water”.')),
      _section(tr('Ghi chú (${notes.length})', 'Notes (${notes.length})'), Icons.sticky_note_2_outlined, [
        for (var i = notes.length - 1; i >= 0 && i >= notes.length - 30; i--) ListTile(contentPadding: EdgeInsets.zero, leading: const Icon(Icons.notes),
          title: Text(notes[i]),
          trailing: IconButton(tooltip: tr('Xóa', 'Delete'), icon: const Icon(Icons.delete_outline), onPressed: () => _personalAction('noteDelete', {'index': i}))),
      ], tr('Chưa có ghi chú. Thử nói: “Ghi lại giúp tôi mai mua dưa hấu”.', 'No notes. Try: “Note: buy watermelon tomorrow”.')),
    ]))));
  }

  Widget _chat() {
    final messages = (_state['messages'] as List? ?? []).whereType<Map>().toList();
    final speaking = _state['speaking'] == true;
    return Center(child: ConstrainedBox(constraints: const BoxConstraints(maxWidth: 720), child: Column(children: [
      Padding(padding: const EdgeInsets.fromLTRB(16, 10, 8, 0), child: Row(children: [
        Expanded(child: Text(tr('Trò chuyện với ', 'Chat with ') + _assistant, style: Theme.of(context).textTheme.titleLarge)),
        IconButton(tooltip: tr('Xóa trò chuyện', 'Clear chat'), onPressed: _busy || messages.isEmpty ? null : _clearChat, icon: const Icon(Icons.delete_outline)),
      ])),
      Padding(padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 6), child: Text(
        tr('AI: Gemini qua Firebase · Tin nhắn được gửi tới Google để tạo câu trả lời · Chỉ giữ tạm trong máy', 'AI: Gemini via Firebase · Messages are sent to Google to generate replies · Kept temporarily on device'),
        style: const TextStyle(color: Colors.black54, fontSize: 12))),
      Padding(padding: const EdgeInsets.symmetric(horizontal: 16), child: Text(_status(), style: const TextStyle(color: Colors.indigo))),
      if (_error != null) Padding(padding: const EdgeInsets.all(8), child: Text(_error!, style: const TextStyle(color: Colors.red))),
      if (['missingVoice', 'unavailable', 'error', 'timeout'].contains(_state['voiceStatus'])) Padding(
        padding: const EdgeInsets.all(8), child: Text(tr('Chưa phát được tiếng. Kiểm tra giọng đọc ngoại tuyến trong cài đặt Android.', 'Speech unavailable. Check offline voices in Android settings.'), style: const TextStyle(color: Colors.red))),
      Expanded(child: messages.isEmpty ? Center(child: Padding(padding: const EdgeInsets.all(24), child: Text(
        tr('Bạn muốn $_assistant giúp gì?\nThử: “Đặt báo thức 6 giờ sáng”, “Hẹn giờ 10 phút”, “Mở YouTube”, “Thêm lịch họp 3 giờ chiều mai”, “Ghi chú mua sữa”.\n$_assistant trả lời bằng AI Gemini. Đừng gửi mật khẩu hay thông tin nhạy cảm.', 'How can $_assistant help?\nTry: “Set an alarm for 6 am”, “Timer 10 minutes”, “Open YouTube”, “Add a meeting tomorrow at 3 pm”, “Note: buy milk”.\n$_assistant answers with Gemini AI. Do not send passwords or sensitive data.'), textAlign: TextAlign.center)))
        : ListView.builder(controller: _chatScroll, padding: const EdgeInsets.all(16), itemCount: messages.length,
          itemBuilder: (context, index) {
            final item = messages[index];
            final user = item['role'] == 'user';
            return Align(alignment: user ? Alignment.centerRight : Alignment.centerLeft, child: Container(
              constraints: const BoxConstraints(maxWidth: 480), margin: const EdgeInsets.only(bottom: 12), padding: const EdgeInsets.all(14),
              decoration: BoxDecoration(color: user ? const Color(0xFFE5E8FF) : Colors.white, borderRadius: BorderRadius.circular(18)),
              child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                Text(user ? tr('Bạn', 'You') : _assistant, style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 12)),
                const SizedBox(height: 6), SelectableText(item['text'] as String? ?? ''),
                if (!user && ((item['sources'] as List?)?.isNotEmpty == true || (item['searchHtml'] as String?)?.isNotEmpty == true))
                  GroundingView(
                    key: ValueKey('grounding-${item['id']}'),
                    sources: (item['sources'] as List? ?? const []).whereType<Map>().toList(),
                    searchHtml: item['searchHtml'] as String? ?? '',
                    english: _english,
                  ),
              ]),
            ));
          })),
      _planCard(),
      if (_thinking) const Padding(padding: EdgeInsets.symmetric(horizontal: 24, vertical: 4), child: LinearProgressIndicator()),
      if (_listening) Padding(padding: const EdgeInsets.all(8), child: Text((_state['transcript'] as String?)?.isNotEmpty == true ? _state['transcript'] as String : tr('Đang nghe…', 'Listening…'))),
      if (speaking) TextButton.icon(onPressed: _busy ? null : () => _action('stopSpeaking'), icon: const Icon(Icons.stop_circle_outlined), label: Text(tr('Dừng đọc', 'Stop speaking'))),
      if (!_running) TextButton(onPressed: () => setState(() { _tab = 2; }), child: Text(tr('Bật phiên trong Điều khiển để dùng giọng nói', 'Enable a session in Controls for voice'))),
      Padding(padding: const EdgeInsets.fromLTRB(12, 4, 12, 10), child: Row(crossAxisAlignment: CrossAxisAlignment.end, children: [
        Expanded(child: TextField(key: const Key('chat-input'), controller: _input, minLines: 1, maxLines: 4, maxLength: 4000,
          enabled: !_busy && !_listening && !_thinking && !speaking,
          decoration: InputDecoration(hintText: tr('Nhập yêu cầu…', 'Type a request…'), counterText: '', border: const OutlineInputBorder()))),
        IconButton(key: const Key('chat-mic'), tooltip: _listening ? tr('Dừng nghe', 'Stop listening') : tr('Nghe', 'Listen'),
          onPressed: !_running || _busy || speaking || _thinking ? null : () => _action(_listening ? 'stopListening' : 'listen'),
          icon: Icon(_listening ? Icons.stop : Icons.mic)),
        IconButton(key: const Key('chat-send'), tooltip: tr('Gửi', 'Send'), onPressed: _busy || _listening || _thinking || speaking ? null : _send, icon: const Icon(Icons.send)),
      ])),
    ])));
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('AI Assistant'), actions: [
      IconButton(tooltip: tr('Hướng dẫn', 'Help'), onPressed: _showGuide, icon: const Icon(Icons.help_outline)),
      TextButton.icon(onPressed: _busy || _running ? null : () => setState(() { _english = !_english; }), icon: const Icon(Icons.language), label: Text(_english ? 'Tiếng Việt' : 'English')),
    ]),
    bottomNavigationBar: NavigationBar(selectedIndex: _tab,
      onDestinationSelected: (value) { setState(() { _tab = value; }); if (value == 1) _loadPersonal(); },
      destinations: [
        NavigationDestination(icon: const Icon(Icons.chat_bubble_outline), label: tr('Trò chuyện', 'Chat')),
        NavigationDestination(icon: const Icon(Icons.checklist), label: tr('Việc của tôi', 'My tasks')),
        NavigationDestination(icon: const Icon(Icons.tune), label: tr('Điều khiển', 'Controls')),
      ]),
    body: SafeArea(child: !_android
      ? const Center(child: Text('This background-service demo is for Android.'))
      : _loading ? const Center(child: CircularProgressIndicator())
      : _tab == 0 ? _chat() : _tab == 1 ? _tasks() : Center(child: ConstrainedBox(constraints: const BoxConstraints(maxWidth: 620), child: ListView(padding: const EdgeInsets.all(20), children: [
        Text(tr('Trợ lý ngoài ứng dụng', 'Assistant outside your app'), style: const TextStyle(fontSize: 26, fontWeight: FontWeight.bold)),
        const SizedBox(height: 8),
        Text(tr('Cài đặt giọng nói, nút nổi và câu lệnh. PIN tạm tắt.', 'Voice, overlay and command settings. PIN temporarily off.')),
        if (_busy) const Padding(padding: EdgeInsets.all(8), child: LinearProgressIndicator()),
        if (_error != null) Padding(padding: const EdgeInsets.all(12), child: Text(_error!, style: const TextStyle(color: Colors.red))),
        TextButton(onPressed: _running || _busy ? null : () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const DataChoicesPage())), child: Text(tr('Lựa chọn dữ liệu', 'Data preferences'))),
        _card([
          Text(tr('Quyền cần dùng', 'Required permissions'), style: const TextStyle(fontWeight: FontWeight.bold)),
          _permission(tr('Hiển thị trên ứng dụng khác', 'Display over other apps'), 'overlay', 'overlaySettings'),
          _permission(tr('Micro và thông báo', 'Microphone and notifications'), 'microphone', 'permissions'),
          _permission(tr('Lịch (đọc & thêm lịch trình)', 'Calendar (read & add schedules)'), 'calendar', 'calendarPermission'),
          _permission(tr('Danh bạ (gọi, nhắn theo tên)', 'Contacts (call/text by name)'), 'contacts', 'contactsPermission'),
          _permission(tr('Không làm phiền (chế độ ngủ, làm việc)', 'Do Not Disturb (sleep & work modes)'), 'dnd', 'dndPermission'),
          Text(tr('Thông báo: ', 'Notifications: ') + (_state['notifications'] == true ? tr('Đã cho phép', 'Allowed') : tr('Chưa cho phép', 'Not allowed'))),
          TextButton(onPressed: _busy || _running ? null : () => _action('appSettings'), child: Text(tr('Mở cài đặt ứng dụng', 'Open app settings'))),
        ]),
        _card([
          Text(_status(), style: const TextStyle(fontWeight: FontWeight.bold)),
          const SizedBox(height: 12),
          if (!_running) FilledButton.icon(
            onPressed: _busy || !_loadedConfig || _state['overlay'] != true || _state['microphone'] != true || _state['notifications'] != true ? null : _start,
            icon: const Icon(Icons.bubble_chart), label: Text(tr('Bật nút nổi & phiên trợ lý', 'Enable overlay & assistant session')),
          ) else ...[
            FilledButton.icon(onPressed: _busy || _state['speaking'] == true ? null : () => _action(_listening ? 'stopListening' : 'listen'), icon: Icon(_listening ? Icons.stop : Icons.mic), label: Text(_listening ? tr('Dừng nghe', 'Stop listening') : tr('Nghe một câu', 'Listen to a phrase'))),
            OutlinedButton(onPressed: _busy ? null : () => _action('stopSpeaking'), child: Text(tr('Dừng đọc', 'Stop speaking'))),
            OutlinedButton(onPressed: _busy ? null : () => _action('testVoice'), child: Text(tr('Thử giọng đọc', 'Test voice'))),
            OutlinedButton(onPressed: _busy ? null : () => _action('standby'), child: Text(tr('Kết thúc phiên nói → Chờ', 'End conversation → Standby'))),
            TextButton(onPressed: _busy ? null : () => _action('shutdown'), child: Text(tr('Tắt hoàn toàn micro và nút nổi', 'Shut down microphone and overlay'))),
          ],
          const SizedBox(height: 10),
          SwitchListTile(
            contentPadding: EdgeInsets.zero,
            value: _wakeAuto,
            onChanged: _running || _busy ? null : (v) => setState(() { _wakeAuto = v; }),
            title: Text(tr('Tự nghe câu gọi “Hey $_assistant”', 'Listen for “Hey $_assistant”')),
            subtitle: Text(tr('Khi phiên đang bật và màn hình mở, micro chờ câu gọi. Chỉ nhận dạng trên máy, không gửi âm thanh lên mạng khi chờ; có thể tốn pin hơn. Tắt phiên để đổi.', 'While the session is on and the screen is unlocked, the mic waits for the wake phrase. On-device only while waiting; uses more battery. Turn the session off to change.')),
          ),
        ]),
        _card([
          if ((_state['reply'] as String?)?.isNotEmpty == true) Padding(padding: const EdgeInsets.only(bottom: 12), child: Text(_state['reply'] as String)),
          if (['missingVoice', 'unavailable', 'error', 'timeout'].contains(_state['voiceStatus'])) Text(tr('Chưa phát được tiếng. Kiểm tra giọng đọc ngoại tuyến Việt/Anh trong cài đặt Chuyển văn bản thành giọng nói của Android.', 'Speech unavailable. Check offline Vietnamese/English voice data in Android Text-to-speech settings.'), style: const TextStyle(color: Colors.red)),
          Text(tr('Nội dung nhận được', 'Recognized text'), style: const TextStyle(fontWeight: FontWeight.bold)),
          const SizedBox(height: 10),
          SelectableText((_state['transcript'] as String?)?.isNotEmpty == true ? _state['transcript'] as String : tr('Chưa có nội dung.', 'No text yet.')),
          TextButton(onPressed: !_running || _busy ? null : () => _action('clear'), child: Text(tr('Xóa và dừng nghe', 'Clear and stop listening'))),
        ]),
        _card([
          Text(tr('Tên trợ lý & câu lệnh', 'Assistant name & phrases'), style: const TextStyle(fontWeight: FontWeight.bold)),
          const SizedBox(height: 8),
          Text(tr('Mỗi dòng là một câu lệnh. Để sửa, tắt hoàn toàn phiên trợ lý trước.', 'One phrase per line. Shut down the assistant session before editing.')),
          const SizedBox(height: 14),
          TextField(controller: _name, enabled: !_running && !_busy, maxLength: 24, decoration: InputDecoration(labelText: tr('Tên trợ lý', 'Assistant name'), border: const OutlineInputBorder())),
          const SizedBox(height: 10),
          SegmentedButton<String>(segments: const [ButtonSegment(value: 'vi-VN', label: Text('Tiếng Việt')), ButtonSegment(value: 'en-US', label: Text('English'))], selected: {_language}, onSelectionChanged: _running || _busy ? null : (s) => setState(() { _language = s.first; })),
          const SizedBox(height: 6),
          Text(tr('Ngôn ngữ nhận giọng nói', 'Speech recognition language')),
          for (final entry in _phrases.entries) Padding(padding: const EdgeInsets.only(top: 18), child: TextField(controller: entry.value, enabled: !_running && !_busy, minLines: 2, maxLines: 4, decoration: InputDecoration(labelText: _label(entry.key), alignLabelWithHint: true, border: const OutlineInputBorder()))),
          const SizedBox(height: 18),
          FilledButton(onPressed: _running || _busy || !_loadedConfig ? null : () => _action('saveConfig'), child: Text(tr('Lưu tên và câu lệnh', 'Save name and phrases'))),
        ]),
        _card([
          Text(tr('Giọng đọc', 'Voice'), style: const TextStyle(fontWeight: FontWeight.bold)),
          const SizedBox(height: 8),
          VoiceSliders(rate: _speechRate, pitch: _pitch, english: _english, enabled: !_running && !_busy,
              onRate: (v) => setState(() { _speechRate = v; }), onPitch: (v) => setState(() { _pitch = v; })),
          Wrap(spacing: 8, runSpacing: 8, children: [
            OutlinedButton.icon(onPressed: _busy ? null : _previewVoice, icon: const Icon(Icons.play_arrow), label: Text(tr('Nghe thử', 'Preview'))),
            FilledButton(onPressed: _running || _busy || !_loadedConfig ? null : () => _action('saveConfig'), child: Text(tr('Lưu giọng đọc', 'Save voice'))),
            TextButton(onPressed: _running || _busy || !_loadedConfig ? null : _welcome, child: Text(tr('Mở lại màn chào', 'Show welcome again'))),
          ]),
          if (_running) Padding(padding: const EdgeInsets.only(top: 6), child: Text(tr('Tắt hoàn toàn phiên trợ lý để đổi giọng.', 'Shut down the session to change the voice.'), style: const TextStyle(color: Colors.black54))),
        ]),
        const SizedBox(height: 14),
        Text(tr('AI dùng Gemini qua Firebase: nội dung bạn nói/gõ được gửi tới Google để trả lời. Chưa có thao tác ứng dụng khác, nút vật lý hay bộ nhận câu đánh thức. Ứng dụng không lưu lịch sử. Dịch vụ nhận giọng nói của thiết bị có thể xử lý âm thanh qua mạng.', 'AI uses Gemini via Firebase: what you say or type is sent to Google to reply. Actions in other apps, hardware shortcuts and wake-word detection are not connected. The app keeps no history. The device speech service may process audio online.'), style: const TextStyle(color: Colors.black54, height: 1.5)),
      ])))),
  );
}
