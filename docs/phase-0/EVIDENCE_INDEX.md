# Chỉ mục bằng chứng Phase 0

Ngày kết quả: 2026-12-03 Asia/Bangkok. Tất cả package fixtures là nội dung synthetic do dự án tự tạo.

## Môi trường

- Environment/version checks: `docs/phase-0/SPEC.md` (Git 2.45.2, JDK 21.0.11, ADB 37.0.1-15733141, emulator 37.2.12.0, Pixel 8 API34).
- SDK/build tools installed for experiment: Android platform 36, platform 37 existed initially, Build Tools 35.0.0 and 36.0.0.
- Build: Gradle Wrapper 8.14.3, Kotlin Gradle plugin 2.2.21, Android Gradle Plugin 8.13.2.

## Thí nghiệm / test results

| Evidence | Mô tả |
|---|---|
| `evidence/logs/asset-engine-tests.log` | Lệnh và kết quả lần chạy cuối `gradlew test --no-daemon`, BUILD SUCCESSFUL. |
| `evidence/test-results/TEST-com.lunarmod.asset.AssetEngineTest.xml` | 20 test cases T01–T20, 0 failures. |
| `evidence/test-results/TEST-com.lunarmod.asset.FixturePackageTest.xml` | 2 test cases cho valid/invalid fixtures, 0 failures. |
| `evidence/test-results/TEST-com.lunarmod.asset.AssetEngineBenchmarkTest.xml` | 20 vòng workload apply/restore benchmark, 0 failures. |
| `evidence/benchmarks/asset-engine-benchmark.csv` | Package size, expanded bytes, median/p95 apply/restore, backup footprint; peak memory NOT MEASURED. |
| `evidence/logs/android-instrumentation.log` | Gradle connected test trên Pixel_8_API_34 API34, 1 test passed. |
| `evidence/test-results/android-storage-poc.xml` | Android instrumentation JUnit XML, 1 test, 0 failures. |
| `evidence/logs/android-storage-poc.log` | Logcat `STORAGE_POC_PASS`; private sandbox mkdir/read/replace/verify. |
| `evidence/logs/android-storage-poc-permissions.txt` | `aapt dump permissions`; package declares no Android storage permissions. |

## Fixtures

- Valid: `fixtures/valid/synthetic-valid.lmpkg`.
- Invalid: `fixtures/invalid/*.lmpkg` (manifest, schema, checksum, dependency, missing entry, path traversal).
- Regenerate: `python tools/build_fixtures.py`.

## Research sources

URLs and access dates are embedded in each report: competitor [audit](COMPETITOR_TECHNICAL_AUDIT.md), Android [compatibility](ANDROID_COMPATIBILITY_REPORT.md), asset [research](ASSET_RESEARCH.md), and [distribution feasibility](DISTRIBUTION_FEASIBILITY.md).

## Scope boundary

Evidence supports only generic synthetic package processing and app-owned private file storage on the test environment. There is no evidence of Liên Quân Mobile game compatibility, authorized file access, publisher permission, Play approval, ad eligibility, or commercial rights.
