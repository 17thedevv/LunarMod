# Kiến trúc tạo Skin Pack

`:core:resource-kit` vận hành pipeline Kotlin/JVM độc lập. Studio cấp bản nền từ ZIP, thư mục SAF hoặc nguồn APK hiện có. App tiếp nhận ZIP qua Kho và dùng cổng kiểm tra của installer hiện tại.

```mermaid
flowchart LR
    Baseline["Kiểm kê bản nền Resources và Extra"] --> Transform["Biến đổi nhóm field đã hiểu"]
    Transform --> Scan["Đọc lại metadata và đối chiếu tham chiếu"]
    Catalog["Catalog object cùng bản vá"] --> Resolve["Đồ thị phụ thuộc"]
    Scan --> Resolve
    Resolve --> Build["Tạo ZIP, manifest và SHA-256/CRC32"]
    Build --> Evidence["Đồ thị, semantic diff và file diff JSON"]
    Build --> Check["PackageCompatibilityChecker"]
    Check --> Install["UnifiedPackageInstaller"]
```

| Bước | Implementation |
| --- | --- |
| Inventory | `ModStudioRepository.resolveResourcePaths` lập chỉ mục cây version và giữ nguyên `Extra/<DLC>/...`. `SkinResourceInventory` ghi scope nguồn, khả năng xác minh vắng tệp và hash vật lý. |
| Transform | `SkinGenerationEngine.transform` gọi `SkinModTransformer` trên bản sao. Máy biến đổi hiện có xử lý BinaryX, bảng MSES hỗ trợ và Action XML. |
| Resolve | `OverlayDependencyInspector` so dữ liệu trước/sau. `SkinDependencyResolver` nối khóa có kiểu, giữ phiên bản, nguồn, object ID, trạng thái và cạnh. |
| Build | `SkinGenerationEngine.build` phân loại gói và giao ghi cho `ModPackageBuilder`. Đọc lại archive để kiểm CRC32, SHA-256 và danh mục. |
| Validate | `PackageCompatibilityChecker` phân biệt tính toàn vẹn với thiếu phụ thuộc. `GameResourceTarget` đối chiếu patch khai báo với marker của đích game. |
| Export | Studio hiển thị đồ thị, semantic diff, cảnh báo và xuất `dependency-evidence.json` cạnh ZIP. |

`REFERENCE_ONLY` chỉ mang cấu hình. `RESOURCE_OVERLAY` kèm một phần tài nguyên vật lý và tham chiếu các dependency đã xác minh ở bản nền. `FULL_RESOURCE_PACKAGE` yêu cầu tập phụ thuộc đầy đủ từ catalog có chứng cứ, và có đủ đường dẫn đã resolve trong ZIP. Gói có tệp vật lý chưa đối chiếu được xuất dưới dạng `INCOMPLETE_PACKAGE`.

Với bản nghiên cứu có phụ thuộc chưa xác minh, Studio giữ manifest để checker chặn mục `DEPENDENCIES`. Gói ZIP cũ tiếp tục đi qua các cổng hiện có. Studio giữ semantic diff trong JSON để tránh đưa evidence thành đường dẫn cài. [Quy tắc catalog](DEPENDENCY_RESOLUTION.md).

Trong tab **Tạo gói** của Studio, chọn ZIP hoặc thư mục bản nền rồi kiểm phiên bản và số lượng tệp nhận diện. Chọn cặp Skin ID, kèm thư mục hoặc ZIP overlay và catalog phụ thuộc nếu có. Sau khi tạo gói, mở **Xem đồ thị phụ thuộc** để xem các khóa cần đối chiếu và semantic diff. Nút **Xuất ZIP và báo cáo JSON** lưu cả ZIP và evidence vào thư mục đã chọn.
