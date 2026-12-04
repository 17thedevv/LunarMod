# R09 — Khả thi thương mại và rủi ro

Truy cập 04/12/2026. Đây là nghiên cứu điều khoản công bố và yêu cầu dự án, không phải kết luận pháp lý cho một giao dịch cụ thể. Nguồn primary, ngày/version ở [Evidence Index](EVIDENCE_INDEX.md#nguon-web).

## Các căn cứ trực tiếp

- **VERIFIED, W04:** thông báo Garena đăng 31/12/2025, hiệu lực 01/01/2026, đưa mod skin vào nhóm phần mềm thứ ba can thiệp trò chơi/hệ thống với khung khóa từ 3 năm tới vĩnh viễn. Không dùng bài 2023 làm phiên bản mới nhất. Khung công bố không cho phép tính xác suất khóa hoặc đảm bảo một tài khoản an toàn.
- **VERIFIED, W05:** điều khoản Garena nêu quyền đối với nội dung và giới hạn sao chép/sửa/phân phối, cùng yêu cầu đồng ý bằng văn bản trong các trường hợp nêu. Không có giấy phép riêng của LunarMod trong hồ sơ. Việc có thể xem trang công khai không tự cho phép crawler/catalog thương mại.
- **VERIFIED, W06:** EULA HOK Global cập nhật 28/11/2024, có điều khoản license, conduct, ownership và beta. Quyền chơi/xem nội dung hoặc làm video theo streaming policy không tự mở rộng sang raw asset redistribution. Không suy EULA Global áp toàn bộ nội địa Trung Quốc; terms khu vực CN cho use case này còn **UNKNOWN**.
- **VERIFIED, W07:** Play yêu cầu quyền IP, có thể yêu cầu bằng chứng, hạn chế cả nội dung khuyến khích xâm phạm. Listing đối thủ còn hiển thị không chứng minh nhà phát hành đã cấp quyền hoặc LunarMod được duyệt.

## Bảng rủi ro

| Rủi ro | Căn cứ / mức | Tác động | Điều kiện đóng |
|---|---|---|---|
| Quyền asset gốc và phái sinh | Chưa có văn bản: BLOCKED | Không có cơ sở tái phân phối/thương mại | Hồ sơ từ chủ quyền cho từng lớp tài sản, IP hợp tác nếu có |
| Quyền tích hợp/sửa game | W04/W05, VERIFIED chính sách; riêng LunarMod chưa cấp phép | Sản phẩm đụng chính sách và tài khoản người dùng | Văn bản publisher + cơ chế tích hợp được phép; nghiên cứu không thay điều kiện này |
| Cross-game asset | H4 chưa chứng minh; quyền cả nguồn/đích chưa có | Converter có thể khả thi vẫn không có quyền phát hành | Chuỗi quyền AOV/HOK/IP bên thứ ba và phạm vi cụ thể |
| Khóa tài khoản | W04; user reports chưa tái hiện | Tổn thất người dùng, hỗ trợ và uy tín | Không thử trên người chơi; chỉ thay đổi đánh giá khi có kênh được publisher chấp thuận |
| Mất nguồn modder | H6 SUPPORTED hai case; điều khoản/SLA UNKNOWN | Catalog/update có thể ngừng | Hợp đồng, provenance, quyền tiếp quản/thu hồi và nguồn thay thế |
| Tool/license drift | T03 phi thương mại, W14 custom license, native helper khác license | Không thể tái dùng đồng loạt theo nhãn OSS | SBOM, pin, audit code/license toàn dependency và artifacts |
| Game update | Parser/version/rig/shader chưa có corpus | Chi phí bảo trì không chặn trên | Corpus nhiều revision có quyền, regression và compatibility gate |
| Play/distribution | W07, chưa nộp | Có thể phải đổi nội dung/mô hình/kênh | Rights dossier và review thực; không cam kết duyệt |
| Nhu cầu trả tiền | Chưa nghiên cứu thị trường/khách hàng | Pipeline tốt nhưng sản phẩm không có lợi nhuận | Thử nhu cầu nội dung nguyên bản, chi phí/license/retention có dữ liệu |

## Khả thi kỹ thuật so với kinh doanh

**VERIFIED hẹp:** gói synthetic có thể tạo/kiểm/apply/restore trong sandbox. **SUPPORTED:** tooling generic và quy trình rights intake có thể làm nền tảng nội dung hợp lệ. **UNKNOWN:** chi phí hỗ trợ skin game thực, doanh thu đủ bù, vendor SLA và willingness-to-pay. Không lấy số lượt tải/review đối thủ để dự báo doanh thu LunarMod.

Điều kiện thương mại chưa được giải quyết bởi việc gắn nguồn Sinon/DN hoặc đổi skin reference. Nhận tiền hoặc được modder cho file không đủ chứng minh quyền tài sản gốc. Fan-made dựa gần nhân vật/IP bên thứ ba vẫn cần rà quyền, không tự coi thuộc nhóm nguyên bản.

## Đề xuất đầu tư

Giữ **CONDITIONAL GO cho R&D có giới hạn**, chưa đầu tư Phase 3 hoặc phát hành mod game. Chỉ mở ngân sách tiếp theo sau hồ sơ một nguồn có quyền và phạm vi dữ liệu cho phép. Nếu publisher không cho use case hoặc không có nguồn hợp lệ trong giới hạn thời gian/ngân sách do chủ dự án chọn, chuyển hướng sang nội dung độc lập hoặc **NO GO cho mô hình mod Liên Quân**, thay vì cố bù bằng kỹ thuật.
