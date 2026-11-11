# KiKi – trò chuyện và hướng dẫn sử dụng

Bản cập nhật dựa trên ai_assistantzip.zip bạn gửi sau khi kiểm tra giọng đọc thành công.

## Cài vào dự án hiện có

1. Trong app, bấm Tắt hoàn toàn micro và nút nổi. Dừng phiên flutter run bằng q hoặc nút Stop trong Android Studio.
2. Sao lưu dự án thành một thư mục riêng bên ngoài dự án hiện tại.
3. Giải nén kiki_chat_update.zip. Sao chép ba thư mục lib, android, test trong ZIP vào C:\AndroidProjects\ai_assistant.
4. Chọn gộp thư mục và Replace các file trùng. Không xóa các thư mục đang có, không tạo lib\lib hoặc android\android.
5. Chạy tại thư mục gốc dự án:

```powershell
cd C:\AndroidProjects\ai_assistant
flutter pub get
flutter analyze lib test
flutter test
flutter run -d emulator-5554 -t lib/main.dart
```

Bật máy giả lập trước khi chạy. Nếu ID thay đổi, xem `flutter devices` rồi dùng ID thực tế.
Đây là thay đổi cả Kotlin và Flutter: cần Stop và Run lại, không chỉ Hot Reload/Hot Restart.
Không đổi pubspec, Gradle, Manifest, quyền hoặc bộ đọc SpeechOutput.kt. Không cần gỡ app hay xóa dữ liệu.

## Chức năng mới

- Mặc định mở tab Trò chuyện: tin nhắn người dùng/trợ lý, ô nhập 4.000 ký tự, gửi, micro, dừng đọc, xóa có xác nhận.
- Tab Điều khiển giữ các quyền, bật phiên, kiểm tra giọng đọc, cấu hình câu gọi, ngôn ngữ và lựa chọn dữ liệu.
- Gõ chữ khi chưa bật dịch vụ không cần quyền micro: chỉ nhận câu xác nhận mẫu bằng chữ.
- Khi bật dịch vụ, câu nói và chữ gõ cùng đi qua bộ phân loại lệnh đã có, phản hồi qua TTS hiện tại.
- Giữ tối đa 100 tin nhắn trong RAM; cập nhật bằng snapshot có ID, không thêm trùng mỗi lần thăm dò. Hai lần thực sự nói/gõ cùng một câu vẫn là hai tin nhắn.
- Giữ tin nhắn khi đổi tab hoặc chuyển sang app khác. Dịch vụ tắt / màn hình tắt khi dịch vụ chạy sẽ xóa phiên. Khi tiến trình bị hủy, tin nhắn mất. Với chế độ chỉ gõ chữ (dịch vụ chưa bật), khóa màn hình không tự xóa lịch sử tạm.
- Hướng dẫn 5 bước hiện lần đầu sau màn lựa chọn dữ liệu. Bỏ qua hoặc hoàn tất sẽ đánh dấu đã xem trên máy. Nút ? mở lại bất cứ lúc nào.
- Việt/Anh cho giao diện và hướng dẫn. Đổi ngôn ngữ nhận/đọc trong Điều khiển khi phiên tắt; bấm lưu rồi bật lại phiên.

## Kiểm tra trên máy giả lập

1. Lần đầu thấy hướng dẫn; thử Bỏ qua rồi mở ?; tắt/chạy lại app không tự hiện hướng dẫn nữa.
2. Khi chưa bật dịch vụ, gõ “Xin chào KiKi”: hiện một tin người dùng và một phản hồi mẫu; không tự xin quyền micro.
3. Vào Điều khiển, bật phiên như bản cũ; quay lại Trò chuyện, bấm micro và nói một câu. Kết quả cuối cùng và phản hồi xuất hiện trong hội thoại, phản hồi được đọc.
4. Khi đọc, micro và gửi chữ bị vô hiệu; Dừng đọc ngắt tiếng. Bấm micro để nói tiếp.
5. Gõ/nói hai lần cùng một câu, mỗi lần là một lượt riêng. Đợi vài giây không tự thêm bản sao.
6. Chuyển sang Home/app khác, dùng nút nổi, quay lại tab Trò chuyện thấy các tin mới.
7. Xóa trò chuyện: Hủy giữ nguyên; Xóa dừng nghe/đọc và xóa tin tạm.
8. Thử nhập một câu dài, bật bàn phím, đổi ngôn ngữ giao diện. Kiểm tra bố cục trên thiết bị thực tế.

## Giới hạn minh bạch

Đây là nền giao diện và điều khiển: AI, soạn văn bản thực, Gmail, trang sinh viên, lịch và tự thao tác app chưa kết nối. Câu trả lời hiện là câu mẫu.
Chưa có tự nghe từ đánh thức, chưa ngắt TTS bằng giọng nói. Dùng nút Nghe / Dừng đọc. PIN vẫn tạm tắt.
Không lưu hội thoại ra ổ đĩa, không gửi chat cho AI hoặc thu dữ liệu huấn luyện. Nhà cung cấp nhận giọng nói của Android vẫn có thể xử lý âm thanh qua mạng, như thông báo trước khi bật phiên.

## Xác minh đã thực hiện

Đã phân tích cú pháp các file Dart/Kotlin, kiểm tra các file đầy đủ trong ZIP và xác nhận bộ đọc SpeechOutput.kt không thay đổi so với bản gốc.
Đã bổ sung widget tests cho nhập chữ không xin quyền, lỗi gửi giữ bản nháp, hướng dẫn bỏ qua/xem lại, thăm dò không nhân đôi tin, xác nhận xóa và khóa nút khi đọc. Test điều khiển cũ được điều chỉnh cho tab mới. Test đếm số mặc định Flutter đã được thay bằng test phù hợp.
Môi trường tạo bản cập nhật không có Flutter/Android SDK: chưa chạy flutter analyze, flutter test, build APK hoặc kiểm tra giao diện thực tế. Cần chạy các lệnh bên trên trên máy bạn; kiểm tra cú pháp không thay thế kiểm tra biên dịch hoặc chạy ứng dụng.

## File thay thế đầy đủ

- lib/features/assistant/assistant_page.dart
- android/app/src/main/kotlin/com/example/ai_assistant/AssistantState.kt
- android/app/src/main/kotlin/com/example/ai_assistant/MainActivity.kt
- android/app/src/main/kotlin/com/example/ai_assistant/AssistantService.kt
- test/assistant_controls_test.dart
- test/widget_test.dart

ZIP là gói cập nhật, không phải dự án độc lập. Các file khác của dự án giữ nguyên.
