# Báo cáo triển khai LunarMod Phase 1

Phase 1 đạt 14/14 mục nghiệm thu trong phạm vi ứng dụng độc lập. Ngày xác minh 03/12/2026 (Asia/Bangkok). Ứng dụng chạy trên Pixel 8 emulator API 34. Baseline `5139b0b`, nhánh `phase-1/application-foundation`.

## Phần đã triển khai

- **Trang chủ** hiển thị bộ tuyển chọn và các mục mới. **Danh mục** có 12 hình do LunarMod tạo, ba nhóm, tìm kiếm không cần gõ dấu và bộ lọc. Ba mục kèm gói cài. Chín mục hiển thị nhãn chỉ xem trước.
- **Chi tiết** hiển thị ảnh, phiên bản, dung lượng, nguồn và giấy phép. Luồng cài kiểm tra gói trước khi áp dụng, hiển thị các giai đoạn engine và xác minh SHA-256. Ảnh sau khi cài hoặc khôi phục được đọc từ bộ nhớ ứng dụng.
- **Thư viện** lưu trạng thái qua lần mở lại, có thao tác khôi phục, phục hồi giao dịch và xóa có xác nhận. **Cài đặt** lưu chế độ tối, sáng hoặc theo hệ thống và quản lý bộ nhớ đệm.
- `:app` giữ Compose, Navigation, ViewModel và repository. Room lưu phiên bản, trạng thái, ID thao tác và lỗi gần nhất. DataStore chỉ lưu tùy chọn. Coil đọc ảnh WebP cục bộ. Ứng dụng khởi tạo các repository một lần, nên chưa cần Hilt.
- `:core:asset-engine` chứa nguồn Kotlin dùng chung với hai thí nghiệm Phase 0. Room lưu thao tác trước khi engine ghi đích. Lần mở kế tiếp kiểm tra journal hoặc xác minh lại dấu hoàn tất. Engine kiểm tra bản sao trước và sau khi thay thế trong luồng khôi phục. Các gói và backup lưu dưới `filesDir`, tác vụ tệp chạy trên dispatcher IO.
- Tệp chính nằm trong [app](../../app/), [core:asset-engine](../../core/asset-engine/) và [GitHub Actions](../../.github/workflows/android.yml). Trình tạo nội dung mẫu nằm trong [tools](../../tools/).

## Phiên bản thực tế

| Nhóm | Phiên bản |
|---|---|
| Build | Gradle 8.14.3, AGP 8.13.2, Kotlin và Compose compiler 2.2.21, KSP 2.3.2 |
| Ứng dụng | `com.lunarmod.app`, `0.1.0-alpha.1` (1), minSdk 26, compile/targetSdk 36, Java/Kotlin 17 |
| Giao diện | Compose BOM 2025.11.00, Compose UI 1.9.4, Material 3 1.4.0, Activity 1.11.0, Lifecycle 2.9.4, Navigation 2.9.5, Coil 3.3.0 |
| Dữ liệu | Room 2.7.2, DataStore 1.1.7, Coroutines 1.10.2, Gson 2.13.2 |
| Kiểm thử mới | JUnit 4.13.2, AndroidX JUnit 1.3.0 và Runner 1.7.0, Compose UI Test 1.9.4 |

Đã giữ toolchain Phase 0.1 và ghim phiên bản phụ thuộc. Yêu cầu target API 36 của Google Play cho ứng dụng điện thoại mới và bản cập nhật được xác minh ngày 03/12/2026. [Android Developers](https://developer.android.com/google/play/requirements/target-sdk)

## Build và kiểm thử

- Gradle cấu hình dự án và phân giải được phụ thuộc. Lượt kiểm tra cục bộ hoàn tất với APK debug tại `app/build/outputs/apk/debug/app-debug.apk`. Android lint có 0 lỗi và 19 cảnh báo về phiên bản, target API và cấu hình sao lưu cho API cũ.
- JVM có **5/5 bài ứng dụng** và **25/25 bài engine/fixture/benchmark**, gồm T01–T21 giữ nguyên phạm vi và bài T22 mới. Android PoC Phase 0 có **3/3 bài** trên cùng emulator.
- Android app có **9/9 bài trên emulator**, gồm **7 bài tích hợp** và **2 bài Compose UI**. Đã kiểm tra cả ba gói, từ chối ZIP hỏng, chặn xung đột, ghi nhận cần phục hồi khi bị gián đoạn, phục hồi từ backup, lưu tùy chọn giao diện và luồng điều hướng. [XML Android](../../evidence/phase-1/tests/phase1-android.xml)
- Luồng thủ công chạy ngoại tuyến trên API 34. Đã cài Quỹ đạo Tím, kiểm tra SHA-256, dừng tiến trình 4877, mở lại với PID 5117 và xác nhận trạng thái đã cài trong Thư viện. Sau khôi phục, SHA-256 khớp ảnh gốc. Xóa gói đưa Thư viện về rỗng. [Nhật ký tái lập](../../evidence/phase-1/offline-restart.log)
- Màn hình đã chụp gồm [Trang chủ](../../evidence/phase-1/screens/01-home.png), [Danh mục](../../evidence/phase-1/screens/02-catalog.png), [Chi tiết đã cài](../../evidence/phase-1/screens/03-installed-detail.png), [Thư viện sau khi mở lại](../../evidence/phase-1/screens/04-library-after-restart.png) và [Cài đặt](../../evidence/phase-1/screens/06-settings.png).

## Kiểm tra điều kiện nghiệm thu

| Mục | Trạng thái | Bằng chứng |
|---|---|---|
| G01 Build và khởi chạy | PASS | [Kết quả build](../../evidence/phase-1/local-checks.log) và [ADB cold launch](../../evidence/phase-1/offline-restart.log). |
| G02 Giao diện Compose | PASS | [Design system](../../app/src/main/java/com/lunarmod/app/designsystem/) và [ảnh danh mục](../../evidence/phase-1/screens/02-catalog.png). |
| G03 Điều hướng chính và chi tiết | PASS | `NavigationTest` trong [XML Android](../../evidence/phase-1/tests/phase1-android.xml). |
| G04 Danh mục, tìm kiếm, lọc | PASS | [CatalogTest](../../evidence/phase-1/tests/TEST-com.lunarmod.app.CatalogTest.xml). |
| G05 Engine dùng chung trên Android | PASS | [Luồng ngoại tuyến](../../evidence/phase-1/offline-restart.log) và [Android PoC](../../evidence/phase-1/tests/phase0-android.xml). |
| G06 Luồng cài và khôi phục ngoại tuyến | PASS | [Nhật ký và hai SHA-256](../../evidence/phase-1/offline-restart.log). |
| G07 Lưu trạng thái qua lần mở lại ứng dụng | PASS | [Hai PID và kết quả Thư viện](../../evidence/phase-1/offline-restart.log). |
| G08 Khôi phục và xử lý cần phục hồi | PASS | `RepositoryTest` kiểm tra lỗi gián đoạn, mở lại Room và khôi phục ảnh gốc. [XML Android](../../evidence/phase-1/tests/phase1-android.xml) |
| G09 Regression Phase 0.1 | PASS | [XML JVM và Android PoC](../../evidence/phase-1/tests/). |
| G10 Kiểm thử ứng dụng mới | PASS | [5 bài JVM và 9 bài Android](../../evidence/phase-1/tests/). |
| G11 Lint và build cục bộ | PASS | [Log Gradle](../../evidence/phase-1/local-checks.log) và [XML lint](../../evidence/phase-1/lint-results-debug.xml). |
| G12 Workflow GitHub Actions đã cấu hình | PASS | [Workflow](../../.github/workflows/android.yml) có bước Gradle, phụ thuộc, lint, test và debug APK. Chạy trên GitHub **NOT RUN**. |
| G13 Phạm vi ứng dụng độc lập | PASS | [Manifest APK](../../evidence/phase-1/apk.txt) và danh mục đóng gói nội bộ. |
| G14 Báo cáo và bằng chứng | PASS | Báo cáo này và [chỉ mục tái lập](EVIDENCE_INDEX.md). |

## Giới hạn và bước tiếp theo

API 26 chỉ là cấu hình minSdk. Thiết bị vật lý, API khác, độ bền khi mất điện và việc hệ điều hành kết thúc giữa một thao tác thực tế vẫn chưa được đánh giá. Luồng ADB xác minh dừng tiến trình sau khi cài xong. Thử nghiệm lỗi gián đoạn dùng lỗi được chèn vào engine và sao lưu. Gói chỉ kiểm tra tính toàn vẹn bằng hash. Chữ ký phát hành và quản lý khóa nằm ngoài milestone.

Quyền truy cập và tích hợp Liên Quân Mobile, quyền phân phối tài nguyên trò chơi, phê duyệt Google Play và điều kiện quảng cáo vẫn đang mở. Các giới hạn đã được ghi trong [báo cáo Phase 0.1](../phase-0/PHASE_0_1_REVIEW.md). Bước đề xuất sau duyệt là kiểm thử nền tảng độc lập trên thiết bị thật và API 26, rồi đo phục hồi khi hệ điều hành kết thúc ứng dụng giữa giao dịch.

Commit nền tảng `b820490`. Commit ứng dụng và kiểm thử `ed69423`. Commit workflow `bb764a7`. Hồ sơ nghiệm thu được lưu trong commit tài liệu trên nhánh cục bộ.
