package com.lunarmod.resourcekit

import com.google.gson.GsonBuilder
import com.google.gson.Strictness
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.channels.SeekableByteChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class ModResourceCategory {
    ASSET_BUNDLE,
    ASSET_REF,
    DATABIN,
    PREFAB_CHARACTER,
    AGES_ACTION,
    LANGUAGE,
    SOUND,
    SOUND_DLC,
    LUA_PACKAGE,
    MANIFEST,
    OTHER,
}

enum class ModArchiveFormat {
    LUNARMOD_VERSIONED_PACK,
    EXTERNAL_MOD_ZIP,
}

enum class ModPackExportFormat {
    /** Includes manifest.json with SHA-256 digests alongside Resources/<version>/... entries. */
    VERSIONED_WITH_MANIFEST,

    /** Exports only Resources/<version>/... (and Extra/<dlc>/...) without manifest.json. */
    RAW_RESOURCES_ONLY,
}

data class InspectedModEntry(
    val archivePath: String,
    val category: ModResourceCategory,
    val compressedBytes: Long,
    val uncompressedBytes: Long,
    val encrypted: Boolean,
    val projectedDestination: String,
)

data class VersionedModEntrySpec(
    val path: String,
    val category: String,
    val sizeBytes: Long,
    val sha256: String,
)

data class VersionedSkinMapping(
    val heroId: Int,
    val sourceSkinId: Int,
    val targetSkinId: Int,
)

data class VersionedModManifest(
    val schemaVersion: Int = 1,
    val title: String,
    val targetPackage: String = "com.garena.game.kgvn",
    val heroId: Int? = null,
    val heroIds: List<Int> = emptyList(),
    val skinMappings: List<VersionedSkinMapping> = emptyList(),
    val resourceVersion: String,
    val extraDirectory: String? = null,
    val provenance: String = "LunarMod resource build",
    val entries: List<VersionedModEntrySpec> = emptyList(),
    val generation: SkinGenerationManifest? = null,
)

data class ModPackageInspectionReport(
    val archiveName: String,
    val archiveBytes: Long,
    val format: ModArchiveFormat,
    val manifest: VersionedModManifest?,
    val entries: List<InspectedModEntry>,
    val encryptedEntryCount: Int,
    val totalUncompressedBytes: Long,
    val categoryCounts: Map<ModResourceCategory, Int>,
    val detectedHeroIds: List<Int>,
    val safetyIssues: List<String>,
) {
    val isSafeToExtract: Boolean get() = safetyIssues.isEmpty() && encryptedEntryCount == 0
}

object ModPackagePaths {
    private val SEGMENT_REGEX = Regex("[A-Za-z0-9._() -]+")
    private val HERO_ID_PATTERNS = listOf(
        Regex("""(?:^|/)Actor_(\d{3})_""", RegexOption.IGNORE_CASE),
        Regex("""(?:^|/)(\d{3})_AssetRef\.bytes$""", RegexOption.IGNORE_CASE),
        Regex("""(?:^|/)(\d{3})_[A-Za-z]+_(?:battle|show|icon)""", RegexOption.IGNORE_CASE),
    )

    fun isSafeRelativePath(path: String): Boolean {
        if (path.isEmpty() || path.length > 260 || path.startsWith('/') || '\\' in path || '\u0000' in path || ':' in path) {
            return false
        }
        val segments = path.split('/')
        return segments.all { it.isNotEmpty() && it != "." && it != ".." && SEGMENT_REGEX.matches(it) }
    }

    fun classifyPath(archivePath: String): ModResourceCategory {
        val stripped = stripVersionRootPrefix(archivePath)
        val lower = stripped.lowercase()
        return when {
            lower == "manifest.json" -> ModResourceCategory.MANIFEST
            lower.startsWith("assetbundle/") -> ModResourceCategory.ASSET_BUNDLE
            lower.startsWith("assetrefs/") -> ModResourceCategory.ASSET_REF
            lower.startsWith("databin/") -> ModResourceCategory.DATABIN
            lower.startsWith("prefab_characters/") -> ModResourceCategory.PREFAB_CHARACTER
            lower.startsWith("ages/") -> ModResourceCategory.AGES_ACTION
            lower.startsWith("languages/") -> ModResourceCategory.LANGUAGE
            lower.startsWith("sound_dlc/") -> ModResourceCategory.SOUND_DLC
            lower.startsWith("sound/") -> ModResourceCategory.SOUND
            lower.endsWith(".pkg.bytes") && '/' !in stripped -> ModResourceCategory.LUA_PACKAGE
            else -> ModResourceCategory.OTHER
        }
    }

    fun projectDestination(
        archivePath: String,
        resourceVersion: String = "<version>",
        extraDirectory: String = "<dlc>",
    ): String {
        if (archivePath.equals("manifest.json", ignoreCase = true)) return "manifest.json"
        if (archivePath.startsWith("Resources/") || archivePath.startsWith("Extra/")) {
            return archivePath
        }
        return when (classifyPath(archivePath)) {
            ModResourceCategory.SOUND_DLC -> "Extra/$extraDirectory/$archivePath"
            else -> "Resources/$resourceVersion/$archivePath"
        }
    }

    fun detectHeroId(archivePath: String): Int? {
        for (pattern in HERO_ID_PATTERNS) {
            val match = pattern.find(archivePath)
            val id = match?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (id != null) return id
        }
        return null
    }

    fun stripVersionRootPrefix(path: String): String {
        if (path.startsWith("Resources/")) {
            val parts = path.split('/', limit = 3)
            if (parts.size == 3) return parts[2]
        }
        if (path.startsWith("Extra/")) {
            val parts = path.split('/', limit = 3)
            if (parts.size == 3) return parts[2]
        }
        return path
    }
}

data class ExtractedSlimArchive(
    val totalArchiveEntries: Int,
    val extractedArchivePaths: List<String>,
    val extractedTotalBytes: Long,
)

/**
 * Inspects ZIP/ZIP64 central directory metadata safely without extracting or attempting decryption.
 * Handles WinZip AES-256 encrypted archives cleanly (marks entries encrypted and refuses extraction).
 */
object ModPackageInspector {
    private const val MAX_ARCHIVE_BYTES = 16L * 1024L * 1024L * 1024L
    private const val MAX_ENTRIES = 100_000
    private const val MAX_MANIFEST_BYTES = 1024 * 1024
    private const val MAX_CENTRAL_DIR_BYTES = 64L * 1024L * 1024L
    private const val UINT32_MAX = 0xFFFF_FFFFL
    private val gson = GsonBuilder().setStrictness(Strictness.STRICT).create()

    fun inspectZip(
        zipPath: Path,
        defaultResourceVersion: String = "<version>",
        defaultExtraDirectory: String = "<dlc>",
    ): ModPackageInspectionReport {
        if (!Files.isRegularFile(zipPath)) {
            throw ResourceFormatException("Archive file does not exist: $zipPath")
        }
        FileChannel.open(zipPath, StandardOpenOption.READ).use { channel ->
            return inspectZipChannel(
                channel = channel,
                archiveName = zipPath.fileName.toString(),
                defaultResourceVersion = defaultResourceVersion,
                defaultExtraDirectory = defaultExtraDirectory,
            )
        }
    }

    fun inspectZipChannel(
        channel: SeekableByteChannel,
        archiveName: String,
        defaultResourceVersion: String = "<version>",
        defaultExtraDirectory: String = "<dlc>",
    ): ModPackageInspectionReport {
        val archiveSize = channel.size()
        if (archiveSize > MAX_ARCHIVE_BYTES) {
            throw ResourceFormatException("Archive size $archiveSize exceeds 16 GiB safety limit")
        }
        val rawEntries = readCentralDirectory(channel)
        val safetyIssues = ArrayList<String>()
        if (rawEntries.size > MAX_ENTRIES) {
            safetyIssues.add("Entry count ${rawEntries.size} exceeds limit $MAX_ENTRIES")
        }

        val seenLower = HashSet<String>()
        var encryptedCount = 0
        var totalUncompressed = 0L
        val entries = ArrayList<InspectedModEntry>(rawEntries.size)
        val categoryCounts = LinkedHashMap<ModResourceCategory, Int>()
        val heroIds = LinkedHashSet<Int>()

        for (raw in rawEntries) {
            if (raw.name.endsWith("/")) continue
            if (!ModPackagePaths.isSafeRelativePath(raw.name)) {
                safetyIssues.add("Unsafe archive path: ${raw.name}")
            }
            if (!seenLower.add(raw.name.lowercase())) {
                safetyIssues.add("Duplicate case-folded archive path: ${raw.name}")
            }
            if (raw.encrypted) encryptedCount++
            totalUncompressed += raw.uncompressedSize
            val category = ModPackagePaths.classifyPath(raw.name)
            categoryCounts[category] = (categoryCounts[category] ?: 0) + 1
            ModPackagePaths.detectHeroId(raw.name)?.let { heroIds.add(it) }
            entries.add(
                InspectedModEntry(
                    archivePath = raw.name,
                    category = category,
                    compressedBytes = raw.compressedSize,
                    uncompressedBytes = raw.uncompressedSize,
                    encrypted = raw.encrypted,
                    projectedDestination = ModPackagePaths.projectDestination(
                        raw.name,
                        defaultResourceVersion,
                        defaultExtraDirectory,
                    ),
                ),
            )
        }

        var manifest: VersionedModManifest? = null
        val manifestRaw = rawEntries.firstOrNull { it.name == "manifest.json" }
        if (manifestRaw != null && !manifestRaw.encrypted && manifestRaw.uncompressedSize <= MAX_MANIFEST_BYTES) {
            runCatching {
                val manifestBytes = readEntryBytesFromChannel(channel, manifestRaw, MAX_MANIFEST_BYTES.toLong())
                val parsed = checkNotNull(gson.fromJson(manifestBytes.toString(Charsets.UTF_8), VersionedModManifest::class.java))
                require(!parsed.title.isNullOrBlank() && !parsed.resourceVersion.isNullOrBlank() &&
                    !parsed.targetPackage.isNullOrBlank() && parsed.entries.isNotEmpty()
                ) { "Manifest requires a title, resource version, target package and payload entries" }
                require(parsed.entries.all { spec ->
                    !spec.path.isNullOrBlank() && !spec.category.isNullOrBlank() &&
                        !spec.sha256.isNullOrBlank() && spec.sizeBytes >= 0L
                }) { "Manifest contains an incomplete payload entry" }
                manifest = parsed.copy(
                    heroIds = parsed.heroIds.orEmpty(),
                    skinMappings = parsed.skinMappings.orEmpty(),
                    provenance = parsed.provenance.orEmpty(),
                )
            }.onFailure {
                safetyIssues.add("Malformed manifest.json: ${it.message}")
            }
        }

        val effectiveVersion = manifest?.resourceVersion?.takeIf { it.isNotBlank() } ?: defaultResourceVersion
        val effectiveExtra = manifest?.extraDirectory?.takeIf { it.isNotBlank() } ?: defaultExtraDirectory
        val finalEntries = if (manifest != null) {
            entries.map {
                it.copy(projectedDestination = ModPackagePaths.projectDestination(it.archivePath, effectiveVersion, effectiveExtra))
            }
        } else {
            entries
        }
        manifest?.heroId?.let { heroIds.add(it) }
        manifest?.heroIds?.forEach { heroIds.add(it) }

        return ModPackageInspectionReport(
            archiveName = archiveName,
            archiveBytes = archiveSize,
            format = if (manifest != null) ModArchiveFormat.LUNARMOD_VERSIONED_PACK else ModArchiveFormat.EXTERNAL_MOD_ZIP,
            manifest = manifest,
            entries = finalEntries,
            encryptedEntryCount = encryptedCount,
            totalUncompressedBytes = totalUncompressed,
            categoryCounts = categoryCounts,
            detectedHeroIds = heroIds.sorted(),
            safetyIssues = safetyIssues,
        )
    }

    /**
     * Reads only matching entries from a potentially multi-gigabyte ZIP/ZIP64 directly via seeking
     * and writes them into a compact local ZIP, without copying non-matching AssetBundles.
     */
    fun extractMatchingEntriesFromChannel(
        channel: SeekableByteChannel,
        outputSlimZip: Path,
        shouldExtract: (String) -> Boolean,
        maxSingleEntryBytes: Long = 32L * 1024L * 1024L,
        maxTotalExtractedBytes: Long = 256L * 1024L * 1024L,
    ): ExtractedSlimArchive {
        val archiveSize = channel.size()
        if (archiveSize > MAX_ARCHIVE_BYTES) {
            throw ResourceFormatException("Archive size $archiveSize exceeds 16 GiB safety limit")
        }
        val rawEntries = readCentralDirectory(channel)
        val matched = rawEntries.filter { !it.name.endsWith("/") && shouldExtract(it.name) }
        val encryptedMatches = matched.count { it.encrypted }
        if (encryptedMatches > 0) {
            throw ResourceFormatException("Resources.zip bị mã hóa ($encryptedMatches tệp tài nguyên cần đọc); cần bản không mã hóa.")
        }

        Files.createDirectories(outputSlimZip.toAbsolutePath().normalize().parent)
        val tempFile = outputSlimZip.resolveSibling(".${outputSlimZip.fileName}.${UUID.randomUUID()}.tmp")
        val extractedPaths = ArrayList<String>(matched.size)
        val seenNames = HashSet<String>()
        var totalExtracted = 0L
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tempFile.toFile()))).use { zos ->
                zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                for (raw in matched) {
                    if (!ModPackagePaths.isSafeRelativePath(raw.name)) continue
                    if (!seenNames.add(raw.name)) continue
                    val bytes = readEntryBytesFromChannel(channel, raw, maxSingleEntryBytes)
                    totalExtracted += bytes.size
                    if (totalExtracted > maxTotalExtractedBytes) {
                        throw ResourceFormatException("Tổng dung lượng metadata vượt quá giới hạn ${maxTotalExtractedBytes / (1024 * 1024)} MiB")
                    }
                    zos.putNextEntry(ZipEntry(raw.name).apply { time = 0L })
                    zos.write(bytes)
                    zos.closeEntry()
                    extractedPaths.add(raw.name)
                }
            }
            moveReplace(tempFile, outputSlimZip)
        } finally {
            Files.deleteIfExists(tempFile)
        }
        return ExtractedSlimArchive(
            totalArchiveEntries = rawEntries.size,
            extractedArchivePaths = extractedPaths,
            extractedTotalBytes = totalExtracted,
        )
    }

    /**
     * Streaming fallback when a SAF provider does not support random-access seeking.
     * Extracts only matching metadata entries on the fly without saving the full archive to disk.
     */
    fun extractMatchingEntriesFromStream(
        inputStream: InputStream,
        outputSlimZip: Path,
        shouldExtract: (String) -> Boolean,
        maxSingleEntryBytes: Long = 32L * 1024L * 1024L,
        maxTotalExtractedBytes: Long = 256L * 1024L * 1024L,
    ): ExtractedSlimArchive {
        Files.createDirectories(outputSlimZip.toAbsolutePath().normalize().parent)
        val tempFile = outputSlimZip.resolveSibling(".${outputSlimZip.fileName}.${UUID.randomUUID()}.tmp")
        val extractedPaths = ArrayList<String>()
        val seenNames = HashSet<String>()
        var totalArchiveEntries = 0
        var totalExtracted = 0L
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tempFile.toFile()))).use { zos ->
                zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                ZipInputStream(inputStream).use { zis ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        totalArchiveEntries++
                        if (totalArchiveEntries > MAX_ENTRIES) {
                            throw ResourceFormatException("ZIP vượt quá giới hạn $MAX_ENTRIES tệp")
                        }
                        val name = entry.name
                        if (!entry.isDirectory && ModPackagePaths.isSafeRelativePath(name) && shouldExtract(name) && seenNames.add(name)) {
                            val baos = ByteArrayOutputStream()
                            var entryBytes = 0L
                            while (true) {
                                val n = zis.read(buffer)
                                if (n < 0) break
                                entryBytes += n
                                if (entryBytes > maxSingleEntryBytes) {
                                    throw ResourceFormatException("Tệp $name vượt quá giới hạn ${maxSingleEntryBytes / (1024 * 1024)} MiB")
                                }
                                baos.write(buffer, 0, n)
                            }
                            val bytes = baos.toByteArray()
                            totalExtracted += bytes.size
                            if (totalExtracted > maxTotalExtractedBytes) {
                                throw ResourceFormatException("Tổng dung lượng metadata vượt quá giới hạn ${maxTotalExtractedBytes / (1024 * 1024)} MiB")
                            }
                            zos.putNextEntry(ZipEntry(name).apply { time = 0L })
                            zos.write(bytes)
                            zos.closeEntry()
                            extractedPaths.add(name)
                        }
                        zis.closeEntry()
                    }
                }
            }
            moveReplace(tempFile, outputSlimZip)
        } finally {
            Files.deleteIfExists(tempFile)
        }
        return ExtractedSlimArchive(
            totalArchiveEntries = totalArchiveEntries,
            extractedArchivePaths = extractedPaths,
            extractedTotalBytes = totalExtracted,
        )
    }

    private data class RawCentralDirEntry(
        val name: String,
        val flags: Int,
        val method: Int,
        val crc32: Long,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val localHeaderOffset: Long,
    ) {
        val encrypted: Boolean get() = (flags and 0x01) != 0 || method == 99
    }

    private fun readCentralDirectory(channel: SeekableByteChannel): List<RawCentralDirEntry> {
        val fileLen = channel.size()
        if (fileLen < 22L) throw ResourceFormatException("File is too small to be a ZIP archive")
        val searchLen = minOf(fileLen, 65_557L).toInt()
        val tailOffset = fileLen - searchLen
        val tail = ByteArray(searchLen)
        readChannelFully(channel, tailOffset, tail)

        var eocdPos = -1
        for (i in searchLen - 22 downTo 0) {
            if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4B.toByte() &&
                tail[i + 2] == 0x05.toByte() && tail[i + 3] == 0x06.toByte()
            ) {
                val commentLen = readUInt16LE(tail, i + 20)
                if (i + 22 + commentLen == searchLen) {
                    eocdPos = i
                    break
                }
            }
        }
        if (eocdPos < 0) throw ResourceFormatException("Missing ZIP End of Central Directory record")

        var totalEntries = readUInt16LE(tail, eocdPos + 10).toLong()
        var cdSize = readUInt32LE(tail, eocdPos + 12)
        var cdOffset = readUInt32LE(tail, eocdPos + 16)

        // Check for ZIP64 EOCD Locator immediately before EOCD.
        val eocdAbsPos = tailOffset + eocdPos
        if (eocdAbsPos >= 20L) {
            val loc = ByteArray(20)
            readChannelFully(channel, eocdAbsPos - 20L, loc)
            if (loc[0] == 0x50.toByte() && loc[1] == 0x4B.toByte() &&
                loc[2] == 0x06.toByte() && loc[3] == 0x07.toByte()
            ) {
                val zip64EocdOffset = readUInt64LE(loc, 8)
                if (zip64EocdOffset < 0L || zip64EocdOffset + 56L > fileLen) {
                    throw ResourceFormatException("ZIP64 EOCD offset out of bounds")
                }
                val z64 = ByteArray(56)
                readChannelFully(channel, zip64EocdOffset, z64)
                if (z64[0] != 0x50.toByte() || z64[1] != 0x4B.toByte() ||
                    z64[2] != 0x06.toByte() || z64[3] != 0x06.toByte()
                ) {
                    throw ResourceFormatException("Malformed ZIP64 EOCD signature")
                }
                totalEntries = readUInt64LE(z64, 32)
                cdSize = readUInt64LE(z64, 40)
                cdOffset = readUInt64LE(z64, 48)
            }
        }

        if (cdOffset < 0L || cdSize < 0L || cdOffset + cdSize > fileLen || cdSize > MAX_CENTRAL_DIR_BYTES) {
            throw ResourceFormatException("ZIP Central Directory out of bounds or exceeds limit")
        }

        val cd = ByteArray(cdSize.toInt())
        readChannelFully(channel, cdOffset, cd)

        val entries = ArrayList<RawCentralDirEntry>(totalEntries.coerceIn(0L, 100_000L).toInt())
        var p = 0
        while (p + 46 <= cd.size) {
            if (cd[p] != 0x50.toByte() || cd[p + 1] != 0x4B.toByte() ||
                cd[p + 2] != 0x01.toByte() || cd[p + 3] != 0x02.toByte()
            ) {
                throw ResourceFormatException("Malformed ZIP Central Directory signature at $p")
            }
            val flags = readUInt16LE(cd, p + 8)
            val method = readUInt16LE(cd, p + 10)
            val crc32 = readUInt32LE(cd, p + 16)
            var compSize = readUInt32LE(cd, p + 20)
            var uncompSize = readUInt32LE(cd, p + 24)
            val nameLen = readUInt16LE(cd, p + 28)
            val extraLen = readUInt16LE(cd, p + 30)
            val commentLen = readUInt16LE(cd, p + 32)
            var localOffset = readUInt32LE(cd, p + 42)
            if (p + 46 + nameLen + extraLen + commentLen > cd.size) {
                throw ResourceFormatException("Truncated ZIP Central Directory entry at $p")
            }
            if (uncompSize == UINT32_MAX || compSize == UINT32_MAX || localOffset == UINT32_MAX) {
                val extraStart = p + 46 + nameLen
                val extraEnd = extraStart + extraLen
                var ep = extraStart
                while (ep + 4 <= extraEnd) {
                    val headerId = readUInt16LE(cd, ep)
                    val fieldSize = readUInt16LE(cd, ep + 2)
                    val dataPos = ep + 4
                    if (dataPos + fieldSize > extraEnd) break
                    if (headerId == 0x0001) {
                        var cursor = dataPos
                        if (uncompSize == UINT32_MAX && cursor + 8 <= dataPos + fieldSize) {
                            uncompSize = readUInt64LE(cd, cursor)
                            cursor += 8
                        }
                        if (compSize == UINT32_MAX && cursor + 8 <= dataPos + fieldSize) {
                            compSize = readUInt64LE(cd, cursor)
                            cursor += 8
                        }
                        if (localOffset == UINT32_MAX && cursor + 8 <= dataPos + fieldSize) {
                            localOffset = readUInt64LE(cd, cursor)
                        }
                        break
                    }
                    ep = dataPos + fieldSize
                }
            }
            val name = String(cd, p + 46, nameLen, Charsets.UTF_8)
            entries.add(RawCentralDirEntry(name, flags, method, crc32, compSize, uncompSize, localOffset))
            p += 46 + nameLen + extraLen + commentLen
        }
        return entries
    }

    private fun readEntryBytesFromChannel(
        channel: SeekableByteChannel,
        entry: RawCentralDirEntry,
        maxEntryBytes: Long,
    ): ByteArray {
        if (entry.encrypted) {
            throw ResourceFormatException("Refusing to extract encrypted ZIP entry: ${entry.name}")
        }
        if (entry.uncompressedSize < 0L || entry.uncompressedSize > maxEntryBytes) {
            throw ResourceFormatException("ZIP entry ${entry.name} size ${entry.uncompressedSize} exceeds limit $maxEntryBytes")
        }
        if (entry.compressedSize < 0L || entry.compressedSize > maxEntryBytes + 1024L * 1024L) {
            throw ResourceFormatException("ZIP entry ${entry.name} compressed size exceeds limit")
        }
        val fileLen = channel.size()
        if (entry.localHeaderOffset < 0L || entry.localHeaderOffset + 30L > fileLen) {
            throw ResourceFormatException("Local file header out of bounds for ${entry.name}")
        }
        val lfh = ByteArray(30)
        readChannelFully(channel, entry.localHeaderOffset, lfh)
        if (lfh[0] != 0x50.toByte() || lfh[1] != 0x4B.toByte() ||
            lfh[2] != 0x03.toByte() || lfh[3] != 0x04.toByte()
        ) {
            throw ResourceFormatException("Malformed Local File Header for ${entry.name}")
        }
        val lfhNameLen = readUInt16LE(lfh, 26)
        val lfhExtraLen = readUInt16LE(lfh, 28)
        val dataOffset = entry.localHeaderOffset + 30L + lfhNameLen + lfhExtraLen
        if (dataOffset + entry.compressedSize > fileLen) {
            throw ResourceFormatException("Compressed payload out of bounds for ${entry.name}")
        }
        val compressed = ByteArray(entry.compressedSize.toInt())
        if (compressed.isNotEmpty()) {
            readChannelFully(channel, dataOffset, compressed)
        }
        val decoded = when (entry.method) {
            0 -> compressed
            8 -> inflateBounded(compressed, maxEntryBytes, entry.name)
            else -> throw ResourceFormatException("Unsupported ZIP compression method ${entry.method} for ${entry.name}")
        }
        if (decoded.size.toLong() != entry.uncompressedSize) {
            throw ResourceFormatException("Size mismatch extracting ${entry.name}: expected ${entry.uncompressedSize}, got ${decoded.size}")
        }
        val crc = CRC32().apply { update(decoded) }.value
        if (crc != entry.crc32) {
            throw ResourceFormatException("CRC32 mismatch extracting ${entry.name}")
        }
        return decoded
    }

    private fun inflateBounded(compressed: ByteArray, maxEntryBytes: Long, entryName: String): ByteArray {
        val inflater = Inflater(true)
        try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    total += n
                    if (total > maxEntryBytes) {
                        throw ResourceFormatException("Decompressed size of $entryName exceeds limit $maxEntryBytes")
                    }
                    out.write(buf, 0, n)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun readChannelFully(channel: SeekableByteChannel, offset: Long, dest: ByteArray) {
        channel.position(offset)
        val buf = ByteBuffer.wrap(dest)
        while (buf.hasRemaining()) {
            val read = channel.read(buf)
            if (read < 0) {
                throw ResourceFormatException("Unexpected EOF while reading ZIP at offset $offset")
            }
        }
    }

    private fun moveReplace(source: Path, destination: Path) {
        try {
            Files.move(source, destination, ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, destination, REPLACE_EXISTING)
        }
    }

    private fun readUInt16LE(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or ((buf[offset + 1].toInt() and 0xFF) shl 8)

    private fun readUInt32LE(buf: ByteArray, offset: Int): Long =
        ByteBuffer.wrap(buf, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFF_FFFFL

    private fun readUInt64LE(buf: ByteArray, offset: Int): Long =
        ByteBuffer.wrap(buf, offset, 8).order(ByteOrder.LITTLE_ENDIAN).long
}

data class BuiltModPackage(
    val outputZip: Path,
    val archiveBytes: Long,
    val archiveSha256: String,
    val exportFormat: ModPackExportFormat,
    val manifest: VersionedModManifest,
)

object ModPackageBuilder {
    private val gsonPretty = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
    private class Payload(val size: Long, val open: () -> InputStream)

    fun buildVersionedPack(
        outputZip: Path,
        title: String,
        resourceVersion: String,
        payloads: Map<String, ByteArray>,
        skinMappings: List<VersionedSkinMapping> = emptyList(),
        targetPackage: String = "com.garena.game.kgvn",
        extraDirectory: String? = null,
        provenance: String = "LunarMod resource build",
        exportFormat: ModPackExportFormat = ModPackExportFormat.VERSIONED_WITH_MANIFEST,
        stagedPayloads: Map<String, Path> = emptyMap(),
        generation: SkinGenerationManifest? = null,
        expectedPayloadHashes: Map<String, String> = emptyMap(),
    ): BuiltModPackage {
        if (title.isBlank()) throw ResourceFormatException("Package title is required")
        require(exportFormat != ModPackExportFormat.RAW_RESOURCES_ONLY || generation?.dependenciesComplete != false) {
            "A package with unverified dependencies needs its manifest"
        }
        if (!RESOURCE_VERSION.matches(resourceVersion)) {
            throw ResourceFormatException("Invalid resourceVersion format: $resourceVersion")
        }
        val sources = payloads.mapValuesTo(LinkedHashMap()) { (_, bytes) ->
            Payload(bytes.size.toLong()) { ByteArrayInputStream(bytes) }
        }
        for ((path, file) in stagedPayloads) {
            require(path !in sources) { "Duplicate package payload: $path" }
            sources[path] = Payload(Files.size(file)) { Files.newInputStream(file) }
        }
        if (sources.isEmpty()) throw ResourceFormatException("Package must contain at least one resource file")
        require(sources.size <= 10_000 && sources.values.sumOf { it.size } <= VerifiedModPayload.MAX_BYTES) {
            "Package exceeds the resource limit"
        }

        val seenLower = HashSet<String>()
        val entrySpecs = ArrayList<VersionedModEntrySpec>(sources.size)
        val expectedCrc = HashMap<String, Long>()
        val heroIds = LinkedHashSet<Int>()
        skinMappings.forEach { heroIds.add(it.heroId) }

        val sortedPayloads = sources.toSortedMap()
        require(sortedPayloads.keys.containsAll(expectedPayloadHashes.keys)) { "Missing verified payload" }
        for ((path, source) in sortedPayloads) {
            if (!ModPackagePaths.isSafeRelativePath(path) || path.equals("manifest.json", ignoreCase = true)) {
                throw ResourceFormatException("Unsafe or reserved package path: $path")
            }
            if (!path.startsWith("Resources/$resourceVersion/") &&
                (extraDirectory == null || !path.startsWith("Extra/$extraDirectory/"))
            ) {
                throw ResourceFormatException(
                    "Entry path must reside under Resources/$resourceVersion/ or Extra/$extraDirectory/: $path",
                )
            }
            if (!seenLower.add(path.lowercase())) {
                throw ResourceFormatException("Duplicate case-folded path: $path")
            }
            ModPackagePaths.detectHeroId(path)?.let { heroIds.add(it) }
            val checksum = source.open().use { inspectContent(it, source.size) }
            require(expectedPayloadHashes[path]?.let { it == checksum.first } != false) {
                "Payload changed after dependency verification: $path"
            }
            expectedCrc[path] = checksum.second
            entrySpecs.add(
                VersionedModEntrySpec(
                    path = path,
                    category = ModPackagePaths.classifyPath(path).name,
                    sizeBytes = source.size,
                    sha256 = checksum.first,
                ),
            )
        }

        val heroList = heroIds.sorted()
        val manifest = VersionedModManifest(
            schemaVersion = 1,
            title = title.trim(),
            targetPackage = targetPackage,
            heroId = heroList.singleOrNull(),
            heroIds = heroList,
            skinMappings = skinMappings,
            resourceVersion = resourceVersion,
            extraDirectory = extraDirectory,
            provenance = provenance,
            entries = entrySpecs,
            generation = generation,
        )
        val manifestBytes = (gsonPretty.toJson(manifest) + "\n").toByteArray(Charsets.UTF_8)
        PackageDependencyClosure.validateManifest(manifest)

        Files.createDirectories(outputZip.toAbsolutePath().normalize().parent)
        val tempFile = outputZip.resolveSibling(".${outputZip.fileName}.${UUID.randomUUID()}.tmp")
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tempFile.toFile()))).use { zos ->
                zos.setLevel(Deflater.DEFAULT_COMPRESSION)
                if (exportFormat == ModPackExportFormat.VERSIONED_WITH_MANIFEST) {
                    zos.putNextEntry(ZipEntry("manifest.json").apply { time = 0L })
                    zos.write(manifestBytes)
                    zos.closeEntry()
                }
                for ((path, source) in sortedPayloads) {
                    zos.putNextEntry(ZipEntry(path).apply { time = 0L })
                    source.open().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            ZipFile(tempFile.toFile()).use { zf ->
                for (spec in entrySpecs) {
                    val entry = zf.getEntry(spec.path)
                        ?: throw ResourceFormatException("Post-write verification missing ${spec.path}")
                    val check = zf.getInputStream(entry).use { inspectContent(it, spec.sizeBytes) }
                    if (check.first != spec.sha256 || check.second != expectedCrc[spec.path] || entry.crc != check.second) {
                        throw ResourceFormatException("Post-write CRC32 or SHA-256 verification failed for ${spec.path}")
                    }
                }
            }
            moveReplace(tempFile, outputZip)
        } finally {
            Files.deleteIfExists(tempFile)
        }
        return BuiltModPackage(outputZip, Files.size(outputZip), VerifiedModPayload.sha256(outputZip), exportFormat, manifest)
    }

    private fun inspectContent(input: InputStream, expectedSize: Long): Pair<String, Long> {
        val crc = CRC32()
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        var count = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            count += n
            require(count <= expectedSize) { "Package payload size changed" }
            crc.update(buffer, 0, n)
            hash.update(buffer, 0, n)
        }
        require(count == expectedSize) { "Package payload size changed" }
        return hash.digest().joinToString("") { "%02x".format(it) } to crc.value
    }

    internal fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun moveReplace(source: Path, destination: Path) {
        try {
            Files.move(source, destination, ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, destination, REPLACE_EXISTING)
        }
    }
}

data class MergedPackResult(
    val builtPackage: BuiltModPackage,
    val mergedPackCount: Int,
    val mergedHeroSkinRecordIds: List<Int>,
    val warnings: List<String>,
)

/**
 * Merges multiple unencrypted, safe mod pack ZIPs into one combined Custom Pack ZIP.
 * Merges decodable skin and sound Databin tables and rejects unresolvable file collisions.
 */
object ModPackMerger {
    private const val HERO_SKIN_SUFFIX = "/Databin/Client/Actor/heroSkin.bytes"

    fun mergePacks(
        inputZips: List<Path>,
        outputZip: Path,
        title: String,
        defaultResourceVersion: String = "1.64.1",
        defaultExtraDirectory: String? = null,
        dictionary: ByteArray? = null,
        exportFormat: ModPackExportFormat = ModPackExportFormat.VERSIONED_WITH_MANIFEST,
    ): MergedPackResult {
        if (inputZips.size < 2) {
            throw ResourceFormatException("Cần chọn ít nhất 2 gói mod để trộn thành gói Custom Pack.")
        }

        val reports = inputZips.map { path ->
            val r = ModPackageInspector.inspectZip(path, defaultResourceVersion, defaultExtraDirectory ?: "2019.V2")
            if (!r.isSafeToExtract) {
                throw ResourceFormatException(
                    "Gói ${r.archiveName} không an toàn để trộn (mã hóa=${r.encryptedEntryCount}, lỗi=${r.safetyIssues.joinToString("; ")})",
                )
            }
            if (r.manifest?.generation?.let { !it.dependenciesComplete || it.kind == SkinPackageKind.INCOMPLETE_PACKAGE } == true) {
                throw ResourceFormatException("Gói ${r.archiveName} có phụ thuộc chưa xác minh.")
            }
            if (r.manifest?.generation?.closure.orEmpty().any { it.source == SkinDependencySource.TARGET_BASELINE }) {
                throw ResourceFormatException("Gói ${r.archiveName} phụ thuộc vào bản nền. Cần sinh lại closure cho gói ghép trong Studio.")
            }
            path to r
        }

        val versions = reports.mapNotNull { (_, r) -> r.manifest?.resourceVersion?.takeIf { it.isNotBlank() } }.distinct()
        if (versions.size > 1) {
            throw ResourceFormatException("Không thể trộn gói khác phiên bản tài nguyên: ${versions.joinToString(", ")}")
        }
        val effectiveVersion = versions.firstOrNull() ?: defaultResourceVersion
        val effectiveExtra = reports.mapNotNull { (_, r) -> r.manifest?.extraDirectory?.takeIf { it.isNotBlank() } }.firstOrNull()
            ?: defaultExtraDirectory

        val mergedPayloads = LinkedHashMap<String, ByteArray>()
        val mergedMappings = ArrayList<VersionedSkinMapping>()
        val heroSkinPayloads = ArrayList<Pair<ModPackageInspectionReport, ByteArray>>()
        val soundPayloads = LinkedHashMap<String, MutableList<Pair<Set<Int>, ByteArray>>>()
        val warnings = ArrayList<String>()

        for ((zipPath, report) in reports) {
            report.manifest?.skinMappings?.forEach { mapping ->
                if (mapping !in mergedMappings) mergedMappings.add(mapping)
            }
            ZipFile(zipPath.toFile()).use { zf ->
                for (entry in report.entries) {
                    if (entry.archivePath.equals("manifest.json", ignoreCase = true)) continue
                    val ze = zf.getEntry(entry.archivePath) ?: continue
                    val bytes = zf.getInputStream(ze).use { it.readBytes() }
                    val destPath = ModPackagePaths.projectDestination(
                        entry.archivePath,
                        effectiveVersion,
                        effectiveExtra ?: "2019.V2",
                    )
                    if (destPath.endsWith(HERO_SKIN_SUFFIX, ignoreCase = true)) {
                        heroSkinPayloads.add(report to bytes)
                    } else if (ModPackagePaths.stripVersionRootPrefix(destPath) in SkinSoundDatabin.transformablePaths) {
                        val slots = report.manifest?.skinMappings.orEmpty().map { it.sourceSkinId }.toSet()
                        soundPayloads.getOrPut(destPath, ::ArrayList).add(slots to bytes)
                    } else {
                        val existing = mergedPayloads[destPath]
                        if (existing != null && !existing.contentEquals(bytes)) {
                            throw ResourceFormatException(
                                "Xung đột tệp giữa các gói đang trộn: $destPath (có thể hai gói cùng sửa một tướng).",
                            )
                        }
                        mergedPayloads[destPath] = bytes
                    }
                }
            }
        }

        for ((path, tables) in soundPayloads) {
            val first = tables.first().second
            mergedPayloads[path] = if (tables.all { it.second.contentEquals(first) }) first else {
                try {
                    val relative = ModPackagePaths.stripVersionRootPrefix(path)
                    val decoded = tables.map { (slots, bytes) -> slots to AovZstdEnvelope.decode(bytes, dictionary) }
                    val merged = SkinSoundDatabin.merge(relative, decoded)
                    if (AovZstdEnvelope.inspect(first).kind == AovEnvelopeKind.ZSTD_WRAPPED) {
                        AovZstdEnvelope.encode(merged, dictionary)
                    } else merged
                } catch (error: Exception) {
                    throw ResourceFormatException("Không gộp được bảng âm thanh hoặc bảng phụ $path (${error.message})", error)
                }
            }
        }

        val mergedSkinIds = ArrayList<Int>()
        if (heroSkinPayloads.size == 1) {
            mergedPayloads["Resources/$effectiveVersion/Databin/Client/Actor/heroSkin.bytes"] = heroSkinPayloads[0].second
        } else if (heroSkinPayloads.size > 1) {
            val firstRaw = heroSkinPayloads[0].second
            val allIdentical = heroSkinPayloads.all { it.second.contentEquals(firstRaw) }
            if (allIdentical) {
                mergedPayloads["Resources/$effectiveVersion/Databin/Client/Actor/heroSkin.bytes"] = firstRaw
            } else {
                val decodedTables = heroSkinPayloads.map { (rep, rawBytes) ->
                    val table = runCatching {
                        MsesHeroSkinTable.parse(AovZstdEnvelope.decode(rawBytes, dictionary))
                    }.getOrElse { err ->
                        throw ResourceFormatException(
                            "Các gói đều có heroSkin.bytes khác nhau — cần nạp Từ điển Zstd trong Cài đặt để tự động gộp MSES v7 (${err.message})",
                            err,
                        )
                    }
                    rep to table
                }
                val baseTable = decodedTables.first().second
                fun normalizedHeroHeader(table: MsesHeroSkinTable) =
                    table.header.rawHeader.copyOf().also { AovZstdEnvelope.writeInt32LE(it, 12, 0) }
                val baseHeader = normalizedHeroHeader(baseTable)
                val baseById = baseTable.records.associateBy { it.skinId }
                val recordsById = baseById.toMutableMap()

                val allHaveMappings = decodedTables.all { (rep, _) ->
                    !rep.manifest?.skinMappings.isNullOrEmpty()
                }
                if (allHaveMappings) {
                    val owners = HashMap<Int, Int>()
                    for ((index, pair) in decodedTables.withIndex()) {
                        val (rep, table) = pair
                        if (!baseHeader.contentEquals(normalizedHeroHeader(table))) {
                            throw ResourceFormatException("Header heroSkin.bytes không tương thích giữa các gói đang trộn (${rep.archiveName}).")
                        }
                        val claimed = rep.manifest?.skinMappings.orEmpty().map { it.sourceSkinId }.toSet()
                        for (sid in claimed) {
                            val previous = owners.put(sid, index)
                            if (previous != null) {
                                throw ResourceFormatException(
                                    "Xung đột bản ghi heroSkin $sid giữa ${decodedTables[previous].first.archiveName} và ${rep.archiveName}.",
                                )
                            }
                        }
                    }
                    for ((index, pair) in decodedTables.withIndex()) {
                        val (rep, table) = pair
                        val tableById = table.records.associateBy { it.skinId }
                        if (tableById.keys != baseById.keys) {
                            throw ResourceFormatException("Các gói dùng bảng heroSkin.bytes có danh sách bản ghi khác nhau (${rep.archiveName}).")
                        }
                        for ((sid, rec) in tableById) {
                            val owner = owners[sid]
                            if (owner == null) {
                                val baseline = baseById.getValue(sid)
                                if (!baseline.rawPayload.contentEquals(rec.rawPayload)) {
                                    throw ResourceFormatException(
                                        "Bảng heroSkin.bytes có bản ghi nền khác nhau ở slot $sid (${rep.archiveName}); không thể gộp an toàn.",
                                    )
                                }
                            } else if (owner == index) {
                                recordsById[sid] = rec
                                if (sid !in mergedSkinIds) mergedSkinIds.add(sid)
                            }
                        }
                    }
                } else {
                    val modifiedByPack = HashMap<Int, String>()
                    val firstPackName = decodedTables[0].first.archiveName
                    val firstPackChanged = decodedTables[0].first.manifest?.skinMappings?.map { it.sourceSkinId }?.toSet().orEmpty()
                    firstPackChanged.forEach {
                        modifiedByPack[it] = firstPackName
                        mergedSkinIds.add(it)
                    }

                    for (i in 1 until decodedTables.size) {
                        val (rep, otherTable) = decodedTables[i]
                        if (!baseHeader.contentEquals(normalizedHeroHeader(otherTable))) {
                            throw ResourceFormatException("Header heroSkin.bytes không tương thích giữa các gói đang trộn (${rep.archiveName}).")
                        }
                        val hinted = rep.manifest?.skinMappings?.map { it.sourceSkinId }?.toSet().orEmpty()
                        if (hinted.isNotEmpty()) {
                            for (sid in hinted) {
                                val rec = otherTable.findSkin(sid) ?: continue
                                val existingOwner = modifiedByPack[sid]
                                if (existingOwner != null && !recordsById.getValue(sid).rawPayload.contentEquals(rec.rawPayload)) {
                                    throw ResourceFormatException(
                                        "Xung đột bản ghi heroSkin $sid giữa $existingOwner và ${rep.archiveName}.",
                                    )
                                }
                                recordsById[sid] = rec
                                modifiedByPack[sid] = rep.archiveName
                                if (sid !in mergedSkinIds) mergedSkinIds.add(sid)
                            }
                        } else {
                            for (rec in otherTable.records) {
                                val orig = baseById[rec.skinId] ?: continue
                                if (orig.rawPayload.contentEquals(rec.rawPayload)) continue
                                if (rec.skinId in firstPackChanged) continue
                                val existingOwner = modifiedByPack[rec.skinId]
                                if (existingOwner != null && !recordsById.getValue(rec.skinId).rawPayload.contentEquals(rec.rawPayload)) {
                                    throw ResourceFormatException(
                                        "Xung đột bản ghi heroSkin ${rec.skinId} giữa $existingOwner và ${rep.archiveName}.",
                                    )
                                }
                                recordsById[rec.skinId] = rec
                                modifiedByPack[rec.skinId] = rep.archiveName
                                if (rec.skinId !in mergedSkinIds) mergedSkinIds.add(rec.skinId)
                            }
                        }
                    }
                }
                val mergedOrder = baseTable.records.map { recordsById.getValue(it.skinId) }
                val mergedTable = MsesHeroSkinTable(baseTable.header, mergedOrder)
                val reEncoded = AovZstdEnvelope.encode(mergedTable.serialize(), dictionary)
                mergedPayloads["Resources/$effectiveVersion/Databin/Client/Actor/heroSkin.bytes"] = reEncoded
            }
        }

        val built = ModPackageBuilder.buildVersionedPack(
            outputZip = outputZip,
            title = title.ifBlank { "Custom Mix Pack (${inputZips.size} gói)" },
            resourceVersion = effectiveVersion,
            payloads = mergedPayloads,
            skinMappings = mergedMappings,
            extraDirectory = effectiveExtra,
            provenance = "LunarMod Custom Pack Merge (${reports.joinToString(" + ") { it.second.archiveName }})",
            exportFormat = exportFormat,
        )
        return MergedPackResult(built, inputZips.size, mergedSkinIds.sorted(), warnings)
    }
}
