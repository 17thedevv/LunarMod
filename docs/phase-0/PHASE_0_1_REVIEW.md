# Phase 0.1 — Core Feasibility Closure

**Review date:** 2026-12-03 (Asia/Bangkok)
**Overall result:** CONDITIONAL GO remains for generic sandbox research only. The technical closure is complete on the available emulator; device coverage is partial and the game integration/rights prerequisite is blocked. **Phase 1 and commercial work have not started.**

## Scope boundary

All Android work used synthetic ZIP packages and a target created under LunarMod's own app-private `filesDir` on a Pixel 8 API 34 emulator. No Liên Quân client, game file, game account, proprietary asset, publisher contact, Cloudflare R2, Firebase, or ad service was used. This report does not claim game compatibility or authorization.

## Closure matrix

| Task | Status | Evidence and result |
|---|---|---|
| P0.1-A — preserve backups through rollback | **PASS** | Rollback now copies a saved file to a sibling temporary file, replaces the destination, verifies SHA-256, and retains the original backup. T21 injects failure after the first restored resource; a new engine instance retries recovery and restores both originals while the backup remains available. |
| P0.1-B — run shared engine on Android sandbox | **PASS (API 34)** | Android app compiles the same `AssetEngine.kt` source used by JVM tests. Instrumentation applies/verifies/restores a synthetic package and recovers an interrupted operation in app-private storage. PoC `minSdk` is now 26 due to `java.nio.file`; API 23–25 compatibility is unverified. |
| P0.1-C — benchmark 10/50/100 MB synthetic packages | **PARTIAL** | All three cases completed on the available Pixel 8 API 34 emulator. No physical handset was available, so phone/OEM performance remains NOT RUN. See [`android-asset-engine-benchmark.csv`](../../evidence/benchmarks/android-asset-engine-benchmark.csv), [`android-asset-engine-benchmark.log`](../../evidence/logs/android-asset-engine-benchmark.log), and [`RELIABILITY_REPORT.md`](RELIABILITY_REPORT.md). |
| P0.1-D — verify content source and permitted integration path | **BLOCKED** | No written LunarMod permission or authorized integration path is present. Garena Vietnam's official rules explicitly list mod skin/mod interface under third-party software intervention and its 2026 client notice restricts use to official or explicitly authorized channels. No game-target experiment is appropriate without written authorization. |
| P0.1-E — re-audit evidence | **PASS** | Latest JVM XML: 24 passed (21 engine + 2 fixture + 1 benchmark), zero failures. Latest Android XML: 3 passed (storage smoke + shared-engine recovery + large-package benchmark), zero failures. Prior report counts were updated to match these artifacts. |

## Android emulator measurements

One apply/restore run per size on `Pixel_8_API_34(AVD)`, Android 14. Package resources were pseudo-random synthetic bytes; the 100 MiB package uses two 50 MiB entries because of the engine's 64 MiB per-resource cap. Process PSS was sampled every 20 ms; extra storage is estimated from `StatFs` minimum free space. These measurements are emulator-only and sampled, so short memory peaks may be missed.

| Expanded | ZIP size | Apply | Restore | Sampled PSS peak | PSS delta | Extra storage peak | Backup retained |
|---:|---:|---:|---:|---:|---:|---:|---:|
| 10 MiB | 10,489,638 B | 293 ms | 164 ms | 33,823 KB | 4,090 KB | 21,004,288 B | 10,486,294 B |
| 50 MiB | 52,445,472 B | 1,060 ms | 2,698 ms | 34,902 KB | 523 KB | 104,894,464 B | 52,429,334 B |
| 100 MiB | 104,890,466 B | 4,082 ms | 262 ms | 32,691 KB | 1,152 KB | 209,764,352 B | 104,858,281 B |

The timings are single samples, sensitive to emulator I/O, cache and host load. They are not performance targets or phone estimates.

## Authorization and integration finding

Garena's [published penalty rules](https://lienquan.garena.vn/cac-hanh-vi-bi-xu-phat-va-thoi-han-khoa/) name third-party software intervening in the game, including “mod skin” and “mod giao diện,” and state penalties of three years, ten years, or permanent account suspension. The [18 August 2026 notice about unofficial clients](https://lienquan.garena.vn/thong-bao-ve-viec-xu-ly-client-khong-chinh-thuc-tai-viet-nam/) directs users to official or explicitly authorized download/install/update channels and warns against unknown patches, plugins, tools, and editing programs. It says unauthorized client modification/plugin use/interference may lead to login restrictions, suspension, or account bans.

This evidence does not decide every hypothetical use or replace legal advice. It does mean this repository has no demonstrated permitted integration route and should not proceed against the game or distribute its assets. No request was sent to Garena on the user's behalf.

## Remaining findings and limits

- **R03 remains NOT RUN:** Android recovery was tested with a new engine instance inside one instrumentation process; the OS did not kill/relaunch the process mid-transaction.
- **R04 deferred:** packages have SHA-256 integrity checking but no publisher signature or signing-key lifecycle. This was intentionally left outside the sandbox milestone and must precede any authorized internet distribution.
- **R06 remains open:** retained backups repair the identified retry-loss defect, but journal fsync/directory sync, real power-loss durability, and guaranteed atomicity when `ATOMIC_MOVE` is unavailable have not been proven.
- No physical device/OEM matrix, API 23–25, Android API 29/30/33/36, real full-disk condition, OS permission revocation, or reboot recovery was tested.
- Independent competitor research remains **PARTIAL** where listings, APK internals, or current technical behavior could not be verified; unavailable evidence is marked unverified.

## Decision

Keep the project at **CONDITIONAL GO** for generic sandbox research. P0.1-A, P0.1-B, and P0.1-E are closed; P0.1-C has emulator-only evidence; P0.1-D remains a blocker. Do not start commercial Phase 1, use game assets/client files, or claim compatibility until there is written publisher authorization, documented asset rights, and a publisher-approved integration path.
