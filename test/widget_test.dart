import 'package:ai_assistant/features/assistant/assistant_page.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('kiki/assistant');
  final calls = <String>[];
  final messages = <Map<String, Object>>[];
  var seen = true;
  var failSend = false;
  var speaking = false;
  var id = 0;
  setUp(() {
    debugDefaultTargetPlatformOverride = TargetPlatform.android;
    calls.clear(); messages.clear(); seen = true; failSend = false; speaking = false; id = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      switch (call.method) {
        case 'config': return {
          'name': 'KiKi', 'language': 'vi-VN', 'english': false,
          'wake': ['Hey KiKi'], 'stopListening': ['Dừng nghe'],
          'stopSpeaking': ['Dừng đọc'], 'stopSearching': ['Dừng tìm kiếm'], 'standby': ['Tắt KiKi'],
        };
        case 'guideSeen': return seen;
        case 'completeGuide': seen = true; return null;
        case 'state': return {
          'running': false, 'listening': false, 'speaking': speaking,
          'message': 'off', 'messages': List.of(messages),
        };
        case 'sendText':
          if (failSend) throw PlatformException(code: 'FAIL');
          final args = call.arguments as Map;
          messages.add({'id': ++id, 'role': 'user', 'text': args['text'] as String});
          messages.add({'id': ++id, 'role': 'assistant', 'text': 'AI chưa kết nối.'});
          return null;
        case 'clearChat': messages.clear(); return null;
        default: return null;
      }
    });
  });
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null);
    debugDefaultTargetPlatformOverride = null;
  });
  Future<void> mount(WidgetTester tester) async {
    await tester.pumpWidget(const MaterialApp(home: AssistantPage()));
    await tester.pumpAndSettle();
  }
  Future<void> close(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox());
    await tester.pump();
  }
  testWidgets('Typed chat works without microphone permissions or starting service', (tester) async {
    await mount(tester);
    await tester.enterText(find.byKey(const Key('chat-input')), 'Xin chào');
    await tester.tap(find.byKey(const Key('chat-send')));
    await tester.pumpAndSettle();
    expect(find.text('Xin chào'), findsOneWidget);
    expect(find.text('AI chưa kết nối.'), findsOneWidget);
    expect(calls, isNot(contains('permissions')));
    expect(calls, isNot(contains('start')));
    expect(calls, isNot(contains('listen')));
    await close(tester);
  });
  testWidgets('Send failure preserves draft', (tester) async {
    failSend = true;
    await mount(tester);
    await tester.enterText(find.byKey(const Key('chat-input')), 'Bản nháp');
    await tester.tap(find.byKey(const Key('chat-send')));
    await tester.pumpAndSettle();
    expect(tester.widget<TextField>(find.byKey(const Key('chat-input'))).controller!.text, 'Bản nháp');
    expect(messages, isEmpty);
    await close(tester);
  });
  testWidgets('First-run guide can be skipped and reopened without enabling microphone', (tester) async {
    seen = false;
    await mount(tester);
    expect(find.text('Bạn ra lệnh, trợ lý giúp bạn thực hiện'), findsOneWidget);
    await tester.tap(find.text('Bỏ qua'));
    await tester.pumpAndSettle();
    expect(seen, isTrue);
    await tester.tap(find.byTooltip('Hướng dẫn'));
    await tester.pumpAndSettle();
    expect(find.text('Bạn ra lệnh, trợ lý giúp bạn thực hiện'), findsOneWidget);
    await tester.tap(find.text('Bỏ qua'));
    await tester.pumpAndSettle();
    expect(calls, isNot(contains('start')));
    await close(tester);
  });
  testWidgets('Repeated polling does not duplicate identical messages', (tester) async {
    messages.add({'id': ++id, 'role': 'user', 'text': 'Lặp lại'});
    messages.add({'id': ++id, 'role': 'user', 'text': 'Lặp lại'});
    await mount(tester);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pump(const Duration(seconds: 3));
    await tester.pumpAndSettle();
    expect(find.text('Lặp lại'), findsNWidgets(2));
    await close(tester);
  });
  testWidgets('Clear requires confirmation', (tester) async {
    messages.add({'id': ++id, 'role': 'user', 'text': 'Nội dung tạm'});
    await mount(tester);
    await tester.tap(find.byTooltip('Xóa trò chuyện'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Hủy'));
    await tester.pumpAndSettle();
    expect(messages, isNotEmpty);
    expect(calls, isNot(contains('clearChat')));
    await tester.tap(find.byTooltip('Xóa trò chuyện'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Xóa'));
    await tester.pumpAndSettle();
    expect(messages, isEmpty);
    await close(tester);
  });
  testWidgets('Speaking disables sending and microphone', (tester) async {
    speaking = true;
    await mount(tester);
    expect(tester.widget<IconButton>(find.byKey(const Key('chat-send'))).onPressed, isNull);
    expect(tester.widget<IconButton>(find.byKey(const Key('chat-mic'))).onPressed, isNull);
    await close(tester);
  });
}
