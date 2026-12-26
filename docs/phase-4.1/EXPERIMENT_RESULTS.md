# Kết quả thử nghiệm Phase 4.1

Ngày 27/12/2026 (UTC+07). Tái sử dụng bản sao đọc từ Redmi K50 Ultra ở Phase 4 và split APK Liên Quân VN `1.64.1.14`. Marker tài nguyên `1.64.1.15|1823833`, DLC `2022.V3`. [Nguồn baseline](../../evidence/phase-4/redmi-runtime-continuation-2026-12-26.txt).

| Mẫu | Kết quả |
| --- | --- |
| Nakroth 15000 → 15009, bản sao Redmi | Sinh `REFERENCE_ONLY` gồm 8 tệp và 232 mục semantic diff. Đồ thị có 230 node, 229 cạnh. 228 node logic cần thêm evidence object hoặc mapping. Hai lần build cùng SHA-256 `54f8056fbb3bd4498a04e0b0390cb4b2243876959dc09df24dd6f6447fd7e5fa`, JSON giống nhau và SHA tệp nguồn vẫn khớp. [Evidence JSON](../../evidence/phase-4.1/nakroth-redmi-reference.json). |
| Model, texture, material, animation, effect và nhiều bank của fixture dự án | Test cung cấp catalog và fingerprint từng tệp, kiểm đủ cạnh, 10 node resolve trong phạm vi fixture. Cùng pipeline phân loại đủ bốn dạng gói. `FULL_RESOURCE_PACKAGE` ở đây là kết quả kiểm hợp đồng đóng gói với dữ liệu authored. [Evidence JSON](../../evidence/phase-4.1/authored-fixture.json). |
| ZIP authored để tái lập | Gói reference có cấu hình BinaryX tự tạo và manifest, payload CRC32 hợp lệ. SHA-256 `ec16ca57055a053eebc89ad9cf426a5244bb4c67942b56548e0aeae0c37c9e4a`. [ZIP mẫu](../../evidence/phase-4.1/lunarmod-authored-reference.zip). |
| Đối chiếu Sound Databin Redmi | `BattleBank` có 1.965 row và `LobbyBank` có 901 row. Mọi row trong hai file có count 1. Ba khóa Nakroth là `1500920`, `1500921` và `1500900`. Do vậy fixture nhiều bank kiểm được nhiều row và nhiều tệp. Chưa có cấu trúc đọc đã kiểm chứng cho row count > 1. [Evidence JSON](../../evidence/phase-4.1/redmi-bank-rows.json). |
| Studio → SAF → App trên giả lập API 34 | Studio nhập ZIP fixture từ DocumentsUI, dựng đồ thị, hiển thị diff và xuất ZIP, `catalog.json`, `dependency-evidence.json`. Đọc lại thấy ZIP khớp SHA-256 ở hai JSON, từng mục đúng CRC32 và SHA-256. App chạy `CHECK` và trả `packageVerified=true canInstall=false` với `DEPENDENCIES BLOCKING`. [Evidence Android](../../evidence/phase-4.1/studio-android-runtime.json). |

Archive Nakroth dùng cho đối chiếu tại chỗ. Các mẫu chứa dữ liệu game và dictionary nằm ngoài Git. ZIP mẫu trong Git do test tạo từ dữ liệu dự án.

## Tái lập

```powershell
# $gameApk: split_assetpack.apk đã đọc từ client có quyền.
# $resourceTree: bản sao Redmi với layout Resources/ và Extra/.
# $generationEvidence: thư mục xuất JSON và fixture không chứa dữ liệu game.
.\gradlew.bat --no-parallel --max-workers=2 `
  '-Dlunarmod.verifyLocalSamples=true' "-Dlunarmod.localApkPath=$gameApk" `
  "-Dlunarmod.localResourceTree=$resourceTree" "-Dlunarmod.generationEvidenceDir=$generationEvidence" `
  :core:resource-kit:test :core:visual-catalog:test :studio:testDebugUnitTest :app:testDebugUnitTest `
  :studio:assembleDebug :app:assembleDebug :studio:lintDebug :app:lintDebug
```

Các test mẫu thật bên ngoài Git có điều kiện opt-in. Lượt kiểm chứng trên PC có đủ mẫu và không skip. Hai APK debug có chữ ký v2 hợp lệ. Unit test qua 64 bài gồm Resource Kit 23, Visual Catalog 3, Studio 4 và App 34. Lint có 0 lỗi, 3 cảnh báo Studio và 51 cảnh báo App.

| APK debug | Dung lượng (byte) | SHA-256 |
| --- | ---: | --- |
| `app/build/outputs/apk/debug/app-debug.apk` | 29.152.172 | `2b9d1144304ff5a58d81e565acd13ca6651afb87ab59f820795f22d6df0d83a7` |
| `studio/build/outputs/apk/debug/studio-debug.apk` | 15.617.414 | `a45b9fd5925561d8667ce5cd4a21c29a1b4181b919424d0f06021f10bbdf9f6f` |
