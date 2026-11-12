import 'dart:async';

import 'package:firebase_ai/firebase_ai.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

import '../platform/assistant_channel.dart';
import 'assistant_tools.dart';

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
  static const String modelName = 'gemini-3.5-flash-lite'; // Lite: nhanh, tốn ít hạn mức hơn
  static const Duration _timeout = Duration(seconds: 45);
  static const int _maxHistory = 40;

  ChatSession? _chat;
  String _chatKey = '';

  /// Google Search chỉ có ở gói trả phí (Blaze). Nếu bị từ chối (hết quota /
  /// không có quyền), tắt tìm kiếm cho phiên chạy này và hỏi lại không tìm kiếm.
  /// Đổi thành true sau khi nâng Firebase lên gói Blaze.
  static const bool googleSearchAvailable = false;
  bool _searchEnabled = googleSearchAvailable;
  static const int _maxToolRounds = 4;
  /// Đang có yêu cầu chưa xong (ChatSession chỉ xử lý từng câu một).
  int _inflight = 0;
  void _log(String m) { if (kDebugMode) debugPrint('KiKiAI(dart): $m'); }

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

  GenerativeModel _model({required bool english, required String name, bool? search}) {
    final useSearch = search ?? _searchEnabled;
    final assistant = name.isEmpty ? 'KiKi' : name;
    final instruction = english
        ? 'You are $assistant, a helpful bilingual (English/Vietnamese) personal '
            'assistant inside a mobile app. Reply in the language the user writes in. '
            'Your replies are often read aloud, so keep them short and natural '
            '(usually 1–4 sentences), use plain text only: no markdown, no bullet '
            'symbols, no emoji. Write complete sentences with clear punctuation; avoid symbols, '
            'abbreviations and links; write times like "6:30 in the morning". '
            'Do not invent facts; say when you are unsure. '
            'You cannot read email or act inside other apps yet; if asked, say so and offer what you can do.'
        : 'Bạn là $assistant, trợ lý cá nhân song ngữ Việt–Anh trong một ứng dụng di động. '
            'Trả lời bằng ngôn ngữ người dùng đang dùng. Câu trả lời thường được đọc '
            'thành tiếng nên hãy ngắn gọn, tự nhiên (thường 1–4 câu), chỉ dùng văn bản '
            'thường: không markdown, không ký hiệu gạch đầu dòng, không emoji. '
            'Viết câu hoàn chỉnh, ngắt câu bằng dấu chấm và dấu phẩy rõ ràng; tránh ký hiệu, '
            'viết tắt và đường link; viết giờ là "6 giờ 30" thay vì "6h30", ngày là "ngày 15 tháng 11". '
            'Không bịa thông tin; nói rõ khi không chắc chắn. Hiện bạn chưa đọc được '
            'email hay thao tác bên trong ứng dụng khác; nếu được yêu cầu, hãy nói rõ '
            'và gợi ý việc bạn có thể làm.';
    return FirebaseAI.googleAI().generativeModel(
      model: modelName,
      systemInstruction: Content.system(instruction +
          (english ? toolInstructionEn : toolInstructionVi) +
          _knowledge(english, useSearch)),
      // Chức năng trên điện thoại + (nếu có) Google Search.
      tools: [
        Tool.functionDeclarations(assistantFunctions),
        if (useSearch) Tool.googleSearch(),
      ],
    );
  }

  /// Thông tin nền về các dự án của chủ app, để trả lời người ngoài hỏi.
  static String _knowledge(bool english, bool search) => (search
          ? ''
          : (english
              ? ' You cannot search the web right now; for current or specific facts '
                  '(news, prices, release counts), say you cannot look them up yet. '
              : ' Hiện bạn không tìm được trên web; với thông tin mới hoặc cụ thể (tin '
                  'tức, giá cả, số bài phát hành), hãy nói là chưa tra cứu được. ')) +
      (english
      ? ' When a question needs current or specific facts (news, prices, people, '
          'artists, songs, releases), use Google Search if available and answer only from what '
          'you find; if nothing reliable is found, say so. Background: Elysia Vale '
          'is a virtual deep house artist project; YouTube @elysiadeep, Facebook '
          'facebook.com/elysiadeep, Instagram @elysiadeepmusic. For questions about '
          'Elysia Vale (songs, number of releases, where to listen), search these '
          'sources and suggest following the channels.'
      : ' Khi câu hỏi cần thông tin mới hoặc cụ thể (tin tức, giá cả, người, nghệ sĩ, '
          'bài hát, số bài phát hành), hãy dùng Google Search nếu có và chỉ trả lời theo kết '
          'quả tìm được; nếu không tìm thấy thông tin đáng tin, hãy nói rõ. Thông tin '
          'nền: Elysia Vale là dự án nghệ sĩ deep house ảo; YouTube @elysiadeep, '
          'Facebook facebook.com/elysiadeep, Instagram @elysiadeepmusic. Khi được hỏi '
          'về Elysia Vale (bài hát, số bài phát hành, nghe ở đâu), hãy tìm trên các '
          'nguồn này và gợi ý theo dõi kênh.');

  /// Gửi một tin nhắn và nhận câu trả lời (giữ ngữ cảnh nhiều lượt).
  Future<Map<String, Object?>> reply(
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
    if (_inflight > 0) {
      // Câu trước chưa xong (người dùng đã ngắt lời): tách phiên mới để không phải chờ.
      _log('previous request still running -> new session');
      _chat = _model(english: english, name: name).startChat(history: <Content>[..._chat!.history]);
    }
    final history = _chat!.history.toList();
    if (history.length > _maxHistory) {
      _chat = _model(english: english, name: name)
          .startChat(history: <Content>[...history.sublist(history.length - _maxHistory ~/ 2)]);
    }
    _inflight++;
    final chat = _chat!;
    final watch = Stopwatch()..start();
    _log('send: ${text.length} chars');
    try {
      GenerateContentResponse response;
      try {
        response = await chat.sendMessage(Content.text(text)).timeout(_timeout);
        _log('first reply after ${watch.elapsedMilliseconds} ms, calls=${response.functionCalls.length}');
      } catch (e) {
        _log('first call failed after ${watch.elapsedMilliseconds} ms: $e');
        final lower = e.toString().toLowerCase();
        final searchRefused = _searchEnabled &&
            (e is QuotaExceeded || lower.contains('quota') || lower.contains('search') ||
                lower.contains('billing') || lower.contains('permission'));
        if (!searchRefused) rethrow;
        // Gói miễn phí không có Google Search: hỏi lại không kèm tìm kiếm.
        _searchEnabled = false;
        final kept = <Content>[..._chat!.history];
        // Bỏ tin nhắn người dùng vừa thêm (nếu SDK đã thêm) để không bị lặp.
        if (kept.isNotEmpty && kept.last.role == 'user') kept.removeLast();
        _chat = _model(english: english, name: name).startChat(history: kept);
        response = await _chat!.sendMessage(Content.text(text)).timeout(_timeout);
      }
      // Gemini yêu cầu thực hiện chức năng -> chạy trên Android -> gửi kết quả lại.
      for (var round = 0; round < _maxToolRounds && response.functionCalls.isNotEmpty; round++) {
        final parts = <Part>[];
        for (final call in response.functionCalls) {
          final result = await _runAction(call.name, call.args).timeout(const Duration(seconds: 10),
              onTimeout: () => {'ok': false, 'message': 'Hết thời gian thực hiện'});
          _log('action ${call.name} -> ${result['ok']} (${watch.elapsedMilliseconds} ms)');
          parts.add(FunctionResponse(call.name, result));
        }
        response = await chat.sendMessage(Content('function', parts)).timeout(_timeout);
        _log('reply after tools ${watch.elapsedMilliseconds} ms, calls=${response.functionCalls.length}');
      }
      final out = _clean(response.text ?? '');
      if (out.isEmpty) {
        throw PlatformException(code: 'empty', message: 'Empty AI response');
      }
      // Nguồn + gợi ý Google Search (bắt buộc hiển thị khi có).
      final grounding = response.candidates.isEmpty
          ? null
          : response.candidates.first.groundingMetadata;
      final sources = <Map<String, String>>[];
      for (final chunk in grounding?.groundingChunks ?? const []) {
        final uri = chunk.web?.uri;
        if (uri == null || uri.isEmpty) continue;
        if (sources.any((s) => s['uri'] == uri)) continue;
        sources.add({'title': chunk.web?.title ?? uri, 'uri': uri});
        if (sources.length >= 5) break;
      }
      return {
        'text': out.length > 4000 ? out.substring(0, 4000) : out,
        'sources': sources,
        'searchHtml': grounding?.searchEntryPoint?.renderedContent ?? '',
      };
    } on PlatformException catch (e) {
      _log('error ${e.code} after ${watch.elapsedMilliseconds} ms: ${e.message}');
      rethrow;
    } on TimeoutException {
      _log('timeout after ${watch.elapsedMilliseconds} ms');
      // Phiên có thể đang kẹt: bỏ để lần sau tạo phiên mới.
      if (identical(_chat, chat)) reset();
      throw PlatformException(code: 'timeout', message: 'AI request timed out');
    } on QuotaExceeded catch (e) {
      throw PlatformException(code: 'quota', message: e.toString());
    } on ServiceApiNotEnabled catch (e) {
      throw PlatformException(code: 'api', message: e.toString());
    } on UnsupportedUserLocation catch (e) {
      throw PlatformException(code: 'location', message: e.toString());
    } catch (e) {
      _log('failed after ${watch.elapsedMilliseconds} ms: $e');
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
    } finally {
      _inflight--;
    }
  }

  Future<Map<String, Object?>> _runAction(String name, Map<String, Object?> args) async {
    try {
      final result = await AssistantChannel.instance
          .invokeMapMethod<String, Object?>('runAction', {'name': name, 'args': args});
      return result ?? {'ok': false, 'message': 'Không có kết quả'};
    } catch (e) {
      return {'ok': false, 'message': 'Lỗi khi thực hiện: $e'};
    }
  }

  /// Bỏ ký hiệu markdown để bộ đọc không đọc dấu * # `.
  static String _clean(String value) => value
      .replaceAll(RegExp(r'\*\*|__|`+'), '')
      .replaceAll(RegExp(r'^\s{0,3}#{1,6}\s*', multiLine: true), '')
      .replaceAll(RegExp(r'^\s*[\*\-•]\s+', multiLine: true), '')
      .trim();
}
