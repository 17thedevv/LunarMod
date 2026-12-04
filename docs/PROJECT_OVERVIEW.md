# Tổng quan dự án

## Mục tiêu

Đánh giá tính khả thi kỹ thuật của ứng dụng Android quản lý tài nguyên đồ họa được cấp phép, hướng tới người chơi tại Việt Nam. Sản phẩm thương mại dài hạn chỉ có thể hỗ trợ Arena of Valor/Liên Quân Mobile nếu quyền sử dụng, quy tắc của nhà phát hành và yêu cầu nền tảng được xác minh trước.

## Ranh giới Phase 0

Phase 0 gồm nghiên cứu, đặc tả định dạng gói độc lập, PoC tổng quát chạy trên thư mục sandbox do dự án kiểm soát, và đánh giá rủi ro phân phối. Không có giao diện sản phẩm, tích hợp quảng cáo/analytics, máy chủ, backend, tài khoản, hay thao tác trên game thật.

## Nguyên tắc

- Kotlin, Jetpack Compose, Material 3, Coroutines/StateFlow, MVVM/Repository là định hướng sản xuất đã chọn; PoC hiện tại dùng Kotlin/JVM thuần để cô lập engine.
- Ưu tiên lưu trữ nội bộ ứng dụng và Storage Access Framework khi phù hợp. Không coi quyền hệ điều hành là sự cho phép của chủ ứng dụng đích.
- Tài nguyên phải có nguồn gốc, chủ sở hữu, quyền sử dụng và giấy phép kiểm chứng được.
- Mọi kết luận phải liên kết bằng chứng tái lập; giả thuyết và điều chưa biết được ghi riêng.

## Kết luận sơ bộ

Khả năng xử lý gói và giao dịch tệp trong sandbox tổng quát là khả thi để kiểm chứng bằng PoC. Khả năng tích hợp với trò chơi, quyền phân phối nội dung, chấp thuận Google Play và thương mại hóa vẫn chưa được chứng minh. Không được diễn giải kết quả sandbox thành khả năng tương thích với game.

## Ưu tiên nghiên cứu bổ sung — 04/12/2026

Theo định hướng trao đổi mới, ưu tiên giảm bất định về phân phối, định danh, định dạng và tương thích tài nguyên trước khi đầu tư thêm vào ứng dụng Android. Lượt này chỉ nghiên cứu nguồn công khai, không mở phase hoặc tích hợp mới. Xem [báo cáo phân phối tài nguyên](phase-0/ASSET_DISTRIBUTION_RESEARCH.md) và hồ sơ bằng chứng đi kèm; phân tích mẫu tài nguyên game vẫn ngoài phạm vi hiện tại.
