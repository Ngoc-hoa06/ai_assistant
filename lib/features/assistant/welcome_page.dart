import 'package:flutter/material.dart';
import '../../core/platform/assistant_channel.dart';

/// Màn hình chào lần đầu: đặt tên trợ lý, chọn ngôn ngữ, chỉnh giọng đọc.
/// Trả về map {name, language, english, speechRate, pitch} khi người dùng bấm Bắt đầu.
class WelcomePage extends StatefulWidget {
  const WelcomePage({super.key, required this.initialName, required this.initialLanguage, required this.speechRate, required this.pitch});
  final String initialName;
  final String initialLanguage;
  final int speechRate;
  final int pitch;
  @override
  State<WelcomePage> createState() => _WelcomePageState();
}

class _WelcomePageState extends State<WelcomePage> {
  static const _channel = AssistantChannel.instance;
  late final _name = TextEditingController(text: widget.initialName);
  late String _language = widget.initialLanguage;
  late double _rate = widget.speechRate.toDouble();
  late double _pitch = widget.pitch.toDouble();
  int _step = 0;

  bool get _en => _language == 'en-US';
  String tr(String vi, String en) => _en ? en : vi;
  String get _assistant => _name.text.trim().isEmpty ? 'KiKi' : _name.text.trim();

  @override
  void dispose() { _name.dispose(); super.dispose(); }

  Future<void> _preview() async {
    try {
      await _channel.invokeMethod('previewVoice', {
        'text': tr('Xin chào, mình là $_assistant. Mình có thể đặt báo thức, nhắc việc, gọi điện và trả lời câu hỏi cho bạn.',
            'Hi, I am $_assistant. I can set alarms, remind you, make calls and answer your questions.'),
        'language': _language, 'speechRate': _rate.round(), 'pitch': _pitch.round(),
      });
    } catch (_) {
      if (mounted) ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(tr('Chưa phát được giọng đọc. Kiểm tra giọng đọc ngoại tuyến trong cài đặt Android.', 'Could not play the voice. Check offline voices in Android settings.'))));
    }
  }

  void _finish() => Navigator.pop(context, {
    'name': _assistant, 'language': _language, 'english': _en,
    'speechRate': _rate.round(), 'pitch': _pitch.round(),
  });

  Widget _page(List<Widget> children) => ListView(padding: const EdgeInsets.fromLTRB(24, 32, 24, 24), children: children);

  @override
  Widget build(BuildContext context) {
    final pages = [
      _page([
        const Icon(Icons.waving_hand, size: 56, color: Colors.deepPurple),
        const SizedBox(height: 16),
        Text(tr('Chào bạn!', 'Welcome!'), style: Theme.of(context).textTheme.headlineMedium),
        const SizedBox(height: 12),
        Text(tr('Trước tiên, chọn ngôn ngữ và đặt tên cho trợ lý của riêng bạn. Bạn sẽ gọi trợ lý bằng tên này, ví dụ “Hey $_assistant”.',
            'First, pick a language and name your own assistant. You will call it by this name, e.g. “Hey $_assistant”.')),
        const SizedBox(height: 24),
        SegmentedButton<String>(
          segments: const [ButtonSegment(value: 'vi-VN', label: Text('Tiếng Việt')), ButtonSegment(value: 'en-US', label: Text('English'))],
          selected: {_language}, onSelectionChanged: (s) => setState(() { _language = s.first; }),
        ),
        const SizedBox(height: 20),
        TextField(controller: _name, maxLength: 24, onChanged: (_) => setState(() {}),
            decoration: InputDecoration(labelText: tr('Tên trợ lý', 'Assistant name'), hintText: 'KiKi', border: const OutlineInputBorder())),
      ]),
      _page([
        const Icon(Icons.record_voice_over, size: 56, color: Colors.deepPurple),
        const SizedBox(height: 16),
        Text(tr('Giọng của $_assistant', '$_assistant\'s voice'), style: Theme.of(context).textTheme.headlineMedium),
        const SizedBox(height: 12),
        Text(tr('Chỉnh tốc độ và cao độ cho dễ nghe, rồi bấm Nghe thử.', 'Adjust speed and pitch until it sounds right, then tap Preview.')),
        const SizedBox(height: 20),
        VoiceSliders(rate: _rate, pitch: _pitch, english: _en,
            onRate: (v) => setState(() { _rate = v; }), onPitch: (v) => setState(() { _pitch = v; })),
        const SizedBox(height: 8),
        OutlinedButton.icon(onPressed: _preview, icon: const Icon(Icons.play_arrow), label: Text(tr('Nghe thử', 'Preview'))),
      ]),
      _page([
        const Icon(Icons.check_circle, size: 56, color: Colors.green),
        const SizedBox(height: 16),
        Text(tr('Sẵn sàng!', 'All set!'), style: Theme.of(context).textTheme.headlineMedium),
        const SizedBox(height: 12),
        Text(tr('Bạn có thể gõ hoặc nói, ví dụ:', 'You can type or speak, for example:')),
        const SizedBox(height: 10),
        for (final s in _en
            ? ['“Hey $_assistant, wake me up at 6:30”', '“Remind me to call mom in 20 minutes”', '“Add buy milk to my list”', '“What\'s on today?”']
            : ['“Hey $_assistant, đánh thức tôi lúc 6 rưỡi”', '“20 phút nữa nhắc tôi gọi cho mẹ”', '“Thêm việc mua sữa”', '“Hôm nay có gì?”'])
          Padding(padding: const EdgeInsets.symmetric(vertical: 4), child: Row(children: [const Icon(Icons.chevron_right, size: 18), const SizedBox(width: 6), Expanded(child: Text(s))])),
        const SizedBox(height: 16),
        Text(tr('Việc đơn giản chạy ngay trên máy, không cần mạng. Câu hỏi khó mới dùng AI. Bạn đổi tên hoặc giọng bất cứ lúc nào trong mục Điều khiển.',
            'Simple tasks run on the phone without internet; only hard questions use AI. Change the name or voice anytime under Controls.'),
            style: const TextStyle(color: Colors.black54)),
      ]),
    ];
    return PopScope(
      canPop: false,
      child: Scaffold(
        body: SafeArea(child: Column(children: [
          Expanded(child: pages[_step]),
          Padding(padding: const EdgeInsets.all(16), child: Row(children: [
            for (var i = 0; i < pages.length; i++)
              Container(margin: const EdgeInsets.only(right: 6), width: 8, height: 8,
                  decoration: BoxDecoration(shape: BoxShape.circle, color: i == _step ? Colors.deepPurple : Colors.black26)),
            const Spacer(),
            if (_step > 0) TextButton(onPressed: () => setState(() { _step--; }), child: Text(tr('Quay lại', 'Back'))),
            const SizedBox(width: 8),
            FilledButton(
              onPressed: _step < pages.length - 1 ? () => setState(() { _step++; }) : _finish,
              child: Text(_step < pages.length - 1 ? tr('Tiếp', 'Next') : tr('Bắt đầu', 'Start')),
            ),
          ])),
        ])),
      ),
    );
  }
}

/// Hai thanh trượt tốc độ / cao độ giọng đọc (dùng chung cho màn chào và mục Điều khiển).
class VoiceSliders extends StatelessWidget {
  const VoiceSliders({super.key, required this.rate, required this.pitch, required this.english, required this.onRate, required this.onPitch, this.enabled = true});
  final double rate;
  final double pitch;
  final bool english;
  final bool enabled;
  final ValueChanged<double> onRate;
  final ValueChanged<double> onPitch;

  String _speedLabel(double v) => v < 85 ? (english ? 'slow' : 'chậm') : v > 115 ? (english ? 'fast' : 'nhanh') : (english ? 'normal' : 'vừa');

  @override
  Widget build(BuildContext context) => Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
    Text('${english ? 'Speed' : 'Tốc độ đọc'}: ${rate.round()}% (${_speedLabel(rate)})'),
    Slider(value: rate, min: 50, max: 200, divisions: 30, label: '${rate.round()}%', onChanged: enabled ? onRate : null),
    Text('${english ? 'Pitch' : 'Cao độ giọng'}: ${pitch.round()}%'),
    Slider(value: pitch, min: 50, max: 200, divisions: 30, label: '${pitch.round()}%', onChanged: enabled ? onPitch : null),
  ]);
}
