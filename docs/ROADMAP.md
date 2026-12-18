# Lộ trình phát triển

## Phase 0 — Foundation

- [x] Tạo repository riêng và đặt nguyên tắc local-first.
- [x] Phác thảo ranh giới module và hướng tích hợp VG.
- [x] Chọn thiết bị thử nghiệm đầu tiên: OnePlus 11.
- [x] Định nghĩa schema transcript và metadata ASR ban đầu.
- [x] Chốt lựa chọn sync: OneDrive for Business, mã hóa client-side, đồng bộ toàn bộ audio và dữ liệu.
- [x] Chốt mô hình khôi phục bằng Recovery Key.
- [ ] Xác minh tenant policy và Microsoft Entra app registration.
- [ ] Xác minh phiên bản Android thực tế trên thiết bị thử nghiệm.

## Phase 1 — Vault security foundation

- [ ] Sinh Vault DEK và Recovery Key bằng SecureRandom.
- [ ] AES-256-GCM envelope, nonce/AAD/version và checksum.
- [ ] Bọc khóa local bằng Android Keystore.
- [ ] UI tạo/xác nhận/lưu Recovery Key an toàn.
- [ ] UI khôi phục vault trên thiết bị mới.
- [ ] Unit tests cho crypto, tamper detection và recovery.
- [ ] Không thay đổi hành vi ghi âm/ASR hiện tại.

## Phase 2 — OneDrive for Business connector

- [ ] Tạo/cấu hình Entra ID Android public client (không client secret).
- [ ] MSAL Authorization Code + PKCE và tenant sign-in.
- [ ] Chốt delegated Graph permission tối thiểu với tenant admin.
- [ ] Chọn app folder hoặc thư mục do người dùng cấp quyền.
- [ ] Upload/download ciphertext và xử lý token expiry.
- [ ] Resumable upload session cho audio lớn.
- [ ] Delta query hoặc cơ chế liệt kê thay đổi phù hợp với drive/tenant.

## Phase 3 — Encrypted session sync

- [ ] Object IDs opaque và encrypted manifests.
- [ ] Chunked encryption/upload cho audio gốc.
- [ ] Sync queue độc lập với recording/ASR.
- [ ] Two-device bootstrap bằng Recovery Key.
- [ ] Delta discovery và tải object ciphertext.
- [ ] Retry, pause/resume và kiểm tra integrity.

## Phase 4 — Merge, history and safety

- [ ] Operation log có device ID, sequence và base version.
- [ ] Merge additive cho notes/tags/highlights/annotations.
- [ ] Tombstone cho xóa và retention policy.
- [ ] Giữ cả hai phiên bản khi chỉnh sửa đồng thời cùng trường.
- [ ] UI xử lý xung đột và lịch sử phiên bản.
- [ ] Key rotation và thu hồi thiết bị.

## Phase 5 — Background sync and release

- [ ] WorkManager với điều kiện mạng/sạc theo lựa chọn người dùng.
- [ ] Sync Now, pause/resume, trạng thái và dung lượng.
- [ ] Cảnh báo khi Recovery Key chưa được sao lưu.
- [ ] Kiểm thử bảo mật và phục hồi trên thiết bị thật.
- [ ] Phát hành beta trước khi bật auto-sync mặc định.

## Các luồng hiện hữu (tiếp tục song song)

- [ ] Ghi âm local, tạm dừng/tiếp tục và khôi phục phiên ghi.
- [ ] Tích hợp ASR local baseline và cải thiện VietASR.
- [ ] Transcript có timestamp, playback và chỉnh sửa.
- [ ] ASR Lab: adapter nhiều model, CER/WER, latency, RAM.
- [ ] Meeting intelligence local: VAD, diarization, notes và action items.
- [ ] Reuse engine cho VG sau khi API ổn định.

## Nguyên tắc phát hành

Không đánh đổi local processing để lấy tính năng sync. Không upload dữ liệu rõ. Không đưa audio cuộc họp thật lên Git/CI. Mọi thay đổi quyền mạng, storage, export hoặc telemetry cần rà soát bảo mật.
