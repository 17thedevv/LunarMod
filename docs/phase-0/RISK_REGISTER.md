# Sổ đăng ký rủi ro Phase 0

Đánh giá ban đầu theo bằng chứng công khai đến 2026-12-02. Mức: Critical / High / Medium / Low.

| ID | Rủi ro | Mức | Bằng chứng / trạng thái | Kiểm soát / hành động trước Phase 1 |
|---|---|---:|---|---|
| R01 | Không có quyền publisher cho tích hợp game/mod | Critical | BLOCKED; Garena VN nêu mod skin/mod giao diện thuộc phần mềm bên thứ ba can thiệp game (khung 3 năm–10 năm–vĩnh viễn); thông báo 2026 chỉ định kênh client chính thức/được ủy quyền rõ ràng. Không có giấy phép/ngoại lệ cho LunarMod trong hồ sơ. | Dừng mọi game target work; cần văn bản ủy quyền rõ ràng và legal review theo lãnh thổ trước khi cân nhắc tiếp tục. |
| R02 | Game assets copyrighted/trademarked, redistribution/derivative rights thiếu | Critical | BLOCKED; không có asset grant | Chỉ synthetic/self-made/fully licensed content; keep provenance/license evidence. |
| R03 | Play Device and Network Abuse/IP rejection or account action | High | Policy explicitly covers unauthorized app interference and IP | Pre-submission policy review and written publisher permission; Play review remains unknown. |
| R04 | Android storage APIs cannot access/modify intended third-party private path | High | Scoped storage, SAF restrictions, app UID isolation | Use supported user-selected files only; test an explicitly authorized integration design; no bypass. |
| R05 | Shizuku/ADB permissions vary and do not equal authorization | High | Maintainer documents backend permission limits | Do not make it a required product dependency or claim it solves compliance. |
| R06 | Interrupted transaction leaves partial/corrupt target | High | P0.1-A sửa rollback để copy backup qua temp + verify; T21 xác nhận recovery retry giữ được backup. Process kill/power-loss thật, fsync/directory sync và bảo đảm atomic khi fallback vẫn chưa kiểm chứng. | Thêm durability protocol, actual process-kill/power-loss tests và review độc lập trước production. |
| R07 | Malicious ZIP / traversal / bomb | High | Synthetic tests cover major cases; ZIP implementation/provider diversity remains | Streaming limits, signature verification, fuzzing and archive parser review. |
| R08 | SHA-256 digest treated as proof of authenticity | High | V1 manifest has no publisher signature | Add signing/rotation/revocation and secure release pipeline before remote distribution. |
| R09 | Device/OEM/version fragmentation and storage revoke behavior | High | Chỉ một Pixel 8 API34 emulator; P0.1 benchmark 10/50/100 MiB chạy ở emulator, chưa có điện thoại vật lý/OEM | Build device lab matrix including Samsung/Xiaomi/OPPO/Vivo and Android 13–16; run real-device tests. |
| R10 | Ad SDK policy, unwanted ads, app not accepted by network | Medium-High | No SDK integrated; policy states eligibility is reviewed | Gate integration on app/game rights and vendor review; no ads in PoC. |
| R11 | Vietnam personal data compliance / cross-border processing | High | PDPL effective 2026-01-01; ads/analytics not integrated | Vietnamese privacy counsel; data map, legal basis, notice, retention, SDK/vendor review, cross-border assessment. |
| R12 | Public R2 URL leaks assets or package links | Medium-High | R2 docs state public buckets visible by URL; signed URLs bearer tokens | Store only authorized assets; private/static delivery choice, short-lived tokens if needed, sign manifests and manage keys server-side. |
| R13 | Competitor metadata is incomplete or secondary | Medium | No APK analysis; sizes/update rates from third-party trackers | Label uncertainty; don't base roadmap on inferred internals; obtain legitimate packages/permission if needed. |
| R14 | Market distribution/developer identity/platform requirements change | Medium | Current policy source checked; jurisdiction-specific details open | Re-check Play and Android developer verification requirements before release. |
| R15 | Synthetic engine result mistaken for game compatibility | High | PoC never sees game format/assets | Keep reports and UI explicit: generic sandbox only; game compatibility status remains NOT RUN. |
| R16 | Tài khoản bị xử lý do mod skin/client hoặc plugin không được ủy quyền | Critical | Nguồn chính thức Garena Việt Nam ghi mod skin/mod giao diện trong hành vi can thiệp game; thông báo 2026 cảnh báo client không chính thức, patch/plugin/công cụ chỉnh sửa không rõ nguồn. P0.1-D BLOCKED. | Không thử với game thật, không phát hành công cụ/assets; chỉ xem xét tiếp nếu có văn bản cho phép riêng từ chủ quyền và legal review. |

## Stop condition

R01/R02 must have documentary resolution before any game integration, asset processing, public package catalog, paid promotion, or store submission. A file permission grant, Shizuku grant, a competitor app listing, or a user review does not resolve these risks.
