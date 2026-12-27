# 10501 — Nguồn tài nguyên và điều kiện thử preview lobby

**HOLD.** Đã xác nhận ba khóa lobby ở đúng patch `1.64.1.15|1823833` trên Redmi. Vẫn thiếu ánh xạ object cho cả ba và môi trường Liên Quân được phép cài để quan sát nạp tài nguyên. Một lượt thử chỉ đổi ActorInfo bằng transformer hiện tại cũng đổi LOD battle, nên chưa thể dùng kết quả đó làm gói chỉ dành cho lobby.

Kiểm tra ngày 27/12/2026 (UTC+07) trên baseline `eefe051d1d15ea15f97986b80424ea5f6e18f1f9`. Dùng lại parser và installer hiện có. [Báo cáo Phase 4.3](FINAL_REPORT.md) · [Bằng chứng Redmi mới](../../evidence/phase-4.3/lobby-10501-redmi-evidence.json) · [Bằng chứng mẫu Unity](../../evidence/phase-4.3/lobby-public-unity-sources.json).

## Nguồn đã kiểm

| Nguồn | Kết quả và phạm vi |
| --- | --- |
| Redmi K50 Ultra, Android API 35, client VN `1.64.1.14` / `181013064` | **VERIFIED — đọc và xác minh bản nền.** ADB UID 2000 lấy 18 tệp từ `Resources/1.64.1` và `Extra/2022.V3`. SHA-256 khớp ở máy và bản sao. Hash phía thiết bị trước và sau khi đọc giống nhau. Mẫu này xác nhận cấu hình `10501` đúng patch và các tệp có mặt trong snapshot. |
| 10 bundle show của `1052` và show base của hero `105` trên cùng Redmi | **BLOCKED — object mapping.** 10 hash này chưa có trong lượt Phase 4.1. UnityPy `1.25.4` nhận `UnityFS` và báo bundle được bảo vệ với cả 10. Nhóm ứng viên gồm show chính, show low, các tệp `_raw_h`/`_raw_mat` và nhóm show base. Vai trò của từng tệp còn cần catalog. Manifest `skill_commoneffect4` có 95 mục và 0 khóa lobby khớp trong phạm vi manifest đó. |
| `buildlayout_2025.01.28.16.35.01.json` công khai | **VERIFIED — mẫu catalog ở lớp build.** UnityDataTool `2.7.0` phân tích bản Unity `6000.1.0b2`, Addressables `2.2.2`, `PlayerBuildVersion=1.0`. CSDL có 1 build, 27 bundle và 27 asset explicit. Có đường nối address/GUID → bundle/file. PathID runtime cần được đối chiếu từ dữ liệu object. [Tệp tại commit đã ghim](https://github.com/Unity-Technologies/UnityDataTools/blob/c611c175b295a8c1d394363f644d6610c415d7b0/TestCommon/Data/AddressableBuildLayouts/buildlayout_2025.01.28.16.35.01.json) · [Schema Addressables](https://github.com/Unity-Technologies/UnityDataTools/blob/v2.7.0/Documentation/addressables-build-reports.md). |
| AssetBundle mẫu Unity `2019.4.0f1` và `alienprefab` Phase 4.2 | **VERIFIED — kiểm resolver.** Từ `prefab.prefab` PathID `-3455002188919363219`, resolver lần tới Animator → AnimatorController `-1399971041133135777` → AnimationClip `3275523228701995130`, trong cùng SerializedFile. Texture2D `wood.jpg` có PathID `404836592933730457`. Hai nguồn built-in cần thiết cho closure của prefab chưa có trong input. `alienprefab` đã xác minh chuỗi prefab → mesh/material/texture trong Phase 4.2. Phạm vi sử dụng là đối chiếu dữ liệu của dự án Unity mẫu theo Unity Companion License. Evidence chỉ chứa metadata và hash. [AssetBundle mẫu](https://github.com/Unity-Technologies/UnityDataTools/blob/c611c175b295a8c1d394363f644d6610c415d7b0/TestCommon/Data/AssetBundles/2019.4.0f1/assetbundle) · [License](https://github.com/Unity-Technologies/UnityDataTools/blob/v2.7.0/LICENSE.md) · [Evidence `alienprefab`](../../evidence/phase-4.2/unity-graphics-objects.json). |
| Garena và nguồn công khai cho `10501` | **UNVERIFIED — catalog công khai đúng patch.** Tra ba khóa chính xác không thu được nguồn có định danh object và quyền dùng. FAQ máy chủ thử nghiệm mô tả đăng ký chơi thử tính năng. Chưa có xác nhận quyền sửa client/tài nguyên cho LunarMod. [FAQ máy chủ thử nghiệm](https://mctn.lienquan.garena.vn/faq) · [Quy định Garena](https://lienquan.garena.vn/cac-hanh-vi-bi-xu-phat-va-thoi-han-khoa/) · [Thông báo về client](https://lienquan.garena.vn/thong-bao-ve-viec-xu-ly-client-khong-chinh-thuc-tai-viet-nam/). |

**Cách lấy export hợp lệ.** Với dự án Unity được quyền truy cập, chủ dự án có thể xuất Addressables `buildlayout` hoặc dùng `BuildPipeline.BuildAssetBundles` để xuất bundle/manifest cho đúng platform. `AssetDatabase.GetDependencies` lấy phụ thuộc ở cấp tệp nguồn. Trên artifact của chính build, UnityDataTool hoặc resolver hiện có đọc `m_Container`, preload và PPtr để lấy định danh object runtime. Với Liên Quân cần bên có quyền cung cấp export tương đương hoặc catalog của pipeline thực tế, ghim theo build và hash từng tệp. Chưa có bằng chứng Liên Quân dùng schema Addressables ở trên. [Export Addressables](https://docs.unity.cn/Packages/com.unity.addressables@2.2/manual/BuildLayoutReport.html) · [BuildAssetBundles](https://docs.unity3d.com/6000.0/Documentation/ScriptReference/BuildPipeline.BuildAssetBundles.html) · [GetDependencies](https://docs.unity3d.com/6000.0/Documentation/ScriptReference/AssetDatabase.GetDependencies.html) · [Schema object của UnityDataTool](https://github.com/Unity-Technologies/UnityDataTools/blob/v2.7.0/Documentation/analyzer-schema.md).

## Checklist closure tối thiểu cho lobby

`heroSkin` xác nhận Skin ID `10501`, Hero ID `105`, skin index `1`. Resource Kit nối prefix `1052_` tới `SkinPrefab.Element[0]` trong `Actor_105_Infos.pkg.bytes`. Cả ba khóa bên dưới dùng gốc `Prefab_Characters/Prefab_Hero/105_LianPo/`. Bằng chứng cấu hình và trạng thái object được ghi riêng.

| Mục | Phạm vi preview và bằng chứng hiện có | Trạng thái object / dữ liệu cần bổ sung |
| --- | --- | --- |
| `1052_LianPo_Show1` | Khóa slot đầu của `ArtSkinLobbyShowLOD`, đã thấy đúng patch. | **BLOCKED**. Cần address/alias chính xác → bundle, SerializedFile, PathID và loại object. |
| `1052_LianPo_Show3` | Khóa slot thứ ba, slot giữa trống trong metadata. Cảnh/platform thực tế chọn LOD nào chưa quan sát. | **BLOCKED**. Cần mapping như Show1. Chỉ bỏ qua Show3 nếu có bằng chứng cấu hình/runtime cho thấy cảnh thử không gọi nó. |
| `1051_LianPo_Cam` | `ArtSkinLobbyShowCamera` của `10501` và slot gốc cùng trỏ khóa này. Có thể là phụ thuộc resident nếu đối chiếu được object. | **BLOCKED**. Cần đường định tuyến chính xác và object/các cạnh camera được cảnh gọi. |
| Mesh, material, texture, rig, clip | Đi từ prefab thực tế qua Renderer/SkinnedMeshRenderer, Animator/Controller và mọi PPtr preload/external. Cần ghi hash bundle/stream ở đúng phiên bản đích. | **BLOCKED**. Chưa có object AOV để giải các cạnh, kể cả shader/built-in nếu được gọi. |
| Idle, effect, lobby node | `ArtSkinLobbyIdleShowLOD` và `PreloadAnimatorEffects` không có đường dẫn `System.String` trong slot. Slot không khai báo `ArtSkinLobbyNode`. Có 43 mục Actions đọc được và 14 mục có bảo vệ dưới `skill/`. Tên mục chỉ gợi ý phạm vi. | **UNVERIFIED**. Cần đối chiếu effect/clip nhúng trong prefab hoặc scene và phạm vi Actions thực tế được gọi. |
| Âm thanh lobby | Trình đọc hai bảng stock xác nhận `10500` có bank `Hero_LianPo_Show` và hai event `LianPo_VO_Come`, `LianPo_VO_Show`. Không thấy dòng `10501` trong các bản ghi parse được của hai bảng này. | **UNVERIFIED**. Cần trace scene để xác nhận dùng chung, không phát, hoặc nạp event khác. Nếu có event, đối chiếu bank/locale và nhánh media của đúng đích. |
| `1052_LianPo_LOD1/2/3` và skill battle | Cấu hình `ArtSkinPrefabLOD` khai báo ba khóa LOD battle, riêng với `ArtSkinLobbyShowLOD`. | **Ngoài phạm vi đóng gói lobby** khi giữ nguyên tham chiếu battle. Transformer hiện tại đổi các khóa đó nếu chuyển cả slot ActorInfo, nên gói kiểu đó phải kiểm closure battle hoặc có đầu vào chỉ đổi lobby đã được xác minh. |

**Object AOV `RESOLVED` trong preview: 0.** Với đối tượng resident, cung cấp đường dẫn vật lý và SHA-256 ở đích, `SerializedFile`/`PathID` và các cạnh đã biết. Khi mọi phụ thuộc của phạm vi thực sự ghi đều thỏa điều kiện, `REFERENCE_ONLY` là lựa chọn đầu tiên.

## Điều kiện chạy end-to-end

| Bước | Trạng thái | Bằng chứng cần để qua bước |
| --- | --- | --- |
| Resource baseline | **VERIFIED** cho 18 tệp đã chọn và marker trên Redmi. Phần object closure còn thiếu. | Ghim lại client, marker, hash toàn bộ tệp định sửa và hash phụ thuộc resident trên chính đích được phép. |
| Package generation | **BLOCKED** cho gói lobby. Lượt mặc định trên bản sao dừng ở `Duplicate Databin key` trong `SkinSoundDatabin.rebase`. Trong thứ tự của bộ sinh, `LobbyBank` là bảng đầu tiên có mặt trong snapshot và có khóa trùng. `LobbyBank` có 8 khóa lặp và `LobbySound` có 9, ngoài slot `10500/10501` theo key quan sát. | Lượt dry-run bằng `TransformOptions` chỉ bật ActorInfo đi được 1 tệp và 3 diff, gồm cả `ArtPrefabLOD`. Dùng đầu vào/overlay đã xác minh chỉ đổi lobby hoặc xác minh cả battle nếu dùng đầu ra hiện tại. Giữ nguyên audio stock trong phép thử lobby cho đến khi có bằng chứng cần đổi. |
| Dependency validation | **BLOCKED**. Có khóa logic và hash tệp, chưa có mapping và closure theo object. | Tạo catalog cho toàn bộ phạm vi ghi thực tế. Studio/Resource Kit kiểm lại phụ thuộc và LunarMod đối chiếu hash resident trước khi cài. |
| Installation | **BLOCKED**. Đọc qua ADB đã xác minh. | Cần đích được phép sửa cho đúng build và archive. `GameResourceTarget` hiện chưa có hồ sơ quyền tương ứng. Sau `GAME_CHECK`, dùng giao dịch sẵn có sao lưu, ghi và đọc lại hash. |
| Runtime loading | **NOT RUN** trên Liên Quân. | Quan sát phiên nạp mới trong client được phép, ghi cảnh, cấu hình LOD, prefab/object thực được nạp, khung hình và âm thanh nếu cảnh có phát. |
| Restore | **NOT RUN** trên Liên Quân. | Khôi phục từ backup giao dịch. So SHA-256 tất cả file bị sửa với baseline và mở lại cùng cảnh để kiểm hành vi gốc. [Bằng chứng giao dịch SAF và mẫu riêng từ phase trước](../phase-4/GAME_RESOURCE_INTEGRATION_CONTINUATION.md) · [Evidence Android](../../evidence/phase-4.2/android-runtime.json). |

Khoá trùng là lỗi của lượt biến đổi mặc định ở bước đọc bảng âm thanh. Audit giữ nguyên dữ liệu stock vì chưa có schema xác nhận cách xử lý các bản ghi lặp khi ghi. Không có ZIP cài hoặc thao tác ghi trên Redmi.

## Hai đầu vào cần tiếp nhận để bỏ HOLD

1. **Export `10501` của đúng build thử, được bên có quyền cung cấp.** Cần ba khóa lobby, object và phụ thuộc tương ứng, routing/catalog, SHA-256 từng tệp, cùng overlay được xác nhận chỉ đổi lobby hoặc dữ liệu đầy đủ cho cả các trường battle bị đổi. Nếu dùng build Redmi đã đo thì marker cần khớp `1.64.1.15|1823833`.
2. **Môi trường thử được phép cài và restore.** Dùng build và phạm vi mà bên có quyền xác nhận, có thể quan sát object được nạp và khôi phục trong cùng cảnh. Việc đăng ký chơi thử, ADB đọc được và fixture Unity chứng minh các phần độc lập của quá trình.

## Tái lập các kết quả đọc

- Bản sao Redmi dùng `adb shell sha256sum` và `adb pull` cho đúng các đường dẫn trong `deviceInputs.files`. Hash của mỗi tệp phải khớp trước/sau khi sao chép. Các tệp UnityFS đã báo bảo vệ giữ nguyên kết quả trong JSON.
- Metadata `10501` dùng `MsesHeroSkinTable.parse` và `PrefabReferenceIndexer.indexHero`. Dùng `BinaryX` đọc các chuỗi typed dưới phần tử ActorInfo đã xác định, `SkinSoundDatabin.readSkinLinks` cho `LobbyBank`/`LobbySound`, và `DatabinRows.parse` đếm lần xuất hiện của 4 byte đầu mỗi row theo little-endian. `transformVersionedResourceTree` với `TransformOptions` chỉ bật `includeActorInfo` đối chiếu 3 diff mà không sinh ZIP.
- Với mẫu công khai đúng SHA trong evidence, chạy `UnityDataTool analyze <buildlayout.json> -o <analysis.db>`. Đếm `addressables_build_bundles` và `addressables_build_explicit_assets`. Dùng `tools/resolve_unity_resources.py` cho từng `--address` trong `assetBundle.objectGraphs`, với đích JSON ngoài thư mục input. Chỉ công bố metadata, không đóng gói lại các tệp nguồn.
