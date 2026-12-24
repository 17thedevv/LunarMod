// SPDX-License-Identifier: GPL-3.0-or-later
// Based on the Kraken decompressor, Copyright (C) 2016 Powzix.
// Modified for LunarMod as a Kotlin port. See LICENSES/GPL-3.0-or-later.txt.
package com.lunarmod.resourcekit.oodle

import com.lunarmod.resourcekit.ResourceFormatException
import java.util.Arrays

/**
 * Pure-Kotlin Oodle Leviathan (0x0C) and Kraken (0x06) decompressor for unencrypted game resource
 * containers (such as 7z method 0x22 in public APK `assets/game_resources.png`).
 *
 * Ported from open-source `oozextract` / `powzix/ooz` (GPL-3.0 upstream; see THIRD_PARTY_NOTICES.md).
 * Does not perform decryption or key recovery.
 */
object OodleDecompressor {
    private const val LARGE_BLOCK = 0x40000 // 256 KiB
    private const val DECODER_KRAKEN = 0x06
    private const val DECODER_LEVIATHAN = 0x0C

    /**
     * Decompresses an Oodle Leviathan/Kraken stream up to at least [maxNeededBytes] (rounded up
     * to a 256 KiB quantum boundary, capped at [uncompressedSize]).
     *
     * When [windowPrefix] is supplied (e.g. the trailing `windowOverlap` bytes from a preceding
     * chunk in a 7z method `0x22` solid stream), it is placed immediately before the newly decoded
     * bytes so LZ back-references can reach into the overlap window; the returned array contains
     * only the newly decoded chunk bytes (without the prefix).
     */
    fun decompress(
        input: ByteArray,
        inputOffset: Int = 0,
        inputLength: Int = input.size - inputOffset,
        uncompressedSize: Int,
        maxNeededBytes: Int = uncompressedSize,
        windowPrefix: ByteArray? = null,
    ): ByteArray {
        if (uncompressedSize < 0) throw ResourceFormatException("Negative uncompressedSize: $uncompressedSize")
        if (uncompressedSize == 0) return ByteArray(0)
        val stopAt = maxNeededBytes.coerceIn(1, uncompressedSize)
        val allocSize = minOf(uncompressedSize, ((stopAt + LARGE_BLOCK - 1) / LARGE_BLOCK) * LARGE_BLOCK)
        val prefixLen = windowPrefix?.size ?: 0
        val output = ByteArray(prefixLen + allocSize)
        if (windowPrefix != null && prefixLen > 0) {
            System.arraycopy(windowPrefix, 0, output, 0, prefixLen)
        }
        decompressInto(input, inputOffset, inputLength, output, prefixLen, uncompressedSize, stopAt)
        return if (prefixLen == 0) {
            output
        } else {
            output.copyOfRange(prefixLen, prefixLen + allocSize)
        }
    }

    private fun decompressInto(
        input: ByteArray,
        inputOffset: Int,
        inputLength: Int,
        output: ByteArray,
        prefixLen: Int,
        totalUncompressedSize: Int,
        stopAt: Int,
    ) {
        val inputEnd = inputOffset + inputLength
        var inPos = inputOffset
        var bytesWritten = 0
        var outputBase = 0
        var decoderType = 0
        var restartDecoder = false
        var uncompressedBlock = false
        var useChecksums = false

        val scratch = ByteArray(LARGE_BLOCK + 64)
        val tmp = ByteArray(LARGE_BLOCK + 64)

        while (bytesWritten < stopAt && bytesWritten < totalUncompressedSize) {
            if ((bytesWritten and 0x3FFFF) == 0) {
                if (inPos + 2 > inputEnd) throw ResourceFormatException("Truncated Oodle block header at $inPos")
                val b1 = input[inPos++].toInt() and 0xFF
                val b2 = input[inPos++].toInt() and 0xFF
                if ((b1 and 0x0F) != 0x0C || ((b1 ushr 4) and 3) != 0) {
                    throw ResourceFormatException("Invalid Oodle block header: 0x${"%02x%02x".format(b1, b2)}")
                }
                restartDecoder = ((b1 ushr 7) and 1) == 1
                uncompressedBlock = ((b1 ushr 6) and 1) == 1
                decoderType = b2 and 0x7F
                useChecksums = (b2 ushr 7) != 0
                if (decoderType != DECODER_LEVIATHAN && decoderType != DECODER_KRAKEN) {
                    throw ResourceFormatException("Unsupported Oodle decoder type: 0x${decoderType.toString(16)}")
                }
            }

            if (bytesWritten == 0) {
                // Keep outputBase at 0 when a sliding window prefix is preloaded unless restart resets it.
                outputBase = if (prefixLen > 0 && !restartDecoder) 0 else prefixLen
                restartDecoder = false
            } else if (restartDecoder) {
                outputBase = prefixLen + bytesWritten
                restartDecoder = false
            }

            val dstBytesLeft = minOf(totalUncompressedSize - bytesWritten, LARGE_BLOCK)
            if (uncompressedBlock) {
                if (inPos + dstBytesLeft > inputEnd) throw ResourceFormatException("Truncated uncompressed Oodle block")
                System.arraycopy(input, inPos, output, prefixLen + bytesWritten, dstBytesLeft)
                inPos += dstBytesLeft
                bytesWritten += dstBytesLeft
                continue
            }

            if (inPos + 3 > inputEnd) throw ResourceFormatException("Truncated Oodle quantum header")
            val qv = ((input[inPos].toInt() and 0xFF) shl 16) or
                ((input[inPos + 1].toInt() and 0xFF) shl 8) or
                (input[inPos + 2].toInt() and 0xFF)
            inPos += 3
            val qSize = qv and 0x3FFFF
            if (qSize == 0x3FFFF) {
                if ((qv ushr 18) == 1) {
                    if (inPos >= inputEnd) throw ResourceFormatException("Truncated Oodle memset quantum")
                    val fillByte = input[inPos++]
                    Arrays.fill(output, prefixLen + bytesWritten, prefixLen + bytesWritten + dstBytesLeft, fillByte)
                    bytesWritten += dstBytesLeft
                    continue
                }
                throw ResourceFormatException("Unsupported special Oodle quantum header: 0x${qv.toString(16)}")
            }

            val compressedSize = qSize + 1
            if (useChecksums) {
                if (inPos + 3 > inputEnd) throw ResourceFormatException("Truncated Oodle quantum checksum")
                inPos += 3
            }
            if (inPos + compressedSize > inputEnd) {
                throw ResourceFormatException("Truncated Oodle quantum payload: need $compressedSize at $inPos")
            }

            val core = DecoderCore(
                input = input,
                inputStart = inPos,
                inputLen = compressedSize,
                output = output,
                outputBase = outputBase,
                outputOffset = (prefixLen + bytesWritten) - outputBase,
                outLen = dstBytesLeft,
                scratch = scratch,
                tmp = tmp,
            )
            val consumed = core.decodeQuantum(decoderType)
            if (consumed != compressedSize) {
                throw ResourceFormatException("Oodle quantum consumed $consumed != expected $compressedSize at out=$bytesWritten")
            }
            inPos += compressedSize
            bytesWritten += dstBytesLeft
        }
    }
}

private const val BUF_INPUT = 1
private const val BUF_OUTPUT = 2
private const val BUF_SCRATCH = 3
private const val BUF_TEMP = 4

private class BitReader(
    val bufId: Int,
    var p: Int,
    var pEnd: Int,
    var bits: Int = 0,
    var bitpos: Int = 24,
) {
    fun refill(core: DecoderCore) {
        val buf = core.buf(bufId)
        while (bitpos > 0) {
            if (p < pEnd) {
                bits = bits or ((buf[p].toInt() and 0xFF) shl bitpos)
            }
            bitpos -= 8
            p++
        }
    }

    fun refillBackwards(core: DecoderCore) {
        val buf = core.buf(bufId)
        while (bitpos > 0) {
            p--
            if (p >= pEnd) {
                bits = bits or ((buf[p].toInt() and 0xFF) shl bitpos)
            }
            bitpos -= 8
        }
    }

    fun readBit(core: DecoderCore): Boolean {
        refill(core)
        val r = bits ushr 31
        bits = bits shl 1
        bitpos++
        return r != 0
    }

    fun readBitNoRefill(): Boolean {
        val r = bits ushr 31
        bits = bits shl 1
        bitpos++
        return r != 0
    }

    fun readBitsNoRefill(n: Int): Int {
        val r = bits ushr (32 - n)
        bits = bits shl n
        bitpos += n
        return r
    }

    fun readBitsNoRefillZero(n: Int): Int {
        val r = (bits ushr 1) ushr (31 - n)
        bits = bits shl n
        bitpos += n
        return r
    }

    fun readMoreThan24Bits(core: DecoderCore, n: Int): Int {
        var rv: Int
        if (n <= 24) {
            rv = readBitsNoRefillZero(n)
        } else {
            rv = readBitsNoRefill(24) shl (n - 24)
            refill(core)
            rv += readBitsNoRefill(n - 24)
        }
        refill(core)
        return rv
    }

    fun readMoreThan24BitsB(core: DecoderCore, n: Int): Int {
        var rv: Int
        if (n <= 24) {
            rv = readBitsNoRefillZero(n)
        } else {
            rv = readBitsNoRefill(24) shl (n - 24)
            refillBackwards(core)
            rv += readBitsNoRefill(n - 24)
        }
        refillBackwards(core)
        return rv
    }

    fun readDistance(core: DecoderCore, v: Int): Int {
        var rv: Int
        if (v < 0xF0) {
            val n = (v ushr 4) + 4
            val w = (bits or 1).rotateLeft(n)
            bitpos += n
            val m = (2 shl n) - 1
            bits = w and m.inv()
            rv = ((w and m) shl 4) + (v and 0xF) - 248
        } else {
            val n = v - 0xF0 + 4
            val w = (bits or 1).rotateLeft(n)
            bitpos += n
            val m = (2 shl n) - 1
            bits = w and m.inv()
            rv = 8322816 + ((w and m) shl 12)
            refill(core)
            rv += bits ushr 20
            bitpos += 12
            bits = bits shl 12
        }
        refill(core)
        return rv
    }

    fun readDistanceB(core: DecoderCore, v: Int): Int {
        var rv: Int
        if (v < 0xF0) {
            val n = (v ushr 4) + 4
            val w = (bits or 1).rotateLeft(n)
            bitpos += n
            val m = (2 shl n) - 1
            bits = w and m.inv()
            rv = ((w and m) shl 4) + (v and 0xF) - 248
        } else {
            val n = v - 0xF0 + 4
            val w = (bits or 1).rotateLeft(n)
            bitpos += n
            val m = (2 shl n) - 1
            bits = w and m.inv()
            rv = 8322816 + ((w and m) shl 12)
            refillBackwards(core)
            rv += bits ushr 20
            bitpos += 12
            bits = bits shl 12
        }
        refillBackwards(core)
        return rv
    }

    fun readLength(core: DecoderCore): Int {
        var n = bits.countLeadingZeroBits()
        if (n > 12) throw ResourceFormatException("Invalid Oodle length leading zeros: $n")
        bitpos += n
        bits = bits shl n
        refill(core)
        n += 7
        bitpos += n
        val rv = (bits ushr (32 - n)) - 64
        bits = bits shl n
        refill(core)
        return rv
    }

    fun readLengthB(core: DecoderCore): Int {
        var n = bits.countLeadingZeroBits()
        if (n > 12) throw ResourceFormatException("Invalid Oodle backwards length leading zeros: $n")
        bitpos += n
        bits = bits shl n
        refillBackwards(core)
        n += 7
        bitpos += n
        val rv = (bits ushr (32 - n)) - 64
        bits = bits shl n
        refillBackwards(core)
        return rv
    }

    fun readFluff(numSymbols: Int): Int {
        if (numSymbols == 256) return 0
        var x = 257 - numSymbols
        if (x > numSymbols) x = numSymbols
        x *= 2
        val y = (31 - (x - 1).countLeadingZeroBits()) + 1
        val v = (bits.toLong() and 0xFFFF_FFFFL) ushr (32 - y)
        val z = (1L shl y) - x.toLong()
        return if ((v ushr 1) >= z) {
            bits = bits shl y
            bitpos += y
            (v - z).toInt()
        } else {
            bits = bits shl (y - 1)
            bitpos += y - 1
            (v ushr 1).toInt()
        }
    }

    fun leadingZeros(): Int = bits.countLeadingZeroBits()
}

private class BitReader2(
    val bufId: Int,
    var p: Int,
    val pEnd: Int,
    var bitpos: Int,
)

private class HuffRevLut(
    val bits2len: ByteArray,
    val bits2sym: ByteArray,
)

private class TansLut(
    val x: IntArray,
    val bitsX: ByteArray,
    val symbol: ByteArray,
    val w: IntArray,
)

private class TansData {
    var aUsed: Int = 0
    var bUsed: Int = 0
    val a: IntArray = IntArray(256)
    val b: IntArray = IntArray(256)
}

private class DecoderCore(
    val input: ByteArray,
    val inputStart: Int,
    val inputLen: Int,
    val output: ByteArray,
    val outputBase: Int,
    outputOffset: Int,
    outLen: Int,
    val scratch: ByteArray,
    val tmp: ByteArray,
) {
    private var src: Int = inputStart
    private val inputEnd: Int = inputStart + inputLen
    private var dst: Int = outputBase + outputOffset
    private val dstEnd: Int = dst + outLen

    fun buf(id: Int): ByteArray = when (id) {
        BUF_INPUT -> input
        BUF_OUTPUT -> output
        BUF_SCRATCH -> scratch
        BUF_TEMP -> tmp
        else -> throw ResourceFormatException("Invalid internal buffer id: $id")
    }

    private fun getByte(bufId: Int, idx: Int): Int = buf(bufId)[idx].toInt() and 0xFF

    private fun getLe2(bufId: Int, idx: Int): Int {
        val b = buf(bufId)
        return (b[idx].toInt() and 0xFF) or ((b[idx + 1].toInt() and 0xFF) shl 8)
    }

    private fun getLe3(bufId: Int, idx: Int): Int {
        val b = buf(bufId)
        return (b[idx].toInt() and 0xFF) or
            ((b[idx + 1].toInt() and 0xFF) shl 8) or
            ((b[idx + 2].toInt() and 0xFF) shl 16)
    }

    private fun getLe4(bufId: Int, idx: Int): Int {
        val b = buf(bufId)
        return (b[idx].toInt() and 0xFF) or
            ((b[idx + 1].toInt() and 0xFF) shl 8) or
            ((b[idx + 2].toInt() and 0xFF) shl 16) or
            ((b[idx + 3].toInt() and 0xFF) shl 24)
    }

    private fun getLe4Padded(bufId: Int, idx: Int): Int {
        val b = buf(bufId)
        val len = b.size
        if (idx + 4 <= len) {
            return (b[idx].toInt() and 0xFF) or
                ((b[idx + 1].toInt() and 0xFF) shl 8) or
                ((b[idx + 2].toInt() and 0xFF) shl 16) or
                ((b[idx + 3].toInt() and 0xFF) shl 24)
        }
        var v = 0
        if (idx < len) v = v or (b[idx].toInt() and 0xFF)
        if (idx + 1 < len) v = v or ((b[idx + 1].toInt() and 0xFF) shl 8)
        if (idx + 2 < len) v = v or ((b[idx + 2].toInt() and 0xFF) shl 16)
        if (idx + 3 < len) v = v or ((b[idx + 3].toInt() and 0xFF) shl 24)
        return v
    }

    private fun getBe2(bufId: Int, idx: Int): Int {
        val b = buf(bufId)
        return ((b[idx].toInt() and 0xFF) shl 8) or (b[idx + 1].toInt() and 0xFF)
    }

    private fun getBe3(bufId: Int, idx: Int): Int {
        val b = buf(bufId)
        return ((b[idx].toInt() and 0xFF) shl 16) or
            ((b[idx + 1].toInt() and 0xFF) shl 8) or
            (b[idx + 2].toInt() and 0xFF)
    }

    private fun getBe4(bufId: Int, idx: Int): Int {
        val b = buf(bufId)
        return ((b[idx].toInt() and 0xFF) shl 24) or
            ((b[idx + 1].toInt() and 0xFF) shl 16) or
            ((b[idx + 2].toInt() and 0xFF) shl 8) or
            (b[idx + 3].toInt() and 0xFF)
    }

    private fun getBe4Padded(bufId: Int, idx: Int): Int {
        val b = buf(bufId)
        val len = b.size
        if (idx + 4 <= len) {
            return ((b[idx].toInt() and 0xFF) shl 24) or
                ((b[idx + 1].toInt() and 0xFF) shl 16) or
                ((b[idx + 2].toInt() and 0xFF) shl 8) or
                (b[idx + 3].toInt() and 0xFF)
        }
        var v = 0
        if (idx < len) v = v or ((b[idx].toInt() and 0xFF) shl 24)
        if (idx + 1 < len) v = v or ((b[idx + 1].toInt() and 0xFF) shl 16)
        if (idx + 2 < len) v = v or ((b[idx + 2].toInt() and 0xFF) shl 8)
        if (idx + 3 < len) v = v or (b[idx + 3].toInt() and 0xFF)
        return v
    }

    private fun copyBytes(dstId: Int, dstOff: Int, srcId: Int, srcOff: Int, n: Int) {
        if (n <= 0) return
        System.arraycopy(buf(srcId), srcOff, buf(dstId), dstOff, n)
    }

    private fun repeatCopy(dstOff: Int, srcId: Int, srcOff: Int, n: Int) {
        if (n <= 0) return
        if (srcId != BUF_OUTPUT || dstOff - srcOff >= n || dstOff < srcOff) {
            System.arraycopy(buf(srcId), srcOff, output, dstOff, n)
        } else {
            var d = dstOff
            var s = srcOff
            val end = dstOff + n
            while (d < end) {
                output[d++] = output[s++]
            }
        }
    }

    private fun copyAdd(dstOff: Int, lhsId: Int, lhsOff: Int, rhsOff: Int, n: Int) {
        if (n <= 0) return
        val lhs = buf(lhsId)
        var i = 0
        while (i < n) {
            output[dstOff + i] = ((lhs[lhsOff + i].toInt() + output[rhsOff + i].toInt()) and 0xFF).toByte()
            i++
        }
    }

    fun decodeQuantum(decoderType: Int): Int {
        while (dst < dstEnd) {
            val dstCount = minOf(dstEnd - dst, 0x20000)
            if (inputEnd - src < 4) throw ResourceFormatException("Truncated Oodle chunk header")
            val chunkHdr = getBe3(BUF_INPUT, src)
            val srcUsed: Int
            if ((chunkHdr and 0x800000) == 0) {
                val res = decodeBytes(BUF_OUTPUT, dst, BUF_INPUT, src, inputEnd, dstCount, forceMemmove = false, scratchId = BUF_SCRATCH, scratchOff = 0)
                if (res.decodedSize != dstCount) {
                    throw ResourceFormatException("Entropy chunk size ${res.decodedSize} != $dstCount")
                }
                srcUsed = res.consumed
            } else {
                src += 3
                srcUsed = chunkHdr and 0x7FFFF
                val mode = (chunkHdr ushr 19) and 0xF
                if (srcUsed > inputEnd - src) throw ResourceFormatException("Oodle chunk exceeds input bounds")
                if (srcUsed < dstCount) {
                    if (decoderType == 0x0C) {
                        decodeLeviathan(mode, src, src + srcUsed, dst, dstCount)
                    } else {
                        decodeKraken(mode, src, src + srcUsed, dst, dstCount)
                    }
                } else if (srcUsed == dstCount && mode == 0) {
                    System.arraycopy(input, src, output, dst, dstCount)
                } else {
                    throw ResourceFormatException("Invalid Oodle chunk size=$srcUsed dstCount=$dstCount mode=$mode")
                }
            }
            src += srcUsed
            dst += dstCount
        }
        return src - inputStart
    }

    // ---- Leviathan (0x0C) ----

    private fun decodeLeviathan(mode: Int, srcStart: Int, srcEnd: Int, dstCurStart: Int, dstSize: Int) {
        if (mode > 5) throw ResourceFormatException("Invalid Leviathan mode: $mode")
        if (srcEnd - srcStart < 13) throw ResourceFormatException("Truncated Leviathan chunk")

        val offset = dstCurStart - outputBase
        var s = srcStart
        var d = dstCurStart
        if (offset == 0) {
            System.arraycopy(input, s, output, d, 8)
            d += 8
            s += 8
        }

        var tmpOff = 0
        var offsScaling = 0
        var packedOffsExtra = -1
        val offsStreamLimit = dstSize / 3

        val packedOffs: Int
        val offsStreamSize: Int
        if ((getByte(BUF_INPUT, s) and 0x80) == 0) {
            val r = decodeBytes(BUF_TEMP, tmpOff, BUF_INPUT, s, srcEnd, offsStreamLimit, false, BUF_SCRATCH, 0)
            packedOffs = r.outPtr
            offsStreamSize = r.decodedSize
            s += r.consumed
            tmpOff += offsStreamSize
        } else {
            offsScaling = getByte(BUF_INPUT, s) - 127
            s++
            val r = decodeBytes(BUF_TEMP, tmpOff, BUF_INPUT, s, srcEnd, offsStreamLimit, false, BUF_SCRATCH, 0)
            packedOffs = r.outPtr
            offsStreamSize = r.decodedSize
            s += r.consumed
            tmpOff += offsStreamSize
            if (offsScaling != 1) {
                val r2 = decodeBytes(BUF_TEMP, tmpOff, BUF_INPUT, s, srcEnd, offsStreamLimit, false, BUF_SCRATCH, 0)
                if (r2.decodedSize != offsStreamSize) throw ResourceFormatException("Leviathan scaled offset count mismatch")
                packedOffsExtra = r2.outPtr
                s += r2.consumed
                tmpOff += r2.decodedSize
            }
        }

        val rLen = decodeBytes(BUF_TEMP, tmpOff, BUF_INPUT, s, srcEnd, dstSize / 5, false, BUF_SCRATCH, 0)
        val packedLen = rLen.outPtr
        val lenStreamSize = rLen.decodedSize
        s += rLen.consumed
        tmpOff += lenStreamSize

        val offsStream = IntArray(offsStreamSize)
        val lenStream = IntArray(lenStreamSize)
        val litPtrs = IntArray(16)
        val litLens = IntArray(16)
        val multiCmdPtrs = IntArray(8)
        val multiCmdLens = IntArray(8)

        if (mode <= 1) {
            val rLit = decodeBytes(BUF_TEMP, tmpOff, BUF_INPUT, s, srcEnd, dstSize, true, BUF_SCRATCH, 0)
            litPtrs[0] = rLit.outPtr
            litLens[0] = rLit.decodedSize
            s += rLit.consumed
            tmpOff += rLit.decodedSize
        } else {
            val arrCount = when (mode) {
                2 -> 2
                3 -> 4
                else -> 16
            }
            val mr = decodeMultiArray(BUF_INPUT, s, srcEnd, BUF_TEMP, tmpOff, tmp.size, arrCount, litPtrs, litLens, true, BUF_SCRATCH, 0)
            s += mr.consumed
            tmpOff += mr.totalSize
        }

        if (s >= srcEnd) throw ResourceFormatException("Truncated Leviathan command stream")
        val flag = getByte(BUF_INPUT, s)
        val singleCmdPtr: Int
        val cmdStreamSize: Int
        if ((flag and 0x80) == 0) {
            val rCmd = decodeBytes(BUF_TEMP, tmpOff, BUF_INPUT, s, srcEnd, dstSize, true, BUF_SCRATCH, 0)
            singleCmdPtr = rCmd.outPtr
            cmdStreamSize = rCmd.decodedSize
            s += rCmd.consumed
            tmpOff += cmdStreamSize
        } else {
            if (flag != 0x83) throw ResourceFormatException("Invalid Leviathan multi-cmd flag: 0x${flag.toString(16)}")
            s++
            val mr = decodeMultiArray(BUF_INPUT, s, srcEnd, BUF_TEMP, tmpOff, tmp.size, 8, multiCmdPtrs, multiCmdLens, true, BUF_SCRATCH, 0)
            singleCmdPtr = -1
            cmdStreamSize = mr.totalSize
            s += mr.consumed
            tmpOff += cmdStreamSize
        }

        unpackOffsets(s, srcEnd, BUF_TEMP, packedOffs, packedOffsExtra, offsScaling, BUF_TEMP, packedLen, offsStream, lenStream)

        // Execute Leviathan LZ runs
        val curDstEnd = dstCurStart + dstSize
        val matchZoneEnd = if (dstSize >= 16) curDstEnd - 16 else dstCurStart
        val recentOffs = IntArray(16)
        for (i in 8..14) recentOffs[i] = -8
        var lastOffset = -8
        var offsIdx = 0
        var lenHead = 0
        var lenTail = lenStream.size

        // Mode state
        var lit0 = litPtrs[0]
        var lit1 = litPtrs[1]
        val subMask = if (mode == 3) 3 else 15
        val subStreams = IntArray(16)
        val o1Next = ByteArray(16)
        if (mode == 3 || mode == 5) {
            for (i in 0..subMask) {
                subStreams[i] = litPtrs[(i - dstCurStart) and subMask]
            }
        } else if (mode == 4) {
            for (i in 0 until 16) {
                o1Next[i] = tmp[litPtrs[i]]
                subStreams[i] = litPtrs[i] + 1
            }
        }

        var cmdLeft = cmdStreamSize
        val useMultiCmd = singleCmdPtr < 0
        val multiCmdCur = IntArray(8)
        if (useMultiCmd) {
            for (i in 0 until 8) multiCmdCur[i] = multiCmdPtrs[(i - dstCurStart) and 7]
        }
        var singleCmdPos = singleCmdPtr
        val singleCmdEnd = singleCmdPtr + cmdStreamSize

        while (true) {
            val cmd: Int
            if (useMultiCmd) {
                if (cmdLeft == 0) break
                cmdLeft--
                val slot = d and 7
                val p = multiCmdCur[slot]
                cmd = tmp[p].toInt() and 0xFF
                multiCmdCur[slot] = p + 1
            } else {
                if (singleCmdPos >= singleCmdEnd) break
                cmd = tmp[singleCmdPos++].toInt() and 0xFF
            }

            val offsIndex = cmd ushr 5
            var matchLen = (cmd and 7) + 2
            recentOffs[15] = if (offsIdx < offsStream.size) offsStream[offsIdx] else 0

            // Copy literals for this mode
            when (mode) {
                0 -> {
                    var litLen = (cmd ushr 3) and 3
                    if (litLen == 3) litLen = lenStream[lenHead++] and 0xFFFFFF
                    copyAdd(d, BUF_TEMP, lit0, d + lastOffset, litLen)
                    d += litLen
                    lit0 += litLen
                }
                1 -> {
                    var litLen = (cmd ushr 3) and 3
                    if (litLen == 3) litLen = lenStream[lenHead++] and 0xFFFFFF
                    System.arraycopy(tmp, lit0, output, d, litLen)
                    d += litLen
                    lit0 += litLen
                }
                2 -> {
                    val litCmd = cmd and 0x18
                    if (litCmd != 0) {
                        var litLen = litCmd ushr 3
                        if (litLen == 3) litLen = lenStream[lenHead++] and 0xFFFFFF
                        if (litLen <= 0 || litLen >= matchZoneEnd - d) {
                            throw ResourceFormatException("Leviathan LamSub litlen out of bounds: $litLen")
                        }
                        litLen--
                        output[d] = ((tmp[lit1++].toInt() + output[d + lastOffset].toInt()) and 0xFF).toByte()
                        d++
                        copyAdd(d, BUF_TEMP, lit0, d + lastOffset, litLen)
                        d += litLen
                        lit0 += litLen
                    }
                }
                3, 5 -> {
                    val litCmd = cmd and 0x18
                    if (litCmd == 0x18) {
                        val litLen = lenStream[lenHead++] and 0xFFFFFF
                        if (litLen > matchZoneEnd - d) throw ResourceFormatException("Leviathan SubAnd litlen OOB")
                        repeat(litLen) {
                            val slot = d and subMask
                            val lp = subStreams[slot]
                            output[d] = ((tmp[lp].toInt() + output[d + lastOffset].toInt()) and 0xFF).toByte()
                            subStreams[slot] = lp + 1
                            d++
                        }
                    } else if (litCmd != 0) {
                        val count = if (litCmd == 0x10) 2 else 1
                        repeat(count) {
                            val slot = d and subMask
                            val lp = subStreams[slot]
                            output[d] = ((tmp[lp].toInt() + output[d + lastOffset].toInt()) and 0xFF).toByte()
                            subStreams[slot] = lp + 1
                            d++
                        }
                    }
                }
                4 -> {
                    val litCmd = cmd and 0x18
                    if (litCmd != 0) {
                        val litLen = if (litCmd == 0x18) lenStream[lenHead++] else if (litCmd == 0x10) 2 else 1
                        var ctx = output[d - 1].toInt() and 0xFF
                        repeat(litLen) {
                            val slot = ctx ushr 4
                            val b = o1Next[slot]
                            ctx = b.toInt() and 0xFF
                            output[d++] = b
                            val lp = subStreams[slot]
                            o1Next[slot] = tmp[lp]
                            subStreams[slot] = lp + 1
                        }
                    }
                }
            }

            lastOffset = recentOffs[offsIndex + 8]
            System.arraycopy(recentOffs, offsIndex, recentOffs, offsIndex + 1, 8)
            recentOffs[8] = lastOffset
            if (offsIndex == 7) offsIdx++

            val copyFrom = d + lastOffset
            if (copyFrom < outputBase) throw ResourceFormatException("Leviathan match before window base")
            if (matchLen == 9) {
                if (lenTail <= lenHead) throw ResourceFormatException("Leviathan len stream underflow")
                matchLen = lenStream[--lenTail] + 6
                if (matchLen > (curDstEnd - d) - 8) throw ResourceFormatException("Leviathan long match OOB")
            }
            repeatCopy(d, BUF_OUTPUT, copyFrom, matchLen)
            d += matchLen
        }

        if (offsIdx != offsStream.size || lenHead != lenTail) {
            throw ResourceFormatException("Leviathan stream remainder: offs=${offsStream.size - offsIdx}, lens=${lenTail - lenHead}")
        }

        // Copy final literals
        val finalLen = curDstEnd - d
        if (finalLen < 0) throw ResourceFormatException("Leviathan dst overrun")
        if (finalLen > 0) {
            when (mode) {
                0 -> copyAdd(d, BUF_TEMP, lit0, d + lastOffset, finalLen)
                1 -> System.arraycopy(tmp, lit0, output, d, finalLen)
                2 -> {
                    output[d] = ((tmp[lit1++].toInt() + output[d + lastOffset].toInt()) and 0xFF).toByte()
                    d++
                    copyAdd(d, BUF_TEMP, lit0, d + lastOffset, finalLen - 1)
                }
                3, 5 -> {
                    repeat(finalLen) {
                        val slot = d and subMask
                        val lp = subStreams[slot]
                        output[d] = ((tmp[lp].toInt() + output[d + lastOffset].toInt()) and 0xFF).toByte()
                        subStreams[slot] = lp + 1
                        d++
                    }
                }
                4 -> {
                    var ctx = output[d - 1].toInt() and 0xFF
                    repeat(finalLen) {
                        val slot = ctx ushr 4
                        val b = o1Next[slot]
                        ctx = b.toInt() and 0xFF
                        output[d++] = b
                        val lp = subStreams[slot]
                        o1Next[slot] = tmp[lp]
                        subStreams[slot] = lp + 1
                    }
                }
            }
        }
    }

    // ---- Kraken (0x06) ----

    private fun decodeKraken(mode: Int, srcStart: Int, srcEnd: Int, dstCurStart: Int, dstSize: Int) {
        if (mode > 1) throw ResourceFormatException("Invalid Kraken mode: $mode")
        if (srcEnd - srcStart < 13) throw ResourceFormatException("Truncated Kraken chunk")
        val offset = dstCurStart - outputBase
        var s = srcStart
        var d = dstCurStart
        if (offset == 0) {
            System.arraycopy(input, s, output, d, 8)
            d += 8
            s += 8
        }
        if ((getByte(BUF_INPUT, s) and 0x80) != 0) {
            throw ResourceFormatException("Unsupported Kraken excess flag")
        }

        var scOff = 0
        val rLit = decodeBytes(BUF_SCRATCH, scOff, BUF_INPUT, s, srcEnd, dstSize, false, BUF_SCRATCH, scOff)
        val litPtr = rLit.outPtr
        val litSize = rLit.decodedSize
        s += rLit.consumed
        scOff += litSize

        val rCmd = decodeBytes(BUF_SCRATCH, scOff, BUF_INPUT, s, srcEnd, dstSize, false, BUF_SCRATCH, scOff)
        val cmdPtr = rCmd.outPtr
        val cmdSize = rCmd.decodedSize
        s += rCmd.consumed
        scOff += cmdSize

        var offsScaling = 0
        var packedOffsExtra = -1
        val packedOffs: Int
        val offsSize: Int
        if ((getByte(BUF_INPUT, s) and 0x80) != 0) {
            offsScaling = getByte(BUF_INPUT, s) - 127
            s++
            val r = decodeBytes(BUF_SCRATCH, scOff, BUF_INPUT, s, srcEnd, cmdSize, false, BUF_SCRATCH, scOff)
            packedOffs = r.outPtr
            offsSize = r.decodedSize
            s += r.consumed
            scOff += offsSize
            if (offsScaling != 1) {
                val r2 = decodeBytes(BUF_SCRATCH, scOff, BUF_INPUT, s, srcEnd, offsSize, false, BUF_SCRATCH, scOff)
                packedOffsExtra = r2.outPtr
                s += r2.consumed
                scOff += r2.decodedSize
            }
        } else {
            val r = decodeBytes(BUF_SCRATCH, scOff, BUF_INPUT, s, srcEnd, cmdSize, false, BUF_SCRATCH, scOff)
            packedOffs = r.outPtr
            offsSize = r.decodedSize
            s += r.consumed
            scOff += offsSize
        }

        val rLen = decodeBytes(BUF_SCRATCH, scOff, BUF_INPUT, s, srcEnd, dstSize ushr 2, false, BUF_SCRATCH, scOff)
        val packedLen = rLen.outPtr
        val lenSize = rLen.decodedSize
        s += rLen.consumed

        val offsStream = IntArray(offsSize)
        val lenStream = IntArray(lenSize)
        unpackOffsets(s, srcEnd, BUF_SCRATCH, packedOffs, packedOffsExtra, offsScaling, BUF_SCRATCH, packedLen, offsStream, lenStream)

        val curDstEnd = dstCurStart + dstSize
        var cmdPos = cmdPtr
        val cmdEnd = cmdPtr + cmdSize
        var litPos = litPtr
        var offsIdx = 0
        var lenIdx = 0
        val recentOffs = IntArray(7)
        recentOffs[3] = -8
        recentOffs[4] = -8
        recentOffs[5] = -8
        var lastOffset = -8

        while (cmdPos < cmdEnd) {
            val f = scratch[cmdPos++].toInt() and 0xFF
            var litLen = f and 3
            val offsIndex = f ushr 6
            var matchLen = (f ushr 2) and 0xF
            if (litLen == 3) litLen = lenStream[lenIdx++]
            recentOffs[6] = if (offsIdx < offsStream.size) offsStream[offsIdx] else 0

            if (mode == 0) {
                copyAdd(d, BUF_SCRATCH, litPos, d + lastOffset, litLen)
            } else {
                System.arraycopy(scratch, litPos, output, d, litLen)
            }
            d += litLen
            litPos += litLen

            val off = recentOffs[offsIndex + 3]
            System.arraycopy(recentOffs, offsIndex, recentOffs, offsIndex + 1, 3)
            recentOffs[3] = off
            lastOffset = off
            if (offsIndex == 3) offsIdx++

            val copyFrom = d + off
            val ml = if (matchLen != 15) matchLen + 2 else 14 + lenStream[lenIdx++]
            repeatCopy(d, BUF_OUTPUT, copyFrom, ml)
            d += ml
        }

        val finalLen = curDstEnd - d
        if (mode == 0) {
            copyAdd(d, BUF_SCRATCH, litPos, d + lastOffset, finalLen)
        } else {
            System.arraycopy(scratch, litPos, output, d, finalLen)
        }
    }

    // ---- Shared Entropy, Offset, Huffman, TANS, RLE, MultiArray decoders ----

    private fun unpackOffsets(
        srcStart: Int,
        srcEnd: Int,
        offsBufId: Int,
        packedOffsStart: Int,
        packedOffsExtraStart: Int,
        multiDistScale: Int,
        lenBufId: Int,
        packedLenStart: Int,
        offsStream: IntArray,
        lenStream: IntArray,
    ) {
        val bitsA = BitReader(BUF_INPUT, srcStart, srcEnd)
        bitsA.refill(this)
        val bitsB = BitReader(BUF_INPUT, srcEnd, srcStart)
        bitsB.refillBackwards(this)

        if ((bitsB.bits.toLong() and 0xFFFF_FFFFL) < 0x2000L) {
            throw ResourceFormatException("Invalid Oodle offset header bits")
        }
        var n = bitsB.leadingZeros()
        bitsB.bitpos += n
        bitsB.bits = bitsB.bits shl n
        bitsB.refillBackwards(this)
        n++
        val u32LenStreamSize = (bitsB.bits ushr (32 - n)) - 1
        bitsB.bitpos += n
        bitsB.bits = bitsB.bits shl n
        bitsB.refillBackwards(this)

        var pOffs = packedOffsStart
        val offsBuf = buf(offsBufId)
        if (multiDistScale == 0) {
            var i = 0
            while (i < offsStream.size) {
                offsStream[i] = -bitsA.readDistance(this, offsBuf[pOffs++].toInt() and 0xFF)
                if (i + 1 < offsStream.size) {
                    offsStream[i + 1] = -bitsB.readDistanceB(this, offsBuf[pOffs++].toInt() and 0xFF)
                }
                i += 2
            }
        } else {
            var i = 0
            while (i < offsStream.size) {
                val cmd0 = offsBuf[pOffs++].toInt() and 0xFF
                val sh0 = cmd0 ushr 3
                if (sh0 > 26) throw ResourceFormatException("Invalid scaled offset shift $sh0")
                val offs0 = ((8 + (cmd0 and 7)) shl sh0) or bitsA.readMoreThan24Bits(this, sh0)
                offsStream[i] = 8 - offs0
                if (i + 1 < offsStream.size) {
                    val cmd1 = offsBuf[pOffs++].toInt() and 0xFF
                    val sh1 = cmd1 ushr 3
                    if (sh1 > 26) throw ResourceFormatException("Invalid scaled offset shift $sh1")
                    val offs1 = ((8 + (cmd1 and 7)) shl sh1) or bitsB.readMoreThan24BitsB(this, sh1)
                    offsStream[i + 1] = 8 - offs1
                }
                i += 2
            }
            if (multiDistScale != 1) {
                var pExtra = packedOffsExtraStart
                for (j in offsStream.indices) {
                    offsStream[j] = offsStream[j] * multiDistScale - (offsBuf[pExtra++].toInt() and 0xFF)
                }
            }
        }

        if (u32LenStreamSize > 512) throw ResourceFormatException("u32 len stream exceeds 512: $u32LenStreamSize")
        val u32LenBuf = IntArray(u32LenStreamSize)
        for (i in 0 until u32LenStreamSize) {
            u32LenBuf[i] = if ((i and 1) == 0) bitsA.readLength(this) else bitsB.readLengthB(this)
        }

        bitsA.p -= (24 - bitsA.bitpos) shr 3
        bitsB.p += (24 - bitsB.bitpos) shr 3
        if (bitsA.p != bitsB.p) {
            throw ResourceFormatException("Oodle offset bitreaders did not meet: ${bitsA.p} != ${bitsB.p}")
        }

        var pLen = packedLenStart
        val lenBuf = buf(lenBufId)
        var u32Idx = 0
        for (i in lenStream.indices) {
            var v = lenBuf[pLen++].toInt() and 0xFF
            if (v == 255) {
                v = u32LenBuf[u32Idx++] + 255
            }
            lenStream[i] = v + 3
        }
        if (u32Idx != u32LenStreamSize) throw ResourceFormatException("Unused u32 length entries")
    }

    private data class DecodeBytesResult(val consumed: Int, val decodedSize: Int, val outPtr: Int)

    private fun decodeBytes(
        dstId: Int,
        dstOff: Int,
        srcId: Int,
        srcStart: Int,
        srcEnd: Int,
        outputSize: Int,
        forceMemmove: Boolean,
        scratchId: Int,
        scratchOff: Int,
    ): DecodeBytesResult {
        var s = srcStart
        if (srcEnd - s < 2) throw ResourceFormatException("Truncated Oodle entropy block")
        val b0 = getByte(srcId, s)
        val chunkType = (b0 ushr 4) and 7
        if (chunkType == 0) {
            val srcSize: Int
            if (b0 >= 0x80) {
                srcSize = ((b0 shl 8) or getByte(srcId, s + 1)) and 0xFFF
                s += 2
            } else {
                srcSize = getBe3(srcId, s)
                if ((srcSize and 0x3FFFF.inv()) != 0) throw ResourceFormatException("Reserved bits in raw entropy block")
                s += 3
            }
            if (srcSize > outputSize || srcSize > srcEnd - s) throw ResourceFormatException("Raw entropy block OOB")
            val outPtr = if (forceMemmove || srcId != dstId) {
                copyBytes(dstId, dstOff, srcId, s, srcSize)
                dstOff
            } else {
                s
            }
            return DecodeBytesResult(s + srcSize - srcStart, srcSize, outPtr)
        }

        val srcSize: Int
        val dstSize: Int
        if (b0 >= 0x80) {
            if (srcEnd - s < 3) throw ResourceFormatException("Truncated short entropy header")
            val bits = getBe3(srcId, s)
            srcSize = bits and 0x3FF
            dstSize = srcSize + ((bits ushr 10) and 0x3FF) + 1
            s += 3
        } else {
            if (srcEnd - s < 5) throw ResourceFormatException("Truncated long entropy header")
            val bits = getBe4(srcId, s + 1)
            srcSize = bits and 0x3FFFF
            dstSize = (((bits ushr 18) or (b0 shl 14)) and 0x3FFFF) + 1
            if (srcSize >= dstSize) throw ResourceFormatException("Invalid entropy sizes $srcSize >= $dstSize")
            s += 5
        }
        if (srcSize > srcEnd - s || dstSize > outputSize) {
            throw ResourceFormatException("Entropy block bounds error: srcSize=$srcSize dstSize=$dstSize max=$outputSize")
        }
        val nextScratchOff = if (dstId == BUF_SCRATCH && scratchId == BUF_SCRATCH) scratchOff + dstSize else scratchOff

        val used = when (chunkType) {
            1 -> decodeTans(srcId, s, srcSize, dstId, dstOff, dstSize)
            2, 4 -> decodeHuffman(srcId, s, srcSize, dstId, dstOff, dstSize, chunkType ushr 1)
            3 -> decodeRle(srcId, s, srcSize, dstId, dstOff, dstSize, scratchId, nextScratchOff)
            5 -> decodeRecursive(srcId, s, srcSize, dstId, dstOff, dstSize, scratchId, nextScratchOff)
            else -> throw ResourceFormatException("Unknown Oodle entropy type: $chunkType")
        }
        if (used != srcSize) {
            throw ResourceFormatException("Entropy type $chunkType consumed $used != $srcSize")
        }
        return DecodeBytesResult(s + srcSize - srcStart, dstSize, dstOff)
    }

    private fun decodeHuffman(
        srcId: Int,
        srcStart: Int,
        srcSize: Int,
        dstId: Int,
        dstOff: Int,
        outputSize: Int,
        huffType: Int,
    ): Int {
        val srcEnd = srcStart + srcSize
        val bits = BitReader(srcId, srcStart, srcEnd)
        bits.refill(this)

        val codePrefix = BASE_PREFIX.copyOf()
        val syms = ByteArray(1280)
        val numSyms = if (!bits.readBitNoRefill()) {
            huffReadCodeLengthsOld(bits, syms, codePrefix)
        } else if (!bits.readBitNoRefill()) {
            huffReadCodeLengthsNew(bits, syms, codePrefix)
        } else {
            throw ResourceFormatException("Invalid Huffman code length mode")
        }
        var s = bits.p - ((24 - bits.bitpos) / 8)
        if (numSyms == 1) {
            Arrays.fill(buf(dstId), dstOff, dstOff + outputSize, syms[0])
            return srcSize
        }

        val revLut = makeHuffRevLut(codePrefix, syms)
        if (huffType == 1) {
            if (srcEnd - s < 3) throw ResourceFormatException("Truncated Huffman 3-stream header")
            val splitMid = getLe2(srcId, s)
            s += 2
            huffDecode3Streams(srcId, s, s + splitMid, srcEnd, dstId, dstOff, dstOff + outputSize, revLut)
        } else {
            if (srcEnd - s < 6) throw ResourceFormatException("Truncated Huffman 6-stream header")
            val halfOut = (outputSize + 1) ushr 1
            val splitMid = getLe3(srcId, s)
            s += 3
            val srcMid = s + splitMid
            val splitLeft = getLe2(srcId, s)
            s += 2
            val splitRight = getLe2(srcId, srcMid)
            huffDecode3Streams(srcId, s, s + splitLeft, srcMid, dstId, dstOff, dstOff + halfOut, revLut)
            huffDecode3Streams(srcId, srcMid + 2, srcMid + 2 + splitRight, srcEnd, dstId, dstOff + halfOut, dstOff + outputSize, revLut)
        }
        return srcSize
    }

    private fun huffDecode3Streams(
        srcId: Int,
        srcStart: Int,
        srcMidOrig: Int,
        srcEndOrig: Int,
        dstId: Int,
        dstStart: Int,
        dstEndOrig: Int,
        lut: HuffRevLut,
    ) {
        val srcBuf = buf(srcId)
        val dstBuf = buf(dstId)
        val b2l = lut.bits2len
        val b2s = lut.bits2sym

        var s = srcStart
        var sBits = 0
        var sPos = 0

        var sm = srcMidOrig
        var smBits = 0
        var smPos = 0

        var se = srcEndOrig
        var seBits = 0
        var sePos = 0

        var d = dstStart
        var dEnd = dstEndOrig

        if (se - sm >= 4 && dEnd - d >= 6) {
            dEnd -= 5
            se -= 4
            while (d < dEnd && s <= sm && sm <= se) {
                sBits = sBits or (getLe4(srcId, s) shl sPos)
                s += (31 - sPos) shr 3
                seBits = seBits or (getBe4(srcId, se) shl sePos)
                se -= (31 - sePos) shr 3
                smBits = smBits or (getLe4(srcId, sm) shl smPos)
                sm += (31 - smPos) shr 3

                sPos = sPos or 0x18
                sePos = sePos or 0x18
                smPos = smPos or 0x18

                var k = sBits and 0x7FF
                var n = b2l[k].toInt() and 0xFF
                sBits = sBits ushr n
                sPos -= n
                dstBuf[d] = b2s[k]

                k = seBits and 0x7FF
                n = b2l[k].toInt() and 0xFF
                seBits = seBits ushr n
                sePos -= n
                dstBuf[d + 1] = b2s[k]

                k = smBits and 0x7FF
                n = b2l[k].toInt() and 0xFF
                smBits = smBits ushr n
                smPos -= n
                dstBuf[d + 2] = b2s[k]

                k = sBits and 0x7FF
                n = b2l[k].toInt() and 0xFF
                sBits = sBits ushr n
                sPos -= n
                dstBuf[d + 3] = b2s[k]

                k = seBits and 0x7FF
                n = b2l[k].toInt() and 0xFF
                seBits = seBits ushr n
                sePos -= n
                dstBuf[d + 4] = b2s[k]

                k = smBits and 0x7FF
                n = b2l[k].toInt() and 0xFF
                smBits = smBits ushr n
                smPos -= n
                dstBuf[d + 5] = b2s[k]

                d += 6
            }
            dEnd += 5
            s -= sPos shr 3
            sPos = sPos and 7
            se += 4 + (sePos shr 3)
            sePos = sePos and 7
            sm -= smPos shr 3
            smPos = smPos and 7
        }

        while (d < dEnd) {
            if (sm - s <= 1) {
                if (sm - s == 1) sBits = sBits or ((srcBuf[s].toInt() and 0xFF) shl sPos)
            } else {
                sBits = sBits or (getLe2(srcId, s) shl sPos)
            }
            var k = sBits and 0x7FF
            var n = b2l[k].toInt() and 0xFF
            sPos -= n
            sBits = sBits ushr n
            dstBuf[d++] = b2s[k]
            s += (7 - sPos) shr 3
            sPos = sPos and 7

            if (d < dEnd) {
                if (se - sm <= 1) {
                    if (se - sm == 1) {
                        val mid = srcBuf[sm].toInt() and 0xFF
                        seBits = seBits or (mid shl sePos)
                        smBits = smBits or (mid shl smPos)
                    }
                } else {
                    val v = getLe2(srcId, se - 2)
                    seBits = seBits or ((((v ushr 8) or (v shl 8)) and 0xFFFF) shl sePos)
                    smBits = smBits or (getLe2(srcId, sm) shl smPos)
                }
                k = seBits and 0x7FF
                dstBuf[d++] = b2s[k]
                n = b2l[k].toInt() and 0xFF
                sePos -= n
                seBits = seBits ushr n
                se -= (7 - sePos) shr 3
                sePos = sePos and 7

                if (d < dEnd) {
                    k = smBits and 0x7FF
                    dstBuf[d++] = b2s[k]
                    n = b2l[k].toInt() and 0xFF
                    smPos -= n
                    smBits = smBits ushr n
                    sm += (7 - smPos) shr 3
                    smPos = smPos and 7
                }
            }
        }
        if (s != srcMidOrig || se != sm) {
            throw ResourceFormatException("Huffman streams did not align: s=$s vs $srcMidOrig, se=$se vs sm=$sm")
        }
    }

    private fun makeHuffRevLut(prefixCur: IntArray, syms: ByteArray): HuffRevLut {
        val lenLut = ByteArray(2048)
        val symLut = ByteArray(2048)
        var curSlot = 0
        for (i in 1..10) {
            val start = BASE_PREFIX[i]
            val count = prefixCur[i] - start
            if (count != 0) {
                val step = 1 shl (11 - i)
                val numToSet = count shl (11 - i)
                Arrays.fill(lenLut, curSlot, curSlot + numToSet, i.toByte())
                for (j in 0 until count) {
                    val dst = curSlot + step * j
                    Arrays.fill(symLut, dst, dst + step, syms[start + j])
                }
                curSlot += numToSet
            }
        }
        val count11 = prefixCur[11] - BASE_PREFIX[11]
        if (count11 != 0) {
            Arrays.fill(lenLut, curSlot, curSlot + count11, 11.toByte())
            System.arraycopy(syms, BASE_PREFIX[11], symLut, curSlot, count11)
            curSlot += count11
        }
        if (curSlot != 2048) throw ResourceFormatException("Incomplete Huffman LUT: $curSlot != 2048")
        val revLen = ByteArray(2048)
        val revSym = ByteArray(2048)
        for (i in 0 until 2048) {
            val r = Integer.reverse(i) ushr 21
            revLen[i] = lenLut[r]
            revSym[i] = symLut[r]
        }
        return HuffRevLut(revLen, revSym)
    }

    private fun huffReadCodeLengthsOld(bits: BitReader, syms: ByteArray, codePrefix: IntArray): Int {
        if (bits.readBitNoRefill()) {
            var sym = 0
            var numSymbols = 0
            var avgBitsX4 = 32
            val forcedBits = bits.readBitsNoRefill(2)
            val thres = 1L shl (31 - (20 ushr forcedBits))
            var skipInitialZeros = bits.readBit(this)
            while (sym != 256) {
                if (skipInitialZeros) {
                    skipInitialZeros = false
                } else {
                    if ((bits.bits and 0xFF000000.toInt()) == 0) throw ResourceFormatException("Invalid gamma zero run")
                    sym += bits.readBitsNoRefill(2 * (bits.leadingZeros() + 1)) - 1
                    if (sym >= 256) break
                }
                bits.refill(this)
                if ((bits.bits and 0xFF000000.toInt()) == 0) throw ResourceFormatException("Invalid gamma symbol count")
                var n = bits.readBitsNoRefill(2 * (bits.leadingZeros() + 1)) - 1
                if (sym + n > 256) throw ResourceFormatException("Huffman symbol overflow")
                bits.refill(this)
                numSymbols += n
                while (n > 0) {
                    if ((bits.bits.toLong() and 0xFFFF_FFFFL) < thres) throw ResourceFormatException("Gamma code too large")
                    val lz = bits.leadingZeros()
                    val v = bits.readBitsNoRefill(lz + forcedBits + 1) + ((lz - 1) shl forcedBits)
                    val codelen = (-(v and 1) xor (v ushr 1)) + ((avgBitsX4 + 2) shr 2)
                    if (codelen !in 1..11) throw ResourceFormatException("Invalid Huffman codelen: $codelen")
                    avgBitsX4 = codelen + ((3 * avgBitsX4 + 2) shr 2)
                    bits.refill(this)
                    syms[codePrefix[codelen]++] = sym.toByte()
                    sym++
                    n--
                }
            }
            if (sym != 256 || numSymbols < 2) throw ResourceFormatException("Malformed old Huffman lengths")
            return numSymbols
        } else {
            val numSymbols = bits.readBitsNoRefill(8)
            if (numSymbols == 0) throw ResourceFormatException("Zero sparse Huffman symbols")
            if (numSymbols == 1) {
                syms[0] = bits.readBitsNoRefill(8).toByte()
            } else {
                val codelenBits = bits.readBitsNoRefill(3)
                if (codelenBits > 4) throw ResourceFormatException("Invalid sparse codelenBits: $codelenBits")
                for (i in 0 until numSymbols) {
                    bits.refill(this)
                    val sym = bits.readBitsNoRefill(8).toByte()
                    val codelen = bits.readBitsNoRefillZero(codelenBits) + 1
                    syms[codePrefix[codelen]++] = sym
                }
            }
            return numSymbols
        }
    }

    private fun huffReadCodeLengthsNew(bits: BitReader, syms: ByteArray, codePrefix: IntArray): Int {
        val forcedBits = bits.readBitsNoRefill(2)
        val numSymbols = bits.readBitsNoRefill(8) + 1
        val fluff = bits.readFluff(numSymbols)
        val codeLen = ByteArray(512)
        val br2 = BitReader2(
            bufId = bits.bufId,
            p = bits.p - ((24 - bits.bitpos + 7) shr 3),
            pEnd = bits.pEnd,
            bitpos = (bits.bitpos - 24) and 7,
        )
        decodeGolombRiceLengths(codeLen, numSymbols + fluff, br2)
        decodeGolombRiceBits(codeLen, numSymbols, forcedBits, br2)

        bits.bitpos = 24
        bits.p = br2.p
        bits.bits = 0
        bits.refill(this)
        bits.bits = bits.bits shl br2.bitpos
        bits.bitpos += br2.bitpos

        var runningSum = 0x1E
        for (i in 0 until numSymbols) {
            var v = codeLen[i].toInt() and 0xFF
            v = ((v and 1).inv() + 1) xor (v ushr 1)
            val cl = v + (runningSum shr 2) + 1
            if (cl !in 1..11) throw ResourceFormatException("Invalid new Huffman codelen: $cl")
            codeLen[i] = cl.toByte()
            runningSum += v
        }

        val ranges = convertToRanges(numSymbols, fluff, codeLen, bits)
        var cp = 0
        for (r in ranges) {
            var sym = r ushr 16
            val num = r and 0xFFFF
            for (k in 0 until num) {
                val cl = codeLen[cp + k].toInt() and 0xFF
                syms[codePrefix[cl]++] = sym.toByte()
                sym++
            }
            cp += num
        }
        return numSymbols
    }

    private fun decodeGolombRiceLengths(dst: ByteArray, dstLen: Int, br: BitReader2) {
        val srcBuf = buf(br.bufId)
        var p = br.p
        val pEnd = br.pEnd
        if (p >= pEnd) throw ResourceFormatException("Golomb-Rice length EOF")
        var count = -br.bitpos
        var v = (srcBuf[p++].toInt() and 0xFF) and (255 ushr br.bitpos)
        var outPos = 0
        while (true) {
            if (v == 0) {
                count += 8
            } else {
                val x = K_RICE_CODE_BITS2VALUE[v]
                val rem = dstLen - outPos
                val w0 = count + (x and 0x0F0F0F0F)
                val len0 = minOf(rem, 4)
                for (i in 0 until len0) dst[outPos + i] = ((w0 ushr (8 * i)) and 0xFF).toByte()
                if (rem > 4) {
                    val w1 = (x ushr 4) and 0x0F0F0F0F
                    val len1 = minOf(rem - 4, 4)
                    for (i in 0 until len1) dst[outPos + 4 + i] = ((w1 ushr (8 * i)) and 0xFF).toByte()
                }
                val step = K_RICE_CODE_BITS2LEN[v]
                if (rem <= step) {
                    for (k in rem until step) v = v and (v - 1)
                    break
                }
                outPos += step
                count = x ushr 28
            }
            if (p >= pEnd) throw ResourceFormatException("Golomb-Rice length overrun")
            v = srcBuf[p++].toInt() and 0xFF
        }
        var bitpos = 0
        if ((v and 1) == 0) {
            bitpos = 8 - v.countTrailingZeroBits()
            p--
        }
        br.p = p
        br.bitpos = bitpos
    }

    private fun decodeGolombRiceBits(dst: ByteArray, dstLen: Int, bitcount: Int, br: BitReader2) {
        if (bitcount == 0) return
        var p = br.p
        val bitpos = br.bitpos
        val bitsRequired = bitpos + bitcount * dstLen
        val bytesRequired = (bitsRequired + 7) ushr 3
        if (bytesRequired >= br.pEnd - p) throw ResourceFormatException("Golomb-Rice bits OOB")
        br.p = p + (bitsRequired ushr 3)
        br.bitpos = bitsRequired and 7

        var outPos = 0
        while (outPos < dstLen) {
            val be4 = getBe4Padded(br.bufId, p).toLong() and 0xFFFF_FFFFL
            val expanded: Long = when (bitcount) {
                1 -> {
                    var b = (be4 ushr (24 - bitpos)) and 0xFFL
                    p += 1
                    b = (b or (b shl 28)) and 0x0000_000F_0000_000FL
                    b = (b or (b shl 14)) and 0x0003_0003_0003_0003L
                    (b or (b shl 7)) and 0x0101_0101_0101_0101L
                }
                2 -> {
                    var b = (be4 ushr (16 - bitpos)) and 0xFFFFL
                    p += 2
                    b = (b or (b shl 24)) and 0x0000_00FF_0000_00FFL
                    b = (b or (b shl 12)) and 0x000F_000F_000F_000FL
                    (b or (b shl 6)) and 0x0303_0303_0303_0303L
                }
                3 -> {
                    var b = (be4 ushr (8 - bitpos)) and 0xFFFFFFL
                    p += 3
                    b = (b or (b shl 20)) and 0x0000_0FFF_0000_0FFFL
                    b = (b or (b shl 10)) and 0x003F_003F_003F_003FL
                    (b or (b shl 5)) and 0x0707_0707_0707_0707L
                }
                else -> throw ResourceFormatException("Invalid Golomb-Rice bitcount: $bitcount")
            }
            val len = minOf(dstLen - outPos, 8)
            var cur = 0L
            for (i in 0 until len) cur = cur or ((dst[outPos + i].toLong() and 0xFFL) shl (8 * i))
            val combined = (cur shl bitcount) + java.lang.Long.reverseBytes(expanded)
            for (i in 0 until len) dst[outPos + i] = ((combined ushr (8 * i)) and 0xFFL).toByte()
            outPos += len
        }
    }

    /** Packs each HuffRange as (symbol << 16) | num. */
    private fun convertToRanges(numSymbols: Int, fluff: Int, syms: ByteArray, bits: BitReader): IntArray {
        var symIdx = 0
        var symLen = numSymbols
        if ((fluff and 1) != 0) {
            bits.refill(this)
            val v = syms[symLen++].toInt() and 0xFF
            if (v >= 8) throw ResourceFormatException("Invalid initial range gap $v")
            symIdx = bits.readBitsNoRefill(v + 1) + (1 shl (v + 1)) - 1
        }
        var symsUsed = 0
        val numRanges = fluff ushr 1
        val ranges = IntArray(numRanges + 1)
        for (i in 0 until numRanges) {
            bits.refill(this)
            val v0 = syms[symLen++].toInt() and 0xFF
            if (v0 >= 9) throw ResourceFormatException("Invalid range count bits $v0")
            val num = bits.readBitsNoRefillZero(v0) + (1 shl v0)
            val v1 = syms[symLen++].toInt() and 0xFF
            if (v1 >= 8) throw ResourceFormatException("Invalid range gap bits $v1")
            val space = bits.readBitsNoRefill(v1 + 1) + (1 shl (v1 + 1)) - 1
            ranges[i] = (symIdx shl 16) or num
            symsUsed += num
            symIdx += num + space
        }
        if (symIdx >= 256 || symsUsed >= numSymbols || symIdx + numSymbols - symsUsed > 256) {
            throw ResourceFormatException("Invalid Huffman ranges")
        }
        ranges[numRanges] = (symIdx shl 16) or (numSymbols - symsUsed)
        return ranges
    }

    private fun decodeRecursive(
        srcId: Int,
        srcStart: Int,
        srcSize: Int,
        dstId: Int,
        dstOff: Int,
        outputSize: Int,
        scratchId: Int,
        scratchOff: Int,
    ): Int {
        if (srcSize < 6) throw ResourceFormatException("Truncated recursive entropy block")
        val byte0 = getByte(srcId, srcStart)
        val n = byte0 and 0x7F
        if (n < 2) throw ResourceFormatException("Invalid recursive sub-block count $n")
        val srcEnd = srcStart + srcSize
        val outEnd = dstOff + outputSize
        if ((byte0 and 0x80) == 0) {
            var s = srcStart + 1
            var d = dstOff
            for (i in 0 until n) {
                val r = decodeBytes(dstId, d, srcId, s, srcEnd, outEnd - d, true, scratchId, scratchOff)
                d += r.decodedSize
                s += r.consumed
            }
            if (d != outEnd) throw ResourceFormatException("Recursive entropy size mismatch")
            return s - srcStart
        } else {
            val singlePtr = IntArray(1)
            val singleLen = IntArray(1)
            val mr = decodeMultiArray(srcId, srcStart, srcEnd, dstId, dstOff, outEnd, 1, singlePtr, singleLen, true, scratchId, scratchOff)
            if (dstOff + mr.totalSize != outEnd) throw ResourceFormatException("Recursive multi-array size mismatch")
            return mr.consumed
        }
    }

    private data class MultiArrayResult(val consumed: Int, val totalSize: Int)

    private fun decodeMultiArray(
        srcId: Int,
        srcStart: Int,
        srcEnd: Int,
        dstId: Int,
        dstStart: Int,
        dstEnd: Int,
        arrayCount: Int,
        outPtrs: IntArray,
        outLens: IntArray,
        forceMemmove: Boolean,
        scratchId: Int,
        scratchStart: Int,
    ): MultiArrayResult {
        var s = srcStart
        if (srcEnd - s < 4) throw ResourceFormatException("Truncated multi-array header")
        val headerByte = getByte(srcId, s++)
        if ((headerByte and 0x80) == 0) throw ResourceFormatException("Invalid multi-array header byte")
        val numArraysInFile = headerByte and 0x3F

        var d = dstStart
        var totalSize = 0
        if (numArraysInFile == 0) {
            for (i in 0 until arrayCount) {
                val r = decodeBytes(dstId, d, srcId, s, srcEnd, dstEnd - d, forceMemmove, scratchId, scratchStart)
                outPtrs[i] = r.outPtr
                outLens[i] = r.decodedSize
                d += r.decodedSize
                s += r.consumed
                totalSize += r.decodedSize
            }
            return MultiArrayResult(s - srcStart, totalSize)
        }

        val entropyData = IntArray(63)
        val entropySize = IntArray(63)
        var scCur = scratchStart
        for (i in 0 until numArraysInFile) {
            val r = decodeBytes(scratchId, scCur, srcId, s, srcEnd, Int.MAX_VALUE, forceMemmove, scratchId, scCur)
            entropyData[i] = r.outPtr
            entropySize[i] = r.decodedSize
            scCur += r.decodedSize
            totalSize += r.decodedSize
            s += r.consumed
        }

        val q = getLe2(srcId, s)
        s += 2
        val numIndexes = getBlockSize(srcId, s, srcEnd, totalSize)
        var numLens = numIndexes - arrayCount

        var intervalLenLog2 = scCur
        scCur += numIndexes
        var intervalIndexes = scCur
        scCur += numIndexes
        val scBuf = buf(scratchId)

        if ((q and 0x8000) != 0) {
            val r = decodeBytes(scratchId, intervalIndexes, srcId, s, srcEnd, numIndexes, true, scratchId, scCur)
            if (r.decodedSize != numIndexes) throw ResourceFormatException("Multi-array index count mismatch")
            intervalIndexes = r.outPtr
            s += r.consumed
            for (i in 0 until numIndexes) {
                val t = scBuf[intervalIndexes + i].toInt() and 0xFF
                scBuf[intervalLenLog2 + i] = (t ushr 4).toByte()
                scBuf[intervalIndexes + i] = (t and 0xF).toByte()
            }
            numLens = numIndexes
        } else {
            val lenLog2Size = numIndexes - arrayCount
            val rIdx = decodeBytes(scratchId, intervalIndexes, srcId, s, srcEnd, numIndexes, false, scratchId, scCur)
            if (rIdx.decodedSize != numIndexes) throw ResourceFormatException("Multi-array idx mismatch")
            intervalIndexes = rIdx.outPtr
            s += rIdx.consumed
            val rLen = decodeBytes(scratchId, intervalLenLog2, srcId, s, srcEnd, lenLog2Size, false, scratchId, scCur)
            if (rLen.decodedSize != lenLog2Size) throw ResourceFormatException("Multi-array lenlog2 mismatch")
            intervalLenLog2 = rLen.outPtr
            s += rLen.consumed
        }

        val varbitsCompLen = q and 0x3FFF
        if (varbitsCompLen > srcEnd - s) throw ResourceFormatException("Multi-array varbits OOB")
        val srcEndActual = s + varbitsCompLen

        val decodedIntervals = IntArray(numLens)
        var f = s
        var bitsF = 0
        var bitposF = 24
        var b = srcEndActual
        var bitsB = 0
        var bitposB = 24

        val pairs = numLens ushr 1
        for (i in 0 until pairs) {
            bitsF = bitsF or (getBe4Padded(srcId, f) ushr (24 - bitposF))
            f += (bitposF + 7) shr 3
            bitsB = bitsB or (getLe4(srcId, b - 4) ushr (24 - bitposB))
            b -= (bitposB + 7) shr 3

            val nbF = scBuf[intervalLenLog2 + i * 2].toInt() and 0xFF
            val nbB = scBuf[intervalLenLog2 + i * 2 + 1].toInt() and 0xFF

            bitsF = (bitsF or 1).rotateLeft(nbF)
            bitposF += nbF - 8 * ((bitposF + 7) shr 3)
            bitsB = (bitsB or 1).rotateLeft(nbB)
            bitposB += nbB - 8 * ((bitposB + 7) shr 3)

            val maskF = BITMASKS[nbF]
            val maskB = BITMASKS[nbB]
            decodedIntervals[i * 2] = bitsF and maskF
            bitsF = bitsF and maskF.inv()
            decodedIntervals[i * 2 + 1] = bitsB and maskB
            bitsB = bitsB and maskB.inv()
        }
        if ((numLens and 1) == 1) {
            bitsF = bitsF or (getBe4Padded(srcId, f) ushr (24 - bitposF))
            val nbF = scBuf[intervalLenLog2 + numLens - 1].toInt() and 0xFF
            bitsF = (bitsF or 1).rotateLeft(nbF)
            decodedIntervals[numLens - 1] = bitsF and BITMASKS[nbF]
        }

        var indi = 0
        var leni = 0
        val incLeni = (q and 0x8000) != 0
        for (a in 0 until arrayCount) {
            val start = d
            while (true) {
                val source = scBuf[intervalIndexes + indi++].toInt() and 0xFF
                if (source == 0) break
                val curLen = decodedIntervals[leni++]
                val blkSrc = entropyData[source - 1]
                entropySize[source - 1] -= curLen
                entropyData[source - 1] = blkSrc + curLen
                copyBytes(dstId, d, scratchId, blkSrc, curLen)
                d += curLen
            }
            if (incLeni) leni++
            outPtrs[a] = start
            outLens[a] = d - start
        }
        if (indi != numIndexes || leni != numLens) {
            throw ResourceFormatException("Multi-array alignment mismatch: indi=$indi/$numIndexes leni=$leni/$numLens")
        }
        return MultiArrayResult(srcEndActual - srcStart, totalSize)
    }

    private fun getBlockSize(srcId: Int, srcStart: Int, srcEnd: Int, destCap: Int): Int {
        val b0 = getByte(srcId, srcStart)
        val chunkType = (b0 ushr 4) and 7
        if (chunkType == 0) {
            return if (b0 >= 0x80) getBe2(srcId, srcStart) and 0xFFF else getBe3(srcId, srcStart)
        }
        return if (b0 >= 0x80) {
            val bits = getBe3(srcId, srcStart)
            (bits and 0x3FF) + ((bits ushr 10) and 0x3FF) + 1
        } else {
            val bits = getBe4(srcId, srcStart + 1)
            (((bits ushr 18) or (b0 shl 14)) and 0x3FFFF) + 1
        }.also {
            if (it > destCap) throw ResourceFormatException("Multi-array block size $it > $destCap")
        }
    }

    private fun decodeRle(
        srcId: Int,
        srcStart: Int,
        srcSize: Int,
        dstId: Int,
        dstOff: Int,
        dstSize: Int,
        scratchId: Int,
        scratchOff: Int,
    ): Int {
        if (srcSize == 1) {
            Arrays.fill(buf(dstId), dstOff, dstOff + dstSize, buf(srcId)[srcStart])
            return 1
        }
        if (getByte(srcId, srcStart) != 0) {
            val r = decodeBytes(scratchId, scratchOff, srcId, srcStart, srcStart + srcSize, Int.MAX_VALUE, true, scratchId, scratchOff)
            val cmdLen = srcSize - r.consumed + r.decodedSize
            copyBytes(scratchId, r.outPtr + r.decodedSize, srcId, srcStart + r.consumed, srcSize - r.consumed)
            decodeRleUnpacked(scratchId, r.outPtr, r.outPtr + cmdLen, dstId, dstOff, dstSize)
        } else {
            decodeRleUnpacked(srcId, srcStart + 1, srcStart + srcSize, dstId, dstOff, dstSize)
        }
        return srcSize
    }

    private fun decodeRleUnpacked(srcId: Int, cmdStart: Int, cmdEndOrig: Int, dstId: Int, dstStart: Int, dstSize: Int) {
        var cmdPtr = cmdStart
        var cmdEnd = cmdEndOrig
        var d = dstStart
        val dEnd = dstStart + dstSize
        val srcBuf = buf(srcId)
        val dstBuf = buf(dstId)
        var rleByte: Byte = 0

        while (cmdPtr < cmdEnd) {
            val cmd = srcBuf[cmdEnd - 1].toInt() and 0xFF
            when {
                cmd == 0 || cmd > 0x2F -> {
                    cmdEnd--
                    val toCopy = cmd.inv() and 0xF
                    val toRle = cmd ushr 4
                    copyBytes(dstId, d, srcId, cmdPtr, toCopy)
                    cmdPtr += toCopy
                    d += toCopy
                    Arrays.fill(dstBuf, d, d + toRle, rleByte)
                    d += toRle
                }
                cmd >= 0x10 -> {
                    cmdEnd -= 2
                    val data = getLe2(srcId, cmdEnd) - 4096
                    val toCopy = data and 0x3F
                    val toRle = data ushr 6
                    copyBytes(dstId, d, srcId, cmdPtr, toCopy)
                    cmdPtr += toCopy
                    d += toCopy
                    Arrays.fill(dstBuf, d, d + toRle, rleByte)
                    d += toRle
                }
                cmd == 1 -> {
                    rleByte = srcBuf[cmdPtr++]
                    cmdEnd--
                }
                cmd >= 9 -> {
                    cmdEnd -= 2
                    val toRle = (getLe2(srcId, cmdEnd) - 0x8FF) * 128
                    Arrays.fill(dstBuf, d, d + toRle, rleByte)
                    d += toRle
                }
                else -> {
                    cmdEnd -= 2
                    val toCopy = (getLe2(srcId, cmdEnd) - 511) * 64
                    copyBytes(dstId, d, srcId, cmdPtr, toCopy)
                    d += toCopy
                    cmdPtr += toCopy
                }
            }
        }
        if (cmdPtr != cmdEnd || d != dEnd) throw ResourceFormatException("RLE alignment mismatch")
    }

    private fun decodeTans(srcId: Int, srcStart: Int, srcSize: Int, dstId: Int, dstOff: Int, dstSize: Int): Int {
        var s = srcStart
        var sEnd = srcStart + srcSize
        val br = BitReader(srcId, s, sEnd)
        br.refill(this)
        if (br.readBitNoRefill()) throw ResourceFormatException("TANS reserved bit set")
        val lBits = br.readBitsNoRefill(2) + 8
        val tansData = decodeTansTable(br, lBits)
        s = br.p - (24 - br.bitpos) / 8

        val lut = initTansLut(tansData, lBits)
        val lMask = (1L shl lBits) - 1L
        var bitsF = getLe4(srcId, s).toLong() and 0xFFFF_FFFFL
        s += 4
        sEnd -= 4
        var bitsB = getBe4(srcId, sEnd).toLong() and 0xFFFF_FFFFL
        var bitposF = 32
        var bitposB = 32

        val state = IntArray(5)
        state[0] = (bitsF and lMask).toInt()
        state[1] = (bitsB and lMask).toInt()
        bitsF = bitsF ushr lBits; bitposF -= lBits
        bitsB = bitsB ushr lBits; bitposB -= lBits

        state[2] = (bitsF and lMask).toInt()
        state[3] = (bitsB and lMask).toInt()
        bitsF = bitsF ushr lBits; bitposF -= lBits
        bitsB = bitsB ushr lBits; bitposB -= lBits

        bitsF = bitsF or ((getLe4Padded(srcId, s).toLong() and 0xFFFF_FFFFL) shl bitposF)
        s += (31 - bitposF) shr 3
        bitposF = bitposF or 24

        state[4] = (bitsF and lMask).toInt()
        bitsF = bitsF ushr lBits
        bitposF -= lBits

        var ptrF = s - (bitposF shr 3)
        bitposF = bitposF and 7
        var ptrB = sEnd + (bitposB shr 3)
        bitposB = bitposB and 7

        val dstBuf = buf(dstId)
        var d = dstOff
        val dEnd = dstOff + dstSize - 5
        val lutSym = lut.symbol
        val lutBitsX = lut.bitsX
        val lutX = lut.x
        val lutW = lut.w

        var step = 0
        while (d < dEnd) {
            if (step < 5) {
                if ((step and 1) == 0) {
                    bitsF = bitsF or ((getLe4Padded(srcId, ptrF).toLong() and 0xFFFF_FFFFL) shl bitposF)
                    ptrF += (31 - bitposF) shr 3
                    bitposF = bitposF or 24
                }
                val st = state[step]
                dstBuf[d++] = lutSym[st]
                val bx = lutBitsX[st].toInt() and 0xFF
                bitposF -= bx
                state[step] = (bitsF and lutX[st].toLong()).toInt() + lutW[st]
                bitsF = bitsF ushr bx
            } else {
                if ((step and 1) == 1) {
                    bitsB = bitsB or ((getBe4(srcId, ptrB - 4).toLong() and 0xFFFF_FFFFL) shl bitposB)
                    ptrB -= (31 - bitposB) shr 3
                    bitposB = bitposB or 24
                }
                val idx = step - 5
                val st = state[idx]
                dstBuf[d++] = lutSym[st]
                val bx = lutBitsX[st].toInt() and 0xFF
                bitposB -= bx
                state[idx] = (bitsB and lutX[st].toLong()).toInt() + lutW[st]
                bitsB = bitsB ushr bx
            }
            step++
            if (step == 10) step = 0
        }

        if (ptrB + (bitposF shr 3) + (bitposB shr 3) != ptrF) {
            throw ResourceFormatException("TANS streams did not meet")
        }
        for (i in 0 until 5) dstBuf[dEnd + i] = state[i].toByte()
        return srcSize
    }

    private fun decodeTansTable(bits: BitReader, lBits: Int): TansData {
        val td = TansData()
        bits.refill(this)
        val l = 1 shl lBits
        if (bits.readBitNoRefill()) {
            val q = bits.readBitsNoRefill(3)
            val numSymbols = bits.readBitsNoRefill(8) + 1
            val fluff = bits.readFluff(numSymbols)
            val rice = ByteArray(512 + 16)
            val br2 = BitReader2(
                bufId = bits.bufId,
                p = bits.p - ((24 - bits.bitpos + 7) shr 3),
                pEnd = bits.pEnd,
                bitpos = (bits.bitpos - 24) and 7,
            )
            decodeGolombRiceLengths(rice, numSymbols + fluff, br2)

            bits.bitpos = 24
            bits.p = br2.p
            bits.bits = 0
            bits.refill(this)
            bits.bits = bits.bits shl br2.bitpos
            bits.bitpos += br2.bitpos

            val ranges = convertToRanges(numSymbols, fluff, rice, bits)
            bits.refill(this)

            var riceIdx = 0
            var average = 6
            var sum = 0
            var aIdx = 0
            var bIdx = 0
            for (r in ranges) {
                var sym = r ushr 16
                val num = r and 0xFFFF
                for (k in 0 until num) {
                    bits.refill(this)
                    val nextra = (rice[riceIdx++].toInt() and 0xFF) + q
                    var v = bits.readBitsNoRefillZero(nextra) + (1 shl nextra) - (1 shl q)
                    val avgDiv4 = average shr 2
                    var limit = 2 * avgDiv4
                    if (v <= limit) {
                        v = avgDiv4 + ((v ushr 1) xor -(v and 1))
                    }
                    if (limit > v) limit = v
                    v += 1
                    average += limit - avgDiv4
                    if (v == 1) td.a[aIdx++] = sym else td.b[bIdx++] = (sym shl 16) + v
                    sum += v
                    sym++
                }
            }
            td.aUsed = aIdx
            td.bUsed = bIdx
            if (sum != l) throw ResourceFormatException("TANS weight sum $sum != $l")
            return td
        } else {
            val seen = BooleanArray(256)
            val count = bits.readBitsNoRefill(3) + 1
            val bitsPerSym = (31 - lBits.countLeadingZeroBits()) + 1
            val maxDeltaBits = bits.readBitsNoRefill(bitsPerSym)
            var weight = 0
            var totalWeights = 0
            var aIdx = 0
            var bIdx = 0
            for (i in 0 until count) {
                bits.refill(this)
                val sym = bits.readBitsNoRefill(8)
                val delta = bits.readBitsNoRefill(maxDeltaBits)
                weight += delta
                seen[sym] = true
                if (weight == 1) td.a[aIdx++] = sym else td.b[bIdx++] = (sym shl 16) + weight
                totalWeights += weight
            }
            bits.refill(this)
            val lastSym = bits.readBitsNoRefill(8)
            td.b[bIdx++] = (lastSym shl 16) + (l - totalWeights)
            td.aUsed = aIdx
            td.bUsed = bIdx
            Arrays.sort(td.a, 0, aIdx)
            Arrays.sort(td.b, 0, bIdx)
            return td
        }
    }

    private fun initTansLut(td: TansData, lBits: Int): TansLut {
        val l = 1 shl lBits
        val lutX = IntArray(l)
        val lutBitsX = ByteArray(l)
        val lutSym = ByteArray(l)
        val lutW = IntArray(l)

        val slotsLeft = l - td.aUsed
        val sa = slotsLeft ushr 2
        val pointers = IntArray(4)
        var sb = sa + if ((slotsLeft and 3) > 0) 1 else 0
        pointers[1] = sb
        sb += sa + if ((slotsLeft and 3) > 1) 1 else 0
        pointers[2] = sb
        sb += sa + if ((slotsLeft and 3) > 2) 1 else 0
        pointers[3] = sb

        for (i in 0 until td.aUsed) {
            val dst = slotsLeft + i
            lutW[dst] = 0
            lutBitsX[dst] = lBits.toByte()
            lutX[dst] = l - 1
            lutSym[dst] = td.a[i].toByte()
        }

        var weightsSum = 0
        for (i in 0 until td.bUsed) {
            val packed = td.b[i]
            val weight = packed and 0xFFFF
            val sym = (packed ushr 16).toByte()
            if (weight > 4) {
                val symBits = 31 - weight.countLeadingZeroBits()
                var z = lBits - symBits
                var leBitsX = z.toByte()
                var leX = (1 shl z) - 1
                var leW = (l - 1) and (weight shl z)
                var whatToAdd = 1 shl z
                var x = (1 shl (symBits + 1)) - weight
                for (j in 0 until 4) {
                    var dst = pointers[j]
                    val y = (weight + ((weightsSum - j - 1) and 3)) shr 2
                    if (x >= y) {
                        for (k in 0 until y) {
                            lutSym[dst] = sym; lutBitsX[dst] = leBitsX; lutX[dst] = leX; lutW[dst] = leW
                            dst++; leW += whatToAdd
                        }
                        x -= y
                    } else {
                        for (k in 0 until x) {
                            lutSym[dst] = sym; lutBitsX[dst] = leBitsX; lutX[dst] = leX; lutW[dst] = leW
                            dst++; leW += whatToAdd
                        }
                        z--
                        whatToAdd = whatToAdd ushr 1
                        leBitsX = z.toByte()
                        leW = 0
                        leX = leX ushr 1
                        for (k in 0 until (y - x)) {
                            lutSym[dst] = sym; lutBitsX[dst] = leBitsX; lutX[dst] = leX; lutW[dst] = leW
                            dst++; leW += whatToAdd
                        }
                        x = weight
                    }
                    pointers[j] = dst
                }
            } else {
                var maskBits = ((1 shl weight) - 1) shl (weightsSum and 3)
                maskBits = maskBits or (maskBits ushr 4)
                var ww = weight
                for (k in 0 until weight) {
                    val idx = maskBits.countTrailingZeroBits()
                    maskBits = maskBits and (maskBits - 1)
                    val dst = pointers[idx]++
                    lutSym[dst] = sym
                    val wBits = 31 - ww.countLeadingZeroBits()
                    val shift = lBits - wBits
                    lutBitsX[dst] = shift.toByte()
                    lutX[dst] = (1 shl shift) - 1
                    lutW[dst] = (l - 1) and (ww shl shift)
                    ww++
                }
            }
            weightsSum += weight
        }
        return TansLut(lutX, lutBitsX, lutSym, lutW)
    }

    companion object {
        private val BASE_PREFIX = intArrayOf(
            0x0, 0x0, 0x2, 0x6, 0xE, 0x1E, 0x3E, 0x7E, 0xFE, 0x1FE, 0x2FE, 0x3FE,
        )

        private val BITMASKS = IntArray(32) { i -> if (i == 31) -1 else (1 shl (i + 1)) - 1 }

        private val K_RICE_CODE_BITS2VALUE = intArrayOf(
            0x80000000.toInt(), 0x00000007, 0x10000006, 0x00000006, 0x20000005, 0x00000105, 0x10000005, 0x00000005,
            0x30000004, 0x00000204, 0x10000104, 0x00000104, 0x20000004, 0x00010004, 0x10000004, 0x00000004,
            0x40000003, 0x00000303, 0x10000203, 0x00000203, 0x20000103, 0x00010103, 0x10000103, 0x00000103,
            0x30000003, 0x00020003, 0x10010003, 0x00010003, 0x20000003, 0x01000003, 0x10000003, 0x00000003,
            0x50000002, 0x00000402, 0x10000302, 0x00000302, 0x20000202, 0x00010202, 0x10000202, 0x00000202,
            0x30000102, 0x00020102, 0x10010102, 0x00010102, 0x20000102, 0x01000102, 0x10000102, 0x00000102,
            0x40000002, 0x00030002, 0x10020002, 0x00020002, 0x20010002, 0x01010002, 0x10010002, 0x00010002,
            0x30000002, 0x02000002, 0x11000002, 0x01000002, 0x20000002, 0x00000012, 0x10000002, 0x00000002,
            0x60000001, 0x00000501, 0x10000401, 0x00000401, 0x20000301, 0x00010301, 0x10000301, 0x00000301,
            0x30000201, 0x00020201, 0x10010201, 0x00010201, 0x20000201, 0x01000201, 0x10000201, 0x00000201,
            0x40000101, 0x00030101, 0x10020101, 0x00020101, 0x20010101, 0x01010101, 0x10010101, 0x00010101,
            0x30000101, 0x02000101, 0x11000101, 0x01000101, 0x20000101, 0x00000111, 0x10000101, 0x00000101,
            0x50000001, 0x00040001, 0x10030001, 0x00030001, 0x20020001, 0x01020001, 0x10020001, 0x00020001,
            0x30010001, 0x02010001, 0x11010001, 0x01010001, 0x20010001, 0x00010011, 0x10010001, 0x00010001,
            0x40000001, 0x03000001, 0x12000001, 0x02000001, 0x21000001, 0x01000011, 0x11000001, 0x01000001,
            0x30000001, 0x00000021, 0x10000011, 0x00000011, 0x20000001, 0x00001001, 0x10000001, 0x00000001,
            0x70000000, 0x00000600, 0x10000500, 0x00000500, 0x20000400, 0x00010400, 0x10000400, 0x00000400,
            0x30000300, 0x00020300, 0x10010300, 0x00010300, 0x20000300, 0x01000300, 0x10000300, 0x00000300,
            0x40000200, 0x00030200, 0x10020200, 0x00020200, 0x20010200, 0x01010200, 0x10010200, 0x00010200,
            0x30000200, 0x02000200, 0x11000200, 0x01000200, 0x20000200, 0x00000210, 0x10000200, 0x00000200,
            0x50000100, 0x00040100, 0x10030100, 0x00030100, 0x20020100, 0x01020100, 0x10020100, 0x00020100,
            0x30010100, 0x02010100, 0x11010100, 0x01010100, 0x20010100, 0x00010110, 0x10010100, 0x00010100,
            0x40000100, 0x03000100, 0x12000100, 0x02000100, 0x21000100, 0x01000110, 0x11000100, 0x01000100,
            0x30000100, 0x00000120, 0x10000110, 0x00000110, 0x20000100, 0x00001100, 0x10000100, 0x00000100,
            0x60000000, 0x00050000, 0x10040000, 0x00040000, 0x20030000, 0x01030000, 0x10030000, 0x00030000,
            0x30020000, 0x02020000, 0x11020000, 0x01020000, 0x20020000, 0x00020010, 0x10020000, 0x00020000,
            0x40010000, 0x03010000, 0x12010000, 0x02010000, 0x21010000, 0x01010010, 0x11010000, 0x01010000,
            0x30010000, 0x00010020, 0x10010010, 0x00010010, 0x20010000, 0x00011000, 0x10010000, 0x00010000,
            0x50000000, 0x04000000, 0x13000000, 0x03000000, 0x22000000, 0x02000010, 0x12000000, 0x02000000,
            0x31000000, 0x01000020, 0x11000010, 0x01000010, 0x21000000, 0x01001000, 0x11000000, 0x01000000,
            0x40000000, 0x00000030, 0x10000020, 0x00000020, 0x20000010, 0x00001010, 0x10000010, 0x00000010,
            0x30000000, 0x00002000, 0x10001000, 0x00001000, 0x20000000, 0x00100000, 0x10000000, 0x00000000,
        )

        private val K_RICE_CODE_BITS2LEN = IntArray(256) { v -> Integer.bitCount(v) }
    }
}
