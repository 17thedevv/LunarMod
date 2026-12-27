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
import com.lunarmod.resourcekit.ModResourceCategory
import com.lunarmod.resourcekit.MsesHeroSkinTable
import com.lunarmod.resourcekit.ResourceFormatException
import com.lunarmod.resourcekit.SevenZipGameResourcesExtractor
import com.lunarmod.resourcekit.SkinDependencyBinding
import com.lunarmod.resourcekit.SkinGenerationEngine
import com.lunarmod.resourcekit.SkinGenerationEvidence
import com.lunarmod.resourcekit.SkinResourceInventory
import com.lunarmod.resourcekit.SkinResourceProfile
import com.lunarmod.resourcekit.SkinResourceProfiler
import com.lunarmod.resourcekit.SkinTransformTask
import com.lunarmod.resourcekit.StudioCatalog
import com.lunarmod.resourcekit.StudioCatalogPack
import com.lunarmod.resourcekit.TransformDiffEntry
import com.lunarmod.resourcekit.VerifiedModPayload
import com.lunarmod.resourcekit.VersionedSkinMapping
import com.lunarmod.visual.AovHeroDirectory
import com.lunarmod.visual.LanguageMapParser
import com.lunarmod.visual.OfficialPreviewRepository
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.channels.SeekableByteChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.zip.CheckedInputStream
import java.util.zip.CRC32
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
    val generation: SkinGenerationEvidence,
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

    internal suspend fun buildTextureOverlay(
        edit: StudioOverlay.Archive,
        openBaseline: () -> InputStream,
    ): BuiltModPackage = withContext(Dispatchers.IO) {
        Files.createDirectories(cacheRoot.toPath())
        val work = Files.createTempDirectory(cacheRoot.toPath(), "texture-").toFile()
        try {
            val source = File(work, "handoff.zip")
            edit.open().use { input -> source.outputStream().use {
                VerifiedModPayload.copyBounded(input, it, MAX_TEXTURE_BUNDLE + 1024 * 1024)
            } }
            ZipFile(source).use { zip ->
                val receipt = readTextureEditReceipt(zip)
                val original = File(work, "baseline.assetbundle")
                openBaseline().use { input -> original.outputStream().use {
                    VerifiedModPayload.copyBounded(input, it, MAX_TEXTURE_BUNDLE)
                } }
                require(VerifiedModPayload.sha256(original.toPath()) == receipt.baselineSha256) {
                    "Bản gốc không khớp SHA-256 của lượt chỉnh Texture2D."
                }
                val crc = CRC32()
                val payload = StudioOverlay.Folder(edit.name, mapOf(receipt.resourcePath to {
                    CheckedInputStream(zip.getInputStream(receipt.payload), crc)
                }))
                val staged = stageOverlay(payload, File(work, "overlay").toPath(), receipt.resourceVersion, "2019.V2", receipt.payload.size)
                val bundle = staged.getValue(receipt.resourcePath)
                require(Files.size(bundle) == receipt.payload.size && crc.value == receipt.payload.crc) {
                    "Bundle Texture2D không khớp kích thước hoặc CRC của ZIP."
                }
                val magic = ByteArray(8)
                DataInputStream(Files.newInputStream(bundle)).use { it.readFully(magic) }
                require(magic.contentEquals("UnityFS\u0000".encodeToByteArray())) {
                    "Payload Texture2D phải là UnityFS."
                }
                ModPackageBuilder.buildVersionedPack(
                    outputZip = File(exportsDir, "texture-${UUID.randomUUID()}/lunarmod-texture-${receipt.resourceVersion}.zip").toPath(),
                    title = "Texture2D ${receipt.objectName} (${receipt.pathId})",
                    resourceVersion = receipt.resourceVersion,
                    payloads = emptyMap(),
                    exportFormat = ModPackExportFormat.RAW_RESOURCES_ONLY,
                    stagedPayloads = staged,
                    expectedPayloadHashes = mapOf(receipt.resourcePath to receipt.outputSha256),
                    provenance = "LunarMod Studio Texture2D",
                )
            }
        } finally {
            work.deleteRecursively()
        }
    }

    private fun stageOverlay(
        overlay: StudioOverlay?,
        root: Path,
        resourceVersion: String,
        extraDirectory: String,
        limit: Long = VerifiedModPayload.MAX_BYTES,
    ): Map<String, Path> {
        Files.createDirectories(root)
        return when (overlay) {
            is StudioOverlay.Archive -> {
                val archive = root.resolveSibling("overlay.zip")
                overlay.open().use { input -> Files.newOutputStream(archive).use { VerifiedModPayload.copyBounded(input, it, limit) } }
                VerifiedModPayload.unpack(archive, root, resourceVersion, extraDirectory, overlay = true)
                    .associate { it.relativePath to root.resolve(it.relativePath) }
            }
            is StudioOverlay.Folder -> {
                require(overlay.files.size in 1..10_000) { "Thư mục overlay rỗng hoặc quá nhiều tệp." }
                var remaining = limit
                val seen = HashSet<String>()
                overlay.files.entries.associate { (name, open) ->
                    val relative = VerifiedModPayload.resourcePath(name, resourceVersion, extraDirectory, overlay = true)
                    require(seen.add(relative.lowercase())) { "Overlay trùng đường dẫn: $relative" }
                    val file = root.resolve(relative)
                    Files.createDirectories(file.parent)
                    remaining -= open().use { input -> Files.newOutputStream(file).use { VerifiedModPayload.copyBounded(input, it, remaining) } }
                    relative to file
                }
            }
            null -> emptyMap()
        }
    }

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
        baselineVersion: String? = null,
        dependencyBindings: List<SkinDependencyBinding> = emptyList(),
    ): StudioBuildResult = withContext(Dispatchers.IO) {
        if (tasks.isEmpty()) throw ResourceFormatException("Cần chọn ít nhất một cặp skin để tạo gói.")
        require(resourceVersion.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:\\.[0-9]+)?"))) { "Phiên bản tài nguyên không hợp lệ." }
        require(baselineVersion == null || baselineVersion == resourceVersion) {
            "Phiên bản thư mục nguồn $baselineVersion khác thư mục gói $resourceVersion."
        }
        val workRoot = File(cacheRoot, "build-${UUID.randomUUID()}")
        var exportDir: File? = null
        var finished = false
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

            val plan = SkinGenerationEngine.transform(resVersionDir.toPath(), resourceVersion, tasks, dictionaryBytes)
            if (plan.outputFiles.isEmpty()) {
                throw ResourceFormatException("Không có tệp đầu ra nào được tạo; kiểm tra lại mã skin và tệp nguồn.")
            }

            val stagedOverlay = stageOverlay(overlay, File(workRoot, "overlay").toPath(), resourceVersion, extraDirectory)
            val outDir = File(exportsDir, workRoot.name).apply { mkdirs() }
            exportDir = outDir
            val fileSlug = if (tasks.size == 1) {
                "lunarmod-${tasks[0].sourceSkinId}-to-${tasks[0].targetSkinId}-$resourceVersion.zip"
            } else {
                "lunarmod-pack-${tasks.size}skins-$resourceVersion.zip"
            }
            val outZip = File(outDir, fileSlug).toPath()
            val effectiveTitle = title.ifBlank {
                if (tasks.size == 1) "Skin ${tasks[0].sourceSkinId} -> ${tasks[0].targetSkinId}"
                else "Mod Pack (${tasks.size} skin)"
            }
            val prefix = "Resources/$resourceVersion/"
            val marker = readResource("version.txt")
            val resourceRevision = if (marker == null) resourceVersion else {
                val value = marker.takeIf { it.size <= 128 }?.decodeToString()?.trim()
                require(value != null && value.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:\\.[0-9]+)?\\|[0-9]+"))) {
                    "Dấu phiên bản nguồn version.txt không đúng định dạng."
                }
                value.substringBefore('|')
            }
            val knownPaths = availableSourcePaths.mapTo(linkedSetOf()) { path ->
                if (path.startsWith("Extra/") || path.startsWith("Resources/")) path else prefix + path
            }
            val baselineHashes = mutableMapOf<String, String>()
            for (path in (plan.outputFiles.keys + stagedOverlay.keys + dependencyBindings.map { it.physicalPath }).sorted()) {
                val relative = path.removePrefix(prefix)
                val staged = File(resVersionDir, relative)
                val digest = if (path.startsWith(prefix) && staged.isFile) {
                    VerifiedModPayload.sha256(staged.toPath())
                } else if (path in knownPaths) {
                    readResource(relative)?.let(VerifiedModPayload::sha256)
                } else null
                if (digest != null) baselineHashes[path] = digest
            }
            val generated = SkinGenerationEngine.build(
                outZip, effectiveTitle, plan, resourceRevision, dictionaryBytes, extraDirectory,
                SkinResourceInventory(stagedOverlay, knownPaths, baselineHash = baselineHashes::get),
                dependencyBindings, exportFormat,
            ) { path ->
                File(resVersionDir, path.removePrefix(prefix)).takeIf { path.startsWith(prefix) && it.isFile }?.readBytes()
            }
            val built = generated.archive
            val warnings = generated.evidence.issues.toMutableList()
            val modId = fileSlug.removeSuffix(".zip")
            val heroes = tasks.map { it.heroId }.distinct()
            if (!generated.evidence.dependenciesComplete && exportFormat == ModPackExportFormat.RAW_RESOURCES_ONLY) {
                warnings += "Đã giữ manifest cho bản xuất nghiên cứu vì phụ thuộc chưa xác minh."
            }
            val restorePacks = if (includeRestore) heroes.mapNotNull { heroId ->
                val original = LinkedHashMap<String, ByteArray>()
                val modified = (plan.outputFiles.keys + stagedOverlay.keys).filter { path ->
                    ModPackagePaths.detectHeroId(path)?.let { it == heroId } ?: true
                }
                for (path in modified) {
                    readResource(path.removePrefix(prefix))?.let { original[path] = it }
                }
                if (modified.size != original.size) warnings += "Khôi phục #$heroId: ${modified.size - original.size} tệp không có bản gốc trong nguồn."
                if (original.isEmpty()) null else ModPackageBuilder.buildVersionedPack(
                    File(outDir, "restore-$heroId-$resourceVersion.zip").toPath(), "Khôi phục gốc #$heroId", resourceVersion,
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
            finished = true
            StudioBuildResult(
                built, generated.inspection, generated.evidence.semanticDiff, warnings, prettyGson.toJson(catalogEntry),
                restorePacks, catalog, generated.evidence,
            )
        } finally {
            workRoot.deleteRecursively()
            if (!finished) exportDir?.deleteRecursively()
        }
    }

    suspend fun readBuiltZipBytes(zipFile: File): ByteArray = withContext(Dispatchers.IO) {
        Files.readAllBytes(zipFile.toPath())
    }

    companion object {
        private const val MAX_STREAM_INSPECT_BYTES = 1024L * 1024L * 1024L
        private const val MAX_SINGLE_ENTRY_BYTES = 64L * 1024L * 1024L
        private val VERSION_SEGMENT = Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:\\.[0-9]+)?")
        private val RESOURCE_SCOPE = Regex("""(?:^|/)Resources/([0-9]+\.[0-9]+\.[0-9]+(?:\.[0-9]+)?)/(.+)$""")
        private val DLC_SCOPE = Regex("""(?:^|/)(Extra/[^/]+/.+)$""")

        private val SKIN_METADATA_REGEX = Regex(
            """(?:^|/)(Databin/Client/(?:Actor/heroSkin|Actor/hero|Actor/ResSkinSeniorLabelCfg|Actor/ResAwakenBattleEffect|Actor/ResAwakenBattleSound|Actor/SkinWakeCondition|Actor/herowake|Actor/ResComponentPrefabReplace|Actor/ResComponentAnimReplace|Actor/ResComponentMeshReplace|Actor/BattleEffect|Sound/[^/]+|Huanhua/ResSkinExclusiveBattleEffectCfg|Motion/ResSkinMotionBaseCfg|Global/DLCConfig|Global/DLCConfigRegion|Global/HeadID|Global/HeadImage|Shop/HeroSkinShop|Shop/SkinPromotion)\.bytes|AssetRefs/Hero/\d+_AssetRef\.bytes|Prefab_Characters/Actor_\d+_Infos\.pkg\.bytes|Ages/Prefab_Characters/Prefab_Hero/Actor_\d+_Actions\.pkg\.bytes|Languages/(?:VN|EN)_Garena_VN/(?:languageMap|languageMap_Xls|lanMapIncremental)\.txt)$""",
        )

        private val FULL_BUNDLE_REGEX = Regex(
            """(?:^|/)(assetbundle/(?:battle/hero|show|icon)/[^/]+\.assetbundle|Sound/Android/[^/]+\.wem)$""",
            RegexOption.IGNORE_CASE,
        )

        fun isRelevantArchivePath(archivePath: String, includeBundles: Boolean = false): Boolean {
            val clean = archivePath.trimStart('/').replace('\\', '/')
            if (clean == "version.txt") return true
            if (SKIN_METADATA_REGEX.containsMatchIn(clean)) return true
            if (includeBundles && FULL_BUNDLE_REGEX.containsMatchIn(clean)) return true
            return false
        }

        fun resolveResourcePaths(
            rootLabel: String,
            rawRelativePaths: Collection<String>,
        ): Pair<ResolvedResourceTree, Map<String, String>> {
            val versions = linkedSetOf<String>()
            rootLabel.takeIf(VERSION_SEGMENT::matches)?.let(versions::add)
            val normalizedToOriginal = LinkedHashMap<String, String>()
            val folded = HashSet<String>()

            for (original in rawRelativePaths) {
                val clean = original.trimStart('/').replace('\\', '/')
                val resources = RESOURCE_SCOPE.find(clean)
                val extra = DLC_SCOPE.find(clean)?.groupValues?.get(1)
                val rel = when {
                    resources != null -> {
                        versions.add(resources.groupValues[1])
                        resources.groupValues[2].takeIf { path ->
                            path == "version.txt" || ModPackagePaths.classifyPath(path) in setOf(
                                ModResourceCategory.ASSET_BUNDLE, ModResourceCategory.SOUND, ModResourceCategory.SOUND_DLC,
                            ) || isRelevantArchivePath(path)
                        }
                    }
                    extra != null -> extra.takeIf {
                        ModPackagePaths.classifyPath(it) in setOf(ModResourceCategory.ASSET_BUNDLE, ModResourceCategory.SOUND, ModResourceCategory.SOUND_DLC)
                    }
                    clean == "version.txt" -> clean
                    else -> (SKIN_METADATA_REGEX.find(clean) ?: FULL_BUNDLE_REGEX.find(clean))?.groupValues?.get(1)
                } ?: continue
                require(ModPackagePaths.isSafeRelativePath(rel) && folded.add(rel.lowercase())) {
                    "Nguồn có đường dẫn không hợp lệ hoặc trùng: $rel"
                }
                normalizedToOriginal[rel] = original
            }
            require(versions.size <= 1) { "Nguồn chứa nhiều phiên bản Resources: ${versions.joinToString()}" }
            return ResolvedResourceTree(rootLabel, versions.singleOrNull(), normalizedToOriginal.keys.toSet()) to normalizedToOriginal
        }
    }
}
