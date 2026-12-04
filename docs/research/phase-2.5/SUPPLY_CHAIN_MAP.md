# R01/R05 — Supply Chain Map

Truy cập 04/12/2026. Cạnh liền = quan hệ công bố đã quan sát; cạnh chấm = mắt xích chưa chứng minh. Đây là bản đồ bằng chứng, không phải sơ đồ backend.

```mermaid
flowchart LR
  A[Chủ quyền tài sản AOV/HOK] -. nguồn byte và quyền UNKNOWN .-> B[Sinon2077]
  B -->|credit mod: Edras, Billow| C[DN Turbo: share và app]
  C -->|link công bố| D[YouTube / Play / collection]
  C -->|credit được nhắc lại| E[Max MOBA: trình diễn]
  B -. lineage file UNKNOWN .-> F[AnkLaVua: bản chỉnh thêm được công bố]
  G[Nguồn và tác giả UNKNOWN] -.-> H[Nox / DHA / Nhật Lê / Sơn]
  I[ZIP do người dùng chọn] -->|code import| J[AoVSkins]
  K[UnityPy / AOV UABE / HOK BetaStudio] -. chưa có bằng chứng đối thủ sử dụng .-> B
```

Cạnh Sinon→DN xác nhận **credit trên hai video**, không phải hợp đồng mua bán hay chứng thực tác quyền mesh. Không nối HOK→Sinon bằng cạnh xác nhận chỉ vì video giống nhau. Nguồn: [V-bDwfr5vYs1w, V-tUOTEclXAHQ, V-IFd-U_uuuKM, V-opu6qzsE4D4, T04](EVIDENCE_INDEX.md).

## Chuỗi LunarMod có thể đề xuất

```mermaid
flowchart LR
  R[Chủ quyền / tác giả độc lập] --> P[Hồ sơ quyền và phạm vi tác phẩm]
  P --> Q[Tiếp nhận mẫu có provenance]
  Q --> S[Kiểm định format, hash, dependency]
  S --> V[Kiểm định version và sandbox]
  V --> L[Đóng gói lmpkg]
  L --> T[Cổng phát hành có bằng chứng quyền]
```

Đây là **thiết kế đề xuất**, chưa có nhà cung cấp game xác nhận. Chủ thể có quyền sửa và chia sẻ pack có thể vẫn không sở hữu tài sản gốc; hợp đồng modder không tự thay thế giấy phép publisher/IP bên thứ ba. Với nội dung cộng đồng, kiểm tra nguyên bản hoặc quyền phái sinh, quyền sửa, tái phân phối, thương mại, lãnh thổ, thời hạn và thu hồi.

Khả năng tự làm pipeline hợp lệ không đồng nghĩa có quyền hoặc có khả năng làm skin AOV. Điểm đứt hiện tại nằm trước bước nhận mẫu game: nguồn byte và quyền phân tích/phân phối chưa có bằng chứng.
