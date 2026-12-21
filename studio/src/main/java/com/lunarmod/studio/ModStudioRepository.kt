package com.lunarmod.studio

import com.google.gson.GsonBuilder
import com.lunarmod.resourcekit.AovEnvelopeHeader
import com.lunarmod.resourcekit.AovEnvelopeKind
import com.lunarmod.resourcekit.AovZstdEnvelope
import com.lunarmod.resourcekit.BuiltModPackage
import com.lunarmod.resourcekit.ExportedRawResourcePack
import com.lunarmod.resourcekit.GameSkinCoverageSummary
import com.lunarmod.resourcekit.HeroSkinRecord
import com.lunarmod.resourcekit.ModPackExportFormat
import com.lunarmod.resourcekit.ModPackageBuilder
import com.lunarmod.resourcekit.ModPackageInspectionReport
import com.lunarmod.resourcekit.ModPackageInspector
import com.lunarmod.resourcekit.ModPackagePaths
import com.lunarmod.resourcekit.MsesHeroSkinTable
import com.lunarmod.resourcekit.ResourceFormatException
import com.lunarmod.resourcekit.SevenZipGameResourcesExtractor
import com.lunarmod.resourcekit.SkinModTransformer
import com.lunarmod.resourcekit.SkinResourceProfile
import com.lunarmod.resourcekit.SkinResourceProfiler
import com.lunarmod.resourcekit.SkinTransformTask
import com.lunarmod.resourcekit.StudioCatalog
import com.lunarmod.resourcekit.StudioCatalogPack
import com.lunarmod.resourcekit.TransformDiffEntry
import com.lunarmod.resourcekit.VerifiedModPayload
import com.lunarmod.resourcekit.VersionedSkinMapping
import com.lunarmod.resourcekit.compareOverlay
import com.lunarmod.visual.AovHeroDirectory
import com.lunarmod.visual.LanguageMapParser
import com.lunarmod.visual.OfficialPreviewRepository
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.channels.SeekableByteChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class ApkExtractionMode {
    /** All 130 heroes' metadata, Sound Databins, skin aux Databins, and Languages (~13 MB, Chunk 0). */
    ALL_SKIN_METADATA,

    /** Full 5-chunk extraction adding starter hero AssetBundles, icons, and Sound/Android WEM files. */
    FULL_APK_WITH_BUNDLES,
}

data class HotfixMergeResult(
    val indexedZip: IndexedResourcesZip,
    val updatedCount: Int,
    val addedCount: Int,
)

data class MsesInspectionSummary(
    val fileName: String,
    val envelope: AovEnvelopeHeader,
    val decodedBytes: Int,
    val recordCount: Int,
    val heroCount: Int,
    val records: List<HeroSkinRecord>,
    val table: MsesHeroSkinTable? = null,
)

data class StudioBuildResult(
    val builtPackage: BuiltModPackage,
    val inspection: ModPackageInspectionReport,
    val diffs: List<TransformDiffEntry>,
    val warnings: List<String>,
    val catalogEntryJson: String,
    val restorePackages: List<BuiltModPackage>,
    val catalogJson: String,
)

sealed interface StudioOverlay {
    val name: String
    data class Archive(override val name: String, val open: () -> InputStream) : StudioOverlay
    data class Folder(override val name: String, val files: Map<String, () -> InputStream>) : StudioOverlay
}

data class ResolvedResourceTree(
    val rootLabel: String,
    val detectedVersion: String?,
    val relativePaths: Set<String>,
) {
    val hasHeroSkin: Boolean get() = HERO_SKIN_REL in relativePaths
    val heroAssetRefCount: Int get() = relativePaths.count { it.startsWith("AssetRefs/Hero/") && it.endsWith("_AssetRef.bytes") }
    val actorInfoCount: Int get() = relativePaths.count { it.startsWith("Prefab_Characters/Actor_") && it.endsWith("_Infos.pkg.bytes") }
    val actionPackageCount: Int get() = relativePaths.count { it.startsWith("Ages/Prefab_Characters/Prefab_Hero/Actor_") && it.endsWith("_Actions.pkg.bytes") }
    val soundDatabinCount: Int get() = relativePaths.count { it.startsWith("Databin/Client/Sound/") && it.endsWith(".bytes") }
    val skinAuxDatabinCount: Int get() = relativePaths.count { it in SkinResourceProfiler.SKIN_AUX_DATABINS }
    val heroAssetBundleCount: Int get() = relativePaths.count { it.startsWith("assetbundle/", ignoreCase = true) }
    val soundWemCount: Int get() = relativePaths.count { it.startsWith("Sound/", ignoreCase = true) && it.endsWith(".wem", ignoreCase = true) }

    val availableHeroIds: Set<Int> by lazy {
        val ids = LinkedHashSet<Int>()
        for (p in relativePaths) {
            ASSET_REF_ID.find(p)?.groupValues?.get(1)?.toIntOrNull()?.let(ids::add)
            ACTOR_INFO_ID.find(p)?.groupValues?.get(1)?.toIntOrNull()?.let(ids::add)
        }
        ids
    }

    companion object {
        const val HERO_SKIN_REL = "Databin/Client/Actor/heroSkin.bytes"
        private val ASSET_REF_ID = Regex("""^AssetRefs/Hero/(\d+)_AssetRef\.bytes$""")
        private val ACTOR_INFO_ID = Regex("""^Prefab_Characters/Actor_(\d+)_Infos\.pkg\.bytes$""")
    }
}

data class IndexedResourcesZip(
    val zipFile: File,
    val displayName: String,
    val tree: ResolvedResourceTree,
    val relToZipEntry: Map<String, String>,
    val totalArchiveEntries: Int = tree.relativePaths.size,
)

class ModStudioRepository(
    private val studioRoot: File,
    private val cacheRoot: File,
) {
    private val exportsDir: File get() = File(studioRoot, "exports")
    private val sourcesDir: File get() = File(studioRoot, "sources")
    private val savedDictFile: File get() = File(sourcesDir, "zstd_dict.bin")
    private val savedDictNameFile: File get() = File(sourcesDir, "zstd_dict.name")
    private val savedResourcesZip: File get() = File(sourcesDir, "resources-source.zip")
    private val savedResourcesNameFile: File get() = File(sourcesDir, "resources-source.name")
    val officialPreviews: OfficialPreviewRepository by lazy {
        OfficialPreviewRepository(File(cacheRoot, "visual-previews"))
    }
    private val prettyGson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    suspend fun loadPersistedDictionary(): Pair<String, ByteArray>? = withContext(Dispatchers.IO) {
        if (!savedDictFile.isFile) return@withContext null
        val name = if (savedDictNameFile.isFile) savedDictNameFile.readText(Charsets.UTF_8).trim() else "zstd_dict.bin"
        name to savedDictFile.readBytes()
    }

    suspend fun saveDictionary(displayName: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        sourcesDir.mkdirs()
        savedDictFile.writeBytes(bytes)
        savedDictNameFile.writeText(displayName, Charsets.UTF_8)
    }

    suspend fun loadPersistedResourcesZip(): IndexedResourcesZip? = withContext(Dispatchers.IO) {
        if (!savedResourcesZip.isFile) return@withContext null
        val name = if (savedResourcesNameFile.isFile) savedResourcesNameFile.readText(Charsets.UTF_8).trim() else "Resources.zip"
        runCatching { indexExistingResourcesZip(savedResourcesZip, name) }.getOrNull()
    }

    suspend fun importResourcesZip(
        displayName: String,
        openChannel: (() -> Pair<Closeable, SeekableByteChannel>?)? = null,
        openStream: () -> InputStream,
        includeBundles: Boolean = false,
    ): IndexedResourcesZip = withContext(Dispatchers.IO) {
        sourcesDir.mkdirs()
        val tempSlim = File(sourcesDir, "resources-slim-${UUID.randomUUID()}.zip")
        try {
            val extracted = extractViaSeekableOrStream(tempSlim, openChannel, openStream, includeBundles)
            if (extracted.extractedArchivePaths.isEmpty()) {
                throw ResourceFormatException("Không tìm thấy tệp Databin/AssetRefs/Prefab_Characters trong $displayName")
            }
            val indexed = indexExistingResourcesZip(tempSlim, displayName)
            if (indexed.tree.relativePaths.isEmpty()) {
                throw ResourceFormatException("Không tìm thấy tệp Databin/AssetRefs/Prefab_Characters trong $displayName")
            }
            replaceSavedResourcesZip(tempSlim, displayName)
            indexed.copy(zipFile = savedResourcesZip, totalArchiveEntries = extracted.totalArchiveEntries)
        } finally {
            if (tempSlim.exists()) tempSlim.delete()
        }
    }

    suspend fun mergeHotfixResourcesZip(
        baseIndexed: IndexedResourcesZip,
        hotfixDisplayName: String,
        openChannel: (() -> Pair<Closeable, SeekableByteChannel>?)? = null,
        openStream: () -> InputStream,
    ): HotfixMergeResult = withContext(Dispatchers.IO) {
        sourcesDir.mkdirs()
        val tempHotfix = File(sourcesDir, "hotfix-slim-${UUID.randomUUID()}.zip")
        val tempMerged = File(sourcesDir, "merged-source-${UUID.randomUUID()}.zip")
        try {
            val extracted = extractViaSeekableOrStream(tempHotfix, openChannel, openStream, includeBundles = true)
            if (extracted.extractedArchivePaths.isEmpty()) {
                throw ResourceFormatException("Không tìm thấy tệp tài nguyên skin nào trong bản vá $hotfixDisplayName")
            }
            val hotfixIndexed = indexExistingResourcesZip(tempHotfix, hotfixDisplayName)
            val version = hotfixIndexed.tree.detectedVersion ?: baseIndexed.tree.detectedVersion ?: "1.64.1"

            var updated = 0
            var added = 0
            val mergedRelSet = LinkedHashSet<String>()
            mergedRelSet.addAll(baseIndexed.tree.relativePaths)
            for (rel in hotfixIndexed.tree.relativePaths) {
                if (rel in baseIndexed.tree.relativePaths) updated++ else added++
                mergedRelSet.add(rel)
            }

            ZipFile(baseIndexed.zipFile).use { baseZf ->
                ZipFile(tempHotfix).use { hotZf ->
                    ZipOutputStream(BufferedOutputStream(FileOutputStream(tempMerged))).use { zos ->
                        zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                        for (rel in mergedRelSet.sorted()) {
                            val bytes = hotfixIndexed.relToZipEntry[rel]?.let { entryName ->
                                hotZf.getEntry(entryName)?.let { e -> hotZf.getInputStream(e).use { it.readBytes() } }
                            } ?: baseIndexed.relToZipEntry[rel]?.let { entryName ->
                                baseZf.getEntry(entryName)?.let { e -> baseZf.getInputStream(e).use { it.readBytes() } }
                            } ?: continue
                            zos.putNextEntry(ZipEntry("Resources/$version/$rel").apply { time = 0L })
                            zos.write(bytes)
                            zos.closeEntry()
                        }
                    }
                }
            }

            val combinedLabel = "${baseIndexed.displayName.substringBefore(" + Hotfix")} + Hotfix $hotfixDisplayName"
            replaceSavedResourcesZip(tempMerged, combinedLabel)
            val indexed = indexExistingResourcesZip(savedResourcesZip, combinedLabel)
            HotfixMergeResult(
                indexedZip = indexed.copy(totalArchiveEntries = maxOf(baseIndexed.totalArchiveEntries, indexed.tree.relativePaths.size)),
                updatedCount = updated,
                addedCount = added,
            )
        } finally {
            if (tempHotfix.exists()) tempHotfix.delete()
            if (tempMerged.exists()) tempMerged.delete()
        }
    }

    suspend fun importFromInstalledGameApk(
        packageName: String,
        versionName: String,
        apkFiles: List<File>,
        mode: ApkExtractionMode = ApkExtractionMode.ALL_SKIN_METADATA,
    ): IndexedResourcesZip = withContext(Dispatchers.IO) {
        val resourceVersion = Regex("""\d+\.\d+\.\d+""").find(versionName)?.value ?: "1.64.1"
        val modeTag = if (mode == ApkExtractionMode.FULL_APK_WITH_BUNDLES) "Full" else "Metadata"
        val displayName = "APK $packageName ($resourceVersion · $modeTag)"
        sourcesDir.mkdirs()
        val tempSlim = File(sourcesDir, "apk-slim-${UUID.randomUUID()}.zip")
        val includeBundles = mode == ApkExtractionMode.FULL_APK_WITH_BUNDLES
        try {
            var lastError: Throwable? = null
            var extractedCount = 0
            var totalArchiveEntries = 0
            for (apk in apkFiles.sortedByDescending { it.length() }) {
                if (!apk.isFile || !apk.canRead()) continue
                val attempt = runCatching {
                    SevenZipGameResourcesExtractor.extractFromPublicApk(
                        apkPath = apk.toPath(),
                        resourceVersion = resourceVersion,
                        outputSlimZip = tempSlim.toPath(),
                        shouldExtract = { path -> isRelevantArchivePath(path, includeBundles) },
                    )
                }
                if (attempt.isSuccess) {
                    val res = attempt.getOrThrow()
                    extractedCount = res.extractedCount
                    totalArchiveEntries = res.totalArchiveEntries
                    break
                } else {
                    lastError = attempt.exceptionOrNull()
                }
            }
            if (extractedCount == 0) {
                throw ResourceFormatException(
                    "Không tìm thấy assets/game_resources.png trong APK $packageName: ${lastError?.message ?: "chưa cài split assetpack"}",
                )
            }
            replaceSavedResourcesZip(tempSlim, displayName)
            val indexed = indexExistingResourcesZip(savedResourcesZip, displayName)
            indexed.copy(zipFile = savedResourcesZip, totalArchiveEntries = totalArchiveEntries)
        } finally {
            if (tempSlim.exists()) tempSlim.delete()
        }
    }

    private fun replaceSavedResourcesZip(sourceTemp: File, displayName: String) {
        if (savedResourcesZip.exists()) savedResourcesZip.delete()
        if (!sourceTemp.renameTo(savedResourcesZip)) {
            sourceTemp.copyTo(savedResourcesZip, overwrite = true)
            sourceTemp.delete()
        }
        savedResourcesNameFile.writeText(displayName, Charsets.UTF_8)
    }

    private fun extractViaSeekableOrStream(
        tempSlim: File,
        openChannel: (() -> Pair<Closeable, SeekableByteChannel>?)?,
        openStream: () -> InputStream,
        includeBundles: Boolean = false,
    ) = openChannel?.invoke()?.let { (handle, channel) ->
        handle.use {
            val seekable = runCatching { channel.size() > 0L }.getOrDefault(false)
            if (seekable) {
                ModPackageInspector.extractMatchingEntriesFromChannel(
                    channel = channel,
                    outputSlimZip = tempSlim.toPath(),
                    shouldExtract = { archivePath -> isRelevantArchivePath(archivePath, includeBundles) },
                )
            } else {
                null
            }
        }
    } ?: openStream().use { stream ->
        ModPackageInspector.extractMatchingEntriesFromStream(
            inputStream = stream,
            outputSlimZip = tempSlim.toPath(),
            shouldExtract = { archivePath -> isRelevantArchivePath(archivePath, includeBundles) },
        )
    }

    suspend fun readEntryFromResourcesZip(indexed: IndexedResourcesZip, relativePath: String): ByteArray? =
        withContext(Dispatchers.IO) {
            val zipEntryName = indexed.relToZipEntry[relativePath] ?: return@withContext null
            ZipFile(indexed.zipFile).use { zf ->
                val entry = zf.getEntry(zipEntryName) ?: return@withContext null
                if (entry.size > MAX_SINGLE_ENTRY_BYTES) {
                    throw ResourceFormatException("Tệp $zipEntryName vượt quá giới hạn đọc")
                }
                zf.getInputStream(entry).use { it.readBytes() }
            }
        }

    suspend fun loadLanguageMap(
        readResource: suspend (String) -> ByteArray?,
        dictionaryBytes: ByteArray? = null,
        filterKeys: Set<String>? = null,
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val merged = LinkedHashMap<String, String>()
        val candidates = listOf(
            "Languages/EN_Garena_VN/languageMap.txt",
            "Languages/EN_Garena_VN/languageMap_Xls.txt",
            "Languages/EN_Garena_VN/lanMapIncremental.txt",
            "Languages/VN_Garena_VN/languageMap.txt",
            "Languages/VN_Garena_VN/languageMap_Xls.txt",
            "Languages/VN_Garena_VN/lanMapIncremental.txt",
        )
        for (rel in candidates) {
            val rawBytes = runCatching { readResource(rel) }.getOrNull() ?: continue
            val plainBytes = runCatching {
                val env = AovZstdEnvelope.inspect(rawBytes)
                if (env.kind == AovEnvelopeKind.ZSTD_WRAPPED) {
                    AovZstdEnvelope.decode(rawBytes, dictionaryBytes, maxDecodedBytes = 64 * 1024 * 1024)
                } else {
                    rawBytes
                }
            }.getOrNull() ?: continue
            merged.putAll(LanguageMapParser.parse(plainBytes, filterKeys))
        }
        merged
    }

    fun computeCoverageSummary(
        relativePaths: Set<String>,
        totalArchiveEntries: Int,
        msesSummary: MsesInspectionSummary?,
        languageMap: Map<String, String>,
    ): GameSkinCoverageSummary = SkinResourceProfiler.summarizeCoverage(
        relativePaths = relativePaths,
        totalArchiveEntries = totalArchiveEntries,
        playableHeroIds = AovHeroDirectory.entries.keys,
        msesRecords = msesSummary?.records.orEmpty(),
        languageMap = languageMap,
    )

    suspend fun profileSkinResources(
        heroId: Int,
        skinId: Int,
        heroName: String,
        skinName: String,
        resourceVersion: String,
        msesSummary: MsesInspectionSummary?,
        availableRelativePaths: Set<String>,
        readResource: suspend (String) -> ByteArray?,
        dictionaryBytes: ByteArray?,
    ): SkinResourceProfile = withContext(Dispatchers.IO) {
        // Pre-fetch candidate files via suspend reader so SkinResourceProfiler runs synchronously cleanly.
        val candidateRels = LinkedHashSet<String>()
        candidateRels.add(ResolvedResourceTree.HERO_SKIN_REL)
        candidateRels.add("AssetRefs/Hero/${heroId}_AssetRef.bytes")
        candidateRels.add("Prefab_Characters/Actor_${heroId}_Infos.pkg.bytes")
        candidateRels.add("Ages/Prefab_Characters/Prefab_Hero/Actor_${heroId}_Actions.pkg.bytes")
        candidateRels.addAll(SkinResourceProfiler.CORE_SOUND_DATABINS)
        candidateRels.addAll(SkinResourceProfiler.SKIN_AUX_DATABINS)
        val heroBundlePrefix = "assetbundle/battle/hero/${heroId}_"
        availableRelativePaths.forEach { p ->
            val lower = p.lowercase()
            if (lower.startsWith(heroBundlePrefix) ||
                (lower.startsWith("assetbundle/show/") && lower.contains("${heroId}_"))
            ) {
                candidateRels.add(p)
            }
        }

        val fetched = LinkedHashMap<String, ByteArray>()
        for (rel in candidateRels) {
            if (rel in availableRelativePaths) {
                readResource(rel)?.let { fetched[rel] = it }
            }
        }
        val record = msesSummary?.records?.firstOrNull { it.skinId == skinId }
        SkinResourceProfiler.profileSkin(
            heroId = heroId,
            skinId = skinId,
            heroName = heroName,
            skinName = skinName,
            resourceVersion = resourceVersion,
            msesTable = msesSummary?.table,
            msesRecord = record,
            availableRelativePaths = availableRelativePaths,
            readResource = { fetched[it] },
            dictionary = dictionaryBytes,
        )
    }

    suspend fun exportHeroRawResources(
        heroId: Int,
        skinId: Int?,
        resourceVersion: String,
        profile: SkinResourceProfile?,
        availableRelativePaths: Set<String>,
        readResource: suspend (String) -> ByteArray?,
    ): ExportedRawResourcePack = withContext(Dispatchers.IO) {
        val wanted = LinkedHashSet<String>()
        wanted.add(ResolvedResourceTree.HERO_SKIN_REL)
        wanted.add("AssetRefs/Hero/${heroId}_AssetRef.bytes")
        wanted.add("Prefab_Characters/Actor_${heroId}_Infos.pkg.bytes")
        wanted.add("Ages/Prefab_Characters/Prefab_Hero/Actor_${heroId}_Actions.pkg.bytes")
        wanted.addAll(SkinResourceProfiler.CORE_SOUND_DATABINS)
        wanted.addAll(SkinResourceProfiler.SKIN_AUX_DATABINS)
        val heroBundlePrefix = "assetbundle/battle/hero/${heroId}_"
        availableRelativePaths.forEach { p ->
            val lower = p.lowercase()
            if (lower.startsWith(heroBundlePrefix) ||
                (lower.startsWith("assetbundle/show/") && lower.contains("${heroId}_"))
            ) {
                wanted.add(p)
            }
        }

        val payload = LinkedHashMap<String, ByteArray>()
        for (rel in wanted) {
            if (rel in availableRelativePaths) {
                readResource(rel)?.let { payload[rel] = it }
            }
        }
        exportsDir.mkdirs()
        val tag = skinId?.toString() ?: "hero-$heroId"
        val outZip = File(exportsDir, "raw-resources-$tag-$resourceVersion.zip").toPath()
        SkinResourceProfiler.exportRawResourcePack(
            outputZip = outZip,
            resourceVersion = resourceVersion,
            filesByRelativePath = payload,
            inventoryJsonName = if (profile != null) "skin-inventory.json" else null,
            inventoryObject = profile,
        )
    }

    suspend fun exportAllExtractedResources(
        resourceVersion: String,
        coverageSummary: GameSkinCoverageSummary?,
        availableRelativePaths: Set<String>,
        readResource: suspend (String) -> ByteArray?,
    ): ExportedRawResourcePack = withContext(Dispatchers.IO) {
        val payload = LinkedHashMap<String, ByteArray>(availableRelativePaths.size)
        for (rel in availableRelativePaths.sorted()) {
            readResource(rel)?.let { payload[rel] = it }
        }
        exportsDir.mkdirs()
        val outZip = File(exportsDir, "lunarmod-all-game-resources-$resourceVersion.zip").toPath()
        SkinResourceProfiler.exportRawResourcePack(
            outputZip = outZip,
            resourceVersion = resourceVersion,
            filesByRelativePath = payload,
            inventoryJsonName = if (coverageSummary != null) "game-coverage-report.json" else null,
            inventoryObject = coverageSummary,
        )
    }

    suspend fun clearPersistedSources() = withContext(Dispatchers.IO) {
        sourcesDir.deleteRecursively()
    }

    private fun indexExistingResourcesZip(zipFile: File, displayName: String): IndexedResourcesZip {
        val inspection = ModPackageInspector.inspectZip(zipFile.toPath())
        if (inspection.encryptedEntryCount > 0) {
            throw ResourceFormatException("Resources.zip bị mã hóa (${inspection.encryptedEntryCount} tệp); cần bản Resources không mã hóa.")
        }
        val names = inspection.entries.map { it.archivePath }
        val (tree, relToZip) = resolveResourcePaths(displayName, names)
        return IndexedResourcesZip(zipFile, displayName, tree, relToZip, inspection.entries.size)
    }

    suspend fun inspectArchiveStream(
        displayName: String,
        openChannel: (() -> Pair<Closeable, SeekableByteChannel>?)? = null,
        openStream: () -> InputStream,
        resourceVersion: String = "1.64.1",
        extraDirectory: String = "2019.V2",
    ): ModPackageInspectionReport = withContext(Dispatchers.IO) {
        val directReport = openChannel?.invoke()?.let { (handle, channel) ->
            handle.use {
                val seekable = runCatching { channel.size() > 0L }.getOrDefault(false)
                if (seekable) {
                    ModPackageInspector.inspectZipChannel(
                        channel = channel,
                        archiveName = displayName,
                        defaultResourceVersion = resourceVersion,
                        defaultExtraDirectory = extraDirectory,
                    )
                } else {
                    null
                }
            }
        }
        if (directReport != null) return@withContext directReport

        cacheRoot.mkdirs()
        val temp = File(cacheRoot, "inspect-${UUID.randomUUID()}.zip")
        try {
            openStream().use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_STREAM_INSPECT_BYTES) {
                            throw ResourceFormatException("Tệp ZIP không hỗ trợ seek vượt quá giới hạn 1 GiB")
                        }
                        output.write(buffer, 0, n)
                    }
                }
            }
            ModPackageInspector.inspectZip(temp.toPath(), resourceVersion, extraDirectory)
                .copy(archiveName = displayName)
        } finally {
            temp.delete()
        }
    }

    suspend fun inspectHeroSkinBytes(
        fileName: String,
        rawFileBytes: ByteArray,
        dictionaryBytes: ByteArray?,
    ): MsesInspectionSummary = withContext(Dispatchers.IO) {
        val envelope = AovZstdEnvelope.inspect(rawFileBytes)
        val decoded = AovZstdEnvelope.decode(rawFileBytes, dictionaryBytes)
        val table = MsesHeroSkinTable.parse(decoded)
        MsesInspectionSummary(
            fileName = fileName,
            envelope = envelope,
            decodedBytes = decoded.size,
            recordCount = table.records.size,
            heroCount = table.heroIds().size,
            records = table.records,
            table = table,
        )
    }

    suspend fun buildModPack(
        title: String,
        resourceVersion: String,
        tasks: List<SkinTransformTask>,
        readResource: suspend (relativePath: String) -> ByteArray?,
        dictionaryBytes: ByteArray?,
        exportFormat: ModPackExportFormat = ModPackExportFormat.VERSIONED_WITH_MANIFEST,
        overlay: StudioOverlay? = null,
        extraDirectory: String = "2019.V2",
        includeRestore: Boolean = false,
        availableSourcePaths: Set<String> = emptySet(),
    ): StudioBuildResult = withContext(Dispatchers.IO) {
        if (tasks.isEmpty()) throw ResourceFormatException("Cần chọn ít nhất một cặp skin để tạo gói.")
        require(resourceVersion.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:\\.[0-9]+)?"))) { "Phiên bản tài nguyên không hợp lệ." }
        val workRoot = File(cacheRoot, "build-${UUID.randomUUID()}")
        try {
            val resVersionDir = File(workRoot, "Resources/$resourceVersion")
            val neededPaths = LinkedHashSet<String>()
            neededPaths.add(ResolvedResourceTree.HERO_SKIN_REL)
            neededPaths.addAll(SkinResourceProfiler.CORE_SOUND_DATABINS)
            neededPaths.addAll(SkinResourceProfiler.SKIN_AUX_DATABINS)
            for (task in tasks) {
                neededPaths.add("AssetRefs/Hero/${task.heroId}_AssetRef.bytes")
                neededPaths.add("Prefab_Characters/Actor_${task.heroId}_Infos.pkg.bytes")
                neededPaths.add("Ages/Prefab_Characters/Prefab_Hero/Actor_${task.heroId}_Actions.pkg.bytes")
            }

            var stagedCount = 0
            for (rel in neededPaths) {
                val bytes = readResource(rel) ?: continue
                val dest = File(resVersionDir, rel)
                dest.parentFile?.mkdirs()
                dest.writeBytes(bytes)
                stagedCount++
            }
            if (stagedCount == 0) {
                throw ResourceFormatException("Không tìm thấy tệp tài nguyên phù hợp (heroSkin / AssetRef / ActorInfo) cho các tướng đã chọn.")
            }

            val plan = SkinModTransformer.transformVersionedResourceTree(
                resourcesVersionRoot = resVersionDir.toPath(),
                resourceVersion = resourceVersion,
                tasks = tasks,
                dictionary = dictionaryBytes,
            )
            if (plan.outputFiles.isEmpty()) {
                throw ResourceFormatException("Không có tệp đầu ra nào được tạo; kiểm tra lại mã skin và tệp nguồn.")
            }

            val overlayRoot = File(workRoot, "overlay").toPath().also { Files.createDirectories(it) }
            val stagedOverlay = when (overlay) {
                is StudioOverlay.Archive -> {
                    val archive = File(workRoot, "overlay.zip")
                    overlay.open().use { input -> archive.outputStream().use { VerifiedModPayload.copyBounded(input, it) } }
                    VerifiedModPayload.unpack(archive.toPath(), overlayRoot, resourceVersion, extraDirectory, overlay = true)
                        .associate { it.relativePath to overlayRoot.resolve(it.relativePath) }
                }
                is StudioOverlay.Folder -> {
                    require(overlay.files.size in 1..10_000) { "Thư mục overlay rỗng hoặc quá nhiều tệp." }
                    var remaining = VerifiedModPayload.MAX_BYTES
                    val seen = HashSet<String>()
                    overlay.files.entries.associate { (name, open) ->
                        val relative = VerifiedModPayload.resourcePath(name, resourceVersion, extraDirectory, overlay = true)
                        require(seen.add(relative.lowercase())) { "Overlay trùng đường dẫn: $relative" }
                        val file = overlayRoot.resolve(relative)
                        Files.createDirectories(file.parent)
                        remaining -= open().use { input -> Files.newOutputStream(file).use { VerifiedModPayload.copyBounded(input, it, remaining) } }
                        relative to file
                    }
                }
                null -> emptyMap()
            }
            val exportDir = File(exportsDir, workRoot.name).apply { mkdirs() }
            val fileSlug = if (tasks.size == 1) {
                "lunarmod-${tasks[0].sourceSkinId}-to-${tasks[0].targetSkinId}-$resourceVersion.zip"
            } else {
                "lunarmod-pack-${tasks.size}skins-$resourceVersion.zip"
            }
            val outZip = File(exportDir, fileSlug).toPath()
            val effectiveTitle = title.ifBlank {
                if (tasks.size == 1) "Skin ${tasks[0].sourceSkinId} -> ${tasks[0].targetSkinId}"
                else "Mod Pack (${tasks.size} skin)"
            }
            val built = ModPackageBuilder.buildVersionedPack(
                outputZip = outZip,
                title = effectiveTitle,
                resourceVersion = resourceVersion,
                payloads = plan.outputFiles,
                stagedPayloads = stagedOverlay,
                skinMappings = tasks.map { VersionedSkinMapping(it.heroId, it.sourceSkinId, it.targetSkinId) },
                extraDirectory = extraDirectory,
                provenance = "LunarMod Studio build",
                exportFormat = exportFormat,
            )
            val inspection = ModPackageInspector.inspectZip(outZip, resourceVersion)
            val warnings = plan.warnings.toMutableList()
            val modId = fileSlug.removeSuffix(".zip")
            val heroes = tasks.map { it.heroId }.distinct()
            if (overlay != null) {
                val paths = availableSourcePaths + neededPaths
                for (task in tasks) {
                    val profile = SkinResourceProfiler.profileSkin(
                        task.heroId, task.targetSkinId, "#${task.heroId}", "#${task.targetSkinId}", resourceVersion,
                        msesTable = null, msesRecord = null, availableRelativePaths = paths,
                        readResource = { rel -> File(resVersionDir, rel).takeIf { it.isFile }?.readBytes() },
                        dictionary = dictionaryBytes,
                    )
                    val coverage = profile.compareOverlay(stagedOverlay.keys)
                    val hasPhysicalBaseline = profile.backingFiles.any {
                        it.category == "ASSET_BUNDLE" || it.category == "SOUND" || it.category == "SOUND_DLC"
                    }
                    if (hasPhysicalBaseline) {
                        warnings += "Overlay #${task.targetSkinId}: ${coverage.present.size} tệp vật lý khớp, ${coverage.missing.size} tệp nền vắng, ${coverage.unmatchedReferences.size} tham chiếu chưa xác nhận."
                        if (coverage.missing.isNotEmpty()) warnings += "Tệp nền vắng: ${coverage.missing.take(8).joinToString()}"
                    } else {
                        warnings += "Overlay #${task.targetSkinId}: nguồn hiện tại chưa nạp tệp nền vật lý (AssetBundle/Sound) để so thiếu; đã ghép ${stagedOverlay.size} tệp overlay, ${coverage.unmatchedReferences.size} tham chiếu logic chưa khớp."
                    }
                }
            }
            val restorePacks = if (includeRestore) heroes.mapNotNull { heroId ->
                val original = LinkedHashMap<String, ByteArray>()
                val modified = (plan.outputFiles.keys + stagedOverlay.keys).filter { path ->
                    ModPackagePaths.detectHeroId(path)?.let { it == heroId } ?: true
                }
                for (path in modified) {
                    val relative = path.removePrefix("Resources/$resourceVersion/").removePrefix("Extra/$extraDirectory/")
                    readResource(relative)?.let { original[path] = it }
                }
                if (modified.size != original.size) warnings += "Khôi phục #$heroId: ${modified.size - original.size} tệp không có bản gốc trong nguồn."
                if (original.isEmpty()) null else ModPackageBuilder.buildVersionedPack(
                    File(exportDir, "restore-$heroId-$resourceVersion.zip").toPath(), "Khôi phục gốc #$heroId", resourceVersion,
                    original, skinMappings = tasks.filter { it.heroId == heroId }
                        .map { VersionedSkinMapping(it.heroId, it.sourceSkinId, it.targetSkinId) },
                    extraDirectory = extraDirectory, provenance = "LunarMod Studio baseline",
                )
            } else emptyList()
            if (restorePacks.size > 1) warnings += "Các gói khôi phục chứa bản gốc của bảng dùng chung; dùng bản sao SAF để hoàn tác một lượt cài."
            fun catalogPack(pack: BuiltModPackage, id: String, heroIds: List<Int>, restoreFor: String? = null): StudioCatalogPack {
                val mapping = pack.manifest.skinMappings.first { it.heroId == heroIds.first() }
                return StudioCatalogPack(
                    id, pack.manifest.title, resourceVersion, heroIds.first(), heroIds, pack.outputZip.fileName.toString(),
                    pack.archiveSha256, pack.archiveBytes, restoreFor, mapping.sourceSkinId, mapping.targetSkinId,
                )
            }
            val catalog = StudioCatalog(listOf(catalogPack(built, modId, heroes)) + restorePacks.map { pack ->
                catalogPack(pack, pack.outputZip.fileName.toString().removeSuffix(".zip"), pack.manifest.skinMappings.map { it.heroId }.distinct(), modId)
            }).encode()
            val catalogEntry = mapOf(
                "id" to fileSlug.removeSuffix(".zip"),
                "title" to effectiveTitle,
                "heroId" to tasks.first().heroId,
                "sourceSkinId" to tasks.first().sourceSkinId,
                "targetSkinId" to tasks.first().targetSkinId,
                "resourceVersion" to resourceVersion,
                "downloadUrl" to "https://your-host.example/packs/$fileSlug",
                "sha256" to built.archiveSha256,
                "sizeBytes" to built.archiveBytes,
                "tags" to listOf(resourceVersion, if (tasks.size > 1) "Mix ${tasks.size}" else "Single"),
            )
            StudioBuildResult(built, inspection, plan.diffs, warnings, prettyGson.toJson(catalogEntry), restorePacks, catalog)
        } finally {
            workRoot.deleteRecursively()
        }
    }

    suspend fun readBuiltZipBytes(zipFile: File): ByteArray = withContext(Dispatchers.IO) {
        Files.readAllBytes(zipFile.toPath())
    }

    companion object {
        private const val MAX_STREAM_INSPECT_BYTES = 1024L * 1024L * 1024L
        private const val MAX_SINGLE_ENTRY_BYTES = 64L * 1024L * 1024L
        private val VERSION_SEGMENT = Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:\\.[0-9]+)?")

        private val SKIN_METADATA_REGEX = Regex(
            """(?:^|/)(Databin/Client/(?:Actor/heroSkin|Actor/hero|Actor/ResSkinSeniorLabelCfg|Actor/ResAwakenBattleEffect|Actor/ResAwakenBattleSound|Actor/SkinWakeCondition|Actor/herowake|Actor/ResComponentPrefabReplace|Actor/ResComponentAnimReplace|Actor/ResComponentMeshReplace|Actor/BattleEffect|Sound/[^/]+|Huanhua/ResSkinExclusiveBattleEffectCfg|Motion/ResSkinMotionBaseCfg|Global/DLCConfig|Global/DLCConfigRegion|Global/HeadID|Global/HeadImage|Shop/HeroSkinShop|Shop/SkinPromotion)\.bytes|AssetRefs/Hero/\d+_AssetRef\.bytes|Prefab_Characters/Actor_\d+_Infos\.pkg\.bytes|Ages/Prefab_Characters/Prefab_Hero/Actor_\d+_Actions\.pkg\.bytes|Languages/(?:VN|EN)_Garena_VN/(?:languageMap|languageMap_Xls|lanMapIncremental)\.txt)$""",
        )

        private val FULL_BUNDLE_REGEX = Regex(
            """(?:^|/)(assetbundle/(?:battle/hero|show|icon)/[^/]+\.assetbundle|Sound/Android/[^/]+\.wem)$""",
            RegexOption.IGNORE_CASE,
        )

        fun isRelevantArchivePath(archivePath: String, includeBundles: Boolean = false): Boolean {
            val clean = archivePath.trimStart('/').replace('\\', '/')
            if (SKIN_METADATA_REGEX.containsMatchIn(clean)) return true
            if (includeBundles && FULL_BUNDLE_REGEX.containsMatchIn(clean)) return true
            return false
        }

        fun resolveResourcePaths(
            rootLabel: String,
            rawRelativePaths: Collection<String>,
        ): Pair<ResolvedResourceTree, Map<String, String>> {
            var detectedVersion: String? = rootLabel.takeIf { VERSION_SEGMENT.matches(it) }
            val normalizedToOriginal = LinkedHashMap<String, String>()

            for (original in rawRelativePaths) {
                val clean = original.trimStart('/').replace('\\', '/')
                val match = SKIN_METADATA_REGEX.find(clean) ?: FULL_BUNDLE_REGEX.find(clean) ?: continue
                val rel = match.groupValues[1]
                if (detectedVersion == null && match.range.first > 0) {
                    val prefix = clean.substring(0, match.range.first).trimEnd('/')
                    val lastSegment = prefix.substringAfterLast('/')
                    if (VERSION_SEGMENT.matches(lastSegment)) {
                        detectedVersion = lastSegment
                    }
                }
                normalizedToOriginal[rel] = original
            }
            return ResolvedResourceTree(rootLabel, detectedVersion, normalizedToOriginal.keys.toSet()) to normalizedToOriginal
        }
    }
}
