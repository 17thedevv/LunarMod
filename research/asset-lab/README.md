# Asset Lab — PoC Phase 2.5

Prototype độc lập, ngoại tuyến, chỉ tài nguyên tự tạo. Không tích hợp UI/production, không truy cập AOV/HOK. Kết quả không chứng minh tương thích game.

## Chạy lại

Từ root repository, dùng Python 3.13.3 (hoặc Python 3 phù hợp với code), JDK 21 và Gradle wrapper hiện có:

```powershell
python research/asset-lab/lab.py
python -m unittest discover -s research/asset-lab -p test_lab.py -v
.\gradlew.bat -p research/asset-lab/engine-check run --no-daemon
```

`lab.py` tạo `output/self-created/` có recipe/provenance/license, năm resource và `output/synthetic-asset-lab.lmpkg`. Manifest/hash/số đo ghi vào `docs/research/phase-2.5/evidence/synthetic-package-analysis.json`. Mỗi lần engine-check tạo thư mục UUID mới dưới `experiments/sandbox-target/phase-2.5/`; giữ backup/journal theo hành vi engine. Không xóa đệ quy hoặc ghi vào thư mục game.

`output/`, cache và sandbox chạy được ignore; không commit binary fixture. Các tài nguyên do generator tự tạo khai báo CC0-1.0; metadata `example.invalid` là định danh fixture, không chứng từ quyền game.

## Profile và giới hạn

- MODEL: OBJ đúng một tam giác, ba đỉnh, không material ngoài.
- TEXTURE: PPM P3 đúng 2×2, 8-bit RGB.
- AUDIO: WAV PCM mono 8 kHz, 80 frame im lặng.
- MATERIAL/METADATA: JSON schema fixture nội bộ, references phải khớp recipe.
- ≤32 resource, ≤1 MiB/file, ≤4 MiB expanded; path `resources/` an toàn; reject loại/target/license/provenance lạ, thiếu dependency, cycle, symlink, path trùng casefold.

Không phải general-purpose importer; không nhận bundle, executable, plugin hay script. Recognition vừa theo loại khai báo vừa theo cấu trúc profile; không suy từ extension một mình.

## Dependencies

Python standard library. Harness Kotlin plugin 2.2.21/Gson 2.13.2 pin đúng phiên bản experiment đã có, chỉ để gọi Asset Engine thật; JDK 21. Không thêm dependency production hoặc third-party source. Gradle có thể cần tải dependency nếu cache chưa có.

10 test Python kiểm format/path/dependency/quyền mẫu/quota/deterministic integrity; harness kiểm incompatible target trước mutation, apply/hash và restore bằng byte. Log/báo cáo thực chạy được giữ tại [bằng chứng](../../docs/research/phase-2.5/EVIDENCE_INDEX.md).

## Tái lập hồ sơ

Chạy `python research/asset-lab/verify_research.py` sau các bước trên để kiểm tra đủ tài liệu, liên kết và phạm vi thay đổi. Muốn thu metadata video mới từ các URL đã ghi, dùng `collect_public_metadata.py --output docs/research/phase-2.5/evidence/public-videos-new.json`; script không tải media hoặc file mod, không chạy mã bên ngoài và không ghi đè bản ghi cũ. Parser metadata có thể hỏng khi YouTube đổi HTML; khi đó ghi UNKNOWN/BLOCKED.
