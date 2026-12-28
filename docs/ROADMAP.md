# Lộ trình phát triển

## Phase 0 — Decisions and boundaries

- [x] Local-first: ghi âm, ASR, biên tập và xử lý nội dung chạy trên thiết bị.
- [x] Chọn OneDrive for Business / Education làm cloud ưu tiên.
- [x] Google Drive cá nhân là provider thay thế, không phải hai vault độc lập.
- [x] Mã hóa phía client; đồng bộ toàn bộ dữ liệu, bao gồm audio gốc.
- [x] Dùng Recovery Key ngẫu nhiên để khôi phục vault.
- [x] Tách hợp đồng cloud provider khỏi Vault/Crypto.
- [x] Xác minh tenant policy và Microsoft Entra app registration.
- [x] Xác minh cấu hình Android debug và redirect URI.

## Phase 1 — Vault security foundation

- [x] AES-256-GCM envelope có version, nonce và AAD.
- [x] Sinh Recovery Key entropy cao và kiểm tra checksum.
- [x] Bọc/mở DEK bằng Recovery Key.
- [x] Bảo vệ DEK local bằng Android Keystore.
- [x] Unit tests cho round-trip, nonce, tamper detection và sai Recovery Key.
- [x] Lưu DEK đã bọc bằng Android Keystore và recovery envelope mã hóa trong vùng no-backup app-private.
- [ ] Repository lưu vault header và encrypted objects.
- [x] UI tạo vault, hiển thị Recovery Key và yêu cầu xác nhận đã lưu.
- [x] UI xuất recovery envelope đã mã hóa và nhập envelope + Recovery Key để khôi phục trên thiết bị mới.
- [ ] Rà soát zeroization và vòng đời khóa.

## Phase 2 — Provider abstraction and OneDrive Education

- [x] Định nghĩa hợp đồng CloudStorageProvider chỉ nhận object ID opaque và ciphertext.
- [x] Tách encrypted upload coordinator khỏi lớp mã hóa.
- [x] Thêm MSAL Android SDK, tenant config và callback redirect cho debug build (chờ kiểm thử đăng nhập thực tế).
- [ ] Xác định tenant/account authority và đăng nhập Education.
- [ ] Xác nhận delegated Graph permission tối thiểu tenant cho phép.
- [ ] Tạo/chọn thư mục MeetingNote trong drive người dùng.
- [ ] Upload/download ciphertext và xử lý token expiry.
- [ ] Upload session có thể tiếp tục cho audio lớn.
- [ ] Delta query hoặc cơ chế liệt kê thay đổi phù hợp tenant.

## Phase 3 — Encrypted session sync

- [ ] Mã hóa manifest, transcript, notes, highlights, hashtags và metadata.
- [ ] Chunked encryption cho audio gốc; nonce duy nhất từng chunk.
- [ ] Sync queue độc lập với recording/ASR.
- [ ] Bootstrap thiết bị thứ hai bằng Recovery Key.
- [ ] Retry, pause/resume và xác minh integrity.
- [ ] Không tải plaintext vào vùng cache cloud hoặc log.

## Phase 4 — Merge, history and safety

- [x] Phác thảo mô hình revision nhân quả và quy tắc không ghi đè khi có xung đột (unit tests nền tảng đã thêm).
- [ ] Operation log mã hóa có device ID, sequence và base revision.
- [ ] Merge additive cho notes/tags/highlights/annotations.
- [ ] Tombstone mã hóa cho xóa và retention policy.
- [ ] Giữ cả hai phiên bản khi chỉnh sửa đồng thời cùng trường.
- [ ] UI xử lý xung đột và lịch sử phiên bản.
- [ ] Key rotation và thu hồi thiết bị.

## Phase 5 — Google Drive provider fallback

- [ ] Google OAuth Android public client.
- [ ] Chọn scope tối thiểu và thư mục do người dùng quản lý.
- [ ] Dùng chung vault format, object IDs và sync engine.
- [ ] Kiểm thử chuyển provider không cần giải mã/re-encrypt toàn bộ vault.

## Phase 6 — Background sync and release

- [ ] WorkManager với điều kiện mạng/sạc theo lựa chọn người dùng.
- [ ] Công tắc Sync ON/OFF có hiệu lực thật; OFF không tự upload/download.
- [ ] Sync Now, pause/resume, trạng thái và dung lượng.
- [ ] Cảnh báo khi Recovery Key chưa được sao lưu.
- [ ] Kiểm thử bảo mật và khôi phục trên thiết bị thật.
- [ ] Phát hành beta trước khi bật auto-sync mặc định.

## Phase 7 — Offline speaker diarization

Mục tiêu: xác định **ai nói ở đoạn nào** trong cuộc họp, hoàn toàn trên thiết bị. Diarization chỉ phân nhóm giọng nói thành Speaker 1, Speaker 2...; không tự biết danh tính thật của người nói. Người dùng có thể đổi nhãn thành tên người tham dự sau khi kiểm tra.

- [ ] Đánh giá API diarization của sherpa-onnx trên Android ARM64 và khả năng tương thích với runtime hiện dùng trong Mnote.
- [ ] Đánh giá pipeline segmentation + speaker embeddings + clustering; thử model Pyannote segmentation 3.0 và 3D-Speaker ERes2Net, kiểm tra giấy phép, kích thước, RAM, tốc độ và độ chính xác với tiếng Việt.
- [ ] Tạo model store riêng cho diarization: tải qua HTTPS, manifest pin phiên bản/kích thước/SHA-256, lưu app-private; không tải model vào APK.
- [ ] Xây dựng hợp đồng SpeakerDiarizationEngine độc lập với AsrEngine, hỗ trợ tiến độ, hủy tác vụ và giải phóng native resources.
- [ ] Chạy diarization trên audio PCM mono 16 kHz đã giải mã; giữ nguyên offset thời gian của audio gốc.
- [ ] Ghép khoảng thời gian speaker với TranscriptSegment theo overlap; xử lý đoạn không chắc chắn/overlap bằng nhãn chưa xác định thay vì đoán.
- [ ] Bật capability speakerLabels chỉ khi pipeline diarization thực sự hoạt động; ASR vẫn chạy độc lập nếu người dùng tắt hoặc model diarization chưa cài.
- [ ] Hiển thị nhãn speaker trong transcript; cho phép đổi tên, sửa speaker của đoạn và phát lại đoạn audio để xác minh.
- [ ] Lưu speaker IDs/labels và các chỉnh sửa trong dữ liệu phiên họp; đồng bộ như dữ liệu cuộc họp đã mã hóa đầu-cuối, không gửi audio/transcript rõ lên cloud.
- [ ] Kiểm thử audio tiếng Việt nhiều người nói, giọng miền Bắc/Trung/Nam, giọng gần nhau, tiếng ồn, người nói ngắn, nói chồng lấn và cuộc họp dài; đo sai số phân đoạn, nhầm speaker, thời gian xử lý và RAM trên OnePlus.
- [ ] Chỉ bật mặc định sau khi người dùng kiểm tra kết quả thực tế; luôn cho phép tắt diarization và sửa nhãn thủ công.

## Non-negotiable security rules

- Cloud providers chỉ nhận ciphertext và opaque IDs.
- Không gửi Recovery Key, DEK, audio/transcript rõ hoặc tên cuộc họp lên cloud.
- Không dùng cloud ASR/AI.
- Mất mạng không ảnh hưởng ghi âm/ASR.
- Không bật sync trước khi người dùng chủ động thiết lập và xác nhận đã lưu Recovery Key.
- Không dùng dữ liệu cuộc họp thật trong Git, CI, issue hoặc log.
