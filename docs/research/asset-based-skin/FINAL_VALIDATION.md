# Asset Editor — Kết quả xác minh

Ngày 28/12/2026. Baseline `bb465a094b62cd6484362d5c4f3ba05387668eb9`. Profile đóng băng ở **UnityFS đọc được, Texture2D BC1 inline, một mip**. [Hướng dẫn prototype](STUDIO_ASSET_EDITOR_PROTOTYPE.md) · [AOV feasibility](AOV_FEASIBILITY_UPDATE.md) · [Evidence lượt kiểm](../../../evidence/asset-editor-validation/results.json).

| Cổng nghiệm thu | Trạng thái | Bằng chứng và phạm vi |
| --- | --- | --- |
| `ASSET_EDITOR_VERIFIED` | **VERIFIED** | Regression adapter chạy với mẫu Unity được phép. Chọn bằng `SerializedFile + PathID + class`, xuất và nhập PNG, ghi rồi mở lại. 146 object, chỉ target đổi bytes. Lượt trước đã kiểm GUI và renderer Blender từ output thực. |
| `UNITY_RUNTIME_VERIFIED` | **BLOCKED** | Editor `2022.3.62f3` khởi động nhưng dừng mã 1 ở licensing trước `AssetBundle.LoadFromFile`. Probe hiện có đã biên dịch lại và ghi được binding Mesh/Material/Renderer/Texture khi chạy thành công. Ba input đã khớp hash, chưa sinh ảnh/log nạp từ Unity. [Log Unity](../../../evidence/asset-editor-validation/unity-editor.log) |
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

## Gỡ blocker Unity

1. Mở **Unity Hub**, đăng nhập tài khoản Unity. Vào **Settings → Licenses** và xác nhận license đang hoạt động. Nếu Unity Personal chưa tự kích hoạt và tài khoản của bạn đủ điều kiện, chọn **Add license → Get a free personal license** rồi xác nhận trong Hub. Dùng license được cấp qua tổ chức nếu tài khoản dùng gói đó. [Tài liệu kích hoạt](https://docs.unity.com/en-us/hub/manage-license)
2. Nếu Hub chưa hiện bản `2022.3.62f3`, vào **Installs → Locate**, chọn `C:\Program Files\Unity 2022.3.62f3\Editor\Unity.exe`. Không cần cài lại Editor. [Tài liệu nhận Editor đã cài](https://docs.unity3d.com/es/current/Manual/GettingStartedInstallingHub.html)
3. Sau khi kích hoạt, chạy lại [probe hiện có](../../../experiments/texture-editor/AssetEditorRuntimeProbe.cs) với ba file đã xác minh ở đúng lượt cài/restore. Kết quả cần `LUNAR_TEXTURE_PROBE_RENDERED`, ba PNG, log và `unity-runtime.json`. Probe yêu cầu Renderer, Mesh, Material, shader và Texture2D giữ binding qua ba lượt. Hash pixel của output phải khác baseline, bản restore phải trùng baseline. SHA file của ba input ghi trong evidence JSON.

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
