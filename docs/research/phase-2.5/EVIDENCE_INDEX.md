# Chỉ mục bằng chứng Phase 2.5

Ngày truy cập toàn bộ nguồn: **04/12/2026**, Asia/Bangkok. Trạng thái xác nhận nội dung nguồn, không tự xác nhận mọi tuyên bố của tác giả. Phiên bản nguồn phần mềm pin theo commit; version game khi chưa biết ghi UNKNOWN. Không lưu game asset, binary, credential hoặc hồ sơ cá nhân người chơi.

## Nguồn và tái lập

- [repositories.json](evidence/repositories.json): 7 repo ưu tiên, commit/release và file thực đọc, blob SHA/permalink.
- [extra-repositories.json](evidence/extra-repositories.json): nguồn OSS bổ sung và lỗi truy cập.
- [public-videos.json](evidence/public-videos.json): 34 video, ngày gốc/cục bộ, tác giả kênh, dấu hiệu credit, hash trang/mô tả; không lưu video hoặc toàn mô tả.
- [public-sources.json](evidence/public-sources.json): URL chính thức, nội dung xác minh, confidence, giới hạn và HTTP capture nếu thành công. W01–W04 collector gặp DNS; đã đọc qua web tool, W01–W03 còn có bản lưu ở đợt baseline. Không tạo hash cho response không tải được.
- [visual-observations.json](evidence/visual-observations.json): quan sát trình phát, timestamp và giới hạn.

Hash trang công khai chỉ nhận diện response của lần thu; không phải chữ ký publisher. Trang/mô tả có thể sửa, nên ngày video không chứng minh credit đã có từ ngày đăng. Đối chiếu lại bằng permalink; không kỳ vọng HTML động giữ cùng hash. Nếu cần snapshot mới video metadata, chạy `python research/asset-lab/collect_public_metadata.py --output docs/research/phase-2.5/evidence/public-videos-new.json`; script chỉ tải trang watch, không media/mod files và không ghi đè bản cũ.

`.gitattributes` giữ nguyên byte hồ sơ evidence khi checkout, tránh LF/CRLF làm sai hash. Log Gradle lưu dạng UTF-8 để đọc được trên GitHub; giữ thông báo và khoảng trắng của log. Kiểm tra whitespace cho log không được diễn giải là kiểm tra nội dung.

<a id="repository-va-code"></a>
## Repository và code

| ID | Nguồn | Version / ngày commit UTC | Nội dung xác minh / confidence | Giới hạn |
|---|---|---|---|---|
| T01 | [Alanshown/AOV_UABE_2022](https://github.com/Alanshown/AOV_UABE_2022) | `912296a69679257fd28a2bd6b831100a527361b5` / 2026-11-28 | VERIFIED; code/license/history đã liệt kê, cao | Chỉ file trong JSON; không chạy, không xác minh asset quyền/runtime |
| T02 | [Alanshown/HOK-BetaStudio](https://github.com/Alanshown/HOK-BetaStudio) | `69d9e5e919be12612069bdde1404766792439c82` / 2026-12-01 | VERIFIED; code/license/history đã liệt kê, cao | Chỉ file trong JSON; không chạy, không xác minh asset quyền/runtime |
| T03 | [fermsoftware/skins-diffusion.exe](https://github.com/fermsoftware/skins-diffusion.exe) | `235c3f585ee847737d64d30c11237dfab7e04b3c` / 2025-05-07 | VERIFIED; code/license/history đã liệt kê, cao | Chỉ file trong JSON; không chạy, không xác minh asset quyền/runtime |
| T04 | [binhmod/AoVSkins](https://github.com/binhmod/AoVSkins) | `1b672f71d26046a800e03a81f782e1f3b237ce0e` / 2026-02-16 | VERIFIED; code/license/history đã liệt kê, cao | Chỉ file trong JSON; không chạy, không xác minh asset quyền/runtime |
| T05 | [dhagm/AOV-Mods](https://github.com/dhagm/AOV-Mods) | `c0d48165ff12e036bd91fe2d997bdf6179b065bf` / 2022-04-01 | VERIFIED; code/license/history đã liệt kê, cao | Chỉ file trong JSON; không chạy, không xác minh asset quyền/runtime |
| T06 | [Thien21112005/aov-scrapecore](https://github.com/Thien21112005/aov-scrapecore) | `7047530cf36c5f152a85ac9650a503d6d39b8cae` / 2026-09-22 | VERIFIED; code/license/history đã liệt kê, cao | Chỉ file trong JSON; không chạy, không xác minh asset quyền/runtime |
| T07 | [MLuc24/lien-quan-data](https://github.com/MLuc24/lien-quan-data) | `60c6b82e86b62924bfb6c901271b162cfacbe051` / 2026-11-30 | VERIFIED; code/license/history đã liệt kê, cao | Chỉ file trong JSON; không chạy, không xác minh asset quyền/runtime |
| T08 | [K0lb3/UnityPy](https://github.com/K0lb3/UnityPy) | `21a3b6e90986db3ffa5e9c3a5f41f0669b9dc75f` / 2026-11-22 | VERIFIED; code/license được đọc, cao | Không chạy parser; không chứng minh biến thể game |
| T09 | [Perfare/AssetStudio](https://github.com/Perfare/AssetStudio) | `d158e864b556b5970709c2a52e47944d53aa98a2` / 2022-06-16 | VERIFIED; code/license được đọc, cao | Không chạy parser; không chứng minh biến thể game |

Với mỗi repo, danh mục file/permalink trong JSON là phạm vi audit thực; không nói đã đọc toàn repo. Chất lượng code là nhận xét tĩnh trong [Toolchain Audit](TOOLCHAIN_AUDIT.md), không có số pass upstream. Mã nguồn và media rights tách riêng.

<a id="nguon-web"></a>
## Nguồn web

| ID | Tên nguồn / URL | Ngày xuất bản / version | Xác minh | Confidence / giới hạn |
|---|---|---|---|---|
| W01 | [Garena: tinh nang DLC 08/07/2026](https://lienquan.garena.vn/chi-tiet-ban-cap-nhat-ngay-hoi-lien-quan-08-07-2026/) | 2026-07-07 | VERIFIED: Tai rieng mo hinh va don dep DLC; khong chung minh file format. | Cao cho noi dung cong bo, khong suy rong runtime; Chi tai lieu cong khai; khong tai file game, khong kiem tra van hanh. Da doc bang web tool neu co; HTTP collector khong thay the bang chung web. |
| W02 | [Garena: Trung tam tai xuong 29/09/2026](https://lienquan.garena.vn/chi-tiet-ban-cap-nhat-vet-nut-thoi-khong-29-09-2026/) | 2026-09-28 | VERIFIED: Tai theo muc do hoa, cache anh CDN; khong suy rong CDN cho moi asset. | Cao cho noi dung cong bo, khong suy rong runtime; Chi tai lieu cong khai; khong tai file game, khong kiem tra van hanh. Da doc bang web tool neu co; HTTP collector khong thay the bang chung web. |
| W03 | [Garena: quy trinh rollout 08/07/2026](https://lienquan.garena.vn/quy-trinh-cap-nhat-phien-ban-ngay-hoi-lien-quan-08-07-2026/) | 2026-07-06 | VERIFIED: Giai doan phat hanh va bat buoc; khong chung minh preload skin cu the. | Cao cho noi dung cong bo, khong suy rong runtime; Chi tai lieu cong khai; khong tai file game, khong kiem tra van hanh. Da doc bang web tool neu co; HTTP collector khong thay the bang chung web. |
| W04 | [Garena: xu phat tu 01/01/2026](https://lienquan.garena.vn/cap-nhat-cac-hanh-vi-bi-xu-phat-va-thoi-han-khoa-tu-1-1-2026/) | 2025-12-31 | VERIFIED: Danh sach co mod skin; muc phat cong bo tu 3 nam toi vinh vien. Khong do tan suat ban. | Cao cho noi dung cong bo, khong suy rong runtime; Chi tai lieu cong khai; khong tai file game, khong kiem tra van hanh. Da doc bang web tool neu co; HTTP collector khong thay the bang chung web. |
| W05 | [Garena: dieu khoan dich vu](https://www.garena.vn/terms) | Chưa công bố / version chưa xác định | VERIFIED: Quyen noi dung va gioi han sao chep sua doi; khong co giay phep rieng cho LunarMod. | Cao cho noi dung cong bo, khong suy rong runtime; Chi tai lieu cong khai; khong tai file game, khong kiem tra van hanh. |
| W06 | [HOK Global EULA](https://www.honorofkings.com/policy/cookies/en/service_en.html) | 2024-11-28 | VERIFIED: Quyen su dung va han che sua doi/datamine; khong phai giay phep tai phan phoi. | Cao cho noi dung cong bo, khong suy rong runtime; Chi tai lieu cong khai; khong tai file game, khong kiem tra van hanh. |
| W07 | [Google Play: Intellectual Property](https://support.google.com/googleplay/android-developer/answer/9888072) | Chưa công bố / version chưa xác định | VERIFIED: Can quyen noi dung; hien dien tren Play khong chung minh quyen game asset. | Cao cho noi dung cong bo, khong suy rong runtime; Chi tai lieu cong khai; khong tai file game, khong kiem tra van hanh. |
| W08 | [Wangzhe Rongyao: thong bao Tet](https://weibo.com/ttarticle/p/show?id=2309405265258322461428) | 11/02 (năm 2026 theo nội dung bài), đã chỉnh sửa | VERIFIED: Tai khoan 5698023579, lich Li Xin Wen Xin Jian 15/02; nam 2026 theo noi dung bai. Thong bao khong phai do runtime. | Cao cho noi dung cong bo, khong suy rong runtime; Chi tai lieu cong khai; khong tai file game, khong kiem tra van hanh. |
| W09 | [NoxAOV: trang chu](https://noxaov.vn/) | Chưa công bố / version chưa xác định | VERIFIED: Cong bo bo app va cong dong; khong chung minh nguon byte hay cong cu tao pack. | Cao cho noi dung cong bo, khong suy rong runtime; Chi tai lieu cong khai; khong tai file game, khong kiem tra van hanh. |
| W10 | [DN Turbo: Google Play](https://play.google.com/store/apps/details?id=com.modaov.turbogamebooster) | Chưa công bố / version chưa xác định | VERIFIED: Listing co quang cao, ngay update hien thi 25/09/2026; khong xac minh ma nguon. | Cao cho noi dung cong bo, khong suy rong runtime; Chi tai lieu cong khai; khong tai file game, khong kiem tra van hanh. |
| W11 | [Nox LQ: Google Play](https://play.google.com/store/apps/details?id=com.nox.aov.std) | Chưa công bố / version chưa xác định | VERIFIED: Listing Nindle Studio co quang cao, update 10/10/2026; khong gop moi variant. | Cao cho noi dung cong bo, khong suy rong runtime; Chi tai lieu cong khai; khong tai file game, khong kiem tra van hanh. |
| W12 | [Unity 6.0: AssetBundle dependencies](https://docs.unity3d.com/6000.0/Documentation/Manual/AssetBundles-Dependencies.html) | Unity 6.0 / 6000.0 | VERIFIED: Tai lieu engine tong quat, khong phai format game. | Cao cho noi dung cong bo, khong suy rong runtime; Chi tai lieu cong khai; khong tai file game, khong kiem tra van hanh. |
| W13 | [Unity 6.0: AssetBundle compression](https://docs.unity3d.com/6000.0/Documentation/Manual/AssetBundles-Cache.html) | Unity 6.0 / 6000.0 | VERIFIED: Tai lieu engine tong quat, khong ap mac dinh cho AOV/HOK. | Cao cho noi dung cong bo, khong suy rong runtime; Chi tai lieu cong khai; khong tai file game, khong kiem tra van hanh. |
| W14 | [PyPI: skins-diffusion JSON](https://pypi.org/pypi/skins-diffusion/json) | 0.1.0a3, upload 01/11/2026 | VERIFIED: 0.1.0a3, custom LicenseRef-SKDSL-1.0; chua cai, chua doc binary. | Cao cho noi dung cong bo, khong suy rong runtime; Chi tai lieu cong khai; khong tai file game, khong kiem tra van hanh. |
| W15 | [HOK Studio: giao dien cong khai](https://camp.honorofkings.com/studio) | Chưa công bố / version chưa xác định | UNKNOWN: Trang JavaScript chua xac nhan quyen export hoac redistribution. | Chua du bang chung; Chi tai lieu cong khai; khong tai file game, khong kiem tra van hanh. |
| W16 | [Garena Liên Quân Mobile: Creator Esports](https://www.youtube.com/watch?v=k6J_BDOM8OY) | 2025-04-19 | VERIFIED: Kenh chinh thuc quang ba chuong trinh creator; khong cap quyen raw asset distribution cho LunarMod | Cao cho chuong trinh duoc quang ba; Chi mo ta chuong trinh, khong co hop dong hoac asset pack duoc cap phep |

<a id="video-cong-khai"></a>
## Video công khai

Mỗi ID bên dưới tương ứng bản ghi đầy đủ trong JSON. VERIFIED là video/metadata/credit công bố ở ngày truy cập; không phải chứng minh tài sản byte gốc, toàn bộ hỗ trợ hoặc quyền. Build game: UNKNOWN. Confidence cao cho metadata được đọc, thấp/chưa xác định cho nguồn cung thực.

| Evidence ID | Nguồn | Ngày xuất bản Asia/Bangkok | Nội dung xác minh / giới hạn |
|---|---|---|---|
| V-rr9UYym_nXo | [Mod Skin Edras Vấn Tâm Kiếm Bản VIP](https://www.youtube.com/watch?v=rr9UYym_nXo) — DN Turbo | 2026-11-15 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-uM7j9Gj_brs | [Mod Skin Evita - Khí Linh • Lạc Tinh Trản](https://www.youtube.com/watch?v=uM7j9Gj_brs) — DN Turbo | 2026-10-19 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-QbMZYHoATxE | [Mod Skin Airi Ichigo Kurosaki](https://www.youtube.com/watch?v=QbMZYHoATxE) — DN Turbo | 2026-10-16 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-qBPX4WG-8b8 | [Art li tâm Edras Vấn Tâm Kiếm](https://www.youtube.com/watch?v=qBPX4WG-8b8) — DN Turbo | 2026-10-15 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-BJj2_acLfjc | [Mod Skin Veera Thanh Khâu Cửu Vỹ](https://www.youtube.com/watch?v=BJj2_acLfjc) — DN Turbo | 2026-10-15 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-1uNLLwj-ZlY | [Mod Skin Max - Natra Ma Đồng Náo Hải](https://www.youtube.com/watch?v=1uNLLwj-ZlY) — DN Turbo | 2026-10-13 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-RsmRHRtVKO0 | [Mod Skin Azzen'Ka Elsa](https://www.youtube.com/watch?v=RsmRHRtVKO0) — DN Turbo | 2026-10-12 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-n283DBnDGvo | [Mod Skin Paine Sesshoumaru](https://www.youtube.com/watch?v=n283DBnDGvo) — DN Turbo | 2026-10-11 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-A8wI25S4a6E | [Mod Skin Elsu - Ám Dạ Tuần Vệ](https://www.youtube.com/watch?v=A8wI25S4a6E) — DN Turbo | 2026-10-10 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-goU3hbERKjY | [Mod Skin Biron Inuyasha](https://www.youtube.com/watch?v=goU3hbERKjY) — DN Turbo | 2026-10-07 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-8-UoJMJmrF4 | [Mod Skin Amily Khải - Thần Tội](https://www.youtube.com/watch?v=8-UoJMJmrF4) — DN Turbo | 2026-10-04 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-J4gC9Wl8JHk | [Mod Skin Ngộ Không - Vô Tướng](https://www.youtube.com/watch?v=J4gC9Wl8JHk) — DN Turbo | 2026-10-03 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-Mlq6D6LXIt4 | [Mod Skin Edras Vấn Tâm Kiếm](https://www.youtube.com/watch?v=Mlq6D6LXIt4) — DN Turbo | 2026-10-02 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-XZ_KzDCzHAk | [Mod Skin Violet - Vân Đan Loạc Viên](https://www.youtube.com/watch?v=XZ_KzDCzHAk) — DN Turbo | 2026-09-30 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-Y0WhvubGL1U | [Mod Skin Tamyn Kỷ Nguyên Hổ Phách](https://www.youtube.com/watch?v=Y0WhvubGL1U) — DN Turbo | 2026-09-27 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-J6ibDGgF2ck | [Ver 2 -  Mod Skin Ngộ Không - Vô Tướng](https://www.youtube.com/watch?v=J6ibDGgF2ck) — DN Turbo | 2026-09-26 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-99VhUJWN0sk | [Ver 3.0 - Mod Skin Edras Vấn Tâm Kiếm](https://www.youtube.com/watch?v=99VhUJWN0sk) — DN Turbo | 2026-09-24 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-zeGD_sE3vHk | [Mod Skin Ngộ Không - Vô Tướng](https://www.youtube.com/watch?v=zeGD_sE3vHk) — DN Turbo | 2026-09-23 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-YbFeFDASPSc | [Mod Skin Edras Sơn Hải - Sí Sương Trảm](https://www.youtube.com/watch?v=YbFeFDASPSc) — DN Turbo | 2026-09-22 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-5x6LNdVyrKs | [Mod Skin Amily Đông Hải Long Vương - Ngao Quảng](https://www.youtube.com/watch?v=5x6LNdVyrKs) — DN Turbo | 2026-09-21 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-d5W4o0n2TyQ | [Mod Skin Murad - Thi Hành Kiếm](https://www.youtube.com/watch?v=d5W4o0n2TyQ) — DN Turbo | 2026-09-20 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-DboUaEykOgw | [Ver 2.0 - Mod Skin Edras Vấn Tâm Kiếm](https://www.youtube.com/watch?v=DboUaEykOgw) — DN Turbo | 2026-09-19 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-IGH12Yzq1Qw | [Mod Skin Lauriel - Mucha Phức Mộng Phồn Hoa ](https://www.youtube.com/watch?v=IGH12Yzq1Qw) — DN Turbo | 2026-09-18 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-a0tBC3FnKJU | [Mod Skin Tamyn Thần Ký - Trục Tinh Dã Ver 2](https://www.youtube.com/watch?v=a0tBC3FnKJU) — DN Turbo | 2026-09-17 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-WIw2z9w8vXs | [Mod Skin Eland’orr Ly Hận Yên](https://www.youtube.com/watch?v=WIw2z9w8vXs) — DN Turbo | 2026-09-15 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-2odOnB7szjw | [Mod Skin Tamyn Thần Ký - Trục Tinh Dã](https://www.youtube.com/watch?v=2odOnB7szjw) — DN Turbo | 2026-09-15 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-zC0XazQjgpE | [Mod Skin Billow Vô Song - Vụ Ảnh Lang Hồn](https://www.youtube.com/watch?v=zC0XazQjgpE) — DN Turbo | 2026-09-14 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-bDwfr5vYs1w | [Mod Skin Edras Vấn Tâm Kiếm](https://www.youtube.com/watch?v=bDwfr5vYs1w) — DN Turbo | 2026-09-12 | VERIFIED metadata; Có dòng credit liên quan Sinon trong mô tả được trích; nguồn byte UNKNOWN |
| V-tUOTEclXAHQ | [VER 2 - Mod Skin Billow Trục Hoa Quy Hải](https://www.youtube.com/watch?v=tUOTEclXAHQ) — DN Turbo | 2026-09-10 | VERIFIED metadata; Có dòng credit liên quan Sinon trong mô tả được trích; nguồn byte UNKNOWN |
| V-bf_-AjGsQwM | [►[NEW] Hướng Dẫn Cài Đặt Và Xóa Các File Mod Liên Quân Mobile Trên Hệ Máy Android Trên Kênh Nhật Lê](https://www.youtube.com/watch?v=bf_-AjGsQwM) — Nhật Lê | 2025-02-07 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-rOj6ol9bfuY | [Mod Pack 32 Skin Liên Quân Mới Nhất Sau Cập Nhật 14/08 Mùa S3 (2025) Ver12 / Sơn Mod](https://www.youtube.com/watch?v=rOj6ol9bfuY) — Sơn Mod AOV | 2025-08-14 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-zEvR1BOSTjY | [HOK : NEW SKIN LIXIN SWORD OF Of INQUIRY - HONOR OF KINGS](https://www.youtube.com/watch?v=zEvR1BOSTjY) — Ugi Hok | 2026-02-11 | VERIFIED metadata; Chưa ghi nhận credit Sinon trong phép trích; không suy không có quan hệ; nguồn byte UNKNOWN |
| V-IFd-U_uuuKM | [Liên Quân Trải Nghiệm Skin Edras Vấn Tâm Kiếm SSS Rồng bay phụng múa quá đẹp](https://www.youtube.com/watch?v=IFd-U_uuuKM) — Max MOBA Game | 2026-09-14 | VERIFIED metadata; Có dòng credit liên quan Sinon trong mô tả được trích; nguồn byte UNKNOWN |
| V-opu6qzsE4D4 | [Mod Skin Edras Vấn Tâm Kiếm có Hạ Trụ, Li Tâm MXH, Nút Bấm, Bậc Skin by sinon](https://www.youtube.com/watch?v=opu6qzsE4D4) — AnkLaVua (Wuix) | 2026-10-20 | VERIFIED metadata; Có dòng credit liên quan Sinon trong mô tả được trích; nguồn byte UNKNOWN |

## Nguồn người dùng và thực nghiệm

| ID | Nguồn / vị trí | Ngày / version | Nội dung và mức | Giới hạn |
|---|---|---|---|---|
| U01 | Brief Phase 2.5 do người dùng cung cấp trong chat | 04/12/2026; game build UNKNOWN; URL ngoài không có | VERIFIED người dùng báo trực tiếp đã dùng Edras trước mở bán VN | Chưa kiểm tra độc lập ngày bán hoặc bản file; không lưu đường dẫn attachment cá nhân |
| P01 | [Số đo package](evidence/synthetic-package-analysis.json) | 04/12/2026; lmpkg schema 1 | VERIFIED đo trên fixture tự tạo | Không đại diện skin game |
| P02 | [Python tests](evidence/python-tests.json), [log](evidence/python-tests.log) | Python 3.13.3; 04/12/2026 | PASS 10 tests, 0 failures/errors/skipped | Chỉ profile lab |
| P03 | [Engine check](evidence/engine-check.json), [log](evidence/engine-check.log) | JDK 21, Kotlin 2.2.21, Gson 2.13.2 | PASS target rejection/apply/hash/restore | JVM sandbox, không Android/game |
| P04 | [Lần engine đầu](evidence/engine-check-initial.log) | 04/12/2026 | FAIL assertion restore của harness; sau đó sửa state kỳ vọng | Không thay engine/production |
| P05 | [Kiểm tra hồ sơ](evidence/research-checks.json) | 04/12/2026 | Xem kết quả thực chạy file, link và scope | Không chứng minh mọi claim hoặc game compatibility |

## Blocker và kết quả tìm kiếm không được nâng thành bằng chứng

- Link repo sản phẩm PyPI trả 404: [fermsoftware/skins-diffusion](https://github.com/fermsoftware/skins-diffusion). BLOCKED audit producer; không kết luận repo không bao giờ tồn tại.
- Global/VN release Edras: tìm theo tên VN/Anh/Trung và site publisher chưa có nguồn trực tiếp đủ; UNKNOWN, không kết luận chưa bao giờ phát hành.
- [HOK Studio](https://camp.honorofkings.com/studio) trả giao diện JavaScript mỏng: UNKNOWN khả năng/quyền xuất raw.
- Các mirror video chỉ dùng tìm URL gốc; credit kết luận từ metadata/UI YouTube trực tiếp. Lỗi web-tool YouTube ban đầu đã khắc phục bằng trang watch công khai; không còn coi đó là blocker credit.
- A/B/C samples, game compatibility và rights dossier: BLOCKED hoặc NOT RUN theo báo cáo; không thay bằng fixture tự tạo.

## Tái lập PoC và kiểm tra hồ sơ

Xem [Asset Lab](../../../research/asset-lab/README.md). Sau khi tạo fixture và chạy harness: `python research/asset-lab/verify_research.py`. Hồ sơ kiểm tra ghi hash các evidence file; kiểm tra này không tự chấm tính đúng mọi suy luận.
