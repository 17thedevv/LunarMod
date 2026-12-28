# Kết luận nghiên cứu Skin Pack lịch sử

**Có thể dùng chung quy trình sản xuất và một phần công cụ giữa các thời kỳ. Giữ validation theo build và theo phạm vi chỉnh sửa.** So sánh đã có bằng chứng archive ở `1.37.1`, `1.62.1` và `1.64.1`. Chỉ Nakroth có cặp cấu hình gốc/sửa đọc được để kiểm semantic diff. Airi và Edras xác minh được bố cục đóng gói cộng đồng. Camera xác minh thêm một dạng đóng gói cấu hình ở build khác. [Ma trận](CROSS_VERSION_COMPARISON.md) · [Evidence](../../../evidence/historical-skin-packs/inventory.json)

**Cập nhật sau review:** RoV Generator đã chạy theo hướng copy nguyên byte. AnorinTool đã chạy theo hướng sửa cấu hình. Phép đối chiếu tiếp theo cũng đọc được một diff XML giữa hai bản camera cộng đồng. Mục tiêu mẫu Skin Pack độc lập vẫn mở. [Audit cộng đồng](COMMUNITY_GENERATOR_AUDIT.md) · [Evidence bổ sung](../../../evidence/historical-skin-packs/generator-audit.json)

| Mục tiêu | Kết quả |
| --- | --- |
| Phân tích một Skin Pack làm từ dữ liệu thật và đọc được | **VERIFIED** trên trial Nakroth `1.64.1`. Hai tệp thay đổi, 2/2 CRC ngoài và SHA trước/sau đã đối chiếu. LunarMod Lab đóng ZIP từ hai output do Skins Diffusion biến đổi. |
| Gói cộng đồng có thể kiểm chứng độc lập | **PARTIAL**. FM mod/Airi có ZIP thật và nhãn `1.37.1` trong mục lục, 32 member AES. Edras có hash của bản lưu cục bộ và 36 member AES, thiếu patch xác minh và hash công bố để ghép đúng tác giả. Hai mẫu chưa có body đọc được. |
| Đối chiếu ba Skin Pack thuộc ba phiên bản | **PARTIAL**. Có ba nhãn tài nguyên từ archive nhưng `1.62.1` là đối chứng camera. Chưa đủ ba Skin Pack có patch xác minh, và chưa đủ cặp trước/sau để đo thay đổi schema hoặc object. |
| Runtime AOV | **NOT RUN**. Nghiên cứu kiểm archive và baseline trên máy, chưa có thử nghiệm nạp mới. Kết quả Unity ở baseline chỉ áp dụng cho prefab thử được phép. |

## Trình tự kiểm chứng khi có đầu vào

1. **Ưu tiên một Skin Pack cộng đồng đọc được có điều khoản sử dụng rõ ràng và file gốc cùng build.** Chấp nhận patch cũ. Gói nhỏ nhất có ích là một ActorInfo hoặc Action đã đổi kèm bản gốc, hoặc một bundle có đúng một thay đổi đồ họa và bundle gốc. Ghim nguồn, khu vực, build/marker và SHA-256 từng file. Với mẫu cũ như Airi, xin tác giả bản đã xuất đọc được và gốc tương ứng hoặc bộ diff có nguồn rõ. Mật khẩu ZIP và quyền sử dụng là hai thông tin riêng.
2. **Chọn phạm vi trước khi resolve.** Với sửa tham chiếu, đọc chênh field và dùng catalog đúng build để kiểm object/phụ thuộc mà gói trông cậy ở đích. Chỉ cấp asset khi thiếu hoặc cần thay asset đó. Với sửa texture, thử UnityPy adapter hiện có trên bundle đúng profile, xác minh pixel, object identity và dependency sau khi ghi. Mở rộng profile khi mẫu thực chỉ ra khác biệt cụ thể. [Phạm vi Asset Editor](../asset-based-skin/FINAL_VALIDATION.md) · [Đối chiếu LunarMod](LUNARMOD_GAP_ANALYSIS.md)
3. **Chạy nghiệm thu riêng theo lớp** khi có đích được phép. Xác minh hash snapshot, cài qua Installer hiện có, quan sát client nạp đúng tài nguyên trong phạm vi chỉnh sửa, rồi restore và băm lại. File load trên Unity, transaction được xác minh và game load là ba bằng chứng riêng. [Quy trình package closure](../../phase-4.2/FINAL_REPORT.md) · [Điều kiện runtime](../../phase-4.3/LOBBY_10501_READINESS.md)

Trạng thái hiện tại đủ để chọn hướng nghiên cứu đầu vào và so diff theo loại chỉnh sửa. Phần chứng minh lịch sử về schema/object và tương thích client vẫn phụ thuộc vào mẫu đọc được. Đợt này kết thúc bằng báo cáo và evidence, không thay đổi ứng dụng.
