# Kiểm toán kỹ thuật đối thủ (P0-A)

Ngày truy cập nguồn: 2026-12-02 (Asia/Bangkok). Store listing có thể thay đổi theo vùng và tài khoản. Không tải hoặc phân tích APK. Metadata nội bộ, manifest chi tiết, framework và SDK chỉ được ghi VERIFIED nếu có nguồn công khai trực tiếp.

## Tóm tắt bằng chứng

| Đối thủ | VERIFIED | INFERRED | UNVERIFIED / BLOCKED |
|---|---|---|---|
| Skin Tools LQ | Tên được nêu trong brief dự án. | Có thể có nhiều ứng dụng/nhãn dùng tên gần giống. | Không xác định duy nhất được nhà phát hành, package ID hay listing chính thức; kiến trúc, quyền, SDK, kích thước và kênh phát hành: UNVERIFIED. |
| Nox Skins Tool LQ | Listing Google Play `com.nox.aov.std`, Nindle Studio, có quảng cáo, mô tả mod skin/giảm lag; listing công khai review về lỗi fix/crash và hiệu ứng thiếu; listing hiển thị cập nhật 2026-07-22. | Nội dung công khai gợi ý tùy chỉnh giao diện cục bộ; không chứng minh implementation. | Manifest, ad libraries, framework, quyền và dung lượng cài chính xác: UNVERIFIED. |
| Nox Skin Tool PRO | Google Play liệt kê Nindle Studio, ads và nội dung skin. AppBrain ghi Android 7+, 90.9 MB, cập nhật 2026-10-09. | AppBrain là nguồn tổng hợp thứ ba, không phải publisher; số liệu thay đổi theo phiên bản/variant. | Manifest, framework, permission set, ad SDK, APK internals: UNVERIFIED. |
| DN Turbo | AppBrain ghi DN Turbo Skin Tools 120 FPS version 18.5, cỡ 21.44 MB, có ads, cập nhật 2026-09-25. Bản DN Turbo Mod Skin - Mod LQ cũ bị gỡ khỏi Play 2023 theo AppBrain. | Có nhiều tên/variant; không gộp dữ liệu package cũ và mới. | Package variant chính xác cho tên ngắn “DN Turbo”, manifest/framework/SDK: UNVERIFIED. |
| Z MOD SKIN | Listing Google Play `com.zmodskin.app`, Quanh1 XNext, 100K+ downloads, có ads, cập nhật 2026-05-09; mô tả customization và 120 FPS. Changelog nhắc lỗi kết nối ADB WiFi. | Có thể có luồng hỗ trợ ADB theo listing/changelog; chưa kiểm tra thực tế. | Manifest, ad SDK, framework, kích cỡ APK/AAB và quyền: UNVERIFIED. |
| AoVSkins | Public GitHub `binhmod/AoVSkins`; README mô tả import skin bằng Shizuku, backup/xóa tài nguyên, chạy qua Shizuku/ADB/root; GitHub hiển thị Apache-2.0. README nói app copy mod files vào game data. | Open-source repo minh họa mô hình helper; không xác lập quyền pháp lý hay an toàn khi tương tác game. | APK provenance, tương thích phiên bản game, QA, quyền phân phối tài nguyên: UNVERIFIED. Không dùng mã/asset trong dự án này. |

## Bằng chứng review và hỗ trợ

- Review listing Nox LQ (17-06-2024) báo lỗi hoạt ảnh recall Violet; review khác (11-06-2025) nói thao tác fix thất bại. VERIFIED là review tồn tại; nguyên nhân/tái hiện: UNVERIFIED.
- AppBrain hiển thị nhận xét người dùng về lỗi vào trận, glitch và lỗi sau cập nhật cho DN Turbo/Nox PRO. Đây là chỉ dấu định tính, không phải benchmark: VERIFIED là review tồn tại; reliability trend là INFERRED.
- Video trên kênh Z MOD SKIN hướng dẫn cấp SAF và nói về lỗi mạng. VERIFIED là hướng dẫn công khai tồn tại; SAF có thể được dùng trong workflow: INFERRED.

## Đối chiếu kỹ thuật quan sát được

| Hạng mục | Kết quả |
|---|---|
| Framework | Chưa xác minh cho app thương mại. AoVSkins là Android source repo; không suy ra framework đối thủ khác. |
| Permissions / manifest | BLOCKED: không có APK được thu thập hợp lệ trong phạm vi hiện tại. Cần APK có phép hoặc manifest publisher công bố. |
| Quảng cáo | Google Play khai báo “Contains ads” cho Nox LQ, Nox PRO và Z MOD; SDK cụ thể chưa xác minh. |
| Resource management | AoVSkins README mô tả zip/import, backup, restore và Shizuku/ADB/root. Các app khác: UNVERIFIED. |
| Kênh phát hành | Nox LQ, Nox PRO, Z MOD có listing Play tại thời điểm tra cứu. DN Turbo có variant cũ bị gỡ và listing khác còn thấy qua dữ liệu thứ ba. AoVSkins GitHub. Store presence không chứng minh compliance. |
| Update/size | Một số số liệu thứ cấp không đồng nhất; Play split delivery có thể khác APK mirror/installed size. |
| Open source | AoVSkins GitHub hiển thị Apache-2.0. Shizuku source Apache-2.0 nhưng có ngoại lệ icon/branding; cần rà soát đúng dependency version. |

## Kết luận

Nguồn công khai cho thấy đối thủ quảng bá skin/visual customization; một số listing khai báo ads, còn review gợi ý pain points reliability/compatibility nhưng evidence chất lượng thấp. Không đủ dữ liệu để so sánh chính xác kiến trúc, quyền hay SDK. Không chép code/asset. Phân tích sâu cần APK/manifest được cung cấp hợp lệ.

## Nguồn

1. Google Play — [Nox Skins Tool LQ](https://play.google.com/store/apps/details?id=com.nox.aov.std), truy cập 2026-12-02.
2. Google Play — [Z MOD SKIN](https://play.google.com/store/apps/details?id=com.zmodskin.app), truy cập 2026-12-02.
3. Google Play — [Nindle Studio listing](https://play.google.com/store/apps/dev?id=5165098233708913626), truy cập 2026-12-02.
4. AppBrain — [Nox Skin Tool PRO](https://www.appbrain.com/app/nox-mod-skin-pro-mod-skin-lq/com.noxinfinity.modskin), [DN Turbo current](https://www.appbrain.com/app/dn-turbo-lq-120-fps-mod-skin/com.modaov.turbogamebooster), [DN Turbo old](https://www.appbrain.com/app/dn-turbo-mod-skin-mod-lq/com.modaov.turbogameboosterpro), truy cập 2026-12-02; analytics thứ ba.
5. GitHub — [AoVSkins](https://github.com/binhmod/AoVSkins), truy cập 2026-12-02.
6. [Z MOD SKIN SAF help video](https://www.youtube.com/watch?v=wxaToI5h0Bg), truy cập 2026-12-02.

Giới hạn: không kiểm tra APK, manifest, binary, code đối thủ hoặc runtime.
