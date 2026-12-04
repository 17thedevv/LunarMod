# Quyết định cuối — CONDITIONAL GO

Ngày 04/12/2026. **Tiếp tục chỉ với nghiên cứu nguồn có quyền và pipeline sandbox hẹp. Chưa tiếp tục Phase 3, chưa xây LunarMod Asset Studio đầy đủ, chưa có GO cho phân phối Skin Pack Liên Quân.** Quyết định này không dựa trên công sức đã đầu tư.

## Trả lời chín câu hỏi

| Câu hỏi | Trả lời có bằng chứng |
|---|---|
| 1. Đối thủ lấy tài nguyên từ đâu? | DN công khai credit Sinon tạo mod cho Edras/Billow; đây là một nguồn pack được ghi công. Nguồn byte đồ họa gốc UNKNOWN. AoVSkins nhận ZIP từ người dùng. Nox/DHA/Nhật/Sơn chưa có chuỗi nguồn đủ kiểm chứng. [R01](COMPETITOR_INTELLIGENCE.md) |
| 2. Đâu là xác minh/giả thuyết? | VERIFIED credit/video/date/code/license; SUPPORTED phân công modder–phân phối ở hai case. H1–H5 nguồn client/test/khu vực/HOK/tái dựng còn HYPOTHESIS. Global/VN release và tác giả byte gốc UNKNOWN. [Edras](EDRAS_CASE_STUDY.md) |
| 3. Bí quyết/lợi thế là gì? | SUPPORTED có năng lực phối hợp nguồn mod và cập nhật/phân phối nội dung công khai. Chưa chứng minh tool độc quyền, quan hệ nội bộ publisher hoặc tốc độ sản xuất. Không gắn tool cụ thể cho ai. [Map](SUPPLY_CHAIN_MAP.md) |
| 4. LunarMod làm tương đương bằng nguồn hợp lệ được không? | Có thể xây pipeline cho nội dung nguyên bản/được cấp quyền; PoC chứng minh packaging hẹp. Chưa chứng minh nguồn cung hoặc tích hợp AOV tương đương đối thủ. [PoC](POC_REPORT.md) |
| 5. Công sức/chi phí? | Kế hoạch giả định: 16–40 giờ giảm bất định; sau đủ nguồn, 80–160 giờ bản nội bộ generic, 8–24 giờ/tháng bảo trì. Với giả định 500.000 VNĐ/giờ: 8–20 triệu, 40–80 triệu và 4–12 triệu/tháng tương ứng. Chưa gồm content/license, game adapter, studio hoặc production hosting. [Mô hình](AUTOMATION_FEASIBILITY.md) |
| 6. Có nên xây Asset Studio? | Chưa. Một inspector/rights intake/builder nhỏ đủ kiểm giả thuyết tiếp theo. Chưa có corpus, adapter requirements hoặc quyền để biện minh studio đa định dạng. |
| 7. Có thể tái dùng tool nào? | UnityPy, ý tưởng graph AOV UABE và ingestion scripts MIT là ứng viên sau audit license/dependency/phạm vi. Không tool nào đã được phê duyệt tích hợp. EXE phi thương mại, PyPI custom license/repo 404 và DHA thiếu license không phải lựa chọn sẵn dùng. [Audit](TOOLCHAIN_AUDIT.md) |
| 8. Thử nghiệm nhỏ nhất tiếp theo? | Hồ sơ một nhà cung cấp có quyền và một mẫu có danh sách quyền/build/region/dependency; chỉ nhận byte game sau cập nhật phạm vi. Chạy cùng intake/manifest/engine sandbox, ghi phần unknown. Không cần backend hay UI studio. |
| 9. Có nên đầu tư tiếp? | Có điều kiện cho nội dung có quyền, với ngân sách giới hạn; chưa cho mô hình phân phối mod AOV. Nếu không đóng được rights/source gate, chuyển hướng hoặc NO GO cho mô hình đó. [Rủi ro](BUSINESS_AND_RISKS.md) |

## Các cổng chưa đạt

| Cổng | Trạng thái |
|---|---|
| Có ít nhất một nguồn game asset với chuỗi quyền đủ | BLOCKED — chưa có hồ sơ |
| Có quyền publisher/tích hợp game | BLOCKED — chưa có văn bản |
| A/B/C được kiểm tra tĩnh thực | BLOCKED — chưa có mẫu có phép |
| Xác định nguồn byte Edras và author thực | UNKNOWN |
| Global/VN release dates có chứng cứ độc lập | UNKNOWN |
| Corpus nhiều version và QA compatibility game | NOT RUN |
| Play/production distribution | NOT RUN |
| Khả năng packaging/validation synthetic | PASS theo hồ sơ P01–P03; chỉ sandbox |

Không đánh dấu giai đoạn PASS toàn bộ. Các mục chưa biết được ghi thành blocker cụ thể để quyết định bước sau; không cần tiếp tục quét đối thủ vô hạn hoặc xây studio để che khoảng trống nguồn cung.
