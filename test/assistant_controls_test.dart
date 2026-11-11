import 'package:ai_assistant/features/assistant/assistant_page.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('kiki/assistant');
  final calls = <String>[];
  var running = false;
  var speaking = false;
  final config = <String, dynamic>{
    'name': 'KiKi', 'wake': ['Hey KiKi'],
    'stopListening': ['Dừng nghe'], 'stopSpeaking': ['Dừng đọc'],
    'stopSearching': ['Dừng tìm kiếm'], 'standby': ['Tắt KiKi'],
    'language': 'vi-VN', 'english': false,
  };

  setUp(() {
    debugDefaultTargetPlatformOverride = TargetPlatform.android;
    calls.clear();
    running = false;
    speaking = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      switch (call.method) {
        case 'config': return config;
        case 'state': return {
          'running': running, 'listening': false, 'speaking': speaking,
          'message': running ? 'ready' : 'off', 'transcript': '',
          'overlay': true, 'microphone': true, 'notifications': true,
        };
        case 'saveConfig': return call.arguments;
        case 'start': running = true; return null;
        case 'stopSpeaking': speaking = false; return null;
        case 'shutdown': running = false; return null;
        default: return null;
      }
    });
  });
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null);
    debugDefaultTargetPlatformOverride = null;
  });

  Future<void> mount(WidgetTester tester) async {
    tester.view.physicalSize = const Size(1080, 2200);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(const MaterialApp(home: AssistantPage()));
    await tester.pumpAndSettle();
    await tester.tap(find.text("Điều khiển"));
    await tester.pumpAndSettle();
  }
  Future<void> unmount(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox());
    await tester.pump();
  }

  testWidgets('Opening the page never starts microphone or asks permissions', (tester) async {
    await mount(tester);
    expect(calls, isNot(contains('start')));
    expect(calls, isNot(contains('listen')));
    expect(calls, isNot(contains('permissions')));
    expect(find.text('Trợ lý ngoài ứng dụng'), findsOneWidget);
    await unmount(tester);
  });

  testWidgets('Cancelling disclosure does not enable the session', (tester) async {
    await mount(tester);
    await tester.tap(find.text('Bật nút nổi & phiên trợ lý'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Hủy'));
    await tester.pumpAndSettle();
    expect(calls, isNot(contains('start')));
    await unmount(tester);
  });

  testWidgets('Confirm saves visible configuration before starting native session', (tester) async {
    await mount(tester);
    await tester.tap(find.text('Bật nút nổi & phiên trợ lý'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Bật phiên'));
    await tester.pumpAndSettle();
    expect(calls.indexOf('saveConfig'), lessThan(calls.indexOf('start')));
    expect(calls, contains('start'));
    expect(calls, isNot(contains('listen')));
    await unmount(tester);
  });

  testWidgets('Switching apps does not shut down the user-enabled native session', (tester) async {
    running = true;
    await mount(tester);
    calls.clear();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    await tester.pump();
    expect(calls, isNot(contains('shutdown')));
    expect(calls, isNot(contains('stopListening')));
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pumpAndSettle();
    await unmount(tester);
  });
  testWidgets('Speech playback disables Listen and exposes an independent stop action', (tester) async {
    running = true;
    speaking = true;
    await mount(tester);
    final listen = tester.widget<FilledButton>(find.widgetWithText(FilledButton, 'Nghe một câu'));
    expect(listen.onPressed, isNull);
    await tester.ensureVisible(find.widgetWithText(OutlinedButton, 'Dừng đọc'));
    await tester.tap(find.widgetWithText(OutlinedButton, 'Dừng đọc'));
    await tester.pumpAndSettle();
    expect(calls, contains('stopSpeaking'));
    expect(calls, isNot(contains('listen')));
    expect(calls, isNot(contains('shutdown')));
    await unmount(tester);
  });

}
