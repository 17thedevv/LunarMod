# Báo cáo độ tin cậy và kiểm thử (P0-E)

Trạng thái cập nhật sau Phase 0.1: xem `evidence/test-results/`. Lệnh JVM: `experiments/asset-engine-poc/gradlew.bat test --no-daemon`. Lệnh Android: `experiments/asset-engine-poc/gradlew.bat -p experiments/storage-poc connectedDebugAndroidTest --no-daemon`.

## Phạm vi và phương pháp

- Kotlin/JVM 21, Gradle Wrapper 8.14.3, Kotlin plugin 2.2.21, Gson 2.13.2. Tests dùng JUnit 5/Kotlin test.
- Android storage app là Kotlin, minSdk 26, target/compile SDK 36, AGP 8.13.2. Android source set biên dịch trực tiếp cùng `AssetEngine.kt` với JVM PoC; instrumentation chỉ dùng `filesDir` của chính package.
- Failure injection mô phỏng permission deny/revoke, thiếu dung lượng, replace/rollback fail và crash point trên project sandbox. Đây không phải kiểm thử Android OS permission revocation, filesystem đầy thật, pin-cut hay process-kill giữa syscall.
- Tài nguyên chỉ là text fixture tự tạo. Không có game target.

## T01–T21

| ID | Trường hợp | Bằng chứng / tiêu chí |
|---|---|---|
| T01 | Package hợp lệ | `AssetEngineTest.T01`; trạng thái COMPLETED và read-back. |
| T02 | Manifest sai | `AssetEngineTest.T02`; INVALID_MANIFEST. |
| T03 | Schema không hỗ trợ | `AssetEngineTest.T03`; UNSUPPORTED_SCHEMA. |
| T04 | Checksum sai | `AssetEngineTest.T04`; INTEGRITY_FAILURE. |
| T05 | Target version mismatch | `AssetEngineTest.T05`; INCOMPATIBLE_TARGET. |
| T06 | Resource thiếu | `AssetEngineTest.T06`; MISSING_RESOURCE. |
| T07 | Thiếu dung lượng | `AssetEngineTest.T07`; fault injection; không làm đầy host disk. |
| T08 | Permission denied | `AssetEngineTest.T08`; fault injection; không đổi ACL hệ thống. |
| T09 | Permission revoked | `AssetEngineTest.T09`; fault sau backup trước apply; target giữ nguyên. |
| T10 | Operation gián đoạn | `AssetEngineTest.T10`; journal retained, recover rollback. |
| T11 | Replace thất bại | `AssetEngineTest.T11`; structured error và rollback. |
| T12 | Rollback thành công | `AssetEngineTest.T12`; mọi original resource được khôi phục. |
| T13 | Rollback thất bại | `AssetEngineTest.T13`; recovery journal/backup được giữ lại. |
| T14 | Operation lặp lại | `AssetEngineTest.T14`; hai lần apply và explicit restore. |
| T15 | Concurrent conflict | `AssetEngineTest.T15`; lock target trả OPERATION_CONFLICT. |
| T16 | ZIP lỗi | `AssetEngineTest.T16`; INVALID_MANIFEST. |
| T17 | Path traversal | `AssetEngineTest.T17`; UNSAFE_ARCHIVE. |
| T18 | Expanded bytes vượt mức | `AssetEngineTest.T18`; SIZE_LIMIT_EXCEEDED qua giới hạn test 8 byte. |
| T19 | Dependency lỗi | `AssetEngineTest.T19`; DEPENDENCY_FAILURE. |
| T20 | Recovery sau restart | `AssetEngineTest.T20`; engine instance mới đọc journal synthetic và khôi phục. Đây là process-restart simulation. |
| T21 | Partial rollback giữ backup cho lần retry | `AssetEngineTest.T21`; rollback dừng sau resource đầu tiên, backup gốc còn nguyên; engine mới recovery và khôi phục đủ các tệp. |

## Kết quả thực đo

Lần chạy hoàn tất ngày 2026-12-03 theo giờ Bangkok. JVM test: **24 passed, 0 failed** (21 engine cases + 2 fixture tests + 1 benchmark test). Android instrumentation: **3 passed, 0 failed** trên `Pixel_8_API_34(AVD)` / API 34 (Android 14): storage smoke test, shared engine apply/verify/restore/recovery, và benchmark 10/50/100 MiB. XML và logcat đã lưu trong `evidence/test-results/` và `evidence/logs/`.

T01–T21 đều PASS trong lần chạy cuối. T21 tái hiện rollback một phần thất bại rồi thử lại recovery bằng engine instance mới; backup đã dùng cho bước đầu vẫn còn và cả hai tài nguyên gốc được khôi phục.

Benchmark chạy 20 vòng apply + restore với ZIP synthetic 899 byte, resource giải nén tổng 55 byte:

| Đo lường | Kết quả | Cách hiểu |
|---|---:|---|
| Apply median | 12 ms | Validation + stage + backup + replace + verify trên host Windows/JDK 21. |
| Apply p95 | 59 ms | Cùng workload nhỏ; 20 samples, p95 nearest-rank thấp resolution. |
| Restore median | 6 ms | Restore từ backup trên host sandbox. |
| Restore p95 | 15 ms | 20 samples. |
| Backup footprint | 746 bytes | Files + restore metadata cuối operation; input payload 55 bytes. |
| Peak memory | NOT MEASURED | Cần profiler; không suy ra heap snapshot. |

Đây là phép đo smoke-test để bảo đảm workload chạy, không đại diện package lớn.

### Android synthetic packages

Benchmark chạy trên emulator Pixel 8 API 34, Android 14, với tài nguyên pseudo-random không nén tốt. Gói 100 MiB chia thành hai resource 50 MiB vì engine giới hạn mỗi resource ở 64 MiB. Engine verify hash, apply, restore, và kiểm tra kích thước/nội dung đầu của bản gốc. PSS được lấy mẫu mỗi 20 ms; `extraStoragePeakBytes` ước lượng bằng `StatFs` từ dung lượng trống nhỏ nhất trong lúc apply. Đây là số đo emulator, không phải điện thoại vật lý.

| Expanded package | ZIP bytes | Apply ms | Restore ms | Sampled PSS peak KB | PSS delta KB | Extra storage peak bytes | Retained backup bytes |
|---:|---:|---:|---:|---:|---:|---:|---:|
| 10 MiB | 10,489,638 | 293 | 164 | 33,823 | 4,090 | 21,004,288 | 10,486,294 |
| 50 MiB | 52,445,472 | 1,060 | 2,698 | 34,902 | 523 | 104,894,464 | 52,429,334 |
| 100 MiB | 104,890,466 | 4,082 | 262 | 32,691 | 1,152 | 209,764,352 | 104,858,281 |

Các thời gian chỉ có một lượt cho mỗi kích cỡ; tải emulator, cache, I/O và lịch lấy mẫu ảnh hưởng kết quả. PSS sample không bắt được mọi đỉnh ngắn. Không dùng số này làm ngưỡng sản phẩm hay dự báo thiết bị thật.

## Giới hạn còn lại

- Không đo peak memory bằng profiler; coarse timing không đủ để suy ra peak RSS.
- Chưa test Android process kill thật/relaunch giữa transaction hoặc power-loss; T20/T21 recovery JVM dùng engine instance mới, còn Android recovery test chỉ tạo instance mới trong cùng instrumentation process.
- Không test disk đầy thật, OS permission dialog revoke, OEM SAF provider, Android API 23–25/29/30/33/36, removable SD, file corruption hardware hoặc recovery qua reboot emulator. Hiện PoC đặt minSdk 26 do dùng `java.nio.file`; API 23–25 chưa được hỗ trợ/chứng minh.
- Engine dùng allow-list SPDX hẹp cho PoC, không xác thực SPDX registry đầy đủ, không xác minh authorization record hay signature, không có cryptographic package authenticity.
- Race safety chỉ process-local; chưa có cross-process lock. Atomic rename guarantee tùy filesystem/provider; fallback `REPLACE_EXISTING` không bảo đảm atomic.
- Android instrumentation chỉ chứng minh app-owned private storage trên emulator đã test.
- Android Studio SDK manager/AGP phát cảnh báo mismatch SDK XML schema 3/4; build và instrumentation thành công, nhưng toolchain warning cần được loại bỏ khi đồng bộ command-line tools.
