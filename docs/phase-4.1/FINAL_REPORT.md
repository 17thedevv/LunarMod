# Nghiệm thu Phase 4.1

| Gate | Trạng thái | Bằng chứng |
| --- | --- | --- |
| G1 Resource Kit Audit | VERIFIED | Ma trận 11 nhóm ghi phạm vi parser, serializer, biến đổi và bằng chứng. [Kiểm toán](RESOURCE_KIT_AUDIT.md). |
| G2 Dependency Graph | VERIFIED | Test đủ bảy trạng thái, cạnh nhiều cấp và chu trình. Nakroth có 230 node với nguồn/trạng thái. [Quy tắc và evidence](DEPENDENCY_RESOLUTION.md). |
| G3 Semantic Transformation | VERIFIED | Các schema được hỗ trợ có test dữ liệu mẫu và test giữ nguyên phần ngoài phạm vi. Action đổi các field đã xác định, đọc lại và kiểm kết quả. [Thực nghiệm](EXPERIMENT_RESULTS.md). |
| G4 Multi-component Resource | PARTIAL | Đã kiểm ba bảng bank và framing Motion/Battle Effect. 2.970 row bank trong lượt đọc mới đều có một thành phần. Schema row đa thành phần và các trường lồng nhau còn thiếu mẫu. [Đối chiếu Nakroth](NAKROTH_15009_DEPENDENCIES.md). |
| G5 Package Generation | VERIFIED | Builder tạo được bốn loại gói trên fixture và kết quả `REFERENCE_ONLY` trên Nakroth. Manifest và CRC32/SHA-256 được kiểm sau khi ghi. [Kết quả](EXPERIMENT_RESULTS.md). |
| G6 Deterministic Output | VERIFIED | Hai lượt sinh ZIP độc lập khớp SHA-256 và JSON trên cả fixture và Nakroth trong cùng toolchain. [Kết quả](EXPERIMENT_RESULTS.md). |
| G7 Dependency Completeness | PARTIAL | Đã đối chiếu tất cả nhánh phát của sáu Wwise Event trên bốn bank theo hai locale, gồm playlist, state group và media nhúng. Closure còn thiếu catalog object đồ họa đúng patch. [Đối chiếu Nakroth](NAKROTH_15009_DEPENDENCIES.md). |
| G8 Studio Integration | VERIFIED | Studio trên Android API 34 nhập baseline qua DocumentsUI, sinh ZIP, hiển thị đồ thị và diff, xuất ZIP cùng hai JSON qua SAF. App đọc lại bản xuất và báo đúng cổng phụ thuộc. [Evidence Android](../../evidence/phase-4.1/studio-android-runtime.json). |
| G9 Installer Regression | VERIFIED | 34 test App qua. Gói nghiên cứu đạt tính toàn vẹn nhưng dừng ở cổng `DEPENDENCIES`. Các ca cài, đọc lại, rollback và restore hiện có tiếp tục qua. |
| G10 Game Compatibility | BLOCKED | Chưa có đích game được phép ghi hoặc evidence game nạp gói. Không chạy giao dịch game. |

APK Studio nằm ở `studio/build/outputs/apk/debug/studio-debug.apk`. APK LunarMod nằm ở `app/build/outputs/apk/debug/app-debug.apk`. [Kiến trúc pipeline](SKIN_GENERATION_ARCHITECTURE.md).
