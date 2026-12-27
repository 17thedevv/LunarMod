# LunarMod Studio — Asset Editor Prototype

Prototype gồm công cụ Texture2D trên máy tính và mục **Texture2D** trong tab **Tạo gói** của Studio Android. Công cụ dùng UnityPy `1.25.4` và nhận một bundle UnityFS có quyền sử dụng. Studio nhập ZIP do công cụ tạo cùng bundle gốc, xác minh hai SHA-256 rồi dùng đường staging `StudioOverlay` và `ModPackageBuilder` để xuất ZIP tài nguyên. Đường này không cần chọn cặp skin hoặc tạo ActorInfo giả.

## Cách sử dụng

1. Trong repo, chạy `python -m pip install -r tools/requirements-studio-texture.txt`, sau đó chạy `python -B tools/studio_texture_editor.py` để mở giao diện. CLI cũng có các lệnh `inspect`, `export-png` và `replace` dùng cùng adapter.
2. Mở bundle, chọn Texture2D theo `SerializedFile` và `PathID`, xem hoặc xuất PNG gốc. Tạo PNG thay thế cùng kích thước, đục hoàn toàn, rồi chọn để xem trước. Profile hiện tại là DXT1/BC1 inline, một mip, hai chiều là bội số của 4 và không quá 4.096 px. Texture dùng `.resS`, nhiều mip hoặc format khác bị từ chối kèm lý do.
3. Để đưa vào Studio, nhập đường dẫn đích đã biết từ build được phép, ví dụ `Resources/1.0.0/assetbundle/preview.assetbundle`. Bấm **Xuất bundle đã xác minh** và đặt tên thư mục đầu ra mới. Công cụ ghi `texture.assetbundle`, hồ sơ `lunarmod-texture-edit.json` và `texture-overlay.zip` khi có đường dẫn đích. Bundle khai báo phụ thuộc vật lý ngoài có thể xuất riêng, còn đường xuất overlay hiện chỉ chấp nhận bundle tự chứa ngoài tài nguyên Unity tích hợp sẵn.
4. Chuyển ZIP Texture2D và bundle gốc qua Android. Trong Studio bấm **Chọn ZIP Texture2D**, **Chọn bundle gốc và tạo gói**, rồi **Lưu gói Texture2D**. Gói tài nguyên đầu ra chỉ có bundle tại đường dẫn đã xác minh. Manifest khai báo package game không có trong ZIP dành cho đích thử này. Giữ hồ sơ của adapter nếu cần xem bản ghi object, SHA và sai số BC1.
5. Trong LunarMod, nhập ZIP vào Kho, chọn một thư mục thử được cấp quyền chứa đúng baseline ở đường dẫn đó. Cài, kiểm tra và khôi phục theo giao dịch hiện có. Sau khôi phục, SHA-256 file phải khớp bundle gốc. `GAME_COMPATIBILITY_VERIFIED` cho Liên Quân vẫn **BLOCKED**.

Adapter so sánh pixel RGBA đọc lại với pixel đã mã hóa BC1 trước khi serialize, đồng thời ghi sai số với PNG người dùng. Kiểm thêm raw SHA-256 từng object khác, danh tính object, metadata texture, bảng external, `m_Container`, dependencies và preload. Studio kiểm hashes cùng cấu trúc ZIP ở bước nhập. Hồ sơ là evidence từ adapter cục bộ, không có chữ ký bên thứ ba và không chứng minh runtime.

## Kết quả ngày 28/12/2026

**Cập nhật sau khi kích hoạt Unity Personal:** Unity `2022.3.62f3` đã nạp và render cả ba bundle. Bản sửa đổi 3.700 pixel và ảnh sau khôi phục trùng ảnh gốc. Bảng dưới ghi kết quả của lượt prototype trước khi kích hoạt. [Báo cáo và ảnh Unity](FINAL_VALIDATION.md#kết-quả-unity-sau-khi-kích-hoạt)

| Hạng mục | Kết quả |
| --- | --- |
| Adapter và ZIP | **VERIFIED** với 146 object trong fixture. Chỉ Texture2D `Grey`, PathID `-2411383819727723289`, đổi bytes. Bảy kiểm tra qua. Sai số lớn nhất so với PNG nguồn là 1 mức mỗi kênh RGB. ZIP xuất chỉ có `Resources/1.0.0/assetbundle/preview.assetbundle`. Đã thử mở, xem, nhập và xuất qua giao diện desktop. APK Studio trên Pixel 8 API 34 đã nhận ZIP và bundle gốc qua SAF, tạo và lưu ZIP có SHA-256 trùng gói đã thử trên Redmi. |
| Cài, verify, restore | **VERIFIED** trên Redmi K50 Ultra Android 15, Shizuku UID 2000. `CHECK packageVerified=true canInstall=true` trên thư mục được phép. Giao dịch sao lưu đúng một file, kiểm hash sau cài và phục hồi đúng SHA-256 gốc. Đã trả cấu hình đích Shizuku về giá trị trước thử nghiệm. |
| Quan sát bề mặt prefab | **VERIFIED trong Blender 4.2.0** thông qua mesh/UV của `Body` và texture theo đúng `mat._MainTex`, trích từ các bundle đọc lại sau cài và restore trên Redmi. Frame sau cài đổi 19.051 pixel trên ảnh 512×512. Frame sau restore có 0 pixel khác baseline. Blender dùng material thử và không chạy shader Unity. |
| Nạp AssetBundle và render bằng chính Unity | **BLOCKED**. WinGet đã cài Unity Editor `2022.3.62f3`. Probe biên dịch được với assembly của Editor, lần chạy batch kết thúc mã 1 ở kiểm tra giấy phép với `No valid Unity Editor license found`, trước khi gọi `AssetBundle.LoadFromFile`. |
| Liên Quân VN `1.64.1.15` | **BLOCKED**. Thiếu môi trường và đầu vào được phép của cùng build cùng bằng chứng client nạp bundle. |

[Evidence JSON](../../../evidence/asset-editor-prototype/results.json) chứa log giao dịch, hash từng bundle, PathID và hash pixel của render. Báo cáo Gradle có 7 test Studio và 35 test app đạt, 16 test Resource Kit đạt và 10 test mẫu opt-in bị skip. Các suite Python có 3 test adapter và 1 test resolver đạt.

## Thử nghiệm và tái lập

- Dữ liệu `alienprefab` được lấy từ UnityDataTools `v2.7.0`, commit `c611c17`. SHA nguồn `b55952144c8923ac3de5b684e062a93c58657da6e9a402b2bf79a89b8a8371cc`. Phép thử chuẩn bị trước một bản nền BC1 inline một mip bằng UnityPy. Bản gốc có `.resS` được dùng để kiểm đường từ chối. Mẫu và ảnh chỉ nằm ngoài Git. [Nguồn UnityDataTools](https://github.com/Unity-Technologies/UnityDataTools/blob/c611c175b295a8c1d394363f644d6610c415d7b0/TestCommon/Data/LegacyFormats/AssetBundles/alienprefab) · [License mẫu](https://github.com/Unity-Technologies/UnityDataTools/blob/v2.7.0/LICENSE.md).
- `prepare` tạo bundle nền và ảnh thay tự tạo, sau đó gọi cùng adapter để xuất overlay. `extract` kiểm từ địa chỉ prefab tới `SkinnedMeshRenderer`, `Body`, material `mat` và `_MainTex`. Nó xuất OBJ và texture phục vụ đối chiếu bề mặt ngoài Unity. [Script thử prefab](../../../tools/verify_studio_texture_prefab.py).
- Unity có probe riêng gọi `AssetBundle.LoadFromFile`, `LoadAsset<GameObject>`, đọc `_MainTex` trên Renderer và chụp bằng camera Unity. Probe hỗ trợ prefab UnityDataTools và một prefab nguyên gốc do dự án thử tạo bằng `Prepare`. Đặt script vào `Assets/Editor` của project Unity tạm. Dùng `-batchmode -quit -force-d3d11 -projectPath <project> -executeMethod AssetEditorRuntimeProbe.VerifyPublicPrefab -logFile <log>` cùng các biến `LUNARMOD_UNITY_PROBE`, `LUNARMOD_BASELINE_BUNDLE`, `LUNARMOD_EDITED_BUNDLE`, `LUNARMOD_RESTORED_BUNDLE`. Cần graphics device vì probe đọc pixel từ render target. [Probe Unity](../../../experiments/texture-editor/AssetEditorRuntimeProbe.cs) · [API Unity](https://docs.unity.com/en-us/engine/6000.0/script-reference/unityengine/assetbundle/loadfromfile).

```powershell
$env:LUNARMOD_TEXTURE_TEST_FIXTURE = 'D:/UnitySamples/alienprefab'
$env:LUNARMOD_TEXTURE_TRIAL_DIR = 'D:/UnityTextureTrial'
python -B tools/test_studio_texture_editor.py -v
python -B tools/verify_studio_texture_prefab.py prepare $env:LUNARMOD_TEXTURE_TEST_FIXTURE $env:LUNARMOD_TEXTURE_TRIAL_DIR
.\gradlew.bat :studio:testDebugUnitTest :studio:assembleDebug :core:resource-kit:test
.\gradlew.bat :app:testDebugUnitTest
```

Chạy hai lượt Gradle theo thứ tự để test Installer nhận `studio-package.zip` đã tạo ở lượt Studio. Dùng cùng APK LunarMod debug và cầu `AdbPackageInstallerActivity` để kiểm `CHECK`, `INSTALL`, `VERIFY`, `RESTORE` trên thư mục thử. Log và hash ở [evidence](../../../evidence/asset-editor-prototype/results.json).
