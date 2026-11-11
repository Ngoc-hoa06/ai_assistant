import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:shared_preferences/shared_preferences.dart';
import '../assistant/assistant_page.dart';

/// Retains the original preference key; consent is not a data-collection engine.
class DataChoicesPage extends StatefulWidget {
  const DataChoicesPage({super.key, this.entry = false});
  final bool entry;
  @override
  State<DataChoicesPage> createState() => _DataChoicesPageState();
}

class _DataChoicesPageState extends State<DataChoicesPage> {
  static const _key = 'assistant_settings_v1';
  final _preferences = SharedPreferencesAsync();
  bool _loading = true, _saving = false, _english = false;
  bool? _history, _contribute;
  String? _error;
  String tr(String vi, String en) => _english ? en : vi;
  @override
  void initState() { super.initState(); _load(); }

  Future<void> _load() async {
    try {
      final raw = await _preferences.getString(_key);
      if (!mounted) return;
      if (raw != null) {
        final value = jsonDecode(raw);
        if (value is! Map<String, dynamic> || value['version'] != 1 || value['saveHistory'] is! bool || value['contributeData'] is! bool || value['english'] is! bool) {
          throw const FormatException('Invalid preferences');
        }
        _history = value['saveHistory'] as bool;
        _contribute = value['contributeData'] as bool;
        _english = value['english'] as bool;
        if (widget.entry) { _openAssistant(); return; }
      }
    } catch (_) {
      _error = tr('Không đọc được lựa chọn đã lưu. Hãy chọn lại.', 'Could not read saved preferences. Choose again.');
    }
    if (mounted) setState(() { _loading = false; });
  }

  void _openAssistant() {
    Navigator.of(context).pushReplacement(MaterialPageRoute<void>(builder: (_) => const AssistantPage()));
  }

  Future<void> _save() async {
    if (_saving || _history == null || _contribute == null) return;
    setState(() { _saving = true; _error = null; });
    try {
      await _preferences.setString(_key, jsonEncode({
        'version': 1, 'english': _english,
        'saveHistory': _history, 'contributeData': _contribute,
      }));
      if (!mounted) return;
      if (widget.entry) { _openAssistant(); } else { Navigator.pop(context); }
    } catch (_) {
      if (mounted) setState(() { _error = tr('Chưa lưu được. Hãy thử lại.', 'Could not save. Try again.'); });
    } finally { if (mounted) setState(() { _saving = false; }); }
  }

  Widget _choice(String title, String description, bool? value, ValueChanged<bool> change) => Card(
    child: Padding(padding: const EdgeInsets.all(18), child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      Text(title, style: const TextStyle(fontSize: 18, fontWeight: FontWeight.bold)),
      const SizedBox(height: 10), Text(description), const SizedBox(height: 12),
      Wrap(spacing: 12, children: [
        ChoiceChip(label: Text(tr('Không đồng ý', 'Decline')), selected: value == false, onSelected: _saving ? null : (_) => change(false)),
        ChoiceChip(label: Text(tr('Đồng ý', 'Agree')), selected: value == true, onSelected: _saving ? null : (_) => change(true)),
      ]),
    ])),
  );

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: Text(tr('Lựa chọn dữ liệu', 'Data preferences')), actions: [
      TextButton(onPressed: _loading || _saving ? null : () => setState(() { _english = !_english; }), child: Text(_english ? 'Tiếng Việt' : 'English')),
    ]),
    body: _loading ? const Center(child: CircularProgressIndicator()) : SafeArea(child: Center(child: ConstrainedBox(
      constraints: const BoxConstraints(maxWidth: 620), child: ListView(padding: const EdgeInsets.all(20), children: [
        Text(tr('Trợ lý của bạn. Lựa chọn của bạn.', 'Your assistant. Your choice.'), style: const TextStyle(fontSize: 26, fontWeight: FontWeight.bold)),
        const SizedBox(height: 12),
        Text(tr('Bạn vẫn dùng được trợ lý nếu từ chối cả hai mục.', 'You can use the assistant even if you decline both options.')),
        _choice(tr('Lưu lịch sử hội thoại', 'Save conversation history'), tr('Lưu lựa chọn cho tính năng lịch sử trong tương lai. Bản này chưa lưu hội thoại.', 'Preference for future history features. This version does not save conversations.'), _history, (v) => setState(() { _history = v; })),
        _choice(tr('Đóng góp cải thiện trợ lý', 'Help improve the assistant'), tr('Lựa chọn độc lập với lịch sử. Bản này chưa thu thập dữ liệu huấn luyện; sẽ giải thích cụ thể và xin xác nhận lại khi triển khai.', 'Separate from history. No training data is collected in this version; details and renewed confirmation will be provided when implemented.'), _contribute, (v) => setState(() { _contribute = v; })),
        const SizedBox(height: 12),
        Text(tr('Chỉ lưu lựa chọn trên thiết bị. Nhận giọng nói có thông báo riêng trước khi bật.', 'Only preferences are saved on the device. Speech processing has a separate notice before enabling.')),
        if (_error != null) Padding(padding: const EdgeInsets.all(12), child: Text(_error!, style: const TextStyle(color: Colors.red))),
        const SizedBox(height: 16),
        FilledButton(onPressed: _saving || _history == null || _contribute == null ? null : _save, child: Text(_saving ? tr('Đang lưu…', 'Saving…') : tr('Lưu và tiếp tục', 'Save and continue'))),
      ]),
    ))),
  );
}
