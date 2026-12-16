# MeetingNote

Ứng dụng Android ghi âm và ghi chú cuộc họp, chuyển giọng nói tiếng Việt thành văn bản và hỗ trợ nghiên cứu/chấm điểm các mô hình ASR để cải thiện VoiceGuard (VG) trong COROS DJI Studio.

## Nguyên tắc cốt lõi

**OFFLINE-ONLY — dữ liệu cuộc họp không rời khỏi thiết bị.**

- Ghi âm, xử lý âm thanh, VAD, ASR, timestamp và xử lý transcript chạy cục bộ.
- Không gọi cloud API, online AI hoặc dịch vụ nhận dạng giọng nói từ xa.
- Không tự động đồng bộ dữ liệu lên OneDrive, Google Drive hay dịch vụ cloud khác.
- Không telemetry, analytics hoặc crash report chứa âm thanh, transcript hay metadata nhạy cảm.
- Xuất/chia sẻ dữ liệu chỉ khi người dùng chủ động yêu cầu.
- Ưu tiên có thể vô hiệu hóa hoàn toàn quyền Internet của ứng dụng.

Nếu chưa có mô hình AI chạy local đáp ứng yêu cầu, dùng quy tắc/mẫu xử lý trên thiết bị; tuyệt đối không thay bằng dịch vụ online.

## Mục tiêu

1. Ghi âm cuộc họp và nhập tệp âm thanh có sẵn.
2. Chuyển giọng nói thành văn bản tiếng Việt, có timestamp.
3. Nghe lại audio tương ứng, chỉnh sửa transcript.
4. Nghiên cứu ASR Lab: chạy nhiều model trên cùng bộ audio và so sánh chất lượng/tốc độ/tài nguyên.
5. Từng bước bổ sung phân biệt người nói và biên bản/đầu việc chạy local.
6. Tái sử dụng lõi Audio/ASR phù hợp cho VG trong COROS DJI Studio.

## Công nghệ định hướng

- Android native, Kotlin.
- UI và kiến trúc ứng dụng sẽ được chốt sau khi xác minh yêu cầu thiết bị và tương thích model.
- ASR chạy local; ưu tiên đánh giá VietASR, sherpa-onnx và PhoWhisper/ONNX.
- Không khóa kiến trúc vào một nhà cung cấp hoặc một model.

## Tài liệu

- [Kiến trúc](docs/ARCHITECTURE.md)
- [Chính sách bảo mật](docs/SECURITY.md)
- [Lộ trình](docs/ROADMAP.md)
- [Ký APK Release](docs/RELEASE_SIGNING.md)

## Trạng thái

Khởi tạo dự án và đặc tả nguyên tắc. Chưa tích hợp model hoặc xử lý dữ liệu cuộc họp.
