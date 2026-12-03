# Phase 2 — design checkpoint

Ngày: 03/12/2026
Branch: `phase-2/core-product-experience`
Baseline: `c2614767a862639b580f821170ce072abb47a888` (merge commit trên `main`)
Reviewed Phase 1 commit: `c015808fa0ed7398cc5fb5c1d9f04e9bb66f4ca7` (đã nằm trong baseline)

> **Trạng thái lịch sử:** Prototype ở checkpoint đã được thay bằng các màn hình Compose sản phẩm và luồng cục bộ trong source chính. Activity, mã và asset trùng lặp của prototype trong source set `debug` đã được gỡ. Ảnh checkpoint bên dưới được giữ nguyên làm bằng chứng review thiết kế; kết quả build/test hiện tại được ghi trong [FINAL_REPORT.md](FINAL_REPORT.md).

## Phạm vi

Checkpoint này bổ sung prototype Compose chạy trong debug build với năm màn hình: dashboard tiện ích, danh mục tướng, danh sách skin của tướng, chi tiết skin và quản lý skin đã chọn. Điều hướng ưu tiên tướng trước skin; danh mục tướng dùng bốn cột trên emulator portrait đã kiểm tra và lưới thích ứng, danh sách skin dùng hai cột. Giao diện dùng nền navy tối, mật độ gọn và chân dung nhân vật MOBA hư cấu do dự án tạo. Nghiên cứu đối chiếu đã ghi trong [UI_RESEARCH.md](UI_RESEARCH.md); không lặp lại việc khảo sát trong checkpoint này.

Đây là prototype tĩnh dùng dữ liệu minh họa trong bộ nhớ. Chọn/bỏ chọn chỉ có hiệu lực trong phiên mẫu; chưa kết nối Room, Asset Engine, gói tài nguyên hoặc game. Mọi chỗ chưa khả dụng đều được làm rõ trong UI. Trạng thái áp dụng cục bộ vẫn tách biệt với skin đã chọn; prototype không thay đổi dữ liệu trên thiết bị ngoài sandbox ứng dụng.

## Build và chạy

- Build: `.\gradlew.bat :app:assembleDebug` — **PASS**.
- Chạy thực tế: cài và mở debug APK trên Android Emulator `Pixel_8_API_34` (Android API 34, thiết bị `emulator-5554`) — **PASS**; đã mở và chụp cả năm màn hình.
- Automated unit, instrumentation và Compose UI tests: **NOT RUN** cho checkpoint này.
- Phase 1 implementations và regression tests được giữ nguyên; code prototype nằm trong source set `debug`.

## Ảnh emulator

Các PNG dưới đây là ảnh chụp màn hình thật từ emulator, lưu trong `evidence/phase-2/design-checkpoint/`:

1. `01-home.png` — dashboard tiện ích.
2. `02-hero-catalog.png` — danh mục tướng.
3. `03-hero-skins.png` — lưới skin hai cột.
4. `04-skin-detail.png` — chi tiết skin và trạng thái mẫu.
5. `05-selected-skins.png` — nhóm skin đã chọn, nêu rõ chưa áp dụng cục bộ.

Tại thời điểm checkpoint, asset minh họa và thông tin nguồn/licence được đặt cạnh nhau trong `app/src/debug/assets/phase2/`; các asset được tái sử dụng trong bản sản phẩm nằm trong `app/src/main/assets/phase2/` và có provenance kèm theo.

## Tiêu chí review thiết kế

- Có thể bắt đầu duyệt từ dashboard hoặc mở danh mục tướng qua điều hướng chính.
- Đọc được trạng thái chọn, trạng thái gói synthetic và trạng thái áp dụng cục bộ như ba khái niệm riêng.
- Không có thao tác game, tích hợp game hoặc thông báo cài đặt thành công giả.
- Chân dung/skin là minh họa hư cấu; bố cục dùng catalog tướng và lưới skin, không dùng bố cục storefront.

## Quyết định còn mở

1. Chốt điểm vào và thứ tự ưu tiên của mục gói/khôi phục khi có luồng package thật.
2. Duyệt tên, phân nhóm/vai trò, bộ lọc và số lượng cột theo các kích thước màn hình mục tiêu.
3. Duyệt phong cách chân dung và taxonomy hiển thị (tên bậc/nhãn skin); nhãn hiện tại đều là dữ liệu mẫu.
4. Chốt cách trình bày danh sách trống, chọn nhiều skin và xác nhận xóa sau khi có lưu trữ bền vững.
5. Xác nhận hệ thống phân biệt “đã chọn”, “gói đã có” và “đã áp dụng cục bộ” cho luồng sản phẩm tương lai.

Các quyết định trên chưa chặn việc review trực quan của checkpoint, nhưng cần được thống nhất trước khi triển khai business logic Phase 2.
