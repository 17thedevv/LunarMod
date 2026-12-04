# R01 — Nghiên cứu đối thủ và cá nhân

Truy cập 04/12/2026. Dựa trên nguồn gốc trực tiếp khi có; không cài app và không suy nội bộ từ listing. Xem [matrix](COMPETITOR_MATRIX.md) để so sánh.

## DN Turbo và Sinon2077

VERIFIED: metadata video gốc Edras và Billow cùng credit Sinon mod/DN share; DN có listing Play, khai báo quảng cáo. UI YouTube của video Edras có tùy chọn hội viên; có link phân phối trong bình luận ghim. Các link chỉ là bằng chứng kênh công bố, không phải xác nhận mọi pack miễn phí/trả phí hay số tiền tác giả nhận. [V-bDwfr5vYs1w, V-tUOTEclXAHQ, W10](EVIDENCE_INDEX.md).

SUPPORTED: mô hình ít nhất một modder được ghi công và một đầu mối phân phối/app. UNKNOWN: DN tự làm tỷ lệ bao nhiêu, có mạng lưới bao nhiêu người, có mua file, điều khoản hợp tác, nguồn byte và công cụ tạo mod. Không gắn tên Alanshown, UnityPy hoặc skins-diffusion cho DN/Sinon vì chưa có chứng cứ.

Tập 29 video DN được lấy từ một trang Videos công khai là mẫu thuận tiện, không phải toàn bộ lịch sử. Nhãn nhiều bản Edras từ tháng 9–11 cho thấy công bố cập nhật lặp lại; không đo SLA, thời gian chế tác hoặc phiên bản file. [public-videos.json](evidence/public-videos.json).

## NoxAOV / Nox Skins Tool

VERIFIED: `noxaov.vn` giới thiệu cộng đồng và bộ app, gồm Nox Skins Tools, ShizuShell và ToolZSTD. Nox LQ `com.nox.aov.std` trên Play ghi Nindle Studio, quảng cáo, cập nhật hiển thị 10/10/2026. Website và listing là hai tín hiệu riêng; chưa có bằng chứng pháp nhân để gộp mọi variant/nhà phát triển. [W09, W11](EVIDENCE_INDEX.md#nguon-web).

UNKNOWN: ai sản xuất pack, quan hệ với Sinon/DN, server/catalog nội bộ, tool tác giả thật dùng. Việc website quảng bá ToolZSTD chỉ xác nhận một sản phẩm trong bộ, không chứng minh toàn bộ pipeline dùng Zstandard hoặc skin chỉ là patch. Bài hướng dẫn không chứng minh binary architecture.

## DHA Mod

VERIFIED: repo `dhagm/AOV-Mods` có `index.html` tự ghi DHA Mod, trang danh sách có link download tương đối với tên ZIP; JavaScript kiểm tra tồn tại bằng HEAD. Đây là bằng chứng website catalog/phân phối tĩnh, không phải source của công cụ tạo pack. Commit mới nhất quan sát 01/04/2022; tree không có LICENSE. Không tải `modfiles`. [T05](EVIDENCE_INDEX.md#repository-va-code).

UNKNOWN: chủ thể hoạt động hiện tại, các kênh mới, nguồn/tác giả pack, quyền tài sản và kiếm tiền. Không suy repo lịch sử đại diện toàn hoạt động hiện tại.

## Nhật Lê Mod Skin

VERIFIED: video trên kênh Nhật Lê, đăng 07/02/2025 (metadata theo múi giờ gốc; Asia/Bangkok là 07/02 22:37), mô tả quy trình cài/xóa file mod Android. Đây là đầu mối hướng dẫn và phân phối; không đủ xác nhận người tự sản xuất mesh/animation. [V-bf_-AjGsQwM](EVIDENCE_INDEX.md#video-cong-khai).

UNKNOWN: lịch pack, đối tác, nguồn byte, doanh thu và quyền. Tránh nhầm người cùng tên trong kết quả tìm kiếm.

## Sơn Mod AOV

VERIFIED: video Pack 32 Skin, metadata ngày 14/08/2025 ở Asia/Bangkok, mô tả tự ghi credit file cho Sơn Mod AOV. Đây là tuyên bố tác giả gói, không tự chứng minh quyền tài nguyên gốc hoặc 32 skin đều hoạt động. [V-rOj6ol9bfuY](EVIDENCE_INDEX.md#video-cong-khai).

UNKNOWN: công cụ, chi phí, quan hệ DN/Sinon và nguồn từng thành phần. Một video năm 2025 không đo được nhịp cập nhật 2026.

## AoVSkins

VERIFIED từ code: Android Java, người dùng chọn ZIP, xử lý qua script và Shizuku; app không phải hệ thống tạo nguồn tài nguyên. `MainActivity.java` và Gradle đã đọc, không chạy. Apache-2.0 ở root; không suy license đó cho ZIP người dùng nhập. [T04](EVIDENCE_INDEX.md#repository-va-code).

UNKNOWN: mọi pack cụ thể, quyền phát hành game asset, reliability thực tế. Public code không phải bằng chứng app được nhà phát hành chấp thuận.

## Đầu mối ngoài danh sách ưu tiên

- VERIFIED: Max MOBA Game ghi credit Edras hai bên; đây là kênh trình diễn/tái dẫn nguồn. [V-IFd-U_uuuKM](https://www.youtube.com/watch?v=IFd-U_uuuKM).
- VERIFIED: AnkLaVua (Wuix) công bố bản Edras có chỉnh thêm và credit; chưa xác minh chuỗi file hoặc quyền sửa. [V-opu6qzsE4D4](https://www.youtube.com/watch?v=opu6qzsE4D4).
- VERIFIED: fermsoftware có repo EXE archived; K0lb3/UnityPy và Perfare/AssetStudio cung cấp mã tool chung. Chưa có cạnh chứng cứ nối các tool này tới đối thủ thương mại. [Toolchain Audit](TOOLCHAIN_AUDIT.md).

Facebook/TikTok và một số trang JavaScript không cung cấp đủ hồ sơ trực tiếp để định danh/hợp đồng. Không truy cập nhóm riêng, không gửi tin và không coi mirror lặp lại là các xác nhận độc lập.
