# LunarMod Phase 2 — báo cáo hoàn tất

Ngày: 03/12/2026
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
| App JVM unit tests | 15 passed, 0 failed |
| Asset Engine JVM regression tests | 26 passed, 0 failed |
| App instrumentation + Compose UI trên Pixel 8 API 34 | 27 passed, 0 failed |
| Storage PoC instrumentation trên Pixel 8 API 34 | 3 passed, 0 failed |
| Tổng | **71 passed, 0 failed, 0 skipped** |
| `:app:lintDebug` | Thành công, 0 errors, 27 warnings |
| `:app:assembleDebug` | Thành công |
| `:app:assembleRelease` | Thành công; APK release chưa ký |
| `experiments/asset-engine-poc test` | Thành công |
| `experiments/storage-poc connectedDebugAndroidTest` | Thành công |

Lệnh, XML JUnit, báo cáo lint và log benchmark được lưu trong `evidence/phase-2/tests/`. Lint ghi nhận 1 cảnh báo target API, 1 AGP mới hơn, 8 dependency, 7 phiên bản mới, 4 gợi ý plural và 6 resource chưa dùng. Không nâng dependency; `DataExtractionRules` không còn trong kết quả lint.

Benchmark emulator API 34 dùng package synthetic 10/50/100 MiB. Thời gian apply/restore lần lượt là 182/184 ms, 12,995/1,622 ms và 2,672/5,494 ms. File log cũng lưu peak PSS, storage peak và backup bytes cho từng lượt; đây là một lần chạy emulator, không phải cam kết hiệu năng trên thiết bị khác.

Build cuối được xác nhận bằng `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease`. Instrumentation API 34 và hai project PoC được chạy riêng theo lệnh ghi trong `evidence/phase-2/tests/verification-summary.txt`.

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
