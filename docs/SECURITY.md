# Yêu cầu bảo mật và quyền riêng tư

## Chính sách bắt buộc: OFFLINE-ONLY

MeetingNote xử lý nội dung cuộc họp nhạy cảm. Mọi chức năng xử lý nội dung phải hoạt động trên thiết bị.

### Không được phép

- Gửi audio, transcript, tên người tham dự, nội dung họp hoặc metadata nhạy cảm tới máy chủ.
- Gọi cloud ASR, cloud LLM, online AI hoặc API phân tích nội dung.
- Tự động đồng bộ/backup dữ liệu cuộc họp lên cloud.
- Thu thập analytics/telemetry có thể chứa nội dung hoặc metadata cuộc họp.
- Tải model hoặc cấu hình từ xa trong lúc sử dụng.

### Yêu cầu triển khai

- Không khai báo quyền INTERNET trong manifest nếu không có lý do kỹ thuật được phê duyệt. Mục tiêu mặc định: không có quyền Internet.
- Kiểm tra dependency để loại bỏ SDK quảng cáo, analytics, tracking và network client không cần thiết.
- Model và tài nguyên cần thiết được đóng gói hoặc nhập thủ công có kiểm soát; không tự tải từ mạng.
- Lưu dữ liệu trong app-private storage.
- Mã hóa dữ liệu nhạy cảm khi lưu; quản lý khóa bằng Android Keystore.
- PIN/sinh trắc học có thể dùng để kiểm soát mở ứng dụng hoặc truy cập dữ liệu.
- Không ghi audio/transcript vào logcat, crash report, clipboard hoặc notification preview.
- Có cơ chế xóa phiên họp và dữ liệu liên quan.
- Xuất/chia sẻ chỉ qua hành động chủ động, có xác nhận của người dùng.
- Màn hình gần đây/app switcher nên che nội dung nhạy cảm khi phù hợp.

### Kiểm thử bảo mật

- Kiểm tra manifest và quyền thực tế của APK.
- Rà soát dependency và network permissions.
- Kiểm thử khi bật chế độ máy bay.
- Theo dõi network traffic trong kiểm thử để xác minh không có kết nối ngoài dự kiến.
- Kiểm tra logcat, backup rules, exported components và vùng lưu trữ.
- Không dùng dữ liệu cuộc họp thật trong test fixture, CI hoặc issue công khai.

### Giới hạn cần nói rõ

Mã hóa dữ liệu ở trạng thái lưu trữ không bảo vệ nội dung khi thiết bị đang mở khóa và ứng dụng đang sử dụng. Bảo mật còn phụ thuộc vào khóa màn hình, tình trạng thiết bị, quyền truy cập vật lý và thao tác xuất file của người dùng.