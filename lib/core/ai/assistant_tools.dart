import 'package:firebase_ai/firebase_ai.dart';

/// Các chức năng KiKi có thể thực hiện trên điện thoại (function calling).
/// Phần thực thi nằm ở Android: ActionHandler.kt.
/// Lưu ý: mọi tham số đều bắt buộc; nếu không có thông tin, model truyền chuỗi rỗng.
final List<FunctionDeclaration> assistantFunctions = [
  FunctionDeclaration(
    'get_current_time',
    'Lấy ngày giờ hiện tại của điện thoại. Luôn gọi trước khi tính "hôm nay", "ngày mai", "thứ 6 tới", "lúc nữa"...',
    // Gemini cần ít nhất 1 tham số cho kiểu object.
    parameters: {'reason': Schema.string(description: 'Lý do ngắn, có thể để chuỗi rỗng')},
  ),
  FunctionDeclaration(
    'set_alarm',
    'Đặt báo thức trong ứng dụng Đồng hồ.',
    parameters: {
      'hour': Schema.integer(description: 'Giờ 0-23'),
      'minute': Schema.integer(description: 'Phút 0-59'),
      'label': Schema.string(description: 'Nhãn báo thức, chuỗi rỗng nếu không có'),
    },
  ),
  FunctionDeclaration(
    'set_timer',
    'Hẹn giờ đếm ngược.',
    parameters: {
      'seconds': Schema.integer(description: 'Tổng số giây, ví dụ 10 phút = 600'),
      'label': Schema.string(description: 'Nhãn, chuỗi rỗng nếu không có'),
    },
  ),
  FunctionDeclaration(
    'create_calendar_event',
    'Mở ứng dụng Lịch với sự kiện điền sẵn để người dùng bấm Lưu.',
    parameters: {
      'title': Schema.string(description: 'Tên sự kiện'),
      'start': Schema.string(description: 'Bắt đầu, dạng YYYY-MM-DDTHH:MM:SS theo giờ máy'),
      'end': Schema.string(description: 'Kết thúc, dạng YYYY-MM-DDTHH:MM:SS; chuỗi rỗng = 1 giờ sau khi bắt đầu'),
      'location': Schema.string(description: 'Địa điểm, chuỗi rỗng nếu không có'),
      'description': Schema.string(description: 'Ghi chú, chuỗi rỗng nếu không có'),
    },
  ),
  FunctionDeclaration(
    'open_app',
    'Mở một ứng dụng đã cài trên máy theo tên (ví dụ YouTube, Zalo, Facebook, Cài đặt).',
    parameters: {'app_name': Schema.string(description: 'Tên ứng dụng')},
  ),
  FunctionDeclaration(
    'dial_phone',
    'Mở màn hình gọi điện với số đã điền; người dùng tự bấm gọi. Chỉ dùng khi có số điện thoại cụ thể.',
    parameters: {'phone_number': Schema.string(description: 'Số điện thoại')},
  ),
  FunctionDeclaration(
    'compose_sms',
    'Mở ứng dụng tin nhắn với người nhận và nội dung điền sẵn; người dùng tự bấm gửi.',
    parameters: {
      'phone_number': Schema.string(description: 'Số điện thoại người nhận'),
      'message': Schema.string(description: 'Nội dung tin nhắn'),
    },
  ),
  FunctionDeclaration(
    'open_map',
    'Mở bản đồ tới một địa điểm hoặc tìm quanh đây (ví dụ "quán cà phê gần đây").',
    parameters: {'place': Schema.string(description: 'Địa điểm hoặc từ khóa')},
  ),
  FunctionDeclaration(
    'search_youtube',
    'Mở kết quả tìm kiếm trên YouTube (nghe nhạc, xem video).',
    parameters: {'query': Schema.string(description: 'Từ khóa')},
  ),
  FunctionDeclaration(
    'search_web',
    'Mở kết quả tìm kiếm Google trong trình duyệt khi người dùng muốn tự xem.',
    parameters: {'query': Schema.string(description: 'Từ khóa')},
  ),
  FunctionDeclaration(
    'save_note',
    'Lưu một ghi chú trên máy khi người dùng bảo ghi lại / nhớ giúp.',
    parameters: {'text': Schema.string(description: 'Nội dung ghi chú')},
  ),
  FunctionDeclaration(
    'list_calendar_events',
    'Đọc các sự kiện trong Lịch của người dùng trong một khoảng thời gian (để trả lời "hôm nay có gì", "thứ 6 rảnh giờ nào", hoặc tránh trùng khi lên lịch).',
    parameters: {
      'start': Schema.string(description: 'Bắt đầu, dạng YYYY-MM-DDTHH:MM:SS'),
      'end': Schema.string(description: 'Kết thúc, dạng YYYY-MM-DDTHH:MM:SS'),
    },
  ),
  FunctionDeclaration(
    'propose_schedule',
    'Hiển thị BẢN XEM TRƯỚC một lịch trình gồm nhiều buổi (học, làm việc, ôn thi...). Chưa lưu vào Lịch; người dùng tự bấm "Thêm vào Lịch".',
    parameters: {
      'events': Schema.array(
        description: 'Danh sách buổi, tối đa 30',
        items: Schema.object(properties: {
          'title': Schema.string(description: 'Tên buổi, ví dụ "Ôn Toán chương 3"'),
          'start': Schema.string(description: 'Bắt đầu, dạng YYYY-MM-DDTHH:MM:SS'),
          'end': Schema.string(description: 'Kết thúc, dạng YYYY-MM-DDTHH:MM:SS'),
          'description': Schema.string(description: 'Mục tiêu / ghi chú ngắn, có thể rỗng'),
        }),
      ),
    },
  ),
  FunctionDeclaration(
    'list_notes',
    'Đọc các ghi chú đã lưu gần nhất.',
    // Gemini cần ít nhất 1 tham số cho kiểu object.
    parameters: {'reason': Schema.string(description: 'Lý do ngắn, có thể để chuỗi rỗng')},
  ),
];

const String toolInstructionVi =
    ' Bạn có thể thực hiện việc trên điện thoại bằng các chức năng được cung cấp. '
    'Khi người dùng yêu cầu một việc có chức năng phù hợp, hãy gọi chức năng đó thay vì chỉ hướng dẫn. '
    'Thiếu thông tin bắt buộc (ví dụ số điện thoại, giờ) thì hỏi lại ngắn gọn, không tự đoán. '
    'Không có danh bạ: nếu người dùng nói tên người, hãy hỏi số điện thoại. '
    'Sau khi thực hiện, báo kết quả ngắn gọn; với gọi điện, nhắn tin, thêm lịch hãy nhắc người dùng tự bấm xác nhận. '
    'Khi được nhờ lên lịch trình học hoặc làm việc: gọi get_current_time, rồi list_calendar_events cho khoảng thời gian đó '
    'để tránh trùng; nếu thiếu thông tin quan trọng (hạn chót, giờ rảnh) thì hỏi lại; sau đó gọi propose_schedule với các buổi cụ thể '
    '(có giờ nghỉ, không xếp quá khuya). Không được nói là đã lưu: người dùng sẽ xem trước và tự bấm "Thêm vào Lịch". '
    'Một sự kiện đơn lẻ thì dùng create_calendar_event.';

const String toolInstructionEn =
    ' You can perform phone actions with the provided functions. When the user asks for something a '
    'function can do, call it instead of just explaining. If required info is missing (phone number, time), '
    'ask briefly; never guess. There is no contacts access: if the user names a person, ask for the number. '
    'After acting, report briefly; for calls, messages and calendar events remind the user to confirm themselves. '
    'To plan a study/work schedule: call get_current_time, then list_calendar_events for the period to avoid clashes, '
    'ask for missing info (deadlines, free hours) if needed, then call propose_schedule with concrete sessions '
    '(with breaks, not too late at night). Never claim it was saved: the user reviews it and taps "Add to calendar". '
    'For a single event use create_calendar_event.';
