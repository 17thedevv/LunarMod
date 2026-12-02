# Báo cáo kết luận tính khả thi Phase 0

Ngày: 2026-12-03 (Asia/Bangkok). Workspace: `D:\Games\LunarMod`.

## 1. Tóm tắt điều hành

**Kết luận: CONDITIONAL GO.** PoC chứng minh khả năng Kotlin/JVM xử lý package synthetic trong thư mục sandbox do dự án kiểm soát: schema/compatibility/hash/dependency validation, stage, backup, replacement, post-verify, restore, rollback và recovery. 23 JVM tests và 1 Android instrumentation test chạy thành công. Android PoC chỉ đọc/ghi `filesDir` của chính ứng dụng trên Pixel 8 API 34.

Đây **không** chứng minh tương thích hoặc quyền truy cập với Arena of Valor/Liên Quân Mobile. Quyền game/publisher/asset chưa có; điều khoản công khai được tra cứu cấm mod/add-on không được phép. Phân phối thương mại, Play approval, quyền phân phối asset, và ad network eligibility vẫn BLOCKED/UNVERIFIED. Chưa bắt đầu Phase 1 và không push.

## 2. Findings chính

- Scoped storage, SAF, ContentResolver, MediaStore và app-specific storage tạo đường lưu trữ phù hợp cho dữ liệu riêng ứng dụng/user-selected files. Quyền hệ điều hành không cấp hợp đồng/bản quyền để sửa app khác.
- Android 11+ không cho `MANAGE_EXTERNAL_STORAGE` mở private app data của app khác; Google Play giới hạn All Files Access và review declaration.
- Shizuku là bridge để dùng một phần API với backend ADB/root; quyền có giới hạn và khác theo Android. Đây không phải publisher authorization hay policy exception.
- EULA Arena of Valor công khai mô tả hạn chế về mods, third-party add-ons, nội dung, derivative works. Phiên bản điều khoản chính xác cho thị trường Việt Nam và giấy phép publisher vẫn cần xác minh trực tiếp.
- Đối thủ có public store listings với các claim customization/ads; kiến trúc, permission manifest, ad SDK, framework, và nhiều size/update data không xác minh được nếu không có APK được phép. Review chỉ là anecdote.

## 3. Verified technical capabilities

- Kotlin asset engine thuần JVM chạy trên JDK 21.
- ZIP package synthetic được parse, giới hạn byte/entry, path-validate và hash-verify.
- Target mismatch, invalid manifest/schema, resource/type/dependency/checksum mismatch và traversal bị reject trước khi apply.
- Apply tạo backup + journal, transactional replacement, verifies installed bytes, retains backup để restore; failed replacement rollback; failed rollback giữ recovery data; engine instance mới recover journal.
- Process-local lock từ chối hai operation cùng target.
- Android app tự tạo/đọc/replace file dưới UID/app-private sandbox mà không khai báo storage permission.

## 4. Giả thuyết chưa kiểm chứng

- Không biết target app/game có integration point được publisher cho phép hay không.
- Không biết file formats/resource dependencies hoặc compatibility của game; không nghiên cứu proprietary formats.
- Không xác nhận chất lượng/tái hiện các lỗi competitor từ review.
- Chưa chứng minh hiệu năng với package lớn, Android phone thật hay thiết bị OEM.
- Chưa xác nhận listing được Google Play/ad network chấp thuận.

## 5. So sánh đối thủ

| Đối tượng | Quan sát công khai | Hạn chế dữ liệu |
|---|---|---|
| Skin Tools LQ | Tên trong project brief. | Chưa xác định listing/package duy nhất; phần kỹ thuật UNVERIFIED. |
| Nox Skins Tool LQ | Google Play `com.nox.aov.std`, Nindle Studio, có ads, mô tả skin/lag feature; tồn tại review về fix/crash/visual issue. | Chưa xác minh manifest, framework, ad SDK, cỡ chính xác. |
| Nox Skin Tool PRO | Nindle Studio; ads/content skin trên listing; AppBrain secondary reports 90.9 MB, Android 7+. | Số liệu secondary, APK nội bộ chưa phân tích. |
| DN Turbo | AppBrain reports current listing 18.5/21.44 MB; older variant removed 2023. | Nhiều package/name variants; nguồn thứ cấp; chưa xác minh manifest. |
| Z MOD SKIN | Play package `com.zmodskin.app`, 100K+, ads, 2026 update; listing mentions ADB WiFi fix. | Chưa xác minh implementation, permissions, ad SDK. |
| AoVSkins | Public GitHub source; README mô tả Shizuku, ZIP import, backup/restore; repo hiển thị Apache-2.0. | Không xác lập quyền game/assets hay compatibility; không dùng code/assets. |

Chi tiết, mức evidence và URL tại [COMPETITOR_TECHNICAL_AUDIT.md](COMPETITOR_TECHNICAL_AUDIT.md).

## 6. Ma trận tương thích Android

| Android/API | Kết luận lưu trữ nổi bật |
|---|---|
| 19–22 | App-specific external không cần quyền; SAF tồn tại. Legacy only. |
| 23–28 | Runtime permission từ API23; shared storage permission-dependent; SAF. |
| 29 | Scoped storage bắt đầu. |
| 30–32 | Scoped storage enforced cho target 30+; MANAGE_EXTERNAL_STORAGE limited; không mở app-private data. |
| 33–35 | Media permissions split; SAF/Photo Picker; permission hibernation/revoke cần handle. |
| 36 | Stable Android16 theo Android docs; Play yêu cầu API36+ với app mới/cập nhật từ 31-08-2026. |
| API37 | SDK platform có trong máy; không dùng làm stable target evidence. |

Thí nghiệm chạy trên emulator API34; chưa kiểm thử matrix thiết bị thật. Full analysis và citations trong [ANDROID_COMPATIBILITY_REPORT.md](ANDROID_COMPATIBILITY_REPORT.md).

## 7. Asset package

Đặc tả package v1 định nghĩa ZIP, manifest JSON bắt buộc, resource sizes/SHA-256, dependencies, provenance/authorization, license, limits và reject behavior. Fixture valid/invalid tự tạo; mọi resource chỉ là text synthetic. V1 không xác thực publisher signature; cần signed canonical manifest/key management trước distribution. Xem [ASSET_PACKAGE_SPEC.md](ASSET_PACKAGE_SPEC.md) và [ASSET_RESEARCH.md](ASSET_RESEARCH.md).

## 8. Thí nghiệm và kiểm thử

- JVM: **23 passed, 0 failed**: T01–T20, fixture tests và benchmark workload.
- Android: **1 passed, 0 failed** trên `Pixel_8_API_34` / Android 14, chỉ own `filesDir`.
- Activity log xác nhận create/read/replace/verify; manifest không khai báo storage permission.
- Không có test game thật, OEM handset, physical device, SAF dialog, full-disk thật, OS-level revocation, pin-cut hay actual process kill.

## 9. Đo hiệu năng

20 apply/restore loops với ZIP 899 bytes, 55 bytes expanded synthetic resources: apply median 13 ms, p95 66 ms; restore median 5 ms, p95 9 ms; backup footprint 746 bytes; peak memory NOT MEASURED. Đây là host smoke workload rất nhỏ, không đại diện game/device/production.

## 10. Hạn chế

- Android permission deny/revocation/insufficient-space tests trên JVM dùng fault injection, không phải OS test.
- Process-local lock, filesystem/provider atomic move differences, and OEM behavior chưa được đánh giá.
- Package content hash không xác thực author; engine chưa kiểm chứng quyền trong `authorizationRef`; SPDX allow-list hẹp.
- Android PoC dùng native Activity tối giản, không phải production Jetpack Compose UI.
- SDK XML schema mismatch warning xuất hiện khi build nhưng test hoàn tất.

## 11. Risk register

R01 publisher permission và R02 asset redistribution rights là Critical; R03 Play policy/IP, R04 Android private data access, R06 transaction failure và R15 nhầm synthetic evidence với game compatibility là High. Ma trận mitigations trong [RISK_REGISTER.md](RISK_REGISTER.md).

## 12. Distribution feasibility

Generic engine kỹ thuật khả thi trong sandbox. Authorized game integration chưa thiết lập; public EULA gây rủi ro. Google Play policy cấm unauthorized interference/IP infringement; `MANAGE_EXTERNAL_STORAGE` không phải workaround. Ad eligibility chưa xác minh. R2 có thể serve authorized static content nhưng không giải quyết rights/signature/authentication. Vietnam personal data law đã hiệu lực từ 2026; cần privacy/legal review trước analytics/ads. Xem [DISTRIBUTION_FEASIBILITY.md](DISTRIBUTION_FEASIBILITY.md).

## 13. Outstanding blockers

1. Written publisher authorization cho tích hợp và sửa nội dung trong phạm vi use case.
2. Written asset redistribution/derivative/commercial license, territorial coverage and takedown rights.
3. Territory-specific Vietnam game terms and legal review.
4. Pre-review Google Play policy assessment/permission declarations; no guarantee of approval.
5. Ad-network acceptance and privacy/legal design if monetized.
6. Device/OEM test matrix and API 23/29/30/33/36 validation.

## 14. Kiến trúc sản xuất đề xuất (chỉ nếu được cấp quyền)

Giữ stack đã chốt: Kotlin, Compose/Material 3, Coroutines/StateFlow, MVVM/Repository. Asset engine là Kotlin module thuần có API operation-state/events; package vào internal app storage; manifest signature + SHA-256 validation trước apply; journal/backup/restore; R2 chỉ phân phối asset được cấp phép dưới dạng data (không executable); no embedded long-lived secrets. Gắn target adapter riêng chỉ sau khi owner cung cấp documented supported integration interface. Firebase/ads chỉ sau privacy, Play và vendor review. MVP vẫn không cần VPS/database/auth/dashboard/microservices.

## 15. Phạm vi Phase 1 được khuyến nghị

Chỉ bắt đầu planning Phase 1 sau khi blockers 1–3 được giải quyết bằng tài liệu và có một integration path được chủ game phê duyệt. Nếu chưa có, giới hạn bước tiếp theo ở generic authorized-content manager/previewer không truy cập game. Phạm vi này là khuyến nghị; Phase 1 chưa bắt đầu.

## Acceptance gate audit

| Gate | Status | Evidence / reason |
|---|---|---|
| G01 Competitor technical research | PASS | Audit completed; unavailable APK internals explicitly marked UNVERIFIED/BLOCKED in [competitor report](COMPETITOR_TECHNICAL_AUDIT.md). |
| G02 Android compatibility/permission boundaries | PASS | [Android report](ANDROID_COMPATIBILITY_REPORT.md) and Android API34 instrumented own-sandbox test. |
| G03 Asset provenance/required authorization identified | PASS | Required provenance/license schema and publisher authorization blockers identified in [asset spec](ASSET_PACKAGE_SPEC.md) and [risk register](RISK_REGISTER.md); rights are not claimed as acquired. |
| G04 Asset package specification | PASS | Versioned v1 schema, validation and rejection rules in [package spec](ASSET_PACKAGE_SPEC.md). |
| G05 Asset Engine PoC in authorized sandbox | PASS | Synthetic project-owned target, T01 valid apply and T11/T12 rollback evidence. |
| G06 Integrity and compatibility tests | PASS | T01–T06, T16–T19 plus fixtures; 23 JVM tests passed. |
| G07 Backup, restore, rollback and recovery | PASS | T10–T14 and T20, all passed; backup checksums retained. |
| G08 Android execution evidence | PASS | Pixel 8 API34 instrumentation and Activity log in `evidence/logs/`. |
| G09 Distribution and monetization assessed | PASS | Policy assessment is complete in [distribution report](DISTRIBUTION_FEASIBILITY.md); publisher/asset authorization, Play decision, and ad network eligibility remain unresolved prerequisites. |
| G10 Final feasibility report | PASS | This report with conditional decision and explicit blockers. |

## 16. Evidence references

- `evidence/logs/asset-engine-tests.log`, `evidence/test-results/TEST-com.lunarmod.asset*.xml`.
- `evidence/logs/android-instrumentation.log`, `evidence/test-results/android-storage-poc.xml`.
- `evidence/logs/android-storage-poc.log`, `evidence/logs/android-storage-poc-permissions.txt`.
- `evidence/benchmarks/asset-engine-benchmark.csv`.
- Source URLs/access dates in each research report; full index: [EVIDENCE_INDEX.md](EVIDENCE_INDEX.md).

## 17. Final decision

**CONDITIONAL GO** cho generic authorized-content sandbox technology và research continuation. Điều kiện thương mại/game integration, publisher authorization, asset rights, Play acceptance, ad eligibility và Vietnam privacy compliance chưa được thiết lập. Không tuyên bố sản phẩm thương mại khả thi, không tuyên bố tương thích Liên Quân Mobile, và không bắt đầu Phase 1 tự động.
