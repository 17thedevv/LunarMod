package com.lunarmod.resourcekit

import com.google.gson.GsonBuilder
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

data class RestoreMatchPlan(
    val matchedApkPaths: List<String>,
    val residualOutsideApk: List<String>,
)

data class RestorePackResult(
    val outputZip: Path,
    val archiveBytes: Long,
    val archiveSha256: String,
    val resourceVersion: String,
    val modeLabel: String,
    val restoredPaths: List<String>,
    val residualFilesOutsideApk: List<String>,
    val coveredHeroIds: List<Int>,
    val exportFormat: ModPackExportFormat,
) {
    val requiresInGameRepair: Boolean get() = residualFilesOutsideApk.isNotEmpty()
}

/**
 * Generates clean, CRC32-verified original restore ZIP packs directly from the signed, read-only
 * installed game APK (`split_assetpack.apk!/assets/game_resources.png`).
 *
 * Requires zero prior backup, zero Zstd dictionary, zero root/Shizuku, and never accesses
 * `/Android/data/com.garena.game.*`. Honestly reports any out-of-APK DLC residual paths
 * (`.assetbundle` / `Extra/.../Sound_DLC/...`) that require the game's built-in Repair tool.
 */
object OriginalRestorePackBuilder {
    private val prettyGson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    private val CORE_LANGUAGES_REGEX = Regex(
        """^Languages/(?:VN|EN)_Garena_VN/(?:languageMap|languageMap_Xls|lanMapIncremental)\.txt$""",
        RegexOption.IGNORE_CASE,
    )
    private val SOUND_DATABIN_REGEX = Regex("""^Databin/Client/Sound/[^/]+\.bytes$""", RegexOption.IGNORE_CASE)
    private val ALL_DATABIN_REGEX = Regex("""^Databin/Client/.+\.bytes$""", RegexOption.IGNORE_CASE)
    private val ALL_HERO_META_REGEX = Regex(
        """^(AssetRefs/Hero/\d+_AssetRef\.bytes|Prefab_Characters/Actor_\d+_Infos\.pkg\.bytes|Ages/Prefab_Characters/Prefab_Hero/Actor_\d+_Actions\.pkg\.bytes)$""",
        RegexOption.IGNORE_CASE,
    )
    private val ROOT_LUA_PKG_REGEX = Regex("""^[^/]+\.pkg\.bytes$""", RegexOption.IGNORE_CASE)

    /**
     * Pure matching logic: maps entries from a mod archive report against an index of relative
     * paths available inside `game_resources.png`, returning exact APK paths to restore plus
     * residual out-of-APK paths (such as DLC `.assetbundle` or `Sound_DLC` files).
     */
    fun planSmartRestoreFromModEntries(
        modEntryPaths: Collection<String>,
        apkRelativePaths: Collection<String>,
    ): RestoreMatchPlan {
        val apkByLower = LinkedHashMap<String, String>(apkRelativePaths.size)
        for (raw in apkRelativePaths) {
            val clean = raw.trimStart('/').replace('\\', '/')
            apkByLower.putIfAbsent(clean.lowercase(), clean)
        }

        val matched = LinkedHashSet<String>()
        val residual = LinkedHashSet<String>()
        for (rawEntry in modEntryPaths) {
            val cleanEntry = rawEntry.trimStart('/').replace('\\', '/')
            if (cleanEntry.equals("manifest.json", ignoreCase = true) ||
                cleanEntry.equals("restore-report.json", ignoreCase = true)
            ) {
                continue
            }
            val stripped = ModPackagePaths.stripVersionRootPrefix(cleanEntry)
            val exactApk = apkByLower[stripped.lowercase()]
            if (exactApk != null) {
                matched.add(exactApk)
            } else {
                residual.add(cleanEntry)
            }
        }
        return RestoreMatchPlan(
            matchedApkPaths = matched.sorted(),
            residualOutsideApk = residual.sorted(),
        )
    }

    /**
     * Mode 1: Restores clean original metadata, sound tables, languages, and any APK-bundled hero
     * assets for one or more selected heroes.
     */
    fun buildHeroRestorePackFromApk(
        apkPath: Path,
        resourceVersion: String,
        heroIds: Set<Int>,
        outputZip: Path,
        exportFormat: ModPackExportFormat = ModPackExportFormat.RAW_RESOURCES_ONLY,
    ): RestorePackResult {
        if (heroIds.isEmpty()) {
            throw ResourceFormatException("Hãy chọn ít nhất 1 tướng cần tạo gói Khôi phục gốc.")
        }
        val sortedHeroes = heroIds.sorted()
        val exactTargets = HashSet<String>()
        exactTargets.add("Databin/Client/Actor/heroSkin.bytes")
        exactTargets.addAll(SkinResourceProfiler.SKIN_AUX_DATABINS)
        for (hid in sortedHeroes) {
            exactTargets.add("AssetRefs/Hero/${hid}_AssetRef.bytes")
            exactTargets.add("Prefab_Characters/Actor_${hid}_Infos.pkg.bytes")
            exactTargets.add("Ages/Prefab_Characters/Prefab_Hero/Actor_${hid}_Actions.pkg.bytes")
        }

        fun matches(path: String): Boolean {
            if (path in exactTargets) return true
            if (SOUND_DATABIN_REGEX.matches(path)) return true
            if (CORE_LANGUAGES_REGEX.matches(path)) return true
            val lower = path.lowercase()
            for (hid in sortedHeroes) {
                if (lower.startsWith("assetbundle/battle/hero/${hid}_") ||
                    (lower.startsWith("assetbundle/show/") && lower.contains("${hid}_"))
                ) {
                    return true
                }
            }
            return false
        }

        return extractAndFinalizeRestorePack(
            apkPath = apkPath,
            resourceVersion = resourceVersion,
            outputZip = outputZip,
            title = "Khôi phục gốc (${sortedHeroes.size} tướng)",
            modeLabel = "Khôi phục theo Tướng (${sortedHeroes.joinToString(", ")})",
            coveredHeroIds = sortedHeroes,
            residualOutsideApk = emptyList(),
            exportFormat = exportFormat,
            shouldExtract = ::matches,
        )
    }

    /**
     * Mode 2: Restores ALL Tier-1 game metadata from the installed signed APK: all 130+ heroes
     * (AssetRef, ActorInfo, Actions), all 684 Databin/Client tables (including heroSkin and all
     * 11 Sound tables), Languages maps, and optionally all 68 root Lua .pkg.bytes packages.
     */
    fun buildFullMetadataRestorePackFromApk(
        apkPath: Path,
        resourceVersion: String,
        outputZip: Path,
        includeLuaPackages: Boolean = true,
        exportFormat: ModPackExportFormat = ModPackExportFormat.RAW_RESOURCES_ONLY,
    ): RestorePackResult {
        fun matches(path: String): Boolean {
            if (ALL_HERO_META_REGEX.matches(path)) return true
            if (ALL_DATABIN_REGEX.matches(path)) return true
            if (CORE_LANGUAGES_REGEX.matches(path)) return true
            if (includeLuaPackages && ROOT_LUA_PKG_REGEX.matches(path)) return true
            return false
        }

        val index = SevenZipGameResourcesExtractor.inspectPublicApkIndex(apkPath)
        val detectedHeroes = index.files.mapNotNull { ModPackagePaths.detectHeroId(it.path) }.distinct().sorted()

        return extractAndFinalizeRestorePack(
            apkPath = apkPath,
            resourceVersion = resourceVersion,
            outputZip = outputZip,
            title = "Khôi phục gốc Toàn bộ ($resourceVersion)",
            modeLabel = if (includeLuaPackages) "Khôi phục Toàn bộ Tầng 1 + Lua gốc" else "Khôi phục Toàn bộ Tầng 1 (130 tướng + Databin)",
            coveredHeroIds = detectedHeroes,
            residualOutsideApk = emptyList(),
            exportFormat = exportFormat,
            shouldExtract = ::matches,
        )
    }

    /**
     * Mode 3 (Smart Restore): Given an inspection report of ANY previously installed mod ZIP
     * (including encrypted DN Turbo archives like Edras — read-only Central Directory only),
     * matches every path 1-to-1 against `split_assetpack.apk`, extracts every matching original
     * file with 100% CRC32 verification, and honestly reports out-of-APK DLC residual files.
     */
    fun buildSmartRestoreFromModReport(
        apkPath: Path,
        resourceVersion: String,
        modReport: ModPackageInspectionReport,
        outputZip: Path,
        exportFormat: ModPackExportFormat = ModPackExportFormat.RAW_RESOURCES_ONLY,
    ): RestorePackResult {
        val index = SevenZipGameResourcesExtractor.inspectPublicApkIndex(apkPath)
        val plan = planSmartRestoreFromModEntries(
            modEntryPaths = modReport.entries.map { it.archivePath },
            apkRelativePaths = index.files.map { it.path },
        )
        if (plan.matchedApkPaths.isEmpty()) {
            throw ResourceFormatException(
                "Không có tệp nào trong \"${modReport.archiveName}\" khớp với bản gốc trong APK " +
                    "(${plan.residualOutsideApk.size} tệp nằm trong DLC ngoài APK — hãy dùng nút Sửa chữa ở màn hình đăng nhập Liên Quân).",
            )
        }
        val targetSet = plan.matchedApkPaths.toHashSet()
        // Always include heroSkin.bytes if the mod touched any hero metadata so skin lookup resets cleanly.
        val heroes = (modReport.manifest?.heroIds.orEmpty() + modReport.detectedHeroIds).distinct().sorted()
        return extractAndFinalizeRestorePack(
            apkPath = apkPath,
            resourceVersion = resourceVersion,
            outputZip = outputZip,
            title = "Khôi phục ngược từ ${modReport.archiveName.removeSuffix(".zip")}",
            modeLabel = "Quét ngược từ ${modReport.archiveName}",
            coveredHeroIds = heroes,
            residualOutsideApk = plan.residualOutsideApk,
            exportFormat = exportFormat,
            shouldExtract = { it in targetSet },
        )
    }

    private fun extractAndFinalizeRestorePack(
        apkPath: Path,
        resourceVersion: String,
        outputZip: Path,
        title: String,
        modeLabel: String,
        coveredHeroIds: List<Int>,
        residualOutsideApk: List<String>,
        exportFormat: ModPackExportFormat,
        shouldExtract: (String) -> Boolean,
    ): RestorePackResult {
        Files.createDirectories(outputZip.toAbsolutePath().normalize().parent)
        val tempRaw = outputZip.resolveSibling(".restore-raw-${UUID.randomUUID()}.zip")
        try {
            val extracted = SevenZipGameResourcesExtractor.extractFromPublicApk(
                apkPath = apkPath,
                resourceVersion = resourceVersion,
                outputSlimZip = tempRaw,
                shouldExtract = shouldExtract,
            )
            if (exportFormat == ModPackExportFormat.RAW_RESOURCES_ONLY && residualOutsideApk.isEmpty()) {
                moveReplace(tempRaw, outputZip)
                val finalBytes = Files.readAllBytes(outputZip)
                return RestorePackResult(
                    outputZip = outputZip,
                    archiveBytes = finalBytes.size.toLong(),
                    archiveSha256 = ModPackageBuilder.sha256Hex(finalBytes),
                    resourceVersion = resourceVersion,
                    modeLabel = modeLabel,
                    restoredPaths = extracted.extractedPaths,
                    residualFilesOutsideApk = emptyList(),
                    coveredHeroIds = coveredHeroIds,
                    exportFormat = exportFormat,
                )
            }

            // Repackage with manifest.json (when VERSIONED_WITH_MANIFEST) or clean raw files.
            val payloads = LinkedHashMap<String, ByteArray>(extracted.extractedCount)
            ZipFile(tempRaw.toFile()).use { zf ->
                for (path in extracted.extractedPaths) {
                    val entry = zf.getEntry(path) ?: continue
                    payloads[path] = zf.getInputStream(entry).use { it.readBytes() }
                }
            }

            if (exportFormat == ModPackExportFormat.VERSIONED_WITH_MANIFEST) {
                val built = ModPackageBuilder.buildVersionedPack(
                    outputZip = outputZip,
                    title = title,
                    resourceVersion = resourceVersion,
                    payloads = payloads,
                    provenance = "LunarMod Original Restore Pack ($modeLabel)",
                    exportFormat = ModPackExportFormat.VERSIONED_WITH_MANIFEST,
                )
                return RestorePackResult(
                    outputZip = built.outputZip,
                    archiveBytes = built.archiveBytes,
                    archiveSha256 = built.archiveSha256,
                    resourceVersion = resourceVersion,
                    modeLabel = modeLabel,
                    restoredPaths = extracted.extractedPaths,
                    residualFilesOutsideApk = residualOutsideApk,
                    coveredHeroIds = coveredHeroIds,
                    exportFormat = exportFormat,
                )
            }

            // RAW_RESOURCES_ONLY with residual files: write clean Resources/<version>/... + restore-report.json
            val tempFinal = outputZip.resolveSibling(".restore-final-${UUID.randomUUID()}.zip")
            try {
                ZipOutputStream(BufferedOutputStream(FileOutputStream(tempFinal.toFile()))).use { zos ->
                    zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                    for ((path, bytes) in payloads.toSortedMap()) {
                        zos.putNextEntry(ZipEntry(path).apply { time = 0L })
                        zos.write(bytes)
                        zos.closeEntry()
                    }
                    val reportJson = prettyGson.toJson(
                        mapOf(
                            "mode" to modeLabel,
                            "resourceVersion" to resourceVersion,
                            "restoredCount" to extracted.extractedPaths.size,
                            "residualOutsideApkCount" to residualOutsideApk.size,
                            "residualFilesOutsideApk" to residualOutsideApk,
                            "note" to "Các tệp trong residualFilesOutsideApk thuộc gói DLC ngoài APK; hãy dùng nút Sửa chữa (biểu tượng cờ-lê) ở màn hình đăng nhập Liên Quân để khôi phục sạch 100%.",
                        ),
                    ) + "\n"
                    zos.putNextEntry(ZipEntry("restore-report.json").apply { time = 0L })
                    zos.write(reportJson.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
                moveReplace(tempFinal, outputZip)
            } finally {
                Files.deleteIfExists(tempFinal)
            }
            val finalBytes = Files.readAllBytes(outputZip)
            return RestorePackResult(
                outputZip = outputZip,
                archiveBytes = finalBytes.size.toLong(),
                archiveSha256 = ModPackageBuilder.sha256Hex(finalBytes),
                resourceVersion = resourceVersion,
                modeLabel = modeLabel,
                restoredPaths = extracted.extractedPaths,
                residualFilesOutsideApk = residualOutsideApk,
                coveredHeroIds = coveredHeroIds,
                exportFormat = exportFormat,
            )
        } finally {
            Files.deleteIfExists(tempRaw)
        }
    }

    private fun moveReplace(source: Path, destination: Path) {
        try {
            Files.move(source, destination, ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, destination, REPLACE_EXISTING)
        }
    }
}
