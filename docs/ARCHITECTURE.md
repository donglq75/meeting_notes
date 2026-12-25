# Kiến trúc MeetingNote

## 1. Nguyên tắc

- Local-first: mọi xử lý nội dung cuộc họp diễn ra trên thiết bị.
- Đồng bộ cloud là tùy chọn, độc lập với ghi âm và ASR.
- OneDrive for Business chỉ lưu ciphertext; không có cloud ASR/AI.
- Audio gốc là nguồn dữ liệu đối chiếu; transcript có thể được tạo lại bằng model khác.
- Không đưa audio/transcript/khóa vào log.
- Dữ liệu đồng bộ phải mã hóa trước khi rời thiết bị.

## 2. Các lớp kiến trúc

```text
app/
  feature/
    recording/       # Ghi âm local
    transcript/      # Transcript, timestamp, playback, editing
    meeting/         # Notes, highlights, hashtags, annotations
    sync/            # Thiết lập, trạng thái và thao tác đồng bộ
core/
  audio/             # Thu âm, giải mã và chuẩn hóa audio
  asr/               # Hợp đồng engine và adapter model local
  storage/           # Session store và repository
  security/
    vault/           # Vault key, Recovery Key, AES-GCM, envelope
    keystore/        # Bọc khóa cục bộ bằng Android Keystore
  sync/
    model/           # Manifest, object ID, operation, version
    engine/          # Lập kế hoạch và hợp nhất thay đổi
    onedrive/        # MSAL + Microsoft Graph transport
docs/
```

Đây là ranh giới logic; chỉ tách Gradle module khi dependency và API đã ổn định.

## 3. Luồng dữ liệu local-first

1. Người dùng tạo phiên họp và chủ động bắt đầu ghi âm.
2. Audio được ghi vào app-private storage.
3. Pipeline local chuẩn hóa audio, VAD và ASR.
4. Transcript, notes, highlights và metadata được lưu trong session repository.
5. Khi sync được bật, Sync Engine lấy snapshot/operation cần đồng bộ.
6. Crypto layer mã hóa từng object trước khi OneDrive transport nhận byte dữ liệu.
7. Thiết bị khác tải ciphertext, xác minh authentication tag rồi giải mã cục bộ.
8. Mất mạng chỉ làm hàng đợi sync chờ; không ảnh hưởng ghi âm, ASR hay chỉnh sửa.

## 4. Vault và Recovery Key

- Tạo một Vault Data Encryption Key (DEK) ngẫu nhiên 256-bit cho mỗi vault.
- Dữ liệu được mã hóa bằng AES-256-GCM; mỗi lần mã hóa dùng nonce 96-bit mới, không tái sử dụng nonce với cùng DEK.
- Recovery Key là chuỗi ngẫu nhiên entropy cao do app sinh, hiển thị một lần và người dùng tự lưu ngoại tuyến.
- Recovery Key được dùng trực tiếp làm khóa gốc để mở envelope chứa DEK; định dạng có version và checksum để phát hiện nhập sai. Không dùng mật khẩu yếu làm khóa.
- Trên mỗi thiết bị, DEK được bọc bằng khóa Android Keystore riêng của thiết bị; không ghi DEK rõ vào SharedPreferences, database hoặc file.
- Thiết bị mới nhập Recovery Key để mở DEK, sau đó tạo bản bọc local bằng Android Keystore.
- Không gửi Recovery Key hoặc DEK rõ đến Microsoft Graph.
- Mất Recovery Key và mất tất cả thiết bị đã đăng ký đồng nghĩa không thể khôi phục vault; phải cảnh báo rõ trong UI và hướng dẫn tạo bản sao Recovery Key an toàn.

## 5. Định dạng object và mã hóa

Mỗi object mã hóa có envelope versioned, tối thiểu gồm:
- magic/version và thuật toán;
- object ID ngẫu nhiên;
- nonce;
- ciphertext;
- GCM authentication tag.

Các trường nhận dạng cần thiết để đồng bộ được đặt trong header tối thiểu; tiêu đề cuộc họp, tên người tham dự, tên audio, nội dung, timestamp nhạy cảm và metadata phiên phải nằm trong ciphertext. Cloud filenames chỉ dùng UUID/opaque IDs.

Audio lớn được mã hóa theo chunk độc lập để upload tiếp tục được. Mỗi chunk có nonce duy nhất và AAD chứa vault ID, object ID, chunk index, format version. Chỉ đánh dấu object hoàn tất khi manifest mã hóa đã được upload thành công.

## 6. OneDrive for Business

- Đăng nhập bằng MSAL theo OAuth 2.0 Authorization Code + PKCE cho Android public client.
- Tenant/account được cấu hình theo chính sách Microsoft 365 của tổ chức; không nhúng client secret.
- Dùng Microsoft Graph delegated permissions, ưu tiên quyền tối thiểu được tenant admin cho phép. Không giả định Files.ReadWrite.AppFolder dùng được cho Business.
- Phạm vi lưu trữ là thư mục ứng dụng riêng dưới drive của người dùng, nếu tenant policy và quyền được cấp cho phép; nếu không, dùng thư mục app-specific do người dùng chọn.
- Upload file lớn bằng upload session có thể tiếp tục; tải thay đổi bằng delta query khi endpoint/drive hỗ trợ.
- Token OAuth do MSAL quản lý; không tự lưu password Microsoft.
- Không dùng tên cuộc họp trong tên thư mục/file cloud.

## 7. Mô hình đồng bộ và xung đột

- Mỗi thiết bị có device ID ngẫu nhiên; mỗi phiên có session ID ổn định.
- Mỗi thay đổi tạo operation ID duy nhất, device ID, sequence, parent/base version và payload đã mã hóa.
- Không dùng last-write-wins cho nội dung người dùng.
- Notes/hashtags/highlights/annotations dạng additive được hợp nhất theo operation ID, chống áp dụng trùng.
- Xóa dùng tombstone có version; không xóa vật lý ngay khi chưa chắc các thiết bị đã nhận tombstone.
- Hai chỉnh sửa đồng thời trên cùng trường văn bản được giữ thành hai phiên bản và yêu cầu người dùng chọn/hợp nhất.
- Audio gốc là object bất biến; thay audio tạo object/version mới.
- Manifest và operation log cũng được mã hóa; metadata bên ngoài chỉ đủ để liệt kê blob và truyền tải.

## 8. Cấu trúc cloud dự kiến

```text
MeetingNoteVault/
  vault_header.enc
  devices/{opaque_device_id}.enc
  manifests/{opaque_session_id}.enc
  objects/{opaque_object_id}.enc
  operations/{opaque_device_id}/{sequence}.enc
```

Không dùng tên file gốc hoặc tên cuộc họp trong đường dẫn. Kích thước và thời điểm truyền tải vẫn có thể bị nhà cung cấp cloud quan sát.

## 9. Tích hợp COROS DJI Studio / VG

MeetingNote là ứng dụng độc lập. Chỉ chia sẻ thư viện lõi sau khi xác định API ổn định, kiểm tra ABI/runtime, giấy phép và bảo đảm dữ liệu không bị ghi log hoặc truyền ra ngoài.
