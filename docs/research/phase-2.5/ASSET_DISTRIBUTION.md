# R05 — Phân phối và vòng đời tài nguyên

Truy cập 04/12/2026. Phiên bản Liên Quân VN 08/07 và 29/09/2026 từ W01–W03; nguồn công bố và giới hạn tại [Evidence Index](EVIDENCE_INDEX.md).

## Đã biết

- **VERIFIED, W01:** nhà phát hành mô tả tải riêng mô hình tại trang tướng và quản lý dọn dẹp DLC.
- **VERIFIED, W02:** mô tả tải tài nguyên hiển thị ngoài trận theo mức đồ họa, dọn cache ảnh CDN. Chưa xác minh model/audio dùng cùng CDN ảnh.
- **VERIFIED, W03:** có cửa sổ cập nhật tùy chọn rồi bắt buộc, hạn chế tương tác giữa người dùng khác phiên bản. Chưa xác minh protocol hoặc binary compatibility.
- **VERIFIED, W08 và V-bDwfr5vYs1w:** skin Li Xin có lịch công bố Trung Quốc sớm hơn video mod AOV nhiều tháng. Điều này không nói byte đi đường nào.

## Phân biệt năm trạng thái

| Trạng thái | Bằng chứng cần có | Kết quả Edras |
|---|---|---|
| Chưa mở bán | Lịch/quy tắc bán cùng khu vực, cùng thời điểm quan sát | U01 người dùng báo; thiếu lịch VN độc lập |
| Chưa phát hành khu vực | Lịch nhà phát hành theo region/platform | Global/VN UNKNOWN |
| Đã có trong client | Catalog/manifest hoặc corpus có quyền, build/hash/time | UNKNOWN; chưa đọc dữ liệu game |
| Chỉ có trong game khác | Đối chiếu cả hai catalog theo thời gian; vắng trong tập tìm không chứng minh vắng toàn bộ | Không xác định “chỉ”; đã có công bố HOK CN |
| Cộng đồng tự thiết kế | Workfile, tác giả, license và chuỗi quyền phái sinh | UNKNOWN cho các pack đối thủ |

## Vòng đời cần kiểm chứng

Sản xuất → build nội bộ → phát hành test nếu có → phát hành client/resource theo khu vực → lựa chọn tải → bật nội dung/sự kiện/mở bán → hotfix/cache cleanup. Đây là **HYPOTHESIS mô hình nghiên cứu**, không gán mọi bước cho mọi skin.

Thời điểm `t_asset_available`, `t_preview`, `t_sale`, `t_video`, `t_client_update` cần độc lập. Chênh lệch t_video < t_sale không chứng minh preload, public test hoặc truy cập nội bộ. Tài nguyên đã có trên đĩa cũng không tự được cấp phép đọc/sửa/tái phân phối.

## Các khoảng trống

Pre-download skin cụ thể, content manifest/catalog API công khai được cấp quyền, resource revisions, delta/full update, CDN endpoint asset, quyền public test và ánh xạ nội dung khu vực đều **UNKNOWN**. Không dò endpoint, giải bảo vệ, đăng nhập máy chủ test hay tải tài nguyên trong đợt này.

Tài liệu được ưu tiên tiếp theo là đặc tả và kênh partner do chủ quyền công bố; nếu chỉ có thông báo sự kiện thì ghi observation vào timeline. Có chương trình creator/esports được nhà phát hành quảng bá, nhưng quyền làm video/tài nguyên truyền thông không tự mở rộng sang phân phối bundle game. [Đầu mối chính thức](https://www.youtube.com/watch?v=k6J_BDOM8OY), W16.

## Nguồn cung hợp lệ

Ưu tiên nội dung nguyên bản có hợp đồng hoặc giấy phép cho các quyền thực sự cần. Partner chính thức là phương án cần xác nhận, chưa có lời hứa chấp nhận LunarMod. Public test và khác khu vực không được dùng như một cách thay thế quyền. Các nguồn được cấp phép cho công việc sáng tạo/video phải kiểm tra giới hạn tác phẩm, thương mại, lãnh thổ và xuất raw assets riêng.
