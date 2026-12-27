# Phase 4.3 — Tính khả thi của skin đầu tiên

**HOLD** cho một skin hoạt động trên Liên Quân VN. Chọn **`10501` (slot gốc `10500`)** làm ứng viên kiểm chứng tiếp theo, ưu tiên một cảnh preview lobby trên đích được phép. Đây là ứng viên có ít thay đổi cấu hình nhất trong bốn ca đo trên cùng APK gốc. Quyền sử dụng các tài nguyên đúng patch để tạo gói và quyền sửa đích runtime vẫn chưa được xác nhận. [So sánh ứng viên](../../evidence/phase-4.3/official-apk-candidate-comparison.json).

Mốc `7002134754340b9c20fe0a2771f00f13372b7720`. Kiểm toán ngày 27/12/2026 (UTC+07), bằng Resource Kit hiện có. Báo cáo dùng riêng bản sao Redmi `1.64.1.15|1823833`, bản nền trong split APK `1.64.1.14|1810130` và bằng chứng runtime Phase 4–4.2. [Phase 4](../phase-4/GAME_RESOURCE_INTEGRATION_CONTINUATION.md) · [Phase 4.1](../phase-4.1/NAKROTH_15009_DEPENDENCIES.md) · [Phase 4.2](../phase-4.2/FINAL_REPORT.md).

Lượt kiểm ngay sau mốc `eefe051` đã đọc trực tiếp metadata lobby `10501` trên Redmi đúng patch và bổ sung kiểm chứng về nguồn catalog, phạm vi gói và điều kiện chạy thử. [Readiness lobby `10501`](LOBBY_10501_READINESS.md).

## Audit 229 mục của Nakroth `15009`

Sinh lại ZIP tham chiếu trên bản sao Redmi cho đúng SHA-256 Phase 4.2. Cây `SkinPrefab` trong ActorInfo bằng nhau trước và sau. Các field thêm ở gốc đẩy chỉ số của `SkinPrefab` từ 6 lên 10. Bộ kiểm tổng quát trước đó coi vị trí tuyệt đối đổi là tham chiếu đổi. Audit này so lại từng khóa theo field và slot, bỏ chỉ số vị trí của field cấp gốc khi đối chiếu. Kết quả chỉ thu hẹp phạm vi điều tra. Đồ thị, `dependenciesComplete=false` và quyết định của installer giữ nguyên. [JSON 229 mục, vị trí trước/sau và nguồn](../../evidence/phase-4.3/nakroth-scope-audit.json).

| Số mục | Phạm vi xác minh |
| --- | --- |
| 135 | Chỉ có trong các slot stock khác. Gồm 124 prefab, 5 effect và 6 khóa khác, mọi vị trí tương đối trong slot giữ nguyên. Loại khỏi danh sách **đối chiếu delta** của `15009`. |
| 1 | Camera gốc `1501_HanXin_Cam` bị thay ở slot mặc định và vẫn còn ở các slot khác. Không thuộc danh sách đồ họa mới của `15009`. |
| 2 | `skill/Death` và `WrapperAI/Hero/HeroCommonAutoAI` giữ nguyên ở cấu hình dùng chung. Tiếp tục giữ bản nền, chưa đo ảnh hưởng runtime. |
| 10 | Khóa được đưa lên ActorInfo gốc. Có 3 LOD battle, 3 LOD lobby, camera, lobby node và 2 preload effect. Đây là khóa phải ưu tiên nối sang object cho những cảnh tương ứng. |
| 71 | Khóa effect ghi vào AssetRef hoặc Actions, khớp giá trị mới trong semantic diff. Cần mapping object và bằng chứng phạm vi cảnh. Hai mục Actions chưa đọc được nên danh sách này chưa đủ để khẳng định bao phủ trận đấu. |
| 9 | Ba bank và sáu event của skin. Phase 4.1 đã lần nhánh phát của sáu event trong hai locale. Kết quả có phạm vi theo hash của bank đã đọc và cần đối chiếu lại với bộ tệp của đích chạy thử. |
| 1 | Node gốc `SKIN`, dùng để xác nhận phạm vi closure. Đây là yêu cầu bằng chứng, không phải tệp payload. |

90 tham chiếu thuộc delta đã quan sát theo metadata (10 ActorInfo + 71 effect + 9 audio). Mỗi cảnh có thể dùng một tập con. Hiện chưa có bản đồ object và bằng chứng runtime để khẳng định tập con nào đủ. Những slot khác vẫn nằm trong ActorInfo được đóng gói. [Nhánh âm thanh và hash từng bank](../../evidence/phase-4.1/nakroth-15009-audio-trace.json).

## Chọn ứng viên

Chạy cùng `SkinGenerationEngine.transform`, `OverlayDependencyInspector` và resolver trên metadata đọc được từ split APK đã có của client chính thức `1.64.1.14`. APK khai báo marker `1.64.1.14|1810130`, cũ hơn bản nền Redmi trong audit Nakroth. Mỗi ứng viên dùng cùng kiểu đổi từ slot mặc định. Số node của đồ thị là thước đo phạm vi cần điều tra, có thể gồm các slot ngoài phạm vi như ca Nakroth.

| Ứng viên | Tệp dự kiến thay | Diff cấu hình | Node chưa xác minh | Mục Actions chưa đọc được |
| --- | ---: | ---: | ---: | ---: |
| **`10501`** | **4** | **85** | **81** | 14 |
| `14114` | 4 | 132 | 195 | 4 |
| Nakroth `15009` | 10 | 234 | 230 | 2 |
| `50111` | 10 | 142 | 208 | 11 |

`10501` có ActorInfo, AssetRef, heroSkin và phần Actions đọc được. Bộ kiểm không ghi nhận liên kết bank/event riêng của `10501` trong mẫu APK đã khảo sát. Cần xác nhận audio dùng chung trên đích và giới hạn preview ở cảnh mà có thể xác minh đầy đủ. Wiro chỉ có bằng chứng cấu hình khác patch và ZIP Edras còn bị khóa. Các mẫu đó thiếu lợi thế về quyền hoặc khả năng đối chiếu object. [Bằng chứng so sánh, marker và SHA-256 từng tệp](../../evidence/phase-4.3/official-apk-candidate-comparison.json) · [Kết quả nguồn trước đó](../phase-4/GAME_RESOURCE_INTEGRATION.md).

Các khóa lobby đo được của `10501` là `1052_LianPo_Show1`, `1052_LianPo_Show3` và camera dùng chung `1051_LianPo_Cam`, dưới `Prefab_Characters/Prefab_Hero/105_LianPo/`. ActorInfo không khai báo lobby node riêng trong slot này. Các field `ArtSkinLobbyIdleShowLOD` và `PreloadAnimatorEffects` cũng cần được đối chiếu cho cảnh preview. JSON lưu toàn bộ 81 khóa chưa xác minh, nguồn và đánh giá closure chạy thử. [Closure ứng viên `10501`](../../evidence/phase-4.3/candidate-10501-closure.json).

## Closure và đầu vào tối thiểu

Ưu tiên `REFERENCE_ONLY` nếu đích đã có sẵn và sẽ nạp đúng object cần thiết. Xác minh từ khóa stock của `10501` đến prefab trong `m_Container` hoặc catalog có thẩm quyền, rồi lần `SerializedFile` + `PathID`, Renderer → Mesh/Material/Texture2D, rig/Animator/AnimationClip, preload, external và tệp stream. Nếu preview kích hoạt effect/audio, thêm các nhánh thực sự được gọi hoặc xác nhận chúng tái sử dụng bản nền. Từng tệp vật lý hiện diện tại đích có SHA-256 để LunarMod đối chiếu. Chỉ cân nhắc thêm payload nếu một phụ thuộc cần thiết thực sự thiếu tại đích và được phép dùng trong gói.

1. **Bản nền và quyền dùng.** Cần metadata của `10501` theo build và marker của **đích thử**. Nếu đích giữ patch Redmi thì cần đúng `1.64.1.15|1823833`. Kèm bản đọc được hoặc catalog/export có quyền sử dụng cho prefab/camera/node của cảnh lobby và toàn bộ phụ thuộc của chúng. Cần xác định những Actions nào được nạp trong cảnh hoặc có nguồn đọc hợp lệ cho các mục liên quan. Bản ghi APK cũ chỉ dùng để ưu tiên ứng viên.
2. **Đích runtime được phép sửa và có thể quan sát.** Cần một bản client hoặc môi trường thử nghiệm được phép sửa đúng scope. Ghi phiên bản, marker, path, hash gốc và manifest của gói thử để dùng luồng `GameResourceTarget` hiện có. Garena liệt kê can thiệp mod skin trong quy định xử phạt. Quyền đọc từ ADB/Shizuku chỉ xác nhận truy cập Android. [Quy định Garena](https://lienquan.garena.vn/cac-hanh-vi-bi-xu-phat-va-thoi-han-khoa/) · [Thông báo về client](https://lienquan.garena.vn/thong-bao-ve-viec-xu-ly-client-khong-chinh-thuc-tai-viet-nam/).
3. **Bằng chứng nạp và phục hồi.** Trên đích đó, ghi kết quả baseline của cùng cảnh, build và check bằng Studio, cài bằng installer và đọc lại hash. Mở lại cảnh ở phiên nạp mới, đối chiếu object/LOD thực nạp, hình ảnh và âm thanh nếu cảnh có phát. Restore bằng giao dịch đã ghi, so SHA-256 các tệp đích với baseline và mở lại cảnh để xác nhận hành vi gốc.

## Kết quả nghiệm thu

| Hạng mục | Trạng thái |
| --- | --- |
| So sánh ứng viên và audit Nakroth | **VERIFIED** ở mức cấu hình và delta. Dùng snapshot, split APK có SHA-256 và hai kiểm tra JVM chạy trên dữ liệu thật. |
| Closure `10501` và ZIP để cài trên game | **BLOCKED**. Chưa có catalog object đúng patch hoặc đích được phép. Phase này đo plan của `10501` và sinh lại riêng ZIP nghiên cứu Nakroth trong thư mục tạm để đối chiếu hash. |
| Giao dịch và restore | **VERIFIED trong phạm vi cũ**. Phase 4 thực hiện trên bản sao Nakroth qua SAF, khôi phục SHA-256 2/2 tệp. Phase 4.2 xác minh bốn tệp và rollback trên đích riêng ứng dụng. Không lặp giao dịch trên các fixture cũ trong phase này. [Phase 4 SAF](../../evidence/phase-4/emulator-saf-real-nakroth-2026-12-26.txt) · [Phase 4.2 Android](../../evidence/phase-4.2/android-runtime.json). |
| Runtime Liên Quân và restore trên game | **BLOCKED**, chưa thực hiện. Không có đích được phép để cài và quan sát game nạp `10501`. Lúc kiểm, ADB không liệt kê thiết bị. |
| Hồi quy | **VERIFIED**. 67 bài JVM trong Resource Kit, Visual Catalog, App và Studio, cùng 6 test Python đều qua. |

**Quyết định sản phẩm** · Giữ **HOLD** đến khi có đủ dữ liệu và môi trường cho đúng một cảnh có thể quan sát. Khi hai điều kiện đó có bằng chứng, chạy thử `REFERENCE_ONLY` theo pipeline hiện tại. Kết quả nạp và restore trên chính đích mới là cơ sở cho **GO** trong phạm vi đã đo.

## Tái lập

Trỏ `$snapshot` tới thư mục gốc của snapshot Redmi đã khảo sát và `$splitApk` tới bản sao split APK đã cung cấp. Chỉ cần metadata đọc được cùng dictionary cục bộ đang dùng cho test mẫu trước đó. Tệp ZIP nghiên cứu và byte game nằm ngoài Git.

```powershell
New-Item -ItemType Directory -Path $evidenceOut -Force | Out-Null
.\gradlew.bat '-Dlunarmod.verifyLocalSamples=true' `
  "-Dlunarmod.localResourceTree=$snapshot" "-Dlunarmod.localApkPath=$splitApk" `
  "-Dlunarmod.generationEvidenceDir=$evidenceOut" :core:resource-kit:test --tests '*FirstWorkingSkinAuditTest'
```
