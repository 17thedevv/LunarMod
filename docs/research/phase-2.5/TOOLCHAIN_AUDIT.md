# R03 — Kiểm toán toolchain

Truy cập 04/12/2026. Đọc tĩnh các file thật, tree, 3 commit và tối đa 3 release gần nhất; không clone toàn bộ repo chứa game assets, không cài dependency, không chạy binary hay mã tác giả. **VERIFIED** dưới đây áp dụng cho code/license được đọc; kết quả trên tài nguyên game **NOT RUN**. Pin đầy đủ và file đã đọc: [repositories.json](evidence/repositories.json), [extra-repositories.json](evidence/extra-repositories.json).

## T01 — Alanshown/AOV_UABE_2022

- Ref `912296a69679257fd28a2bd6b831100a527361b5`, commit 28/11/2026; release gần nhất quan sát `latest2.5` ngày 27/11/2026. Source HEAD mới hơn release, không đồng nhất binary với source.
- VERIFIED: Python/Tkinter, fork UnityPy; `AssetOperations.py` có thao tác raw, texture và mesh. [Code thao tác](https://github.com/Alanshown/AOV_UABE_2022/blob/912296a69679257fd28a2bd6b831100a527361b5/AssetbundleUtils/AssetOperations.py).
- VERIFIED: `ReferenceGraph.py` dùng khóa file index/path ID và duyệt PPtr, lưu forward/reverse/unresolved. Không dựa thuần tên file. [Code graph](https://github.com/Alanshown/AOV_UABE_2022/blob/912296a69679257fd28a2bd6b831100a527361b5/AssetbundleUtils/ReferenceGraph.py#L23).
- VERIFIED: batch publish có rollback lỗi được báo, comment giới hạn không chịu được dừng tiến trình đột ngột. Không thay thế cơ chế journal bền vững của LunarMod. [Transaction](https://github.com/Alanshown/AOV_UABE_2022/blob/912296a69679257fd28a2bd6b831100a527361b5/AssetbundleUtils/BundleSaveTransaction.py#L40).
- Dependency: Pillow 10.4.0, lz4 4.3.2, texture2ddecoder 1.0.4, NumPy 2.2.5, ufbx 0.0.5, cùng nhiều package; một số dùng khoảng mở. Có dependency crypto; đợt này không khảo sát hay dùng quy trình vượt bảo vệ. Input/output ở code đã đọc: object raw, ảnh, mesh OBJ và thao tác bundle; hỗ trợ mọi animation/VFX chỉ từ file tên hoặc README chưa đủ xác nhận.
- License root MIT, ghi nguồn UnityPy. **SUPPORTED:** ứng viên tham khảo graph/import-export trên nội dung được quyền; chưa phê duyệt mang nguyên bộ vào LunarMod. Batch có code/test files; CLI ổn định không xác minh, nhiều hàm gắn GUI/state. Quality review giới hạn ở module đã đọc, không gọi là audit bảo mật hoàn chỉnh.

## T02 — Alanshown/HOK-BetaStudio

- Ref `69d9e5e919be12612069bdde1404766792439c82`, commit docs 01/12/2026; code commit trước đó 09/10/2026. Release `1.4` ngày 09/10/2026. Không suy tần suất coding từ commit docs.
- VERIFIED: frontend JS và backend C# `net10.0`; `Hok.Worker/Program.cs` nhận command load/list/preview/export/replace/rebuild, có xử lý nhiều asset IDs. Đây là giao thức worker qua stdin/stdout, chưa phải SDK tương thích cam kết. [Worker](https://github.com/Alanshown/HOK-BetaStudio/blob/69d9e5e919be12612069bdde1404766792439c82/backend/Hok.Worker/Program.cs#L45).
- VERIFIED: scanner phân biệt QTS VFS, UnityFS và serialized file; `QtsResourceMetadata.cs` xác định vai trò mapping theo manifest, giữ trường chưa hiểu. Tên `.db` không đồng nghĩa SQLite. [Identity](https://github.com/Alanshown/HOK-BetaStudio/blob/69d9e5e919be12612069bdde1404766792439c82/backend/Hok.Contracts/Identity.cs#L52), [metadata](https://github.com/Alanshown/HOK-BetaStudio/blob/69d9e5e919be12612069bdde1404766792439c82/backend/Hok.Legacy/QtsResourceMetadata.cs#L9).
- VERIFIED: worker phân loại Texture2D/Mesh/AnimationClip/AudioClip và tài nguyên chưa giải nghĩa. Vendored `AnimationClip.cs` có nhiều nhánh theo version; không đủ chứng minh retarget animation giữa hai game.
- Dependency: MessagePack 2.5.305, Newtonsoft.Json 13.0.3, ZstdSharp.Port 0.7.2, ImageSharp 2.1.13, decoder và native wrappers; asset licenses có FFmpeg GPLv3/vgmstream. Root MIT + vendored Studio-HoK MIT không bao trùm nghĩa vụ mọi thư viện/media helper. Cần SBOM và xem đúng bản native trước tái phân phối.
- VERIFIED quan trọng: writer chỉ thay nội dung raw cùng độ dài, giữ trường digest/metadata chưa biết, thử fit slot; tự tuyên bố game compatibility chưa xác minh. **Không sử dụng writer trong nghiên cứu này.** [Giới hạn](https://github.com/Alanshown/HOK-BetaStudio/blob/69d9e5e919be12612069bdde1404766792439c82/backend/Hok.Rebuild/ExperimentalSlotWriter.cs#L9).
- SUPPORTED: kiến trúc worker cô lập phù hợp tham khảo cho inspector hợp lệ. UNKNOWN: coverage và an toàn input độc hại thực tế. Có nhiều test projects nhưng chưa chạy, không báo số pass của upstream.

## T03 — fermsoftware/skins-diffusion.exe

- Ref `235c3f585ee847737d64d30c11237dfab7e04b3c`, commit 07/05/2025; archived; release `v1.0.1-legacy` có EXE.
- VERIFIED: README công bố mã nguồn đóng. LICENSE là EULA cá nhân/phi thương mại, hạn chế phân phối và hoạt động tạo doanh thu. [License](https://github.com/fermsoftware/skins-diffusion.exe/blob/235c3f585ee847737d64d30c11237dfab7e04b3c/LICENSE).
- Chưa có source producer để đọc: ngôn ngữ, architecture, dependency, algorithm và CLI **UNKNOWN/BLOCKED**, không suy EXE là C# hay C++.
- README mô tả resources đầu vào, thư mục task và một số giới hạn theo game version; đây là VERIFIED lời công bố, chưa được runtime kiểm tra. Tree có task/resource data; **không tải payload**. Một commit công bố loại bỏ vài resource không hỗ trợ, không chứng minh format hiện hành.
- Tái sử dụng thương mại trong LunarMod: **BLOCKED theo hồ sơ hiện tại**. Không chạy EXE.

## W14 — PyPI skins-diffusion

- Metadata trực tiếp: `0.1.0a3`, upload mới nhất 01/11/2026; Python ≥3.9, `LicenseRef-SKDSL-1.0`, 15 wheel được liệt kê ở phiên bản này, không có sdist trong danh sách phiên bản mới nhất. `requires_dist` rỗng không chứng minh binary không có dependency native.
- Mô tả publisher nói Python C extension/shared library/standalone; **VERIFIED là tuyên bố**, không xác minh ABI, batching hay API hoạt động. Custom license chưa đọc đủ terms. Link repository `fermsoftware/skins-diffusion` trả 404 qua connector; chưa xác định private, xóa hay chuyển.
- Không gộp license sản phẩm PyPI 2026 với EULA repo EXE 2025. Mã nguồn/giấy phép đầy đủ chưa có: **BLOCKED cho tái sử dụng**, chưa cài wheel.

## T04 — binhmod/AoVSkins

- Ref `1b672f71d26046a800e03a81f782e1f3b237ce0e`, commit/release 16/02/2026, version 1.0. Java Android, minSdk 26, source Java 17; Shizuku API/provider 12.2.0 trong Gradle.
- VERIFIED từ [`MainActivity.java`](https://github.com/binhmod/AoVSkins/blob/1b672f71d26046a800e03a81f782e1f3b237ce0e/app/src/main/java/me/binhmod/aovskins/MainActivity.java#L89): chọn ZIP, cache file, xử lý nhiều URI và gọi script. App consumer/cài gói; không có căn cứ app tự tạo model/VFX.
- License root Apache-2.0. SUPPORTED có thể học mô hình UX import, nhưng cơ chế thao tác game nằm ngoài phạm vi LunarMod. Chưa kiểm toán toàn bộ script/native; không tái sử dụng code hoặc thực thi. Tính an toàn, recovery và giới hạn archive chưa kiểm chứng từ các file đã đọc.

## T05 — dhagm/AOV-Mods

- Ref `c0d48165ff12e036bd91fe2d997bdf6179b065bf`, commit 01/04/2022, không có release trong API trả về.
- VERIFIED từ `index.html`, `skinlist.html`, `skinlist.js`: HTML/JavaScript catalog, jQuery 3.5.1 được tham chiếu; dùng request HEAD kiểm tra file và link tải tương đối. **Không phải** mã nguồn producer pack. [JS](https://github.com/dhagm/AOV-Mods/blob/c0d48165ff12e036bd91fe2d997bdf6179b065bf/skinlist.js), [trang danh sách](https://github.com/dhagm/AOV-Mods/blob/c0d48165ff12e036bd91fe2d997bdf6179b065bf/skinlist.html).
- Không LICENSE trong tree đã duyệt: không có căn cứ cấp phép tái dùng. Mã giao diện và asset rights đều chưa được giải quyết. Không phân tích archive trong `modfiles`; ZIP đặt tên trong HTML không chứng minh nội dung file. Tái dùng **BLOCKED**.

## T06 — Thien21112005/aov-scrapecore

- Ref `7047530cf36c5f152a85ac9650a503d6d39b8cae`, commit 22/09/2026, không release trong API trả về. Python, requests/BeautifulSoup, CLI argparse/rich và GUI customtkinter; requirements dùng lower bound, chưa khóa môi trường.
- VERIFIED từ [`scraper_service.py`](https://github.com/Thien21112005/aov-scrapecore/blob/7047530cf36c5f152a85ac9650a503d6d39b8cae/scrapecore/services/scraper_service.py): đọc HTML trang Garena, parse tướng/skin/artwork/skill; ID lấy từ slug/DOM anchor. **Không chứng minh đọc game bundle hoặc cung cấp mesh/animation**.
- CLI có options export và nhiều worker; batch là khả năng code công bố, chưa benchmark. MIT cho phần mềm; không cấp lại quyền ảnh Garena. Selector và fallback có thể che thiếu dữ liệu; cần schema completeness, test DOM snapshot được phép, throttle và quyền thu thập trước chạy. Ứng viên ingestion metadata hợp lệ, chưa dùng scraper trên toàn website.

## T07 — MLuc24/lien-quan-data

- Ref `60c6b82e86b62924bfb6c901271b162cfacbe051`, commit refresh 30/11/2026; 3 commit gần nhất cách một tuần. Workflow có lịch thứ Hai, không đảm bảo lần chạy thành công. Node ≥18, scripts `.mjs`, package không liệt kê dependency npm.
- VERIFIED từ [`crawl-garena-heroes.mjs`](https://github.com/MLuc24/lien-quan-data/blob/60c6b82e86b62924bfb6c901271b162cfacbe051/scripts/crawl-garena-heroes.mjs): parse HTML/skin index/splash URL, guard số tướng tối thiểu và giữ slug để tránh trùng tên. Thông tin catalog website khác ID serialized object.
- [`LICENSE`](https://github.com/MLuc24/lien-quan-data/blob/60c6b82e86b62924bfb6c901271b162cfacbe051/LICENSE) phân biệt MIT chỉ cho script; game data thuộc chủ quyền liên quan, wiki text theo CC BY-SA 3.0 theo khai báo repo. Không coi toàn dataset là MIT. Không tải dataset/artwork, không chạy crawler. Có thể tham khảo ingestion/diff với nguồn được cấp quyền.

## Đầu mối bổ sung

T08 **UnityPy**, commit `21a3b6e90986db3ffa5e9c3a5f41f0669b9dc75f` ngày 22/11/2026: đọc LICENSE MIT, `UnityPy/environment.py` và `pyproject.toml`. Có API load file/folder/ZIP và save; Python library là ứng viên inspector generic cho bundle do dự án tự tạo/có quyền. Không mặc định đọc được bundle AOV/HOK có biến thể. Chưa cài/chạy. [Environment](https://github.com/K0lb3/UnityPy/blob/21a3b6e90986db3ffa5e9c3a5f41f0669b9dc75f/UnityPy/environment.py).

T09 **Perfare/AssetStudio**, commit `d158e864b556b5970709c2a52e47944d53aa98a2` ngày 16/06/2022: root MIT, archived; `AssetsManager.cs` có LoadFiles. Chỉ là tham khảo reader, không chọn làm dependency mới mặc định. [Code](https://github.com/Perfare/AssetStudio/blob/d158e864b556b5970709c2a52e47944d53aa98a2/AssetStudio/AssetsManager.cs).

Tìm kiếm Việt/Anh/Trung còn dẫn tới KennyYang0726/UABE_AOV, RazTools/Studio và các tài liệu cộng đồng. Đây là đầu mối bổ sung, không thay audit đã pin và không xem README/forum là đặc tả chính thức. Không khảo sát code bypass/private server.

## Kết luận sử dụng

Không công cụ nào được phê duyệt tích hợp ở đợt này. Ưu tiên code tự viết cho provenance/manifest/indexing, tham khảo ý tưởng từ MIT/Apache sau khi tách nghĩa vụ và pin version. Không dùng skins-diffusion theo tên gọi để suy tính tương đương API. Giấy phép công cụ không cấp phép tài nguyên đi qua công cụ. Chưa có bằng chứng công cụ của ai là “bí quyết” của DN Turbo hoặc Sinon.
