# Đối chiếu phụ thuộc Nakroth 15009

Đọc qua ADB UID 2000 trên Redmi K50 Ultra `22081212C`, Android API 35, ngày 27/12/2026 (UTC+07). Client VN `1.64.1.14`, marker `1.64.1.15|1823833`. Mỗi tệp kiểm có SHA-256 riêng trong [evidence JSON](../../evidence/phase-4.1/nakroth-15009-object-audit.json). Đồ thị đầu vào là [đồ thị Phase 4.1](../../evidence/phase-4.1/nakroth-redmi-reference.json).

| Hạng mục | Kết quả |
| --- | --- |
| G4 tài nguyên đa thành phần | **PARTIAL**. `BattleBank` có 1.889 row, `LobbyBank` 963 và `ACHeroBank` 118 trong lượt đọc này. Cả 2.970 row đều có đúng một thành phần. Ba row Nakroth vẫn xác nhận SFX, VO và Show. Số row BattleBank/LobbyBank khác bản sao trước dù marker vẫn giống nhau, do đó evidence ghim theo hash từng tệp. |
| G4 Motion và Battle Effect | Đọc thành công framing MSES v7 của 1.498 row BattleEffect, 413 row Motion và 208 row Huanhua Battle Effect. Bảng Huanhua có row khóa `15009` dài 88 byte. Ý nghĩa các trường lồng nhau và liên kết rig, animation hoặc effect vẫn chưa xác minh. |
| G7 âm thanh | **VERIFIED** cho chuỗi phát audio của sáu event đã chọn trong hai locale. Các cạnh Event → Action → container → Sound đều được đối chiếu theo ID. Lá phát âm thanh khớp mục DIDX theo media ID và kích thước. Có một node tạo im lặng và một giá trị state rỗng trong mỗi locale. |
| G7 đồ họa | **BLOCKED** ở mức object. Đối chiếu 219 khóa đồ họa/tham chiếu chưa tìm được ánh xạ exact. Sáu bundle battle/show bản thấp và `componentinfos.assetbundle` báo bảo vệ. Hai container chỉ mục còn lại không trả catalog dùng được qua các parser chuẩn. |
| Closure và `FULL_RESOURCE_PACKAGE` | **BLOCKED**. Cần object catalog đúng patch và hash tệp nguồn, có đường dẫn chính xác, SerializedFile + PathID, và các cạnh preload/external đã resolve cho model, texture, material, rig, animation và effect. Kiểm chứng audio có phạm vi sáu event, hai locale và các nhánh phát trong bốn bank. Gói Nakroth vẫn ở mức `REFERENCE_ONLY`. |

## Nhánh audio gián tiếp

Wwiser `9412b38` xuất XML metadata từ đúng bốn bank đã ghim hash. Trình đối chiếu so danh sách Action và đích với parser độc lập của LunarMod rồi lần playlist, state mapping và metadata media. Đối chiếu thêm hai `Init.bnk` ở cây Resources và Extra cùng marker. [Cạnh và SHA-256 theo từng bank](../../evidence/phase-4.1/nakroth-15009-audio-trace.json) · [Wwiser tại commit đã chạy](https://github.com/bnnm/wwiser/tree/9412b38be555cc16c37e455f8393539de4013548).

| Event | Kết quả theo từng locale |
| --- | --- |
| Portal và Portal Down | Mỗi event có một nhánh Sound trực tiếp dùng media `231799714` và một nhánh Random/Sequence thêm một media. Hai media gián tiếp khác ID giữa hai locale. |
| Voice Move | State group `2124001824` và mặc định `3011204530`. Tám giá trị gồm sáu playlist, một nhánh Wwise Silence và một nhánh rỗng được khai báo. Tổng cộng 13 media nhúng mỗi locale. Thứ tự playlist và ánh xạ từng giá trị nằm trong JSON. |
| Voice Come | Hai playlist trỏ tới bốn media nhúng mỗi locale. Action `142891725` là `SetState`, đặt giá trị `1976881740` cho group `1861014819`. Cả hai Init khai báo group. |
| Back và Back Down | Mỗi event trỏ trực tiếp tới media `231799714`. |

Kết quả xác minh media ở mức ID và index. Khâu chọn state, cấu hình mixer của client và runtime game vẫn chưa được đo.

## Các nguồn catalog đã kiểm

- `filelist.json` khai báo patch và gói phân phối. `Android.manifest` trỏ tới `resourceverificationinfosetall.assetbundle`. UnityPy 1.25.4 mở bundle đó nhưng không có SerializedObject. Tệp UnityFS `Android` dừng với parser chuẩn, được ghi `UNSUPPORTED`.
- `CurrentDLCFilesName.txt` và `LastDLCFilesName.txt` có revision `1823833` và danh sách ID số. `dlc_crclist.txt` có 34.228 cặp số. `apollo_reslist.flist` và `filelistcheck.res` còn opaque. `LocalizedPrefab.txt` có marker bảo vệ đã biết. Manifest effect đọc được nhưng không có khóa exact trong phạm vi đồ thị.
- Lượt rà mới tìm thấy hai manifest trong cây Resources/Extra đã khảo sát. Năm bảng DLC đọc được có framing MSES hợp lệ và 0 khóa đồ họa dạng chuỗi trùng với tập đang xét. Ba bảng còn lại có marker bảo vệ. UnityDataTool v2.7.0 cũng dừng ở bước đọc metadata cho `Android`, `resourceverificationinfosetall.assetbundle` và `componentinfos.assetbundle`. [Kết quả catalog theo từng tệp](../../evidence/phase-4.1/nakroth-15009-catalog-followup.json) · [UnityDataTools v2.7.0](https://github.com/Unity-Technologies/UnityDataTools/releases/tag/v2.7.0).
- Các kết quả tra công khai không cung cấp object catalog theo đúng build. Tài liệu Unity mô tả cách đối chiếu `m_Container`, preload và PPtr. Wwise parser tham chiếu được dùng để kiểm tra layout metadata v135. [Unity AssetBundle format](https://github.com/Unity-Technologies/UnityDataTools/blob/main/Documentation/assetbundle-format.md) · [Wwiser Short ID](https://github.com/bnnm/wwiser/blob/master/doc/WWISER.md) · [Wwiser parser](https://github.com/bnnm/wwiser/blob/master/wwiser/parser/wparser.py).

## Ưu tiên prefab, model và texture

Lượt đọc tiếp theo ngày 27/12/2026 đối chiếu bản nền Redmi với marker `1.64.1.15|1823833`. Bản ghi `heroSkin` có Skin ID 15009, Hero ID 150 và skin index 9. Resource Kit nối theo tiền tố `15010_` tới `SkinPrefab.Element[15]` của ActorInfo gốc. Bản ghi và ActorInfo có SHA-256 riêng trong evidence. [Kiểm toán nguồn đồ họa](../../evidence/phase-4.1/nakroth-15009-graphics-source-audit.json).

| Thành phần | Mức xác minh |
| --- | --- |
| Khóa prefab | **VERIFIED trong cấu hình gốc.** `ArtSkinPrefabLOD` có `15010_HanXin_LOD1`, `LOD2`, `LOD3`. `ArtSkinLobbyShowLOD` có `15010_HanXin_Show1`, `Show2`, `Show3`. |
| Prefab object và model | **BLOCKED.** Chưa có ánh xạ exact từ sáu khóa tới `m_Container`, SerializedFile hoặc PathID. Hai bundle chỉ mục ứng viên `resourcepackerinfosetall` và `dlcconfig` dừng ở bước đọc metadata trên cả UnityPy và UnityDataTool. Hai bảng thay thế prefab/mesh có marker bảo vệ. Bảng thay thế animation đọc được framing 44 row và không chứa sáu khóa dạng chuỗi. |
| Texture | **BLOCKED.** Chưa có chuỗi prefab → renderer → material → Texture2D của skin. Bảy bundle icon, NPC và nút cá nhân được kiểm thêm đều báo bảo vệ. Tên của các bundle này chỉ giúp khoanh phạm vi tìm. |
| Nguồn đóng gói sẵn | Split APK trên Redmi khớp SHA-256 bản sao. Đọc metadata của 421 mục `assets/bin/Data/`, thấy 23 Texture2D, 43 GameObject và 0 Mesh trong scope đó. Không có tên đồ họa ứng viên theo truy vấn. `custom15010` và `custom15011` là XML có nhóm camera. `LocalizedPrefab` trong APK có 37 dòng và 0 khóa khớp, còn `builtinResConfig` liệt kê một gói downloader. APK tự khai báo layout `1.64.1`, và scope này không đại diện toàn bộ DLC của patch `1.64.1.15`. |

Tra cứu tên bundle chỉ mục và các khóa battle/show cũng chưa tìm được catalog công khai cùng phiên bản. Nguồn chính thức mô tả cập nhật giữa mùa qua client. [Thông báo Garena ngày 10/12/2026](https://lienquan.garena.vn/dieu-chinh-giua-mua-pb-vet-nut-thoi-khong-10-12-2026/).

Phần còn thiếu để build gói đầy đủ là catalog hoặc bộ bundle đọc được có quyền sử dụng, cùng patch, nối ít nhất một trong sáu khóa tới prefab object và cung cấp các PPtr từ prefab đến Mesh và Texture2D. Để xét toàn bộ gói còn cần closure của mọi biến thể và phụ thuộc đã khai báo.

## Tái lập

Chuẩn bị bản sao đọc được theo đúng đường dẫn trong JSON. Các tệp game, BNK và dictionary được giữ cục bộ. Tool tạo JSON metadata, gồm ID, cạnh, kích thước và hash.

```powershell
python -m pip install UnityPy==1.25.4 zstandard==0.25.0
python tools/test_inspect_nakroth_dependencies.py
python tools/inspect_nakroth_dependencies.py $snapshot `
  --graph evidence/phase-4.1/nakroth-redmi-reference.json `
  --dictionary $dictionary --output $evidence
python tools/trace_nakroth_audio.py $snapshot --wwiser $wwiser `
  --audit evidence/phase-4.1/nakroth-15009-object-audit.json --output $audioTrace
python tools/inspect_nakroth_dependencies.py $snapshot `
  --graph evidence/phase-4.1/nakroth-redmi-reference.json `
  --dictionary $dictionary --catalog-followup --unity-data-tool $unityDataTool --output $catalogTrace
.\gradlew.bat "-Dlunarmod.verifyLocalSamples=true" "-Dlunarmod.localResourceTree=$snapshot" `
  "-Dlunarmod.generationEvidenceDir=$tempEvidence" :core:resource-kit:test `
  --tests '*recordsNakrothStockPrefabKeysForCatalogSearch'
python tools/inspect_nakroth_graphics.py $snapshot --apk $publicSplitApk `
  --seeds "$tempEvidence/nakroth-15009-prefab-seeds.json" `
  --dictionary $dictionary --unity-data-tool $unityDataTool --output $graphicsTrace
```

24 bài Resource Kit và năm bài công cụ Python chạy thành công. Bài đối chiếu khóa prefab cũng chạy riêng trên bản sao mới lấy từ Redmi. Phân tích đồ họa lặp lại cho JSON trùng byte, và việc dùng chung helper giữ kết quả kiểm catalog trước đó. [Bundle ứng viên Phase 4](../../evidence/phase-4/redmi-nakroth-dlc-2026-12-26.tsv).
