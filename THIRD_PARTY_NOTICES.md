# Thông báo mã nguồn bên thứ ba (Third-Party Notices)

Tài liệu này ghi rõ nguồn gốc và giấy phép của các thư viện/thuật toán giải nén được sử dụng trong `LunarMod` theo quy định tại `AGENTS.md`:

## 1. Zstandard JNI (`com.github.luben:zstd-jni:1.5.7-10`)
- Nguồn: https://github.com/luben/zstd-jni
- Giấy phép: **BSD-2-Clause** (bọc thư viện Facebook Zstandard theo giấy phép BSD-3-Clause).
- Mục đích: giải nén và nén lại các tệp khung chuẩn RFC 8878 (`heroSkin.bytes`, `AssetRef`, `ActorInfo`, `Actions`, `languageMap*.txt`).

## 2. XZ for Java (`org.tukaani:xz:1.10`)
- Nguồn: https://tukaani.org/xz/java.html
- Giấy phép: **0BSD / Public Domain**.
- Mục đích: giải nén `EncodedHeader` LZMA1 bên trong kho lưu trữ 7z không mã hóa (`assets/game_resources.png`).

## 3. Bộ giải nén Oodle Leviathan / Kraken (`core/resource-kit/.../oodle/OodleDecompressor.kt`)
- Nguồn tham chiếu: chuyển dịch sang Kotlin thuần từ dự án nguồn mở `oozextract` (`https://github.com/lvlvllvlvllvlvl/oozextract`, công bố MIT) vốn được chuyển dịch từ `zao/ooz` và `powzix/ooz` (`https://github.com/powzix/ooz`, giấy phép **GNU GPL-3.0**).
- **Lưu ý giấy phép:** do nguồn gốc thượng nguồn `powzix/ooz` mang giấy phép **GPL-3.0**, mọi bản phát hành phân phối công khai có kèm `OodleDecompressor.kt` cần tuân thủ điều khoản GPL-3.0 tương ứng (hoặc thay bằng bộ giải nén có giấy phép khác nếu cần phân phối phi-GPL).
- Mục đích: giải nén luồng nén không mã hóa (method `0x22` — Oodle Leviathan) trong `assets/game_resources.png` đọc từ APK công khai đã cài đặt trên thiết bị của người dùng. Không giải mã hay phá khóa bất kỳ dữ liệu mã hóa nào.

## 4. Shizuku API và Provider (`dev.rikka.shizuku:api`, `dev.rikka.shizuku:provider` phiên bản `13.1.5`)
- Giấy phép MIT và mã nguồn từ [Shizuku API](https://github.com/RikkaApps/Shizuku-API/blob/master/LICENSE).
- LunarMod dùng API để xin quyền và chuyển dữ liệu mẫu qua các file descriptor do LunarMod mở sẵn.
