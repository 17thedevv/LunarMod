# Đối chiếu phụ thuộc Nakroth 15009

Đọc qua ADB UID 2000 trên Redmi K50 Ultra `22081212C`, Android API 35, ngày 27/12/2026 (UTC+07). Client VN `1.64.1.14`, marker `1.64.1.15|1823833`. Mỗi tệp kiểm có SHA-256 riêng trong [evidence JSON](../../evidence/phase-4.1/nakroth-15009-object-audit.json). Đồ thị đầu vào là [đồ thị Phase 4.1](../../evidence/phase-4.1/nakroth-redmi-reference.json).

| Hạng mục | Kết quả |
| --- | --- |
| G4 tài nguyên đa thành phần | **PARTIAL**. `BattleBank` có 1.889 row, `LobbyBank` 963 và `ACHeroBank` 118 trong lượt đọc này. Cả 2.970 row đều có đúng một thành phần. Ba row Nakroth vẫn xác nhận SFX, VO và Show. Số row BattleBank/LobbyBank khác bản sao trước dù marker vẫn giống nhau, do đó evidence ghim theo hash từng tệp. |
| G4 Motion và Battle Effect | Đọc thành công framing MSES v7 của 1.498 row BattleEffect, 413 row Motion và 208 row Huanhua Battle Effect. Bảng Huanhua có row khóa `15009` dài 88 byte. Ý nghĩa các trường lồng nhau và liên kết rig, animation hoặc effect vẫn chưa xác minh. |
| G7 âm thanh | **VERIFIED** ở mức Wwise object trong phạm vi mẫu. Ba tên bank từ bản ghi MSES khớp Bank ID trong cả năm BNK. Sáu Short ID có trong HIRC v135. VO chứa năm event, Show chứa một, cùng kết quả cho tiếng Việt và tiếng Anh. Cả 20 cạnh Event → Action trong hai locale trỏ tới Action có mặt. Bốn event VO mỗi locale có nhánh trực tiếp Sound → mục DIDX `231799714`, khớp cả ID và kích thước media. Hai event Portal còn nhánh container. Voice Move và Show còn đường phụ thuộc qua container hoặc đối tượng không có trong HIRC cục bộ. |
| G7 đồ họa | **BLOCKED** ở mức object. Đối chiếu 219 khóa đồ họa/tham chiếu không cho ánh xạ object exact trong các nguồn đã kiểm. Sáu bundle battle/show bản thấp báo bảo vệ, bổ sung cho bảy bundle ứng viên đã ghi ở Phase 4. |
| Closure và `FULL_RESOURCE_PACKAGE` | **BLOCKED**. Cần object catalog đúng patch và hash tệp nguồn, có đường dẫn chính xác, SerializedFile + PathID, và các cạnh preload/external đã resolve cho model, texture, material, rig, animation và effect. Audio cũng còn các nhánh nêu trên. Gói Nakroth vẫn ở mức `REFERENCE_ONLY`. |

## Các nguồn catalog đã kiểm

- `filelist.json` khai báo patch và gói phân phối. `Android.manifest` trỏ tới `resourceverificationinfosetall.assetbundle`. UnityPy 1.25.4 mở bundle đó nhưng không có SerializedObject. Tệp UnityFS `Android` dừng với parser chuẩn, được ghi `UNSUPPORTED`.
- `CurrentDLCFilesName.txt` và `LastDLCFilesName.txt` có revision `1823833` và danh sách ID số. `dlc_crclist.txt` có 34.228 cặp số. `apollo_reslist.flist` và `filelistcheck.res` còn opaque. `LocalizedPrefab.txt` có marker bảo vệ đã biết. Manifest effect đọc được nhưng không có khóa exact trong phạm vi đồ thị.
- Các kết quả tra công khai không cung cấp object catalog theo đúng build. Tài liệu Unity mô tả cách đối chiếu `m_Container`, preload và PPtr. Wwise parser tham chiếu được dùng để kiểm tra layout metadata v135. [Unity AssetBundle format](https://github.com/Unity-Technologies/UnityDataTools/blob/main/Documentation/assetbundle-format.md) · [Wwiser Short ID](https://github.com/bnnm/wwiser/blob/master/doc/WWISER.md) · [Wwiser parser](https://github.com/bnnm/wwiser/blob/master/wwiser/parser/wparser.py).

## Tái lập

Chuẩn bị bản sao đọc được theo đúng đường dẫn trong JSON. Các tệp game, BNK và dictionary được giữ cục bộ. Tool tạo JSON metadata, gồm ID, cạnh, kích thước và hash.

```powershell
python -m pip install UnityPy==1.25.4 zstandard==0.25.0
python tools/test_inspect_nakroth_dependencies.py
python tools/inspect_nakroth_dependencies.py $snapshot `
  --graph evidence/phase-4.1/nakroth-redmi-reference.json `
  --dictionary $dictionary --output $evidence
```

Bộ kiểm có ba test cho đối chiếu event, Action vắng, Event bị cụt và DIDX vượt phạm vi DATA. Hai lượt phân tích cùng snapshot cho JSON trùng byte. [Evidence mới](../../evidence/phase-4.1/nakroth-15009-object-audit.json) · [Bundle ứng viên Phase 4](../../evidence/phase-4/redmi-nakroth-dlc-2026-12-26.tsv).
