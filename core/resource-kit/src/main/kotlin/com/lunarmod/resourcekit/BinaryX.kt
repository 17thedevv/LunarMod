package com.lunarmod.resourcekit

import java.io.ByteArrayOutputStream

data class BinaryXAttribute(
    val key: String,
    val value: ByteArray,
) {
    fun valueAsString(): String = value.toString(Charsets.UTF_8)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BinaryXAttribute) return false
        return key == other.key && value.contentEquals(other.value)
    }

    override fun hashCode(): Int = 31 * key.hashCode() + value.contentHashCode()

    companion object {
        fun ofString(key: String, value: String): BinaryXAttribute =
            BinaryXAttribute(key, value.toByteArray(Charsets.UTF_8))
    }
}

data class BinaryXNode(
    val name: String,
    val attributes: List<BinaryXAttribute> = emptyList(),
    val value: ByteArray = ByteArray(0),
    val children: List<BinaryXNode> = emptyList(),
) {
    fun attrString(key: String): String? = attributes.firstOrNull { it.key == key }?.valueAsString()

    fun runtimeType(): String? = attrString("Type")

    fun nodeType(): String? = attrString("JT")

    fun primitiveValue(): String? = attrString("V")

    fun child(name: String): BinaryXNode? = children.firstOrNull { it.name == name }

    fun childrenNamed(name: String): List<BinaryXNode> = children.filter { it.name == name }

    fun withAttrString(key: String, newValue: String): BinaryXNode {
        val updated = BinaryXAttribute.ofString(key, newValue)
        var replaced = false
        val list = attributes.map {
            if (it.key == key) {
                replaced = true
                updated
            } else {
                it
            }
        }
        return copy(attributes = if (replaced) list else list + updated)
    }

    fun rename(newName: String): BinaryXNode = copy(name = newName)

    fun deepCopy(): BinaryXNode = BinaryXNode(
        name = name,
        attributes = attributes.map { BinaryXAttribute(it.key, it.value.copyOf()) },
        value = value.copyOf(),
        children = children.map { it.deepCopy() },
    )

    fun collectTypedStringPaths(prefix: String = "/$name"): List<Pair<String, String>> {
        val result = ArrayList<Pair<String, String>>()
        collectTypedStringPathsInto(prefix, result)
        return result
    }

    private fun collectTypedStringPathsInto(location: String, out: MutableList<Pair<String, String>>) {
        val v = primitiveValue()
        if (runtimeType() == "System.String" && v != null && '/' in v) {
            out.add(v to location)
        }
        children.forEachIndexed { index, child ->
            child.collectTypedStringPathsInto("$location/${child.name}[$index]", out)
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BinaryXNode) return false
        return name == other.name && attributes == other.attributes &&
            value.contentEquals(other.value) && children == other.children
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + attributes.hashCode()
        result = 31 * result + value.contentHashCode()
        result = 31 * result + children.hashCode()
        return result
    }
}

/**
 * Independent parser and byte-exact round-trip serializer for TiMi BinaryX (BinaryDomDocument).
 *
 * Node binary layout (all lengths are uint32 little-endian, self-inclusive of their 4-byte length field):
 * - totalSize (4)
 * - nameChunk: nameSize (4) + utf8(name)
 * - attrsChunk: attrsSize (4) + [attrCount (4) + attr*], where attr = attrSize (4) + keySize (4) + utf8(key) + raw(value)
 * - valueChunk: valueSize (4) + raw(nodeValue)
 * - childrenChunk: childrenSize (4) + [childCount (4) + childNode*]
 */
object BinaryX {
    const val DEFAULT_MAX_BYTES = 32 * 1024 * 1024
    const val DEFAULT_MAX_DEPTH = 64
    const val DEFAULT_MAX_NODES = 250_000

    fun parse(
        bytes: ByteArray,
        maxBytes: Int = DEFAULT_MAX_BYTES,
        maxDepth: Int = DEFAULT_MAX_DEPTH,
        maxNodes: Int = DEFAULT_MAX_NODES,
    ): BinaryXNode {
        if (bytes.size < 20 || bytes.size > maxBytes) {
            throw ResourceFormatException("BinaryX stream size ${bytes.size} out of bounds (20..$maxBytes)")
        }
        val counter = IntArray(1)
        val (node, end) = parseNode(bytes, 0, bytes.size, 0, maxDepth, maxNodes, counter)
        if (end != bytes.size) {
            throw ResourceFormatException("BinaryX root ended at $end before EOF ${bytes.size}")
        }
        return node
    }

    fun serialize(root: BinaryXNode): ByteArray {
        val out = ByteArrayOutputStream(1024)
        writeNode(out, root)
        return out.toByteArray()
    }

    private fun parseNode(
        buf: ByteArray,
        pos: Int,
        limit: Int,
        depth: Int,
        maxDepth: Int,
        maxNodes: Int,
        counter: IntArray,
    ): Pair<BinaryXNode, Int> {
        if (depth > maxDepth) throw ResourceFormatException("BinaryX exceeded max nesting depth $maxDepth")
        if (++counter[0] > maxNodes) throw ResourceFormatException("BinaryX exceeded max node count $maxNodes")
        if (pos + 4 > limit) throw ResourceFormatException("Truncated BinaryX node size at $pos")

        val totalSizeLong = AovZstdEnvelope.readUInt32LE(buf, pos)
        if (totalSizeLong < 20L || pos.toLong() + totalSizeLong > limit.toLong()) {
            throw ResourceFormatException("Invalid BinaryX node size $totalSizeLong at $pos (limit $limit)")
        }
        val end = pos + totalSizeLong.toInt()
        var cursor = pos + 4

        // 1. Name chunk
        val nameEnd = readChunkEnd(buf, cursor, end, "name")
        val name = String(buf, cursor + 4, nameEnd - (cursor + 4), Charsets.UTF_8)
        cursor = nameEnd

        // 2. Attributes chunk
        val attrsEnd = readChunkEnd(buf, cursor, end, "attributes")
        val attrs: List<BinaryXAttribute>
        if (attrsEnd > cursor + 4) {
            var q = cursor + 4
            if (q + 4 > attrsEnd) throw ResourceFormatException("Truncated attribute count at $q")
            val attrCountLong = AovZstdEnvelope.readUInt32LE(buf, q)
            q += 4
            if (attrCountLong > (attrsEnd - q) / 8L) {
                throw ResourceFormatException("Invalid attribute count $attrCountLong at $q")
            }
            val list = ArrayList<BinaryXAttribute>(attrCountLong.toInt())
            for (i in 0 until attrCountLong.toInt()) {
                val attrEnd = readChunkEnd(buf, q, attrsEnd, "attribute[$i]")
                val keyEnd = readChunkEnd(buf, q + 4, attrEnd, "attribute[$i].key")
                val key = String(buf, q + 8, keyEnd - (q + 8), Charsets.UTF_8)
                val value = buf.copyOfRange(keyEnd, attrEnd)
                list.add(BinaryXAttribute(key, value))
                q = attrEnd
            }
            if (q != attrsEnd) throw ResourceFormatException("BinaryX attributes chunk mismatch: $q != $attrsEnd")
            attrs = list
        } else {
            attrs = emptyList()
        }
        cursor = attrsEnd

        // 3. Value chunk
        val valueEnd = readChunkEnd(buf, cursor, end, "value")
        val value = if (valueEnd > cursor + 4) buf.copyOfRange(cursor + 4, valueEnd) else ByteArray(0)
        cursor = valueEnd

        // 4. Children chunk
        val childrenEnd = readChunkEnd(buf, cursor, end, "children")
        val children: List<BinaryXNode>
        if (childrenEnd > cursor + 4) {
            var q = cursor + 4
            if (q + 4 > childrenEnd) throw ResourceFormatException("Truncated child count at $q")
            val childCountLong = AovZstdEnvelope.readUInt32LE(buf, q)
            q += 4
            if (childCountLong > (childrenEnd - q) / 20L) {
                throw ResourceFormatException("Invalid child count $childCountLong at $q")
            }
            val list = ArrayList<BinaryXNode>(childCountLong.toInt())
            for (i in 0 until childCountLong.toInt()) {
                val (child, nextPos) = parseNode(buf, q, childrenEnd, depth + 1, maxDepth, maxNodes, counter)
                list.add(child)
                q = nextPos
            }
            if (q != childrenEnd) throw ResourceFormatException("BinaryX children chunk mismatch: $q != $childrenEnd")
            children = list
        } else {
            children = emptyList()
        }
        cursor = childrenEnd

        if (cursor != end) {
            throw ResourceFormatException("BinaryX node trailing bytes: cursor=$cursor, end=$end")
        }
        return BinaryXNode(name, attrs, value, children) to end
    }

    private fun readChunkEnd(buf: ByteArray, pos: Int, limit: Int, label: String): Int {
        if (pos + 4 > limit) throw ResourceFormatException("Truncated BinaryX $label chunk header at $pos")
        val sizeLong = AovZstdEnvelope.readUInt32LE(buf, pos)
        if (sizeLong < 4L || pos.toLong() + sizeLong > limit.toLong()) {
            throw ResourceFormatException("Invalid BinaryX $label chunk size $sizeLong at $pos (limit $limit)")
        }
        return pos + sizeLong.toInt()
    }

    private fun writeNode(out: ByteArrayOutputStream, node: BinaryXNode) {
        val body = ByteArrayOutputStream(256)

        // 1. Name chunk
        val nameBytes = node.name.toByteArray(Charsets.UTF_8)
        writeInt32(body, 4 + nameBytes.size)
        body.write(nameBytes)

        // 2. Attributes chunk
        if (node.attributes.isEmpty()) {
            writeInt32(body, 4)
        } else {
            val attrsBody = ByteArrayOutputStream(64)
            writeInt32(attrsBody, node.attributes.size)
            for (attr in node.attributes) {
                val keyBytes = attr.key.toByteArray(Charsets.UTF_8)
                val keyChunkSize = 4 + keyBytes.size
                val attrSize = 4 + keyChunkSize + attr.value.size
                writeInt32(attrsBody, attrSize)
                writeInt32(attrsBody, keyChunkSize)
                attrsBody.write(keyBytes)
                attrsBody.write(attr.value)
            }
            val ab = attrsBody.toByteArray()
            writeInt32(body, 4 + ab.size)
            body.write(ab)
        }

        // 3. Value chunk
        writeInt32(body, 4 + node.value.size)
        body.write(node.value)

        // 4. Children chunk
        if (node.children.isEmpty()) {
            writeInt32(body, 4)
        } else {
            val childrenBody = ByteArrayOutputStream(256)
            writeInt32(childrenBody, node.children.size)
            for (child in node.children) {
                writeNode(childrenBody, child)
            }
            val cb = childrenBody.toByteArray()
            writeInt32(body, 4 + cb.size)
            body.write(cb)
        }

        val nodeBody = body.toByteArray()
        writeInt32(out, 4 + nodeBody.size)
        out.write(nodeBody)
    }

    private fun writeInt32(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }
}
