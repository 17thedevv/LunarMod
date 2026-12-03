# Phase 2 — phạm vi và tiêu chí nghiệm thu

Ngày: 03/12/2026  
Branch: `phase-2/core-product-experience`  
Baseline: `c2614767a862639b580f821170ce072abb47a888`

## Mục tiêu

Hoàn thiện trải nghiệm sản phẩm offline cho ứng dụng Android độc lập. Điều hướng bắt đầu từ tướng rồi đến skin; người dùng có thể tìm kiếm, lọc vai trò, lưu yêu thích, chọn một skin cho mỗi tướng, xem Skin Pack và quản lý lựa chọn. Chọn skin, gói tài nguyên có sẵn và áp dụng tài nguyên vào sandbox LunarMod là ba trạng thái riêng.

## Phạm vi sản phẩm

- Dashboard tiện ích và bốn điểm đến chính: Trang chủ, Tướng, Bộ sưu tập Skin Pack, Đã chọn; Settings mở từ thanh trên.
- Catalog mẫu gồm 6 tướng hư cấu, 6 vai trò, 24 skin và 2 Skin Pack. Search hỗ trợ không dấu; yêu thích và lựa chọn được lưu bền vững bằng Room.
- Skin Pack hiển thị thành phần và cập nhật danh sách lựa chọn cục bộ; thay thế lựa chọn hiện có cần xác nhận.
- Chín gói `.lmpkg` synthetic có artwork tự tạo, manifest, SHA-256, nguồn gốc và trường license. Asset Engine chỉ ghi vào vùng riêng của LunarMod; có kiểm tra, khôi phục và phản hồi recovery.
- Migration Room v1→v2 chỉ thêm bảng yêu thích và lựa chọn, giữ dữ liệu Phase 1. Catalog/thư viện Phase 1 vẫn truy cập qua Settings.
- Artwork là nhân vật MOBA hư cấu do dự án tạo; không chứa asset hay logo game bên thứ ba.

## Ngoài phạm vi

Không đọc/ghi dữ liệu game, không tích hợp game, không vượt quyền hoặc anti-cheat, không xây hạ tầng phát hành bên ngoài và không thêm quảng cáo. Phê duyệt của nhà phát hành, quyền phát hành thương mại và phê duyệt phân phối Play vẫn là yêu cầu mở.

## Cổng nghiệm thu

| Cổng | Kết quả | Bằng chứng tái lập |
|---|---|---|
| Catalog synthetic hợp lệ, tìm kiếm và lọc | PASS | `app/src/main/assets/phase2/heroes.json`; `evidence/phase-2/tests/TEST-com.lunarmod.app.HeroCatalogTest.xml` |
| Chọn, yêu thích, thay thế, undo và lưu bền vững | PASS | `evidence/phase-2/tests/TEST-com.lunarmod.app.SkinRepositoryTest.xml`; `evidence/phase-2/tests/app-instrumentation-api34.xml` |
| Migration không mất dữ liệu Phase 1 | PASS | `evidence/phase-2/tests/app-instrumentation-api34.xml` |
| Điều hướng và UI Compose trên emulator API 34 | PASS | `evidence/phase-2/tests/app-instrumentation-api34.xml`; ảnh trong `evidence/phase-2/` |
| Engine, restore và recovery trên JVM/emulator | PASS | `evidence/phase-2/tests/TEST-com.lunarmod.asset.AssetEngineTest.xml`; `evidence/phase-2/tests/storage-poc-instrumentation-api34.xml`; `evidence/phase-2/tests/android-storage-benchmark-api34.log` |
| Unit test, lint, debug/release build | PASS | `evidence/phase-2/tests/app-build-lint-unit.log`; `evidence/phase-2/tests/lint-results-debug.xml` |
| Kiểm tra tương thích API 26 | NOT RUN | Không có emulator/API 26 khả dụng trong môi trường này; chỉ Pixel 8 API 34 khả dụng |

Số liệu thực chạy và các giới hạn được ghi trong [FINAL_REPORT.md](FINAL_REPORT.md); danh mục file bằng chứng nằm trong [EVIDENCE_INDEX.md](EVIDENCE_INDEX.md).
