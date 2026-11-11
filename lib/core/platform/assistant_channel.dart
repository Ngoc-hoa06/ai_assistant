import 'package:flutter/services.dart';

/// Android owns the user-enabled session independently of Flutter routes.
abstract final class AssistantChannel {
  static const instance = MethodChannel('kiki/assistant');
}
