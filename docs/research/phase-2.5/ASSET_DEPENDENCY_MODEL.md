# R04 — Mô hình dependency

Ngày 04/12/2026. Đây là **thiết kế đề xuất**, tham khảo T01 ReferenceGraph, T02 QTS metadata và W12 Unity dependencies; chưa phải graph thực của skin Edras. [Nguồn](EVIDENCE_INDEX.md).

```mermaid
flowchart TD
  S[Skin catalog entry] --> P[Prefab hoặc presentation root]
  P --> M[Mesh]
  P --> R[Rig / skeleton]
  P --> A[Animation bindings]
  P --> E[VFX / events]
  P --> U[Audio event routing]
  M --> K[Material]
  K --> T[Texture và mipmap]
  K --> H[Shader / variant]
  A --> R
  E --> K
  E --> A
  U --> B[AudioClip / bank]
```

Các cạnh mô tả quan hệ cần khảo sát; không khẳng định mỗi game/skin đều có các node đó. Quan hệ logic, tham chiếu serialized và file vật lý phải giữ riêng.

## Identity và evidence

- Khóa nguồn đề xuất: `(game, region, platform, build, containerFingerprint, objectIdentity)`. Không dùng riêng tên file, hero name hay PathID để deduplicate logical identity.
- Cạnh có `relationType`, vị trí nguồn, parser version, trạng thái `resolved/unresolved/opaque`, evidence ID và confidence. Không biến cạnh đoán từ tên thành resolved.
- Giữ forward/reverse edges để tính impact khi cập nhật; mọi dangling reference là lỗi hoặc blocker rõ ràng. Parser không hiểu thì giữ raw evidence có quyền và trạng thái unknown, không tự xóa trường.
- Hash bằng nhau cho biết cùng byte; không biết cùng chủ quyền hoặc cùng cách dùng. Dedup chỉ trong tập quyền cho phép, không trộn provenance của hai nguồn.

## Ranh giới với LunarMod v1

Engine hiện có kiểm tra DAG resource, hash, path và target/version. Nó không đọc skeleton, shader hoặc Unity object semantics. `TEXTURE` trong manifest là nhãn loại, không chứng nhận engine hiểu format texture.

Graph object game có thể tuần hoàn. Nếu có corpus được quyền trong tương lai, cần nhóm thành phần liên thông mạnh thành một đơn vị đóng gói hoặc định nghĩa cấp resource phù hợp để tạo DAG. Không bỏ cạnh để ép pass. Đây là đề xuất, **NOT IMPLEMENTED** trong lab.

Lab chỉ chứng minh graph tự khai báo: skin → triangle/material/tone và material → checker. Metadata JSON của fixture phải khớp cạnh trong recipe. Kết quả không chứng minh discovery tự động cho asset game.
