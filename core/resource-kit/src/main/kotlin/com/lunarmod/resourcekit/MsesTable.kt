package com.lunarmod.resourcekit

import java.io.ByteArrayOutputStream

data class MsesHeader(
    val version: Int,
    val flags: Int,
    val recordCount: Int,
    val firstRecordOffset: Int,
    val rawHeader: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MsesHeader) return false
        return version == other.version && flags == other.flags &&
            recordCount == other.recordCount && firstRecordOffset == other.firstRecordOffset &&
            rawHeader.contentEquals(other.rawHeader)
    }

    override fun hashCode(): Int {
        var result = version
        result = 31 * result + flags
        result = 31 * result + recordCount
        result = 31 * result + firstRecordOffset
        result = 31 * result + rawHeader.contentHashCode()
        return result
    }
}

data class HeroSkinStructuredFields(
    val heroNameKey: String,
    val skinIndex: Int,
    val skinNameKey: String,
    val skinPicId: String,
    val tailOffset: Int,
)

data class HeroSkinRecord(
    val skinId: Int,
    val heroId: Int,
    val rawPayload: ByteArray,
    val structured: HeroSkinStructuredFields?,
    val assetTokens: List<String>,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HeroSkinRecord) return false
        return skinId == other.skinId && heroId == other.heroId &&
            rawPayload.contentEquals(other.rawPayload) &&
            structured == other.structured && assetTokens == other.assetTokens
    }

    override fun hashCode(): Int {
        var result = skinId
        result = 31 * result + heroId
        result = 31 * result + rawPayload.contentHashCode()
        result = 31 * result + (structured?.hashCode() ?: 0)
        result = 31 * result + assetTokens.hashCode()
        return result
    }
}

class MsesHeroSkinTable(
    val header: MsesHeader,
    val records: List<HeroSkinRecord>,
) {
    private val bySkinId: Map<Int, HeroSkinRecord> = records.associateBy { it.skinId }

    fun findSkin(skinId: Int): HeroSkinRecord? = bySkinId[skinId]

    fun skinsForHero(heroId: Int): List<HeroSkinRecord> = records.filter { it.heroId == heroId }

    fun heroIds(): List<Int> = records.map { it.heroId }.distinct().sorted()

    /**
     * Serializes back into an exact MSES v7 byte stream preserving the 140-byte header
     * and every record's 4-byte little-endian length prefix.
     */
    fun serialize(): ByteArray {
        val totalSize = HEADER_SIZE + records.sumOf { 4 + it.rawPayload.size }
        val out = ByteArray(totalSize)
        System.arraycopy(header.rawHeader, 0, out, 0, HEADER_SIZE)
        AovZstdEnvelope.writeInt32LE(out, COUNT_OFFSET, records.size)
        AovZstdEnvelope.writeInt32LE(out, FIRST_RECORD_OFFSET_FIELD, HEADER_SIZE)
        var cursor = HEADER_SIZE
        for (record in records) {
            AovZstdEnvelope.writeInt32LE(out, cursor, record.rawPayload.size)
            cursor += 4
            System.arraycopy(record.rawPayload, 0, out, cursor, record.rawPayload.size)
            cursor += record.rawPayload.size
        }
        return out
    }

    /**
     * Rebases [sourceSkinId]'s MSES record from [targetSkinId]'s visual/lobby metadata while
     * rewriting identity fields (0: skinId, 1: heroId, 3: skinIndex, 5: 30<heroId><skinIndex>)
     * back to [sourceSkinId], keeping valid length-prefixed MSES v7 framing.
     */
    fun rebaseSkin(sourceSkinId: Int, targetSkinId: Int, allowCrossHero: Boolean = false): MsesHeroSkinTable {
        if (sourceSkinId == targetSkinId) {
            throw ResourceFormatException("Source and target skin IDs must differ: $sourceSkinId")
        }
        val source = findSkin(sourceSkinId)
            ?: throw ResourceFormatException("Source skin ID $sourceSkinId not found in MSES table")
        val target = findSkin(targetSkinId)
            ?: throw ResourceFormatException("Target skin ID $targetSkinId not found in MSES table")
        if (!allowCrossHero && source.heroId != target.heroId) {
            throw ResourceFormatException(
                "Cross-hero skin rebase rejected: source hero ${source.heroId} != target hero ${target.heroId}",
            )
        }
        val srcFields = source.structured
            ?: throw ResourceFormatException("Source skin $sourceSkinId does not match expected heroSkin field layout")
        val dstFields = target.structured
            ?: throw ResourceFormatException("Target skin $targetSkinId does not match expected heroSkin field layout")

        val rebuiltPayload = buildRebasedPayload(
            sourceSkinId = source.skinId,
            sourceHeroId = source.heroId,
            sourceSkinIndex = srcFields.skinIndex,
            targetHeroNameKey = dstFields.heroNameKey,
            targetSkinNameKey = dstFields.skinNameKey,
            targetTail = target.rawPayload.copyOfRange(dstFields.tailOffset, target.rawPayload.size),
        )
        val newRecord = parseRecordPayload(rebuiltPayload)
        val updatedRecords = records.map { if (it.skinId == sourceSkinId) newRecord else it }
        return MsesHeroSkinTable(header.copy(recordCount = updatedRecords.size), updatedRecords)
    }

    companion object {
        const val HEADER_SIZE = 140
        const val SUPPORTED_VERSION = 7
        private const val VERSION_OFFSET = 4
        private const val FLAGS_OFFSET = 8
        private const val COUNT_OFFSET = 12
        private const val FIRST_RECORD_OFFSET_FIELD = 132
        private val ASSET_TOKEN_REGEX = Regex(
            "(?:[A-Za-z0-9_./-]+\\.(?:jpg|png)|BG_[A-Za-z0-9_./-]+|Skin_Icon_[A-Za-z0-9_./-]+|Hero_[A-Za-z0-9_./-]+)",
        )

        fun parse(data: ByteArray): MsesHeroSkinTable {
            if (data.size < HEADER_SIZE ||
                data[0] != 'M'.code.toByte() || data[1] != 'S'.code.toByte() ||
                data[2] != 'E'.code.toByte() || data[3] != 'S'.code.toByte()
            ) {
                throw ResourceFormatException("Missing MSES header")
            }
            val version = AovZstdEnvelope.readInt32LE(data, VERSION_OFFSET)
            val flags = AovZstdEnvelope.readInt32LE(data, FLAGS_OFFSET)
            val countLong = AovZstdEnvelope.readUInt32LE(data, COUNT_OFFSET)
            val firstOffsetLong = AovZstdEnvelope.readUInt32LE(data, FIRST_RECORD_OFFSET_FIELD)
            if (version != SUPPORTED_VERSION || firstOffsetLong != HEADER_SIZE.toLong()) {
                throw ResourceFormatException(
                    "Unsupported MSES layout: version=$version, firstRecordOffset=$firstOffsetLong",
                )
            }
            val maxPossible = (data.size - HEADER_SIZE) / 12
            if (countLong > maxPossible) {
                throw ResourceFormatException("Invalid MSES record count $countLong for ${data.size} bytes")
            }
            val count = countLong.toInt()
            val records = ArrayList<HeroSkinRecord>(count)
            val seenSkinIds = HashSet<Int>(count)
            var offset = HEADER_SIZE
            for (index in 0 until count) {
                if (data.size - offset < 12) {
                    throw ResourceFormatException("Truncated MSES record $index at offset $offset")
                }
                val sizeLong = AovZstdEnvelope.readUInt32LE(data, offset)
                if (sizeLong < 8L || offset + 4L + sizeLong > data.size.toLong()) {
                    throw ResourceFormatException("Invalid MSES record $index size $sizeLong at offset $offset")
                }
                val size = sizeLong.toInt()
                val payload = data.copyOfRange(offset + 4, offset + 4 + size)
                val record = parseRecordPayload(payload)
                if (!seenSkinIds.add(record.skinId)) {
                    throw ResourceFormatException("Duplicate MSES skinId ${record.skinId} at record $index")
                }
                records.add(record)
                offset += 4 + size
            }
            if (offset != data.size) {
                throw ResourceFormatException("MSES record stream ended at $offset before EOF ${data.size}")
            }
            val header = MsesHeader(
                version = version,
                flags = flags,
                recordCount = count,
                firstRecordOffset = HEADER_SIZE,
                rawHeader = data.copyOfRange(0, HEADER_SIZE),
            )
            return MsesHeroSkinTable(header, records)
        }

        internal fun parseRecordPayload(payload: ByteArray): HeroSkinRecord {
            if (payload.size < 8) {
                throw ResourceFormatException("MSES record payload shorter than 8 bytes")
            }
            val skinId = AovZstdEnvelope.readInt32LE(payload, 0)
            val heroId = AovZstdEnvelope.readInt32LE(payload, 4)
            val structured = parseStructuredHeroSkinPrefix(payload)
            val tokens = extractAssetTokens(payload)
            return HeroSkinRecord(skinId, heroId, payload, structured, tokens)
        }

        private fun parseStructuredHeroSkinPrefix(payload: ByteArray): HeroSkinStructuredFields? {
            var pos = 8
            val heroName = readLengthPrefixedString(payload, pos) ?: return null
            pos = heroName.second
            if (pos + 4 > payload.size) return null
            val skinIndex = AovZstdEnvelope.readInt32LE(payload, pos)
            if (skinIndex < 0 || skinIndex > 10_000) return null
            pos += 4
            val skinName = readLengthPrefixedString(payload, pos) ?: return null
            pos = skinName.second
            val skinPic = readLengthPrefixedString(payload, pos) ?: return null
            pos = skinPic.second
            return HeroSkinStructuredFields(
                heroNameKey = heroName.first,
                skinIndex = skinIndex,
                skinNameKey = skinName.first,
                skinPicId = skinPic.first,
                tailOffset = pos,
            )
        }

        private fun readLengthPrefixedString(payload: ByteArray, offset: Int): Pair<String, Int>? {
            if (offset + 4 > payload.size) return null
            val lenLong = AovZstdEnvelope.readUInt32LE(payload, offset)
            if (lenLong <= 0L || lenLong > 512L || offset + 4L + lenLong > payload.size.toLong()) return null
            val len = lenLong.toInt()
            val end = offset + 4 + len
            // Standard MSES strings are null-terminated.
            if (payload[end - 1] != 0.toByte()) return null
            val text = String(payload, offset + 4, len - 1, Charsets.UTF_8)
            return text to end
        }

        private fun buildRebasedPayload(
            sourceSkinId: Int,
            sourceHeroId: Int,
            sourceSkinIndex: Int,
            targetHeroNameKey: String,
            targetSkinNameKey: String,
            targetTail: ByteArray,
        ): ByteArray {
            val out = ByteArrayOutputStream(64 + targetTail.size)
            writeInt32(out, sourceSkinId)
            writeInt32(out, sourceHeroId)
            writeLengthPrefixedString(out, targetHeroNameKey)
            writeInt32(out, sourceSkinIndex)
            writeLengthPrefixedString(out, targetSkinNameKey)
            writeLengthPrefixedString(out, "30${sourceHeroId}${sourceSkinIndex}")
            out.write(targetTail)
            return out.toByteArray()
        }

        private fun writeInt32(out: ByteArrayOutputStream, value: Int) {
            out.write(value and 0xFF)
            out.write((value ushr 8) and 0xFF)
            out.write((value ushr 16) and 0xFF)
            out.write((value ushr 24) and 0xFF)
        }

        private fun writeLengthPrefixedString(out: ByteArrayOutputStream, text: String) {
            val bytes = text.toByteArray(Charsets.UTF_8)
            writeInt32(out, bytes.size + 1)
            out.write(bytes)
            out.write(0)
        }

        private fun extractAssetTokens(payload: ByteArray): List<String> {
            val sb = StringBuilder(payload.size)
            for (b in payload) {
                val c = b.toInt() and 0xFF
                sb.append(if (c in 0x20..0x7E) c.toChar() else ' ')
            }
            return ASSET_TOKEN_REGEX.findAll(sb).map { it.value }.distinct().toList()
        }
    }
}
