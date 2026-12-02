# Đánh giá khả thi phân phối và thương mại (P0-F)

Tra cứu: 2026-12-02. Đây là đánh giá kỹ thuật/chính sách công khai, không phải tư vấn pháp lý hoặc quyết định xét duyệt của store/ad network.

## Kết luận theo điều kiện

**Chưa xác định được đường tích hợp hoặc phân phối thương mại được ủy quyền cho Liên Quân Mobile.** EULA Arena of Valor được tra cứu cấm mods/add-ons không được ủy quyền, sao chép/phân phối nội dung và sửa đổi/dựa trên Services hoặc Content ngoài phạm vi cho phép. Đây là tín hiệu rủi ro trực tiếp; phiên bản điều khoản áp dụng cho thị trường Việt Nam, quyền của Garena Việt Nam/Tencent/TiMi, và ngoại lệ bằng văn bản cần được xác minh với publisher. Không có bằng chứng rằng dự án hiện có license.

Không thử, reverse engineer, sửa hay phân phối game assets. Không gửi yêu cầu cho publisher thay mặt chủ dự án trong Phase 0.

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
| Generic Kotlin sandbox engine | Đã có PoC và automated evidence, chỉ cho synthetic target. |
| Android own-app storage | Đã có instrumented test nếu kết quả chạy thành công; không chạm app khác. |
| Android access to game target | Không chứng minh; modern scoped storage giới hạn. Shizuku/ADB không cấp quyền owner hoặc policy waiver. |
| Publisher/game integration authorization | BLOCKED / chưa có văn bản. Điều khoản công khai gây rủi ro. |
| Asset redistribution rights | BLOCKED cho game assets; fixtures CC0/synthetic only. |
| Google Play approval | Chưa nộp; không thể kết luận trước-review; rủi ro Device and Network Abuse/IP đáng kể. |
| Monetization | Chưa tích hợp; ad network eligibility và privacy setup chưa xác minh. |
| Cloud delivery | R2 kỹ thuật phù hợp static authorized packages; chưa tạo bucket/account/tokens hay upload. |
| Vietnam privacy compliance | Cần legal review theo PDPL 2025 và Decree 356/2025 tại thời điểm vận hành. |

## Nguồn

- Android [Play target API](https://developer.android.com/google/play/requirements/target-sdk), Google Play [Device and Network Abuse](https://support.google.com/googleplay/android-developer/answer/16559646), [All files access](https://support.google.com/googleplay/android-developer/answer/10467955), [IP policy](https://support.google.com/googleplay/android-developer/answer/9888072), [Developer Program Policy / disruptive ads](https://support.google.com/googleplay/android-developer/answer/18265346): truy cập 2026-12-02.
- [Arena of Valor EULA](https://www.arenaofvalor.com/terms/en.html), [Garena Terms](https://content.garena.com/legal/tos/tos_en.html): truy cập 2026-12-02; jurisdiction-specific Vietnamese game terms still need direct review.
- Cloudflare R2 [presigned URLs](https://developers.cloudflare.com/r2/api/s3/presigned-urls/), [data security](https://developers.cloudflare.com/r2/reference/data-security/), [public buckets](https://developers.cloudflare.com/r2/buckets/public-buckets/): truy cập 2026-12-02.
- Google [AdMob Publisher Policies](https://support.google.com/admob/answer/10022365): truy cập 2026-12-02.
- Vietnam Law [91/2025/QH15](https://english.luatvietnam.vn/dan-su/law-on-personal-data-protection-law-no-91-2025-qh15-405135-d1.html) and Decree [356/2025/ND-CP](https://english.luatvietnam.vn/decree-no-356-2025-nd-cp-dated-december-31-2025-of-the-government-detailing-a-number-of-articles-and-measures-for-the-implementation-of-the-law-on-p-422896-doc1.html), effective date 2026-01-01; translation/source authority and exact obligations require Vietnamese counsel. Accessed 2026-12-02.
