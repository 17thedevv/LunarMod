# Tóm tắt điều hành

Ngày: 04/12/2026. **CONDITIONAL GO**, giới hạn ở nguồn nội dung tự tạo hoặc được cấp quyền và công cụ kiểm định ngoại tuyến. Chưa có căn cứ cho nguồn cung Skin Pack Liên Quân bền vững, có quyền; chưa nên xây Asset Studio đầy đủ hoặc tiếp tục Phase 3.

## Phát hiện thay đổi quyết định

1. **VERIFIED — credit, không phải nguồn byte:** video Edras gốc trên kênh DN Turbo, ngày 12/09/2026, ghi Sinon2077 là người mod và DN Turbo là người chia sẻ. Video Billow cũng có credit này. Metadata trực tiếp và UI YouTube được kiểm tra, thay cho mirror ở báo cáo cũ. [V-bDwfr5vYs1w, V-tUOTEclXAHQ](EVIDENCE_INDEX.md#video-cong-khai).
2. **VERIFIED — lịch công bố Trung Quốc:** tài khoản 王者荣耀 có thông báo mở hoạt động 李信–问心剑 từ 15/02 trong bài Tết năm 2026. Ngày HOK Global và mở bán VN: **UNKNOWN**. Mốc video mod là thời điểm quan sát công khai, chưa phải lần đầu bản mod tồn tại. [W08](EVIDENCE_INDEX.md#nguon-web).
3. **SUPPORTED — phân công sản xuất/phân phối:** hai credit hỗ trợ việc DN Turbo phân phối một số bản do Sinon được ghi công. Chưa có hợp đồng, provenance hay dữ liệu chứng minh toàn bộ catalog từ cùng nguồn. H1–H5 về cách lấy tài nguyên vẫn chưa phân giải.
4. **VERIFIED — toolchain không đồng nhất:** AOV_UABE_2022 có mã Python/UnityPy và đồ thị PPtr; HOK-BetaStudio có backend C#, QTS VFS/Unity và giới hạn rebuild. Tên class chung không chứng minh tương thích hai game. `skins-diffusion.exe` là mã đóng, EULA phi thương mại, archived; gói PyPI mới là sản phẩm cần kiểm tra riêng, custom license, repo liên kết trả 404. [T01–T03, W14](EVIDENCE_INDEX.md).
5. **VERIFIED — rào cản quyền đang tồn tại:** Garena đưa mod skin vào nhóm can thiệp bị xử phạt trong thông báo hiệu lực 01/01/2026. Điều khoản Garena/HOK và Play không cung cấp giấy phép phân phối tài nguyên cho LunarMod. Không có văn bản cấp quyền trong hồ sơ. [W04–W07](EVIDENCE_INDEX.md#nguon-web).

## Tình trạng từng mục

| Mục | Kết quả thực hiện | Phần còn mở |
|---|---|---|
| R01 | Đã khảo sát 7 đối tượng, thêm kênh review/tái phân phối và nguồn công cụ quốc tế | Chi phí, hợp đồng, doanh thu, nguồn byte và nhiều quan hệ chưa công bố |
| R02 | Có timeline, credit trực tiếp, so sánh video có timestamp, H1–H6; 14 ca bổ sung có nguồn video | Ngày Global/VN, tác giả byte gốc, chuyển đổi thực tế UNKNOWN |
| R03 | Đọc code, license, dependency và lịch commit/release của các đầu mối | Không chạy công cụ bên thứ ba; không xác nhận parser trên game |
| R04 | Có matrix và dependency model phân biệt quan sát code/thiết kế | Corpus game và tương thích thực tế BLOCKED |
| R05 | Có bản đồ vòng đời từ tài liệu công bố | Pre-download từng skin, endpoint/catalog nội bộ UNKNOWN |
| R06 | A/B/C tài nguyên game: BLOCKED; mẫu synthetic đo riêng | Không có bộ mẫu có phép phù hợp; không suy số đo synthetic sang game |
| R07 | Có phân loại từng khâu, phương án A–D, khoảng công sức và mô hình chi phí | Ước lượng chưa được benchmark production hoặc báo giá vendor xác nhận |
| R08 | PoC độc lập tự tạo; kiểm tra Python và Asset Engine có hồ sơ thực chạy | Không kiểm chứng parser/chuyển đổi hoặc runtime AOV/HOK |
| R09 | Đối chiếu nguồn chính thức về điều khoản, IP, Play và khóa tài khoản | Văn bản publisher, quyền tài sản và duyệt phân phối chưa có |

**Không phải PASS toàn Phase 2.5.** Kết quả đủ cho quyết định đầu tư có điều kiện; không đủ để tuyên bố đã giải quyết nguồn cung game hoặc mọi tiêu chí thực nghiệm.

Bước giảm bất định nhỏ nhất: lập hồ sơ một nguồn cung có quyền, yêu cầu danh mục quyền và một mẫu kèm build/khu vực/dependency; chỉ nhận mẫu khi phạm vi dự án được cập nhật tương ứng. Trong phạm vi hiện tại, dùng lab synthetic để kiểm tra intake/provenance/đóng gói, không xây bộ chuyển đổi game.
