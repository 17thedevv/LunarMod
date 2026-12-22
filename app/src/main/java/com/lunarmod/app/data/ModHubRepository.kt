package com.lunarmod.app.data

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import com.lunarmod.resourcekit.ModPackExportFormat
import com.lunarmod.resourcekit.ModPackMerger
import com.lunarmod.resourcekit.ModPackageInspectionReport
import com.lunarmod.resourcekit.ModPackageInspector
import com.lunarmod.resourcekit.OriginalRestorePackBuilder
import com.lunarmod.resourcekit.ResourceFormatException
import com.lunarmod.resourcekit.RestorePackResult
import com.lunarmod.resourcekit.SevenZipGameResourcesExtractor
import com.lunarmod.resourcekit.VersionedSkinMapping
import com.lunarmod.resourcekit.StudioCatalog
import com.lunarmod.resourcekit.VerifiedModFile
import com.lunarmod.resourcekit.VerifiedModPayload
import com.lunarmod.visual.OfficialPreviewRepository
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.channels.SeekableByteChannel
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class VaultPackEntry(
    val id: String,
    val title: String,
    val fileName: String,
    val sha256: String,
    val sizeBytes: Long,
    val resourceVersion: String,
    val heroIds: List<Int>,
    val skinMappings: List<VersionedSkinMapping>,
    val entryCount: Int,
    val sourceLabel: String,
    val addedAtEpochMs: Long,
    val isMixedPack: Boolean = false,
    val restoreForSha256: String? = null,
)

data class RemoteCatalogPack(
    val id: String,
    val title: String,
    val heroId: Int,
    val sourceSkinId: Int = 0,
    val targetSkinId: Int = 0,
    val resourceVersion: String = "1.64.1",
    val downloadUrl: String,
    val sha256: String,
    val sizeBytes: Long = 0L,
    val previewUrl: String? = null,
    val tags: List<String> = emptyList(),
)

data class RemoteCatalogFeed(
    val schemaVersion: Int = 1,
    val catalogName: String = "Kho gói trực tuyến",
    val updatedAt: String = "",
    val packs: List<RemoteCatalogPack> = emptyList(),
)

data class VaultMixResult(
    val entry: VaultPackEntry,
    val mergedPackCount: Int,
    val mergedHeroSkinRecordIds: List<Int>,
    val warnings: List<String>,
)

/**
 * End-user pack vault, verified Remote Catalog feed client, Custom Pack mixer, and external ZIP
 * inspector for LunarMod (`:app`). Never decrypts protected archives or writes to game folders.
 */
class ModHubRepository(
    private val vaultRoot: File,
    private val cacheRoot: File,
) {
    private val packsDir: File get() = File(vaultRoot, "packs")
    private val indexFile: File get() = File(vaultRoot, "vault-index.json")
    private val feedUrlFile: File get() = File(vaultRoot, "feed-url.txt")
    private val feedCacheFile: File get() = File(vaultRoot, "feed-cache.json")
    private val optionalDictFile: File get() = File(vaultRoot, "optional-zstd-dict.bin")
    private val optionalDictNameFile: File get() = File(vaultRoot, "optional-zstd-dict.name")

    val officialPreviews: OfficialPreviewRepository by lazy {
        OfficialPreviewRepository(File(cacheRoot, "visual-previews"))
    }

    private val gson: Gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
    private val vaultListType = object : TypeToken<List<VaultPackEntry>>() {}.type
    private val vaultLock = Any()

    suspend fun loadVaultPacks(): List<VaultPackEntry> = withContext(Dispatchers.IO) {
        readIndexLocked()
            .filter { File(packsDir, it.fileName).isFile }
            .sortedByDescending { it.addedAtEpochMs }
    }

    suspend fun loadSavedFeedUrl(): String = withContext(Dispatchers.IO) {
        if (!feedUrlFile.isFile) "" else runCatching { feedUrlFile.readText(Charsets.UTF_8).trim() }.getOrDefault("")
    }

    suspend fun loadCachedFeed(): RemoteCatalogFeed? = withContext(Dispatchers.IO) {
        if (!feedCacheFile.isFile) return@withContext null
        runCatching { parseRemoteCatalogJson(feedCacheFile.readText(Charsets.UTF_8)) }.getOrNull()
    }

    suspend fun loadOptionalDictionary(): Pair<String, ByteArray>? = withContext(Dispatchers.IO) {
        if (!optionalDictFile.isFile) return@withContext null
        val name = if (optionalDictNameFile.isFile) {
            optionalDictNameFile.readText(Charsets.UTF_8).trim().ifBlank { "zstd_dict.bin" }
        } else {
            "zstd_dict.bin"
        }
        name to optionalDictFile.readBytes()
    }

    suspend fun saveOptionalDictionary(displayName: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        if (bytes.isEmpty() || bytes.size > MAX_DICT_BYTES) {
            throw ResourceFormatException("Từ điển Zstd không hợp lệ (tối đa 2 MiB).")
        }
        vaultRoot.mkdirs()
        optionalDictFile.writeBytes(bytes)
        optionalDictNameFile.writeText(displayName, Charsets.UTF_8)
    }

    suspend fun clearOptionalDictionary() = withContext(Dispatchers.IO) {
        optionalDictFile.delete()
        optionalDictNameFile.delete()
    }

    suspend fun fetchRemoteFeed(rawUrl: String): RemoteCatalogFeed = withContext(Dispatchers.IO) {
        val cleanUrl = rawUrl.trim()
        validateRemoteUrl(cleanUrl)
        val jsonBytes = downloadBytesBounded(cleanUrl, MAX_FEED_JSON_BYTES)
        val jsonText = jsonBytes.toString(Charsets.UTF_8)
        val parsed = parseRemoteCatalogJson(jsonText)
        vaultRoot.mkdirs()
        feedUrlFile.writeText(cleanUrl, Charsets.UTF_8)
        feedCacheFile.writeText(jsonText, Charsets.UTF_8)
        parsed
    }

    suspend fun clearRemoteFeed() = withContext(Dispatchers.IO) {
        feedUrlFile.delete()
        feedCacheFile.delete()
    }

    suspend fun downloadRemotePackToVault(pack: RemoteCatalogPack): VaultPackEntry = withContext(Dispatchers.IO) {
        val cleanUrl = pack.downloadUrl.trim()
        validateRemoteUrl(cleanUrl)
        val expectedHash = pack.sha256.trim().lowercase()
        if (!SHA256_REGEX.matches(expectedHash)) {
            throw ResourceFormatException("Gói \"${pack.title}\" thiếu mã kiểm tra SHA-256 hợp lệ; đã chặn tải để bảo mật.")
        }

        cacheRoot.mkdirs()
        val tempFile = File(cacheRoot, "remote-${UUID.randomUUID()}.zip")
        try {
            val actualHash = downloadFileWithSha256(cleanUrl, tempFile, MAX_VAULT_PACK_BYTES)
            if (actualHash != expectedHash) {
                throw ResourceFormatException(
                    "Sai mã SHA-256 khi tải \"${pack.title}\" (nhận ${actualHash.take(12)}…, mong đợi ${expectedHash.take(12)}…). Đã hủy gói.",
                )
            }
            importVerifiedZipFileLocked(
                sourceFile = tempFile,
                displayName = "${pack.id.ifBlank { "remote-pack" }}.zip",
                customTitle = pack.title,
                sourceLabel = "Kho trực tuyến",
                fallbackHeroId = pack.heroId.takeIf { it > 0 },
                fallbackVersion = pack.resourceVersion.ifBlank { "1.64.1" },
                isMixedPack = false,
            )
        } finally {
            tempFile.delete()
        }
    }

    suspend fun importZipToVault(
        displayName: String,
        openStream: () -> InputStream,
        sourceLabel: String = "Nhập từ máy",
        customTitle: String? = null,
    ): VaultPackEntry = withContext(Dispatchers.IO) {
        cacheRoot.mkdirs()
        val tempFile = File(cacheRoot, "import-${UUID.randomUUID()}.zip")
        try {
            openStream().use { input ->
                tempFile.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_VAULT_PACK_BYTES) {
                            throw ResourceFormatException("Tệp ZIP vượt quá giới hạn 256 MiB cho Kho gói.")
                        }
                        output.write(buffer, 0, n)
                    }
                }
            }
            importVerifiedZipFileLocked(
                sourceFile = tempFile,
                displayName = displayName,
                customTitle = customTitle,
                sourceLabel = sourceLabel,
                fallbackHeroId = null,
                fallbackVersion = "1.64.1",
                isMixedPack = false,
            )
        } finally {
            tempFile.delete()
        }
    }

    suspend fun importStudioCatalog(catalogBytes: ByteArray, openSibling: (String) -> InputStream): List<VaultPackEntry> =
        withContext(Dispatchers.IO) {
            val catalog = StudioCatalog.decode(catalogBytes)
            require(catalog.packs.sumOf { it.sizeBytes } <= 2 * MAX_VAULT_PACK_BYTES) { "Bộ gói Studio quá lớn." }
            val scratch = File(cacheRoot, "studio-import-${UUID.randomUUID()}").apply { mkdirs() }
            try {
                for ((index, pack) in catalog.packs.withIndex()) {
                    val file = File(scratch, pack.fileName)
                    openSibling(pack.fileName).use { input ->
                        file.outputStream().use { out -> VerifiedModPayload.copyBounded(input, out, pack.sizeBytes) }
                    }
                    require(file.length() == pack.sizeBytes && sha256File(file) == pack.sha256.lowercase()) {
                        "Dung lượng hoặc SHA-256 không khớp catalog: ${pack.fileName}"
                    }
                    val validation = File(scratch, "verified-$index").apply { mkdir() }
                    val report = ModPackageInspector.inspectZip(file.toPath(), pack.resourceVersion)
                    VerifiedModPayload.unpack(file.toPath(), validation.toPath(), pack.resourceVersion, extraDirectory(report))
                    validation.deleteRecursively()
                }

                synchronized(vaultLock) {
                    val oldIndex = readIndexLocked()
                    val hashes = catalog.packs.associate { it.id to it.sha256.lowercase() }
                    val entries = oldIndex.toMutableList()
                    val newFiles = mutableListOf<File>()
                    try {
                        for (pack in catalog.packs) {
                            val sha = hashes.getValue(pack.id)
                            val existing = entries.firstOrNull { it.sha256 == sha && File(packsDir, it.fileName).isFile }
                            val source = File(scratch, pack.fileName)
                            val report = ModPackageInspector.inspectZip(source.toPath(), pack.resourceVersion)
                            val id = existing?.id ?: "pack-${UUID.randomUUID()}"
                            val fileName = existing?.fileName ?: "$id.zip"
                            if (existing == null) {
                                packsDir.mkdirs()
                                val dest = File(packsDir, fileName).also(newFiles::add)
                                source.copyTo(dest)
                            }
                            entries.removeAll { it.sha256 == sha }
                            entries.add(0, VaultPackEntry(
                                id, pack.title, fileName, sha, pack.sizeBytes, pack.resourceVersion, pack.heroIds,
                                report.manifest?.skinMappings.orEmpty(), report.entries.size, "Catalog LunarMod Studio",
                                System.currentTimeMillis(), restoreForSha256 = pack.restoreFor?.let(hashes::getValue),
                            ))
                        }
                        writeIndexLocked(entries)
                    } catch (failure: Exception) {
                        newFiles.forEach { it.delete() }
                        throw failure
                    }
                    entries.filter { it.sha256 in hashes.values }
                }
            } finally {
                scratch.deleteRecursively()
            }
        }

    internal fun vaultArchiveFile(entry: VaultPackEntry): File = File(packsDir, entry.fileName)

    internal fun stageVaultPayload(entry: VaultPackEntry, destination: File): List<VerifiedModFile> {
        val archive = File(packsDir, entry.fileName)
        require(archive.isFile && archive.length() == entry.sizeBytes && sha256File(archive) == entry.sha256) {
            "Tệp trong Kho đã thay đổi: ${entry.title}"
        }
        val report = ModPackageInspector.inspectZip(archive.toPath(), entry.resourceVersion)
        return VerifiedModPayload.unpack(archive.toPath(), destination.toPath(), entry.resourceVersion, extraDirectory(report))
    }

    private fun extraDirectory(report: ModPackageInspectionReport): String =
        report.manifest?.extraDirectory ?: report.entries.map { it.archivePath }
            .filter { it.startsWith("Extra/") }.map { it.split('/', limit = 3)[1] }.distinct().singleOrNull() ?: "2019.V2"

    suspend fun inspectExternalArchive(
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

    suspend fun mixVaultPacks(
        packIds: List<String>,
        title: String,
        exportFormat: ModPackExportFormat = ModPackExportFormat.VERSIONED_WITH_MANIFEST,
        dictionaryBytes: ByteArray? = null,
    ): VaultMixResult = withContext(Dispatchers.IO) {
        if (packIds.size < 2) {
            throw ResourceFormatException("Hãy chọn ít nhất 2 gói trong Kho để trộn thành Gói Mix.")
        }
        val current = readIndexLocked().associateBy { it.id }
        val selectedEntries = packIds.map { id ->
            current[id] ?: throw ResourceFormatException("Không tìm thấy gói $id trong Kho.")
        }
        require(selectedEntries.none { it.restoreForSha256 != null }) { "Gói khôi phục Studio không dùng để trộn mod." }
        val inputPaths = selectedEntries.map { entry ->
            val f = File(packsDir, entry.fileName)
            if (!f.isFile) throw ResourceFormatException("Tệp dữ liệu của gói \"${entry.title}\" không còn trên máy.")
            f.toPath()
        }
        val effectiveVersion = selectedEntries.first().resourceVersion.ifBlank { "1.64.1" }
        val effectiveTitle = title.trim().ifBlank { "Gói Mix (${selectedEntries.size} gói)" }

        cacheRoot.mkdirs()
        val tempOut = File(cacheRoot, "mix-${UUID.randomUUID()}.zip")
        try {
            val merged = ModPackMerger.mergePacks(
                inputZips = inputPaths,
                outputZip = tempOut.toPath(),
                title = effectiveTitle,
                defaultResourceVersion = effectiveVersion,
                dictionary = dictionaryBytes,
                exportFormat = exportFormat,
            )
            val savedEntry = importVerifiedZipFileLocked(
                sourceFile = tempOut,
                displayName = "lunarmod-mix-${selectedEntries.size}packs-$effectiveVersion.zip",
                customTitle = effectiveTitle,
                sourceLabel = "Trộn ${selectedEntries.size} gói",
                fallbackHeroId = null,
                fallbackVersion = effectiveVersion,
                isMixedPack = true,
            )
            VaultMixResult(
                entry = savedEntry,
                mergedPackCount = merged.mergedPackCount,
                mergedHeroSkinRecordIds = merged.mergedHeroSkinRecordIds,
                warnings = merged.warnings,
            )
        } finally {
            tempOut.delete()
        }
    }

    suspend fun deleteVaultPack(packId: String): List<VaultPackEntry> = withContext(Dispatchers.IO) {
        synchronized(vaultLock) {
            val list = readIndexLocked().toMutableList()
            val removed = list.firstOrNull { it.id == packId }
            if (removed != null) {
                list.removeAll { it.id == packId }
                writeIndexLocked(list)
                File(packsDir, removed.fileName).delete()
            }
            list.filter { File(packsDir, it.fileName).isFile }.sortedByDescending { it.addedAtEpochMs }
        }
    }

    suspend fun readVaultPackBytes(packId: String): ByteArray = withContext(Dispatchers.IO) {
        val entry = readIndexLocked().firstOrNull { it.id == packId }
            ?: throw ResourceFormatException("Không tìm thấy gói trong Kho.")
        val file = File(packsDir, entry.fileName)
        if (!file.isFile) throw ResourceFormatException("Tệp ZIP không tồn tại trên thiết bị.")
        Files.readAllBytes(file.toPath())
    }

    suspend fun vaultPackFileName(packId: String): String = withContext(Dispatchers.IO) {
        val entry = readIndexLocked().firstOrNull { it.id == packId } ?: return@withContext "lunarmod-pack.zip"
        val slug = entry.title
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(40)
            .ifBlank { "lunarmod-pack" }
        "$slug-${entry.resourceVersion}.zip"
    }

    suspend fun buildHeroRestorePack(
        versionName: String,
        apkFiles: List<File>,
        heroIds: Set<Int>,
        includeManifest: Boolean,
    ): RestorePackResult = withContext(Dispatchers.IO) {
        val apk = findGameResourcesApk(apkFiles)
        val version = Regex("""\d+\.\d+\.\d+""").find(versionName)?.value ?: "1.64.1"
        val restoreDir = File(vaultRoot, "restore").apply { mkdirs() }
        val outZip = File(restoreDir, "lunarmod-restore-${heroIds.size}heroes-$version.zip").toPath()
        val format = if (includeManifest) ModPackExportFormat.VERSIONED_WITH_MANIFEST else ModPackExportFormat.RAW_RESOURCES_ONLY
        OriginalRestorePackBuilder.buildHeroRestorePackFromApk(
            apkPath = apk.toPath(),
            resourceVersion = version,
            heroIds = heroIds,
            outputZip = outZip,
            exportFormat = format,
        )
    }

    suspend fun buildFullRestorePack(
        versionName: String,
        apkFiles: List<File>,
        includeLuaPackages: Boolean,
        includeManifest: Boolean,
    ): RestorePackResult = withContext(Dispatchers.IO) {
        val apk = findGameResourcesApk(apkFiles)
        val version = Regex("""\d+\.\d+\.\d+""").find(versionName)?.value ?: "1.64.1"
        val restoreDir = File(vaultRoot, "restore").apply { mkdirs() }
        val outZip = File(restoreDir, "lunarmod-restore-full-$version.zip").toPath()
        val format = if (includeManifest) ModPackExportFormat.VERSIONED_WITH_MANIFEST else ModPackExportFormat.RAW_RESOURCES_ONLY
        OriginalRestorePackBuilder.buildFullMetadataRestorePackFromApk(
            apkPath = apk.toPath(),
            resourceVersion = version,
            outputZip = outZip,
            includeLuaPackages = includeLuaPackages,
            exportFormat = format,
        )
    }

    suspend fun buildSmartRestoreFromReport(
        versionName: String,
        apkFiles: List<File>,
        modReport: ModPackageInspectionReport,
        includeManifest: Boolean,
    ): RestorePackResult = withContext(Dispatchers.IO) {
        val apk = findGameResourcesApk(apkFiles)
        val version = Regex("""\d+\.\d+\.\d+""").find(versionName)?.value ?: "1.64.1"
        val restoreDir = File(vaultRoot, "restore").apply { mkdirs() }
        val slug = modReport.archiveName.removeSuffix(".zip")
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(32)
            .ifBlank { "mod" }
        val outZip = File(restoreDir, "lunarmod-restore-from-$slug-$version.zip").toPath()
        val format = if (includeManifest) ModPackExportFormat.VERSIONED_WITH_MANIFEST else ModPackExportFormat.RAW_RESOURCES_ONLY
        OriginalRestorePackBuilder.buildSmartRestoreFromModReport(
            apkPath = apk.toPath(),
            resourceVersion = version,
            modReport = modReport,
            outputZip = outZip,
            exportFormat = format,
        )
    }

    suspend fun readRestorePackBytes(result: RestorePackResult): ByteArray = withContext(Dispatchers.IO) {
        Files.readAllBytes(result.outputZip)
    }

    suspend fun saveRestorePackToVault(result: RestorePackResult): VaultPackEntry = withContext(Dispatchers.IO) {
        val file = result.outputZip.toFile()
        if (!file.isFile) throw ResourceFormatException("Tệp gói Khôi phục không còn trên máy.")
        importVerifiedZipFileLocked(
            sourceFile = file,
            displayName = file.name,
            customTitle = "Khôi phục: ${result.modeLabel}",
            sourceLabel = "Khôi phục gốc từ APK",
            fallbackHeroId = result.coveredHeroIds.firstOrNull(),
            fallbackVersion = result.resourceVersion,
            isMixedPack = false,
        )
    }

    private fun findGameResourcesApk(apkFiles: List<File>): File {
        var lastError: Throwable? = null
        for (apk in apkFiles.sortedByDescending { it.length() }) {
            if (!apk.isFile || !apk.canRead()) continue
            val check = runCatching { SevenZipGameResourcesExtractor.inspectPublicApkIndex(apk.toPath()) }
            if (check.isSuccess) return apk
            lastError = check.exceptionOrNull()
        }
        throw ResourceFormatException(
            "Không tìm thấy dữ liệu gốc (assets/game_resources.png) trong APK Liên Quân trên máy: ${lastError?.message ?: "chưa cài đủ split APK"}",
        )
    }

    private fun importVerifiedZipFileLocked(
        sourceFile: File,
        displayName: String,
        customTitle: String?,
        sourceLabel: String,
        fallbackHeroId: Int?,
        fallbackVersion: String,
        isMixedPack: Boolean,
    ): VaultPackEntry = synchronized(vaultLock) {
        val report = ModPackageInspector.inspectZip(sourceFile.toPath(), fallbackVersion)
        if (report.encryptedEntryCount > 0) {
            throw ResourceFormatException(
                "Gói \"$displayName\" có ${report.encryptedEntryCount} tệp mã hóa — LunarMod không bẻ khóa và chặn nhập vào Kho.",
            )
        }
        if (!report.isSafeToExtract) {
            throw ResourceFormatException(
                "Gói \"$displayName\" không vượt qua kiểm tra an toàn: ${report.safetyIssues.joinToString("; ")}",
            )
        }
        if (report.entries.isEmpty()) {
            throw ResourceFormatException("Tệp ZIP \"$displayName\" rỗng.")
        }

        val sha256 = sha256File(sourceFile)
        val sizeBytes = sourceFile.length()
        val existing = readIndexLocked().toMutableList()
        val duplicate = existing.firstOrNull { it.sha256.equals(sha256, ignoreCase = true) }
        if (duplicate != null && File(packsDir, duplicate.fileName).isFile) {
            return@synchronized duplicate
        }

        val heroIds = LinkedHashSet<Int>()
        report.manifest?.heroIds?.forEach(heroIds::add)
        report.manifest?.heroId?.let(heroIds::add)
        report.detectedHeroIds.forEach(heroIds::add)
        report.manifest?.skinMappings?.forEach { heroIds.add(it.heroId) }
        fallbackHeroId?.let(heroIds::add)

        val detectedPathVersion = report.entries
            .mapNotNull { entry ->
                if (!entry.archivePath.startsWith("Resources/")) null
                else entry.archivePath.split('/', limit = 3).getOrNull(1)
                    ?.takeIf { Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:\.[0-9]+)?""").matches(it) }
            }
            .distinct()
            .singleOrNull()
        val effectiveVersion = report.manifest?.resourceVersion?.takeIf { it.isNotBlank() }
            ?: detectedPathVersion
            ?: fallbackVersion
        val effectiveTitle = customTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: report.manifest?.title?.takeIf { it.isNotBlank() }
            ?: displayName.removeSuffix(".zip")

        val id = "pack-${UUID.randomUUID().toString().take(8)}"
        val storedFileName = "$id.zip"
        packsDir.mkdirs()
        val destFile = File(packsDir, storedFileName)
        sourceFile.copyTo(destFile, overwrite = true)

        val newEntry = VaultPackEntry(
            id = id,
            title = effectiveTitle,
            fileName = storedFileName,
            sha256 = sha256,
            sizeBytes = sizeBytes,
            resourceVersion = effectiveVersion,
            heroIds = heroIds.sorted(),
            skinMappings = report.manifest?.skinMappings.orEmpty(),
            entryCount = report.entries.size,
            sourceLabel = sourceLabel,
            addedAtEpochMs = System.currentTimeMillis(),
            isMixedPack = isMixedPack,
        )
        existing.removeAll { it.sha256.equals(sha256, ignoreCase = true) }
        existing.add(0, newEntry)
        writeIndexLocked(existing)
        newEntry
    }

    private fun readIndexLocked(): List<VaultPackEntry> {
        if (!indexFile.isFile) return emptyList()
        return runCatching {
            gson.fromJson<List<VaultPackEntry>>(indexFile.readText(Charsets.UTF_8), vaultListType).orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun writeIndexLocked(entries: List<VaultPackEntry>) {
        vaultRoot.mkdirs()
        val tmp = File(vaultRoot, ".vault-index-${UUID.randomUUID()}.tmp")
        try {
            tmp.writeText(gson.toJson(entries), Charsets.UTF_8)
            if (!tmp.renameTo(indexFile)) {
                tmp.copyTo(indexFile, overwrite = true)
                tmp.delete()
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun openValidatedConnection(urlString: String): HttpURLConnection {
        var currentUrl = urlString
        repeat(MAX_REDIRECTS + 1) {
            validateRemoteUrl(currentUrl)
            val conn = (URI(currentUrl).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 25_000
                setRequestProperty("User-Agent", "LunarMod/1.0 (Android)")
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw ResourceFormatException("Chuyển hướng HTTP không hợp lệ.")
                currentUrl = URI(currentUrl).resolve(loc).toString()
            } else {
                if (code != HttpURLConnection.HTTP_OK) {
                    conn.disconnect()
                    throw ResourceFormatException("Máy chủ phản hồi mã lỗi HTTP $code.")
                }
                return conn
            }
        }
        throw ResourceFormatException("Quá nhiều lần chuyển hướng HTTP.")
    }

    private fun downloadBytesBounded(urlString: String, maxBytes: Long): ByteArray {
        val conn = openValidatedConnection(urlString)
        try {
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) {
                        throw ResourceFormatException("Dữ liệu tải về vượt quá giới hạn an toàn.")
                    }
                    out.write(buf, 0, n)
                }
                return out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadFileWithSha256(urlString: String, destFile: File, maxBytes: Long): String {
        val conn = openValidatedConnection(urlString)
        try {
            val md = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                destFile.outputStream().use { output ->
                    val buf = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) {
                            throw ResourceFormatException("Gói tải về vượt quá giới hạn 256 MiB.")
                        }
                        md.update(buf, 0, n)
                        output.write(buf, 0, n)
                    }
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        } finally {
            conn.disconnect()
        }
    }

    private fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val MAX_FEED_JSON_BYTES = 4L * 1024L * 1024L
        private const val MAX_VAULT_PACK_BYTES = 256L * 1024L * 1024L
        private const val MAX_STREAM_INSPECT_BYTES = 1024L * 1024L * 1024L
        private const val MAX_DICT_BYTES = 2 * 1024 * 1024
        private const val MAX_REDIRECTS = 5
        private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")

        fun validateRemoteUrl(urlString: String) {
            val uri = runCatching { URI(urlString) }.getOrNull()
                ?: throw ResourceFormatException("URL không đúng định dạng.")
            val scheme = uri.scheme?.lowercase()
            val host = uri.host?.lowercase()
            val allowed = when (scheme) {
                "https" -> !host.isNullOrBlank()
                "http" -> host == "127.0.0.1" || host == "localhost"
                else -> false
            }
            if (!allowed) {
                throw ResourceFormatException("Chỉ chấp nhận đường dẫn HTTPS bảo mật (https://...).")
            }
        }

        fun parseRemoteCatalogJson(jsonText: String): RemoteCatalogFeed {
            val root: JsonElement = runCatching { JsonParser.parseString(jsonText) }.getOrElse { err ->
                throw ResourceFormatException("Tệp JSON kho không hợp lệ: ${err.message}", err)
            }
            return when {
                root.isJsonArray -> {
                    val packs = root.asJsonArray.mapNotNull { parsePackObject(it) }
                    RemoteCatalogFeed(schemaVersion = 1, catalogName = "Kho gói tùy chỉnh", packs = packs)
                }
                root.isJsonObject -> {
                    val obj = root.asJsonObject
                    if (obj.has("packs") && obj.get("packs").isJsonArray) {
                        val packs = obj.getAsJsonArray("packs").mapNotNull { parsePackObject(it) }
                        RemoteCatalogFeed(
                            schemaVersion = obj.optInt("schemaVersion", 1),
                            catalogName = obj.optString("catalogName", "Kho gói tùy chỉnh"),
                            updatedAt = obj.optString("updatedAt", ""),
                            packs = packs,
                        )
                    } else if (obj.has("downloadUrl")) {
                        val single = parsePackObject(obj)
                            ?: throw ResourceFormatException("Mục gói JSON thiếu trường bắt buộc (id/title/downloadUrl/sha256).")
                        RemoteCatalogFeed(schemaVersion = 1, catalogName = "Gói đơn lẻ", packs = listOf(single))
                    } else {
                        throw ResourceFormatException("JSON kho phải chứa mảng \"packs\" hoặc danh sách gói hợp lệ.")
                    }
                }
                else -> throw ResourceFormatException("JSON kho phải là đối tượng hoặc mảng.")
            }
        }

        private fun parsePackObject(el: JsonElement): RemoteCatalogPack? {
            if (!el.isJsonObject) return null
            val o = el.asJsonObject
            val id = o.optString("id", "").trim()
            val title = o.optString("title", "").trim()
            val downloadUrl = o.optString("downloadUrl", "").trim()
            val sha256 = o.optString("sha256", "").trim().lowercase()
            if (id.isEmpty() || title.isEmpty() || downloadUrl.isEmpty() || sha256.isEmpty()) return null
            val tags = if (o.has("tags") && o.get("tags").isJsonArray) {
                o.getAsJsonArray("tags").mapNotNull { runCatching { it.asString }.getOrNull() }
            } else {
                emptyList()
            }
            return RemoteCatalogPack(
                id = id,
                title = title,
                heroId = o.optInt("heroId", 0),
                sourceSkinId = o.optInt("sourceSkinId", 0),
                targetSkinId = o.optInt("targetSkinId", 0),
                resourceVersion = o.optString("resourceVersion", "1.64.1"),
                downloadUrl = downloadUrl,
                sha256 = sha256,
                sizeBytes = o.optLong("sizeBytes", 0L),
                previewUrl = o.optString("previewUrl", "").takeIf { it.isNotBlank() },
                tags = tags,
            )
        }

        private fun JsonObject.optString(key: String, default: String): String =
            if (has(key) && !get(key).isJsonNull) runCatching { get(key).asString }.getOrDefault(default) else default

        private fun JsonObject.optInt(key: String, default: Int): Int =
            if (has(key) && !get(key).isJsonNull) runCatching { get(key).asInt }.getOrDefault(default) else default

        private fun JsonObject.optLong(key: String, default: Long): Long =
            if (has(key) && !get(key).isJsonNull) runCatching { get(key).asLong }.getOrDefault(default) else default
    }
}
