# Lộ trình phát triển

## Phase 0 — Foundation

- [x] Tạo repository riêng và đặt nguyên tắc offline-only.
- [x] Phác thảo ranh giới module và hướng tích hợp VG.
- [x] Chọn thiết bị thử nghiệm đầu tiên: OnePlus 11.
- [ ] Xác minh phiên bản Android thực tế trên thiết bị thử nghiệm.
- [ ] Kiểm tra giấy phép, kích thước, ABI và yêu cầu runtime của các model.
- [x] Định nghĩa schema transcript và metadata ASR ban đầu.

## Phase 1 — MVP ghi âm và transcript

- [x] Tạo skeleton Android Kotlin + Jetpack Compose.
- [ ] Ghi âm local, tạm dừng/tiếp tục và khôi phục phiên ghi.
- [x] Import audio bằng Android Storage Access Framework.
- [ ] Tích hợp một ASR local baseline.
- [ ] Hiển thị transcript có timestamp.
- [ ] Phát lại audio theo đoạn và chỉnh sửa transcript.
- [ ] Xuất TXT/SRT/VTT theo thao tác chủ động.
- [ ] Kiểm tra offline và quyền riêng tư trên thiết bị thật.

## Phase 2 — ASR Lab

- [ ] Adapter để chạy nhiều model local.
- [ ] Chạy cùng audio fixture qua nhiều model.
- [ ] Transcript tham chiếu và công cụ hiệu đính.
- [ ] Đo CER/WER, độ trễ, RAM, thời gian xử lý và kích thước model.
- [ ] Báo cáo so sánh tái lập được.

## Phase 3 — Meeting intelligence local

- [ ] VAD và phân đoạn lượt nói.
- [ ] Speaker diarization khi model local đủ tin cậy.
- [ ] Gán tên người nói thủ công.
- [ ] Biên bản theo mẫu/quy tắc chạy local.
- [ ] Đầu việc, người phụ trách và hạn cần người dùng xác nhận.
- [ ] Đánh giá model tóm tắt local trước khi tích hợp.

## Phase 4 — Reuse engine for VG

- [ ] Xác định API Audio/ASR dùng chung.
- [ ] Benchmark riêng trên audio video.
- [ ] Kiểm tra tương thích runtime/dependency với COROS DJI Studio.
- [ ] Tích hợp có kiểm soát, không làm hỏng pipeline VG hiện tại.

## Nguyên tắc phát hành

Không đánh đổi offline-only để lấy tính năng. Không đưa model/audio cuộc họp thật lên Git. Mọi thay đổi liên quan quyền mạng, lưu trữ, export hoặc telemetry cần được rà soát bảo mật.
