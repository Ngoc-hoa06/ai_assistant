import 'package:flutter/material.dart';
import 'features/privacy/data_choices_page.dart';

class MyApp extends StatelessWidget {
  const MyApp({super.key});
  @override
  Widget build(BuildContext context) => MaterialApp(
    debugShowCheckedModeBanner: false,
    title: 'AI Assistant',
    theme: ThemeData(useMaterial3: true, colorScheme: ColorScheme.fromSeed(seedColor: const Color(0xFF4263EB)), scaffoldBackgroundColor: const Color(0xFFF7F8FC)),
    home: const DataChoicesPage(entry: true),
  );
}
