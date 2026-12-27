package com.lunarmod.studio

import android.net.Uri
import com.lunarmod.resourcekit.BuiltModPackage
import com.lunarmod.resourcekit.ExportedRawResourcePack
import com.lunarmod.resourcekit.GameSkinCoverageSummary
import com.lunarmod.resourcekit.ModPackExportFormat
import com.lunarmod.resourcekit.ModPackageInspectionReport
import com.lunarmod.resourcekit.SkinDependencyBinding
import com.lunarmod.resourcekit.SkinResourceProfile
import com.lunarmod.resourcekit.SkinTransformTask
import com.lunarmod.visual.AovHeroDirectory
import com.lunarmod.visual.OfficialHeroPreview
import com.lunarmod.visual.OfficialPreviewRepository
import com.lunarmod.visual.OfficialSkinPreview
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.nio.channels.SeekableByteChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ModStudioUiState(
    val busy: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
    val resourceVersion: String = "1.64.1",
    val extraDirectory: String = "2019.V2",
    val extractionMode: ApkExtractionMode = ApkExtractionMode.ALL_SKIN_METADATA,
    val indexedZip: IndexedResourcesZip? = null,
    val folderTree: ResolvedResourceTree? = null,
    val folderUriByRelPath: Map<String, Uri> = emptyMap(),
    val manualFiles: Map<String, ByteArray> = emptyMap(),
    val dictName: String? = null,
    val dictBytes: ByteArray? = null,
    val msesSummary: MsesInspectionSummary? = null,
    val coverageSummary: GameSkinCoverageSummary? = null,
    val activeSkinProfile: SkinResourceProfile? = null,
    val lastRawExport: ExportedRawResourcePack? = null,
    val languageMap: Map<String, String> = emptyMap(),
    val officialHeroIndex: Map<String, OfficialHeroPreview> = emptyMap(),
    val officialSkinsByHero: Map<Int, List<OfficialSkinPreview>> = emptyMap(),
    val loadingHeroSkins: Set<Int> = emptySet(),
    val localSkinImages: Map<String, Uri> = emptyMap(),
    val localImagesLabel: String? = null,
    val previewOnlineEnabled: Boolean = true,
    val queuedTasks: List<SkinTransformTask> = emptyList(),
    val includeManifest: Boolean = true,
    val packTitle: String = "LunarMod Skin Pack",
    val buildResult: StudioBuildResult? = null,
    val texturePackage: BuiltModPackage? = null,
    val inspectionReport: ModPackageInspectionReport? = null,
) {
    val activeTree: ResolvedResourceTree? get() = indexedZip?.tree ?: folderTree
    val hasAnySource: Boolean get() = indexedZip != null || folderUriByRelPath.isNotEmpty() || manualFiles.isNotEmpty()
    val allAvailableRelativePaths: Set<String>
        get() = (activeTree?.relativePaths.orEmpty() + manualFiles.keys)
    val availableHeroIds: Set<Int>
        get() {
            val ids = LinkedHashSet<Int>()
            activeTree?.availableHeroIds?.let(ids::addAll)
            manualFiles.keys.forEach { rel ->
                Regex("""(?:Hero/|Actor_)(\d+)_""").find(rel)?.groupValues?.get(1)?.toIntOrNull()?.let(ids::add)
            }
            return ids
        }
}

class ModStudioController(
    private val repository: ModStudioRepository,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(ModStudioUiState())
    val state = _state.asStateFlow()

    init {
        scope.launch { restorePersistedSources() }
        scope.launch { loadOfficialHeroIndex() }
    }

    private suspend fun restorePersistedSources() {
        val savedDict = runCatching { repository.loadPersistedDictionary() }.getOrNull()
        val savedZip = runCatching { repository.loadPersistedResourcesZip() }.getOrNull()
        if (savedDict == null && savedZip == null) return
        var summary: MsesInspectionSummary? = null
        if (savedZip != null && savedZip.tree.hasHeroSkin && savedDict != null) {
            runCatching {
                val heroBytes = repository.readEntryFromResourcesZip(savedZip, ResolvedResourceTree.HERO_SKIN_REL)
                if (heroBytes != null) {
                    summary = repository.inspectHeroSkinBytes("heroSkin.bytes", heroBytes, savedDict.second)
                }
            }
        }
        val langMap = if (savedZip != null) {
            repository.loadLanguageMap(
                readResource = { rel -> repository.readEntryFromResourcesZip(savedZip, rel) },
                dictionaryBytes = savedDict?.second,
                filterKeys = neededLanguageKeys(summary),
            )
        } else {
            emptyMap()
        }
        val coverage = savedZip?.let {
            repository.computeCoverageSummary(it.tree.relativePaths, it.totalArchiveEntries, summary, langMap)
        }
        _state.update { current ->
            current.copy(
                dictName = savedDict?.first ?: current.dictName,
                dictBytes = savedDict?.second ?: current.dictBytes,
                indexedZip = savedZip ?: current.indexedZip,
                resourceVersion = savedZip?.tree?.detectedVersion ?: current.resourceVersion,
                msesSummary = summary ?: current.msesSummary,
                coverageSummary = coverage ?: current.coverageSummary,
                languageMap = langMap.ifEmpty { current.languageMap },
            )
        }
        savedZip?.tree?.availableHeroIds?.take(3)?.forEach { ensureHeroSkinsLoaded(it) }
    }

    private fun neededLanguageKeys(summary: MsesInspectionSummary?): Set<String>? {
        val records = summary?.records ?: return null
        val keys = HashSet<String>(records.size * 2)
        for (r in records) {
            r.structured?.heroNameKey?.takeIf { it.isNotBlank() }?.let(keys::add)
            r.structured?.skinNameKey?.takeIf { it.isNotBlank() }?.let(keys::add)
        }
        return keys.takeIf { it.isNotEmpty() }
    }

    private suspend fun loadOfficialHeroIndex() {
        if (!_state.value.previewOnlineEnabled) return
        val index = withContext(Dispatchers.IO) {
            runCatching { repository.officialPreviews.loadHeroIndexBlocking() }.getOrDefault(emptyMap())
        }
        if (index.isNotEmpty()) {
            _state.update { it.copy(officialHeroIndex = index) }
        }
    }

    fun setPreviewOnlineEnabled(enabled: Boolean) {
        _state.update { it.copy(previewOnlineEnabled = enabled) }
        if (enabled && _state.value.officialHeroIndex.isEmpty()) {
            scope.launch { loadOfficialHeroIndex() }
        }
    }

    fun setExtractionMode(mode: ApkExtractionMode) = _state.update { it.copy(extractionMode = mode) }

    fun ensureHeroSkinsLoaded(heroId: Int) {
        val current = _state.value
        if (!current.previewOnlineEnabled) return
        if (heroId in current.officialSkinsByHero || heroId in current.loadingHeroSkins) return
        val heroName = AovHeroDirectory.displayName(heroId, current.languageMap)
        val slug = AovHeroDirectory.entries[heroId]?.siteSlug
            ?: OfficialPreviewRepository.findHeroPreview(heroId, heroName, current.officialHeroIndex)?.slug
            ?: return
        _state.update { it.copy(loadingHeroSkins = it.loadingHeroSkins + heroId) }
        scope.launch {
            val skins = withContext(Dispatchers.IO) {
                runCatching { repository.officialPreviews.loadHeroSkinsBlocking(slug) }.getOrDefault(emptyList())
            }
            _state.update {
                it.copy(
                    officialSkinsByHero = it.officialSkinsByHero + (heroId to skins),
                    loadingHeroSkins = it.loadingHeroSkins - heroId,
                )
            }
        }
    }

    fun importLocalSkinImages(folderName: String, imageUris: Map<String, Uri>) {
        val byKey = LinkedHashMap<String, Uri>(imageUris.size)
        for ((rel, uri) in imageUris) {
            val fileName = rel.substringAfterLast('/')
            val lower = fileName.lowercase()
            if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp")) {
                val stem = lower.substringBeforeLast('.')
                if (stem.isNotEmpty()) byKey[stem] = uri
            }
        }
        _state.update {
            it.copy(
                localSkinImages = byKey,
                localImagesLabel = folderName,
                statusMessage = "Đã nạp ${byKey.size} ảnh skin cục bộ từ $folderName.",
            )
        }
    }

    fun setResourceVersion(value: String) = _state.update { it.copy(resourceVersion = value) }
    fun setExtraDirectory(value: String) = _state.update { it.copy(extraDirectory = value) }
    fun setPackTitle(value: String) = _state.update { it.copy(packTitle = value) }
    fun setIncludeManifest(value: Boolean) = _state.update { it.copy(includeManifest = value) }
    fun clearMessages() = _state.update { it.copy(errorMessage = null, statusMessage = null) }
    fun showNotice(msg: String) = _state.update { it.copy(statusMessage = msg) }
    fun closeSkinProfile() = _state.update { it.copy(activeSkinProfile = null) }

    fun extractFromInstalledGameApk(
        packageName: String,
        versionName: String,
        apkFiles: List<File>,
    ) = launchBusy {
        val mode = _state.value.extractionMode
        val indexed = repository.importFromInstalledGameApk(packageName, versionName, apkFiles, mode)
        val dict = _state.value.dictBytes
        var summary = _state.value.msesSummary
        if (indexed.tree.hasHeroSkin) {
            runCatching {
                val heroBytes = repository.readEntryFromResourcesZip(indexed, ResolvedResourceTree.HERO_SKIN_REL)
                if (heroBytes != null) {
                    summary = repository.inspectHeroSkinBytes("heroSkin.bytes", heroBytes, dict)
                }
            }
        }
        val langMap = repository.loadLanguageMap(
            readResource = { rel -> repository.readEntryFromResourcesZip(indexed, rel) },
            dictionaryBytes = dict,
            filterKeys = neededLanguageKeys(summary),
        )
        val coverage = repository.computeCoverageSummary(indexed.tree.relativePaths, indexed.totalArchiveEntries, summary, langMap)
        _state.update {
            it.copy(
                indexedZip = indexed,
                folderTree = null,
                folderUriByRelPath = emptyMap(),
                resourceVersion = indexed.tree.detectedVersion ?: it.resourceVersion,
                msesSummary = summary,
                coverageSummary = coverage,
                languageMap = langMap.ifEmpty { it.languageMap },
                statusMessage = "Đã tự trích xuất từ APK $packageName (bản ${indexed.tree.detectedVersion ?: versionName}): " +
                    "${coverage.playableHeroesCovered}/${coverage.playableHeroesTotal} tướng chính · " +
                    "${indexed.tree.relativePaths.size} tệp (${indexed.tree.soundDatabinCount} bảng Âm thanh, ${indexed.tree.skinAuxDatabinCount} bảng Skin phụ" +
                    (if (indexed.tree.heroAssetBundleCount > 0) ", ${indexed.tree.heroAssetBundleCount} Bundle, ${indexed.tree.soundWemCount} WEM" else "") + ")" +
                    (if (summary != null) " · ${summary!!.recordCount} skin ✓" else " (nạp từ điển Zstd để giải mã tên & skin)"),
            )
        }
        indexed.tree.availableHeroIds.take(3).forEach { ensureHeroSkinsLoaded(it) }
    }

    fun mergeHotfixZip(
        displayName: String,
        openChannel: (() -> Pair<Closeable, SeekableByteChannel>?)? = null,
        openStream: () -> InputStream,
    ) = launchBusy {
        val base = _state.value.indexedZip
            ?: throw IllegalStateException("Hãy trích xuất từ APK hoặc nạp Resources.zip trước rồi mới gộp bản vá Hotfix.")
        val merged = repository.mergeHotfixResourcesZip(base, displayName, openChannel, openStream)
        val indexed = merged.indexedZip
        val dict = _state.value.dictBytes
        var summary = _state.value.msesSummary
        if (indexed.tree.hasHeroSkin && dict != null) {
            runCatching {
                val heroBytes = repository.readEntryFromResourcesZip(indexed, ResolvedResourceTree.HERO_SKIN_REL)
                if (heroBytes != null) {
                    summary = repository.inspectHeroSkinBytes("heroSkin.bytes", heroBytes, dict)
                }
            }
        }
        val langMap = repository.loadLanguageMap(
            readResource = { rel -> repository.readEntryFromResourcesZip(indexed, rel) },
            dictionaryBytes = dict,
            filterKeys = neededLanguageKeys(summary),
        )
        val coverage = repository.computeCoverageSummary(indexed.tree.relativePaths, indexed.totalArchiveEntries, summary, langMap)
        _state.update {
            it.copy(
                indexedZip = indexed,
                resourceVersion = indexed.tree.detectedVersion ?: it.resourceVersion,
                msesSummary = summary,
                coverageSummary = coverage,
                languageMap = langMap.ifEmpty { it.languageMap },
                statusMessage = "Đã gộp Hotfix $displayName: cập nhật ${merged.updatedCount} tệp, thêm mới ${merged.addedCount} tệp" +
                    (if (summary != null) " · hiện có ${summary!!.recordCount} skin ✓" else "."),
            )
        }
    }

    fun importResourcesZip(
        displayName: String,
        openChannel: (() -> Pair<Closeable, SeekableByteChannel>?)? = null,
        openStream: () -> InputStream,
    ) = launchBusy {
        val includeBundles = _state.value.extractionMode == ApkExtractionMode.FULL_APK_WITH_BUNDLES
        val indexed = repository.importResourcesZip(displayName, openChannel, openStream, includeBundles)
        val dict = _state.value.dictBytes
        var summary = _state.value.msesSummary
        if (indexed.tree.hasHeroSkin) {
            runCatching {
                val heroBytes = repository.readEntryFromResourcesZip(indexed, ResolvedResourceTree.HERO_SKIN_REL)
                if (heroBytes != null) {
                    summary = repository.inspectHeroSkinBytes("heroSkin.bytes", heroBytes, dict)
                }
            }
        }
        val langMap = repository.loadLanguageMap(
            readResource = { rel -> repository.readEntryFromResourcesZip(indexed, rel) },
            dictionaryBytes = dict,
            filterKeys = neededLanguageKeys(summary),
        )
        val coverage = repository.computeCoverageSummary(indexed.tree.relativePaths, indexed.totalArchiveEntries, summary, langMap)
        _state.update {
            it.copy(
                indexedZip = indexed,
                folderTree = null,
                folderUriByRelPath = emptyMap(),
                resourceVersion = indexed.tree.detectedVersion ?: it.resourceVersion,
                msesSummary = summary,
                coverageSummary = coverage,
                languageMap = langMap.ifEmpty { it.languageMap },
                statusMessage = "Đã nạp $displayName (${indexed.tree.relativePaths.size}/${indexed.totalArchiveEntries} tệp): " +
                    "${coverage.playableHeroesCovered}/${coverage.playableHeroesTotal} tướng · ${indexed.tree.soundDatabinCount} bảng Âm thanh" +
                    if (summary != null) " · ${summary!!.recordCount} skin" else " (chọn từ điển Zstd để đọc danh sách skin)",
            )
        }
        indexed.tree.availableHeroIds.take(3).forEach { ensureHeroSkinsLoaded(it) }
    }

    fun importSafFolder(
        rootName: String,
        scannedFiles: Map<String, Uri>,
        readUri: suspend (Uri) -> ByteArray,
    ) = launchBusy {
        val (resolved, normalizedMap) = ModStudioRepository.resolveResourcePaths(rootName, scannedFiles.keys)
        val relToUri = normalizedMap.mapValues { (_, orig) -> scannedFiles.getValue(orig) }
        var summary = _state.value.msesSummary
        val dict = _state.value.dictBytes
        val heroUri = relToUri[ResolvedResourceTree.HERO_SKIN_REL]
        if (heroUri != null && dict != null) {
            runCatching {
                summary = repository.inspectHeroSkinBytes("heroSkin.bytes", readUri(heroUri), dict)
            }
        }
        val langMap = repository.loadLanguageMap(
            readResource = { rel -> relToUri[rel]?.let { readUri(it) } },
            dictionaryBytes = dict,
            filterKeys = neededLanguageKeys(summary),
        )
        val coverage = repository.computeCoverageSummary(resolved.relativePaths, scannedFiles.size, summary, langMap)
        _state.update {
            it.copy(
                indexedZip = null,
                folderTree = resolved,
                folderUriByRelPath = relToUri,
                resourceVersion = resolved.detectedVersion ?: it.resourceVersion,
                msesSummary = summary,
                coverageSummary = coverage,
                languageMap = langMap.ifEmpty { it.languageMap },
                statusMessage = "Đã quét thư mục $rootName: ${coverage.playableHeroesCovered}/${coverage.playableHeroesTotal} tướng, ${resolved.soundDatabinCount} bảng Âm thanh" +
                    if (langMap.isNotEmpty()) " · ${langMap.size} tên tiếng Việt" else "",
            )
        }
        resolved.availableHeroIds.take(3).forEach { ensureHeroSkinsLoaded(it) }
    }

    fun importDictionary(displayName: String, bytes: ByteArray, readUri: suspend (Uri) -> ByteArray) = launchBusy {
        repository.saveDictionary(displayName, bytes)
        var summary = _state.value.msesSummary
        val current = _state.value
        val heroBytes = readActiveResource(current, ResolvedResourceTree.HERO_SKIN_REL, readUri)
        if (heroBytes != null) {
            summary = repository.inspectHeroSkinBytes("heroSkin.bytes", heroBytes, bytes)
        }
        val langMap = repository.loadLanguageMap(
            readResource = { rel -> readActiveResource(current, rel, readUri) },
            dictionaryBytes = bytes,
            filterKeys = neededLanguageKeys(summary),
        )
        val coverage = if (current.allAvailableRelativePaths.isNotEmpty()) {
            repository.computeCoverageSummary(
                current.allAvailableRelativePaths,
                current.indexedZip?.totalArchiveEntries ?: current.allAvailableRelativePaths.size,
                summary,
                langMap,
            )
        } else {
            current.coverageSummary
        }
        _state.update {
            it.copy(
                dictName = displayName,
                dictBytes = bytes,
                msesSummary = summary,
                coverageSummary = coverage,
                languageMap = langMap.ifEmpty { it.languageMap },
                statusMessage = if (summary != null) {
                    "Đã nạp từ điển $displayName: đọc ${summary.recordCount} skin (${summary.heroCount} tướng)" +
                        if (langMap.isNotEmpty()) " · ${langMap.size} tên tiếng Việt ✓" else "."
                } else {
                    "Đã lưu từ điển $displayName (${bytes.size} B)."
                },
            )
        }
    }

    fun importManualFile(relativePath: String, displayName: String, bytes: ByteArray) = launchBusy {
        val updated = _state.value.manualFiles + (relativePath to bytes)
        var summary = _state.value.msesSummary
        if (relativePath == ResolvedResourceTree.HERO_SKIN_REL) {
            summary = repository.inspectHeroSkinBytes(displayName, bytes, _state.value.dictBytes)
        }
        val current = _state.value
        val allPaths = current.activeTree?.relativePaths.orEmpty() + updated.keys
        val coverage = repository.computeCoverageSummary(
            allPaths,
            current.indexedZip?.totalArchiveEntries ?: allPaths.size,
            summary,
            current.languageMap,
        )
        _state.update {
            it.copy(
                manualFiles = updated,
                msesSummary = summary,
                coverageSummary = coverage,
                statusMessage = "Đã nạp $displayName → $relativePath",
            )
        }
    }

    fun inspectSkinResources(
        heroId: Int,
        skinId: Int,
        heroName: String,
        skinName: String,
        readUri: suspend (Uri) -> ByteArray,
    ) = launchBusy {
        val current = _state.value
        val profile = repository.profileSkinResources(
            heroId = heroId,
            skinId = skinId,
            heroName = heroName,
            skinName = skinName,
            resourceVersion = current.resourceVersion.ifBlank { "1.64.1" },
            msesSummary = current.msesSummary,
            availableRelativePaths = current.allAvailableRelativePaths,
            readResource = { rel -> readActiveResource(current, rel, readUri) },
            dictionaryBytes = current.dictBytes,
        )
        _state.update { it.copy(activeSkinProfile = profile) }
    }

    fun prepareHeroRawExport(
        heroId: Int,
        skinId: Int?,
        readUri: suspend (Uri) -> ByteArray,
        onReady: (ExportedRawResourcePack) -> Unit,
    ) = launchBusy {
        val current = _state.value
        val exported = repository.exportHeroRawResources(
            heroId = heroId,
            skinId = skinId,
            resourceVersion = current.resourceVersion.ifBlank { "1.64.1" },
            profile = current.activeSkinProfile?.takeIf { it.heroId == heroId },
            availableRelativePaths = current.allAvailableRelativePaths,
            readResource = { rel -> readActiveResource(current, rel, readUri) },
        )
        _state.update {
            it.copy(
                lastRawExport = exported,
                statusMessage = "Đã đóng gói ${exported.fileCount} tệp tài nguyên gốc (${exported.outputZip.fileName}).",
            )
        }
        onReady(exported)
    }

    fun prepareAllResourcesExport(
        readUri: suspend (Uri) -> ByteArray,
        onReady: (ExportedRawResourcePack) -> Unit,
    ) = launchBusy {
        val current = _state.value
        val allPaths = current.allAvailableRelativePaths
        if (allPaths.isEmpty()) throw IllegalStateException("Chưa có tài nguyên nào được trích xuất để xuất.")
        val exported = repository.exportAllExtractedResources(
            resourceVersion = current.resourceVersion.ifBlank { "1.64.1" },
            coverageSummary = current.coverageSummary,
            availableRelativePaths = allPaths,
            readResource = { rel -> readActiveResource(current, rel, readUri) },
        )
        _state.update {
            it.copy(
                lastRawExport = exported,
                statusMessage = "Đã chuẩn bị gói trọn bộ ${exported.fileCount} tệp tài nguyên game (${exported.outputZip.fileName}).",
            )
        }
        onReady(exported)
    }

    suspend fun readRawExportBytes(): ByteArray? {
        val file = _state.value.lastRawExport?.outputZip?.toFile() ?: return null
        return repository.readBuiltZipBytes(file)
    }

    fun clearSources() = launchBusy {
        repository.clearPersistedSources()
        _state.update {
            it.copy(
                indexedZip = null,
                folderTree = null,
                folderUriByRelPath = emptyMap(),
                manualFiles = emptyMap(),
                dictName = null,
                dictBytes = null,
                msesSummary = null,
                coverageSummary = null,
                activeSkinProfile = null,
                lastRawExport = null,
                languageMap = emptyMap(),
                queuedTasks = emptyList(),
                buildResult = null,
                statusMessage = "Đã xóa nguồn tài nguyên đã nạp.",
            )
        }
    }

    fun toggleQueuedSkin(sourceSkinId: Int, targetSkinId: Int) {
        _state.update { current ->
            val exists = current.queuedTasks.any { it.sourceSkinId == sourceSkinId && it.targetSkinId == targetSkinId }
            if (exists) {
                current.copy(
                    queuedTasks = current.queuedTasks.filterNot { it.sourceSkinId == sourceSkinId && it.targetSkinId == targetSkinId },
                    errorMessage = null,
                )
            } else {
                val task = runCatching { SkinTransformTask(sourceSkinId, targetSkinId) }.getOrElse { err ->
                    return@update current.copy(errorMessage = err.message)
                }
                val heroName = AovHeroDirectory.displayName(task.heroId, current.languageMap)
                current.copy(
                    queuedTasks = current.queuedTasks.filterNot { it.sourceSkinId == sourceSkinId } + task,
                    errorMessage = null,
                    statusMessage = "Đã thêm $heroName (${task.sourceSkinId} → ${task.targetSkinId}) vào hàng đợi.",
                )
            }
        }
        ensureHeroSkinsLoaded(targetSkinId / 100)
    }

    fun removeQueuedTask(task: SkinTransformTask) {
        _state.update { it.copy(queuedTasks = it.queuedTasks.filterNot { item -> item == task }) }
    }

    fun buildPack(
        fallbackSourceSkinId: Int?,
        fallbackTargetSkinId: Int?,
        readUri: suspend (Uri) -> ByteArray,
        overlay: StudioOverlay? = null,
        includeRestore: Boolean = false,
        dependencyBindings: List<SkinDependencyBinding> = emptyList(),
    ) = launchBusy {
        val current = _state.value
        val tasks = if (current.queuedTasks.isNotEmpty()) {
            current.queuedTasks
        } else {
            val src = fallbackSourceSkinId ?: throw IllegalArgumentException("Chưa chọn Skin gốc")
            val dst = fallbackTargetSkinId ?: throw IllegalArgumentException("Chưa chọn Skin đích")
            listOf(SkinTransformTask(src, dst))
        }
        val format = if (current.includeManifest) {
            ModPackExportFormat.VERSIONED_WITH_MANIFEST
        } else {
            ModPackExportFormat.RAW_RESOURCES_ONLY
        }
        val result = repository.buildModPack(
            title = current.packTitle,
            resourceVersion = current.resourceVersion.ifBlank { "1.64.1" },
            tasks = tasks,
            readResource = { rel -> readActiveResource(current, rel, readUri) },
            dictionaryBytes = current.dictBytes,
            exportFormat = format,
            overlay = overlay,
            extraDirectory = current.extraDirectory.ifBlank { "2019.V2" },
            includeRestore = includeRestore,
            availableSourcePaths = current.allAvailableRelativePaths,
            baselineVersion = current.activeTree?.detectedVersion,
            dependencyBindings = dependencyBindings,
        )
        _state.update {
            it.copy(
                buildResult = result,
                statusMessage = "Đã tạo gói ${result.builtPackage.outputZip.fileName} (${result.diffs.size} thay đổi trường).",
            )
        }
    }

    fun buildTexturePack(overlay: StudioOverlay.Archive, openBaseline: () -> InputStream) = launchBusy {
        _state.update { it.copy(texturePackage = null) }
        val built = repository.buildTextureOverlay(overlay, openBaseline)
        _state.update { it.copy(texturePackage = built, statusMessage = "Đã tạo ZIP overlay Texture2D.") }
    }

    fun clearTexturePackage() = _state.update { it.copy(texturePackage = null) }

    fun inspectModZip(
        displayName: String,
        openChannel: (() -> Pair<Closeable, SeekableByteChannel>?)? = null,
        openStream: () -> InputStream,
    ) = launchBusy {
        val current = _state.value
        val report = repository.inspectArchiveStream(
            displayName = displayName,
            openChannel = openChannel,
            openStream = openStream,
            resourceVersion = current.resourceVersion.ifBlank { "1.64.1" },
            extraDirectory = current.extraDirectory.ifBlank { "2019.V2" },
        )
        _state.update { it.copy(inspectionReport = report) }
    }

    private suspend fun readActiveResource(
        current: ModStudioUiState,
        rel: String,
        readUri: suspend (Uri) -> ByteArray,
    ): ByteArray? = current.manualFiles[rel]
        ?: current.indexedZip?.let { repository.readEntryFromResourcesZip(it, rel) }
        ?: current.folderUriByRelPath[rel]?.let { readUri(it) }

    private fun launchBusy(block: suspend () -> Unit) {
        scope.launch {
            _state.update { it.copy(busy = true, errorMessage = null) }
            runCatching { block() }
                .onFailure { err ->
                    _state.update { it.copy(errorMessage = err.message ?: "Thao tác thất bại") }
                }
            _state.update { it.copy(busy = false) }
        }
    }
}
