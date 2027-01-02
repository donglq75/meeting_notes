# MeetingNote

Ứng dụng Android ghi âm và ghi chú cuộc họp, chuyển giọng nói tiếng Việt thành văn bản và hỗ trợ nghiên cứu/chấm điểm các mô hình ASR để cải thiện VoiceGuard (VG) trong COROS DJI Studio.

## Nguyên tắc cốt lõi

**LOCAL-FIRST — xử lý nội dung trên thiết bị; đồng bộ OneDrive tùy chọn bằng mã hóa đầu cuối.**

- Ghi âm, xử lý âm thanh, VAD, ASR, timestamp và xử lý transcript luôn chạy cục bộ.
- Không gọi cloud ASR, cloud LLM hoặc API phân tích nội dung.
- OneDrive for Business chỉ lưu bản mã hóa phía client; máy chủ không nhận khóa giải mã hay nội dung rõ.
- Người dùng có thể tắt đồng bộ; ứng dụng vẫn ghi âm, ASR và xem dữ liệu bình thường khi offline.
- Không telemetry, analytics hoặc crash report chứa âm thanh, transcript hay metadata nhạy cảm.
- Xuất/chia sẻ dữ liệu rõ chỉ khi người dùng chủ động yêu cầu.

## Đồng bộ bảo mật

- Nhà cung cấp: OneDrive for Business qua Microsoft Graph và Microsoft Entra ID.
- Mã hóa: AES-256-GCM trên thiết bị trước khi upload.
- Khóa dữ liệu: khóa vault ngẫu nhiên 256-bit; Recovery Key do ứng dụng tạo để khôi phục vault trên thiết bị mới.
- Android Keystore bảo vệ bản khóa dùng thường xuyên trên từng thiết bị.
- Đồng bộ toàn bộ dữ liệu, bao gồm audio gốc, transcript, ghi chú, highlights, hashtag, annotations và metadata.
- Tên tệp/thư mục trên cloud dùng ID ngẫu nhiên, không dùng tên cuộc họp.
- Không lưu Recovery Key, khóa rõ hoặc nội dung rõ trên OneDrive.
- Không tự động bật đồng bộ nếu người dùng chưa hoàn tất thiết lập và xác nhận.

## Mục tiêu

1. Ghi âm cuộc họp và nhập tệp âm thanh có sẵn.
2. Chuyển giọng nói thành văn bản tiếng Việt, có timestamp.
3. Nghe lại audio tương ứng, chỉnh sửa transcript.
4. Nghiên cứu ASR Lab: chạy nhiều model trên cùng bộ audio và so sánh chất lượng/tốc độ/tài nguyên.
5. Từng bước bổ sung phân biệt người nói và biên bản/đầu việc chạy local.
6. Đồng bộ an toàn giữa các thiết bị qua OneDrive for Business.
7. Tái sử dụng lõi Audio/ASR phù hợp cho VG trong COROS DJI Studio.

## Công nghệ định hướng

- Android native, Kotlin.
- ASR chạy local; ưu tiên đánh giá VietASR, sherpa-onnx và PhoWhisper/ONNX.
- Microsoft Authentication Library (MSAL) và Microsoft Graph chỉ dùng cho xác thực/truyền ciphertext.
- Không khóa kiến trúc vào một nhà cung cấp ASR hoặc một model.

## Tài liệu

- [Kiến trúc](docs/ARCHITECTURE.md)
- [Chính sách bảo mật](docs/SECURITY.md)
- [Rà soát và tái cấu trúc OneDrive](docs/ONEDRIVE_REFACTOR_PLAN.md)
- [Lộ trình](docs/ROADMAP.md)
- [Ký APK Release](docs/RELEASE_SIGNING.md)
