# Phase 4.2 — Phân giải tài nguyên và kiểm tra gói

Baseline `eac1aa48849d6bac429d80e3a14f709d2fe0f969`, nhánh `phase-4.2/resource-resolution`. [Nghiệm thu Phase 4.1](../phase-4.1/FINAL_REPORT.md).

## Closure của gói

Resolver phân biệt node có tài nguyên trong ZIP với node dựa vào bản nền. Mỗi tệp đã xác minh ghi rõ đường dẫn, SHA-256 và nguồn `PACKAGE` hoặc `TARGET_BASELINE`. Bản kê còn lưu các node treo, sai phiên bản, mơ hồ, thiếu bằng chứng hoặc bị bảo vệ. Studio hiển thị phân loại, lý do và nguồn từng mục.

| Loại | Điều kiện |
| --- | --- |
| `REFERENCE_ONLY` | ZIP chứa cấu hình tham chiếu. Có thể đạt closure bằng tài nguyên sẵn ở đích. Bản nghiên cứu thiếu evidence vẫn ghi `dependenciesComplete=false`. |
| `RESOURCE_OVERLAY` | ZIP mang thêm tệp vật lý, phần phụ thuộc đã xác minh còn lại nằm tại đích. |
| `FULL_RESOURCE_PACKAGE` | Closure đã được xác minh và toàn bộ tệp của closure nằm trong ZIP. |
| `INCOMPLETE_PACKAGE` | Có tham chiếu xác định là thiếu hoặc sai phiên bản, hoặc có tệp vật lý mà closure chưa bao phủ. |

Closure cần ánh xạ object đúng phiên bản và danh sách cạnh đã kiểm. Trình cài dùng manifest để đối chiếu tệp trong ZIP, băm lại phụ thuộc của bản nền trước khi cài và kiểm lại chúng trước lúc ghi nhận hoàn tất. Nếu hash đích đổi trong giao dịch, trình cài dùng rollback hiện có cho các tệp đã ghi. Gói dùng bản nền luôn giữ manifest, kể cả khi Studio được yêu cầu xuất raw. Gói cũ không có metadata tạo gói đi theo hợp đồng cũ. Gói tạo bởi Studio mà thiếu bản kê closure không đủ dữ liệu để xác minh tệp tại đích.

Closure chỉ có giá trị trong phạm vi catalog đã xác minh. Bản kê xác nhận nguồn và tính toàn vẹn từng tệp. Kiểm thử runtime là một tiêu chí riêng. [Báo cáo kỹ thuật closure](DEPENDENCY_CLOSURE.md).

## Resolver Unity

Lớp UnityPy dò chính xác address trong `m_Container`, giữ ID theo bộ `bundle / SerializedFile / PathID`, lần `m_PreloadTable`, các PPtr trong TypeTree và phạm vi stream. Prefab mẫu `alienprefab` xác minh chuỗi GameObject → SkinnedMeshRenderer → Mesh và Renderer → Material → Texture2D. Stream texture nằm trong `.resS` và hợp lệ theo kích thước. Resolver cũng lấy được Animator. Test đồ thị xác minh Animator → Controller → AnimationClip qua một SerializedFile ngoài.

Lớp UnityDataTool xử lý bộ mẫu v2.7.0 mà UnityPy hiện chưa đọc được TypeTree. Với `assetbundleroot` và `serializationdemo`, cùng một SerializedFile/PathID được giải khi có bundle phụ và được báo vắng khi bỏ bundle đó. Ba bundle khác nằm ngoài tập kiểm nên closure của mẫu này vẫn mở. [Bằng chứng UnityPy](../../evidence/phase-4.2/unity-graphics-objects.json) · [Bằng chứng UnityDataTool](../../evidence/phase-4.2/unity-external-objects.json) · [Nguồn mẫu Unity](https://github.com/Unity-Technologies/UnityDataTools/tree/v2.7.0/TestCommon/Data).

## Nakroth 15009

Tái sử dụng snapshot `1.64.1.15|1823833` và bằng chứng Phase 4.1. Sáu khóa prefab battle/show có trong ActorInfo gốc. Sáu event Wwise đã đối chiếu các nhánh phát trong hai locale. Catalog còn thiếu ánh xạ chính xác từ prefab tới SerializedFile/PathID, các cạnh Mesh, Material, Texture2D, Animator/Clip và preload/external của các biến thể. Các khóa effect chưa có object index đi kèm. Một số bảng Motion, Battle Effect và bank nhiều thành phần vẫn thiếu schema đã xác minh. Các kết quả này chỉ chứng minh các tệp và luồng đã đo.

Gói thực nghiệm Nakroth vẫn là `REFERENCE_ONLY` với closure chưa hoàn tất. Đồ thị còn 229 node chưa xác minh theo hợp đồng đóng gói, gồm 134 prefab, 78 effect, bảy khóa tài nguyên khác, ba bank, sáu event và một node khai báo phạm vi skin. Bằng chứng Wwise được giữ ở phạm vi các nhánh phát đã quan sát. Để xét `FULL_RESOURCE_PACKAGE`, cần catalog hoặc bundle đọc được đúng patch và có quyền sử dụng, gồm các object và tệp phụ thuộc theo cùng hash. Kiểm chứng runtime Liên Quân còn cần đích được phép. Bộ kiểm Phase 4.2 sử dụng kết quả đã có về các container bị chặn. [Closure Nakroth](../../evidence/phase-4.2/nakroth-closure.json) · [Danh sách blocker và hash trước đó](../phase-4.1/NAKROTH_15009_DEPENDENCIES.md).

## Nghiệm thu

| Gate | Trạng thái và phạm vi |
| --- | --- |
| G1 Reference-only dependency model | **VERIFIED** trên fixture có tệp resident. ZIP một tệp có thể đạt closure, SHA tại đích sai sẽ bị chặn. |
| G2 Graphics object resolution | **VERIFIED** cho prefab, renderer, mesh, material, texture và Animator trong mẫu Unity. AnimationClip có test đồ thị riêng. Ánh xạ object Nakroth **BLOCKED**. |
| G3 External dependency resolution | **VERIFIED** với hai mẫu UnityDataTool và cùng PathID được kiểm khi có hoặc thiếu tệp. |
| G4 Package dependency closure | **VERIFIED** trên các phân loại fixture và ca thiếu/sai phiên bản. Closure Nakroth **BLOCKED**. |
| G5 Runtime resource loading | **VERIFIED** trên emulator API 34 với consumer Android của fixture. ZIP chỉ sửa AssetRef. Consumer tra khóa sau cài, Canvas vẽ pixel `ffff00ff` và MediaExtractor đọc 320 byte PCM từ tệp có sẵn. Runtime Liên Quân **BLOCKED**. |
| G6 Restore verification | **VERIFIED** trên đích app-private. SHA-256 của bốn tệp khớp bản nền sau restore. Ca đổi hash phụ thuộc giữa cài và verify kích hoạt rollback. |
| G7 Regression tests | **VERIFIED**. 65 bài JVM và 6 bài Python qua. Một bài instrumentation Android qua. Lint App và Studio có 0 lỗi. |

[Logcat và hash APK](../../evidence/phase-4.2/android-runtime.json) · [Closure gói tham chiếu đã xác minh](../../evidence/phase-4.2/reference-only-closure.json).

APK debug App và Studio có chữ ký v2. Đường dẫn lần lượt là `app/build/outputs/apk/debug/app-debug.apk` và `studio/build/outputs/apk/debug/studio-debug.apk`.
