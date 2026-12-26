# Ánh xạ phụ thuộc Skin

Đồ thị định danh node theo cặp `kind` và `logicalPath`, trong scope Hero ID, Skin ID và phiên bản. `PREFAB`, `MESH`, `MATERIAL`, `TEXTURE`, `SHADER`, `RIG`, `ANIMATION`, `PARTICLE_EFFECT`, `SKILL_EFFECT`, `SOUND_BANK`, `SOUND_EVENT`, `ACTION_CONFIGURATION` và `RESOURCE_REFERENCE` dùng cùng mô hình. Cạnh kết nối một node tới dependency trực tiếp và cho phép quan hệ lặp đã khai báo.

Trạng thái giữ riêng từng bước xác minh. `UNVERIFIED` bao gồm khóa thiếu ánh xạ hoặc chưa đối chiếu byte. `MISSING` yêu cầu có đường dẫn đã xác định và kiểm kê đầy đủ ở scope đó. `AMBIGUOUS` biểu thị nhiều bản ghi khớp chính xác trong cùng phiên bản. `VERSION_MISMATCH` biểu thị chỉ tìm thấy liên kết thuộc bản khác. `PROTECTED` và `UNSUPPORTED` ghi giới hạn đã được nguồn evidence xác định. `RESOLVED` cần khóa chính xác, đúng phiên bản, object ID, nguồn evidence, hash trùng với file ở đúng đường dẫn, và danh sách cạnh trực tiếp đã được xác nhận.

Catalog JSON nhập qua nút **Chọn catalog phụ thuộc JSON**. Tạo catalog từ object index/exporter của nguồn có quyền sử dụng. `objectId` cần ghi nhận scope của physical container hoặc SerializedFile. `evidence` chỉ tới phép kiểm hoặc bản catalog gốc. Một binding loại `SKIN` với `logicalPath` là Skin ID mô tả các dependency đầu vào trực tiếp của toàn skin. Cần binding này cùng danh sách cạnh đã đối chiếu để chứng minh closure đầy đủ. Các khóa đọc từ metadata vẫn được kiểm cả khi catalog đã khai báo closure.

```json
{
  "schemaVersion": 1,
  "bindings": [
    {
      "kind": "PREFAB",
      "logicalPath": "fixture/prefabs/skin",
      "version": "1.64.1.15",
      "physicalPath": "Resources/1.64.1/assetbundle/fixture.assetbundle",
      "sha256": "0000000000000000000000000000000000000000000000000000000000000000",
      "objectId": "fixture-serialized-file#42",
      "evidence": "Thay bằng đường dẫn hoặc ID của object index cùng bản vá",
      "dependenciesComplete": true,
      "dependencies": [
        {"kind": "MESH", "logicalPath": "fixture/mesh"}
      ]
    }
  ]
}
```

Ví dụ minh họa cấu trúc. Khi nhập dữ liệu thật, hash và object ID đến từ đúng tệp đã đối chiếu. Catalog được đánh giá cùng patch marker khi nguồn có `version.txt`. [Đồ thị mẫu của dự án](../../evidence/phase-4.1/authored-fixture.json) · [Đồ thị Nakroth](../../evidence/phase-4.1/nakroth-redmi-reference.json).
