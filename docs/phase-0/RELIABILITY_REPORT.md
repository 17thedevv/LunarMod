# Báo cáo độ tin cậy và kiểm thử (P0-E)

Trạng thái cập nhật sau lần chạy cuối: xem `evidence/test-results/`. Lệnh JVM: `experiments/asset-engine-poc/gradlew.bat test --no-daemon`. Lệnh Android: `experiments/asset-engine-poc/gradlew.bat -p experiments/storage-poc connectedDebugAndroidTest --no-daemon`.

## Phạm vi và phương pháp

- Kotlin/JVM 21, Gradle Wrapper 8.14.3, Kotlin plugin 2.2.21, Gson 2.13.2. Tests dùng JUnit 5/Kotlin test.
- Android storage app là Kotlin, minSdk 23, target/compile SDK 36, AGP 8.13.2. Instrumentation chỉ dùng `filesDir` của chính package.
- Failure injection mô phỏng permission deny/revoke, thiếu dung lượng, replace/rollback fail và crash point trên project sandbox. Đây không phải kiểm thử Android OS permission revocation, filesystem đầy thật, pin-cut hay process-kill giữa syscall.
- Tài nguyên chỉ là text fixture tự tạo. Không có game target.

## T01–T20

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

## Kết quả thực đo

Lần chạy hoàn tất ngày 2026-12-03 theo giờ Bangkok; Gradle test XML có timestamp UTC 2026-12-02T17:07. JVM test: **23 passed, 0 failed** (20 engine cases + 2 fixture tests + 1 benchmark test). Android instrumentation: **1 passed, 0 failed** trên `Pixel_8_API_34` / API 34 (Android 14). PoC Activity cũng ghi `STORAGE_POC_PASS` trong logcat.

T01–T20 đều PASS trong lần chạy cuối. Các file XML và lệnh/log được lưu tại `evidence/test-results/` và `evidence/logs/`.

Benchmark chạy 20 vòng apply + restore với ZIP synthetic 899 byte, resource giải nén tổng 55 byte:

| Đo lường | Kết quả | Cách hiểu |
|---|---:|---|
| Apply median | 13 ms | Validation + stage + backup + replace + verify trên host Windows/JDK 21. |
| Apply p95 | 66 ms | Cùng workload nhỏ; 20 samples, p95 nearest-rank thấp resolution. |
| Restore median | 5 ms | Restore từ backup trên host sandbox. |
| Restore p95 | 9 ms | 20 samples. |
| Backup footprint | 746 bytes | Files + restore metadata cuối operation; input payload 55 bytes. |
| Peak memory | NOT MEASURED | Cần profiler; không suy ra heap snapshot. |

Đây là phép đo smoke-test để bảo đảm workload chạy, không phải benchmark representative cho package lớn/Android phone. Validation duration tách riêng chưa đo.

## Giới hạn còn lại

- Không đo peak memory bằng profiler; coarse timing không đủ để suy ra peak RSS.
- Không test disk đầy thật, OS permission dialog revoke, process kill/power loss vật lý, OEM SAF provider, Android API 23/29/30/33/36, removable SD, file corruption hardware hoặc recovery qua reboot emulator.
- Engine dùng allow-list SPDX hẹp cho PoC, không xác thực SPDX registry đầy đủ, không xác minh authorization record hay signature, không có cryptographic package authenticity.
- Race safety chỉ process-local; chưa có cross-process lock. Atomic rename guarantee tùy filesystem/provider; fallback `REPLACE_EXISTING` không bảo đảm atomic.
- Android instrumentation chỉ chứng minh app-owned private storage trên emulator đã test.
- Android Studio SDK manager/AGP phát cảnh báo mismatch SDK XML schema 3/4; build và instrumentation thành công, nhưng toolchain warning cần được loại bỏ khi đồng bộ command-line tools.
