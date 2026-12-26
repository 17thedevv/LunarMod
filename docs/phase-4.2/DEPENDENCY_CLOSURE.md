# Báo cáo dependency closure

## Điểm vào

- `SkinDependencyResolver` và `PackageDependencyClosure` dùng catalog với khóa typed, phiên bản chính xác và SHA-256. `SkinGenerationEngine` vẫn tạo ZIP qua `ModPackageBuilder`.
- Checker trên App kiểm tra bản kê của gói và tệp resident qua phiên đọc đã chọn. Installer gọi lại cùng checker của tệp resident sau khi đọc lại các tệp đã ghi. Khi phụ thuộc đổi, rollback chỉ áp dụng cho tệp giao dịch sở hữu.
- `tools/resolve_unity_resources.py` xuất đồ thị và có thể xuất catalog Studio từ một address exact. Catalog không tự khai báo closure của toàn skin. Tập có PPtr vắng, stream thiếu hoặc TypeTree chưa đọc được giữ trạng thái chưa hoàn tất.
- `tools/trace_unity_database.py` truy vấn các view và bảng của UnityDataTool theo address và ID. Có thể dùng khi trình phân tích Unity của bản đó đọc được build. CSDL phải được dựng với references.

## Chạy lại resolver

Mẫu nguồn là `TestCommon/Data/LegacyFormats/AssetBundles/alienprefab` và hai mẫu `assetbundleroot`, `serializationdemo` trong `TestCommon/Data/LeadingEdgeBuilds/AssetBundlesLz4` của tag UnityDataTools `v2.7.0`. Placement của fixture dùng thư mục `Resources/1.0.0/assetbundle/` để thử tích hợp catalog Studio. Tệp mẫu lưu cục bộ. [Nguồn và license Unity](https://github.com/Unity-Technologies/UnityDataTools/blob/v2.7.0/LICENSE.md).

```powershell
python -m pip install UnityPy==1.25.4
python -B tools/resolve_unity_resources.py $fixtureRoot `
  --bundle Resources/1.0.0/assetbundle/alienprefab `
  --address assets/aliengreyfinal/alienexport002.prefab --output $graphicsJson
& $unityDataTool analyze "$bundleDir/assetbundleroot" "$bundleDir/serializationdemo" -o $database
python -B tools/trace_unity_database.py $database `
  --address assets/scriptableobjects/assetbundleroot.asset --output $externalJson
```

Bỏ `serializationdemo` khỏi lệnh `analyze` rồi kiểm lại PathID `-19156962827397020` ở `CAB-4dd5a7756b8eec0a7cfa24b2148695e5`. Tệp phụ vắng làm cạnh chuyển từ `RESOLVED` sang `EXTERNAL_NOT_SUPPLIED`.

## Chạy kiểm tra runtime

Instrumentation dùng bản nền do LunarMod tạo trong cache riêng, gồm AssetRef, PNG và PCM WAV. Kho và installer hiện có sinh, nhập và cài ZIP tham chiếu. Bộ đọc thử nghiệm lấy khóa từ AssetRef đã cài, vẽ ảnh bằng Android Canvas và đọc mẫu PCM bằng MediaExtractor. Sau khôi phục, test so SHA-256 tất cả tệp với bản nền.

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
adb -s $emulator install -r app/build/outputs/apk/debug/app-debug.apk
adb -s $emulator install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s $emulator shell am instrument -w -r `
  -e class com.lunarmod.app.ReferenceResourceRuntimeTest `
  com.lunarmod.app.test/androidx.test.runner.AndroidJUnitRunner
adb -s $emulator logcat -d -s LunarModPhase42:I '*:S'
```

Phiên tệp của instrumentation chỉ dùng thư mục app được sở hữu. Test kiểm tra pipeline giao dịch và consumer Android. Kiểm chứng hành vi provider SAF ngoài bộ thử và việc Liên Quân nạp tài nguyên là các phép kiểm riêng.

## Chạy kiểm tra hồi quy

```powershell
.\gradlew.bat :core:resource-kit:test :core:visual-catalog:test :app:testDebugUnitTest :studio:testDebugUnitTest :app:lintDebug :studio:lintDebug
python -B -m unittest discover -s tools -p 'test_*.py'
```
