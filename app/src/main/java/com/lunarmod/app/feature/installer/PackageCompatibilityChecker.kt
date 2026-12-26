package com.lunarmod.app.feature.installer

import com.lunarmod.app.data.VaultPackEntry
import com.lunarmod.resourcekit.AovEnvelopeKind
import com.lunarmod.resourcekit.AovZstdEnvelope
import com.lunarmod.resourcekit.ModPackageInspector
import com.lunarmod.resourcekit.ModPackagePaths
import com.lunarmod.resourcekit.ModResourceCategory
import com.lunarmod.resourcekit.PackageDependencyClosure
import com.lunarmod.resourcekit.SkinClosureFile
import com.lunarmod.resourcekit.SkinDependencySource
import com.lunarmod.resourcekit.SkinPackageKind
import com.lunarmod.resourcekit.VerifiedModPayload
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipFile

/**
 * Pre-install real-package compatibility validator reusing `:core:resource-kit`.
 *
 * Checks:
 * 1. STRUCTURE    — ZIP safety, encrypted entries, resource directory roots, supported categories, size limits.
 * 2. VERSION      — Resource version validity, consistency inside archive, match with installed game & destination.
 * 3. MANIFEST     — Schema version, targetPackage, and 1-to-1 path parity with ZIP payload members.
 * 4. INTEGRITY    — Archive SHA-256, per-member CRC32 / size / manifest SHA-256, read-only envelope header scan.
 * 5. DEPENDENCIES — Hero metadata & resource companions, missing companion files, coverage advisory.
 * 6. CONFLICTS    — Overlapping paths with currently installed packs (with Mix suggestion) & pre-existing target files.
 * 7. RESTORE      — Available backup storage and destination session readiness for verified 1-tap restore.
 *
 * Strictly fail-closed on blocking integrity, safety, structure, manifest, or storage failures.
 * Never decrypts protected archives or `22 4A 67` payloads.
 */
internal object PackageCompatibilityChecker {
    private const val MIN_BACKUP_MARGIN_BYTES = 4L * 1024L * 1024L
    private const val MAX_DESTINATION_EXISTS_PROBES = 250
    private val KNOWN_AOV_PACKAGES = setOf(
        "com.garena.game.kgvn",
        "com.garena.game.kgtw",
        "com.garena.game.kgth",
        "com.garena.game.kgid",
        "com.ngame.allstar.eu",
    )

    fun check(
        archiveFile: File,
        vaultPack: VaultPackEntry,
        targetGameVersion: String? = null,
        activeInstalled: List<InstalledPackRecord> = emptyList(),
        session: PackageFileSession? = null,
        backupRoot: File,
    ): PackageCompatibilityReport {
        val checks = ArrayList<CompatibilityCheckItem>(7)
        val missingDeps = ArrayList<String>()
        val conflicts = ArrayList<ConflictingFileEntry>()
        val preExisting = ArrayList<String>()

        if (!archiveFile.isFile || !archiveFile.canRead()) {
            val missingCheck = CompatibilityCheckItem(
                id = "INTEGRITY",
                title = "Toàn vẹn tệp gói",
                severity = CompatibilitySeverity.BLOCKING,
                summary = "Không tìm thấy tệp ZIP của gói trong Kho trên máy.",
                details = listOf(archiveFile.name),
            )
            return PackageCompatibilityReport(
                packId = vaultPack.id,
                packTitle = vaultPack.title,
                packSha256 = vaultPack.sha256,
                detectedVersion = vaultPack.resourceVersion,
                targetVersion = targetGameVersion,
                entryCount = vaultPack.entryCount,
                totalUncompressedBytes = 0L,
                categoryCounts = emptyMap(),
                detectedHeroIds = vaultPack.heroIds,
                checks = listOf(missingCheck),
                missingDependencies = emptyList(),
                conflictsWithInstalled = emptyList(),
                preExistingDestinationFiles = emptyList(),
                protectedInnerEntryCount = 0,
                backupBytesNeeded = MIN_BACKUP_MARGIN_BYTES,
                availableBackupBytes = usableSpaceFor(backupRoot),
                canInstall = false,
                requiresConflictConfirmation = false,
                canSuggestMix = false,
            )
        }

        val inspected = runCatching {
            ModPackageInspector.inspectZip(archiveFile.toPath(), vaultPack.resourceVersion.ifBlank { "1.64.1" })
        }.getOrElse { err ->
            val errCheck = CompatibilityCheckItem(
                id = "STRUCTURE",
                title = "Cấu trúc thư mục & lưu trữ",
                severity = CompatibilitySeverity.BLOCKING,
                summary = "Tệp ZIP bị hỏng hoặc không đúng định dạng: ${err.message}",
            )
            return PackageCompatibilityReport(
                packId = vaultPack.id,
                packTitle = vaultPack.title,
                packSha256 = vaultPack.sha256,
                detectedVersion = vaultPack.resourceVersion,
                targetVersion = targetGameVersion,
                entryCount = 0,
                totalUncompressedBytes = 0L,
                categoryCounts = emptyMap(),
                detectedHeroIds = vaultPack.heroIds,
                checks = listOf(errCheck),
                missingDependencies = emptyList(),
                conflictsWithInstalled = emptyList(),
                preExistingDestinationFiles = emptyList(),
                protectedInnerEntryCount = 0,
                backupBytesNeeded = MIN_BACKUP_MARGIN_BYTES,
                availableBackupBytes = usableSpaceFor(backupRoot),
                canInstall = false,
                requiresConflictConfirmation = false,
                canSuggestMix = false,
            )
        }

        val manifest = inspected.manifest
        val payloadEntries = inspected.entries.filter { it.category != ModResourceCategory.MANIFEST }
        val hasManifestEntry = inspected.entries.any { it.archivePath.equals("manifest.json", ignoreCase = true) }

        val resourceVersionsInPaths = payloadEntries.mapNotNull { entry ->
            if (!entry.archivePath.startsWith("Resources/")) null
            else entry.archivePath.split('/', limit = 3).getOrNull(1)
        }.distinct().sorted()
        val extraDirsInPaths = payloadEntries.mapNotNull { entry ->
            if (!entry.archivePath.startsWith("Extra/")) null
            else entry.archivePath.split('/', limit = 3).getOrNull(1)
        }.distinct().sorted()

        val detectedVersion = manifest?.resourceVersion?.takeIf { it.isNotBlank() }
            ?: resourceVersionsInPaths.singleOrNull()
            ?: vaultPack.resourceVersion.ifBlank { "1.64.1" }
        val detectedExtra = manifest?.extraDirectory?.takeIf { it.isNotBlank() }
            ?: extraDirsInPaths.singleOrNull()
            ?: "2019.V2"

        // 1. STRUCTURE
        val structureIssues = ArrayList<String>()
        if (inspected.encryptedEntryCount > 0) {
            structureIssues.add("Có ${inspected.encryptedEntryCount} tệp mã hóa trong ZIP (chặn giải nén, không bẻ khóa).")
        }
        structureIssues.addAll(inspected.safetyIssues)
        if (payloadEntries.isEmpty()) {
            structureIssues.add("Gói không có tệp tài nguyên nào để cài đặt.")
        }
        if (inspected.totalUncompressedBytes <= 0L || inspected.totalUncompressedBytes > VerifiedModPayload.MAX_BYTES) {
            structureIssues.add(
                "Tổng dung lượng giải nén (${inspected.totalUncompressedBytes} B) vượt giới hạn an toàn ${VerifiedModPayload.MAX_BYTES / (1024 * 1024)} MiB.",
            )
        }
        val unsupportedCategoryPaths = payloadEntries
            .filter { it.category == ModResourceCategory.OTHER }
            .map { it.archivePath }
        if (unsupportedCategoryPaths.isNotEmpty()) {
            structureIssues.add(
                "Có ${unsupportedCategoryPaths.size} tệp không thuộc cấu trúc tài nguyên hỗ trợ: ${unsupportedCategoryPaths.take(4).joinToString(", ")}",
            )
        }
        val unversionedPaths = payloadEntries
            .filterNot { it.archivePath.startsWith("Resources/$detectedVersion/") || it.archivePath.startsWith("Extra/$detectedExtra/") }
            .map { it.archivePath }
        if (unversionedPaths.isNotEmpty()) {
            structureIssues.add(
                "Có ${unversionedPaths.size} tệp nằm ngoài Resources/$detectedVersion/ hoặc Extra/$detectedExtra/: ${unversionedPaths.take(4).joinToString(", ")}",
            )
        }
        checks.add(
            if (structureIssues.isEmpty()) {
                CompatibilityCheckItem(
                    id = "STRUCTURE",
                    title = "Cấu trúc thư mục & lưu trữ",
                    severity = CompatibilitySeverity.OK,
                    summary = "${payloadEntries.size} tệp hợp lệ dưới Resources/$detectedVersion/" +
                        if (extraDirsInPaths.isNotEmpty()) " và Extra/$detectedExtra/." else ".",
                    details = inspected.categoryCounts
                        .filterKeys { it != ModResourceCategory.MANIFEST }
                        .entries
                        .map { (cat, cnt) -> "${cat.name}: $cnt tệp" },
                )
            } else {
                CompatibilityCheckItem(
                    id = "STRUCTURE",
                    title = "Cấu trúc thư mục & lưu trữ",
                    severity = CompatibilitySeverity.BLOCKING,
                    summary = structureIssues.first(),
                    details = structureIssues,
                )
            },
        )

        // 2. VERSION
        val destinationVersions = session?.detectedResourceVersions().orEmpty()
        val versionDetails = ArrayList<String>()
        val versionCheck = when {
            resourceVersionsInPaths.size > 1 -> CompatibilityCheckItem(
                id = "VERSION",
                title = "Phiên bản tài nguyên",
                severity = CompatibilitySeverity.BLOCKING,
                summary = "Gói chứa lẫn nhiều thư mục phiên bản: ${resourceVersionsInPaths.joinToString(", ")}.",
                details = resourceVersionsInPaths,
            )
            !DestinationPolicy.isVersionDirName(detectedVersion) -> CompatibilityCheckItem(
                id = "VERSION",
                title = "Phiên bản tài nguyên",
                severity = CompatibilitySeverity.BLOCKING,
                summary = "Định dạng phiên bản tài nguyên không hợp lệ: $detectedVersion.",
            )
            else -> {
                var mismatch = false
                if (!targetGameVersion.isNullOrBlank()) {
                    if (versionsMatch(detectedVersion, targetGameVersion)) {
                        versionDetails.add("Khớp phiên bản game trên máy ($targetGameVersion).")
                    } else {
                        mismatch = true
                        versionDetails.add("Phiên bản gói ($detectedVersion) khác phiên bản game trên máy ($targetGameVersion).")
                    }
                }
                if (destinationVersions.isNotEmpty()) {
                    if (destinationVersions.any { versionsMatch(detectedVersion, it) }) {
                        versionDetails.add("Khớp thư mục Resources/${destinationVersions.joinToString(", ")} tại đích cài.")
                    } else {
                        mismatch = true
                        versionDetails.add("Tại đích đang có Resources/${destinationVersions.joinToString(", ")}, khác gói $detectedVersion.")
                    }
                }
                if (manifest != null && manifest.targetPackage.isNotBlank() && manifest.targetPackage !in KNOWN_AOV_PACKAGES) {
                    mismatch = true
                    versionDetails.add("Manifest khai báo gói ứng dụng lạ: ${manifest.targetPackage}.")
                }
                CompatibilityCheckItem(
                    id = "VERSION",
                    title = "Phiên bản tài nguyên",
                    severity = if (mismatch) CompatibilitySeverity.WARNING else CompatibilitySeverity.OK,
                    summary = if (mismatch) {
                        "Lệch phiên bản tài nguyên ($detectedVersion vs ${targetGameVersion ?: destinationVersions.joinToString()})."
                    } else {
                        "Đã kiểm tra định danh phiên bản tài nguyên $detectedVersion."
                    },
                    details = versionDetails,
                )
            }
        }
        checks.add(versionCheck)

        // 3. MANIFEST
        val manifestIssues = ArrayList<String>()
        if (hasManifestEntry) {
            if (manifest == null) {
                manifestIssues.add("Tệp manifest.json bị lỗi cú pháp JSON.")
            } else {
                if (manifest.schemaVersion != 1) {
                    manifestIssues.add("schemaVersion=${manifest.schemaVersion} không được hỗ trợ (chỉ hỗ trợ 1).")
                }
                if (manifest.targetPackage !in KNOWN_AOV_PACKAGES) {
                    manifestIssues.add("targetPackage trong manifest không được hỗ trợ: ${manifest.targetPackage}.")
                }
                if (manifest.resourceVersion.isBlank() || !DestinationPolicy.isVersionDirName(manifest.resourceVersion)) {
                    manifestIssues.add("resourceVersion trong manifest không hợp lệ: \"${manifest.resourceVersion}\".")
                }
                manifest.generation?.let { generation ->
                    runCatching { PackageDependencyClosure.validateManifest(manifest) }
                        .onFailure { manifestIssues.add(it.message ?: "Danh sách phụ thuộc trong manifest không hợp lệ.") }
                    val revision = generation.resourceRevision
                    if (revision != null &&
                        (!DestinationPolicy.isVersionDirName(revision) || revision.substringBeforeLast('.') != manifest.resourceVersion)
                    ) {
                        manifestIssues.add("Bản vá tài nguyên trong manifest không khớp cây Resources.")
                    }
                }
                val specPaths = manifest.entries.map { it.path }
                if (specPaths.size != specPaths.toSet().size) {
                    manifestIssues.add("manifest.json chứa đường dẫn trùng lặp.")
                }
                val zipPaths = payloadEntries.map { it.archivePath }.toSet()
                val missingFromZip = specPaths.filterNot { it in zipPaths }
                val unlistedInManifest = zipPaths.filterNot { it in specPaths.toSet() }
                if (missingFromZip.isNotEmpty()) {
                    manifestIssues.add("Thiếu ${missingFromZip.size} tệp được khai báo trong manifest: ${missingFromZip.take(3).joinToString(", ")}")
                }
                if (unlistedInManifest.isNotEmpty()) {
                    manifestIssues.add("Có ${unlistedInManifest.size} tệp trong ZIP không được khai báo trong manifest: ${unlistedInManifest.take(3).joinToString(", ")}")
                }
                if (resourceVersionsInPaths.isNotEmpty() && manifest.resourceVersion !in resourceVersionsInPaths) {
                    manifestIssues.add("manifest khai báo ${manifest.resourceVersion} nhưng tệp nằm ở ${resourceVersionsInPaths.joinToString(", ")}.")
                }
            }
        }
        checks.add(
            when {
                manifestIssues.isNotEmpty() -> CompatibilityCheckItem(
                    id = "MANIFEST",
                    title = "Manifest gói tài nguyên",
                    severity = CompatibilitySeverity.BLOCKING,
                    summary = manifestIssues.first(),
                    details = manifestIssues,
                )
                manifest != null -> CompatibilityCheckItem(
                    id = "MANIFEST",
                    title = "Manifest gói tài nguyên",
                    severity = CompatibilitySeverity.OK,
                    summary = "manifest.json v${manifest.schemaVersion} hợp lệ · đối khớp đủ ${manifest.entries.size} tệp.",
                    details = listOfNotNull(
                        "Nguồn: ${manifest.provenance}",
                        manifest.skinMappings.takeIf { it.isNotEmpty() }?.let { maps ->
                            "Ánh xạ skin: ${maps.joinToString(", ") { "${it.sourceSkinId}→${it.targetSkinId}" }}"
                        },
                    ),
                )
                else -> CompatibilityCheckItem(
                    id = "MANIFEST",
                    title = "Manifest gói tài nguyên",
                    severity = CompatibilitySeverity.OK,
                    summary = "Gói Resources/ thuần (không kèm manifest.json); xác minh toàn vẹn bằng CRC32 ZIP và SHA-256 Kho.",
                )
            },
        )

        // 4. INTEGRITY (+ read-only inner envelope scan; never decrypts)
        val integrityIssues = ArrayList<String>()
        var protectedInnerCount = 0
        var verifiedMembers = 0
        val actualArchiveSize = archiveFile.length()
        val (actualArchiveSha, _) = UnifiedPackageInstaller.checksumFile(archiveFile)
        if (vaultPack.sizeBytes > 0L && actualArchiveSize != vaultPack.sizeBytes) {
            integrityIssues.add("Dung lượng tệp ZIP thay đổi ($actualArchiveSize B ≠ ${vaultPack.sizeBytes} B trong Kho).")
        }
        if (vaultPack.sha256.isNotBlank() && !actualArchiveSha.equals(vaultPack.sha256, ignoreCase = true)) {
            integrityIssues.add("SHA-256 tệp ZIP trong Kho không khớp (${actualArchiveSha.take(12)}… ≠ ${vaultPack.sha256.take(12)}…).")
        }
        val specByPath = manifest?.entries.orEmpty().associateBy { it.path }
        if (inspected.encryptedEntryCount == 0 && inspected.safetyIssues.isEmpty()) {
            runCatching {
                ZipFile(archiveFile).use { zf ->
                    val buf = ByteArray(32 * 1024)
                    for (entry in payloadEntries) {
                        val member = zf.getEntry(entry.archivePath)
                        if (member == null) {
                            integrityIssues.add("Không tìm thấy thành phần ZIP: ${entry.archivePath}")
                            continue
                        }
                        val crc = CRC32()
                        val md = MessageDigest.getInstance("SHA-256")
                        val head = ByteArray(16)
                        var headFilled = 0
                        var total = 0L
                        zf.getInputStream(member).use { input ->
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                if (headFilled < head.size) {
                                    val take = minOf(n, head.size - headFilled)
                                    System.arraycopy(buf, 0, head, headFilled, take)
                                    headFilled += take
                                }
                                total += n
                                if (total > VerifiedModPayload.MAX_BYTES) {
                                    integrityIssues.add("Thành phần ${entry.archivePath} vượt giới hạn giải nén.")
                                    break
                                }
                                crc.update(buf, 0, n)
                                md.update(buf, 0, n)
                            }
                        }
                        if (total != entry.uncompressedBytes || (member.size >= 0L && total != member.size)) {
                            integrityIssues.add("Sai kích thước giải nén tại ${entry.archivePath}.")
                            continue
                        }
                        if (member.crc >= 0L && crc.value != member.crc) {
                            integrityIssues.add("Sai CRC32 tại ${entry.archivePath}.")
                            continue
                        }
                        val memberSha = md.digest().joinToString("") { "%02x".format(it) }
                        val spec = specByPath[entry.archivePath]
                        if (spec != null) {
                            if (total != spec.sizeBytes || !memberSha.equals(spec.sha256, ignoreCase = true)) {
                                integrityIssues.add("Sai SHA-256 so với manifest tại ${entry.archivePath}.")
                                continue
                            }
                        }
                        if (headFilled >= 3) {
                            val env = AovZstdEnvelope.inspect(head.copyOf(headFilled))
                            if (env.kind == AovEnvelopeKind.PROTECTED_LIKELY) {
                                protectedInnerCount++
                            }
                        }
                        verifiedMembers++
                    }
                }
            }.onFailure { err ->
                integrityIssues.add("Lỗi đọc dữ liệu ZIP khi kiểm tra toàn vẹn: ${err.message}")
            }
        }
        checks.add(
            if (integrityIssues.isEmpty()) {
                val note = buildList {
                    add("SHA-256 gói: ${actualArchiveSha.take(16)}…")
                    add("Đã kiểm tra giải nén & CRC32 cho $verifiedMembers/${payloadEntries.size} tệp.")
                    if (manifest != null) add("Đối chiếu SHA-256 từng tệp với manifest đạt 100%.")
                    if (protectedInnerCount > 0) {
                        add("Phát hiện $protectedInnerCount tệp có tiêu đề 22 4A 67 được bảo vệ (giữ nguyên nguyên trạng, không giải mã).")
                    }
                }
                CompatibilityCheckItem(
                    id = "INTEGRITY",
                    title = "Toàn vẹn dữ liệu (CRC32 / SHA-256)",
                    severity = CompatibilitySeverity.OK,
                    summary = "Đạt 100% · $verifiedMembers tệp khớp CRC32" +
                        if (manifest != null) " & SHA-256." else ".",
                    details = note,
                )
            } else {
                CompatibilityCheckItem(
                    id = "INTEGRITY",
                    title = "Toàn vẹn dữ liệu (CRC32 / SHA-256)",
                    severity = CompatibilitySeverity.BLOCKING,
                    summary = integrityIssues.first(),
                    details = integrityIssues.take(8),
                )
            },
        )

        // 5. DEPENDENCIES & MISSING COMPANION FILES
        val detectedHeroes = LinkedHashSet<Int>().apply {
            manifest?.heroIds?.forEach(::add)
            manifest?.heroId?.let(::add)
            manifest?.skinMappings?.forEach { add(it.heroId) }
            inspected.detectedHeroIds.forEach(::add)
            vaultPack.heroIds.forEach(::add)
        }.sorted()

        val strippedLower = payloadEntries.map {
            ModPackagePaths.stripVersionRootPrefix(it.archivePath).lowercase(Locale.ROOT)
        }
        val hasHeroSkinTable = strippedLower.any { it == "databin/client/actor/heroskin.bytes" }
        val hasAssetBundles = (inspected.categoryCounts[ModResourceCategory.ASSET_BUNDLE] ?: 0) > 0
        val hasSound = ((inspected.categoryCounts[ModResourceCategory.SOUND] ?: 0) +
            (inspected.categoryCounts[ModResourceCategory.SOUND_DLC] ?: 0)) > 0
        val isRestoreLike = vaultPack.restoreForSha256 != null ||
            vaultPack.sourceLabel.contains("Khôi phục", ignoreCase = true) ||
            payloadEntries.size >= 100

        val depNotes = ArrayList<String>()
        val generation = manifest?.generation
        if (generation == null && !isRestoreLike && detectedHeroes.isNotEmpty()) {
            if (!hasHeroSkinTable && manifest?.skinMappings?.isNotEmpty() == true) {
                missingDeps.add("Databin/Client/Actor/heroSkin.bytes")
            }
            for (heroId in detectedHeroes) {
                val expectedAssetRef = "assetrefs/hero/${heroId}_assetref.bytes"
                val hasAssetRef = strippedLower.any { it == expectedAssetRef }
                val hasHeroPrefab = strippedLower.any {
                    it.startsWith("prefab_characters/") && it.contains("_${heroId}_")
                }
                if (!hasAssetRef) {
                    missingDeps.add("AssetRefs/Hero/${heroId}_AssetRef.bytes")
                }
                if (!hasHeroPrefab) {
                    missingDeps.add("Prefab_Characters/Actor_${heroId}_Infos.pkg.bytes")
                }
            }
            if (!hasAssetBundles) {
                depNotes.add("Gói chỉ chứa bảng dữ liệu / metadata (không kèm .assetbundle 3D rời; hiệu ứng 3D phụ thuộc tài nguyên sẵn có của client).")
            }
            if (hasSound) {
                depNotes.add("Có kèm dữ liệu âm thanh (${(inspected.categoryCounts[ModResourceCategory.SOUND] ?: 0) + (inspected.categoryCounts[ModResourceCategory.SOUND_DLC] ?: 0)} tệp).")
            }
        }
        val residentFiles = if (manifestIssues.isEmpty()) {
            generation?.closure.orEmpty().filter { it.source == SkinDependencySource.TARGET_BASELINE }
        } else emptyList()
        val closureCheck = generation?.takeIf { manifestIssues.isEmpty() && integrityIssues.isEmpty() && structureIssues.isEmpty() }
        val residentIssues = if (closureCheck?.closure != null) {
            verifyTargetDependencies(residentFiles, session, backupRoot, detectedVersion, closureCheck.resourceRevision)
        } else emptyMap()
        missingDeps.addAll(residentIssues.keys)
        checks.add(
            when {
                generation != null && (!generation.dependenciesComplete ||
                    generation.kind == SkinPackageKind.INCOMPLETE_PACKAGE || generation.closure.isNullOrEmpty()) ->
                    CompatibilityCheckItem(
                        id = "DEPENDENCIES",
                        title = "Phụ thuộc & tệp đi kèm",
                        severity = CompatibilitySeverity.BLOCKING,
                        summary = "Bản xuất Studio có phụ thuộc chưa xác minh. Xem dependency-evidence.json.",
                    )
                residentIssues.isNotEmpty() -> CompatibilityCheckItem(
                    id = "DEPENDENCIES",
                    title = "Tài nguyên tại đích",
                    severity = CompatibilitySeverity.BLOCKING,
                    summary = "${residentIssues.size} phụ thuộc chưa khớp bản nền đích.",
                    details = residentIssues.entries.map { (path, issue) -> "$path · $issue" },
                )
                generation != null && manifestIssues.isEmpty() && structureIssues.isEmpty() && integrityIssues.isEmpty() ->
                    CompatibilityCheckItem(
                        id = "DEPENDENCIES",
                        title = "Tài nguyên của gói và đích",
                        severity = CompatibilitySeverity.OK,
                        summary = "Đã đối chiếu ${residentFiles.size} tệp tại đích và ${generation.closure.orEmpty().size - residentFiles.size} tệp trong ZIP.",
                    )
                missingDeps.isNotEmpty() -> CompatibilityCheckItem(
                    id = "DEPENDENCIES",
                    title = "Phụ thuộc & tệp đi kèm",
                    severity = CompatibilitySeverity.WARNING,
                    summary = "Thiếu ${missingDeps.size} tệp phụ thuộc thường đi kèm theo tướng.",
                    details = missingDeps.map { "Thiếu: $it" } + depNotes,
                )
                depNotes.isNotEmpty() -> CompatibilityCheckItem(
                    id = "DEPENDENCIES",
                    title = "Phụ thuộc & tệp đi kèm",
                    severity = CompatibilitySeverity.OK,
                    summary = "Đã tìm thấy tệp đi kèm theo quy tắc tên cho ${detectedHeroes.size} tướng.",
                    details = depNotes,
                )
                else -> CompatibilityCheckItem(
                    id = "DEPENDENCIES",
                    title = "Phụ thuộc & tệp đi kèm",
                    severity = CompatibilitySeverity.OK,
                    summary = "Đã kiểm tra nhóm tệp của gói. Xác minh phụ thuộc trên game cần hồ sơ đích.",
                )
            },
        )

        // 6. CONFLICTS (installed packs + pre-existing destination files)
        val scopedInstalled = if (session != null) {
            activeInstalled.filter { it.destinationKey == session.destinationKey }
        } else {
            activeInstalled
        }
        val pathOwnerMap = HashMap<String, InstalledPackRecord>()
        for (rec in scopedInstalled) {
            for (f in rec.files) {
                pathOwnerMap.putIfAbsent(f.relativePath.lowercase(Locale.ROOT), rec)
            }
        }
        val conflictingRecords = LinkedHashSet<InstalledPackRecord>()
        for (entry in payloadEntries) {
            val owner = pathOwnerMap[entry.archivePath.lowercase(Locale.ROOT)]
            if (owner != null) {
                conflictingRecords.add(owner)
                conflicts.add(
                    ConflictingFileEntry(
                        relativePath = entry.archivePath,
                        ownedByTransactionId = owner.transactionId,
                        ownedByPackTitle = owner.packTitle,
                    ),
                )
            }
        }
        val canSuggestMix = conflicts.isNotEmpty() && conflictingRecords.any { rec ->
            val otherHeroes = rec.heroIds.toSet()
            otherHeroes.isNotEmpty() && detectedHeroes.isNotEmpty() && otherHeroes != detectedHeroes.toSet()
        }

        if (session != null && structureIssues.isEmpty()) {
            val probeLimit = if (session.backend == AccessBackend.SAF) MAX_DESTINATION_EXISTS_PROBES else payloadEntries.size
            for (entry in payloadEntries.take(probeLimit)) {
                if (runCatching { session.exists(entry.archivePath) }.getOrDefault(false)) {
                    preExisting.add(entry.archivePath)
                }
            }
        }

        checks.add(
            when {
                conflicts.isNotEmpty() -> CompatibilityCheckItem(
                    id = "CONFLICTS",
                    title = "Xung đột tệp với gói đang cài",
                    severity = CompatibilitySeverity.WARNING,
                    summary = "Trùng ${conflicts.size} tệp với ${conflictingRecords.joinToString(", ") { "\"${it.packTitle}\"" }}.",
                    details = buildList {
                        conflicts.take(6).forEach { c ->
                            add("Trùng ${c.relativePath} (đang thuộc \"${c.ownedByPackTitle}\")")
                        }
                        if (conflicts.size > 6) add("… và ${conflicts.size - 6} tệp trùng khác.")
                        if (canSuggestMix) {
                            add("Gợi ý: Dùng Gói Mix để gộp nhiều tướng dùng chung heroSkin.bytes mà không ghi đè lẫn nhau.")
                        } else {
                            add("Nếu cài đè, LunarMod sẽ sao lưu lớp cũ theo thứ tự LIFO để khôi phục nguyên trạng.")
                        }
                    },
                )
                preExisting.isNotEmpty() -> CompatibilityCheckItem(
                    id = "CONFLICTS",
                    title = "Xung đột tệp tại đích",
                    severity = CompatibilitySeverity.OK,
                    summary = "Không xung đột với gói đang cài · sẽ tự sao lưu ${preExisting.size} tệp gốc có sẵn tại đích.",
                    details = preExisting.take(5).map { "Sao lưu trước khi ghi: $it" },
                )
                else -> CompatibilityCheckItem(
                    id = "CONFLICTS",
                    title = "Xung đột tệp tại đích",
                    severity = CompatibilitySeverity.OK,
                    summary = "Không có tệp xung đột với các gói đang cài.",
                )
            },
        )

        // 7. RESTORE READINESS & BACKUP STORAGE
        val backupBytesNeeded = maxOf(MIN_BACKUP_MARGIN_BYTES, inspected.totalUncompressedBytes * 2L)
        val availableBackupBytes = usableSpaceFor(backupRoot)
        val restoreCheck = when {
            availableBackupBytes in 1 until backupBytesNeeded -> CompatibilityCheckItem(
                id = "RESTORE",
                title = "Sao lưu & khả năng khôi phục",
                severity = CompatibilitySeverity.BLOCKING,
                summary = "Thiếu dung lượng trống nội bộ để tạo bản sao lưu gốc trước khi cài.",
                details = listOf(
                    "Cần tối thiểu ${backupBytesNeeded / (1024 * 1024)} MiB, hiện còn ${availableBackupBytes / (1024 * 1024)} MiB.",
                ),
            )
            session == null -> CompatibilityCheckItem(
                id = "RESTORE",
                title = "Sao lưu & khả năng khôi phục",
                severity = CompatibilitySeverity.WARNING,
                summary = "Chưa kết nối phương thức truy cập đích; cấp quyền SAF hoặc bật Shizuku để cài & sao lưu 1 chạm.",
            )
            else -> CompatibilityCheckItem(
                id = "RESTORE",
                title = "Sao lưu & khả năng khôi phục",
                severity = CompatibilitySeverity.OK,
                summary = "Đã kết nối đích qua ${session.backend.displayName} để đối chiếu tệp và dung lượng sao lưu.",
                details = listOf(
                    "Đích: ${session.destinationLabel}",
                    "Bộ nhớ trống cho bản sao lưu: ${availableBackupBytes / (1024 * 1024)} MiB.",
                ),
            )
        }
        checks.add(restoreCheck)

        val canInstall = checks.none { it.severity == CompatibilitySeverity.BLOCKING }
        return PackageCompatibilityReport(
            packId = vaultPack.id,
            packTitle = vaultPack.title,
            packSha256 = actualArchiveSha,
            detectedVersion = detectedVersion,
            targetVersion = targetGameVersion,
            entryCount = payloadEntries.size,
            totalUncompressedBytes = inspected.totalUncompressedBytes,
            categoryCounts = inspected.categoryCounts,
            detectedHeroIds = detectedHeroes,
            checks = checks,
            missingDependencies = missingDeps,
            conflictsWithInstalled = conflicts,
            preExistingDestinationFiles = preExisting,
            protectedInnerEntryCount = protectedInnerCount,
            backupBytesNeeded = backupBytesNeeded,
            availableBackupBytes = availableBackupBytes,
            canInstall = canInstall,
            requiresConflictConfirmation = canInstall && conflicts.isNotEmpty(),
            canSuggestMix = canSuggestMix,
            archiveTargetPackage = manifest?.targetPackage,
            payloadPaths = payloadEntries.map { it.archivePath },
            archiveResourceRevision = manifest?.generation?.resourceRevision,
            residentDependencies = residentFiles,
        )
    }

    internal fun verifyTargetDependencies(
        files: List<SkinClosureFile>,
        session: PackageFileSession?,
        scratchRoot: File,
        layout: String,
        revision: String?,
    ): Map<String, String> {
        val marker = "Resources/$layout/version.txt"
        val needsMarker = revision != null
        if (files.isEmpty() && !needsMarker) return emptyMap()
        if (session == null) {
            return (files.map { it.path } + listOfNotNull(marker.takeIf { needsMarker })).associateWith { "Chưa có phiên đọc đích." }
        }
        val issues = linkedMapOf<String, String>()
        val scratch = runCatching {
            check(scratchRoot.isDirectory || scratchRoot.mkdirs() || scratchRoot.isDirectory)
            File.createTempFile("dependency-", ".tmp", scratchRoot)
        }.getOrNull() ?: return (files.map { it.path } + listOfNotNull(marker.takeIf { needsMarker }))
            .associateWith { "Không tạo được tệp tạm để đọc và băm." }
        try {
            if (revision != null) {
                val problem = runCatching {
                    session.readToFile(marker, scratch, 128)
                    val fields = scratch.readText(Charsets.US_ASCII).trim().split('|')
                    if (fields.size == 2 && fields[0] == revision && fields[1].all(Char::isDigit) && fields[1].isNotEmpty()) {
                        null
                    } else "Bản vá tài nguyên tại đích khác $revision."
                }.getOrElse { "Không đọc được dấu bản vá $revision tại đích." }
                if (problem != null) issues[marker] = problem
            }
            for (file in files) {
                val problem = runCatching {
                    if (!session.exists(file.path)) {
                        "Thiếu tệp."
                    } else {
                        session.readToFile(file.path, scratch, VerifiedModPayload.MAX_BYTES)
                        if (VerifiedModPayload.sha256(scratch.toPath()) == file.sha256) null else "SHA-256 tại đích khác catalog."
                    }
                }.getOrElse { error -> error.message ?: "Không đọc được tệp." }
                if (problem != null) issues[file.path] = problem
            }
        } finally {
            scratch.delete()
        }
        return issues
    }

    private fun versionsMatch(a: String, b: String): Boolean {
        val na = a.trim().split('.').take(3).joinToString(".")
        val nb = b.trim().split('.').take(3).joinToString(".")
        return na.equals(nb, ignoreCase = true)
    }

    private fun usableSpaceFor(dir: File): Long {
        var cur: File? = dir
        while (cur != null && !cur.exists()) {
            cur = cur.parentFile
        }
        return cur?.usableSpace ?: 0L
    }
}
