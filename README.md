# LunarMod

LunarMod là ứng dụng Android xem trước và quản lý gói tài nguyên mẫu trong bộ nhớ riêng. Bản Phase 1 có danh mục ngoại tuyến với 12 hình tự tạo, ba gói có thể cài, thư viện và tùy chọn giao diện. Quyền tích hợp trò chơi, quyền phân phối tài nguyên trò chơi và xét duyệt phát hành vẫn đang mở.

## Chạy ứng dụng

Dùng JDK 21, Android SDK Platform 36 và Build Tools 35.0.0. Lần cấu hình đầu cần tải các phụ thuộc. Cấu hình biên dịch ứng dụng dùng Java/Kotlin 17.

```powershell
.\gradlew.bat :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.lunarmod.app/.MainActivity
```

Mở Danh mục, chọn **Quỹ đạo Tím**, **Sườn Ngọc** hoặc **Tín hiệu Hổ Phách** và cài gói. Trong Thư viện, mở mục đã cài để xem kết quả, khôi phục bản gốc hoặc xóa mục sau khi khôi phục.

## Kiểm thử và bằng chứng

```powershell
.\gradlew.bat :app:lintDebug :app:testDebugUnitTest :app:connectedDebugAndroidTest
.\gradlew.bat -p experiments/asset-engine-poc test
.\gradlew.bat -p experiments/storage-poc connectedDebugAndroidTest
```

Xem [báo cáo Phase 1](docs/phase-1/FINAL_REPORT.md) và [kết quả Phase 0.1](docs/phase-0/PHASE_0_1_REVIEW.md).
