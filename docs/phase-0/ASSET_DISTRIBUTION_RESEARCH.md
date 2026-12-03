# Nghiên cứu phân phối tài nguyên — đợt 1

Ngày truy cập: 04/12/2026 (Asia/Bangkok). Phạm vi: tài liệu web công khai; không tải APK, gói tài nguyên, manifest game hoặc đọc dữ liệu cài đặt game. Đây là nghiên cứu bổ sung, không mở phase triển khai hay tích hợp mới.

## Quyết định ưu tiên

Ưu tiên tiếp theo được đề xuất là giảm bất định về nguồn và vòng đời tài nguyên trước khi đầu tư thêm vào giao diện Android. Trong lượt này chỉ cập nhật nghiên cứu. Thứ tự câu hỏi: **Distribution → Discovery → Format → Compatibility**; ghi nhận phiên bản và khu vực ngay từ Distribution để có cơ sở so sánh về sau.

Giả thuyết hệ thống phân phối là rào cản kỹ thuật hoặc lợi thế cạnh tranh: **INFERRED**, dựa trên hướng nghiên cứu người dùng đề xuất và các đầu mối S1–S3; chưa có số liệu chi phí, thời gian cập nhật hay độ phủ đối thủ để chứng minh.

## Kết quả có bằng chứng

`VERIFIED` trong bảng chỉ có nghĩa là nhà phát hành đã công bố nội dung đó; chưa kiểm tra hành vi runtime. Ngày truy cập của mọi nguồn bên dưới là 04/12/2026. Tên phiên bản theo bài viết, không phải build ID hoặc versionCode đã đo.

| Mã | Mức | Kết quả và giới hạn | Phiên bản / nguồn |
|---|---|---|---|
| D01 | VERIFIED | Có tải riêng tài nguyên mô hình tại trang chi tiết tướng và quản lý dọn dẹp DLC. Không xác định được đơn vị file hay định dạng gói. | Ngày Hội Liên Quân, 08/07/2026; [S1](https://lienquan.garena.vn/chi-tiet-ban-cap-nhat-ngay-hoi-lien-quan-08-07-2026/), mục tải xuống và dọn dẹp DLC / trang chi tiết tướng |
| D02 | VERIFIED | Tài nguyên hiển thị tướng ngoài trận được tải theo mức đồ họa; có dọn ảnh cache CDN. Không suy rộng CDN ảnh sang toàn bộ model, âm thanh và hiệu ứng. | Vết Nứt Thời Không, 29/09/2026; [S2](https://lienquan.garena.vn/chi-tiet-ban-cap-nhat-vet-nut-thoi-khong-29-09-2026/), mục Trung tâm tải xuống |
| D03 | VERIFIED | Quy trình công bố có giai đoạn phát hành rồi bắt buộc cập nhật, với hạn chế tương tác giữa phiên bản. Không chứng minh cơ chế tương thích của tài nguyên. | Ngày Hội Liên Quân, 08/07/2026; [S3](https://lienquan.garena.vn/quy-trinh-cap-nhat-phien-ban-ngay-hoi-lien-quan-08-07-2026/), các giai đoạn cập nhật |
| D04 | INFERRED | Nghiên cứu cần phân biệt cập nhật client, lựa chọn tải nội dung và vòng đời cache. Đây là mô hình phân tích từ D01–D03, chưa phải sơ đồ kiến trúc nội bộ. | S1–S3, các phiên bản nêu trên |
| D05 | UNVERIFIED | Skin cụ thể đã được phân phối trước ngày mở bán; chưa có bằng chứng thời điểm nhận byte hoặc thông báo chính thức xác nhận trường hợp cụ thể. | S1–S3 không đủ; skin/build/khu vực chưa xác định |
| D06 | UNVERIFIED | Endpoint tài nguyên, manifest/catalog nội bộ, ID skin → file, container, nén, mã hóa, dependency, delta patch và quy tắc compatibility. | Không có nguồn kỹ thuật trực tiếp trong tập S1–S3; phiên bản chưa xác định |

S1 đăng 07/07/2026, S2 đăng 28/09/2026, S3 đăng 06/07/2026. Đây là ngày bài viết, không phải thời điểm tài nguyên đến thiết bị. Đối chiếu S1 với S2 chỉ cho thấy thay đổi tính năng được công bố; chưa phải so sánh byte tài nguyên giữa hai phiên bản. Phạm vi nguồn là Liên Quân Việt Nam, không suy rộng sang các khu vực Arena of Valor khác.

## Bốn nhánh cần trả lời

Đây là kế hoạch nghiên cứu, không phải khẳng định về cấu trúc game.

| Ưu tiên | Câu hỏi | Đầu ra cần có | Trạng thái hiện tại |
|---|---|---|---|
| 1. Asset Distribution | Nội dung nào đi theo bản client, nội dung nào tải theo yêu cầu? Khu vực, mức đồ họa, thời điểm công bố và phát hành ảnh hưởng thế nào? | Dòng thời gian từng bản; bản đồ các kênh được nhà phát hành mô tả; sổ điều chưa biết | Có D01–D03; đường đi byte chưa xác minh |
| 2. Asset Discovery | Có định danh và quan hệ được công bố nối tướng/skin với tài nguyên không? Có thành phần dùng chung không? | Bảng ánh xạ kèm bằng chứng cho từng quan hệ; không đoán từ tên file hoặc hình giống nhau | UNVERIFIED; thiếu tài liệu kỹ thuật trực tiếp |
| 3. Asset Format | Container, kiểu dữ liệu, dependency và schema được đặc tả thế nào? | Đặc tả có phiên bản và mẫu được phép trong phạm vi; parser độc lập chỉ khi đủ căn cứ | UNVERIFIED; không chọn format dựa trên suy đoán engine |
| 4. Asset Compatibility | Đổi byte, đổi schema, đổi dependency hay chỉ đổi chính sách tải? | Ma trận bản nguồn/đích, khu vực, chất lượng, kết quả và lý do; phân biệt integrity với compatibility | So sánh tài nguyên: NOT RUN |

Mỗi quan sát tương lai cần: `source_url`, `accessed_at`, `evidence_level`, `region`, `platform`, `release_label`, `build_id` nếu có, cùng vị trí bằng chứng. Trường chưa biết ghi rõ chưa biết. Mẫu synthetic hoặc được cấp phép phải có thêm chủ sở hữu, provenance, license và căn cứ phạm vi sử dụng; SHA-256 chỉ xác nhận byte, không xác nhận quyền hay tính tương thích.

## Giả thuyết DN Turbo và Sinon

Tách ba mệnh đề để tránh một đầu mối bị diễn giải thành cả chuỗi:

| Mệnh đề | Mức hiện tại | Bằng chứng cần có để nâng mức |
|---|---|---|
| DN Turbo hợp tác với Sinon hoặc nhiều modder | UNVERIFIED | Nguồn gốc trực tiếp có credit hoặc tuyên bố của bên liên quan; một credit chỉ hỗ trợ trường hợp đó, chưa chứng minh cả mạng lưới |
| Modder dùng dữ liệu được phân phối trước ngày skin phát hành | UNVERIFIED | Căn cứ về nguồn, khu vực/build và thời điểm tài nguyên thực sự có mặt; đối chiếu ngày phát hành chính thức cùng khu vực |
| Tài nguyên gốc của Sinon đến từ một nguồn xác định | UNVERIFIED | Chuỗi provenance có thể kiểm tra; video trình diễn hoặc credit không đủ chứng minh nguồn byte |

Đầu mối tra cứu, truy cập 04/12/2026: [bản sao mô tả video](https://zolotube.com/watch?v=bDwfr5vYs1w) gán credit cho hai tên. Công cụ không truy cập được [URL YouTube tương ứng](https://www.youtube.com/watch?v=bDwfr5vYs1w); chủ kênh, ngày đăng gốc và nội dung gốc chưa được xác minh. Nguồn thứ cấp này chỉ là đầu mối, không dùng làm bằng chứng kỹ thuật. Phiên bản game của video chưa xác định; không tải file mod hoặc lần theo link tài nguyên.

Kế hoạch kiểm chứng: lập từng trường hợp có nguồn trực tiếp; tách thời điểm công bố, trình diễn, tài nguyên xuất hiện và mở bán. Video sớm hơn ngày mở bán không tự chứng minh việc tải trước. Nếu thời điểm phân phối chưa biết, độ sớm của nguồn tài nguyên cũng chưa biết. Các khả năng như nội dung tự dựng, bản xem trước hay nguồn khu vực khác chỉ là giả thuyết thay thế, chưa được khẳng định.

## Ranh giới và điều kiện chuyển bước

- Có thể tiếp tục đối chiếu tài liệu công khai và mô phỏng quy trình trên tài nguyên synthetic trong sandbox dự án.
- Phân tích mẫu tài nguyên game: **BLOCKED trong phạm vi hiện tại**. `AGENTS.md` cấm đọc dữ liệu Liên Quân/Arena of Valor; việc một file tải được công khai không tự thay đổi ranh giới này. Muốn chuyển bước phải có thay đổi phạm vi rõ ràng và hồ sơ quyền tương ứng; lượt này không yêu cầu hoặc thực hiện bước đó.
- Quyền nhà phát hành, quyền tài sản và chấp thuận phân phối vẫn mở. Nghiên cứu này không xác nhận tích hợp hay phát hành sản phẩm.

## Bằng chứng và việc còn lại

Bản HTML công khai của S1–S3, URL, thời điểm tải và SHA-256 nằm trong [hồ sơ bằng chứng](../../evidence/research/distribution-2026-12-04/README.md). Hash chỉ định danh bản thu thập, không xác thực độc lập nội dung nhà phát hành.

| Hoạt động | Trạng thái | Bằng chứng / lý do |
|---|---|---|
| Thu thập tài liệu S1–S3 | Đã thực hiện | HTML và `sources.json` trong hồ sơ bằng chứng |
| Kiểm tra hash và vị trí các mục dẫn chứng | Xem kết quả kiểm tra | `verification.json` trong hồ sơ bằng chứng |
| Quan sát runtime / traffic / đọc dữ liệu game | NOT RUN | Ngoài phạm vi |
| So sánh mẫu tài nguyên game giữa phiên bản | NOT RUN | Chưa có mẫu được chấp thuận trong phạm vi |
| Build / test Android | NOT RUN | Chỉ thay đổi nghiên cứu và hồ sơ bằng chứng |

Bước nghiên cứu kế tiếp được đề xuất: mở rộng dòng thời gian bằng thông báo phát hành chính thức và tìm tài liệu kỹ thuật do chủ sở hữu công bố về catalog, định danh hoặc format. Nếu không có nguồn trực tiếp, giữ UNVERIFIED và ghi thiếu bằng chứng; không lấp khoảng trống bằng mô tả listing hoặc tuyên bố quảng bá.
