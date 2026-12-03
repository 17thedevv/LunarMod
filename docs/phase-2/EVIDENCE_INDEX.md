# Phase 2 — chỉ mục bằng chứng

Ngày: 03/12/2026. Bằng chứng được tạo từ build source chính trên Pixel 8 API 34, trừ khi ghi chú khác. Ảnh PNG là screencap emulator, không phải mockup.

## Ảnh giao diện

| File | Nội dung / kích thước |
|---|---|
| `evidence/phase-2/home-393.png` | Home dashboard, 393dp |
| `evidence/phase-2/heroes-393.png` | Catalog tướng, 4 cột, 393dp |
| `evidence/phase-2/heroes-320.png` | Catalog tướng, 3 cột, 320dp |
| `evidence/phase-2/hero-skins-393.png` | Skin của tướng, 2 cột, 393dp |
| `evidence/phase-2/skin-detail-393.png` | Chi tiết; trạng thái đã chọn riêng với áp dụng |
| `evidence/phase-2/skin-packs-393.png` | Danh sách Skin Pack |
| `evidence/phase-2/skin-pack-detail-393.png` | Thành phần pack và chọn cả pack |
| `evidence/phase-2/selected-393.png` | Quản lý lựa chọn; hiển thị chưa áp dụng |
| `evidence/phase-2/home-font-130-393.png` | Home tại font scale 1.3x |

Kích thước logic 393dp được tạo bằng 1032 px ở 420 dpi; 320dp bằng 840 px ở cùng mật độ. Kích thước và font scale emulator đã được reset sau chụp.

Ảnh gốc năm màn hình checkpoint trước triển khai vẫn nằm trong `evidence/phase-2/design-checkpoint/`; xem ghi chú lịch sử ở `docs/phase-2/DESIGN_CHECKPOINT.md`.

## Automated tests

- `evidence/phase-2/tests/TEST-com.lunarmod.app.CatalogTest.xml` — catalog Phase 1.
- `evidence/phase-2/tests/TEST-com.lunarmod.app.HeroCatalogTest.xml` — catalog synthetic Phase 2.
- `evidence/phase-2/tests/TEST-com.lunarmod.app.LunarViewModelTest.xml` — ViewModel/state/recovery.
- `evidence/phase-2/tests/TEST-com.lunarmod.app.SkinRepositoryTest.xml` — yêu thích, chọn, undo, pack.
- `evidence/phase-2/tests/app-instrumentation-api34.xml` — 27 app/navigation/Room/migration/Compose/asset tests.
- `evidence/phase-2/tests/TEST-com.lunarmod.asset.AssetEngineTest.xml` và `FixturePackageTest.xml` — JVM engine và package fixture.
- `evidence/phase-2/tests/TEST-com.lunarmod.asset.AssetEngineBenchmarkTest.xml` — JVM benchmark regression.
- `evidence/phase-2/tests/storage-poc-instrumentation-api34.xml` — 3 instrumentation tests, bao gồm 10/50/100 MiB.
- `evidence/phase-2/tests/android-storage-benchmark-api34.log` — thời gian, PSS, storage và backup bytes thực đo trên emulator.
- `evidence/phase-2/tests/verification-summary.txt` — tổng số test và lệnh chạy.

## Build và lint

- `evidence/phase-2/tests/app-build-lint-unit.log` — `testDebugUnitTest`, `lintDebug`, `assembleDebug`, `assembleRelease`.
- `evidence/phase-2/tests/lint-results-debug.xml` và `.txt` — 0 lỗi, 27 cảnh báo.
- `app/build/outputs/apk/debug/app-debug.apk` và `app/build/outputs/apk/release/app-release-unsigned.apk` là artifact build cục bộ (không commit APK).

## Provenance asset

- `app/src/main/assets/phase2/portrait-provenance.json`
- `app/src/main/assets/phase2/skin-variants-provenance.json`
- `app/src/main/assets/phase2/heroes.json`
- `tools/GeneratePhase2Packages.ps1` — quy trình tạo gói từ artwork project-owned.
