import 'dart:async';

import 'package:firebase_ai/firebase_ai.dart';
import 'package:flutter/services.dart';

import '../platform/assistant_channel.dart';

/// Gọi Gemini qua Firebase AI Logic (Gemini Developer API).
///
/// Phần Android (AssistantService / MainActivity) gửi yêu cầu "aiRequest"
/// qua kênh `kiki/assistant`; Dart trả về câu trả lời dạng chữ.
/// Lỗi được trả về dưới dạng PlatformException với mã ngắn để Kotlin
/// hiển thị thông báo phù hợp.
class AiService {
  AiService._();
  static final AiService instance = AiService._();

  /// Đổi model tại đây nếu cần (xem Firebase console > AI Logic).
  static const String modelName = 'gemini-3.6-flash';
  static const Duration _timeout = Duration(seconds: 45);
  static const int _maxHistory = 40;

  ChatSession? _chat;
  String _chatKey = '';

  /// Gắn bộ xử lý cuộc gọi từ Android. Gọi một lần trong main().
  void attach() {
    AssistantChannel.instance.setMethodCallHandler(_handle);
  }

  Future<Object?> _handle(MethodCall call) async {
    switch (call.method) {
      case 'aiRequest':
        final args = (call.arguments as Map?) ?? const {};
        final text = (args['text'] as String?)?.trim() ?? '';
        if (text.isEmpty) {
          throw PlatformException(code: 'empty', message: 'Empty request');
        }
        return reply(
          text,
          english: args['english'] == true,
          name: (args['name'] as String?)?.trim() ?? 'KiKi',
        );
      case 'aiReset':
        reset();
        return null;
      default:
        throw MissingPluginException(call.method);
    }
  }

  /// Xóa ngữ cảnh hội thoại với AI (khi người dùng xóa trò chuyện).
  void reset() {
    _chat = null;
    _chatKey = '';
  }

  GenerativeModel _model({required bool english, required String name}) {
    final assistant = name.isEmpty ? 'KiKi' : name;
    final instruction = english
        ? 'You are $assistant, a helpful bilingual (English/Vietnamese) personal '
            'assistant inside a mobile app. Reply in the language the user writes in. '
            'Your replies are often read aloud, so keep them short and natural '
            '(usually 1–4 sentences), use plain text only: no markdown, no bullet '
            'symbols, no emoji. Do not invent facts; say when you are unsure. '
            'You cannot yet open other apps, read email, or manage calendars; '
            'if asked, say this feature is not connected yet and offer what you can do.'
        : 'Bạn là $assistant, trợ lý cá nhân song ngữ Việt–Anh trong một ứng dụng di động. '
            'Trả lời bằng ngôn ngữ người dùng đang dùng. Câu trả lời thường được đọc '
            'thành tiếng nên hãy ngắn gọn, tự nhiên (thường 1–4 câu), chỉ dùng văn bản '
            'thường: không markdown, không ký hiệu gạch đầu dòng, không emoji. '
            'Không bịa thông tin; nói rõ khi không chắc chắn. Hiện bạn chưa thể mở '
            'ứng dụng khác, đọc email hay quản lý lịch; nếu được yêu cầu, hãy nói '
            'tính năng này chưa kết nối và gợi ý việc bạn có thể làm.';
    return FirebaseAI.googleAI().generativeModel(
      model: modelName,
      systemInstruction: Content.system(instruction),
    );
  }

  /// Gửi một tin nhắn và nhận câu trả lời (giữ ngữ cảnh nhiều lượt).
  Future<String> reply(
    String text, {
    required bool english,
    String name = 'KiKi',
  }) async {
    final key = '$english|$name';
    if (_chat == null || _chatKey != key) {
      // Danh sách phải sửa được: ChatSession tự thêm tin nhắn vào history.
      final previous = <Content>[...?_chat?.history];
      _chat = _model(english: english, name: name).startChat(history: previous);
      _chatKey = key;
    }
    final history = _chat!.history.toList();
    if (history.length > _maxHistory) {
      _chat = _model(english: english, name: name)
          .startChat(history: <Content>[...history.sublist(history.length - _maxHistory ~/ 2)]);
    }
    try {
      final response =
          await _chat!.sendMessage(Content.text(text)).timeout(_timeout);
      final out = _clean(response.text ?? '');
      if (out.isEmpty) {
        throw PlatformException(code: 'empty', message: 'Empty AI response');
      }
      return out.length > 4000 ? out.substring(0, 4000) : out;
    } on PlatformException {
      rethrow;
    } on TimeoutException {
      throw PlatformException(code: 'timeout', message: 'AI request timed out');
    } on QuotaExceeded catch (e) {
      throw PlatformException(code: 'quota', message: e.toString());
    } on ServiceApiNotEnabled catch (e) {
      throw PlatformException(code: 'api', message: e.toString());
    } on UnsupportedUserLocation catch (e) {
      throw PlatformException(code: 'location', message: e.toString());
    } catch (e) {
      final detail = e.toString();
      final lower = detail.toLowerCase();
      final code = lower.contains('app check') || lower.contains('appcheck') ||
              lower.contains('403') || lower.contains('permission')
          ? 'appcheck'
          : lower.contains('not found') || lower.contains('404')
              ? 'model'
              : lower.contains('socket') || lower.contains('network') ||
                      lower.contains('host')
                  ? 'network'
                  : 'error';
      throw PlatformException(code: code, message: detail);
    }
  }

  /// Bỏ ký hiệu markdown để bộ đọc không đọc dấu * # `.
  static String _clean(String value) => value
      .replaceAll(RegExp(r'\*\*|__|`+'), '')
      .replaceAll(RegExp(r'^\s{0,3}#{1,6}\s*', multiLine: true), '')
      .replaceAll(RegExp(r'^\s*[\*\-•]\s+', multiLine: true), '')
      .trim();
}
