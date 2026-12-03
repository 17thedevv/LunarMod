# Phạm vi triển khai Phase 1

Baseline `5139b0b`. Nền tảng Android chạy ngoại tuyến với tài nguyên do LunarMod tạo, trong bộ nhớ riêng của ứng dụng.

- [x] Cấu hình Gradle, APK và emulator.
- [x] Tạo giao diện Compose, điều hướng, danh mục và tìm kiếm.
- [x] Dùng chung Asset Engine, lưu thư viện bằng Room và tùy chọn bằng DataStore.
- [x] Kiểm tra chọn gói, cài, mở lại ứng dụng, phục hồi và xóa.
- [x] Chạy kiểm thử, lint và ghi bằng chứng. Cấu hình GitHub Actions.

## Luồng người dùng

Mở danh mục, tìm hoặc lọc, xem chi tiết rồi chọn một trong ba gói đi kèm. Thư viện hiển thị trạng thái cài đã xác minh sau khi mở lại ứng dụng. Người dùng có thể khôi phục ảnh gốc, sau đó xác nhận xóa gói khỏi thư viện. Các mục chỉ có ảnh xem trước hiển thị trạng thái riêng. Giao diện có chế độ tối, sáng và theo hệ thống.

## Dữ liệu và vòng đời cài đặt

- Module `:app` giữ Compose, ViewModel, danh mục JSON, Room và DataStore. `:core:asset-engine` là nguồn engine dùng chung với hai thí nghiệm Phase 0.
- Mỗi gói cài có một thư mục đích riêng. Room lưu trạng thái, mã thao tác và lỗi gần nhất. Tệp ZIP, hình xem trước, journal và backup nằm trong bộ nhớ riêng của ứng dụng.
- Ứng dụng ghi trạng thái đang cài trước khi engine áp dụng. Khi mở lại, journal còn tồn tại dẫn đến thao tác phục hồi có chủ đích. Nếu engine đã ghi dấu hoàn tất và xóa journal, ứng dụng kiểm tra lại hash trước khi cập nhật trạng thái Room.
- Mutex của repository chặn thao tác xung đột. File I/O chạy trên dispatcher IO. Từ thời điểm nhận thao tác, engine và cập nhật Room chạy đến trạng thái nhất quán trước khi hủy coroutine. Nhật ký hệ thống tập tin của Phase 0.1 tiếp tục phục vụ khôi phục nếu tiến trình kết thúc giữa giao dịch.

Phase 1 xử lý nội dung mẫu của dự án. Giấy phép tích hợp trò chơi, quyền phân phối tài nguyên trò chơi, xét duyệt phát hành và điều kiện quảng cáo vẫn đang mở.
