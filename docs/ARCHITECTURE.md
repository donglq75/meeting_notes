# Kiến trúc MeetingNote

## 1. Nguyên tắc

- Offline-only là ràng buộc kiến trúc, không phải chế độ tùy chọn.
- Tách giao diện/nghiệp vụ khỏi engine xử lý audio và ASR.
- Audio gốc là nguồn dữ liệu đối chiếu; transcript có thể được tạo lại bằng model khác.
- Mỗi kết quả ASR phải lưu model/version/config và thời gian xử lý để benchmark có thể tái lập.
- Không đưa audio/transcript vào log.

## 2. Các module dự kiến

```text
app/
core/
  audio/       # Thu âm, đọc/giải mã audio, chuẩn hóa định dạng
  vad/         # Voice activity detection
  asr/         # Hợp đồng engine, adapter cho từng model/runtime
  diarization/ # Phân đoạn và gán nhãn người nói (giai đoạn sau)
  storage/     # Cơ sở dữ liệu, tệp audio, mã hóa
  security/    # Khóa, xác thực, chính sách dữ liệu
feature/
  recording/  # Tạo và quản lý phiên ghi âm
  transcript/ # Transcript, timestamp, phát lại và chỉnh sửa
  asr-lab/    # Chạy/so sánh model
  meeting/    # Biên bản và đầu việc local
docs/
```

Đây là ranh giới logic ban đầu; chỉ tạo module/build module thực tế khi có yêu cầu rõ và kiểm chứng dependency.

## 3. Luồng dữ liệu

1. Người dùng tạo phiên họp và chủ động bắt đầu ghi âm.
2. Audio được ghi vào vùng lưu trữ riêng của ứng dụng.
3. Pipeline local chuẩn hóa audio và có thể dùng VAD để chia đoạn.
4. ASR adapter chạy model local, trả về văn bản cùng timestamp và metadata model.
5. Người dùng nghe lại từng đoạn, sửa transcript và xác nhận.
6. Meeting feature tạo bản tóm tắt/đầu việc bằng quy tắc hoặc model local.
7. Người dùng chủ động xuất dữ liệu nếu cần.

## 4. Hợp đồng ASR

Một kết quả ASR nên có tối thiểu:
- segment start/end (milliseconds)
- recognized text
- optional word-level timestamps
- optional speaker label
- model ID, model version và cấu hình inference
- processing duration và lỗi/trạng thái

Không giả định mọi model đều cung cấp timestamp cấp từ hoặc diarization. Adapter phải thể hiện rõ khả năng thực tế của từng model.

## 5. ASR Lab

- Dùng cùng một audio fixture cho mọi model trong một lượt benchmark.
- Có transcript tham chiếu do con người hiệu đính.
- Đánh giá WER/CER, độ trễ, thời gian xử lý, RAM và kích thước model.
- Tách bộ kiểm thử cuộc họp khỏi bộ kiểm thử audio/video dùng cho VG.
- Không đưa audio cuộc họp thật vào repo hoặc CI.

## 6. Tích hợp COROS DJI Studio / VG

MeetingNote là ứng dụng độc lập. Chỉ chia sẻ thư viện lõi sau khi:
- xác định được API ổn định;
- kiểm tra tương thích Android, ABI và phiên bản runtime;
- xử lý xung đột dependency/native library;
- xác minh giấy phép model và thư viện;
- bảo đảm dữ liệu không bị ghi log hoặc truyền ra ngoài.

Không để MeetingNote phụ thuộc vào repo COROS DJI Studio, hoặc ngược lại, trong giai đoạn đầu.