# Đặc tả và checklist Phase 0

Ngày kiểm tra môi trường: 2026-12-02 (Asia/Bangkok). Đây là phạm vi nghiên cứu, không phải đặc tả sản phẩm.

## Phạm vi

1. P0-A: kiểm tra thông tin công khai về đối thủ, xếp hạng mức chứng cứ.
2. P0-B: lập ma trận Android, ranh giới quyền lưu trữ; tạo PoC storage trên sandbox.
3. P0-C: nghiên cứu loại tài nguyên; đặc tả gói JSON versioned và fixtures synthetic.
4. P0-D: engine Kotlin/JVM tối giản: parse/validate/integrity, staging, backup, thay thế, verify, restore, rollback, recovery.
5. P0-E: kiểm thử tự động tối thiểu T01–T20; Phase 0.1 bổ sung T21 để xác minh recovery retry còn giữ backup; báo cáo chỉ dựa trên lần chạy thật.
6. P0-F: đánh giá yêu cầu Play, sở hữu trí tuệ, nhà phát hành, quảng cáo, nội dung từ xa và quyền riêng tư.
7. Kiểm toán G01–G10 và lập báo cáo cuối.

## Checklist vận hành

- [x] Kiểm tra Git, JDK, Gradle, Kotlin, SDK, ADB, emulator và thiết bị.
- [x] Tạo AGENTS.md và khung tài liệu.
- [x] P0-A nghiên cứu cạnh tranh, phân loại evidence; APK internals vẫn unverified.
- [x] P0-B ma trận tương thích và storage PoC trong app-private sandbox.
- [x] P0-C đặc tả gói và fixtures synthetic valid/invalid.
- [x] P0-D triển khai engine Kotlin/JVM độc lập UI, journal, backup/restore/rollback.
- [x] P0-E 23 JVM tests + 1 Android instrumentation test chạy PASS; lưu logs và benchmark.
- [x] P0-F đánh giá Play, IP, publisher authorization, ads, R2, privacy; kết quả approval/authorization còn blocked.
- [x] Kiểm toán gate, cập nhật FINAL_REPORT.md.

## Bằng chứng môi trường ban đầu

- Git for Windows: 2.45.2.windows.1.
- JDK được chọn cho PoC: OpenJDK 21.0.11 LTS (`C:\Program Files\Java\jdk-21.0.11`). Android Studio JBR riêng: OpenJDK 25.0.3.
- Gradle và `kotlinc` không có trên PATH lúc kiểm tra; Gradle Wrapper 8.14.3 được tạo trong PoC, Kotlin compiler plugin 2.2.21 được resolve bởi Gradle.
- Android SDK: `C:\Users\84387\AppData\Local\Android\Sdk`; platforms `android-36` (cài trong quá trình nghiên cứu) và `android-37`; Build Tools `35.0.0` và `36.0.0`; system image Android 34 Google APIs x86_64 có sẵn.
- ADB: 37.0.1-15733141.
- Emulator: 37.2.12.0.
- AVD: Pixel_8_API_34.
- `adb devices -l` ban đầu không có thiết bị kết nối; emulator Pixel_8_API_34 được khởi động, system image/API 34, Android 14; instrumentation completed.
- Repository trống, chưa có commit; remote origin trỏ tới URL do người dùng cung cấp.

Các phiên bản trên là quan sát môi trường tại thời điểm ghi, không phải yêu cầu tối thiểu hay tuyên bố tương thích sản phẩm.
