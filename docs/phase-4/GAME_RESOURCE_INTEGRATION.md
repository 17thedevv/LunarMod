# Phase 4 — Tích hợp tài nguyên Liên Quân Mobile VN

Đối chiếu ngày 24/12/2026 (UTC+07) trên Redmi K50 Ultra `22081212C`, Android 15 (API 35), HyperOS `OS3.0.4.0.VLFCNXM`. Mốc Git trước triển khai là `9611969`, trùng `origin/main` sau khi fetch. [Log thiết bị](../../evidence/phase-4/redmi-k50-api35.txt).

## Tài nguyên quan sát được

| Bằng chứng | Kết quả |
| --- | --- |
| **VERIFIED** · Package Manager | `com.garena.game.kgvn` từ `com.android.vending`. Client `1.64.1.14`, versionCode `181013064`. APK split nguồn trên điện thoại dài 122.675.287 B, SHA-256 `fe4dfbb69b0e0e6c368ef3e5e3637087d1b51615bfc8d432b02d37776a4755e6`, kiểm chữ ký bằng `apksigner` đạt. Listing dùng để đối chiếu định danh. [Google Play](https://play.google.com/store/apps/details?hl=vi&id=com.garena.game.kgvn) |
| **VERIFIED** · ADB TLS, UID 2000 | `Android/data/com.garena.game.kgvn/files/Resources/1.64.1/version.txt` chứa `1.64.1.15\|1823833`. Gốc tài nguyên `Resources/1.64.1` có `AssetRefs`, `Databin`, `Ages`, `Prefab_Characters`, `Languages`, `Sound` và `assetbundle`. Lượt đếm thấy 383 tệp trong nhánh `Resources/1.64.1/assetbundle`. |
| **VERIFIED** · ADB TLS, UID 2000 | `Extra/2022.V3` là thư mục duy nhất dưới `Extra` tại thời điểm đo. Có `assetbundle` (21.344 tệp), `Sound_DLC` (12.197 tệp), `Ages`, `Blueprint`, `Languages`, `ISPDiff` và `SceneExport`. Thư mục OBB của package trống và đường dẫn dưới `Android/media` trả `ENOENT`. |
| **VERIFIED** · Resource Kit trên split APK cùng bản | Giải nén Oodle 5 chunk. Đọc 523/3.457 tệp được chọn, kiểm CRC32 đến `version.txt` ở offset 248.941.065. Hồ sơ Nakroth `15009` thấy 33/33 tệp nền theo bộ lọc, 139 đường dẫn AssetRef, 5 nhóm gợi ý Databin âm thanh và 29 sự kiện âm thanh trong Actions. |
| **VERIFIED** · header trên Redmi | Bundle mẫu `106_xiaoqiao_battle_base_low.assetbundle` có magic `UnityFS` phiên bản 8. Hai bank trong `Extra/2022.V3/Sound_DLC/Android/Vietnamese` có magic `BKHD`. Mẫu `DLCConfig.bytes` và `DLCConfigRegion.bytes` có wrapper Zstandard tại offset 8, dùng dictionary ID `188962279`. Phần giải nén là MSES v7, kích thước lần lượt 12.648 B và 44.733 B. |
| **INFERRED** · quan hệ tài nguyên | `heroSkin.bytes` cung cấp bản ghi skin và khóa tên, `AssetRef` cung cấp đường dẫn logic, `ActorInfo` có cấu hình prefab/LOD, `Actions` chứa event/hiệu ứng, bảng âm thanh tham chiếu tới event và bank. Bundle và bank có mặt ở cây chính hoặc DLC tùy tệp. Đã thấy bundle giao diện theo ID `15009`, bundle Nakroth và `Actor_150_SimSkillActions.pkg.bytes` trong `Extra/2022.V3`. Cần đối chiếu tham chiếu nội bộ để chứng minh bundle đáp ứng một đường dẫn logic cụ thể. [Nghiên cứu Phase 3](../phase-3/RESOURCE_KIT_IMPLEMENTATION.md) |
| **UNVERIFIED** · quy tắc nạp | Chưa xác minh schema từng trường của `DLCConfig*`, thứ tự ưu tiên giữa `Resources` và `Extra`, tập tệp tối thiểu đủ để game nhận diện từng skin, cách tra ký hiệu trong manifest bundle hoặc hiệu ứng khi vào trận. Mô tả chính thức xác nhận có quản lý/tải riêng DLC. [Garena, bản cập nhật 08/07/2026](https://lienquan.garena.vn/chi-tiet-ban-cap-nhat-ngay-hoi-lien-quan-08-07-2026/) |
| **BLOCKED** · nội dung được bảo vệ | ZIP Edras có 36 member WinZip AES. Kiểm central directory và đối chiếu tên với split APK gốc xác nhận 19/36 đường dẫn có bản gốc, còn 17 đường dẫn nằm ngoài split. Các member có dấu `22 4A 67` được ghi nhận và giữ ở dạng byte gốc trong các mẫu, schema bên trong chưa xác minh. |

Gói Nakroth `LunarMod-15009-1.64.1-reference-trial.zip` chứa hai tệp thật đã biến đổi, `150_AssetRef.bytes` và `Actor_150_Infos.pkg.bytes`. Các bản nền trong lab khớp hash hai tệp đang có cùng đường dẫn trên Redmi. Đối chiếu trước đây cho thấy gói thay đổi tham chiếu hiệu ứng và cấu hình prefab, còn các tệp vật lý cung cấp mọi tham chiếu mới vẫn chưa được lập ánh xạ đầy đủ. `sound-sample.zip` là mẫu Databin 29 tệp, gồm năm tệp có dấu bảo vệ được bảo toàn. DN Turbo 18.5 là nguồn tham khảo cho luồng chọn gói, kiểm ZIP và tổ chức thư mục từ nghiên cứu trước. Hành vi nạp gói và khả năng game nhận diện skin vẫn **UNVERIFIED**. [Hồ sơ Phase 3](../phase-3/RESOURCE_KIT_IMPLEMENTATION.md), [listing DN Turbo](https://play.google.com/store/apps/details?hl=vi&id=com.modaov.turbogamebooster).

## Tích hợp và backend

`GameResourceTarget` dùng package ID và versionCode đầy đủ của client. Hồ sơ đã duyệt ghim SHA-256 của archive, tệp `version.txt`, danh sách tệp gốc được phép thay thế và phụ thuộc vật lý nằm ngoài gói. Đường dẫn ZIP được giữ nguyên dưới `Resources/<version>/` hoặc `Extra/<dlc>/`, tính từ gốc `Android/data/com.garena.game.kgvn/files` trên bộ nhớ chính. Hồ sơ gắn với phiên bản tài nguyên cụ thể nên `Extra/2019.V2` từ ví dụ cũ không được tự đổi tên sang `2022.V3`.

`UnifiedPackageInstaller` dùng lại kiểm tra cấu trúc và toàn vẹn của gói, staging, sao lưu và đối chiếu SHA-256 sau ghi, đăng ký giao dịch, khôi phục và hoàn tác. Nhánh Liên Quân chỉ thay thế các tệp gốc đã xác minh. Nó kiểm phụ thuộc và dấu phiên bản từ đích, rồi so hash bản sao lưu với tệp gốc đã duyệt trước khi ghi. Khôi phục đối chiếu phiên bản đang chạy, hash đích và bản sao lưu trước khi ghi lại. APK Phase 4 có danh sách hồ sơ ghi trống vì chủ dự án xác nhận chưa có tài liệu cho phép sửa thư mục game.

| Backend | Thao tác và kết quả trên Redmi |
| --- | --- |
| **SAF** | Yêu cầu cấp URI mới cho cây `Android/data/.../files` qua `ACTION_OPEN_DOCUMENT_TREE` trả `OS_PROTECTION / SCOPED_STORAGE` theo quy tắc Android trên API 35, target SDK 36. Truy vấn URI đã lưu tách grant đọc và ghi, kiểm khả năng liệt kê thực tế và đọc cờ hỗ trợ tạo tệp. [Tài liệu Android](https://developer.android.com/about/versions/11/privacy/storage) |
| **Shizuku 13.6.0.r1086.2650830c** | Dịch vụ UID 2000 liệt kê được gốc và thấy `Resources/1.64.1`, `Extra/2022.V3`. Thăm dò chỉ đọc và thăm dò thư mục Liên Quân không tạo tệp thử. [Shizuku API](https://github.com/RikkaApps/Shizuku-API) |
| **Wireless ADB 37.0.1** | Host ghép qua Wireless Debugging TLS. Shell UID 2000 đọc được ID client, thư mục, các header mẫu và hash. Cầu debug có quyền `DUMP` thực thi lệnh của LunarMod và chuyển truy cập tệp tới Shizuku UID 2000 với đích này. [Tài liệu ADB](https://developer.android.com/tools/adb) |
| **Root** | `BACKEND_ACCESS / PERMISSION`. Lệnh thăm dò gặp dịch vụ đang chạy UID 2000, thiết bị thử chưa cung cấp phiên UID 0. Chưa đo khả năng đọc hoặc ghi qua Root. |

`POLICY_DENIED` đã được kiểm với gốc container `Android/data`. `IMPLEMENTATION` đã được kiểm với đích có phân đoạn `..`. Lệnh `run-as com.lunarmod.app ls -ld /storage/emulated/0/Android/data/com.garena.game.kgvn/files` trả `Permission denied` nên ghi nhận `ACCESS_DENIED` cho lần truy cập trực tiếp đó. Hệ thống báo `Enforcing`; chưa có bản ghi audit khớp chính xác thao tác để gán `SELINUX`. Các nguồn trực tuyến trong báo cáo được truy cập ngày 24/12/2026.

## Tiêu chí nghiệm thu

| Mức | Kết quả và bằng chứng |
| --- | --- |
| `ACCESS_VERIFIED` | **Đạt cho đọc**. ADB TLS kiểm metadata và hash trên Redmi. Shizuku và cầu ADB liệt kê cây tài nguyên thật. |
| `PACKAGE_VERIFIED` | **Đạt** cho hai ZIP thực. Nakroth đạt 2/2 và mẫu Databin đạt 29/29 CRC32. SHA-256 ở Vault trùng archive nguồn. ZIP Edras bị chặn trước khi giải nén. |
| `INSTALL_VERIFIED` | **BLOCKED trên đích game**. Hai mẫu thật đều trả `packageVerified=true canInstall=false`. Kiểm thử JVM dùng gói Nakroth thực và bản gốc từ lab tại thư mục tạm của dự án, sao lưu hai tệp và đối chiếu đầy đủ sau cài. |
| `GAME_COMPATIBILITY_VERIFIED` | **BLOCKED**. Chưa có giao dịch được phép trên game và chưa quan sát client nạp overlay. |
| `RESTORE_VERIFIED` | **BLOCKED trên đích game**. Kiểm thử JVM hoàn nguyên hai SHA-256 gốc, chặn khôi phục khi versionCode thay đổi và giữ bản ghi cho lần thử lại. Bốn tệp đối chứng trên Redmi giữ nguyên SHA-256 sau lượt kiểm tra. |
| `BLOCKED` | Quyền sửa của chủ tài nguyên/đích game, gói đủ phụ thuộc vật lý cho kiểm thử game, grant SAF mới trong `Android/data`, phiên Root UID 0 và nội dung được bảo vệ trong mẫu Edras. |

## Tái lập

`app/build/outputs/apk/debug/app-debug.apk` dài 29.152.110 B, SHA-256 `6abe5b3e62d93249fd820061130fa1c6b306d92935148f743be126359cbf2adc`. APK đã xác minh chữ ký debug v2 và cài cập nhật trên Redmi.

```powershell
# $localApk là đường dẫn bản sao split_assetpack.apk đọc từ pm path trên Redmi.
.\gradlew.bat --no-parallel --max-workers=2 '-Dlunarmod.verifyLocalSamples=true' "-Dlunarmod.localApkPath=$localApk" :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :core:resource-kit:test

# $device là serial Wireless Debugging TLS từ adb devices -l.
$activity = 'com.lunarmod.app/.feature.installer.AdbPackageInstallerActivity'
$destination = 'Android/data/com.garena.game.kgvn/files'
adb -s $device shell am start -W -n $activity --es operation GAME_INFO
adb -s $device shell am start -W -n $activity --es operation PROBE --es backend SHIZUKU --es destination $destination
# $packPath là đường dẫn ZIP trong thư mục riêng của LunarMod sau khi đối chiếu SHA-256.
adb -s $device shell am start -W -n $activity --es operation GAME_CHECK --es backend SHIZUKU --es zipPath $packPath
adb -s $device logcat -d -s 'LunarModAdbInstaller:V' 'AndroidRuntime:E' '*:S'
```

`:app:testDebugUnitTest` đạt 34/34, `:core:resource-kit:test` đạt 18/18, gồm 5 test đối chiếu mẫu đã bật. `:app:lintDebug` đạt với 0 lỗi và 51 cảnh báo. APK gốc và các mẫu ZIP được giữ cục bộ.
