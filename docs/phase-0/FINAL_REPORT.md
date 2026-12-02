# Báo cáo kết luận tính khả thi Phase 0

Ngày: 2026-12-03 (Asia/Bangkok). Workspace: `D:\Games\LunarMod`.

## 1. Tóm tắt điều hành

**Kết luận: CONDITIONAL GO cho generic sandbox research.** Sau Phase 0.1, có 24 JVM tests và 3 Android instrumentation tests PASS. Cùng một Asset Engine source chạy trên Android API 34 emulator, trong app-private `filesDir`; benchmark synthetic 10/50/100 MiB hoàn tất trên emulator.

Đây **không** chứng minh tương thích hoặc quyền truy cập với Arena of Valor/Liên Quân Mobile. Garena Việt Nam công khai nêu mod skin/mod giao diện thuộc phần mềm thứ ba can thiệp game và yêu cầu client chỉ từ kênh chính thức/được ủy quyền; dự án không có văn bản cấp quyền hoặc integration path được phê duyệt. Phân phối game/asset bị BLOCKED; Play approval, ad eligibility và quyền thương mại chưa xác minh. Chưa bắt đầu Phase 1.

## 2. Findings chính

- Scoped storage, SAF, ContentResolver, MediaStore và app-specific storage tạo đường lưu trữ phù hợp cho dữ liệu riêng ứng dụng/user-selected files. Quyền hệ điều hành không cấp hợp đồng/bản quyền để sửa app khác.
- Android 11+ không cho `MANAGE_EXTERNAL_STORAGE` mở private app data của app khác; Google Play giới hạn All Files Access và review declaration.
- Shizuku là bridge để dùng một phần API với backend ADB/root; quyền có giới hạn và khác theo Android. Đây không phải publisher authorization hay policy exception.
- Nguồn Garena Việt Nam hiện hành được kiểm tra 2026-12-03 ghi rõ mod skin/mod giao diện thuộc nhóm can thiệp game; thông báo 18-08-2026 yêu cầu kênh chính thức/ủy quyền rõ ràng và cảnh báo client/plugin/chỉnh sửa chưa được phép. Không có giấy phép ngoại lệ cho LunarMod trong hồ sơ.
- Đối thủ có public store listings với các claim customization/ads; kiến trúc, permission manifest, ad SDK, framework, và nhiều size/update data không xác minh được nếu không có APK được phép. Review chỉ là anecdote.

## 3. Verified technical capabilities

- Kotlin asset engine thuần JVM chạy trên JDK 21.
- ZIP package synthetic được parse, giới hạn byte/entry, path-validate và hash-verify.
- Target mismatch, invalid manifest/schema, resource/type/dependency/checksum mismatch và traversal bị reject trước khi apply.
- Apply tạo backup + journal, transactional replacement, verifies installed bytes, retains backup để restore; rollback giờ copy qua temp và giữ backup; failed partial rollback được T21 xác nhận có thể recovery retry.
- Process-local lock từ chối hai operation cùng target.
- Android app chạy chính Asset Engine trên app-private sandbox API34 mà không khai báo storage permission.

## 4. Giả thuyết chưa kiểm chứng

- Không biết target app/game có integration point được publisher cho phép hay không.
- Không biết file formats/resource dependencies hoặc compatibility của game; không nghiên cứu proprietary formats.
- Không xác nhận chất lượng/tái hiện các lỗi competitor từ review.
- Đã đo package synthetic 10/50/100 MiB trên emulator; hiệu năng Android phone thật/OEM chưa được đo.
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

Thí nghiệm chạy trên emulator API34; chưa kiểm thử matrix thiết bị thật. Android PoC minSdk 26; API23–25 chưa xác minh do engine dùng `java.nio.file`. Full analysis trong [ANDROID_COMPATIBILITY_REPORT.md](ANDROID_COMPATIBILITY_REPORT.md).

## 7. Asset package

Đặc tả package v1 định nghĩa ZIP, manifest JSON bắt buộc, resource sizes/SHA-256, dependencies, provenance/authorization, license, limits và reject behavior. Fixture valid/invalid tự tạo; mọi resource chỉ là text synthetic. V1 không xác thực publisher signature; cần signed canonical manifest/key management trước distribution. Xem [ASSET_PACKAGE_SPEC.md](ASSET_PACKAGE_SPEC.md) và [ASSET_RESEARCH.md](ASSET_RESEARCH.md).

## 8. Thí nghiệm và kiểm thử

- JVM: **24 passed, 0 failed**: T01–T21, 2 fixture tests và 1 benchmark workload.
- Android: **3 passed, 0 failed** trên `Pixel_8_API_34(AVD)` / Android 14: storage smoke, shared Asset Engine apply/verify/restore/recovery và benchmark package lớn; chỉ own `filesDir`.
- Activity log xác nhận create/read/replace/verify; manifest không khai báo storage permission.
- Không có test game thật, OEM handset/physical device, SAF dialog, full-disk thật, OS-level revocation, pin-cut hay actual process kill/relaunch.

## 9. Đo hiệu năng

20 host apply/restore loops với ZIP 899 bytes, 55 bytes expanded synthetic resources: apply median 12 ms, p95 59 ms; restore median 6 ms, p95 15 ms; backup footprint 746 bytes; peak memory NOT MEASURED. Android benchmark 10/50/100 MiB, PSS và storage measurements chạy trên emulator một lượt mỗi cỡ; xem [Phase 0.1 review](PHASE_0_1_REVIEW.md) và [reliability report](RELIABILITY_REPORT.md). Emulator numbers không phải ước tính cho điện thoại thật hoặc production.

## 10. Hạn chế

- Android permission deny/revocation/insufficient-space tests trên JVM dùng fault injection, không phải OS test.
- Android process-kill recovery chưa được kiểm thử thực tế; journal durability khi mất điện và atomicity khi fallback move chưa được chứng minh.
- Device/OEM/API matrix chưa kiểm thử; benchmark 10/50/100 chỉ trên emulator.
- Package content hash không xác thực author; engine chưa kiểm chứng quyền trong `authorizationRef`; SPDX allow-list hẹp.
- Android PoC dùng native Activity tối giản, không phải production Jetpack Compose UI.
- SDK XML schema mismatch warning xuất hiện khi build nhưng test hoàn tất.

## 11. Risk register

R01 publisher permission, R02 asset redistribution rights và R16 rủi ro tài khoản từ mod/client chưa được cho phép là Critical; R03 Play policy/IP, R04 Android private data access, R06 durability và R15 synthetic evidence bị hiểu nhầm là game compatibility là High. Ma trận mitigations trong [RISK_REGISTER.md](RISK_REGISTER.md).

## 12. Distribution feasibility

Generic engine kỹ thuật khả thi trong sandbox. Authorized game integration chưa thiết lập; nguồn chính thức Garena Việt Nam đưa ra điều kiện rõ ràng với mod skin/client/plugin chưa được cho phép, vì vậy P0.1-D **BLOCKED**. `MANAGE_EXTERNAL_STORAGE` không phải workaround. Ad eligibility chưa xác minh. R2 chỉ phù hợp nội dung đã được cấp phép và chưa giải quyết signature/authentication. Vietnam personal data review vẫn cần trước analytics/ads. Xem [DISTRIBUTION_FEASIBILITY.md](DISTRIBUTION_FEASIBILITY.md).

## 13. Outstanding blockers

1. Written publisher authorization cho tích hợp và sửa nội dung trong phạm vi use case.
2. Written asset redistribution/derivative/commercial license, territorial coverage and takedown rights.
3. Territory-specific Vietnam game terms and legal review.
4. Pre-review Google Play policy assessment/permission declarations; no guarantee of approval.
5. Ad-network acceptance and privacy/legal design if monetized.
6. Physical-device/OEM benchmark and API 23–25/29/30/33/36 validation.
7. Actual Android process kill/relaunch and journal durability tests.

## 14. Kiến trúc sản xuất đề xuất (chỉ nếu được cấp quyền)

Giữ stack đã chốt: Kotlin, Compose/Material 3, Coroutines/StateFlow, MVVM/Repository. Asset engine là Kotlin module thuần có API operation-state/events; package vào internal app storage; manifest signature + SHA-256 validation trước apply; journal/backup/restore; R2 chỉ phân phối asset được cấp phép dưới dạng data (không executable); no embedded long-lived secrets. Gắn target adapter riêng chỉ sau khi owner cung cấp documented supported integration interface. Firebase/ads chỉ sau privacy, Play và vendor review. MVP vẫn không cần VPS/database/auth/dashboard/microservices.

## 15. Phạm vi Phase 1 được khuyến nghị

Chỉ bắt đầu planning Phase 1 sau khi blockers 1–3 được giải quyết bằng tài liệu và có một integration path được chủ game phê duyệt. Nếu chưa có, giới hạn bước tiếp theo ở generic authorized-content manager/previewer không truy cập game. Phạm vi này là khuyến nghị; Phase 1 chưa bắt đầu.

## Acceptance gate audit

| Gate | Status | Evidence / reason |
|---|---|---|
| G01 Competitor technical research | PARTIAL | Audit completed, but some listing identities/APK internals and current behavior remain unverified as marked in [competitor report](COMPETITOR_TECHNICAL_AUDIT.md). |
| G02 Android compatibility/permission boundaries | PASS | [Android report](ANDROID_COMPATIBILITY_REPORT.md) and Android API34 instrumented own-sandbox test. |
| G03 Asset provenance/required authorization identified | PASS | Required provenance/license schema and publisher authorization blockers identified in [asset spec](ASSET_PACKAGE_SPEC.md) and [risk register](RISK_REGISTER.md); rights are not claimed as acquired. |
| G04 Asset package specification | PASS | Versioned v1 schema, validation and rejection rules in [package spec](ASSET_PACKAGE_SPEC.md). |
| G05 Asset Engine PoC in sandbox | PASS | Synthetic project-owned target; shared engine called on Android API34 emulator. No game integration is claimed. |
| G06 Integrity and compatibility tests | PASS | T01–T21, fixtures and host benchmark; 24 JVM tests passed. |
| G07 Backup, restore, rollback and recovery | PASS (synthetic fault injection) | T10–T14, T20 and T21 passed; actual process kill/power-loss durability remains untested. |
| G08 Android execution evidence | PASS (emulator scope) | 3 tests on Pixel 8 API34 emulator; no physical device/OEM claim. |
| G09 Distribution and monetization assessed | PASS / integration BLOCKED | Official publisher posture and missing permission are now explicit in [distribution report](DISTRIBUTION_FEASIBILITY.md); no Play or ad-network approval is claimed. |
| G10 Final feasibility report | PASS | This report with conditional decision and explicit blockers. |

## 16. Evidence references

- `evidence/logs/asset-engine-tests.log`, `evidence/test-results/TEST-com.lunarmod.asset*.xml`.
- `evidence/logs/android-instrumentation.log`, `evidence/test-results/android-storage-poc.xml`, `evidence/test-results/android-asset-engine-instrumentation.xml`.
- `evidence/logs/android-storage-poc.log`, `evidence/logs/android-storage-poc-permissions.txt`.
- `evidence/logs/android-asset-engine-benchmark.log`, `evidence/benchmarks/asset-engine-benchmark.csv`, `evidence/benchmarks/android-asset-engine-benchmark.csv`.
- Detailed closure matrix: [PHASE_0_1_REVIEW.md](PHASE_0_1_REVIEW.md).
- Source URLs/access dates in each research report; full index: [EVIDENCE_INDEX.md](EVIDENCE_INDEX.md).

## 17. Final decision

**CONDITIONAL GO** cho generic authorized-content sandbox technology và research continuation. Điều kiện thương mại/game integration, publisher authorization, asset rights, Play acceptance, ad eligibility và Vietnam privacy compliance chưa được thiết lập. Không tuyên bố sản phẩm thương mại khả thi, không tuyên bố tương thích Liên Quân Mobile, và không bắt đầu Phase 1 tự động.
