# Nghiệm thu Phase 4.1

| Gate | Trạng thái | Bằng chứng |
| --- | --- | --- |
| G1 Resource Kit Audit | VERIFIED | Ma trận 11 nhóm ghi phạm vi parser, serializer, biến đổi và bằng chứng. [Kiểm toán](RESOURCE_KIT_AUDIT.md). |
| G2 Dependency Graph | VERIFIED | Test đủ bảy trạng thái, cạnh nhiều cấp và chu trình. Nakroth có 230 node với nguồn/trạng thái. [Quy tắc và evidence](DEPENDENCY_RESOLUTION.md). |
| G3 Semantic Transformation | VERIFIED | Các schema được hỗ trợ có test dữ liệu mẫu và test giữ nguyên phần ngoài phạm vi. Action đổi các field đã xác định, đọc lại và kiểm kết quả. [Thực nghiệm](EXPERIMENT_RESULTS.md). |
| G4 Multi-component Resource | PARTIAL | Đã kiểm nhiều bảng và nhiều bank trên Nakroth. Row bank có nhiều thành phần, Motion lồng nhau và schema Battle Effect ngoài trường đã biết còn thiếu mẫu đối chiếu. |
| G5 Package Generation | VERIFIED | Builder tạo được bốn loại gói trên fixture và kết quả `REFERENCE_ONLY` trên Nakroth. Manifest và CRC32/SHA-256 được kiểm sau khi ghi. [Kết quả](EXPERIMENT_RESULTS.md). |
| G6 Deterministic Output | VERIFIED | Hai lượt sinh ZIP độc lập khớp SHA-256 và JSON trên cả fixture và Nakroth trong cùng toolchain. [Kết quả](EXPERIMENT_RESULTS.md). |
| G7 Dependency Completeness | PARTIAL | Closure đạt trên fixture có catalog đầy đủ. Nakroth thiếu mapping object vật lý cùng patch. Bảy bundle ứng viên đã báo bảo vệ. [Evidence Phase 4](../../evidence/phase-4/redmi-nakroth-dlc-2026-12-26.tsv). |
| G8 Studio Integration | VERIFIED | Studio trên Android API 34 nhập baseline qua DocumentsUI, sinh ZIP, hiển thị đồ thị và diff, xuất ZIP cùng hai JSON qua SAF. App đọc lại bản xuất và báo đúng cổng phụ thuộc. [Evidence Android](../../evidence/phase-4.1/studio-android-runtime.json). |
| G9 Installer Regression | VERIFIED | 34 test App qua. Gói nghiên cứu đạt tính toàn vẹn nhưng dừng ở cổng `DEPENDENCIES`. Các ca cài, đọc lại, rollback và restore hiện có tiếp tục qua. |
| G10 Game Compatibility | BLOCKED | Chưa có đích game được phép ghi hoặc evidence game nạp gói. Không chạy giao dịch game. |

APK Studio nằm ở `studio/build/outputs/apk/debug/studio-debug.apk`. APK LunarMod nằm ở `app/build/outputs/apk/debug/app-debug.apk`. [Kiến trúc pipeline](SKIN_GENERATION_ARCHITECTURE.md).
