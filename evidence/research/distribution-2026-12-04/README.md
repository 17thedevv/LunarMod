# Bằng chứng tài liệu công khai về phân phối tài nguyên

Ngày nghiên cứu: 04/12/2026, Asia/Bangkok. Chỉ thu thập ba trang HTML công khai của nhà phát hành; không thu thập game assets, APK hay dữ liệu người chơi. HTML được lưu làm bằng chứng nguồn, không đưa vào gói tài nguyên hoặc sản phẩm.

## Nội dung

- `sources.json`: S1–S3, URL, thời điểm tải có múi giờ, HTTP status, content type, số byte và SHA-256.
- `july-update.html`: S1, công bố phiên bản 08/07/2026.
- `september-update.html`: S2, công bố phiên bản 29/09/2026.
- `july-rollout.html`: S3, quy trình phát hành phiên bản 08/07/2026.
- `verification.json`: kết quả đối chiếu hash và các tiêu đề dẫn chứng trong bản lưu.

Phân tích và giới hạn nằm trong [báo cáo](../../../docs/phase-0/ASSET_DISTRIBUTION_RESEARCH.md). Nội dung nguồn có thể thay đổi khi tải lại; không kỳ vọng hash lần tải mới giống bản lưu.

`.gitattributes` giữ nguyên byte HTML trong Git để chuyển đổi LF/CRLF không làm sai hash sau checkout. Khoảng trắng của tài liệu gốc được giữ nguyên.

## Tái lập kiểm tra bản lưu

Chạy từ thư mục gốc repository bằng PowerShell và Python tiêu chuẩn; không cần dependency bổ sung. Lệnh chỉ đọc bản lưu và in kết quả.

```powershell
@'
import hashlib
import json
from pathlib import Path

root = Path('evidence/research/distribution-2026-12-04')
records = json.loads((root / 'sources.json').read_text(encoding='utf-8'))
checks = {
    'S1': ['Tối ưu tính năng tải xuống và dọn dẹp DLC', 'Tối ưu tải xuống tại trang chi tiết tướng'],
    'S2': ['Thêm chức năng dọn dẹp ảnh cache CDN', 'Hỗ trợ tải tài nguyên hiển thị tướng theo mức đồ họa'],
    'S3': ['GIAI ĐOẠN PHÁT HÀNH PHIÊN BẢN', 'GIAI ĐOẠN CẬP NHẬT PHIÊN BẢN BẮT BUỘC'],
}
results = []
for record in records:
    body = (root / record['file']).read_bytes()
    text = body.decode('utf-8')
    result = {
        'id': record['id'],
        'hash_matches': hashlib.sha256(body).hexdigest() == record['sha256'],
        'size_matches': len(body) == record['bytes'],
        'headings_present': all(heading in text for heading in checks[record['id']]),
    }
    results.append(result)
print(json.dumps(results, ensure_ascii=False, indent=2))
assert all(all(result[key] for key in ('hash_matches', 'size_matches', 'headings_present')) for result in results)
'@ | python -
```

## Đối chiếu lại nguồn web

Dùng URL trong `sources.json` để mở đúng bài viết; đọc các mục được nêu trong báo cáo. Nếu cần thu thập lại, lưu vào thư mục đợt mới và ghi thời điểm/hash mới, giữ nguyên bản lưu này. Không cần tải hình, script, file nhúng, APK hoặc tài nguyên game để kiểm tra các tuyên bố trong báo cáo.

Kiểm tra tiêu đề và hash chỉ xác nhận tính nhất quán của hồ sơ; việc diễn giải nội dung đã được đối chiếu thủ công qua tài liệu web. Không phải kiểm thử tính năng hoặc compatibility của game.
