# Nghiên cứu quản lý tài nguyên đồ họa (P0-C)

Ngày: 2026-12-02.

## Loại dữ liệu và quan hệ

Package tổng quát có thể chứa model/geometry, texture, material/shader parameters, animation, visual effect, audio và metadata. Đây là nhóm tài sản đồ họa thông thường, không phải mô tả format nội bộ của game cụ thể.

Resource có thể phụ thuộc nhau: material → texture; animation → skeleton/model; effect → model/material/audio; metadata → định danh, biến thể và compatibility. Manifest cần dependency có hướng; từ chối tham chiếu thiếu, ID/path trùng và chu trình dependency.

## Ràng buộc chất lượng

- Schema version độc lập với package version.
- Target ID và compatible target versions phải rõ; so sánh theo quy tắc version, không match tiền tố chuỗi.
- Byte size và SHA-256 cho mỗi file. Hash chứng minh byte integrity so với manifest, không chứng minh nguồn gốc/signature của tác giả.
- Provenance ghi creator/owner, source URI, authorization reference. Không nhận asset không rõ quyền vào package thương mại.
- License phải có SPDX ID hoặc `LicenseRef-*`, cùng terms URI hoặc hồ sơ nội bộ có audit. `NOASSERTION` không đủ cho phát hành thương mại.
- V1 không cho script, executable, dex, native library hoặc file code có thể thực thi; chỉ nhận enumerated resource types.
- Giới hạn archive/expanded size, từng file, số entry và path. Giải nén streaming; từ chối zip slip, link, encrypted/duplicate normalized entry.
- Xác thực cả package trước khi sửa target; stage và backup; verify hash sau apply; giữ backup đến khi commit.

## Nguồn và giới hạn

Yêu cầu này là đặc tả kỹ thuật tự xây dựng cho PoC, không dựa trên reverse engineering hay proprietary game format. SHA-256 dùng API [JDK MessageDigest](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/security/MessageDigest.html), Java 21 docs truy cập 2026-12-02. Quyền asset phải đến từ owner; Google Play [IP policy](https://support.google.com/googleplay/android-developer/answer/9888072) cấm nội dung bản quyền trái phép.

Chi tiết: [ASSET_PACKAGE_SPEC.md](ASSET_PACKAGE_SPEC.md). Fixtures là text tổng hợp, không phải game assets.

## Nghiên cứu bổ sung về phân phối

Đợt 04/12/2026: [phân phối tài nguyên từ nguồn công khai](ASSET_DISTRIBUTION_RESEARCH.md), với thứ tự Distribution → Discovery → Format → Compatibility. Báo cáo phân biệt công bố tính năng với bằng chứng nội bộ và giữ giả thuyết DN Turbo/Sinon ở mức chưa xác minh.
