# Triển khai kiến trúc 2 APK: `LunarMod` (`:app`) và `LunarMod Studio` (`:studio`)

Ngày: 22/12/2026 (Asia/Bangkok)  
Branch: `phase-3/unified-skin-installer`

## Trình cài đặt gói 1 chạm thống nhất (Unified Skin Installer — SAF / Shizuku / Wireless ADB / Root)

Đối chiếu với phân tích tĩnh và hành vi quan sát được của DN Turbo 18.5 (`D:\Games\LunarMod-research-direct-client\research\dn-turbo-analysis\`), `LunarMod` (`:app`) đã được hoàn thiện thành quy trình cài đặt gói một chạm thống nhất trong `com.lunarmod.app.feature.installer`:

- **4 backend truy cập dùng chung giao diện `PackageFileSession` và `UnifiedPackageInstaller`:**
  1. **SAF (`SafPackageBackend`):** chọn thư mục đích chia sẻ 1 lần (lưu quyền đọc/ghi lâu dài qua `OpenDocumentTree`), chặn chọn `Android/`, dùng MIME `application/x-lunarmod` + kiểm tra `COLUMN_DISPLAY_NAME`/`renameDocument` để không bị Android 15 gắn đuôi `.bin`, hỗ trợ sao lưu tệp có sẵn, ghi đè tại chỗ, kiểm SHA-256/CRC32 sau khi ghi, khôi phục bản gốc và dọn thư mục rỗng.
  2. **Shizuku (UID 2000 — `IPackageTransfer.aidl` / `PackageTransferService`):** UserService chạy UID `2000`, truyền tệp qua `ParcelFileDescriptor` (loại bỏ giới hạn 1 MiB Binder IPC), ghi nguyên tử `.tmp` + `Os.fsync()` + `Os.rename()` với `O_NOFOLLOW` trong `Download/LunarMod-Shizuku-Workspace-<UUID>`, cấp `sessionTag` duy nhất cho mỗi phiên để tránh xung đột khi `restoreAll()` gọi liên tiếp.
  3. **Wireless ADB (`WirelessAdbDiscovery` + `AdbPackageInstallerActivity`):** dùng `NsdManager` chính thức phát hiện dịch vụ `_adb-tls-connect._tcp.` / `_adb-tls-pairing._tcp.` và trạng thái `adb_enabled`/`adb_wifi_enabled`; cầu debug được bảo vệ bởi `android.permission.DUMP` chạy đúng `UnifiedPackageInstaller` (`STATUS`, `LIST`, `INSTALL`, `VERIFY`, `RESTORE`) và đồng bộ chung sổ cài đặt với UI.
  4. **Root do người dùng chủ động cấp quyền (UID 0):** dùng chung `PackageTransferService` khi người dùng tự khởi động Shizuku ở UID `0`, giới hạn trong `Download/LunarMod-Root-Workspace-<UUID>`, không tự chiếm quyền root và fail-closed khi không có UID `0`.
- **Quy trình thống nhất & giao diện 1 chạm (`InstallerBackendCard`, `InstalledPacksManagerCard`):**
  - Thanh trạng thái backend đặt trực tiếp ở đầu tab **Kho Skin** và **Mod từ tệp** (chuyển đổi backend, cấp quyền Shizuku, chọn thư mục đích SAF, quét cổng ADB Wi-Fi, chép lệnh ADB).
  - Nút **Cài đặt** một chạm ngay trên thẻ gói ở **Kho Skin**, **Gói Mix** và **Mod từ tệp** (`Tải & Cài`, `Cài đặt ngay`), kèm tiến trình từng bước (`Xác minh → Sao lưu → Cài đặt → Kiểm SHA-256 → Tự động hoàn tác nếu lỗi`).
  - Tab **Xóa mod** hiển thị danh sách **Gói đang cài đặt** kèm backend/UID thực thi, nút **Kiểm SHA-256**, **Khôi phục gốc** từng gói và **Khôi phục tất cả** theo thứ tự LIFO.

### Tầng quản lý đích được người dùng cấp quyền (User-Authorized File Access — 22/12/2026)

Hoàn thiện tiếp trên mốc `7d7e98e` (nhánh `phase-3/unified-skin-installer`):

- **Thay thế kiến trúc workspace UUID cố định bằng `AuthorizedDestinationManager` ([DestinationPolicy.kt](file:///D:/Games/LunarMod/app/src/main/java/com/lunarmod/app/feature/installer/DestinationPolicy.kt)):**
  - Không còn tự sinh ngẫu nhiên `Download/LunarMod-Shizuku-Workspace-<UUID>` hay `Download/LunarMod-Root-Workspace-<UUID>` khi người dùng chưa thiết lập đích; trạng thái khởi đầu sạch `dest=null, grant=null` (`NEEDS_SETUP`) cho tới khi người dùng chủ động cấp quyền đích qua SAF hoặc chọn/đồng bộ đích cho Shizuku / Root.
  - Hỗ trợ tự kế thừa thư mục SAF đã cấp quyền (`DestinationGrantSource.INHERITED_FROM_SAF`) cho Shizuku/Root và vẫn giữ tương thích ngược (`normalizeTransactionDestination`) cho mọi bản ghi giao dịch UUID cũ.
- **Tách kiểm chứng đọc và ghi độc lập (`PackageTransferService.probeDestination`):** kiểm tra khả năng truy cập/liệt kê thư mục (`readable`) tách khỏi kiểm thử ghi nguyên tử (`writable`), báo đúng thao tác bị hệ điều hành từ chối kèm `errno`, `controlLayer` và `errorCategory` thay vì đánh đồng toàn bộ backend không khả dụng.
- **Xác minh quyền truy cập trước mọi giao dịch (`verifyAccessBeforeTransaction`, `InstallStage.VERIFYING_ACCESS`):**
  - `install`: yêu cầu `READ_WRITE_CREATE` (`reachable && readable && writable`) trước khi tạo staging/sao lưu.
  - `verifyInstalled`: chỉ yêu cầu `READ_ONLY` (`reachable && readable`), vẫn kiểm SHA-256 được khi thư mục đang chỉ đọc.
  - `restoreInstalled`: yêu cầu `READ_WRITE_EXISTING` (`createIfMissing = false`, `writable = true`), fail-closed và giữ nguyên bản sao lưu nếu mất quyền ghi.
- **Quản lý đích thống nhất cho Shizuku và Root:** bổ sung `setDestination(backend, path)`, `useSafFolderForBackend(backend)`, giao diện chọn/kiểm tra đích cho cả **Shizuku** và **Root** trong `InstallerBackendCard`, cùng lệnh `SET_DEST --es backend <SHIZUKU|ROOT>` trong `AdbPackageInstallerActivity`.
- **Cập nhật `AGENTS.md`:** ghi rõ không đánh đồng công nghệ truy cập tệp được Android hỗ trợ (SAF, Shizuku, ADB, Root do người dùng chủ động thiết lập) với khai thác lỗ hổng, tách 3 lớp kiểm soát và báo cáo chính xác thao tác bị giới hạn.
- **Kiểm chứng (`VERIFIED`):** `:app:testDebugUnitTest` (**33/33 PASS**, gồm test mới cho `AuthorizedDestinationManager`, kế thừa đích SAF, xác minh quyền trước giao dịch `READ_ONLY` vs `READ_WRITE`, chặn fail-closed khi thư mục chỉ đọc/chưa cấp quyền và giữ nguyên bản sao lưu), `:app:lintDebug` (0 lỗi), `apksigner verify` PASS (`app-debug.apk`: **29.152.229 byte**, SHA-256 `386D2BCC6C815D19E14FCB4881AEFC23EF55A272058AF3178D487F983460F782`), và xác minh ART trên `emulator-5554` (Android 14): khởi chạy sạch `dest=null grant=null` không tự sinh workspace UUID, `SET_DEST ROOT` báo đúng `[Quyền truy cập backend · Chưa cấp quyền cho backend]` khi Shizuku Root `OFFLINE`, 0 lỗi `AndroidRuntime:E`.

### Tái cấu trúc chính sách đích lưu trữ 3 lớp (Destination Policy Refactoring — 22/12/2026)

Nâng cấp từ mốc `775f1f3` trên nhánh `phase-3/unified-skin-installer`:

- **Thay thế whitelist cố định (`Download/`, `Documents/`) bằng mô hình đích được cấp quyền (`DestinationPolicy.kt`):** chấp nhận mọi thư mục con an toàn trong bộ nhớ chia sẻ (`/storage/emulated/0/...`, VD: `LunarMod-Packs`, `Games/LunarMod/Skins`, `Download/...`, `Documents/...`, `Android/media/...`) và cho phép đồng bộ 1 chạm mọi thư mục SAF hợp lệ sang Shizuku.
- **Tách rạch ròi 3 lớp kiểm soát (`ControlLayer` + `AccessErrorCategory`):**
  1. `INTERNAL_POLICY` (`POLICY_DENIED` / `IMPLEMENTATION`): kiểm tra cú pháp đường dẫn, chặn path traversal (`..`, `.`, ký tự cấm) và chặn ghi trực tiếp vào thư mục container gốc (`Download`, `Documents`, `Android`, `Android/data`, `Android/obb`, phân vùng hệ thống `/system`, `/data`). Không còn gắn nhầm lỗi chính sách nội bộ thành `SCOPED_STORAGE`.
  2. `BACKEND_ACCESS` (`PERMISSION`): trạng thái cài đặt, chạy dịch vụ và cấp quyền của từng backend (SAF URI grant, Shizuku UID 2000, Wireless ADB, Root UID 0).
  3. `OS_PROTECTION` (`ACCESS_DENIED` / `SCOPED_STORAGE` / `SELINUX` / `FILESYSTEM`): thực thi thực tế của Android. `classifyOsErrno()` phân loại `EACCES` (13) / `EPERM` (1) thành `ACCESS_DENIED`, không suy diễn `SELINUX` chỉ từ trạng thái `Enforcing` khi chưa có bằng chứng audit (`avc: denied`).
- **Giữ nguyên toàn bộ cơ chế an toàn:** chống path traversal, chống symlink escape (`O_NOFOLLOW`, `Os.lstat`, `canonicalFile == absoluteFile`, kiểm tra từng phân đoạn cha và không tự `mkdir` trên container hệ thống `Android/data`, `Android/obb`), sao lưu có kiểm chứng và tự động hoàn tác.
- **Cập nhật `AGENTS.md`:** ghi nhận rõ phạm vi cho phép nghiên cứu và triển khai các phương thức truy cập tệp được Android hỗ trợ (SAF, Shizuku, ADB, Root do người dùng cấp quyền hợp lệ) cùng ranh giới 3 lớp và không vượt cơ chế bảo vệ của hệ điều hành / ứng dụng bên thứ ba.
- **Kiểm chứng hồi quy (`VERIFIED`):** `:app:testDebugUnitTest` (32/32 PASS, bổ sung test `DestinationPolicy` 3 lớp và `classifyOsErrno`), `:app:lintDebug` (0 lỗi), `apksigner verify` PASS (`app-debug.apk`: **29.151.106 byte**, SHA-256 `87DF2F4A34EDCA34FBD97A11BB8A7EA201448C090D6E189313E0592D7DDD5CFD`), và xác minh ART trên `emulator-5554` (Android 14): `Download` → `INTERNAL_POLICY · POLICY_DENIED`, `Games/LunarMod-Packs` & `Android/data/com.garena.game.kgvn/files/Resources` → qua Lớp 1 sang `BACKEND_ACCESS · PERMISSION` (`OFFLINE`), `Download/../escape` → `INTERNAL_POLICY · IMPLEMENTATION`, 0 lỗi `AndroidRuntime:E`.

### Hoàn thiện trình cài đặt cuối (Priority 1–4 — 22/12/2026)

Nâng cấp trực tiếp trên `UnifiedPackageInstaller` (`phase-3/unified-skin-installer`):

1. **Priority 1 — Hoàn thiện Shizuku & SAF backend (`IPackageTransfer.aidl`, `ShizukuPackageService.kt`, `SafPackageBackend.kt`, `UnifiedPackageInstaller.kt`):**
   - **Quản lý đích cài đặt linh hoạt (`SharedDestinationPolicy`):** cho phép chọn mọi thư mục con hợp lệ dưới `Download/` hoặc `Documents/`, đồng bộ 1 chạm từ thư mục SAF sang Shizuku (`useSafFolderForShizuku()`), tự chuyển đổi cấu hình workspace UUID cũ sang đường dẫn mới để giữ nguyên bản ghi giao dịch cũ.
   - **Kiểm tra truy cập thực tế (`probeDestination`):** ghi/đọc lại/xóa tệp kiểm thử nguyên tử với `O_NOFOLLOW`, đọc dung lượng trống qua `Os.statvfs`, quét phiên bản `Resources/<ver>/` và số tệp hiện có tại đích.
   - **Tái sử dụng phiên UserService:** `ShizukuPackageClient` tái dùng binding sống theo UID (`2000` / `0`), tự vô hiệu hóa và bind lại an toàn khi binder chết.
   - **Phân loại lỗi tường minh (`AccessErrorCategory`):** tách rạch ròi `PERMISSION`, `SCOPED_STORAGE` (chặn `Android/` ngay trước khi bind), `SELINUX` (`EACCES`/`EPERM` khi `/sys/fs/selinux/enforce == 1`), `FILESYSTEM` (`ENOENT`/`ENOSPC`/`EROFS`/`ELOOP`) và `IMPLEMENTATION`.
2. **Priority 2 — Kiểm tra tương thích gói thực (`PackageCompatibilityChecker.kt`):**
   - Tái sử dụng `:core:resource-kit` (`ModPackageInspector`, `ModPackagePaths`, `VerifiedModPayload`, `AovZstdEnvelope`) kiểm tra đủ 7 hạng mục trước khi cài: `STRUCTURE`, `VERSION` (so với phiên bản game trên máy và thư mục đích), `MANIFEST` (đối khớp 1-1 với ZIP), `INTEGRITY` (SHA-256 Kho + CRC32 từng tệp + nhận diện chỉ đọc tiêu đề bảo vệ `22 4A 67`), `DEPENDENCIES` (tệp phụ thuộc theo tướng `heroSkin.bytes`, `AssetRef`, `Prefab_Characters/Actor_<id>_Infos.pkg.bytes`), `CONFLICTS` (trùng đường dẫn với gói đang cài + gợi ý Gói Mix), và `RESTORE` (dung lượng trống sao lưu + sẵn sàng đích).
   - Fail-closed khi gặp gói mã hóa, manifest sai, đường dẫn `OTHER`/ngoài `Resources/<ver>/`, lệch SHA-256/CRC32 hoặc thiếu dung lượng sao lưu. Khi phát hiện xung đột không chặn với gói đang cài, tạm dừng bằng `PackageConflictException` để người dùng chọn **Cài đè (sao lưu LIFO)** hoặc **Mở Gói Mix**.
3. **Priority 3 — Wireless ADB:** tạm hoãn máy khách ADB TLS+SPAKE2 ghép đôi độc lập trong app vì Shizuku UID `2000` đã đáp ứng truy cập hợp lệ trên máy mà không cần dùng TrustManager chấp nhận mọi chứng chỉ; giữ nguyên `WirelessAdbDiscovery`, `AdbPackageInstallerActivity` (bổ sung `PROBE`, `SET_DEST`, `CHECK`) và nút chuyển 1 chạm sang Shizuku khi khả dụng.
4. **Priority 4 — Tích hợp luồng 1 chạm (`ModHubController.kt`, `InstallerBackendCard.kt`, `ModHubScreens.kt`):**
   - Tự phát hiện phiên bản game cài trên máy, tự chọn backend sẵn sàng tốt nhất (ưu tiên Shizuku UID 2000 → SAF → Root) nếu người dùng chưa ghim thủ công.
   - Hiển thị nhãn `AccessErrorCategory`, kết quả live probe, nút **Dùng thư mục SAF**, đổi/kiểm tra đích Shizuku và hộp thoại `CompatibilityReportDialog` trên cả 3 tab **Kho Skin**, **Gói Mix**, **Mod từ tệp**.

#### Bằng chứng kiểm chứng đợt hoàn thiện mới (22/12/2026)

| Hạng mục | Trạng thái | Chi tiết & lệnh tái lập |
| --- | --- | --- |
| Unit test JVM (`:core:resource-kit:test :app:testDebugUnitTest`) | **VERIFIED** | 31/31 test `:app` PASS (gồm 5 test `UnifiedPackageInstallerTest`: 4 backend, rollback + xung đột + LIFO, phân loại `SCOPED_STORAGE`/`IMPLEMENTATION`, auto-backend, kiểm tra gói thực `LunarMod-15009-1.64.1-reference-trial.zip` 2 tệp đạt 0 thiếu phụ thuộc, `sound-sample.zip` 29 tệp đạt 100% CRC32, và chặn fail-closed gói mã hóa `android_edras_van_tam_kiem_full.zip`). |
| Lint & APK debug mới (`:app:lintDebug :app:assembleDebug`) | **VERIFIED** | 0 lỗi lint; `apksigner verify` PASS.<br>• `app/build/outputs/apk/debug/app-debug.apk`: **29.091.408 byte**, SHA-256 `040B6AB32BDC995F0E54789E67899A96035819E3C78DDEA0062C6C5072BE6CCD` |
| Thực thi ART trên `emulator-5554` (Android 14 / API 34) | **VERIFIED** | Cài APK mới, mở `MainActivity` (0 lỗi `AndroidRuntime:E`); `AdbPackageInstallerActivity` xác minh:<br>• `PROBE SHIZUKU Android/data/com.garena.game.kgvn` → `errorCategory=SCOPED_STORAGE` (fail-closed trước khi bind).<br>• `PROBE SHIZUKU Download/LunarMod-ProbeTest` → `errorCategory=PERMISSION` (`OFFLINE`).<br>• `CHECK real-15009.zip` → `canInstall=true`, 2/2 tệp đạt CRC32, 0 thiếu phụ thuộc.<br>• `CHECK real-sound-29.zip` → `canInstall=true`, 29/29 tệp đạt CRC32, nhận diện `protectedInner=5` tệp `22 4A 67` (chỉ đọc, không giải mã). |
| Kiểm thử lại bản APK mới trên **Redmi K50 Ultra** (Android 15) | **BLOCKED (mất kết nối ADB Wi-Fi)** | Các lượt thử trên Redmi trước đợt nâng cấp này (baseline `be5cc3f`) đã **VERIFIED** cho SAF, Shizuku UID `2000` và Wireless ADB. Với APK mới `040B6AB3…`, kết nối tới `192.168.1.17:41599` hết thời gian chờ (lỗi 10060) và `adb mdns services` không thấy Redmi (cổng Wireless Debugging đã đổi/tắt). Cần bật lại Gỡ lỗi không dây hoặc cắm cáp USB để xác minh trực tiếp live probe UID `2000` và `SET_DEST`/`CHECK` trên Redmi. |

### Kết quả kiểm thử từng backend trên Redmi K50 Ultra (Android 15 / API 35, HyperOS `OS3.0.4.0.VLFCNXM`, 22/12/2026)

| Backend | Mức bằng chứng | Kết quả thực tế & blocker |
| --- | --- | --- |
| **SAF** | **VERIFIED** (thiết bị thật) | Chọn `Download/LunarMod-Unified-SAF-20261222` 1 lần (`Sẵn sàng ✓`); bấm 1 chạm **Cài đặt** `LunarMod Skin Pack` (332 KB, 7 tệp) ngay từ **Kho Skin** → sao lưu 1 tệp `heroSkin.bytes` gốc (`fe8c437e…`) + tạo 6 tệp mới đúng nguyên tên gốc; **Kiểm SHA-256** đạt 7/7 tệp; **Khôi phục gốc** trả đúng SHA-256 `fe8c437e…` và xóa sạch 6 tệp mới + thư mục rỗng. Lượt thử riêng trước đó cũng xác minh đủ 5 đuôi `.bytes`/`.pkg.bytes`/`.assetbundle`/`.wem`/`.bnk` và chặn tệp lạ `tamper.txt`. |
| **Shizuku (UID 2000)** | **VERIFIED** (thiết bị thật) | `PackageTransferService` (FD streaming, UID `2000`) cài liên tiếp 2 gói chồng lấn (`LunarMod Skin Pack` 7 tệp + `SAF Multi-Ext Mod` 5 tệp, `backedUp=1` tại `heroSkin.bytes`) vào `Download/LunarMod-Shizuku-Workspace-71d2a6d9…`; `VERIFY_PASS` 5/5 tệp; `RESTORE_ALL_OK count=2` hoàn tác LIFO sạch về 0 tệp rác. |
| **Wireless ADB** | **VERIFIED** (NSD + cầu debug ADB trên thiết bị thật) | `WirelessAdbDiscovery` phát hiện đúng cổng mDNS `_adb-tls-connect._tcp.` thực tế `192.168.1.17:41599` (sau khi sửa lỗi `RejectedExecutionException` của `NsdManager` trên Android 15); `AdbPackageInstallerActivity` chạy trọn vòng `STATUS → INSTALL (5 tệp, backedUp=1) → VERIFY_PASS → RESTORE_OK`, trả đúng SHA-256 gốc `fe8c437e…`. **Blocker thực tế:** máy khách ADB TLS+SPAKE2 ghép đôi trực tiếp trong app chưa tích hợp vì cần lớp BoringSSL SPAKE2 native + lưu chứng chỉ ghim an toàn (chủ động không dùng `libadb-android 3.1.1` do TrustManager chấp nhận mọi chứng chỉ). |
| **Root (UID 0)** | **VERIFIED** trên JVM (`UnifiedPackageInstallerTest`), **BLOCKED** trên Redmi | Redmi K50 Ultra chưa root (`which su` không có, Shizuku chạy UID `2000`). Trên máy thật, backend báo `UNAVAILABLE` và chặn fail-closed (`"Chưa có dịch vụ Shizuku chạy với Root (UID 0). Trạng thái hiện tại: SHELL."`), không tự chiếm quyền. Cần thiết bị thử nghiệm có Root được cấp quyền để xác minh trực tiếp UID `0`. |
| **Ghi đè trực tiếp `Android/data/com.garena.game.*`** | **OUT OF SCOPE / BLOCKED** | Bị giới hạn bởi Scoped Storage Android 13–15 với SAF và nằm ngoài phạm vi cho phép của `AGENTS.md` (không ghi đè client game thật). |

## Pipeline tạo và thử gói qua SAF

Nguồn kiểm chứng cục bộ ngày 22/12/2026 là `kgvn_split_assetpack.apk` Liên Quân `1.64.1.14` do chủ dự án cung cấp. Thư mục phiên bản bên trong archive là `Resources/1.64.1`. `SevenZipGameResourcesExtractor` đọc 11 bảng `Databin/Client/Sound`. Dữ liệu chuẩn sau giải nén có header MSES v7 dài 140 byte, số hàng u32 little-endian tại offset 12 và mỗi hàng có tiền tố độ dài u32.

| Nhóm | Bằng chứng và cách xử lý |
| --- | --- |
| `HeroSound`, `LobbySound`, `ChatSound`, `CoupleSound`, `ACHeroSound` | Khóa ở đầu hàng. Trường Skin ID đứng sau tên event có tiền tố độ dài và byte kết thúc `00`. Chuyển event và khóa của đích về slot nguồn khi khớp quan hệ khóa và ID. |
| `BattleBank`, `LobbyBank`, `ACHeroBank` | Với hàng có đúng một thành phần, Skin ID ở offset 9 và độ dài tên bank ở offset 31. Giữ thứ tự hàng cũ và thêm những khóa đã xác minh, nếu còn thiếu. Hàng đa thành phần (`count != 1`) được giữ nguyên và phát cảnh báo riêng. |
| `MonsterAndOrganSound`, `SceneBank`, `SceneSound` | Dữ liệu dùng chung, ghi nhận trong hồ sơ. |
| Bảng phụ | `ResSkinExclusiveBattleEffectCfg` đổi khóa Skin ID ở offset 0 và cảnh báo nếu còn mã skin đích ở offset phía sau. `ResSkinMotionBaseCfg` chứa bản ghi lồng nhau. `HeroSkinShop`, `SkinPromotion` giữ dữ liệu cửa hàng. Các bảng phụ nhận diện có lớp bảo vệ được báo riêng. |

`LocalSampleVerificationTest.verifySoundRebaseOnPublicApk` đối chiếu Nakroth `15000 → 15009`. Test xác minh 10 bản ghi trong 5 bảng (`HeroSound` 5, `BattleBank` 2, `LobbySound`, `LobbyBank`, `ChatSound` mỗi bảng 1) và so từng byte của tất cả hàng ngoài phạm vi. Gói thử có 10 tệp được giải nén lại và so với kết quả biến đổi. Cùng test dùng `10500 → 10504` để đối chiếu kết quả Gói Mix với hai phép biến đổi trực tiếp trên cùng `HeroSound`. Khi các gói làm khác các hàng chung hoặc cùng khai báo biến đổi một slot (cả bảng âm thanh lẫn `heroSkin.bytes`), `ModPackMerger` chặn fail-closed. Các trường hợp ghi đè chung một tướng trong một lượt Studio có AssetRef cũng bị từ chối.

Trong **Studio → Tạo gói**, chọn ZIP hoặc thư mục overlay, tùy chọn gói gốc theo tướng và xuất cả bộ. `SkinResourceProfile` so tên tệp vật lý với overlay khi nguồn đã nạp AssetBundle/Sound (hoặc báo rõ nguồn chưa có tệp nền vật lý) và báo riêng tham chiếu logic chưa có ánh xạ. ZIP được kiểm tra lại theo CRC32 từng member và SHA-256. Tệp gốc đi kèm lấy từ nguồn đang nạp và có thể thiếu DLC. `catalog.json` liên kết các ZIP cùng thư mục qua tên tệp, kích thước, SHA-256 và `restoreFor`.

Trong **LunarMod → Kho Skin / Gói Mix / Mod từ tệp**, chọn **Nhập thư mục Studio có catalog.json** và chọn thư mục chứa catalog. Sau khi xác minh đủ ZIP, gói mod xuất hiện trong Kho. Trong **Mod từ tệp**, chọn gói trong Kho và một thư mục con chia sẻ qua SAF. LunarMod tạo `LunarMod-thu-*` với MIME không ánh xạ đuôi (`application/x-lunarmod`, có cơ chế dự phòng `application/octet-stream` kèm kiểm tra `COLUMN_DISPLAY_NAME` / `renameDocument` để tránh Android tự gắn `.bin`), ghi và đọc lại từng tệp để đối chiếu kích thước, CRC32 và SHA-256. Trạng thái lượt thử được đồng bộ vào `ModHubUiState` và chặn xóa gói mod/gói gốc liên kết trong Kho khi lượt thử còn mở. **Xóa mod → Khôi phục lượt cài thử qua SAF** xác minh đủ gói gốc liên kết (dừng nếu bị thiếu), tạo `LunarMod-goc-*`, kiểm tra nội dung rồi xóa riêng thư mục thử và giải phóng quyền SAF mới cấp nếu không dùng chung với mục Cài đặt. Khi lượt thử chỉ có gói mod, thao tác xóa thư mục thử đưa thư mục cha về trạng thái ban đầu. Thay đổi ngoài kỳ vọng trong thư mục thử khiến khôi phục dừng trước bước xóa. [Tài liệu SAF của Android](https://developer.android.com/training/data-storage/shared/documents-files)

Lệnh tái lập đầy đủ (dữ liệu synthetic phù hợp CI; thêm `-Dlunarmod.verifyLocalSamples=true "-Dlunarmod.localApkPath=$apk"` khi đối chiếu mẫu cục bộ ngoài Git):

```powershell
.\gradlew.bat :core:resource-kit:test :core:visual-catalog:test :app:testDebugUnitTest :studio:testDebugUnitTest :app:lintDebug :studio:lintDebug :app:assembleDebug :studio:assembleDebug
```

| Kiểm tra (cập nhật 22/12/2026) | Kết quả |
| --- | --- |
| Unit test (synthetic, chạy đầy đủ 4 module test) | **VERIFIED**. **47 passed, 0 failed**: `:core:resource-kit` 13 (`ResourceKitTest`), `:core:visual-catalog` 3, `:app` 28 (gồm 3 test `SafPackTrialTest` và 2 test `UnifiedPackageInstallerTest` cho cả 4 backend + rollback + LIFO), `:studio` 3 (`ModStudioRepositoryTest`). |
| `LocalSampleVerificationTest` (mẫu cục bộ ngoài Git) | **PARTIAL / VERIFIED THEO MẪU CÓ SẴN**. Với `-Dlunarmod.verifyLocalSamples=true`: 3/5 test Kiana/Aplex/Edras **PASS**; 2/5 test cần APK (`verifySoundRebaseOnPublicApk`, `verifyPublicApkGameResourcesExtraction`) đã **VERIFIED** ở lượt chạy có `-Dlunarmod.localApkPath=$apk` trước đó và bỏ qua (`SKIPPED`) khi không truyền đường dẫn APK. |
| Lint và APK debug | **VERIFIED**. `:app:lintDebug` có 0 lỗi / 49 cảnh báo; `:studio:lintDebug` có 0 lỗi / 3 cảnh báo. Cả hai APK đều qua `apksigner verify`:<br>• `app/build/outputs/apk/debug/app-debug.apk`: **28.862.235 byte**, SHA-256 `e4486d78b8c651b09d6b339ba192c9855221942c2270dd83c39fb8088addf09e`<br>• `studio/build/outputs/apk/debug/studio-debug.apk`: **15.598.952 byte**, SHA-256 `a270e488ee8ecb22e665bf0d2735fe0e5f41e85a0cd4672f4d5e56bb3d80d346` |
| Cài và khôi phục qua DocumentsProvider trên Redmi | **VERIFIED** (22/12/2026 trên Redmi K50 Ultra `22081212C`, Android 15 / API 35, HyperOS `OS3.0.4.0.VLFCNXM`).<br>• **Lượt 1 (`LunarMod-SAF-trial.zip`):** nhập `catalog.json` + 2 ZIP qua `OpenDocumentTree` từ `Download/LunarMod-SAF-Test-20261222/LunarMod-SAF-input`; cài thử vào `Download/LunarMod-SAF-Target-20261222/LunarMod-thu-62acea76` với đúng tên `Resources/1.64.1/AssetBundle/lunarmod-saf-verification.assetbundle` (không bị gắn `.bin`), `sha256sum` = `72da4b368d1549d7735677ee0361c045730aabff290e2576bed1c4899bde30e0`; khôi phục tạo `LunarMod-goc-4df0ad15` với `sha256sum` = `7213ee6ae35c2a6c2d441604ba0147f39b4be86dac682fa8a617ba11dd4157f1`, xóa sạch `LunarMod-thu-62acea76` và thu hồi quyền `persisted=0x0` mà không ảnh hưởng quyền SAF mục Cài đặt.<br>• **Lượt 2 (gói tổng hợp 5 đuôi tệp `.bytes`, `.pkg.bytes`, `.assetbundle`, `.wem`, `.bnk`):** cài `LunarMod-thu-b14a605c` giữ đúng 5/5 tên tệp gốc không gắn `.bin` ở cả `Resources/1.64.1/` và `Extra/2019.V2/`; kiểm thử chèn tệp lạ `tamper.txt` khiến khôi phục dừng (`"Thư mục thử có tệp lạ: tamper.txt"`) và giữ nguyên thư mục thử; sau khi bỏ tệp lạ, khôi phục tạo `LunarMod-goc-263167ab` (5/5 tệp khớp `sha256sum`), xóa sạch `LunarMod-thu-b14a605c`.<br>• **Khởi chạy `LunarMod Studio` (`com.lunarmod.studio/.StudioActivity`):** mở thành công (`TotalTime=1418ms`), nhận `1.64.1`, 0 lỗi `AndroidRuntime:E` trên logcat. |
| `:app:connectedDebugAndroidTest` | **NOT RUN**. Chưa chạy bộ instrumentation test tự động trên thiết bị sau lần tách 2 APK. |
| Tương thích với game | **UNVERIFIED**. Thực nghiệm gói chạy trên dữ liệu tách khỏi client, không ghi vào `Android/data/com.garena.game.*`. |

## 1. Kiến trúc 2 ứng dụng song song & module dùng chung

Dự án được tách rạch ròi theo mô hình tương tự DN Turbo giữa **ứng dụng cho người dùng cuối** và **ứng dụng xưởng tạo gói dành cho quản trị/creator**, dùng chung 2 thư viện lõi thuần Kotlin/JVM:

| Module | `applicationId` / Vai trò | Chức năng chính |
|---|---|---|
| `:core:resource-kit` | Thư viện lõi nhị phân & trích xuất (JVM) | Giải/nén bọc Zstd `22 4A 00 EF`, parser/serializer **MSES v7** (`heroSkin.bytes`), **BinaryX**, bộ lập chỉ mục & biến đổi `SkinModTransformer`, `ModPackageInspector` (ZIP/ZIP64 `SeekableByteChannel`), `ModPackageBuilder`, **`ModPackMerger`** (trộn nhiều gói `.zip` thành Custom Pack), **`SkinResourceProfiler`** (tổng kiểm độ phủ 130/130 tướng, soi hồ sơ từng skin & xuất gói tài nguyên gốc), và **trình giải nén Oodle Leviathan/Kraken đa chunk (đủ 5/5 chunk + sliding window 16 MiB)** + 7z `EncodedHeader` thuần Kotlin (`OodleDecompressor` & `SevenZipGameResourcesExtractor`) đọc trực tiếp `assets/game_resources.png` từ APK công khai. |
| `:core:visual-catalog` | Thư viện danh mục hình ảnh dùng chung (JVM) | Bảng ánh xạ thuần văn bản **130/130 tướng Liên Quân** (`AovHeroDirectory`, đã bổ sung Dyadia `#577`, Flowborn `#582/#584`, Evita `#589`, Tamyn `#593`), `LanguageMapParser`, và `OfficialPreviewRepository` tải + cache cục bộ ảnh tướng/trang phục từ `lienquan.garena.vn`. |
| **`:app` (`LunarMod`)** | `com.lunarmod.app` — Ứng dụng người dùng cuối (phong cách DN Turbo) | 4 tab gọn sạch, không phơi bày bước kỹ thuật `Resources.zip`/`zstd_dict`:<br>1. **Kho Skin:** duyệt 130 tướng kèm ảnh chân dung & lưới splash trang phục chính thức 2 cột, tìm kiếm không dấu, kết nối link **Kho JSON trực tuyến (HTTPS)** và tải gói có xác minh **SHA-256** nghiêm ngặt (fail-closed nếu sai hash).<br>2. **Gói Mix:** quản lý Kho gói cục bộ (`filesDir/lunarmod-vault/`), nhập gói `.zip` an toàn, chọn 2+ gói khác tướng để trộn thành 1 gói Custom Pack `.zip` qua `ModPackMerger` (tự gộp `heroSkin.bytes` khi giải mã được), và xuất `.zip` qua SAF.<br>3. **Mod từ tệp:** tương đương `ModByFile` của DN Turbo — chọn bất kỳ `.zip` nào trên máy để kiểm kê nhanh bằng `SeekableByteChannel`, hiện tên/ảnh tướng, cảnh báo mã hóa (không bẻ khóa), lưu gói an toàn vào Kho và có nút **Tạo gói Khôi phục ngược từ tệp này**.<br>4. **Khôi phục (Xóa mod):** đọc trực tiếp APK Liên Quân gốc có chữ ký số trên máy (`OriginalRestorePackBuilder`) — không cần bản sao lưu DN Turbo, không cần từ điển Zstd, không cần root — gồm 3 chế độ (**Quét ngược từ tệp mod `.zip` kể cả gói mã hóa**, **Khôi phục theo Tướng**, và **Khôi phục Toàn bộ Tầng 1 + 68 gói Lua gốc = 1.241 tệp**), kèm báo cáo trung thực các tệp DLC (`.assetbundle`/`Sound_DLC`) nằm ngoài APK và hướng dẫn dùng nút Sửa chữa chính chủ của game. |
| **`:studio` (`LunarMod Studio`)** | `com.lunarmod.studio` — Ứng dụng Creator/Admin cài song song | 3 tab chuyên dụng cho việc khai thác tài nguyên & tạo gói:<br>1. **Tạo gói & Khai thác nguồn:** 1 chạm trích xuất trực tiếp từ APK Liên Quân cài trên máy với 2 chế độ (**Toàn bộ Skin + Âm thanh ~13 MB** lấy 522 tệp gồm 130/130 tướng + 11 bảng Âm thanh + 18 bảng Skin phụ, hoặc **Đầy đủ 5 chunk** lấy thêm 52 Bundle tướng tân thủ, 133 Icon, 357 tệp `.wem`); bảng **Tổng kiểm độ phủ toàn game**; **+ Gộp Hotfix (`.zip`)** đè bản vá mới mà không mất dữ liệu nền; **Xuất toàn bộ gốc (`.zip`)**; biến đổi 1 hoặc nhiều skin và chép sẵn JSON kho.<br>2. **Tướng & Skin:** duyệt đủ **130 tướng / 3.073 skin thật** từ MSES v7 kèm tên tiếng Việt & ảnh chính thức; nút **Soi tệp** trên mọi thẻ skin (mở Hồ sơ tài nguyên skin gồm 28+ tệp nguồn, `ActorInfo` `SkinPrefab/Element`, đường dẫn `AssetRef`, XML & Wwise `Actions`, bảng `Sound`) và nút **Xuất tài nguyên gốc** theo từng tướng/skin.<br>3. **Kiểm tra ZIP:** kiểm kê danh mục & đường dẫn đích dự kiến. |

Ranh giới an toàn theo `AGENTS.md` được giữ nghiêm ngặt trên cả 2 APK:
- Không bẻ khóa mật khẩu, không giải mã dữ liệu bảo vệ (`22 4A 67`, WinZip AES-256).
- Luồng xử lý gói game và luồng khôi phục từ APK chỉ dùng quyền ứng dụng thông thường. Thử nghiệm Root và Shizuku trong Cài đặt chỉ thao tác trên tệp mẫu LunarMod trong thư mục chia sẻ đã cấp qua SAF.
- Khi đọc tài nguyên game, `:app` và `:studio` chỉ dùng khai báo `<queries>` và API công khai `PackageManager.splitPublicSourceDirs` để mở APK đã cài ở chế độ chỉ đọc. `:app` dùng cơ chế đó trong tab **Khôi phục** để tạo gói xuất từ APK. Thử nghiệm SAF và Shizuku trong **Cài đặt** dùng tệp mẫu riêng của LunarMod.
- Không đưa tài nguyên game hoặc `zstd_dict.bin` vào Git hay APK; ghi nhận rõ giấy phép thượng nguồn GPL-3.0 của `OodleDecompressor.kt` trong `THIRD_PARTY_NOTICES.md`.

## 2. Mốc kiểm chứng ban đầu trên thiết bị (21/12/2026 — lịch sử trước đợt cập nhật SAF 22/12)

| Hạng mục kiểm chứng | Trạng thái | Mức bằng chứng / Chi tiết |
|---|---|---|
| `:core:resource-kit:test` (`-Dlunarmod.verifyLocalSamples=true -Dlunarmod.localApkPath=...`) | **PASS** | **13 passed, 0 failed, 0 skipped** (9 test synthetic gồm `ModPackMerger`, `SkinResourceProfiler`, `OriginalRestorePackBuilder`, và 4 test đối chiếu chỉ đọc ngoài Git):<br>• `split_assetpack.apk` (`com.garena.game.kgvn` `1.64.1.14`): giải nén Oodle đa chunk **523 tệp** (100% CRC32), xác minh tới **Chunk 4 (`version.txt` @ `248.941.065 B`)**, `OriginalRestorePackBuilder` khôi phục 40 tệp gốc cho Nakroth+Edras và **quét ngược gói Edras DN Turbo mã hóa: khôi phục 1-1 đúng 19/36 tệp gốc từ APK, liệt kê chính xác 17/36 tệp DLC `.assetbundle`/`Sound_DLC` ngoài APK**.<br>• Xác nhận đủ 5 tướng mới (`#577 Dyadia`, `#582/#584 Flowborn`, `#589 Evita`, `#593 Tamyn`) và `SkinResourceProfiler` trên Nakroth `15009` đạt **28/28 tệp nguồn**, `Element[15]`, 139 `AssetRef`, 29 Wwise sound events. |
| `:core:visual-catalog:test` | **PASS** | **3 passed, 0 failed, 0 skipped** (`AovVisualCatalogTest` xác nhận đủ **130/130 tướng**). |
| `:studio:testDebugUnitTest` | **PASS** | **1 passed, 0 failed, 0 skipped** (`ModStudioRepositoryTest`, gồm giải nén `languageMap_Xls.txt` bọc Zstd, **gộp Hotfix `.zip`**, soi hồ sơ skin và xuất gói tài nguyên gốc theo tướng & toàn game). |
| `:app:testDebugUnitTest` | **PASS** | **20 passed, 0 failed, 0 skipped** (16 test Phase 1/2 + 4 test `ModHubRepositoryTest`). |
| `:studio:lintDebug` & `:app:lintDebug` | **PASS** | 0 errors trên cả 2 APK. |
| Build & chạy thực tế trên Android 15 (`22081212C`) | **PASS** | • `LunarMod Studio`: trích xuất 1 chạm đạt **130/130 tướng chính · 522 tệp (AssetRef=221 · ActorInfo=136 · Actions=131 · Âm thanh=11 · Bảng phụ=18)**.<br>• `LunarMod` tab **Khôi phục**: tự nhận `com.garena.game.kgvn (1.64.1) ✓` và tạo thành công **Gói Khôi phục Toàn bộ Tầng 1 + Lua gốc (`1.241` tệp gốc khớp 100% CRC32, `24,72 MB`)** ngay trên máy, **0 lỗi `AndroidRuntime:E` trên logcat**.<br>• `app/build/outputs/apk/debug/app-debug.apk`: **28.709.214 byte**, SHA-256 `91987dfdaa9ee2c95344559f494df9b270183cbc1153362811faf6d5fc3559e2`<br>• `studio/build/outputs/apk/debug/studio-debug.apk`: **15.457.147 byte**, SHA-256 `f19194c0c42f95d3243b956ea61d588e84751fe91eae10c2fc6ae0d08d9d8833` |
| `:app:connectedDebugAndroidTest` | **NOT RUN** | Chưa chạy bộ instrumentation test tự động sau lần tách 2 APK. |
| Áp dụng trực tiếp vào client game | **OUT OF SCOPE / NOT RUN** | Ngoài phạm vi `AGENTS.md` (không can thiệp `Android/data/com.garena.game.*`). |

## 3. Lệnh tái lập

```powershell
# Kiểm tra đầy đủ toàn bộ 5 module (phù hợp CI, dữ liệu synthetic)
.\gradlew.bat :core:resource-kit:test :core:visual-catalog:test :studio:testDebugUnitTest :app:testDebugUnitTest :studio:lintDebug :app:lintDebug :studio:assembleDebug :app:assembleDebug

# Cài song song 2 APK lên điện thoại qua ADB
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb install -r studio\build\outputs\apk\debug\studio-debug.apk
```

## 4. Quản lý tệp mẫu trong Cài đặt

**Cài đặt → Phương thức truy cập tệp** lưu lựa chọn người dùng và hiển thị trạng thái SAF, Shizuku, ADB hoặc Root. Gói mẫu Violet Orbit đi qua Asset Engine để xác minh manifest và SHA-256. LunarMod lưu bản sao trước lần cài đầu tiên, đọc lại dữ liệu sau khi ghi và thử trả lại tệp trước thao tác nếu ghi lỗi. Các phương thức thao tác cùng một đích thì dùng chung bản sao lưu.

- **SAF.** Chọn một thư mục chia sẻ trên thiết bị. LunarMod thao tác trên tệp mẫu và thư mục bản sao do app tạo. Bản debug nhận lệnh từ ADB trên máy tính cũng dùng tệp và bản sao lưu của đích SAF này. [Tài liệu SAF](https://developer.android.com/training/data-storage/shared/documents-files)
- **Shizuku trực tiếp.** Yêu cầu Shizuku 13 trở lên chạy bằng ADB và được cấp quyền cho LunarMod. UserService chạy với UID `2000` và tự tạo, mở, đọc, ghi, đổi tên và xóa tệp thử của nó dưới `Download/LunarMod-Shizuku-<UUID>`. Binder chỉ nhận mã thư mục thử, loại tệp và bytes mẫu theo danh sách SHA-256. Ghi qua tệp tạm cùng thư mục rồi đổi tên. LunarMod giữ bản sao lưu cho riêng đích này và đọc lại qua UserService để kiểm tra. Luồng này không dùng URI hay descriptor từ SAF. [Shizuku UserService](https://github.com/RikkaApps/Shizuku-API#userservice)
- **Root.** Giữ cơ chế chuyển descriptor trong UserService. Để dùng trong thiết bị thử nghiệm đã được cho phép, người dùng khởi động Shizuku bằng root rồi chọn thư mục qua SAF. Ứng dụng mở descriptor từ URI SAF, sau đó dịch vụ với UID `0` thao tác với descriptor đó. Chưa kiểm chứng trên thiết bị có root.
- **ADB.** Bản debug dùng lệnh từ máy tính chạy chức năng thử trong tiến trình LunarMod trên tệp mẫu đã cấp qua SAF. Giao diện báo thiết lập gỡ lỗi khi Android cung cấp thông tin. `adb devices` là bằng chứng về phiên máy tính đang kết nối. [Android Debug Bridge](https://developer.android.com/tools/adb)

Wireless Debugging trên Android 11 trở lên dùng cổng ghép đôi và mã tạm thời riêng với cổng phiên kết nối. Ghép đôi máy tính một lần bằng `adb pair`; kiểm tra `adb devices`, hoặc dùng `adb connect` với cổng phiên hiển thị trong Tùy chọn nhà phát triển nếu tự phát hiện không hoạt động. Tắt Wireless Debugging đóng dịch vụ kết nối. Tùy chọn **Quên** trong phần thiết bị đã ghép đôi thu hồi quyền của máy tính. LunarMod hiện chưa có máy khách ADB tự ghép đôi trên điện thoại. Bản `libadb-android 3.1.1` được xem xét nhưng không tích hợp vì bộ xác thực TLS của nó chấp nhận mọi chứng chỉ máy chủ. [Hướng dẫn ghép đôi Android](https://developer.android.com/tools/adb#connect-to-a-device-over-wi-fi) · [Vòng đời phiên ADB Wi-Fi](https://android.googlesource.com/platform/packages/modules/adb/+/HEAD/docs/dev/adb_wifi.md) · [SslUtils của libadb-android 3.1.1](https://github.com/MuntashirAkon/libadb-android/blob/3.1.1/libadb/src/main/java/io/github/muntashirakon/adb/SslUtils.java)

Sau khi chọn thư mục SAF trong APK debug, có thể kiểm tra checksum qua máy tính đã được cấp quyền.

```powershell
adb shell am start -W -n com.lunarmod.app/.feature.fileaccess.AdbFixtureActivity --es operation CHECKSUM
adb logcat -d -s LunarModAdbFixture:I
```

### Kiểm chứng ngày 22/12/2026

| Phạm vi | Kết quả |
| --- | --- |
| Build debug và lint | `:app:assembleDebug` và `:app:lintDebug` thành công. |
| SAF trên Pixel 8 emulator, Android 14 (API 34) | Cấp quyền qua trình chọn thư mục, sao lưu, cài, sao chép, di chuyển, xóa bản sao và khôi phục. Đã so SHA-256 của các tệp trong thư mục thử từ máy tính. |
| Shizuku 13.6 với descriptor SAF, bản trước, trên cùng emulator | Sao lưu, cài và khôi phục tệp trong `Download/LunarModFileAccessTrial`. UserService trả UID `2000` khi ghi. `sha256sum` từ máy tính xác nhận nội dung đích. Lần kiểm tra chéo khôi phục qua Shizuku sau khi bản debug cài mẫu bằng ADB từ máy tính. |
| Redmi K50 Ultra, Android 15 | Cài APK debug lên thiết bị. Sao lưu, cài và khôi phục mẫu bằng nút trong LunarMod qua SAF tại `Download/LunarMod-Access-Test-20261222`. Một lượt riêng xác nhận Wireless ADB từ máy tính có thể dùng chung bản sao để khôi phục. Log `LunarModAdbFixture` và `sha256sum` xác nhận các bước thay đổi và khôi phục nội dung. |
| Root | Giao diện báo chưa sẵn sàng khi Shizuku chạy với UID `2000`. Chưa kiểm chứng thao tác với UID `0` trên thiết bị đã được phép thử root. |
| Rollback | Hai unit test xác nhận phục hồi nội dung sau ghi dở và báo cần bản sao lưu nếu bước quay lui thất bại. Lỗi ghi được chèn trong unit test, không phải lỗi thiết bị được quan sát. |

SHA-256 của ảnh LunarMod gốc là `b9d95de92a8ff4470cab49f3354354dd39bf0459edc78e5ea50cd72c3918d0bf`. Sau khi cài Violet Orbit, SHA-256 là `9bed0981505ad613fcbcb03a3a1cbf0ecd83663e7d1c30ef222c88af9ef72b26`. Sau khôi phục, SHA-256 trở về giá trị gốc.

### Chẩn đoán truy cập trực tiếp

Kiểm chứng ngày 22/12/2026 trên Redmi K50 Ultra với Android 15 (API 35), HyperOS `OS3.0.4.0.VLFCNXM`, Shizuku `13.6.0.r1086.2650830c` và SELinux `Enforcing`. Trong **Cài đặt → Shizuku**, chọn **Tạo tệp thử Shizuku**, sau đó sao lưu, cài mẫu và khôi phục. Ứng dụng báo UID `2000`. `sha256sum` trên máy tính xác nhận hash kể trên theo thứ tự gốc → Violet Orbit → gốc tại `Download/LunarMod-Shizuku-2ba6a9ea-e2ca-4f76-9052-c43a1ded223c/resource.webp`. Đã đối chiếu SHA-256 khi sao chép và di chuyển bản sao, rồi kiểm tra bản sao đã bị xóa và tệp chính vẫn giữ hash gốc. `dumpsys activity permissions` chỉ ghi nhận quyền SAF cũ của LunarMod tại thư mục anh em `Download/LunarMod-Access-Test-20261222`, với phạm vi cấp theo URI đó.

Lượt đầu, API `Environment.getExternalStoragePublicDirectory()` gọi phần tra cứu volume có xác thực danh tính gói và trả `callingPackage does not match UID` trong UserService. Lượt đã kiểm chứng sử dụng trực tiếp thư mục Download của bộ nhớ chia sẻ hồ sơ chính, sau khi xác thực UID và hồ sơ. Bằng chứng thực nghiệm áp dụng cho chính thư mục thử do dịch vụ tạo trên cấu hình thiết bị này.

- `EACCES` hoặc `EPERM` cho biết thao tác cụ thể của UID dịch vụ bị từ chối. Chỉ kết luận SELinux nếu có bản ghi `avc: denied` khớp tiến trình, đối tượng và thời điểm. `getenforce` cho biết chế độ chính sách đang chạy. [SELinux trên Android](https://source.android.com/docs/security/features/selinux)
- Scoped Storage và hạn chế của trình chọn SAF áp dụng theo API và danh tính tiến trình. Một lỗi từ `DocumentsContract` thuộc luồng URI SAF. Luồng trực tiếp chỉ mở tệp trong thư mục mẫu chia sẻ và vẫn chịu chính sách hệ điều hành. Phạm vi thư mục ứng dụng khác nằm ngoài thí nghiệm. [Các giới hạn lưu trữ Android](https://developer.android.com/about/versions/11/privacy/storage)
- `ENOENT` cho biết thiếu tệp hoặc thư mục thử. Mất Binder, UID sai, hash sai và sai định dạng tệp được báo riêng và cần kiểm tra lần lượt trạng thái Shizuku, cấu hình đích và implementation.
