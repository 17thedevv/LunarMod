# R04 — Asset Format Matrix

Ngày 04/12/2026. Nguồn: mã đã pin T01/T02/T08 và tài liệu Unity 6.0 W12/W13 trong [Evidence Index](EVIDENCE_INDEX.md). Chưa có corpus AOV/HOK có quyền; các ô game là **SUPPORTED từ reader công khai**, không phải đặc tả chính thức hoặc kiểm chứng phiên bản game.

| Thành phần | AOV: dấu hiệu từ tool | HOK: dấu hiệu từ tool | Biểu diễn trung gian đề xuất | Giới hạn tương thích / kiểm định |
|---|---|---|---|---|
| Container | T01 đọc mô hình bundle/UnityPy | T02 phân biệt QTS VFS/UnityFS/SerializedFile và raw chưa hiểu | Không dùng container game làm chuẩn chung; lưu envelope có source version | Reader hỗ trợ biến thể không đồng nghĩa writer round-trip |
| Hero/Skin ID | Chưa xác minh ID client; web scraper có slug/anchor | T02 scanner có heuristic filename và chữ ký; không là chuẩn ID chung | ID có namespace game/khu vực/build + bằng chứng ánh xạ | Không nối `heroSkin-1`, stem số và PathID thành cùng ID |
| Metadata | T01 graph theo file/path ID | T02 mapping role theo manifest, có opaque records | JSON schema nội bộ có provenance và trường chưa biết | Không bỏ opaque fields khi muốn round-trip |
| Mesh | T01 có export/import mesh và OBJ | T02 worker có Mesh, exporter dùng reader riêng | OBJ cho geometry đơn giản; cân nhắc glTF/FBX khi có rig được quyền | Vị trí/UV/normal/bone weights/bind pose và scale cần đối chiếu riêng |
| Texture | T01 có module TextureImport, PNG input | T02 có Texture2D/Cubemap/Sprite | PNG hoặc raw pixels kèm color space/mipmap/compression metadata | Xuất PNG có thể mất mip chain và đặc tính GPU; không coi round-trip tự động |
| Material | T01 graph tham chiếu material/texture | T02 có serialized objects/material reader | Mô hình parameter/texture references của lab | Shader slot, blend mode và render pipeline không đồng nhất |
| Shader | T01 type/reference có Shader | T02 vendored reader/helper có shader xử lý riêng | Lưu metadata; chưa đề xuất converter shader | Bytecode/platform/engine và custom effects phụ thuộc mạnh; UNKNOWN transfer |
| Skeleton / animation | T01 PPtr/AnimationClip/Avatar là loại graph | T02 AnimationClip có nhánh theo version | Skeleton + curves được cấp quyền; standard trung gian cần loss report | Bone hierarchy, hash binding, transform space và events phải retarget/QA |
| VFX / ParticleSystem | T01 graph có ParticleSystem và renderer | T02 reader có typed/raw, chưa audit đủ semantic VFX | Graph tham chiếu + mô tả tham số, không có chuẩn chuyển chung đã chứng minh | Prefab, script, shader, timing phụ thuộc game; không suy từ “full effects” |
| Audio / SFX | T01 module audio, chưa thử codec | T02 worker AudioClip và bank commands | PCM WAV cho nội dung tự tạo; metadata event/bank riêng | Âm thanh xuất ra không khôi phục được event routing hoặc ngân hàng âm thanh |
| Prefab / references | T01 duyệt PPtr file ID/path ID | T02 có reference inspection và mapping QTS | Đồ thị typed và mức chắc chắn từng cạnh | Có thể có chu trình cấp object; gói LunarMod v1 đòi DAG cấp resource |
| Compression / serialization | T01 deps lz4/brotli và parser theo Unity | T02 có QTS và codec Zstd ở reader/writer | Manifest ghi container/codec/schema/reader version | Không xác minh codec cho skin cụ thể; không giải mã hoặc vượt bảo vệ |
| Versioning | Không có corpus để đo thay đổi binary | T02 writer tự ghi compatibility chưa xác minh | Tuple region/platform/client build/resource revision/quality/reader version | Chỉ hash bằng nhau không đủ cho compatibility; version string gần nhau cũng không đủ |

**VERIFIED về tài liệu engine tổng quát:** Unity giải thích dependency có thể được đóng trong bundle và có nhiều chế độ nén. Điều này hướng dẫn thiết kế thử nghiệm; không chứng minh game dùng nguyên cơ chế/phiên bản ấy. W12/W13 không dùng để đoán internals.

## Chi phí hỗ trợ nhiều định dạng

Ước lượng nội bộ, **HYPOTHESIS**, không phải benchmark: intake/hash/schema và format đơn giản có thể nhỏ; parser biến thể, rig/animation, shader/VFX và rebuild tương thích là các hạng mục độc lập, cần corpus có quyền và QA. Mỗi adapter cần fixture hợp lệ/lỗi, round-trip hoặc loss report, giới hạn kích thước, version gating và crash isolation. Không nhân số loại class với một mức chi phí cố định. Xem [Automation Feasibility](AUTOMATION_FEASIBILITY.md).

Không dùng tên `AssetBundle`, `Mesh` hoặc `AnimationClip` giống nhau để kết luận hai game có cấu trúc tương đương. Chưa chứng minh chuyển đổi AOV↔HOK trên bất kỳ tài nguyên game nào.
