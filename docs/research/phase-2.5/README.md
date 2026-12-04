# Phase 2.5 — Asset Intelligence & Technical Research

Ngày nghiên cứu: **04/12/2026**, Asia/Bangkok. Quyết định: **CONDITIONAL GO cho nghiên cứu/pipeline tài nguyên có quyền; chưa GO cho phân phối mod Liên Quân**. Chưa mở Phase 3.

## Baseline và cách ly

- Branch: `research/phase-2.5-asset-intelligence`.
- Commit gốc: `5aa40186ddb6857f4efe674539e8a73d4606def9`, gồm baseline Phase 2 `82e9d43` và đợt tài liệu phân phối trước đó.
- Dùng worktree riêng; không sửa production code hoặc nhánh `phase-2/core-product-experience`; PR Phase 2 [#2](https://github.com/17thedevv/LunarMod/pull/2) đang mở khi kiểm tra.
- Nghiên cứu tiếp nối từ baseline, không xem kết luận cũ là bằng chứng mới. Không đọc game data, tải pack game, chạy EXE/APK hoặc cài mã bên thứ ba.
- Yêu cầu Phase 2.5 mới cho phép push/mở PR nghiên cứu nếu có quyền, thay thế quy tắc không push trước đó chỉ trong phạm vi branch này; không tự merge.

## Tài liệu

| Nhánh | Kết quả |
|---|---|
| Tổng quan | [Executive Summary](EXECUTIVE_SUMMARY.md), [Final Recommendation](FINAL_RECOMMENDATION.md) |
| R01 | [Competitor Intelligence](COMPETITOR_INTELLIGENCE.md), [Matrix](COMPETITOR_MATRIX.md), [Supply Chain Map](SUPPLY_CHAIN_MAP.md) |
| R02 | [Edras Case Study](EDRAS_CASE_STUDY.md), [Các trường hợp đối chiếu](CROSS_GAME_CASE_STUDIES.md) |
| R03 | [Toolchain Audit](TOOLCHAIN_AUDIT.md) |
| R04 | [Asset Format Matrix](ASSET_FORMAT_MATRIX.md), [Dependency Model](ASSET_DEPENDENCY_MODEL.md) |
| R05 | [Asset Distribution](ASSET_DISTRIBUTION.md) |
| R06 | [Skin Pack Analysis](SKIN_PACK_ANALYSIS.md) |
| R07 | [Automation Feasibility](AUTOMATION_FEASIBILITY.md) |
| R08 | [PoC Report](POC_REPORT.md), [hướng dẫn lab](../../../research/asset-lab/README.md) |
| R09 | [Business and Risks](BUSINESS_AND_RISKS.md) |
| Bằng chứng | [Evidence Index](EVIDENCE_INDEX.md) và thư mục `evidence/` |

## Quy ước bằng chứng

Theo brief Phase 2.5: `VERIFIED` = quan sát trực tiếp hoặc xác nhận nội dung nguồn; `SUPPORTED` = suy luận được nguồn hỗ trợ; `HYPOTHESIS` = giả thuyết; `CONTRADICTED` = có bằng chứng trái mệnh đề cụ thể; `UNKNOWN` = chưa biết; `BLOCKED` = không đủ điều kiện thực hiện. Tương ứng quy ước cũ: SUPPORTED → INFERRED; HYPOTHESIS/UNKNOWN → UNVERIFIED. Không biến SUPPORTED thành VERIFIED.

VERIFIED cho tuyên bố tác giả chỉ xác nhận **tuyên bố tồn tại**, không xác thực mọi nội dung tuyên bố. VERIFIED cho mã chỉ xác nhận nhánh code được đọc, không xác nhận chạy đúng trên game. Mọi nguồn web trong báo cáo truy cập ngày 04/12/2026; version/commit nằm tại chỉ mục. URL không có ngày đăng được ghi chưa công bố. HYPOTHESIS là đề xuất nghiên cứu của báo cáo, không có nguồn xác nhận sự thật.

## Mức hoàn tất

Đã rà đủ R01–R09 và tạo đầu ra tương ứng. Các câu hỏi nguồn byte Edras, ngày HOK Global/VN, tác giả gốc, mẫu game A/B/C và quyền cung ứng thương mại còn mở; **không đánh dấu toàn giai đoạn PASS**. Chỉ các kiểm tra sandbox có log thực mới được PASS. Bảng trạng thái chi tiết ở Executive Summary.
