# Thiết kế đồng bộ nhiều thiết bị

## Mục tiêu

MeetingNote đồng bộ toàn bộ phiên họp giữa các thiết bị đã mở cùng Vault. OneDrive là nơi vận chuyển/lưu trữ ciphertext, không phải nơi xử lý nội dung.

## Ranh giới bảo mật

- Audio, transcript, workspace, ghi chú, highlight, hashtag, tên phiên họp và metadata đồng bộ đều được mã hóa trên thiết bị trước khi gửi.
- Tên object trên OneDrive là mã ngẫu nhiên; metadata Graph chỉ gồm thông tin vận chuyển như kích thước, eTag và thời điểm sửa.
- Recovery Key và DEK không bao giờ được gửi lên Graph.
- Sync OFF không lên lịch upload/download tự động. Ghi âm, ASR và lưu nội bộ vẫn hoạt động bình thường.
- Không xóa object cloud chỉ vì một thiết bị không còn thấy file cục bộ.

## Mô hình phiên bản và xung đột

Mỗi phiên họp có session ID ổn định và mỗi lần thay đổi tạo revision ID mới. Manifest mã hóa mang:
- revision ID và parent revision ID;
- device ID ngẫu nhiên riêng cho cài đặt;
- sequence tăng đơn điệu trên thiết bị tạo revision;
- tombstone tường minh khi người dùng xóa phiên họp;
- danh sách object audio chunk và dữ liệu workspace/transcript.

Không dùng đồng hồ hệ thống để quyết định bản nào thắng. Nếu một revision là con trực tiếp của revision còn lại, có thể áp dụng theo thứ tự nhân quả. Nếu hai thiết bị cùng sửa từ một revision cha, giữ cả hai nhánh và báo xung đột; không tự ghi đè. Xóa-vs-sửa cũng là xung đột cần xác nhận.

## Chu trình đồng bộ dự kiến

1. Khi người dùng bật Sync ON, xác nhận tài khoản OneDrive và Vault đã sẵn sàng; chạy một lượt reconcile ban đầu.
2. Tạo encrypted inventory/index để phát hiện phiên họp mới, thay đổi và tombstone mà không lộ tên hay ID có nghĩa trên cloud.
3. Tạo hàng đợi local-first; thay đổi khi offline được giữ lại để retry.
4. Worker chạy khi có mạng, dùng MSAL lấy token im lặng. Không chạy khi Sync OFF.
5. Upload audio theo chunk mã hóa, xác minh integrity, sau đó upload manifest commit cuối cùng.
6. Download vào file tạm, xác minh GCM tag/hash/đủ chunk rồi mới atomically đưa vào kho local.
7. Áp dụng tombstone chỉ khi causality xác nhận; giữ tombstone đủ lâu để thiết bị offline quay lại nhận được.
8. Khi lỗi hoặc xung đột, giữ dữ liệu local và remote; hiển thị trạng thái dễ hiểu để người dùng xử lý.

## Các pha triển khai

- Pha A: mô hình revision nhân quả và unit tests cho quyết định an toàn (đã bắt đầu).
- Pha B: encrypted inventory, device identity, revision chain và tombstone.
- Pha C: local session scanner, hàng đợi thay đổi và full reconciliation.
- Pha D: công tắc ON/OFF, Sync Now, WorkManager, retry/backoff và trạng thái UI.
- Pha E: kiểm thử hai thiết bị thật gồm tạo mới, sửa tuần tự, sửa đồng thời, xóa, offline/online, cài mới/khôi phục.

## Trạng thái triển khai hiện tại (đối chiếu code ngày 25/12/2026)

- AutoSync hiện chạy reconcile khi ứng dụng ở foreground và không ghi âm/tạm dừng: nhập/cập nhật các phiên remote trước, sau đó duyệt các phiên local để upload nếu cần. Chu kỳ hiện tại là 15 phút. Danh mục object dùng Graph Delta: lần đầu thiết bị lập catalog đầy đủ; các lượt sau chỉ áp dụng object mới/thay đổi/xóa từ checkpoint đã lưu.
- Sync Now gọi cùng luồng full-catalog, bỏ qua công tắc AutoSync nhưng dùng chung cổng chống chạy đồng thời.
- `VaultSessionSync` là implementation runtime hiện tại; lớp này xử lý upload, restore, import/reconcile, tombstone, inventory, fingerprint và reset.
- `VaultSyncReconciler` và `EncryptedUploadCoordinator` hiện mới là scaffolding được kiểm thử riêng, chưa điều khiển luồng production.
- Manifest runtime `MN-SESSION-2` có sessionId ổn định, revision số, contentFingerprint, chunk IDs, workspace và transcript. Parent revision/device sequence chưa được ghi vào manifest; do đó causal conflict model trong phần thiết kế phía trên chưa được triển khai.
- Tombstone đã được đồng bộ và đối chiếu theo sessionId, URI hash và fingerprint tương thích cũ; cần tiếp tục kiểm thử xóa hai chiều.
- Graph provider hỗ trợ cả liệt kê đầy đủ theo trang (dành cho kiểm kê/reset chủ động) và Delta paging cho luồng đồng bộ thường ngày. Checkpoint `deltaLink` cùng catalog object được lưu nguyên tử trong vùng app-private, tách theo OneDrive drive ID và Vault folder ID. Chỉ chốt checkpoint sau khi tải và áp dụng đủ mọi trang; nếu checkpoint hết hạn/không hợp lệ, thiết bị dựng lại catalog bằng một lượt Delta enumeration mới. Các dấu xóa được ánh xạ bằng Graph driveItem ID, kể cả khi Graph không trả tên file. Catalog chỉ chứa ID opaque và metadata vận chuyển; không chứa token, khóa Vault hay plaintext. Audio vẫn chia chunk 2 MiB và manifest được upload cuối. Resumable upload session chưa được triển khai.
- Một mutex process-wide bảo vệ các thao tác Vault; Activity có thêm cổng điều phối AutoSync/Sync Now/revision polling. Refactor phải hợp nhất trách nhiệm điều phối, không tạo thêm khóa cạnh tranh.

Các mục trong phần mô hình phiên bản/xung đột phía trên là **đích kiến trúc**, không được hiểu nhầm là đã có trong runtime. Xem `ONEDRIVE_REFACTOR_PLAN.md` để biết phát hiện và thứ tự tái cấu trúc.
