# Phase 4 tiếp nối — kiểm tra đích và phụ thuộc Nakroth

Ngày 26/12/2026 (UTC+07). Nhánh `phase-4/game-resource-integration`, mốc trước triển khai `9d81fd6`. [Báo cáo mốc trước](GAME_RESOURCE_INTEGRATION.md).

## Kiểm toán implementation

| Thành phần | Điều kiện và thay đổi |
| --- | --- |
| Nhận diện đích | Package Manager xác định `com.garena.game.kgvn` và versionCode đầy đủ. Phiên chỉ đọc liệt kê `Resources` và `Extra` rồi đọc tối đa 128 B cho mỗi `version.txt`. APK version, thư mục Resources và patch trong marker là các giá trị riêng. |
| Ánh xạ đường dẫn | Payload giữ nguyên path tương đối dưới `Resources/<version>/` hoặc `Extra/<dlc>/`. `GAME_TARGET` đối chiếu package, root, marker và các thư mục Extra được pack khai báo. Tệp nền được đối chiếu bằng hash khi có hồ sơ. Hệ thống giữ path và chữ hoa/thường của ZIP khi thao tác. |
| Backend | `GAME_INFO` và `GAME_CHECK` dùng phiên chỉ đọc của installer. WADB là kênh gọi cầu debug. Khi đọc được đích bằng Shizuku, log ghi backend và UID thực thi. Lỗi mở đích giữ `controlLayer`, `errorCategory` và errno khi có. SAF, quyền dịch vụ Shizuku/Root và khả năng ghi của Android được đối chiếu riêng. |
| Xác minh quyền sửa | `GameResourceProfile` là cấu hình đích được duyệt, ghim tham chiếu quyền với build, SHA của marker, archive, tệp gốc và phụ thuộc vật lý. `GAME_AUTHORIZATION` trình bày kết quả này riêng với `GAME_TARGET`. Trình cài dùng hồ sơ ở trước bước ghi. Danh sách hồ sơ production vắng vì chưa có bằng chứng quyền sửa đích game. |
| Kiểm tra gói và phụ thuộc | Giữ cổng cấu trúc, manifest, CRC32 và SHA-256 của checker. Bộ đọc ActorInfo dùng central directory cho nested ZIP64 cỡ nhỏ trong gói thật và kiểm size, CRC, giới hạn từng mục và tổng metadata. Kết quả so cấu hình được ghi riêng với kiểm tra phụ thuộc vật lý đã được duyệt. |
| Giao dịch | Dùng stage, backup, đọc lại và khôi phục của installer hiện có. Ledger hỏng chặn giao dịch, lần lưu thay thế ledger nguyên tử. Khi tệp chồng lấn cùng scope, khôi phục lớp mới trước. Với game, kiểm lại marker/client sau đọc lại và trước rollback để giữ backup nếu game vừa đổi build hoặc patch. |

Quyền backend cho biết tiến trình được phép thực hiện thao tác nào qua Android. Quyền sửa tài nguyên của nhà phát hành là điều kiện riêng cho giao dịch game. Hồ sơ ghi là cơ chế của LunarMod để thực hiện điều kiện này trên từng build và gói, cùng các kiểm tra kỹ thuật. Các nguồn công khai truy cập ngày 26/12/2026 vẫn liệt kê can thiệp mod skin và yêu cầu sử dụng kênh client được phép. [Quy định Garena](https://lienquan.garena.vn/cac-hanh-vi-bi-xu-phat-va-thoi-han-khoa/) · [Thông báo về client](https://lienquan.garena.vn/thong-bao-ve-viec-xu-ly-client-khong-chinh-thuc-tai-viet-nam/) · [Android storage](https://developer.android.com/about/versions/11/privacy/storage) · [Shizuku](https://shizuku.rikka.app/guide/setup/).

## Mẫu thật và trạng thái phụ thuộc

Redmi K50 Ultra `22081212C`, API 35, HyperOS `OS3.0.4.0.VLFCNXM`. ADB Wireless Debugging UID 2000 đọc client `1.64.1.14` / `181013064`, marker `1.64.1.15|1823833` SHA-256 `1dcaa4c07018316f4dab8de6b38189d8003ce7c8d60a4a336e8ab5e33a6e341e` và thư mục `Extra/2022.V3`. `filelist.json` ở cây gốc khai báo patch `1.64.1.15`.

ZIP Nakroth `15009` SHA-256 `ad0808369c9ba823697f6fa8a6bfa0f28e65344fd3c1c55c820d2a43ec36582e` có hai tệp cấu hình. Baseline trên Redmi khớp hash bản nghiên cứu.

| Đường dẫn | SHA-256 trước khi thử trên thiết bị |
| --- | --- |
| `Resources/1.64.1/AssetRefs/Hero/150_AssetRef.bytes` | `e61bfd8a2876414bd7a55f892bd61089285afde366d95b3c8391acade5122865` |
| `Resources/1.64.1/Prefab_Characters/Actor_150_Infos.pkg.bytes` | `c61431d2f7a7d01f95acb2917e03c9763da39fdae532615c70e6042e1539a57c` |

| Nhóm | Đã xác minh và phần còn thiếu |
| --- | --- |
| Model | ActorInfo có các khóa prefab/LOD và lobby của slot đích. Cần catalog cùng patch hoặc bảng object có quyền phân tích để nối chính xác key tới mesh trong bundle. |
| Texture, vật liệu | ZIP chỉ mang metadata. Các bundle battle/show và biến thể được chọn theo tên để kiểm bằng parser chuẩn. Metadata object của 7 mẫu ở DLC đều bị chặn, nên chưa lập được danh sách texture hoặc material bắt buộc. |
| Animation | Các tệp cấu hình chứa khóa prefab, bao gồm `Prefab_Characters/Prefab_Hero/150_HanXin/15010_HanXin_LOD1` ở vị trí tham chiếu đã đổi. Chưa đối chiếu đối tượng animation và các phụ thuộc ngoài bundle theo từng prefab. |
| Effect | Hai tệp overlay có 71 khóa hiệu ứng mới và 148 khóa sẵn có xuất hiện ở vị trí tham chiếu đã thay đổi. Đối chiếu 79 khóa từ Lab với 95 khóa trong `skill_commoneffect4.assetbundle.manifest` cho 0 kết quả khớp nguyên văn hoặc bỏ qua hoa thường. Phạm vi kiểm gồm một manifest. |
| Audio | Các bảng stock trên Redmi cho thấy 7 event và 3 tên bank của Skin ID 15009. Qua Shizuku, tìm thấy 5 tệp mang đúng tên bank ở `Extra/2022.V3/Sound_DLC/Android`, gồm SFX và các bản tiếng Việt, tiếng Anh của VO và Show. Overlay chứa 0 bundle hoặc tệp audio. Chưa xác minh event → media và game nạp media. |

Bảy bundle ứng viên đã sao chép chỉ đọc từ Redmi. UnityPy 1.25.4 nhận header `UnityFS` và báo bảo vệ với cả bảy. Tệp evidence lưu path, kích thước, SHA và trạng thái loader. [Kiểm tra bundle](../../evidence/phase-4/redmi-nakroth-dlc-2026-12-26.tsv) · [Đối chiếu metadata bằng JVM](../../evidence/phase-4/nakroth-reference-diff-2026-12-26.txt).

## Kết quả backend trên Redmi

| Backend | Thao tác và kết quả |
| --- | --- |
| ADB | Wireless Debugging xác thực với thiết bị, shell UID 2000 đọc cây game và băm marker, hai tệp gốc, năm bank âm thanh. `GAME_INFO` qua backend `WIRELESS_ADB` gọi cùng lớp kiểm kê với executor Shizuku UID 2000. |
| Shizuku | Quyền app sẵn có, dịch vụ chạy UID 2000. APK debug đọc version, marker, Extra, hai tệp gốc và bảng âm thanh. `GAME_CHECK` trả về `packageVerified=true`, `canInstall=false` và `GAME_AUTHORIZATION BLOCKING`. |
| SAF | `GAME_INFO` trả `SCOPED_STORAGE` với cây `Android/data`. Tree URI đã được cấp cho đích riêng nằm ngoài cây game. Android 15 áp dụng giới hạn chọn `Android/data` qua `ACTION_OPEN_DOCUMENT_TREE`. |
| Root | `GAME_INFO` trả `PERMISSION` do dịch vụ chạy UID 2000 và chưa có phiên Root UID 0 được cấp. |

`run-as com.lunarmod.app ls` trên cây game trả `Permission denied` (`ACCESS_DENIED`). `getenforce` trả `Enforcing`, chưa có audit record quy lỗi cho SELinux. Cổng `GAME_AUTHORIZATION` do LunarMod thực thi riêng với các kết quả backend. SHA marker và hai tệp gốc sau kiểm tra khớp baseline. [Logcat và SHA-256 trên Redmi](../../evidence/phase-4/redmi-runtime-continuation-2026-12-26.txt).

## Giao dịch tại đích được phép

Trên Android API 34 emulator, cấp quyền SAF qua DocumentsUI cho thư mục kiểm thử riêng của LunarMod trong `Documents`. Dùng cùng ZIP Nakroth và hai bản sao tệp stock lấy từ Redmi. Giao dịch `tx-10503a77-e` sao lưu 2/2 tệp, cài 2/2, đọc lại khớp SHA-256 của payload, rồi khôi phục 2/2 với SHA-256 khớp baseline. `INSTALL_VERIFIED` và `RESTORE_VERIFIED` đạt VERIFIED tại đích SAF này. [Logcat và SHA-256 giao dịch](../../evidence/phase-4/emulator-saf-real-nakroth-2026-12-26.txt).

## Tiêu chí nghiệm thu trên đích game

| Tiêu chí | Trạng thái | Bằng chứng |
| --- | --- | --- |
| `ACCESS_VERIFIED` | VERIFIED | ADB và Shizuku UID 2000 đọc trực tiếp Redmi. Phạm vi kết quả là quyền đọc qua hai backend. |
| `RESOURCE_MAPPING_VERIFIED` | VERIFIED | `GAME_TARGET OK`, marker `1.64.1.15\|1823833`, DLC `Extra/2022.V3` và hai đường dẫn overlay khớp baseline trên thiết bị. |
| `PACKAGE_VERIFIED` | VERIFIED | ZIP thật có đúng hai mục hợp lệ, CRC32 2/2 và SHA-256 khớp sau truyền. |
| `DEPENDENCIES_VERIFIED` | PARTIAL | Đã đối chiếu 71 khóa mới, 148 khóa ở vị trí thay đổi và năm bank. Cần catalog hoặc thông tin object được phép sử dụng để lập ánh xạ vật lý cho model, texture, animation, effect và event âm thanh. |
| `INSTALL_VERIFIED` | BLOCKED | `GAME_AUTHORIZATION BLOCKING`. Chưa có quyền sửa đích game cho bản client và gói này. |
| `GAME_COMPATIBILITY_VERIFIED` | BLOCKED | Cần đích game được phép và bằng chứng runtime game nạp tài nguyên. |
| `RESTORE_VERIFIED` | BLOCKED | Đích game chưa có giao dịch được phép. JVM dùng hai tệp thật kiểm tra backup, khôi phục byte gốc, thứ tự gói chồng lấn và bảo toàn backup khi marker đổi giữa giao dịch. |

Build debug và lint hoàn tất, lint có 0 lỗi và 51 cảnh báo. App JVM qua 34 bài, Resource Kit qua 19 bài (6 bài đối chiếu mẫu thực). APK debug xác minh chữ ký v2 và cài thành công trên Redmi. Tệp `app/build/outputs/apk/debug/app-debug.apk` dài 29.152.172 byte, SHA-256 `b78d1283b948eb3153be190de52afb885bd57e15234a964dddc8bf95b5ab2f0e`.

## Tái lập

```powershell
# $apk là split_assetpack.apk đã đọc qua Package Manager trên Redmi.
# $resourceTree là bản sao tệp nền với layout Resources/ và Extra/ giữ nguyên.
.\gradlew.bat --no-parallel --max-workers=2 '-Dlunarmod.verifyLocalSamples=true' "-Dlunarmod.localApkPath=$apk" "-Dlunarmod.localResourceTree=$resourceTree" :app:assembleDebug :app:testDebugUnitTest :core:resource-kit:test :app:lintDebug

$activity = 'com.lunarmod.app/.feature.installer.AdbPackageInstallerActivity'
adb -s $device shell am start -W -n $activity --es operation GAME_INFO --es backend SHIZUKU
# $zip và $dict là file đọc được từ app, đã đối chiếu SHA-256 sau khi truyền.
adb -s $device shell am start -W -n $activity --es operation GAME_CHECK --es backend SHIZUKU --es zipPath $zip --es zstdDictionaryPath $dict --ei skinId 15009
adb -s $device logcat -d -s 'LunarModAdbInstaller:V' 'AndroidRuntime:E' '*:S'
```
