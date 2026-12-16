# Lộ trình phát triển

## Phase 0 — Foundation

- [x] Tạo repository riêng và đặt nguyên tắc offline-only.
- [x] Phác thảo ranh giới module và hướng tích hợp VG.
- [ ] Chốt thiết bị/phiên bản Android mục tiêu.
- [ ] Kiểm tra giấy phép, kích thước, ABI và yêu cầu runtime của các model.
- [ ] Chọn định dạng audio nội bộ và schema transcript.

## Phase 1 — MVP ghi âm và transcript

- [ ] Tạo skeleton Android Kotlin.
- [ ] Ghi âm local, tạm dừng/tiếp tục và khôi phục phiên ghi.
- [ ] Import audio từ bộ nhớ theo thao tác của người dùng.
- [ ] Tích hợp một ASR local baseline.
- [ ] Hiển thị transcript có timestamp.
- [ ] Phát lại audio theo đoạn và chỉnh sửa transcript.
- [ ] Xuất TXT/SRT/VTT theo thao tác chủ động.
- [ ] Kiểm tra offline và quyền riêng tư.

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