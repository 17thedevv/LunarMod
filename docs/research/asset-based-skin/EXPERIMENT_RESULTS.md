# Thực nghiệm đọc, sửa và ghi lại Unity AssetBundle

Thực hiện trên Windows với Python `3.13.3`, UnityPy `1.25.4`, Pillow `13.0.0`, UnityDataTool `2.7.0` ngày 27/12/2026. Hai payload phát sinh từ dữ liệu test công khai của Unity, đúng commit `c611c175b295a8c1d394363f644d6610c415d7b0`, với ảnh ba màu tự tạo. Repo LunarMod lưu harness và JSON metadata, hash, đường dẫn nội bộ. Ảnh gốc, bundle và SQLite nằm ngoài workspace. Quyền theo Unity Companion License được dùng trong phạm vi thử nghiệm hệ sinh thái Unity. [License và dữ liệu](https://github.com/Unity-Technologies/UnityDataTools/tree/v2.7.0/TestCommon/Data) · [Giấy phép](https://github.com/Unity-Technologies/UnityDataTools/blob/v2.7.0/LICENSE.md) · [Evidence JSON](../../../evidence/asset-based-skin/texture-roundtrip.json)

## Round-trip dùng API gốc UnityPy

Harness kiểm SHA-256 đầu vào theo từng mẫu. Nó đọc bundle, kiểm kê `(SerializedFile, PathID, class)`, chọn đúng Texture2D và xuất PNG. Sau khi tự tạo ảnh mới, harness gọi `set_image()` với format/mip gốc, `Texture2D.save()` và `BundleFile.save('lz4')`. Kiểm lần mở lại so pixel theo cả bốn kênh RGBA, byte từng object, metadata texture, external, hash của các member ngoài CAB, preload và tập cạnh prefab. Hai bundle đều được xuất vào thư mục mới. [Harness](../../../tools/verify_unity_texture_roundtrip.py) · [Resolver Phase 4.2](../../../tools/resolve_unity_resources.py)

| Kiểm tra | Unity `2022.1.20f1` · inline `Square_Soft_A_Cookie` | Unity `2017.4.28f1` · streamed `Grey` trong `alienprefab` |
| --- | --- | --- |
| ID texture | `CAB-5d40f7cad7c871cf2ad2af19ac542994` / `-9023202112035587373` | `CAB-c5053efeda8860d7e7b7ce4b4c66705b` / `-2411383819727723289` |
| Đọc, export, import, serialize, mở lại, so pixel | **VERIFIED.** `256×256`, DXT1/BC1, 1 mip, inline 32.768 byte. Pixel đọc lại khớp toàn bộ ảnh tự tạo. | **VERIFIED** thao tác và pixel mức gốc. `2048×2048`, DXT1/BC1. |
| Bảo toàn định dạng, mip và stream | **VERIFIED** toàn bộ điều kiện profile. | **VERIFIED** phát hiện hai sai khác: 12 → 10 mip, `.resS` → inline. Payload texture 2.796.216 → 2.796.200 byte. Profile bảo toàn metadata **BLOCKED** với API hiện dùng. |
| Tính toàn vẹn object và member | **VERIFIED** 138 object, chỉ target đổi raw bytes. `.resS` và `.resource` giữ SHA. | **VERIFIED** 146 object, chỉ target đổi raw bytes. `.resS` giữ SHA. Đây là bằng chứng file cũ còn nguyên, trong khi address của texture đã chuyển sang inline. |
| Cạnh prefab và material | **VERIFIED** 51 cạnh, gồm 46 resolved và 5 external chưa cung cấp, không có thay đổi preload hay cạnh. Cặp Animator `-8196865264539994992` → Controller `-1399971041133135777` → `AnimationClip` `3275523228701995130` giữ liên kết và hash object. | **VERIFIED** 499 cạnh, gồm 497 resolved và 2 external chưa cung cấp. `SkinnedMeshRenderer` trỏ tới `Body` và material `mat`. `mat` `-1531556653876773954` trỏ Texture2D `Grey` đúng PathID. Mọi cạnh và preload đã ghi nhận giữ nguyên. |
| API Mesh | **VERIFIED** export OBJ `Lame`, PathID `-7865028809519950684`, 228 dòng vertex và 372 dòng face. | **VERIFIED** export OBJ `Body`, PathID `7446037834339268157`, 2.127 dòng vertex và 2.792 dòng face. |
| Reader độc lập | **VERIFIED** UnityDataTool mở cả hai bundle. Có 138 object, 449 refs, 3 dòng `dangling_refs` và 1.015 preload ở cả hai. Các dòng refs/preload đã sắp xếp trùng nhau, chỉ CRC32 của object đích đổi từ `2192364274` sang `3926444222`. | **BLOCKED** ở cả input/output vì reader yêu cầu SerializedFile ≥ 19, mẫu là 17. UnityPy vẫn mở cả hai. |
| Kết quả | **VERIFIED** ghi payload đồ họa cho profile đã đo. Texture đích được xác định qua catalog của bundle. | **PARTIAL** mở lại ảnh và giữ PPtr từ material, nhưng không đạt bất biến stream/mip. |

Giữ nguyên PPtr và byte ngoài target là bằng chứng không sinh hồi quy trong closure đã quan sát. External chưa cung cấp vẫn mở ở baseline. Playback animation, chỉnh Material, nhập Mesh mới, Unity renderer, bộ nhớ/profiling và nạp trên Redmi/AOV **UNVERIFIED**. Việc có file output và đọc lại qua hai thư viện xác nhận mức dữ liệu, chưa xác nhận render trong Unity hay Liên Quân. [Chi tiết cạnh và hash](../../../evidence/asset-based-skin/texture-roundtrip.json)

## Kiểm tra đường native AOV UABE

- **BLOCKED** với loader tại `912296a`: gọi `AssetbundleUtils.UnityPy_AOV.load(...)` trên năm bundle gốc được phép. Bốn mẫu Unity `2019.4.0f1`, `2021.3.0f1`, `2022.1.20f1`, `2023.1.0a16` báo `Invalid UnityFS directory count: 196608`. `alienprefab` báo `131072`. UnityPy chuẩn lần lượt đọc 138 object mỗi bản và 146 object của mẫu cũ.
- **BLOCKED** khi lấy hai mẫu chính serialize lại bằng `BundleFile.save('none')` hoặc `save('lz4')` chuẩn, rồi mở bằng fork. Với riêng các member CAB và resource được lấy từ hai bundle công khai, `load(directory)` cũng dừng sau fallback TypeTree với `'list' object has no attribute 'items'`. Không có lần gọi thay texture của fork thành công trên các mẫu này. Đây là giới hạn tương thích triển khai đã quan sát, nguyên nhân chính xác trong loader chưa xác định.
- **VERIFIED trong phạm vi test của tác giả.** Chạy ba test nguồn gốc về giữ skin/UV/thứ tự vertex với OBJ, cập nhật Renderer bounds giữ materials, và từ chối curve animation ngoài transform. Kết quả `3 passed, 27 deselected`. Tập test nhỏ kiểm hành vi của helper, chưa xác minh ghi lại asset có sẵn trong một client game. [Test tại commit](https://github.com/Alanshown/AOV_UABE_2022/blob/912296a69679257fd28a2bd6b831100a527361b5/tests/test_mesh_regressions.py)

## Tái lập

Lấy hai file mẫu đúng SHA ở `nativeLoaderComparison.originals` trong JSON. Hai đường dẫn nguồn là `TestCommon/Data/AssetBundles/2022.1.20f1/assetbundle` và `TestCommon/Data/LegacyFormats/AssetBundles/alienprefab`. Giữ tên file cục bộ như ví dụ để so evidence đường dẫn. [Mẫu 2022](https://github.com/Unity-Technologies/UnityDataTools/blob/c611c175b295a8c1d394363f644d6610c415d7b0/TestCommon/Data/AssetBundles/2022.1.20f1/assetbundle) · [Mẫu legacy](https://github.com/Unity-Technologies/UnityDataTools/blob/c611c175b295a8c1d394363f644d6610c415d7b0/TestCommon/Data/LegacyFormats/AssetBundles/alienprefab)

```powershell
$fixtureRoot = 'D:/UnitySamples'
$runRoot = 'D:/UnityTextureRoundTrip'
python -m pip install UnityPy==1.25.4 Pillow==13.0.0 etcpak==0.9.15 lz4==4.4.5 texture2ddecoder==1.0.6
python -B tools/verify_unity_texture_roundtrip.py "$fixtureRoot/assetbundle-2022.1.20f1" `
  --sha256 0600f2ee0e5eabec5e3f0f59d5c635ada33d13652c373e43c5541622bffee986 `
  --path-id=-9023202112035587373 --address assets/assetbundledata/prefab.prefab --output-dir "$runRoot/inline"
python -B tools/verify_unity_texture_roundtrip.py "$fixtureRoot/alienprefab" `
  --sha256 b55952144c8923ac3de5b684e062a93c58657da6e9a402b2bf79a89b8a8371cc `
  --path-id=-2411383819727723289 --address assets/aliengreyfinal/alienexport002.prefab --output-dir "$runRoot/streamed"
UnityDataTool analyze "$fixtureRoot/assetbundle-2022.1.20f1" -o "$runRoot/inline-before.db"
UnityDataTool analyze "$runRoot/inline/assetbundle-2022.1.20f1" -o "$runRoot/inline-after.db"
```

So bảng `objects` theo `(serialized_files.name, objects.object_id, types.name)`. So các hàng trong `refs` và `preload_dependencies` theo toàn bộ cột sau khi sắp xếp. Để tái lập lỗi loader, checkout fork đã ghim, cài dependency của repo vào môi trường tách riêng rồi gọi `from AssetbundleUtils import UnityPy_AOV; UnityPy_AOV.load(path)` trên các input đã ghim. Bộ test bổ sung gọi `python -m pytest -q tests/test_mesh_regressions.py -k 'unedited_obj_keeps_skin or renderer_bounds_expand or animation_rejects_nontransform'`. [Schema UnityDataTool](https://github.com/Unity-Technologies/UnityDataTools/blob/v2.7.0/Documentation/analyzer-schema.md)

Kết quả dự kiến của harness là `VERIFIED` và mã thoát `0` cho mẫu inline. Mẫu streamed ghi `PARTIAL` và mã thoát `1`, với hai cờ metadata sai trong `evidence.json`.
