# Asset Editor — Kết quả xác minh

Ngày 28/12/2026. Audit baseline `bb465a094b62cd6484362d5c4f3ba05387668eb9`, chạy lại Unity trên checkpoint `43fafd3`. Profile đóng băng ở **UnityFS đọc được, Texture2D BC1 inline, một mip**. [Hướng dẫn prototype](STUDIO_ASSET_EDITOR_PROTOTYPE.md) · [AOV feasibility](AOV_FEASIBILITY_UPDATE.md) · [Evidence lượt kiểm](../../../evidence/asset-editor-validation/results.json).

| Cổng nghiệm thu | Trạng thái | Bằng chứng và phạm vi |
| --- | --- | --- |
| `ASSET_EDITOR_VERIFIED` | **VERIFIED** | Regression adapter chạy với mẫu Unity được phép. Chọn bằng `SerializedFile + PathID + class`, xuất và nhập PNG, ghi rồi mở lại. 146 object, chỉ target đổi bytes. Lượt trước đã kiểm GUI và renderer Blender từ output thực. |
| `UNITY_RUNTIME_VERIFIED` | **VERIFIED** | Unity Editor `2022.3.62f3` trên Windows/Direct3D 11 nạp và render cả ba bundle. Ảnh bản sửa đổi 3.700 pixel trên khung `256×256`. Ảnh restore trùng từng pixel và trùng cả SHA-256 PNG với bản gốc. [Log Unity](../../../evidence/asset-editor-validation/unity-runtime/editor.log) · [Kết quả probe](../../../evidence/asset-editor-validation/unity-runtime/unity-runtime.json) |
| `PACKAGE_GENERATION_VERIFIED` | **VERIFIED** | Studio build lại ZIP từ handoff thật, đối chiếu CRC, hồ sơ, SHA bundle gốc và bundle output. ZIP tái tạo khớp SHA-256 `5e316e5aeab9f51d08beb174a861b88054fab31e7f98e05ed5c4066055eb7041` của ZIP đã lưu qua SAF từ Studio. |
| `INSTALL_RESTORE_VERIFIED` | **VERIFIED** | Regression chính `UnifiedPackageInstaller` cài, verify và restore ZIP Studio thật trên filesystem thử có quyền. Test hiện tại cũng chạy đường rollback lỗi ghi. Giao dịch Redmi Shizuku với cùng SHA ZIP đã ghi ở baseline, có hash sau cài và restore. Lượt này xác minh lại filesystem fixture và artifact. [Giao dịch Redmi trước](../../../evidence/asset-editor-prototype/results.json) |
| `AOV_FORMAT_COMPATIBILITY_VERIFIED` | **BLOCKED** | Có tài liệu và 6 test nguồn upstream trên dữ liệu nhỏ, thiếu bundle AOV đọc được, quyền sử dụng và ánh xạ object cùng build `1.64.1.15`. [Bảng nguồn](AOV_FEASIBILITY_UPDATE.md) |
| `AOV_RUNTIME_COMPATIBILITY_VERIFIED` | **BLOCKED** | Thiếu bundle đã xác minh format và môi trường được phép quan sát client VN nạp payload và restore. [Blocker AOV](AOV_FEASIBILITY_UPDATE.md#mẫu-sử-dụng-được-và-quyết-định-tích-hợp) |

## Audit và sửa lỗi

| Hạng mục | Kết quả |
| --- | --- |
| Toàn vẹn object | Adapter so SHA raw của mọi object khác, so tập identity/type và bytes của các bundle member phụ. So pixel sau reopen với dữ liệu BC1 đã encode, ghi sai số với PNG nguồn do BC1 nén mất dữ liệu. |
| SerializedFile và PathID | Lookup theo tuple gồm tên SerializedFile, PathID và class. PathID trong hồ sơ mang dạng chuỗi để giữ nguyên số 64 bit. Test dùng PathID đúng với tên CAB sai đã bị từ chối. |
| Bảo toàn phụ thuộc | So `m_Container`, danh sách bundle dependency, preload và bảng external trước/sau. Handoff ZIP hẹp từ chối bundle cần thêm tài nguyên vật lý ngoài. Unity builtin resources được phân biệt với bundle phụ do người dùng phải cung cấp. Phép so bảo toàn trên fixture vẫn tách khỏi việc Unity runtime có thể nạp. |
| Ràng buộc SHA-256 | Studio chuẩn hóa đường đích và yêu cầu bản gốc do người dùng chọn khớp hash receipt. Gói phát hành có format ZIP tài nguyên thuần, nên hash của bản gốc không đi sang Installer từ receipt. Installer sao lưu và kiểm hash file thực đang có tại đích, còn phép thử sử dụng đích đã đối chiếu với baseline. Gói này không cấp quyền ghi đích game. |
| Hồ sơ và ZIP | Test mới tái hiện hồ sơ JSON có trường trùng vẫn được chấp nhận ở baseline. Code cũng thiếu đối chiếu CRC của hai entry handoff và cho phép thiếu hash ảnh hoặc giá trị byte BC1 vô lý. Đã sửa để từ chối các ca đó, kiểm UTF-8, kích thước thật của entry, metadata BC1 và stream trước khi build. Receipt là metadata cục bộ do công cụ sinh. SHA ràng buộc byte được chọn, còn tính đúng của nội dung object do adapter kiểm. [Receipt](../../../studio/src/main/java/com/lunarmod/studio/TextureEditReceipt.kt) · [Regression](../../../studio/src/test/java/com/lunarmod/studio/TextureOverlayTest.kt) |
| Rollback và restore | Kiểm lại luồng Installer hiện hữu với lỗi ghi giữa chừng, phát hiện output bị thay đổi và giao dịch ZIP Studio thật. Backup ban đầu vẫn tồn tại qua kiểm tra và restore. [Suite Installer](../../../app/src/test/java/com/lunarmod/app/UnifiedPackageInstallerTest.kt) |
| Dữ liệu ngoài profile | Adapter từ chối `.resS`, nhiều mip, format khác, PNG sai kích thước hoặc có alpha và đường dẫn không hợp lệ. Studio kiểm các trường có thể xác minh của handoff. Profile và Installer giữ nguyên phạm vi. |

## Kết quả Unity sau khi kích hoạt

Probe chạy lúc 00:48–00:51 (UTC+07:00) sau khi người dùng kích hoạt Unity Personal. `AssetBundle.LoadFromFile` và `LoadAsset<GameObject>` nạp `assets/aliengreyfinal/alienexport002.prefab` trong cả ba lượt. Mesh `Body` có 2.127 vertex và một submesh. `SkinnedMeshRenderer` dùng material `mat`, shader `Standard` và texture `Grey` (`DXT1/BC1`, `2048×2048`, một mip) tại `_MainTex` trong cả ba lượt. Probe kết thúc mã 0 với `LUNAR_TEXTURE_PROBE_RENDERED`. [Log lần chạy đạt](../../../evidence/asset-editor-validation/unity-runtime/editor.log) · [Log licensing trước khi kích hoạt](../../../evidence/asset-editor-validation/unity-editor.log)

| Đầu vào Unity | SHA-256 bundle | Ảnh Unity và số pixel khác bản gốc |
| --- | --- | --- |
| Bản gốc của lượt thử, đã chuẩn bị về BC1 inline | `72b6e1e66dbd1af3b541b111d028afab57cb7654e7e66f1141d499967ec52537` | [baseline.png](../../../evidence/asset-editor-validation/unity-runtime/baseline.png) |
| Bundle đã cài, đọc lại từ Redmi | `76730a22ee69540853b5f17e30a350f6ab1f5feca1f06a4dbf0d9d4a33f34a16` | [edited.png](../../../evidence/asset-editor-validation/unity-runtime/edited.png), 3.700 pixel khác |
| Bundle sau khôi phục, đọc lại từ Redmi | `72b6e1e66dbd1af3b541b111d028afab57cb7654e7e66f1141d499967ec52537` | [restored.png](../../../evidence/asset-editor-validation/unity-runtime/restored.png), 0 pixel khác |

SHA-256 của PNG và dữ liệu RGB có trong [JSON của probe](../../../evidence/asset-editor-validation/unity-runtime/unity-runtime.json). Ảnh được render bằng Unity từ prefab `alienprefab` dùng trong bộ test UnityDataTools © 2022 Unity Technologies, theo Unity Companion License. [Nguồn fixture](https://github.com/Unity-Technologies/UnityDataTools/blob/c611c175b295a8c1d394363f644d6610c415d7b0/TestCommon/Data/LegacyFormats/AssetBundles/alienprefab) · [Giấy phép](https://github.com/Unity-Technologies/UnityDataTools/blob/v2.7.0/LICENSE.md)

### Chạy lại probe

Dùng [probe hiện có](../../../experiments/texture-editor/AssetEditorRuntimeProbe.cs) với project Unity tạm và ba bundle theo SHA-256 ở trên. Editor cần giấy phép đang hoạt động và graphics device. [Tài liệu kích hoạt Unity](https://docs.unity.com/en-us/hub/manage-license)

```powershell
$validationRoot = Join-Path $env:TEMP 'LunarMod-AssetEditor'
$project = Join-Path $validationRoot 'unity-project'
$sample = Join-Path $validationRoot 'prefab-trial'
$env:LUNARMOD_UNITY_PROBE = Join-Path $validationRoot 'runtime-after-activation'
New-Item -ItemType Directory -Force -Path $env:LUNARMOD_UNITY_PROBE | Out-Null
Copy-Item experiments/texture-editor/AssetEditorRuntimeProbe.cs "$project/Assets/Editor/AssetEditorRuntimeProbe.cs" -Force
$env:LUNARMOD_BASELINE_BUNDLE = "$sample/preview.assetbundle"
$env:LUNARMOD_EDITED_BUNDLE = "$sample/device-installed.assetbundle"
$env:LUNARMOD_RESTORED_BUNDLE = "$sample/device-restored.assetbundle"
$exe = 'C:/Program Files/Unity 2022.3.62f3/Editor/Unity.exe'
$log = Join-Path $env:LUNARMOD_UNITY_PROBE 'verify.log'
$unity = Start-Process -FilePath $exe -ArgumentList @('-batchmode', '-quit', '-force-d3d11', '-projectPath', "`"$project`"", '-executeMethod', 'AssetEditorRuntimeProbe.VerifyPublicPrefab', '-logFile', "`"$log`"") -WindowStyle Hidden -Wait -PassThru
$unity.ExitCode
```

**Quyết định:** Đóng băng Asset Editor ở profile đã thử. Hai cổng AOV giữ **BLOCKED** cho tới khi có bộ mẫu cùng build được phép và runtime phù hợp. Chưa có căn cứ để thêm profile hoặc mở phase mới. Regression lượt này có 8 test Studio, 35 test app, 16 test Resource Kit qua (10 test mẫu tùy chọn skip), 4 test Python LunarMod và 6 test upstream qua. APK Studio debug được build lại.
