package com.lunarmod.resourcekit

import java.io.ByteArrayOutputStream

internal data class DatabinRows(val header: ByteArray, val rows: List<ByteArray>) {
    fun encode(): ByteArray {
        val newHeader = header.copyOf()
        AovZstdEnvelope.writeInt32LE(newHeader, 12, rows.size)
        val bytes = ByteArrayOutputStream()
        val size = ByteArray(4)
        bytes.write(newHeader)
        for (row in rows) {
            AovZstdEnvelope.writeInt32LE(size, 0, row.size)
            bytes.write(size)
            bytes.write(row)
        }
        return bytes.toByteArray()
    }

    companion object {
        fun parse(data: ByteArray): DatabinRows {
            val headerSize = MsesHeroSkinTable.HEADER_SIZE
            require(data.size >= headerSize && data.copyOfRange(0, 4).contentEquals("MSES".encodeToByteArray()) &&
                AovZstdEnvelope.readInt32LE(data, 4) == 7 && AovZstdEnvelope.readInt32LE(data, 132) == headerSize) {
                "Unsupported MSES Databin header"
            }
            val count = AovZstdEnvelope.readInt32LE(data, 12)
            require(count in 0..(data.size - headerSize) / 8) { "Invalid Databin row count" }
            var offset = headerSize
            val rows = List(count) {
                require(data.size - offset >= 4) { "Truncated Databin row header" }
                val size = AovZstdEnvelope.readInt32LE(data, offset)
                offset += 4
                require(size in 4..(data.size - offset)) { "Invalid Databin row length" }
                data.copyOfRange(offset, offset + size).also { offset += size }
            }
            require(offset == data.size) { "Unexpected bytes after Databin rows" }
            return DatabinRows(data.copyOf(headerSize), rows)
        }
    }
}

object SkinSoundDatabin {
    private const val SOUND = "Databin/Client/Sound/"
    private const val AUX = "Databin/Client/Huanhua/ResSkinExclusiveBattleEffectCfg.bytes"
    private val bankTables = setOf("BattleBank.bytes", "LobbyBank.bytes", "ACHeroBank.bytes")
    private val eventTables = setOf("HeroSound.bytes", "LobbySound.bytes", "ChatSound.bytes", "CoupleSound.bytes", "ACHeroSound.bytes")
    val transformablePaths = (bankTables + eventTables).map { SOUND + it } + AUX

    data class Result(val bytes: ByteArray, val diffs: List<TransformDiffEntry>, val warnings: List<String>)

    private data class Row(val key: Int, val skin: Int, val skinOffset: Int, val label: String, val data: ByteArray)

    internal fun readSkinLinks(path: String, raw: ByteArray, skinIds: Set<Int>): List<Pair<Boolean, String>> {
        val table = path.substringAfterLast('/')
        require(table in bankTables || table in eventTables) { "Unsupported audio table: $path" }
        val isBank = table in bankTables
        return DatabinRows.parse(raw).rows.mapNotNull { row ->
            val parsed = parseRow(path, row) ?: return@mapNotNull null
            if (parsed.skin in skinIds) isBank to parsed.label else null
        }.distinct()
    }

    /** Rebases only records whose key and explicit skin field agree with the observed table layout. */
    fun rebase(path: String, raw: ByteArray, tasks: List<SkinTransformTask>): Result {
        require(path in transformablePaths) { "Unsupported skin Databin: $path" }
        val table = DatabinRows.parse(raw)
        val parsed = table.rows.map { parseRow(path, it) }
        val sourceRows = parsed.filterNotNull().groupBy { it.skin }
        val knownKeys = LinkedHashMap<Int, ByteArray>()
        table.rows.forEach { require(knownKeys.put(AovZstdEnvelope.readInt32LE(it, 0), it) == null) { "Duplicate Databin key" } }
        val byKey = parsed.filterNotNull().associateBy { it.key }
        val diffs = ArrayList<TransformDiffEntry>()
        val warnings = ArrayList<String>()
        val isBankTable = path.substringAfterLast('/') in bankTables
        for (task in tasks) {
            if (isBankTable) {
                val targetPrefix = task.targetSkinId.toString()
                for (row in table.rows) {
                    if (row.size < 8) continue
                    val key = AovZstdEnvelope.readInt32LE(row, 0)
                    val components = AovZstdEnvelope.readInt32LE(row, 4)
                    val suffix = key.toString().removePrefix(targetPrefix)
                    if (components != 1 && key > 0 && suffix != key.toString() && suffix.matches(Regex("[0-9]{0,3}"))) {
                        warnings.add("$path: bỏ qua khóa $key có $components thành phần bank (chưa xác minh schema đa thành phần).")
                    }
                }
            }
            val targets = sourceRows[task.targetSkinId].orEmpty()
            if (targets.isEmpty()) continue
            val changedKeys = HashSet<Int>()
            for (target in targets) {
                val suffix = target.key.toString().removePrefix(task.targetSkinId.toString())
                if (path != AUX && (suffix == target.key.toString() || !suffix.matches(Regex("[0-9]{1,3}")))) {
                    warnings.add("$path: chưa xác minh được khóa ${target.key} của skin ${task.targetSkinId}.")
                    continue
                }
                val key = "${task.sourceSkinId}$suffix".toIntOrNull() ?: error("Databin key overflow")
                val before = byKey[key]
                require(before?.skin == task.sourceSkinId || key !in knownKeys) { "Databin key collision at $path/$key" }
                val replacement = target.data.copyOf()
                AovZstdEnvelope.writeInt32LE(replacement, 0, key)
                AovZstdEnvelope.writeInt32LE(replacement, target.skinOffset, task.sourceSkinId)
                if (path == AUX) {
                    val extraSkinOffsets = findInt32Offsets(replacement, task.targetSkinId, startOffset = 4)
                    if (extraSkinOffsets.isNotEmpty()) {
                        warnings.add(
                            "$path: bản ghi $key còn chứa mã ${task.targetSkinId} ở offset ${extraSkinOffsets.joinToString()} chưa tự động đổi.",
                        )
                    }
                }
                knownKeys[key] = replacement
                changedKeys.add(key)
                diffs.add(TransformDiffEntry(path, "row[$key]", before?.label, target.label))
            }
            if (sourceRows[task.sourceSkinId].orEmpty().any { it.key !in changedKeys }) {
                warnings.add("$path: giữ bản ghi slot ${task.sourceSkinId} chưa có đối chiếu từ ${task.targetSkinId}.")
            }
        }
        val output = if (diffs.isEmpty()) raw else table.copy(rows = knownKeys.values.toList()).encode()
        return Result(output, diffs, warnings)
    }

    private fun findInt32Offsets(data: ByteArray, value: Int, startOffset: Int): List<Int> {
        if (data.size < startOffset + 4) return emptyList()
        val b0 = (value and 0xFF).toByte()
        val b1 = ((value ushr 8) and 0xFF).toByte()
        val b2 = ((value ushr 16) and 0xFF).toByte()
        val b3 = ((value ushr 24) and 0xFF).toByte()
        val offsets = ArrayList<Int>()
        for (i in startOffset..data.size - 4) {
            if (data[i] == b0 && data[i + 1] == b1 && data[i + 2] == b2 && data[i + 3] == b3) {
                offsets.add(i)
            }
        }
        return offsets
    }

    /** Each input owns only the source slots declared in its package manifest. */
    internal fun merge(path: String, inputs: List<Pair<Set<Int>, ByteArray>>): ByteArray {
        require(inputs.all { it.first.isNotEmpty() }) { "Missing skin mappings for $path" }
        val owners = HashMap<Int, Int>()
        for ((index, input) in inputs.withIndex()) {
            for (skin in input.first) require(owners.put(skin, index) == null) { "Duplicate source skin $skin at $path" }
        }
        val decoded = inputs.map { DatabinRows.parse(it.second) }
        val baseline = decoded.first()
        fun normalizedHeader(table: DatabinRows) = table.header.copyOf().also { AovZstdEnvelope.writeInt32LE(it, 12, 0) }
        val header = normalizedHeader(baseline)
        val result = LinkedHashMap<Int, ByteArray>()
        fun skinOf(row: ByteArray): Int? = parseRow(path, row)?.skin
        fun keyOf(row: ByteArray) = AovZstdEnvelope.readInt32LE(row, 0)
        val unchanged = baseline.rows.filter { skinOf(it) !in owners }.associateBy(::keyOf)
        val scoped = HashMap<Int, ByteArray>()
        for ((index, table) in decoded.withIndex()) {
            require(header.contentEquals(normalizedHeader(table))) { "Incompatible Databin headers at $path" }
            require(table.rows.map(::keyOf).toSet().size == table.rows.size) { "Duplicate Databin key at $path" }
            val shared = table.rows.filter { skinOf(it) !in owners }
            require(shared.size == unchanged.size && shared.all { row -> unchanged[keyOf(row)]?.contentEquals(row) == true }) {
                "Databin inputs have different baseline rows at $path"
            }
            for (row in table.rows) {
                if (owners[skinOf(row)] == index) {
                    val key = keyOf(row)
                    require(key !in unchanged && scoped.put(key, row) == null) { "Conflicting Databin key $key at $path" }
                }
            }
        }
        for (row in baseline.rows) {
            val key = keyOf(row)
            (scoped.remove(key) ?: unchanged[key])?.let { result[key] = it }
        }
        // Retain baseline order and append newly created keys deterministically.
        result.putAll(scoped.toSortedMap())
        return baseline.copy(rows = result.values.toList()).encode()
    }

    private fun parseRow(path: String, row: ByteArray): Row? {
        val key = AovZstdEnvelope.readInt32LE(row, 0)
        if (key <= 0) return null
        if (path == AUX) return Row(key, key, 0, "Skin $key", row)
        val bank = path.substringAfterLast('/') in bankTables
        val nameOffset = if (bank) 31 else 4
        if (row.size < nameOffset + 4 || (bank && AovZstdEnvelope.readInt32LE(row, 4) != 1)) return null
        val length = AovZstdEnvelope.readInt32LE(row, nameOffset)
        val nameStart = nameOffset + 4
        if (length !in 2..(row.size - nameStart) || row[nameStart + length - 1] != 0.toByte()) return null
        val skinOffset = if (bank) 9 else nameStart + length
        if (skinOffset + 4 > row.size) return null
        val skin = AovZstdEnvelope.readInt32LE(row, skinOffset)
        if (skin <= 0) return null
        return Row(key, skin, skinOffset, row.decodeToString(nameStart, nameStart + length - 1), row)
    }
}
