package com.lunarmod.resourcekit

import com.github.luben.zstd.Zstd
import com.github.luben.zstd.ZstdDictCompress
import com.github.luben.zstd.ZstdDictDecompress
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class AovEnvelopeKind {
    ZSTD_WRAPPED,
    PROTECTED_LIKELY,
    RAW_ZSTD,
    ZIP,
    MSES_RAW,
    UNITY_FS,
    UNKNOWN,
}

open class ResourceFormatException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

class ProtectedPayloadException(message: String) : ResourceFormatException(message)

interface ZstdCodec {
    fun decompress(frame: ByteArray, expectedSize: Int, dictionary: ByteArray?): ByteArray
    fun compress(raw: ByteArray, dictionary: ByteArray?, level: Int = 3): ByteArray
}

object ZstdJniCodec : ZstdCodec {
    override fun decompress(frame: ByteArray, expectedSize: Int, dictionary: ByteArray?): ByteArray {
        if (expectedSize < 0) throw ResourceFormatException("Negative decoded size: $expectedSize")
        if (dictionary != null && dictionary.isNotEmpty()) {
            val decoded = ZstdDictDecompress(dictionary).use { dict ->
                Zstd.decompress(frame, dict, expectedSize)
            }
            if (decoded.size != expectedSize) {
                throw ResourceFormatException("Zstandard decoded size mismatch: expected $expectedSize, got ${decoded.size}")
            }
            return decoded
        }
        val output = ByteArray(expectedSize)
        val result = Zstd.decompress(output, frame)
        if (Zstd.isError(result)) {
            throw ResourceFormatException("Zstandard decompression failed: ${Zstd.getErrorName(result)}")
        }
        if (result.toInt() != expectedSize) {
            throw ResourceFormatException("Zstandard decoded size mismatch: expected $expectedSize, got $result")
        }
        return output
    }

    override fun compress(raw: ByteArray, dictionary: ByteArray?, level: Int): ByteArray {
        val compressed = if (dictionary != null && dictionary.isNotEmpty()) {
            ZstdDictCompress(dictionary, level).use { dict ->
                Zstd.compress(raw, dict)
            }
        } else {
            Zstd.compress(raw, level)
        }
        if (compressed.isEmpty() && raw.isNotEmpty()) {
            throw ResourceFormatException("Zstandard compression produced empty output")
        }
        return compressed
    }
}

data class AovEnvelopeHeader(
    val kind: AovEnvelopeKind,
    val declaredDecodedSize: Int? = null,
    val zstdDictId: Long? = null,
)

object AovZstdEnvelope {
    val WRAPPER_MAGIC: ByteArray = byteArrayOf(0x22, 0x4A, 0x00, 0xEF.toByte())
    val PROTECTED_PREFIX: ByteArray = byteArrayOf(0x22, 0x4A, 0x67)
    val ZSTD_FRAME_MAGIC: ByteArray = byteArrayOf(0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte())
    private val ZIP_MAGIC: ByteArray = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val MSES_MAGIC: ByteArray = byteArrayOf(0x4D, 0x53, 0x45, 0x53)
    private val UNITY_FS_MAGIC: ByteArray = "UnityFS\u0000".toByteArray(Charsets.US_ASCII)

    const val HEADER_SIZE = 8
    const val DEFAULT_MAX_DECODED_BYTES = 16 * 1024 * 1024

    fun inspect(data: ByteArray): AovEnvelopeHeader {
        if (data.startsWith(PROTECTED_PREFIX)) {
            val declared = if (data.size >= HEADER_SIZE) readInt32LE(data, 4) else null
            return AovEnvelopeHeader(AovEnvelopeKind.PROTECTED_LIKELY, declared, null)
        }
        if (data.size >= HEADER_SIZE + 4 && data.startsWith(WRAPPER_MAGIC) && data.matchesAt(HEADER_SIZE, ZSTD_FRAME_MAGIC)) {
            val declared = readInt32LE(data, 4)
            val dictId = readZstdFrameDictId(data, HEADER_SIZE)
            return AovEnvelopeHeader(AovEnvelopeKind.ZSTD_WRAPPED, declared, dictId)
        }
        if (data.startsWith(ZSTD_FRAME_MAGIC)) {
            return AovEnvelopeHeader(AovEnvelopeKind.RAW_ZSTD, null, readZstdFrameDictId(data, 0))
        }
        if (data.startsWith(ZIP_MAGIC)) return AovEnvelopeHeader(AovEnvelopeKind.ZIP)
        if (data.startsWith(MSES_MAGIC)) return AovEnvelopeHeader(AovEnvelopeKind.MSES_RAW)
        if (data.startsWith(UNITY_FS_MAGIC)) return AovEnvelopeHeader(AovEnvelopeKind.UNITY_FS)
        return AovEnvelopeHeader(AovEnvelopeKind.UNKNOWN)
    }

    fun decode(
        data: ByteArray,
        dictionary: ByteArray?,
        maxDecodedBytes: Int = DEFAULT_MAX_DECODED_BYTES,
        codec: ZstdCodec = ZstdJniCodec,
    ): ByteArray {
        val header = inspect(data)
        return when (header.kind) {
            AovEnvelopeKind.PROTECTED_LIKELY -> throw ProtectedPayloadException(
                "Payload carries protected wrapper marker 22 4A 67; decryption is not attempted",
            )
            AovEnvelopeKind.ZSTD_WRAPPED -> {
                val expected = header.declaredDecodedSize
                    ?: throw ResourceFormatException("Missing declared decoded size")
                if (expected <= 0 || expected > maxDecodedBytes) {
                    throw ResourceFormatException("Declared decoded size $expected exceeds limit $maxDecodedBytes")
                }
                val frame = data.copyOfRange(HEADER_SIZE, data.size)
                val dictToUse = if ((header.zstdDictId ?: 0L) != 0L) {
                    dictionary ?: throw ResourceFormatException(
                        "Zstandard frame requires dictionary ID ${header.zstdDictId}, but no dictionary was supplied",
                    )
                } else {
                    null
                }
                codec.decompress(frame, expected, dictToUse)
            }
            AovEnvelopeKind.MSES_RAW -> {
                if (data.size > maxDecodedBytes) {
                    throw ResourceFormatException("Raw MSES payload exceeds limit $maxDecodedBytes")
                }
                data.copyOf()
            }
            else -> throw ResourceFormatException("Unsupported AoV resource envelope: ${header.kind}")
        }
    }

    fun encode(
        raw: ByteArray,
        dictionary: ByteArray?,
        level: Int = 3,
        codec: ZstdCodec = ZstdJniCodec,
    ): ByteArray {
        val frame = codec.compress(raw, dictionary, level)
        if (!frame.startsWith(ZSTD_FRAME_MAGIC)) {
            throw ResourceFormatException("Compressed payload is missing Zstandard frame magic")
        }
        val out = ByteArray(HEADER_SIZE + frame.size)
        System.arraycopy(WRAPPER_MAGIC, 0, out, 0, 4)
        writeInt32LE(out, 4, raw.size)
        System.arraycopy(frame, 0, out, HEADER_SIZE, frame.size)
        return out
    }

    /** Parses RFC 8878 Zstandard Frame_Header_Descriptor to extract the optional Dictionary_ID. */
    fun readZstdFrameDictId(buffer: ByteArray, frameOffset: Int = 0): Long {
        if (buffer.size < frameOffset + 5 || !buffer.matchesAt(frameOffset, ZSTD_FRAME_MAGIC)) {
            return 0L
        }
        val fhd = buffer[frameOffset + 4].toInt() and 0xFF
        val dictIdFlag = fhd and 0x03
        if (dictIdFlag == 0) return 0L
        val singleSegment = ((fhd ushr 5) and 0x01) == 1
        val dictOffset = frameOffset + 5 + if (singleSegment) 0 else 1
        return when (dictIdFlag) {
            1 -> if (buffer.size >= dictOffset + 1) (buffer[dictOffset].toLong() and 0xFFL) else 0L
            2 -> if (buffer.size >= dictOffset + 2) {
                ((buffer[dictOffset].toLong() and 0xFFL) or ((buffer[dictOffset + 1].toLong() and 0xFFL) shl 8))
            } else 0L
            else -> if (buffer.size >= dictOffset + 4) readUInt32LE(buffer, dictOffset) else 0L
        }
    }

    internal fun readInt32LE(data: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(data, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int

    internal fun readUInt32LE(data: ByteArray, offset: Int): Long =
        readInt32LE(data, offset).toLong() and 0xFFFF_FFFFL

    internal fun writeInt32LE(data: ByteArray, offset: Int, value: Int) {
        data[offset] = (value and 0xFF).toByte()
        data[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        data[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean = matchesAt(0, prefix)

    private fun ByteArray.matchesAt(offset: Int, prefix: ByteArray): Boolean {
        if (offset < 0 || size < offset + prefix.size) return false
        for (i in prefix.indices) {
            if (this[offset + i] != prefix[i]) return false
        }
        return true
    }
}
