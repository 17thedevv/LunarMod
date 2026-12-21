package com.lunarmod.resourcekit

import com.lunarmod.resourcekit.oodle.OodleDecompressor
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.FileOutputStream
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
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.tukaani.xz.LZMAInputStream

data class SevenZipEntryMeta(
    val path: String,
    val streamOffset: Long,
    val size: Long,
    val crc32: Long?,
)

data class SevenZipArchiveIndex(
    val totalEntries: Int,
    val files: List<SevenZipEntryMeta>,
    val packedStreamOffsetIn7z: Long,
    val packedStreamSize: Long,
    val unpackedTotalSize: Long,
    val coderIdHex: String,
)

data class ApkExtractionResult(
    val totalArchiveEntries: Int,
    val extractedCount: Int,
    val extractedTotalBytes: Long,
    val extractedPaths: List<String>,
)

/**
 * Extracts unencrypted AoV metadata resources directly from a user's installed public APK
 * (`split_assetpack.apk!/assets/game_resources.png`, 7z + Oodle method 0x22) without needing
 * third-party Resources.zip downloads, root, Shizuku, or /Android/data access.
 */
object SevenZipGameResourcesExtractor {
    private val MAGIC_7Z = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
    private const val GAME_RESOURCES_APK_ENTRY = "assets/game_resources.png"
    private const val MAX_CHUNK_UNCOMP_BYTES = 128L * 1024L * 1024L

    private data class OodleChunkHeader(
        val index: Int,
        val filePayloadOffset: Long,
        val unpackedStart: Long,
        val unpackedSize: Long,
        val windowOverlap: Long,
        val compressedSize: Long,
    ) {
        val unpackedEnd: Long get() = unpackedStart + unpackedSize
    }

    fun inspectPublicApkIndex(apkPath: Path): SevenZipArchiveIndex {
        FileChannel.open(apkPath, StandardOpenOption.READ).use { ch ->
            val (dataOffset, dataSize) = locateStoredEntryInZip(ch, GAME_RESOURCES_APK_ENTRY)
                ?: throw ResourceFormatException("Không tìm thấy $GAME_RESOURCES_APK_ENTRY (STORED) trong ${apkPath.fileName}")
            return parse7zIndex(ch, dataOffset, dataSize)
        }
    }

    fun extractFromPublicApk(
        apkPath: Path,
        resourceVersion: String,
        outputSlimZip: Path,
        shouldExtract: (String) -> Boolean,
    ): ApkExtractionResult {
        FileChannel.open(apkPath, StandardOpenOption.READ).use { ch ->
            val (dataOffset, dataSize) = locateStoredEntryInZip(ch, GAME_RESOURCES_APK_ENTRY)
                ?: throw ResourceFormatException("Không tìm thấy $GAME_RESOURCES_APK_ENTRY (STORED) trong ${apkPath.fileName}")
            return extractFrom7zSlice(ch, dataOffset, dataSize, resourceVersion, outputSlimZip, shouldExtract)
        }
    }

    fun extractFrom7zFile(
        sevenZipPath: Path,
        resourceVersion: String,
        outputSlimZip: Path,
        shouldExtract: (String) -> Boolean,
    ): ApkExtractionResult {
        FileChannel.open(sevenZipPath, StandardOpenOption.READ).use { ch ->
            return extractFrom7zSlice(ch, 0L, ch.size(), resourceVersion, outputSlimZip, shouldExtract)
        }
    }

    fun extractFrom7zSlice(
        channel: SeekableByteChannel,
        baseOffset: Long,
        sliceLength: Long,
        resourceVersion: String,
        outputSlimZip: Path,
        shouldExtract: (String) -> Boolean,
    ): ApkExtractionResult {
        val index = parse7zIndex(channel, baseOffset, sliceLength)
        if (index.coderIdHex != "22") {
            throw ResourceFormatException("Phương thức nén 7z không hỗ trợ: 0x${index.coderIdHex} (mong đợi 0x22)")
        }
        val matched = index.files.filter { shouldExtract(it.path) }.sortedBy { it.streamOffset }
        if (matched.isEmpty()) {
            throw ResourceFormatException("Không tìm thấy tệp tài nguyên phù hợp trong game_resources.png")
        }
        val maxEnd = matched.maxOf { it.streamOffset + it.size }
        val chunks = scanOodleChunks(channel, baseOffset + 32L + index.packedStreamOffsetIn7z, index.packedStreamSize)
        if (chunks.isEmpty() || chunks.last().unpackedEnd < maxEnd) {
            throw ResourceFormatException("Dữ liệu chunk Oodle không đủ để đọc tới vị trí $maxEnd")
        }

        // Partition matched entries into complete-in-chunk vs spanning a chunk boundary.
        val spanningBuffers = LinkedHashMap<String, java.io.ByteArrayOutputStream>()

        Files.createDirectories(outputSlimZip.toAbsolutePath().normalize().parent)
        val tempFile = outputSlimZip.resolveSibling(".${outputSlimZip.fileName}.${UUID.randomUUID()}.tmp")
        val extractedPaths = ArrayList<String>(matched.size)
        var totalBytes = 0L
        var prevTail: ByteArray? = null

        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tempFile.toFile()))).use { zos ->
                zos.setLevel(Deflater.DEFAULT_COMPRESSION)

                var nextEntryIdx = 0
                val activeSpanning = ArrayList<SevenZipEntryMeta>()

                for (chunk in chunks) {
                    if (chunk.unpackedStart >= maxEnd) break
                    val needNextChunk = chunks.any { it.index == chunk.index + 1 && it.unpackedStart < maxEnd }
                    val localStop = if (needNextChunk) {
                        chunk.unpackedSize.toInt()
                    } else {
                        minOf(chunk.unpackedSize, maxEnd - chunk.unpackedStart).toInt()
                    }

                    val windowPrefix: ByteArray? = if (chunk.windowOverlap > 0L) {
                        val w = chunk.windowOverlap.toInt()
                        if (prevTail == null || prevTail.size < w) {
                            throw ResourceFormatException("Thiếu dữ liệu sliding window ($w byte) cho Chunk ${chunk.index}")
                        }
                        if (prevTail.size == w) prevTail else prevTail.copyOfRange(prevTail.size - w, prevTail.size)
                    } else {
                        null
                    }

                    val compBytes = ByteArray(chunk.compressedSize.toInt())
                    readChannelFully(channel, chunk.filePayloadOffset, compBytes)
                    val decoded = OodleDecompressor.decompress(
                        input = compBytes,
                        uncompressedSize = chunk.unpackedSize.toInt(),
                        maxNeededBytes = localStop,
                        windowPrefix = windowPrefix,
                    )

                    // 1. Continue any entries that started in an earlier chunk.
                    val stillSpanning = ArrayList<SevenZipEntryMeta>()
                    for (entry in activeSpanning) {
                        val bos = spanningBuffers.getValue(entry.path)
                        val entryEnd = entry.streamOffset + entry.size
                        val sliceEnd = minOf(entryEnd, chunk.unpackedEnd)
                        val localLen = (sliceEnd - chunk.unpackedStart).toInt()
                        bos.write(decoded, 0, localLen)
                        if (sliceEnd >= entryEnd) {
                            val bytes = bos.toByteArray()
                            spanningBuffers.remove(entry.path)
                            verifyCrcAndWriteEntry(zos, resourceVersion, entry, bytes, 0, bytes.size)
                            extractedPaths.add("Resources/$resourceVersion/${entry.path}")
                            totalBytes += bytes.size
                        } else {
                            stillSpanning.add(entry)
                        }
                    }
                    activeSpanning.clear()
                    activeSpanning.addAll(stillSpanning)

                    // 2. Process entries starting inside this chunk.
                    while (nextEntryIdx < matched.size && matched[nextEntryIdx].streamOffset < chunk.unpackedEnd) {
                        val entry = matched[nextEntryIdx++]
                        val localOff = (entry.streamOffset - chunk.unpackedStart).toInt()
                        val entryEnd = entry.streamOffset + entry.size
                        if (entryEnd <= chunk.unpackedEnd) {
                            val sz = entry.size.toInt()
                            verifyCrcAndWriteEntry(zos, resourceVersion, entry, decoded, localOff, sz)
                            extractedPaths.add("Resources/$resourceVersion/${entry.path}")
                            totalBytes += sz
                        } else {
                            val firstPartLen = (chunk.unpackedEnd - entry.streamOffset).toInt()
                            val bos = java.io.ByteArrayOutputStream(entry.size.toInt())
                            bos.write(decoded, localOff, firstPartLen)
                            spanningBuffers[entry.path] = bos
                            activeSpanning.add(entry)
                        }
                    }

                    // Retain sliding-window tail only if another chunk follows.
                    val nextChunk = chunks.getOrNull(chunk.index + 1)
                    prevTail = if (needNextChunk && nextChunk != null && nextChunk.windowOverlap > 0L) {
                        val keep = nextChunk.windowOverlap.toInt()
                        if (decoded.size >= keep) {
                            decoded.copyOfRange(decoded.size - keep, decoded.size)
                        } else if (prevTail != null && prevTail.size + decoded.size >= keep) {
                            val combined = ByteArray(keep)
                            val fromPrev = keep - decoded.size
                            System.arraycopy(prevTail, prevTail.size - fromPrev, combined, 0, fromPrev)
                            System.arraycopy(decoded, 0, combined, fromPrev, decoded.size)
                            combined
                        } else {
                            decoded
                        }
                    } else {
                        null
                    }
                }

                if (activeSpanning.isNotEmpty() || nextEntryIdx < matched.size) {
                    throw ResourceFormatException("Giải nén 7z chưa hoàn tất hết các tệp đã chọn")
                }
            }
            moveReplace(tempFile, outputSlimZip)
        } finally {
            Files.deleteIfExists(tempFile)
        }
        return ApkExtractionResult(
            totalArchiveEntries = index.totalEntries,
            extractedCount = extractedPaths.size,
            extractedTotalBytes = totalBytes,
            extractedPaths = extractedPaths,
        )
    }

    private fun scanOodleChunks(
        channel: SeekableByteChannel,
        streamStartOffset: Long,
        packedStreamSize: Long,
    ): List<OodleChunkHeader> {
        val list = ArrayList<OodleChunkHeader>()
        val hdr = ByteArray(12)
        var relPos = 0L
        var unpackedCursor = 0L
        var idx = 0
        while (relPos + 12L <= packedStreamSize) {
            readChannelFully(channel, streamStartOffset + relPos, hdr)
            val uncomp = readU32LE(hdr, 0)
            val window = readU32LE(hdr, 4)
            val comp = readU32LE(hdr, 8)
            if (uncomp <= 0L || uncomp > MAX_CHUNK_UNCOMP_BYTES || comp <= 0L || relPos + 12L + comp > packedStreamSize) {
                throw ResourceFormatException("Header Oodle chunk #$idx không hợp lệ: uncomp=$uncomp window=$window comp=$comp")
            }
            list.add(
                OodleChunkHeader(
                    index = idx,
                    filePayloadOffset = streamStartOffset + relPos + 12L,
                    unpackedStart = unpackedCursor,
                    unpackedSize = uncomp,
                    windowOverlap = window,
                    compressedSize = comp,
                ),
            )
            unpackedCursor += uncomp
            relPos += 12L + comp
            idx++
        }
        return list
    }

    private fun verifyCrcAndWriteEntry(
        zos: ZipOutputStream,
        resourceVersion: String,
        entry: SevenZipEntryMeta,
        buf: ByteArray,
        offset: Int,
        length: Int,
    ) {
        if (offset < 0 || length < 0 || offset + length > buf.size) {
            throw ResourceFormatException("Tệp ${entry.path} vượt ngoài phạm vi giải nén")
        }
        if (entry.crc32 != null) {
            val crc = CRC32().apply { update(buf, offset, length) }.value
            if (crc != entry.crc32) {
                throw ResourceFormatException(
                    "Sai lệch CRC32 cho ${entry.path}: tính ${crc.toString(16)}, 7z ghi ${entry.crc32.toString(16)}",
                )
            }
        }
        val archivePath = "Resources/$resourceVersion/${entry.path}"
        zos.putNextEntry(ZipEntry(archivePath).apply { time = 0L })
        zos.write(buf, offset, length)
        zos.closeEntry()
    }

    internal fun parse7zIndex(
        channel: SeekableByteChannel,
        baseOffset: Long,
        sliceLength: Long,
    ): SevenZipArchiveIndex {
        if (sliceLength < 32L) throw ResourceFormatException("Tệp 7z quá nhỏ")
        val startHeader = ByteArray(32)
        readChannelFully(channel, baseOffset, startHeader)
        for (i in MAGIC_7Z.indices) {
            if (startHeader[i] != MAGIC_7Z[i]) throw ResourceFormatException("Sai chữ ký 7z")
        }
        val nextHeaderOffset = readU64LE(startHeader, 12)
        val nextHeaderSize = readU64LE(startHeader, 20)
        val nextHeaderCrc = readU32LE(startHeader, 28)
        if (nextHeaderOffset < 0L || nextHeaderSize <= 0L || nextHeaderSize > 16L * 1024L * 1024L ||
            32L + nextHeaderOffset + nextHeaderSize > sliceLength
        ) {
            throw ResourceFormatException("7z NextHeader vượt ngoài giới hạn tệp")
        }
        val nextHeader = ByteArray(nextHeaderSize.toInt())
        readChannelFully(channel, baseOffset + 32L + nextHeaderOffset, nextHeader)
        val actualCrc = CRC32().apply { update(nextHeader) }.value
        if (actualCrc != nextHeaderCrc) throw ResourceFormatException("Sai CRC32 của 7z NextHeader")

        val rawHeader: ByteArray = when (nextHeader[0].toInt() and 0xFF) {
            0x01 -> nextHeader
            0x17 -> decodeEncodedHeader(channel, baseOffset, nextHeader)
            else -> throw ResourceFormatException("Loại 7z header không hỗ trợ: 0x${(nextHeader[0].toInt() and 0xFF).toString(16)}")
        }
        return parseRawHeader(rawHeader)
    }

    private fun decodeEncodedHeader(
        channel: SeekableByteChannel,
        baseOffset: Long,
        nh: ByteArray,
    ): ByteArray {
        val r = Cursor(nh, 1)
        if (r.readByte() != 0x06) throw ResourceFormatException("Thiếu kPackInfo trong EncodedHeader")
        val packPos = r.readVarInt()
        val numPack = r.readVarInt().toInt()
        if (numPack != 1) throw ResourceFormatException("EncodedHeader có nhiều hơn 1 pack stream")
        var packSize = -1L
        while (true) {
            when (val id = r.readByte()) {
                0x00 -> break
                0x09 -> packSize = r.readVarInt()
                0x0A -> {
                    val allDef = r.readByte()
                    if (allDef != 0) r.skip(4 * numPack)
                }
                else -> throw ResourceFormatException("Thuộc tính kPackInfo không hỗ trợ: $id")
            }
        }
        if (r.readByte() != 0x07) throw ResourceFormatException("Thiếu kUnpackInfo trong EncodedHeader")
        if (r.readByte() != 0x0B) throw ResourceFormatException("Thiếu kFolder trong EncodedHeader")
        val numFolders = r.readVarInt().toInt()
        if (numFolders != 1) throw ResourceFormatException("EncodedHeader có $numFolders folder")
        val external = r.readByte()
        if (external != 0) throw ResourceFormatException("External folder không được hỗ trợ")
        val numCoders = r.readVarInt().toInt()
        if (numCoders != 1) throw ResourceFormatException("EncodedHeader có $numCoders coder")
        val flags = r.readByte()
        val idSize = flags and 0x0F
        val codecId = r.readBytes(idSize)
        if (codecId.size != 3 || codecId[0] != 0x03.toByte() || codecId[1] != 0x01.toByte() || codecId[2] != 0x01.toByte()) {
            throw ResourceFormatException("EncodedHeader không dùng LZMA1")
        }
        if ((flags and 0x20) == 0) throw ResourceFormatException("Thiếu thuộc tính LZMA1")
        val propSize = r.readVarInt().toInt()
        if (propSize != 5) throw ResourceFormatException("Kích thước thuộc tính LZMA1 không hợp lệ: $propSize")
        val props = r.readBytes(5)
        if (r.readByte() != 0x0C) throw ResourceFormatException("Thiếu kCodersUnpackSize")
        val unpackSize = r.readVarInt()
        if (unpackSize <= 0L || unpackSize > 32L * 1024L * 1024L || packSize <= 0L || packSize > 16L * 1024L * 1024L) {
            throw ResourceFormatException("Kích thước EncodedHeader vượt giới hạn")
        }

        val compHdr = ByteArray(packSize.toInt())
        readChannelFully(channel, baseOffset + 32L + packPos, compHdr)
        val propByte = props[0]
        val dictSize = readU32LE(props, 1).toInt()
        val out = ByteArray(unpackSize.toInt())
        LZMAInputStream(ByteArrayInputStream(compHdr), unpackSize, propByte, dictSize).use { lzma ->
            var off = 0
            while (off < out.size) {
                val n = lzma.read(out, off, out.size - off)
                if (n < 0) throw ResourceFormatException("EOF sớm khi giải nén 7z EncodedHeader")
                off += n
            }
        }
        return out
    }

    private fun parseRawHeader(raw: ByteArray): SevenZipArchiveIndex {
        val r = Cursor(raw, 0)
        if (r.readByte() != 0x01) throw ResourceFormatException("Thiếu kHeader (0x01)")

        var packPos = 0L
        var packSize = 0L
        var coderIdHex = ""
        val folderUncomp = ArrayList<Long>()
        val sizes = ArrayList<Long>()
        val crcs = ArrayList<Long?>()
        var names: List<String> = emptyList()
        val emptyStreams = HashSet<Int>()

        while (r.hasRemaining()) {
            when (val nid = r.readByte()) {
                0x00 -> break
                0x04 -> { // kMainStreamsInfo
                    var numFolders = 0
                    while (r.hasRemaining()) {
                        when (val sid = r.readByte()) {
                            0x00 -> break
                            0x06 -> { // kPackInfo
                                packPos = r.readVarInt()
                                val numPack = r.readVarInt().toInt()
                                while (true) {
                                    when (val pid = r.readByte()) {
                                        0x00 -> break
                                        0x09 -> {
                                            var sum = 0L
                                            repeat(numPack) { sum += r.readVarInt() }
                                            packSize = sum
                                        }
                                        0x0A -> {
                                            val allDef = r.readByte()
                                            if (allDef != 0) r.skip(4 * numPack)
                                            else {
                                                val nb = (numPack + 7) / 8
                                                val bits = r.readBytes(nb)
                                                for (bi in 0 until numPack) {
                                                    if ((bits[bi ushr 3].toInt() and (0x80 ushr (bi and 7))) != 0) r.skip(4)
                                                }
                                            }
                                        }
                                        else -> throw ResourceFormatException("kPackInfo tag $pid")
                                    }
                                }
                            }
                            0x07 -> { // kUnpackInfo
                                if (r.readByte() != 0x0B) throw ResourceFormatException("Thiếu kFolder")
                                numFolders = r.readVarInt().toInt()
                                val ext = r.readByte()
                                if (ext != 0) throw ResourceFormatException("External folder unsupported")
                                repeat(numFolders) {
                                    val numCoders = r.readVarInt().toInt()
                                    repeat(numCoders) {
                                        val fl = r.readByte()
                                        val cid = r.readBytes(fl and 0x0F)
                                        if (coderIdHex.isEmpty()) coderIdHex = cid.joinToString("") { "%02x".format(it) }
                                        if ((fl and 0x10) != 0) {
                                            r.readVarInt(); r.readVarInt()
                                        }
                                        if ((fl and 0x20) != 0) {
                                            val ps = r.readVarInt().toInt()
                                            r.skip(ps)
                                        }
                                    }
                                    if (numCoders > 1) {
                                        repeat(numCoders - 1) { r.readVarInt(); r.readVarInt() }
                                    }
                                }
                                if (r.readByte() != 0x0C) throw ResourceFormatException("Thiếu kCodersUnpackSize")
                                repeat(numFolders) { folderUncomp.add(r.readVarInt()) }
                                while (true) {
                                    when (val uid = r.readByte()) {
                                        0x00 -> break
                                        0x0A -> {
                                            val allDef = r.readByte()
                                            if (allDef != 0) r.skip(4 * numFolders)
                                            else {
                                                val bits = r.readBytes((numFolders + 7) / 8)
                                                for (bi in 0 until numFolders) {
                                                    if ((bits[bi ushr 3].toInt() and (0x80 ushr (bi and 7))) != 0) r.skip(4)
                                                }
                                            }
                                        }
                                        else -> throw ResourceFormatException("kUnpackInfo tag $uid")
                                    }
                                }
                            }
                            0x08 -> { // kSubStreamsInfo
                                var numUnpackStreams = IntArray(numFolders) { 1 }
                                while (true) {
                                    when (val ssid = r.readByte()) {
                                        0x00 -> break
                                        0x0D -> {
                                            numUnpackStreams = IntArray(numFolders) { r.readVarInt().toInt() }
                                        }
                                        0x09 -> {
                                            for (fi in 0 until numFolders) {
                                                val cnt = numUnpackStreams[fi]
                                                var sum = 0L
                                                repeat(cnt - 1) {
                                                    val sz = r.readVarInt()
                                                    sizes.add(sz)
                                                    sum += sz
                                                }
                                                sizes.add(folderUncomp[fi] - sum)
                                            }
                                        }
                                        0x0A -> {
                                            val allDef = r.readByte()
                                            val tot = numUnpackStreams.sum()
                                            if (allDef != 0) {
                                                repeat(tot) { crcs.add(r.readU32LE()) }
                                            } else {
                                                val bits = r.readBytes((tot + 7) / 8)
                                                for (bi in 0 until tot) {
                                                    if ((bits[bi ushr 3].toInt() and (0x80 ushr (bi and 7))) != 0) {
                                                        crcs.add(r.readU32LE())
                                                    } else {
                                                        crcs.add(null)
                                                    }
                                                }
                                            }
                                        }
                                        else -> throw ResourceFormatException("kSubStreamsInfo tag $ssid")
                                    }
                                }
                            }
                            else -> throw ResourceFormatException("kMainStreamsInfo tag $sid")
                        }
                    }
                }
                0x05 -> { // kFilesInfo
                    val numFiles = r.readVarInt().toInt()
                    while (true) {
                        val propId = r.readByte()
                        if (propId == 0x00) break
                        val propSize = r.readVarInt().toInt()
                        val propEnd = r.pos + propSize
                        when (propId) {
                            0x11 -> { // kName (UTF-16LE null-terminated)
                                val ext = r.readByte()
                                if (ext != 0) throw ResourceFormatException("External file names unsupported")
                                val strBytes = raw.copyOfRange(r.pos, propEnd)
                                val decoded = String(strBytes, Charsets.UTF_16LE)
                                names = decoded.split('\u0000').dropLast(1)
                            }
                            0x0E -> { // kEmptyStream
                                val bits = raw.copyOfRange(r.pos, propEnd)
                                for (bi in 0 until numFiles) {
                                    if ((bits[bi ushr 3].toInt() and (0x80 ushr (bi and 7))) != 0) {
                                        emptyStreams.add(bi)
                                    }
                                }
                            }
                        }
                        r.pos = propEnd
                    }
                }
                else -> throw ResourceFormatException("Unsupported 7z header section: $nid")
            }
        }

        val files = ArrayList<SevenZipEntryMeta>(sizes.size)
        var si = 0
        var off = 0L
        for (i in names.indices) {
            if (i in emptyStreams) continue
            val sz = sizes[si]
            val crc = crcs.getOrNull(si)
            si++
            files.add(SevenZipEntryMeta(names[i].replace('\\', '/'), off, sz, crc))
            off += sz
        }
        return SevenZipArchiveIndex(
            totalEntries = names.size,
            files = files,
            packedStreamOffsetIn7z = packPos,
            packedStreamSize = packSize,
            unpackedTotalSize = folderUncomp.sum(),
            coderIdHex = coderIdHex,
        )
    }

    /** Locates an uncompressed (STORED, method=0) entry inside a ZIP/APK directly via EOCD/CD. */
    private fun locateStoredEntryInZip(channel: SeekableByteChannel, targetName: String): Pair<Long, Long>? {
        val fileLen = channel.size()
        if (fileLen < 22L) return null
        val searchLen = minOf(fileLen, 65_557L).toInt()
        val tailOff = fileLen - searchLen
        val tail = ByteArray(searchLen)
        readChannelFully(channel, tailOff, tail)
        var eocdPos = -1
        for (i in searchLen - 22 downTo 0) {
            if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4B.toByte() &&
                tail[i + 2] == 0x05.toByte() && tail[i + 3] == 0x06.toByte()
            ) {
                val cLen = readU16LE(tail, i + 20)
                if (i + 22 + cLen == searchLen) {
                    eocdPos = i
                    break
                }
            }
        }
        if (eocdPos < 0) return null
        val cdSize = readU32LE(tail, eocdPos + 12)
        val cdOff = readU32LE(tail, eocdPos + 16)
        if (cdOff + cdSize > fileLen || cdSize > 32L * 1024L * 1024L) return null
        val cd = ByteArray(cdSize.toInt())
        readChannelFully(channel, cdOff, cd)

        var p = 0
        while (p + 46 <= cd.size) {
            if (cd[p] != 0x50.toByte() || cd[p + 1] != 0x4B.toByte() ||
                cd[p + 2] != 0x01.toByte() || cd[p + 3] != 0x02.toByte()
            ) break
            val method = readU16LE(cd, p + 10)
            val compSize = readU32LE(cd, p + 20)
            val uncompSize = readU32LE(cd, p + 24)
            val nameLen = readU16LE(cd, p + 28)
            val extraLen = readU16LE(cd, p + 30)
            val commentLen = readU16LE(cd, p + 32)
            val lfhOff = readU32LE(cd, p + 42)
            val name = String(cd, p + 46, nameLen, Charsets.UTF_8)
            if (name == targetName) {
                if (method != 0) throw ResourceFormatException("$targetName không ở chế độ STORED (method=$method)")
                val lfh = ByteArray(30)
                readChannelFully(channel, lfhOff, lfh)
                val lfhNameLen = readU16LE(lfh, 26)
                val lfhExtraLen = readU16LE(lfh, 28)
                return (lfhOff + 30L + lfhNameLen + lfhExtraLen) to uncompSize.coerceAtLeast(compSize)
            }
            p += 46 + nameLen + extraLen + commentLen
        }
        return null
    }

    private class Cursor(private val buf: ByteArray, var pos: Int) {
        fun hasRemaining(): Boolean = pos < buf.size
        fun readByte(): Int = buf[pos++].toInt() and 0xFF
        fun skip(n: Int) { pos += n }
        fun readBytes(n: Int): ByteArray = buf.copyOfRange(pos, pos + n).also { pos += n }
        fun readU32LE(): Long = readU32LE(buf, pos).also { pos += 4 }
        fun readVarInt(): Long {
            val first = readByte()
            var mask = 0x80
            var value = 0L
            for (i in 0 until 8) {
                if ((first and mask) == 0) {
                    return value or ((first and (mask - 1)).toLong() shl (8 * i))
                }
                value = value or (readByte().toLong() shl (8 * i))
                mask = mask ushr 1
            }
            return value
        }
    }

    private fun readChannelFully(channel: SeekableByteChannel, offset: Long, dest: ByteArray) {
        channel.position(offset)
        val bb = ByteBuffer.wrap(dest)
        while (bb.hasRemaining()) {
            val n = channel.read(bb)
            if (n < 0) throw ResourceFormatException("EOF bất ngờ tại offset $offset")
        }
    }

    private fun moveReplace(source: Path, destination: Path) {
        try {
            Files.move(source, destination, ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, destination, REPLACE_EXISTING)
        }
    }

    private fun readU16LE(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun readU32LE(b: ByteArray, o: Int): Long =
        ByteBuffer.wrap(b, o, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFF_FFFFL

    private fun readU64LE(b: ByteArray, o: Int): Long =
        ByteBuffer.wrap(b, o, 8).order(ByteOrder.LITTLE_ENDIAN).long
}
