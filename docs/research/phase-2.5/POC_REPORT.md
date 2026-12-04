# R08 — PoC độc lập

Ngày 04/12/2026. Phạm vi **SYNTHETIC_ONLY**. Source mới tại [research/asset-lab](../../../research/asset-lab/README.md); không thay production code. Không chạy tool bên thứ ba, không dùng tài nguyên AOV/HOK.

## Điều được chứng minh

`lab.py` tự tạo triangle OBJ, texture PPM 2×2, WAV PCM im lặng, material/skin JSON; nhận dạng profile hẹp, đọc metadata, so references với dependency được khai báo, kiểm size/hash/path/provenance/license rồi tạo `.lmpkg` v1. ZIP có thứ tự và thời điểm cố định. Metadata đo và manifest nằm trong [synthetic-package-analysis.json](evidence/synthetic-package-analysis.json).

Graph dựa trên schema fixture và recipe, không khám phá tự động tham chiếu serialized của game. Kiểm tra không phải parser đầy đủ cho mọi OBJ/PPM/WAV, signature check không xác nhận tác quyền.

## Kết quả thực chạy

| Cổng | Trạng thái | Bằng chứng |
|---|---|---|
| 10 kiểm tra Python: format sai, path, dependency, provenance/license, target, giới hạn, reproducibility/integrity | PASS | [python-tests.json](evidence/python-tests.json), [log](evidence/python-tests.log) |
| Gói vào Asset Engine thật: target sai bị từ chối trước mutation, apply và hash từng resource, restore baseline/xóa file mới | PASS | [engine-check.json](evidence/engine-check.json), [Gradle log](evidence/engine-check.log) |
| Parser game / HOK→AOV / thử trên tài khoản | NOT RUN | Ngoài phạm vi và không có mẫu có quyền |
| Android build/UI/thiết bị | NOT RUN | Không sửa app; harness JVM độc lập |
| Benchmark dung lượng skin game/throughput/RAM | NOT RUN | Mẫu 1,6 KiB không đại diện production |

Lần engine-check đầu **FAIL ở harness**: giả định restore trả COMPLETED, trong khi API hiện có trả ROLLED_BACK. Đã đối chiếu code/test hiện có, sửa assertion harness rồi chạy lại thành công; không sửa Asset Engine. Giữ [log lần đầu](evidence/engine-check-initial.log), không che thất bại ban đầu. Không coi trường error còn giữ nguyên ngữ cảnh restore là lỗi game; kết quả dựa trên state và byte khôi phục.

Sandbox target dùng thư mục `experiments/sandbox-target/phase-2.5/<operation-run>/`, giữ hồ sơ/backup hiện có; không commit thư mục chạy. Generated fixtures/output có thể tái tạo, không dùng asset tải ngoài.

## Dependency

Python standard library, không thêm package. Harness Kotlin/JVM dùng Kotlin Gradle plugin **2.2.21**, Gson **2.13.2**, JDK **21**; pin cùng phiên bản experiment hiện có để tái dùng API Asset Engine. Application plugin thuộc Gradle. Không thêm dependency vào app/core. Không tuyên bố source MIT upstream đã được tích hợp.

## Giới hạn và bước tiếp theo

PoC chỉ giảm bất định về đường đi nguồn có provenance→package→engine sandbox. Nó **không giảm trực tiếp** bất định ai cung ứng byte Edras, format game hoặc quyền phát hành. Muốn nhận mẫu game phải có căn cứ quyền và cập nhật phạm vi tương ứng. Chưa có điều kiện để viết converter hoặc Asset Studio đầy đủ.
