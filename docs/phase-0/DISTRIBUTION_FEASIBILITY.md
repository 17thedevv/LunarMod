# Đánh giá khả thi phân phối và thương mại (P0-F)

Tra cứu ban đầu: 2026-12-02; bổ sung kiểm tra nguồn Garena Việt Nam: 2026-12-03. Đây là đánh giá kỹ thuật/chính sách công khai, không phải tư vấn pháp lý hoặc quyết định xét duyệt của store/ad network.

## Kết luận theo điều kiện

**Chưa xác định được đường tích hợp hoặc phân phối thương mại được ủy quyền cho Liên Quân Mobile; điều kiện này hiện BLOCKED.** Bằng chứng chính thức dành riêng cho Việt Nam mạnh hơn phần EULA quốc tế: Garena công khai liệt kê phần mềm bên thứ ba can thiệp vào game, gồm “mod skin” và “mod giao diện”, với khung khóa 3 năm, 10 năm hoặc vĩnh viễn; thông báo năm 2026 yêu cầu dùng client từ website/kho ứng dụng/kênh được Garena ủy quyền rõ ràng và nêu việc sửa client, plugin trái phép hoặc can thiệp chưa được cho phép có thể bị hạn chế đăng nhập, tạm ngừng dịch vụ hoặc khóa tài khoản. Không tìm thấy ngoại lệ hoặc văn bản cho phép LunarMod.

Không thử, reverse engineer, sửa hay phân phối game assets. Không gửi yêu cầu cho publisher thay mặt chủ dự án trong Phase 0.

## Xác minh quyền tích hợp tại Việt Nam (P0.1-D)

- Bài quy định xử phạt của Liên Quân ghi rõ phần mềm bên thứ ba can thiệp vào game, bao gồm mod skin/mod giao diện; khung công bố là 3 năm – 10 năm – vĩnh viễn. Bài viết tự nhận là nguồn quy định hiện hành chính xác nhất từ Hội Đồng Liên Quân Mobile.
- Thông báo ngày 2026-08-18 yêu cầu tải, cài đặt và cập nhật client qua website/kho ứng dụng/kênh được Garena xác nhận hoặc ủy quyền rõ ràng. Bài viết cảnh báo không cài bản vá, plugin, công cụ hoặc chương trình chỉnh sửa không rõ nguồn; sửa client/plugin trái phép/can thiệp chưa được phép có thể dẫn tới hạn chế đăng nhập, tạm ngừng dịch vụ hoặc khóa tài khoản.
- Kết luận Phase 0.1-D: **BLOCKED**. Đây không phải xác nhận pháp lý về mọi cách dùng hoặc ngoại lệ riêng; nhưng hiện không có đường tích hợp được publisher cho phép trong hồ sơ dự án. Không thực hiện game-target test, không xử lý game assets, và không suy diễn từ quyền Android/ADB thành quyền của publisher. Không liên hệ publisher thay mặt người dùng.

## Google Play

- Từ 2026-08-31 app mới/cập nhật phải target API 36+ theo Android/Play target API page; targetSdk phải tiếp tục theo chu kỳ cập nhật.
- Device and Network Abuse policy cấm can thiệp/truy cập trái phép app khác và nêu game cheats/add-ons trái phép. Việc app có listing trên Play không chứng minh rằng hành vi cụ thể đã được chấp thuận.
- IP policy cấm copyright/trademark infringement; Google khuyến nghị chủ sở hữu có tài liệu chứng minh quyền dùng third-party IP và liên hệ Play trước khi gửi.
- `MANAGE_EXTERNAL_STORAGE` chỉ dùng khi SAF/MediaStore không đủ cho core purpose, thuộc special access và cần Play declaration/review. Quyền này vẫn không mở app-private data trong `Android/data`.
- SDK quảng cáo/analytics cũng thuộc trách nhiệm developer; intrusive/disruptive ads bị cấm và ads không được chặn/ảnh hưởng app khác hoặc lừa người dùng bấm.
- Kết quả: **khả năng kỹ thuật upload app ≠ bảo đảm được xét duyệt**. Cần quyền game/asset trước, package listing/test disclosures, permission declaration (nếu có), data safety, privacy policy và review Play.

## Quyền và kênh nội dung

1. Chỉ nhận asset tự tạo hoặc có license rõ ràng cho mobile distribution, sửa đổi, thương mại hóa, quảng bá, địa lý và thời hạn dự kiến.
2. Nguồn community/UGC phải có quy trình xác minh owner grant, takedown, audit trail và ngăn re-upload nội dung độc quyền chưa được cấp phép.
3. Tệp R2 public qua custom domain có thể truy cập bởi người biết URL; presigned URLs là bearer tokens và URL S3-style không hoạt động với custom domain theo docs hiện tại. R2 có TLS và encryption-at-rest theo Cloudflare, nhưng không giải quyết quyền nội dung, authN/authZ của người tải, chữ ký package hay key management.
4. Nếu không cần quyền riêng tư cho asset, static public R2 delivery có thể giảm vận hành, nhưng package phải ký ngoài band và digest được verify trước khi sử dụng. Không đặt Cloudflare API secrets/long-lived signing key trong APK.
5. Không phân phối code tải xuống (DEX/native executable) ngoài Play; remote asset chỉ là data file nằm trong schema allow-list.

## Quảng cáo và monetization

AdMob/Google Publisher Policies áp dụng cho toàn bộ app content, bao gồm links/ads/UGC; vi phạm có thể chặn quảng cáo hoặc đình chỉ tài khoản. Eligibility cuối cùng do ad network kiểm duyệt; policy compliance không bảo đảm fill/revenue. Không tích hợp SDK hay ad ID trong Phase 0. Trước tích hợp: xác minh app/game integration rights, age/rating, consent, ad placement, ad network eligibility, data collection disclosures và Vietnam/local law.

## Dữ liệu cá nhân / Việt Nam

Luật 91/2025/QH15 về bảo vệ dữ liệu cá nhân có hiệu lực từ 2026-01-01; các văn bản hướng dẫn hiện hành phải được rà soát. Analytics/Crashlytics/ads có thể tạo xử lý dữ liệu hoặc transfer ra nước ngoài. Trước bật SDK cần data map, purpose/retention, consent/legal basis, processor/vendor terms, cross-border transfer assessment nếu áp dụng, user notice/deletion and incident response. Tính áp dụng cụ thể và ngoại lệ cho startup cần tư vấn pháp lý tại Việt Nam; không suy luận rằng gói Firebase miễn phí được miễn nghĩa vụ.

## Phân tách khả thi

| Khía cạnh | Kết quả Phase 0 |
|---|---|
| Generic Kotlin sandbox engine | PoC chạy trên JVM và Android API34 emulator; chỉ dùng synthetic target. |
| Android own-app storage / shared Asset Engine | 3/3 instrumentation tests PASS trên Pixel 8 API34 emulator; chỉ `filesDir`, không chạm app khác. |
| Android access to game target | Không chứng minh; modern scoped storage giới hạn. Shizuku/ADB không cấp quyền owner hoặc policy waiver. |
| Publisher/game integration authorization | **BLOCKED** / không có văn bản; nguồn Garena Việt Nam cảnh báo cụ thể về mod skin và client/plugin chưa được phép. |
| Asset redistribution rights | BLOCKED cho game assets; fixtures CC0/synthetic only. |
| Google Play approval | Chưa nộp; không thể kết luận trước-review; rủi ro Device and Network Abuse/IP đáng kể. |
| Monetization | Chưa tích hợp; ad network eligibility và privacy setup chưa xác minh. |
| Cloud delivery | R2 kỹ thuật phù hợp static authorized packages; chưa tạo bucket/account/tokens hay upload. |
| Vietnam privacy compliance | Cần legal review theo PDPL 2025 và Decree 356/2025 tại thời điểm vận hành. |

## Nguồn

- Android [Play target API](https://developer.android.com/google/play/requirements/target-sdk), Google Play [Device and Network Abuse](https://support.google.com/googleplay/android-developer/answer/16559646), [All files access](https://support.google.com/googleplay/android-developer/answer/10467955), [IP policy](https://support.google.com/googleplay/android-developer/answer/9888072), [Developer Program Policy / disruptive ads](https://support.google.com/googleplay/android-developer/answer/18265346): truy cập 2026-12-02.
- [Arena of Valor EULA](https://www.arenaofvalor.com/terms/en.html), [Garena Terms](https://content.garena.com/legal/tos/tos_en.html): truy cập 2026-12-02; jurisdiction-specific Vietnamese game terms still need direct review.
- Garena Liên Quân Việt Nam, [Các hành vi bị xử phạt và thời hạn khóa](https://lienquan.garena.vn/cac-hanh-vi-bi-xu-phat-va-thoi-han-khoa/) (04-07-2023; trang ghi là quy định hiện hành chính xác nhất từ Hội Đồng Liên Quân) và [Thông báo về việc xử lý client không chính thức tại Việt Nam](https://lienquan.garena.vn/thong-bao-ve-viec-xu-ly-client-khong-chinh-thuc-tai-viet-nam/) (18-08-2026): truy cập 2026-12-03.
- Cloudflare R2 [presigned URLs](https://developers.cloudflare.com/r2/api/s3/presigned-urls/), [data security](https://developers.cloudflare.com/r2/reference/data-security/), [public buckets](https://developers.cloudflare.com/r2/buckets/public-buckets/): truy cập 2026-12-02.
- Google [AdMob Publisher Policies](https://support.google.com/admob/answer/10022365): truy cập 2026-12-02.
- Vietnam Law [91/2025/QH15](https://english.luatvietnam.vn/dan-su/law-on-personal-data-protection-law-no-91-2025-qh15-405135-d1.html) and Decree [356/2025/ND-CP](https://english.luatvietnam.vn/decree-no-356-2025-nd-cp-dated-december-31-2025-of-the-government-detailing-a-number-of-articles-and-measures-for-the-implementation-of-the-law-on-p-422896-doc1.html), effective date 2026-01-01; translation/source authority and exact obligations require Vietnamese counsel. Accessed 2026-12-02.
