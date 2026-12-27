# Yêu cầu bảo mật và quyền riêng tư

## Chính sách: LOCAL-FIRST + ENCRYPTED SYNC

MeetingNote xử lý nội dung cuộc họp nhạy cảm. Ghi âm, ASR, biên tập và mọi xử lý nội dung luôn chạy trên thiết bị. Người dùng có thể bật đồng bộ OneDrive for Business, nhưng chỉ ciphertext được phép rời thiết bị.

### Không được phép

- Gửi audio, transcript, tên người tham dự, nội dung họp hoặc metadata nhạy cảm ở dạng rõ tới cloud.
- Gọi cloud ASR, cloud LLM, online AI hoặc API phân tích nội dung.
- Gửi Recovery Key, DEK hoặc khóa mã hóa rõ tới Microsoft Graph.
- Thu thập analytics/telemetry có thể chứa nội dung hoặc metadata cuộc họp.
- Tự động bật đồng bộ hoặc upload trước khi người dùng hoàn tất thiết lập.
- Đưa dữ liệu cuộc họp thật vào Git, CI, issue công khai hoặc log.

### Mã hóa và khóa

- Dùng AES-256-GCM với nonce duy nhất cho mỗi lần mã hóa.
- Sinh DEK ngẫu nhiên 256-bit cho vault.
- Sinh Recovery Key có entropy cao bằng SecureRandom; hiển thị một lần, có checksum, yêu cầu người dùng xác nhận đã lưu.
- Recovery Key mở envelope chứa DEK; không dùng mật khẩu Microsoft hoặc mật khẩu ngắn làm khóa mã hóa.
- Android Keystore bảo vệ khóa bọc DEK riêng trên từng thiết bị.
- Không lưu DEK/Recovery Key rõ trong file, database, SharedPreferences, clipboard hoặc log.
- Có versioning và key rotation plan; không thay khóa đang hoạt động khi chưa re-encrypt hoặc giữ được envelope cũ.
- Mất Recovery Key và mọi thiết bị tin cậy có thể khiến vault không thể khôi phục; phải thông báo rõ.

### OneDrive Business

- Xác thực bằng MSAL public client; không nhúng client secret.
- Xin delegated permission tối thiểu phù hợp với tenant; không mặc định quyền app-folder của OneDrive Personal.
- Token OAuth được MSAL quản lý.
- Chỉ truyền ciphertext; tên cloud object phải opaque, không tiết lộ tên cuộc họp.
- Đồng bộ có thể tạm dừng; lỗi mạng không được chặn ghi âm/ASR.
- Xóa dữ liệu phải dùng tombstone và có quy tắc xử lý trên thiết bị khác.

### Kiểm thử bảo mật

- Kiểm tra manifest, quyền INTERNET và mọi network client.
- Rà soát dependency để loại SDK quảng cáo, analytics và tracking.
- Kiểm thử airplane mode; xác minh ghi âm/ASR vẫn hoạt động.
- Kiểm thử traffic để bảo đảm request Graph chỉ mang ciphertext và metadata tối thiểu.
- Kiểm tra logcat, backup rules, exported components và vùng lưu trữ.
- Kiểm thử sai Recovery Key, sai tag, object bị cắt, upload gián đoạn và khôi phục trên thiết bị mới.
- Không dùng dữ liệu cuộc họp thật trong fixture/CI.

### Giới hạn cần nói rõ

E2E encryption bảo vệ dữ liệu trên đường truyền và khi lưu trên cloud, nhưng không bảo vệ nội dung khi thiết bị đang mở khóa và ứng dụng đang sử dụng. Nhà cung cấp cloud vẫn có thể quan sát dung lượng, thời điểm truyền tải và một số thông tin tài khoản/drive. Khóa màn hình, trạng thái thiết bị và thao tác export của người dùng vẫn quan trọng.
