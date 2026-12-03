# Bằng chứng Phase 1

Chạy các lệnh từ thư mục gốc với JDK 21, SDK Platform 36, Build Tools 35.0.0 và emulator đã khởi động.

| Bằng chứng | Tệp và lệnh tái lập |
|---|---|
| Cấu hình dự án và đồ thị phụ thuộc | [dependencies.log](../../evidence/phase-1/dependencies.log), `gradlew :app:dependencies --configuration debugRuntimeClasspath`. |
| Lint, unit test và hai APK debug | [local-checks.log](../../evidence/phase-1/local-checks.log), `gradlew :app:lintDebug :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest`. |
| Báo cáo lint | [lint-results-debug.xml](../../evidence/phase-1/lint-results-debug.xml). |
| Unit test và regression JVM | [XML](../../evidence/phase-1/tests/), `gradlew -p experiments/asset-engine-poc test`. |
| Android và Compose UI | [XML ứng dụng](../../evidence/phase-1/tests/phase1-android.xml) và [log](../../evidence/phase-1/phase1-android.log), `gradlew :app:connectedDebugAndroidTest`. |
| Regression Android và JVM | [XML PoC Android](../../evidence/phase-1/tests/phase0-android.xml), [log Android](../../evidence/phase-1/phase0-android.log) và [log JVM](../../evidence/phase-1/phase0-jvm.log). |
| Sửa chữa review Phase 1 | [Log xác minh cuối](../../evidence/phase-1/review-repairs-checks.log), gồm build, lint, unit, engine JVM, 19 bài Android app/Compose và 3 bài Android Phase 0.1. XML kết quả và báo cáo lint trong cùng thư mục đã được cập nhật. |
| GitHub Actions sau sửa | [Run push](https://github.com/17thedevv/LunarMod/actions/runs/47062748123) và [run pull request](https://github.com/17thedevv/LunarMod/actions/runs/47062754772), cả hai PASS trên `13b333361a44cd456d9037c28341490931e04723`. |
| Luồng ngoại tuyến và tiến trình mới | [offline-restart.log](../../evidence/phase-1/offline-restart.log) và [ảnh màn hình](../../evidence/phase-1/screens/). Chạy `python -X utf8 tools/verify_phase1_offline.py` trên `emulator-5554` dành cho kiểm thử, với Thư viện trống. |
| Phiên bản, quyền và dấu xác minh APK | [apk.txt](../../evidence/phase-1/apk.txt), dùng `aapt dump badging`, `aapt dump permissions` và SHA-256 của APK debug. |
| Cấu hình GitHub Actions | [android.yml](../../.github/workflows/android.yml). Kết quả chạy từ xa **NOT RUN**. |

Các thử nghiệm Android dùng tài nguyên LunarMod trong sandbox ứng dụng trên Pixel 8 API 34. Bằng chứng Phase 0.1 giữ nguyên trong [chỉ mục Phase 0](../phase-0/EVIDENCE_INDEX.md).
