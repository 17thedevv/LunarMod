# Gói thực tế và đầu ra LunarMod

Đối chiếu code tại `1ac276452270399d5517543f32b85f2507e06490` với các quan sát đóng gói và diff tại [phân tích mẫu](PACK_STRUCTURE_ANALYSIS.md).

## 1. Gói thực tế khác ở đâu?

Airi có thư mục tên gói bọc `Resources/1.37.1`, cấu hình XML rời và đường dẫn bundle. Edras có cây tương đối và cả nhóm bank. Camera và gói thử Nakroth đều có thể là ZIP tài nguyên thuần, đã có root phiên bản. Các mục lục bên ngoài đã kiểm không có `manifest.json`. Studio có chế độ ZIP raw và chế độ có manifest. Manifest Studio ghi phiên bản, mapping, hash và metadata sinh gói hoặc closure khi cần. Phần chênh đáng kể là bố cục archive, lượng tài nguyên cấp kèm và dữ liệu kiểm chứng mà Studio mang theo. [Định dạng export](../../../core/resource-kit/src/main/kotlin/com/lunarmod/resourcekit/ModPackageKit.kt) · [Manifest kiểm trên Android](../../../evidence/phase-4.1/studio-android-runtime.json)

## 2. LunarMod đã triển khai đúng phần nào?

- `ModPackageInspector` và `VerifiedModPayload` đã có nền tảng để nhận ZIP ngoài, nhận diện ZIP được bảo vệ, kiểm đường dẫn và phân biệt metadata ZIP với tệp đọc được. Chạy Resource Kit lần này nhận Nakroth và Databin là `EXTERNAL_MOD_ZIP`, Studio là `LUNARMOD_VERSIONED_PACK` và Edras có đúng 36 entry được đánh dấu mã hóa. [Inspector](../../../core/resource-kit/src/main/kotlin/com/lunarmod/resourcekit/ModPackageKit.kt) · [Payload verification](../../../core/resource-kit/src/main/kotlin/com/lunarmod/resourcekit/VerifiedModPayload.kt) · [Kết quả](../../../evidence/historical-skin-packs/inventory.json)
- `SkinGenerationEngine` và `PackageDependencyClosure` đã tách overlay tham chiếu khỏi package có asset, cũng như tách phụ thuộc do ZIP cấp khỏi phụ thuộc có sẵn tại đích. Giữ closure cho thao tác cài được xác nhận và kiểm tra hash baseline khi dựa vào tài nguyên resident. [Engine](../../../core/resource-kit/src/main/kotlin/com/lunarmod/resourcekit/SkinGenerationEngine.kt) · [Closure](../../../core/resource-kit/src/main/kotlin/com/lunarmod/resourcekit/PackageDependencyClosure.kt) · [Nghiệm thu Phase 4.2](../../phase-4.2/FINAL_REPORT.md)
- Asset Editor đã hoàn thành quy trình PNG → Texture2D → bundle → ZIP → render và restore trên Unity `2022.3.62f3` được phép. Resolver và adapter có cách định danh object, kiểm dependency/preload và kiểm lại bundle sau ghi. `GameResourceTarget` và `UnifiedPackageInstaller` đã đảm nhiệm ánh xạ vùng đích, giao dịch và restore. [Adapter](../../../tools/unity_texture_adapter.py) · [Resolver](../../../tools/resolve_unity_resources.py) · [Game resource target](../../../app/src/main/java/com/lunarmod/app/feature/installer/GameResourceTarget.kt) · [Installer](../../../app/src/main/java/com/lunarmod/app/feature/installer/UnifiedPackageInstaller.kt) · [Runtime evidence](../asset-based-skin/FINAL_VALIDATION.md)

## 3. Bước nào có thể rút gọn?

- Kiểm kê chỉ cần dữ liệu central directory, signature và test CRC trong phạm vi đọc được. Có thể ghi kết quả cấu trúc ngay cả khi thiếu baseline. Để phân tích tham chiếu, chỉ đi tiếp đến trường đã đổi và catalog liên quan. Việc tìm model, texture, animation hoặc audio của toàn bộ hero trước khi đọc một overlay nhỏ làm tăng phạm vi mà không giúp trả lời gói đổi gì.
- Định phạm vi theo tính năng. Lobby preview, effect trong battle và bank âm thanh có closure khác nhau. Giữ node dùng chung hoặc transitively reachable khi chúng thực sự được nạp. 229 node Nakroth từ nghiên cứu trước vẫn là bằng chứng về phạm vi closure đã duyệt lúc đó, chưa đủ để biến tất cả thành đầu vào bắt buộc cho một chỉnh sửa cục bộ. [Audit phạm vi](../../phase-4.3/FINAL_REPORT.md) · [Checklist lobby](../../phase-4.3/LOBBY_10501_READINESS.md)
- Với gói tham chiếu cần tài nguyên resident, giá trị thực của manifest là ràng buộc version và SHA của phụ thuộc ở đích. Với tư liệu nghiên cứu, có thể giữ evidence ngoài ZIP để đọc và so diff. Xác minh đường dẫn, phạm vi được phép, backup và restore trước khi ghi đích vẫn thuộc luồng giao dịch hiện có. [Hợp đồng closure](../../phase-4.2/DEPENDENCY_CLOSURE.md)

## 4. Module hoặc định dạng nào còn thiếu?

| Khoảng trống | Bằng chứng và điều kiện để xử lý |
| --- | --- |
| Bố cục thư mục bọc | Probe `ModPackagePaths` trên tên member Airi cho `isSafeRelativePath=false` và `OTHER` khi giữ thư mục phát hành có `[]`. Cùng đường dẫn bắt đầu tại `Resources/1.37.1` cho `true` và `ASSET_BUNDLE`. Hàm projection với đường dẫn nguyên hiện đặt thêm một root `Resources` bên ngoài. Đây là chênh bố cục đầu vào có thể tái lập bằng chuỗi đường dẫn, độc lập với việc đọc ZIP AES. Nếu có mẫu wrapper tương tự đọc được và cần import, kiểm một phép bỏ thư mục bọc ở biên import và chạy lại kiểm path/collision trên tên kết quả. [Probe và tên](../../../evidence/historical-skin-packs/inventory.json) · [Code đường dẫn](../../../core/resource-kit/src/main/kotlin/com/lunarmod/resourcekit/ModPackageKit.kt) |
| Profile cấu hình lịch sử | Tên XML rời và ActorInfo trực tiếp ở Airi khác tên package trong các mẫu mới. Thiếu body gốc/sửa để xác nhận cách serialize, field và nhu cầu adapter. Không cần parser mới để báo bố cục. [Ma trận](CROSS_VERSION_COMPARISON.md) |
| Profile AOV graphics và catalog | Cần một bundle đọc được có nguồn, target cùng build và bảng ánh xạ prefab tới renderer/material/texture hoặc model. Giữ `SerializedFile`, `PathID`, class, external dependency và preload. Chọn profile hiện có hoặc bổ sung đúng biến thể sau khi header và object model đã đo được. [Audit upstream](../asset-based-skin/AOV_UABE_TECHNICAL_AUDIT.md) · [Blocker format](../asset-based-skin/AOV_FEASIBILITY_UPDATE.md) |
| Map audio liên phiên bản | Wwise Event ShortID/HIRC/MediaID có bằng chứng trên snapshot Nakroth, chưa có cặp bank đúng cùng nội dung qua hai build. Chỉ mở rộng khi chỉnh sửa có audio hoặc nhánh tham chiếu bắt buộc. [Audio trace](../../../evidence/phase-4.1/nakroth-15009-audio-trace.json) |

## 5. Dùng chung kiến trúc qua nhiều phiên bản được không?

Có thể dùng chung các bước kiểm kê → giải profile → semantic diff/closure → xuất → cài và restore. Phần dùng chung đã có trong Resource Kit, Studio và Installer. Các mapping cần kiểm theo khu vực, nhãn thư mục, build và loại tài nguyên. Khi cùng loại archive nhưng khác wrapper, layout hoặc object map, chọn profile dựa trên header và mẫu cùng phiên bản. Việc nạp trên client phải được kiểm riêng theo build. [So sánh theo lớp](CROSS_VERSION_COMPARISON.md#dữ-liệu-đóng-gói-và-cơ-chế)

## 6. Modder sửa tham chiếu, asset vật lý hay cả hai?

Quan sát được cả hai thao tác. Phát Mod và P MOD LQ cho bằng chứng chỉnh dữ liệu điều khiển. Mod Tùm Lum cho bằng chứng quy trình chỉnh và ghép texture. Airi và Edras liệt kê cả cấu hình và tên asset vật lý, gợi ý cách đóng gói kết hợp. Hai archive đang được kiểm ở mức mục lục nên chưa biết asset được chỉnh tay, lấy lại từ tài nguyên sẵn có, hay chỉ được chép kèm. Tập mẫu có thiên lệch truy cập và không đủ để ước tính kiểu nào phổ biến nhất. [Nguồn và phạm vi](SOURCE_INVENTORY.md) · [Cấu trúc Airi, Edras và Nakroth](PACK_STRUCTURE_ANALYSIS.md)
