# R06 — Phân tích Skin Pack

Ngày 04/12/2026. Không có mẫu đối thủ/game đi kèm hồ sơ quyền phù hợp trong tài liệu nhận được. Không tải file từ video, `modfiles`, CDN game hoặc máy chủ thử nghiệm. Public URL và giấy phép source code không tự cấp quyền asset.

| Nhóm bắt buộc | Mẫu được chấp thuận | Kiểm tra tĩnh | Kết quả |
|---|---|---|---|
| A — Skin chính thức đã phát hành | Chưa có | NOT RUN | BLOCKED |
| B — Khác game hoặc chưa phát hành VN | Chưa có | NOT RUN | BLOCKED |
| C — Cộng đồng tự thiết kế có quyền rõ ràng | Chưa có mẫu thực từ cộng đồng | NOT RUN | BLOCKED |
| S — Fixture tự tạo của LunarMod | Có, tự tạo bằng `lab.py` | Đã chạy | Xem số đo riêng bên dưới |

Nhóm S **không thay thế A/B/C**. Không có cơ sở trả lời pack Edras chứa full graphics, patch/reference hay kết hợp. Video “full hiệu ứng” nói về đầu ra nhìn/nghe, không mô tả thành phần archive. Dung lượng EXE/APK cũng không đo được dung lượng skin.

## Số đo synthetic có thể tái lập

Gói tự tạo chỉ chứa triangle OBJ, texture PPM 2×2, 80 frame PCM im lặng WAV và hai metadata JSON; không skeleton/animation/VFX game. Manifest tự ghi CC0-1.0 và provenance tạo tại lab. Số thực nằm trong [synthetic-package-analysis.json](evidence/synthetic-package-analysis.json), gồm tổng archive, số entry, resource bytes, compressed/expanded entry bytes, ratio, hash từng file và dependency.

Lần chạy đợt này: **1.673 byte archive; 5 resource, 6 entry**. SHA-256 `3e35ccff33337a9ef3a16309088145d540d26419e60f239cd640179ee5b5cbf5`. Hash dự kiến tái lập cùng profile/code; cấu hình nén/runtime khác cần ghi rõ thay vì tự giả định byte giống.

Các số này chỉ kiểm tra đường ống; không suy ra chi phí lưu trữ/sản xuất/bảo trì skin game. Không đo CPU/RAM/throughput production, không đo tỉ lệ dedup giữa nhiều skin thật.

## Kế hoạch đo khi đủ quyền và phạm vi

1. Intake provenance, quyền tác phẩm gốc/phái sinh, build/khu vực/platform, retention và quyền công bố kết quả trước nhận byte.
2. Lưu nguồn bất biến, hash, loại container, quota và log kiểm tra tĩnh. Không chạy mã nằm trong gói.
3. Phân biệt byte payload đầy đủ, patch và tham chiếu; thống kê định dạng/codec/metadata chưa hiểu, dependency thiếu và tương thích.
4. Dùng ít nhất ba mẫu độc lập mỗi nhóm khi được phép để tránh kết luận từ một pack; báo chính xác sample size, không gọi đủ đại diện toàn thị trường.
5. Tách kích thước archive, expanded, staging, backup, cache và lưu trữ version; đo trên workload thực được quyền. So hash cho dedup không thay kiểm tra tác quyền.

Không có mẫu thì kết quả thực nghiệm tiếp tục BLOCKED; đây là dữ liệu còn thiếu cho quyết định về Asset Studio.
