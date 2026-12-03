# LunarMod Phase 2 — báo cáo hoàn tất

Ngày: 04/12/2026
Branch: `phase-2/core-product-experience`
Baseline: `c2614767a862639b580f821170ce072abb47a888`
PR: [#2](https://github.com/17thedevv/LunarMod/pull/2), đang mở vào `main`, chưa merge.

## Kết quả triển khai

Đã chuyển năm màn hình checkpoint thành UI Compose trong source chính: Home dashboard, catalog tướng, skin theo tướng, chi tiết skin và quản lý skin đã chọn. Giao diện có bốn điểm đến chính, nền navy, grid tướng thích ứng 3–4 cột và skin hai cột; ảnh chụp emulator ở 393dp và 320dp nằm trong thư mục evidence. Prototype debug cũ đã được gỡ; ảnh checkpoint ban đầu được giữ như tư liệu lịch sử.

Catalog offline có 6 tướng hư cấu, 6 vai trò, 24 skin và 2 Skin Pack. Tìm kiếm hỗ trợ dấu tiếng Việt, lọc vai trò và yêu thích. Yêu thích và một skin đang chọn cho mỗi tướng được lưu bằng Room; migration v1→v2 không xóa thư viện Phase 1. Chọn cả pack hỗ trợ xác nhận khi thay lựa chọn khác.

Trạng thái “đã chọn”, “gói mẫu có sẵn” và “đã áp dụng cục bộ” được hiển thị riêng. Chín gói synthetic có provenance/license, manifest và SHA-256. Luồng áp dụng/khôi phục dùng Asset Engine hiện có trong sandbox riêng LunarMod; không có tích hợp hoặc thao tác vào game. Thư viện và catalog Phase 1 vẫn mở được qua Settings.

## Kết quả kiểm tra

| Hạng mục | Kết quả |
|---|---|
| App JVM unit tests | 16 passed, 0 failed |
| Asset Engine JVM regression tests | 26 passed, 0 failed |
| App instrumentation + Compose UI trên Pixel 8 API 34 | 33 passed, 0 failed |
| Storage PoC instrumentation trên Pixel 8 API 34 | 3 passed, 0 failed |
| Tổng | **78 passed, 0 failed, 0 skipped** |
| `:app:lintDebug` | Thành công, 0 errors, 17 warnings |
| `:app:assembleDebug` | Thành công |
| `:app:assembleRelease` | Thành công; APK release chưa ký |
| `experiments/asset-engine-poc test` | Thành công |
| `experiments/storage-poc connectedDebugAndroidTest` | Thành công |

Lệnh, XML JUnit, báo cáo lint và log benchmark được lưu trong `evidence/phase-2/tests/`. Đã sửa 4 gợi ý plural và loại 6 resource không còn dùng. Còn 1 cảnh báo target API, 1 AGP mới hơn, 8 dependency và 7 phiên bản thư viện mới. Không nâng dependency; `DataExtractionRules` không còn trong kết quả lint.

Benchmark emulator API 34 dùng package synthetic 10/50/100 MiB. Lần chạy review mới ghi nhận apply/restore lần lượt là 564/150 ms, 7,607/5,518 ms và 2,702/799 ms. File log cũng lưu peak PSS, storage peak và backup bytes cho từng lượt; đây là một lần chạy emulator, không phải cam kết hiệu năng trên thiết bị khác.

Build cuối được xác nhận bằng `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease`; instrumentation app, Asset Engine JVM và Storage PoC cũng được chạy lại. API 26 không có AVD hoặc system image trong môi trường (chỉ có AVD API 34 và system images API 30, 34, 37.2), vì vậy được ghi `NOT RUN`, không giả lập kết quả.

## Sửa chữa review Phase 2

| Finding | Trạng thái | Giải quyết và bằng chứng |
|---|---|---|
| P2-R1 — Xóa lựa chọn nguyên tử | **FIXED** | `SkinDao.removeSelectionForSkin()` đọc và xóa trong Room transaction; câu lệnh xóa còn kiểm tra đồng thời `heroId` và `skinId`. Regression test chạy 60 lượt remove/replace cạnh tranh trên Room in-memory và luôn giữ lựa chọn mới. |
| P2-R2 — Trạng thái persistent tường minh | **FIXED** | Favorites và selections phát `Loading`/`Ready`/`Error`, có retry; ViewModel chặn thay/xóa khi chưa `Ready`. UI hiển thị lỗi và không cho Skin Pack bỏ qua xác nhận thay thế. Có JVM và Compose regression tests cho lỗi đọc, retry, nút bị khóa và danh sách lỗi không hiện như rỗng. |
| P2-R3 — Toggle yêu thích nguyên tử | **FIXED** | `SkinDao.toggleFavorite()` chạy trong Room transaction. Regression instrumentation kiểm tra 30 cặp toggle đồng thời và một nhóm 20 toggle nhanh trên Room in-memory. |
| P2-R4 — Android API 26 | **BLOCKED** | Không có API 26 AVD hoặc system image để chạy instrumentation. API 34 tests chạy đầy đủ: 33 app/Compose và 3 Storage PoC. Chi tiết môi trường trong `evidence/phase-2/tests/verification-summary.txt`. |
| P2-R5 — Phân loại lint | **BLOCKED** đối với target API; **FIXED** với cảnh báo có thể xử lý | Đã sửa plural và dọn resource mồ côi (10 cảnh báo). Còn 17 cảnh báo: targetSdk 36 so với mức lint gợi ý 37; AGP 1; dependency 8; phiên bản thư viện 7. Không nâng dependency hàng loạt. Target 37 cần quyết định và kiểm thử tương thích có chủ đích; không đổi target chỉ để làm sạch lint. XML/TXT lint là báo cáo đầy đủ. |

Storage PoC instrumentation chạy cả gói synthetic 10/50/100 MiB trên emulator API 34; kết quả mới nằm trong `evidence/phase-2/tests/android-storage-benchmark-api34.log`. Mọi test suite được tổng hợp trong `evidence/phase-2/tests/verification-summary.txt`.

## Giới hạn và blockers còn lại

- Chỉ emulator Pixel 8 API 34 khả dụng; API 26 **NOT RUN**. Ảnh 320dp và 393dp chụp từ cùng emulator API 34; font scale 1.3x cũng được chụp và thiết lập emulator được hoàn nguyên sau đó.
- APK release hiện là unsigned. Không có hạ tầng phân phối, quảng cáo, dịch vụ mạng hay tích hợp game trong phạm vi này.
- Assets là artwork synthetic tạo cho dự án, không phải asset game. Quyền publisher, quyền phát hành và phê duyệt Play vẫn cần bằng chứng bằng văn bản trước một hoạt động phát hành.
- Các cảnh báo lint nêu trên còn lại; không có lỗi lint.
- CI GitHub Actions được theo dõi trên [PR #2](https://github.com/17thedevv/LunarMod/pull/2); trạng thái của HEAD mới nhất được báo riêng sau lần kiểm tra cuối.

## Tài liệu và bằng chứng


- Phạm vi/acceptance: [SPEC.md](SPEC.md)
- Bằng chứng: [EVIDENCE_INDEX.md](EVIDENCE_INDEX.md)
- Nghiên cứu giao diện đã chấp nhận: [UI_RESEARCH.md](UI_RESEARCH.md)
- Prototype checkpoint lịch sử: [DESIGN_CHECKPOINT.md](DESIGN_CHECKPOINT.md)
