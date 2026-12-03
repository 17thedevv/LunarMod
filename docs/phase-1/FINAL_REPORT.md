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
| G12 Workflow GitHub Actions | PASS | [Workflow](../../.github/workflows/android.yml); [push run](https://github.com/17thedevv/LunarMod/actions/runs/47062748123) và [pull-request run](https://github.com/17thedevv/LunarMod/actions/runs/47062754772) đều PASS trên commit `13b333361a44cd456d9037c28341490931e04723`. |
| G13 Phạm vi ứng dụng độc lập | PASS | [Manifest APK](../../evidence/phase-1/apk.txt) và danh mục đóng gói nội bộ. |
| G14 Báo cáo và bằng chứng | PASS | Báo cáo này và [chỉ mục tái lập](EVIDENCE_INDEX.md). |

## Giới hạn và bước tiếp theo

API 26 chỉ là cấu hình minSdk. Thiết bị vật lý, API khác, độ bền khi mất điện và việc hệ điều hành kết thúc giữa một thao tác thực tế vẫn chưa được đánh giá. Luồng ADB xác minh dừng tiến trình sau khi cài xong. Thử nghiệm lỗi gián đoạn dùng lỗi được chèn vào engine và sao lưu. Gói chỉ kiểm tra tính toàn vẹn bằng hash. Chữ ký phát hành và quản lý khóa nằm ngoài milestone.

Quyền truy cập và tích hợp Liên Quân Mobile, quyền phân phối tài nguyên trò chơi, phê duyệt Google Play và điều kiện quảng cáo vẫn đang mở. Các giới hạn đã được ghi trong [báo cáo Phase 0.1](../phase-0/PHASE_0_1_REVIEW.md). Bước đề xuất sau duyệt là kiểm thử nền tảng độc lập trên thiết bị thật và API 26, rồi đo phục hồi khi hệ điều hành kết thúc ứng dụng giữa giao dịch.

Commit nền tảng `b820490`. Commit ứng dụng và kiểm thử `ed69423`. Commit workflow `bb764a7`. Hồ sơ nghiệm thu được lưu trong commit tài liệu trên nhánh cục bộ.

## Sửa chữa theo review Phase 1

Ngày xác minh 03/12/2026 trên Pixel 8 API 34. Các sửa chữa chỉ tác động đến thư viện cục bộ của LunarMod và tài nguyên tổng hợp.

- **R1-01 — Vòng đời backup:** sau khi Room đã lưu trạng thái cuối, repository dọn backup không còn được tham chiếu. Backup của thao tác đang cài hoặc cần phục hồi vẫn được giữ. Sáu vòng cài/khôi phục liên tiếp xác nhận mỗi lần cài chỉ giữ một backup đang hoạt động và sau khôi phục không còn backup cũ.
- **R1-02 — Tệp mồ côi:** Room ghi ý định `INSTALLING` trước khi `prepare()` tạo tệp. Khi khởi động, gói tạm trong cache và thư mục không có Room record/journal/restore marker được dọn; journal hoặc restore marker không được xóa mà được đưa thành mục cần phục hồi. Trạng thái `REMOVING` được lưu trước khi xóa tệp, để lần mở kế tiếp tiếp tục hoàn tất xóa. Đã chèn lỗi tại các ranh giới sau prepare và trước/sau xóa tệp.
- **R1-03 — Toàn vẹn trạng thái:** trước khi hiện thư viện, app kiểm tra từng gói đã cài trên dispatcher I/O. Tài nguyên thiếu hoặc sai hash chuyển sang trạng thái cần phục hồi, ảnh cài không còn được hiển thị như đã xác minh và backup vẫn được giữ để khôi phục bản gốc. Kiểm thử xác nhận cả trường hợp thiếu và hỏng; việc kiểm tra không chạy trên main thread.
- **R1-04 — Phản hồi phục hồi:** thông báo riêng cho đối soát cài đặt đã hoàn tất, khôi phục tài nguyên gốc, phục hồi thất bại và phục hồi vẫn cần xử lý. Marker `recovery.json` được ghi sau khi xác minh bản gốc và trước khi xóa journal, giúp Room hoàn tất đối soát nếu tiến trình dừng ở ranh giới này.
- **Backup API cũ:** thêm `fullBackupContent` loại trừ `files` và `database`, đồng nhất với chính sách `dataExtractionRules`. Cảnh báo `DataExtractionRules` đã hết mà không nâng phiên bản dependency.

### Xác minh sau sửa

- **32/32 JVM:** 6 bài unit test ứng dụng; 26 bài engine, fixture và benchmark Phase 0.
- **19/19 Android ứng dụng** trên Pixel 8 API 34, gồm kiểm thử repository và Compose UI; **3/3 Android Phase 0.1** trên cùng emulator.
- `lintDebug`: **0 lỗi, 18 cảnh báo** còn lại về phiên bản dependency/AGP và target API. `assembleDebug`: PASS.
- GitHub Actions `push` và `pull_request`: PASS trên commit sửa test `13b333361a44cd456d9037c28341490931e04723`; hai lượt chạy đã kiểm tra Gradle, lint, JVM unit và APK.
- Lệnh, log Gradle và kết quả cuối nằm trong [review-repairs-checks.log](../../evidence/phase-1/review-repairs-checks.log); XML test và lint đã cập nhật trong [evidence/phase-1](../../evidence/phase-1/).

### Giới hạn còn lại

Kiểm tra toàn vẹn đọc và hash toàn bộ tài nguyên đã cài trên luồng I/O khi app khởi động; thư viện lớn có thể mất thời gian trước khi hiện. Nếu backup hoặc marker phục hồi cũng hỏng, app giữ nguyên dữ liệu cùng trạng thái cần phục hồi và không tự xóa; chưa có công cụ sửa backup hỏng. Kiểm thử gián đoạn mô phỏng bằng lỗi tại ranh giới persistence, không mô phỏng mất điện hay thiết bị vật lý. Tích hợp trò chơi, quyền tài nguyên và phân phối vẫn ngoài phạm vi.
