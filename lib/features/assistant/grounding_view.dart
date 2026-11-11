import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';
import 'package:webview_flutter/webview_flutter.dart';

/// Hiển thị nguồn và gợi ý Google Search cho câu trả lời có dùng tìm kiếm.
/// Google yêu cầu hiển thị cả hai khi câu trả lời có kèm theo.
class GroundingView extends StatelessWidget {
  const GroundingView({super.key, required this.sources, required this.searchHtml, required this.english});

  final List<Map> sources;
  final String searchHtml;
  final bool english;

  static Future<void> open(String url) async {
    final uri = Uri.tryParse(url);
    if (uri == null || !(uri.scheme == 'https' || uri.scheme == 'http')) return;
    await launchUrl(uri, mode: LaunchMode.externalApplication);
  }

  @override
  Widget build(BuildContext context) {
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      if (sources.isNotEmpty) ...[
        const SizedBox(height: 10),
        Text(english ? 'Sources' : 'Nguồn', style: const TextStyle(fontSize: 12, fontWeight: FontWeight.bold, color: Colors.black54)),
        for (final source in sources)
          InkWell(
            onTap: () => open(source['uri'] as String? ?? ''),
            child: Padding(
              padding: const EdgeInsets.symmetric(vertical: 3),
              child: Text(source['title'] as String? ?? '', maxLines: 1, overflow: TextOverflow.ellipsis,
                style: const TextStyle(fontSize: 12, color: Color(0xFF4263EB), decoration: TextDecoration.underline)),
            ),
          ),
      ],
      if (searchHtml.isNotEmpty) ...[
        const SizedBox(height: 8),
        SearchSuggestions(html: searchHtml),
      ],
    ]);
  }
}

/// Khối "Gợi ý của Google Search" (HTML do Google trả về), hiển thị trong WebView.
class SearchSuggestions extends StatefulWidget {
  const SearchSuggestions({super.key, required this.html});
  final String html;
  @override
  State<SearchSuggestions> createState() => _SearchSuggestionsState();
}

class _SearchSuggestionsState extends State<SearchSuggestions> {
  late final WebViewController _controller;

  @override
  void initState() {
    super.initState();
    _controller = WebViewController()
      ..setJavaScriptMode(JavaScriptMode.disabled)
      ..setBackgroundColor(Colors.transparent)
      ..setNavigationDelegate(NavigationDelegate(
        onNavigationRequest: (request) {
          // Bấm gợi ý: mở Google Search trong trình duyệt, không mở trong app.
          if (request.url.startsWith('http')) {
            GroundingView.open(request.url);
            return NavigationDecision.prevent;
          }
          return NavigationDecision.navigate;
        },
      ))
      ..loadHtmlString('<html><head><meta name="viewport" content="width=device-width, initial-scale=1"></head>'
          '<body style="margin:0">${widget.html}</body></html>');
  }

  @override
  Widget build(BuildContext context) => SizedBox(height: 64, child: WebViewWidget(controller: _controller));
}
