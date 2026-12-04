# R07 — Khả năng tự động hóa

Ngày 04/12/2026. Phân loại cho dữ liệu **được cấp quyền**, không dựa trên giả định game có API mở. Evidence kỹ thuật: code T01/T02/T06/T07 và PoC P01–P03 trong [Evidence Index](EVIDENCE_INDEX.md). Mức công sức/chi phí dưới đây là **HYPOTHESIS lập kế hoạch**, chưa phải báo giá hoặc kết quả benchmark.

## Từng công đoạn

| Công đoạn | Phân loại | Phần làm được / điều kiện | Công sức triển khai ước lượng |
|---|---|---|---|
| Catalog ingestion | Partially automatable | Ingest feed có quyền, pin snapshot, đánh dấu schema drift; đối chiếu ID vẫn cần người | 24–48 giờ khi có schema ổn định |
| Asset indexing | Fully automatable trong corpus hỗ trợ | Hash, size, type signature, logical/source identity riêng | 16–32 giờ |
| Asset inspection | Partially automatable | Format có reader tin cậy; opaque field giữ UNKNOWN; parser game hiện BLOCKED | 32–80 giờ cho adapter phổ thông hẹp |
| Metadata normalization | Partially automatable | Kiểm schema tự động, giải xung đột và ánh xạ region có curator | 16–40 giờ |
| Dependency validation | Fully automatable cho graph có schema | Missing/cycle/closure; discovery graph game hiện Unknown | 16–32 giờ cho graph đã khai báo |
| Deduplication | Fully automatable cho byte/hash | Tách provenance và quyền theo mỗi occurrence; semantic dedup Partially | 8–24 giờ |
| Version tracking | Fully automatable với nguồn ổn định | Snapshot + diff source/build/resource revision, không coi timestamp là version | 16–32 giờ |
| Compatibility checking | Partially automatable | Schema/target/hash có thể kiểm; rig/VFX/runtime cần QA được phép | 24–80 giờ ngoài parser game |
| Package building | Fully automatable cho lmpkg v1 | Manifest, graph, resource bytes, provenance; lab đã chứng minh profile hẹp | 16–32 giờ để củng cố intake cho sử dụng nội bộ |
| Package validation | Fully automatable về cấu trúc/integrity | Engine có sẵn; quyền tác phẩm và semantic compatibility không tự động chứng nhận | 16–32 giờ cho workflow/report |
| Regression testing | Partially automatable | Fixture có quyền, snapshot và round-trip; hình ảnh/âm thanh cần người duyệt | 24–64 giờ |
| Repository management | Fully automatable cho cơ học | Pin nguồn, checksum, evidence registry, không commit raw asset không quyền | 8–24 giờ |
| Xác minh quyền và hợp đồng | Manual | Chủ quyền, tác phẩm phái sinh, lãnh thổ, thương mại, phân phối | Chưa có báo giá/thời hạn |
| Chuyển HOK→AOV hoặc rebuild game | Blocked / Unknown | Chưa có quyền/corpus/đặc tả và kiểm định đích | Chưa thể ước lượng đáng tin |

Các khoảng từng hàng có phần trùng nhau, **không cộng máy móc thành lịch cam kết**. Fully automatable chỉ là thao tác cơ học trong phạm vi/schema xác định; nguồn vào hoặc quyền chưa có vẫn chặn workflow.

## Phương án A–D

| Phương án | Giá trị | Phụ thuộc / rủi ro | Quyết định đề xuất |
|---|---|---|---|
| A. Nhà cung cấp được cấp quyền | Giảm bất định tác quyền nếu chuỗi quyền đủ | Chưa có nhà cung cấp, hợp đồng, SLA, mức giá hoặc quyền game; vendor lock-in | Ưu tiên xác minh trước đầu tư adapter |
| B. Pipeline tự xây hợp lệ | Kiểm soát provenance, validation và versioning | Không tự sinh quyền game; cần format đủ đặc tả | Chỉ xây phạm vi hẹp khi có đầu vào |
| C. OSS + nội bộ | Reader generic có thể giảm công sức | License phần mềm/native, upstream drift; không dùng writer game chưa kiểm chứng | Tham khảo UnityPy/AOV graph sau audit, chưa integrate |
| D. Nội dung cộng đồng nguyên bản | Có thể chủ động nguồn sáng tạo | Phải kiểm tra nguyên bản/phái sinh, chất lượng và nhu cầu; không mặc định được gắn vào AOV | Phù hợp nhất với sandbox độc lập hiện tại |

## Công sức, phần cứng và vận hành

Đề xuất đợt giảm bất định tiếp theo tối đa **16–40 giờ kỹ thuật** cho intake một mẫu có quyền, evidence và tiêu chí dừng; không bao gồm xin quyền hoặc làm asset mới. Sau khi có nguồn, bản nội bộ nhỏ cho generic formats ước lượng **80–160 giờ**, bảo trì **8–24 giờ/tháng**. Đây là giả định về một kỹ sư quen codebase, không bao gồm converter game, UI studio, backend production, hợp đồng hay kiểm thử thiết bị.

Với đơn giá kế hoạch giả định **500.000 VNĐ/giờ** (không phải giá thị trường): đợt 16–40 giờ tương ứng **8–20 triệu VNĐ**; bản nội bộ 80–160 giờ tương ứng **40–80 triệu VNĐ**; bảo trì giả định **4–12 triệu/tháng**. Chi phí nội dung/license và hỗ trợ người dùng chưa biết, không ghi bằng 0.

Phần cứng: lab chạy Python 3.13.3 và JDK 21 trên máy hiện tại; chưa đo RAM/CPU hay suy minimum requirement cho parser/render lớn. Với renderer/codec native phải đo riêng CPU/GPU/RAM trên mẫu có quyền. Server không cần cho PoC này.

Lưu trữ dùng công thức thay cho giá vendor: nếu N=100 pack, archive S=50 MiB, giữ V=3 bản thì archive là **15.000 MiB ≈14,65 GiB**; đây là workload giả định. Một thao tác còn cần expanded bytes, stage, backup và margin. Nếu 1.000 lượt tải ×50 MiB thì egress **50.000 MiB ≈48,83 GiB**; phí là số GiB ×đơn giá hợp đồng, cộng request/storage/observability. Chưa chọn provider, chưa báo giá, chưa đo S/r thực.

Mỗi game update có thể làm hỏng selector, ID mapping, schema, compression, shader, rig hoặc validation; chi phí adapter game có thể vượt xa các khoảng generic. Không cam kết độc lập nguồn cung hoặc SLA trước khi kiểm thử nhiều revision và có quyền duy trì nội dung.
