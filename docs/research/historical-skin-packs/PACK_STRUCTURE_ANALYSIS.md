# Mổ cấu trúc và đối chiếu baseline

Kiểm kê ngày **28/12/2026**. [Evidence JSON](../../../evidence/historical-skin-packs/inventory.json) chứa tên, kích thước nén và giải nén, method, CRC khai báo, phần mở rộng, nhóm và trạng thái xác minh từng tệp. SHA-256 từng tệp chỉ có khi thực sự đọc byte. Các số dưới đây đếm tệp, trừ bản ghi thư mục.

Lượt bổ sung sau review đã đọc nội dung hai bản camera `7` và `10`, gồm một diff XML xác minh được. Mức kiểm header dưới đây là kết quả của lượt kiểm kê ban đầu. [Audit bổ sung](COMMUNITY_GENERATOR_AUDIT.md#đối-chứng-skins-diffusion-và-gói-cộng-đồng)

## Kết quả trên archive

| Mẫu | Kích thước ZIP / tổng tệp sau giải nén khai báo | Số tệp và cấu trúc | Phân loại và phạm vi |
| --- | --- | --- | --- |
| Airi Fatal Duo `1.37.1` | 601.184 / 1.256.253 B | 32 tệp WinZip AES và 16 bản ghi thư mục. 28 XML rời trong `Ages/.../skill`, một ActorInfo và ba `.assetbundle` bên dưới thư mục tên gói. Không manifest hoặc đường dẫn bank hiện trong mục lục. | **UNKNOWN**. Bố cục gợi ý **HYBRID · INFERRED**. **VERIFIED** mục lục bằng HTTP 206, **BLOCKED** body và chữ ký tệp. |
| Nakroth Lab `1.64.1` | 5.091 / 4.960 B | 2 Deflate, `AssetRefs` và `Prefab_Characters`, không `manifest.json`. Kiểm CRC 2/2. | **REFERENCE_ONLY · VERIFIED** theo nội dung và diff. Closure baseline còn mở. |
| Camera `1.62.1`, bản `10` | 501.425 / 590.089 B | 2 Deflate, 5 bản ghi thư mục, cùng nhánh `Ages/Prefab_Characters/Prefab_Hero`. Không manifest trong mục lục. | **UNKNOWN** theo taxonomy Skin Pack. Release gắn nhãn camera. **VERIFIED** mục lục và header hai tệp. CRC ghim trong mục lục, chưa xác minh cả tệp. |
| Edras | 276.225.325 / 276.210.663 B | 36 tệp ZIP method 99, 32 bản ghi thư mục. Có 13 đường dẫn `.assetbundle`, 8 `.bnk`, 15 tệp khác. Không manifest hiện trong mục lục. | **UNKNOWN**. Bố cục gợi ý **HYBRID · INFERRED**. Nội dung **BLOCKED**, không xác nhận asset hoặc closure từ tên. |
| Databin `1.64.1` | 303.990 / 297.565 B | 29 bảng `.bytes`, 11 bảng trong `Databin/Client/Sound`, 18 bảng thuộc các nhóm cấu hình khác. Kiểm CRC 29/29. | **UNKNOWN** theo phạm vi Skin Pack. **VERIFIED** bao ngoài, 24 tệp `ZSTD_WRAPPED` và 5 marker `PROTECTED_LIKELY`. Không có đường dẫn `.bnk` hoặc `.wem`. |
| Studio fixture `1.64.1` | 987 / 920 B | 2 Deflate gồm manifest 691 B và AssetRef 229 B. Kiểm CRC 2/2 và SHA trong manifest. | **REFERENCE_ONLY · VERIFIED** trên fixture Studio. Đối chứng hạ tầng. |

SHA-256 tính lại trực tiếp cho Nakroth `ad0808369c9ba823697f6fa8a6bfa0f28e65344fd3c1c55c820d2a43ec36582e`, Edras `e5ae8813aef1b7aaf066af13eceb0ec8596f451c45e5c7ab909a8f8b788bdcc8`, Databin `4267a35755561604002268aa02e3b0c1c280ef36ee06b8584e3275fe5bbc1d38`. Camera `10` có digest GitHub `bc71ceb89ca0a6bc8bf65fbdd4d7444a890aa9cb99eecde047ded278afc17a8d` theo API công bố, chưa tính lại toàn archive. [Evidence JSON](../../../evidence/historical-skin-packs/inventory.json) · [Release Camera](https://github.com/lilknighthood/AOV-Mod-Releases/releases/tag/v2026.05.05.1645)

`REFERENCE_ONLY` là overlay đổi tham chiếu và dựa vào tài nguyên đích. `ASSET_ONLY` cần kiểm được asset vật lý cấp kèm và phạm vi không có tệp cấu hình đổi tham chiếu. `HYBRID` cần bằng chứng cho cả hai phần. `FULL_RESOURCE_PACKAGE` cần kiểm đủ closure trong gói cho phạm vi đã khai báo. `UNKNOWN` áp dụng khi còn thiếu bằng chứng phân loại. Không mẫu nào ở đợt này đủ bằng chứng để gắn nhãn `ASSET_ONLY`, `HYBRID` hoặc `FULL_RESOURCE_PACKAGE` ở mức xác minh nội dung.

### Các lớp container

- Nakroth dùng ZIP ngoài `50 4B 03 04` với Deflate. `150_AssetRef.bytes` có wrapper `22 4A 00 EF`, frame magic Zstandard `28 B5 2F FD` ở offset 8 và dictionary ID `188962279`. `Actor_150_Infos.pkg.bytes` là một ZIP lồng, hai thành viên của ZIP lồng có header Zstandard wrapper. Trong Databin, CRC ZIP xác nhận đúng byte của thành viên, kể cả 5 tệp có marker bảo vệ ở lớp trong. [Bộ nhận diện header](../../../core/resource-kit/src/main/kotlin/com/lunarmod/resourcekit/AovZstdEnvelope.kt)
- Camera `10` có `Actor_530_Actions.pkg.bytes` 80.999 B, nén 72.438 B, CRC khai báo `5a72dae4`, và `CommonActions.pkg.bytes` 509.090 B, nén 427.843 B, CRC khai báo `ae4290a3`. Cả hai bắt đầu bằng `50 4B 03 04` sau khi đọc một đoạn đầu Deflate. Bốn biến thể giữ nguyên danh sách tên và cùng Deflate. CRC khai báo khác nhau cho cả hai đường dẫn giữa các biến thể. Phần body chưa được đối chiếu.
- Airi dùng WinZip AES method `99`, extra `0x9901` ghi `AE-2`, strength `3` và method bên trong `8` (Deflate). Theo mục lục, tổng kích thước nén là 586.076 B. 32 tệp có CRC khai báo `00000000`. Kích thước và CRC ở các record thư mục hiện giá trị thô `0xffffffff`, không cộng chúng vào tổng kích thước tệp. Ba đường dẫn `.assetbundle` đều mang ID `130` và chia nhóm icon với loại battle. Tiêu đề gói Airi không đủ để suy ra mapping hero/skin hoặc object được sửa. Nguồn công bố có nhắc âm thanh nhưng mục lục không liệt kê bank/media riêng. Không có SHA-256 công bố hoặc hash tính lại cho archive đọc qua range. [MediaFire](https://www.mediafire.com/download/5lknkimgpxqpq1s)
- Edras dùng WinZip AES method `99`, extra field `0x9901` công bố `AE-1`, strength `3` (AES-256) và method nén trong `0` (Store). CRC mục lục là `00000000` cho 36 tệp. Ghi nhận nguyên trạng metadata. Chưa có xác nhận chữ ký hoặc integrity của bất kỳ payload nào. Trong 15 tệp còn lại có AssetRef, ActorInfo, nhóm `Ages`, Databin, bản địa hóa và ba `.pkg.bytes` ở gốc. Đối chiếu trước đây chỉ tìm thấy 19/36 đường dẫn trong split APK được khảo sát, 17 đường dẫn còn lại ngoài phạm vi snapshot. [Đối chiếu Phase 4](../../phase-4/GAME_RESOURCE_INTEGRATION.md)

## Trước và sau trên Nakroth 15009

Baseline cục bộ có ba tệp được băm lại và khớp hoàn toàn với bản đối chiếu Lab. Hai tệp đầu cũng khớp SHA-256 của đầu ra Lab khi đọc lại ZIP. So sánh chỉ áp dụng cho tập ba tệp đã kiểm.

| Đường dẫn dưới `Resources/1.64.1` | Baseline | Gói | Kết quả |
| --- | ---: | ---: | --- |
| `AssetRefs/Hero/150_AssetRef.bytes` | 1.608 B | 1.783 B | **CHANGED**. Lab ghi 71 field thay đổi. Ví dụ `hurtParticlesInFirstLayer` chèn nhánh `15009` vào khóa prefab effect. |
| `Prefab_Characters/Actor_150_Infos.pkg.bytes` | 3.014 B | 3.177 B | **CHANGED**. ZIP lồng có 2/2 tên như cũ. `150_HanXin_actorinfo.bytes` đổi hash, `150_HanXin_Tutorial3_actorinfo.bytes` giữ nguyên hash. Không có member thêm hoặc mất. |
| `Databin/Client/Actor/heroSkin.bytes` | 161.730 B | Không có | **BASELINE_ONLY**. Gói không cung cấp một thay đổi cho tệp này. |

ActorInfo có 39 field thêm, 13 field đổi và 14 field mất theo biểu diễn cây đã làm phẳng của Lab. Một giá trị `ArtLobbyShowLOD` đổi từ `1501_HanXin_Show1` sang `15010_HanXin_Show1`. Số `15010` là phần khóa được quan sát, nên việc đối chiếu object phải đi qua catalog thay vì ép khóa khớp chữ số `15009`. Bản kiểm Resource Kit trước đó ghi `compared=2 introduced=71 retargeted=148 supplied=0`. Đây là số phát hiện tham chiếu theo quy tắc của Resource Kit, còn số của Lab đếm field diff. [Bản kê hai ví dụ](../../../evidence/historical-skin-packs/inventory.json) · [Log Resource Kit](../../../evidence/phase-4/nakroth-reference-diff-2026-12-26.txt)

Hai tệp cấu hình không cung cấp Mesh, Material, Texture2D, AnimationClip hoặc bank Wwise. Object identity cho prefab, model, texture và animation đích vẫn **BLOCKED** bởi thiếu catalog đọc được khớp build. Bằng chứng Wwise đã có đối với `1.64.1.15` ghi 12 lần xuất hiện của 6 Event ShortID trong 4 bank, với record Action/MediaID và trạng thái media. Đây là đối chiếu metadata của snapshot, tách riêng khỏi việc ZIP có cấp bank và việc game phát âm thanh. Với Edras, sự thay đổi của từng `.bnk`, các `BKHD`/HIRC và object đồ họa đều chưa kiểm được. [Audio trace](../../../evidence/phase-4.1/nakroth-15009-audio-trace.json) · [Closure Nakroth](../../../evidence/phase-4.2/nakroth-closure.json)

## Tái lập

1. Đối chiếu file ID, kích thước và nguồn cục bộ từ `local_archives` trong JSON. Dùng Lab `779115d` và Resource Kit của baseline nêu trong JSON. Chạy CLI dưới đây trên mẫu cục bộ được phép. Với Edras, dừng ở mục lục ZIP. [Evidence JSON](../../../evidence/historical-skin-packs/inventory.json)
2. Dùng `zipfile.ZipFile.infolist()` để đối chiếu mục lục. Với ZIP đọc được, dùng `ZipFile.read()` kiểm CRC và tính `hashlib.sha256()` trên member. Dùng `ModPackageInspector.inspectZip()` và `AovZstdEnvelope.inspect()` trên 32 byte đầu để đối chiếu loại wrapper. Mở lại `Actor_150_Infos.pkg.bytes` bằng `ZipFile(BytesIO(...))`, chạy cùng cách trên bản gốc và bản sửa rồi so SHA theo tên. So hash baseline và ZIP với `comparison.json` bên cạnh trial của Lab trước khi dùng diff trường đã lưu.
3. Với Camera `10`, yêu cầu `Range: bytes=501403-501424` trên URL release trực tiếp. Kiểm HTTP 206 và `Content-Range` chính xác. Bản ghi cuối ZIP chỉ đến mục lục `500786-501402`. Các range còn lại trong JSON gồm hai local header và đoạn đầu Deflate của hai tệp cấu hình, mỗi tệp chỉ đọc ra tối đa 12 byte đầu. Đối chiếu đủ 7 record mục lục và không dùng CRC khai báo làm kết quả kiểm body. Ba biến thể còn lại chỉ cần hai range mục lục tương ứng. [Release công khai](https://github.com/lilknighthood/AOV-Mod-Releases/releases/tag/v2026.05.05.1645)
4. Với Airi, dùng nút tải công khai của trang phát hành để xác định URL file và dùng HEAD xác nhận `Content-Length` 601.184 B. Đọc đúng hai HTTP 206 range `601162-601183` và `593235-601161`, kiểm chữ ký EOCD `50 4B 05 06` và mở `central directory + EOCD` bằng `zipfile`. Tổng cộng đọc 7.949 byte mục lục và EOCD, không yêu cầu range nào của member. [Trang phát hành](https://www.mediafire.com/download/5lknkimgpxqpq1s)

```powershell
$env:PYTHONPATH = 'D:\Games\LunarMod-Lab\src'
$archive = 'D:\Games\LunarMod-Lab\artifacts\skin-15009-1.64.1\LunarMod-15009-1.64.1-reference-trial.zip'
& 'D:\Games\LunarMod-Lab\.venv\Scripts\python.exe' -m lunarmod_lab inspect $archive --sha256 --json "$env:TEMP\nakroth-inventory.json"
Get-FileHash -Algorithm SHA256 -LiteralPath $archive
```
