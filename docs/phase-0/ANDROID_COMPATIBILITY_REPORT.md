# Báo cáo Android storage và tương thích (P0-B)

Tra cứu: 2026-12-02. Ma trận nói về API và đường lưu trữ tổng quát; không chứng minh quyền sửa dữ liệu ứng dụng/game khác.

## Mô hình quyền truy cập

1. **Sandbox ứng dụng:** `filesDir`/`cacheDir` do UID ứng dụng sở hữu; app khác không thể đọc bình thường. Đây là vị trí mặc định cho package, journal và backup nội bộ.
2. **App-specific external:** `getExternalFilesDir()` không cần quyền storage từ API 19 trở lên; removable volume có thể không sẵn có; dữ liệu bị xóa khi gỡ app. Không cấp quyền truy cập thư mục riêng của app khác.
3. **Shared storage / scoped storage:** từ Android 10/API 29 scoped storage mặc định với target API 29+. Android 11/API 30 enforce cho target 30+; `WRITE_EXTERNAL_STORAGE` không mở rộng quyền app target 30+.
4. **SAF:** `ACTION_OPEN_DOCUMENT`/`ACTION_OPEN_DOCUMENT_TREE` để người dùng chọn file/thư mục, không cần quyền storage tổng quát. Dùng URI và grant, không coi URI như path. Provider/cloud/removable có thể lỗi. Android giới hạn các vùng như `Android/data`/`Android/obb` trong picker; SAF không mở private app data.
5. **File API / ContentResolver:** `java.io.File` chỉ hoạt động khi process đã có filesystem permission; path không vượt sandbox. Với `content://`, dùng ContentResolver và persisted URI permission.
6. **MediaStore:** media do chính app tạo có thể đọc/sửa trên Android 10+ không cần storage permission. Dữ liệu không-media và downloads của app khác theo SAF.
7. **MANAGE_EXTERNAL_STORAGE:** special access API 30+, cho phần lớn shared storage nhưng vẫn không mở private app-specific directories trong `Android/data`. Google Play chỉ cho phép trường hợp core functionality phù hợp, yêu cầu declaration/review và chứng minh SAF/MediaStore không đủ.
8. **Permission lifecycle:** runtime permissions có thể bị từ chối, tự thu hồi theo app hibernation, hoặc bị thu hồi trong Settings. Kiểm tra quyền ngay trước operation; xử lý SecurityException/ENOENT/I/O errors và cho phép retry.
9. **ADB / Shizuku:** ADB là development/test channel qua host đã được người dùng chấp thuận; không phải API sản phẩm bảo đảm cho mọi user. Shizuku chia sẻ API/shell privilege qua service do ADB/root khởi chạy; quyền backend có giới hạn/khác nhau theo Android, cần user khởi động/cấp quyền, không vượt policy hay authorization của app owner. Không dùng để chạm game trong PoC.
10. **OEM variation:** removable storage, SAF provider, storage pressure, process death, filesystem semantics, vendor permission UI và power management khác nhau. Cần ma trận thiết bị; emulator không thay QA OEM.

## Ma trận API

| Android | API | Hệ quả lưu trữ / permission | Trạng thái nghiên cứu |
|---|---:|---|---|
| Android 4.4–5.1 | 19–22 | App-specific external không cần storage permission; SAF khả dụng. | Legacy baseline; không ưu tiên. |
| Android 6–9 | 23–28 | Dangerous permission runtime từ API 23; shared storage tùy quyền; SAF khả dụng. | User-picked access khả thi; cần QA. |
| Android 10 | 29 | Scoped storage bắt đầu; legacy opt-out chỉ transitional. | Không dựa vào opt-out. |
| Android 11–12L | 30–32 | Scoped storage enforced cho target 30+; MANAGE_EXTERNAL_STORAGE giới hạn; SAF không mở app-private dirs. | Ưu tiên internal sandbox/SAF. |
| Android 13–15 | 33–35 | Media permissions tách; SAF/Photo Picker; hibernation/revocation cần xử lý. | Ưu tiên internal sandbox/SAF, test OEM. |
| Android 16 | 36 | Stable current release theo Android docs; Google Play từ 31-08-2026 yêu cầu API 36+ cho app mới/cập nhật. | Baseline target dự kiến cho kế hoạch Play, vẫn cần test device. |
| SDK API 37 cài trên máy | 37 | Máy nghiên cứu có platform 37 nhưng nguồn Android xác nhận API36 stable tại lúc tra cứu. Không xem 37 là stable target từ bằng chứng hiện có. | Không dùng để kết luận sản phẩm. |

**Min SDK của Android PoC hiện tại: 26 (Android 8.0).** Shared Asset Engine sử dụng `java.nio.file` APIs; API 23–25 chưa được kiểm chứng và PoC không còn khai báo minSdk 23. Đây không phải quyết định minSdk sản phẩm. Hỗ trợ thương mại cần dựa trên tập thiết bị mục tiêu, policy và QA.

## OS permission khác publisher authorization

OS chỉ cho process quyền đối với tệp theo UID, URI grant hoặc special access. Điều này không cấp quyền hợp đồng/bản quyền để sửa, phân phối hoặc khai thác tài nguyên game. Google Play cấm truy cập/can thiệp trái phép vào app khác; EULA Arena of Valor công khai cấm mod/add-on không được phép và sửa nội dung nếu không được phép. Cần văn bản ủy quyền trước mọi thử nghiệm trên game thật.

## PoC và lệnh tái lập

- JVM package/storage tests: `experiments/asset-engine-poc/`.
- Android proof target: `experiments/storage-poc/`, source set biên dịch trực tiếp `AssetEngine.kt` từ `experiments/asset-engine-poc/src/main/kotlin`; instrumentation gọi engine trên `context.filesDir` của app riêng.
- Host sandbox synthetic: `experiments/sandbox-target/`.
- Lệnh Android: `experiments/asset-engine-poc/gradlew.bat -p experiments/storage-poc connectedDebugAndroidTest --no-daemon`.
- Kết quả Phase 0.1: **3/3 instrumentation tests PASS** trên Pixel 8 API34 emulator (Android 14): storage smoke, engine apply/verify/restore/recovery, và synthetic package benchmark 10/50/100 MiB. Không có Android phone vật lý trong môi trường này.

## Nguồn chính thức

- Android [storage overview](https://developer.android.com/training/data-storage), [app-specific files](https://developer.android.com/training/data-storage/app-specific), [SAF](https://developer.android.com/training/data-storage/shared/documents-files), [MediaStore](https://developer.android.com/training/data-storage/shared/media), [all-files access](https://developer.android.com/training/data-storage/manage-all-files): truy cập 2026-12-02.
- Android [runtime permissions](https://developer.android.com/training/permissions/requesting), [app compatibility](https://developer.android.com/guide/app-compatibility), [Play target API requirements](https://developer.android.com/google/play/requirements/target-sdk): truy cập 2026-12-02.
- Shizuku [project docs](https://github.com/RikkaApps/Shizuku), [API](https://github.com/RikkaApps/Shizuku-API): truy cập 2026-12-02. Primary maintainer docs.
- Android [ADB documentation](https://developer.android.com/tools/adb): truy cập 2026-12-02.
- [Arena of Valor EULA](https://www.arenaofvalor.com/terms/en.html), mục 7–8; Google Play [Device and Network Abuse](https://support.google.com/googleplay/android-developer/answer/16559646): truy cập 2026-12-02.

## Kết luận

Shared Asset Engine thực thi được trong app-owned storage trên API34 emulator. Truy cập dữ liệu app khác không phát sinh chỉ từ storage permission và bị giới hạn đáng kể trên Android hiện đại. Kết quả không xác lập đường tích hợp hợp lệ với Liên Quân Mobile. API 23–25 và thiết bị thật chưa được kiểm thử.
