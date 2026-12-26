package com.lunarmod.resourcekit

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element

enum class ReferenceSource {
    HERO_SKIN_MSES,
    ACTOR_INFO,
    ASSET_REF_BASE,
    ASSET_REF_SKIN_SUBSET,
    ACTION_XML,
}

enum class ResolutionStatus {
    RESOLVED,
    AMBIGUOUS,
    UNRESOLVED,
}

enum class SlotMappingConfidence {
    BASE_SLOT,
    MATCHED_BY_PREFIX,
    UNRESOLVED,
}

enum class ActionMemberStatus {
    READABLE_XML,
    PROTECTED_SKIPPED,
    UNSUPPORTED,
}

data class ReferenceOrigin(
    val source: ReferenceSource,
    val fieldLocation: String,
    val skinId: Int? = null,
    val memberName: String? = null,
)

data class IndexedReference(
    val path: String,
    val origins: List<ReferenceOrigin>,
    val bundleCandidates: List<String>,
    val status: ResolutionStatus,
)

data class ActorSkinElementSummary(
    val elementIndex: Int,
    val prefabLodPaths: List<String>,
    val lobbyShowLodPaths: List<String>,
    val lobbyCameraPath: String?,
    val lobbyNodePath: String?,
    val fieldNames: List<String>,
)

data class SkinSlotMapping(
    val skinId: Int,
    val skinIndex: Int?,
    val matchedElementIndex: Int?,
    val matchedPrefix: String?,
    val confidence: SlotMappingConfidence,
)

data class ActionMemberSummary(
    val memberName: String,
    val status: ActionMemberStatus,
    val resourceReferences: List<String> = emptyList(),
    val soundEvents: List<String> = emptyList(),
)

data class HeroResourceIndex(
    val heroId: Int,
    val resourceVersion: String,
    val skins: List<HeroSkinRecord>,
    val actorMemberName: String?,
    val actorSkinElements: List<ActorSkinElementSummary>,
    val skinSlotMappings: List<SkinSlotMapping>,
    val assetRefSkinSubsetIds: List<Int>,
    val actionMembers: List<ActionMemberSummary>,
    val references: List<IndexedReference>,
    val soundEvents: List<String>,
) {
    val resolvedCount: Int get() = references.count { it.status == ResolutionStatus.RESOLVED }
    val unresolvedCount: Int get() = references.count { it.status == ResolutionStatus.UNRESOLVED }
    val protectedActionCount: Int get() = actionMembers.count { it.status == ActionMemberStatus.PROTECTED_SKIPPED }
}

object PrefabReferenceIndexer {
    private const val MAX_ZIP_ENTRIES = 1_000
    private const val MAX_MEMBER_BYTES = 8 * 1024 * 1024
    private const val MAX_NESTED_METADATA_BYTES = 64 * 1024 * 1024

    /**
     * Parses Unity text `.assetbundle.manifest` (`Assets:` list) and indexes paths
     * normalized by stripping `Assets/Prefabs/` and `.prefab` (case-insensitive).
     */
    fun parseUnityTextManifest(manifestBytes: ByteArray, bundleLabel: String): Map<String, List<String>> {
        val text = manifestBytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        val lines = text.lines()
        val startIndex = lines.indexOfFirst { it.trim() == "Assets:" }
        if (startIndex < 0) return emptyMap()
        val result = LinkedHashMap<String, MutableList<String>>()
        for (line in lines.drop(startIndex + 1)) {
            if (!line.startsWith("- ")) break
            val asset = line.removePrefix("- ").trim()
            if (asset.startsWith("Assets/Prefabs/", ignoreCase = true) && asset.endsWith(".prefab", ignoreCase = true)) {
                val normalized = asset.substring("Assets/Prefabs/".length, asset.length - ".prefab".length).lowercase()
                result.getOrPut(normalized) { ArrayList() }.add("$bundleLabel::$asset")
            }
        }
        return result
    }

    /** Parses `bundle_path,asset_path` CSV (compatible with LunarMod-Lab's `export_bundle_metadata.py`). */
    fun parseBundleAssetMapCsv(csvBytes: ByteArray): Map<String, List<String>> {
        val text = csvBytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        val result = LinkedHashMap<String, MutableList<String>>()
        text.lineSequence().drop(1).forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            val comma = line.indexOf(',')
            if (comma <= 0 || comma == line.lastIndex) return@forEach
            val bundle = line.substring(0, comma).trim().trim('"')
            val asset = line.substring(comma + 1).trim().trim('"')
            val key = normalizeAssetLookupKey(asset)
            result.getOrPut(key) { ArrayList() }.add("$bundle::$asset")
        }
        return result
    }

    fun indexHero(
        heroId: Int,
        resourceVersion: String,
        heroSkinTable: MsesHeroSkinTable?,
        actorInfoPkgZip: ByteArray?,
        assetRefWrapped: ByteArray?,
        actionsPkgZip: ByteArray?,
        dictionary: ByteArray?,
        bundleCatalog: Map<String, List<String>> = emptyMap(),
        codec: ZstdCodec = ZstdJniCodec,
    ): HeroResourceIndex {
        val skins = heroSkinTable?.skinsForHero(heroId).orEmpty()
        val originsByPath = LinkedHashMap<String, MutableList<ReferenceOrigin>>()
        val soundEvents = LinkedHashSet<String>()

        for (skin in skins) {
            for (token in skin.assetTokens) {
                originsByPath.getOrPut(token) { ArrayList() }
                    .add(ReferenceOrigin(ReferenceSource.HERO_SKIN_MSES, "heroSkin[${skin.skinId}]", skin.skinId))
            }
        }

        var actorMemberName: String? = null
        val actorSkinElements = ArrayList<ActorSkinElementSummary>()
        if (actorInfoPkgZip != null) {
            val members = readZipMembersSafely(actorInfoPkgZip)
            val primary = selectPrimaryActorInfoMember(members, heroId)
            if (primary != null) {
                actorMemberName = primary.first
                val actorRaw = AovZstdEnvelope.decode(primary.second, dictionary, codec = codec)
                val actorRoot = BinaryX.parse(actorRaw)
                if (actorRoot.runtimeType() != "Assets.Scripts.GameLogic.CActorInfo") {
                    throw ResourceFormatException("Unexpected ActorInfo runtimeType: ${actorRoot.runtimeType()}")
                }
                for ((path, location) in actorRoot.collectTypedStringPaths()) {
                    originsByPath.getOrPut(path) { ArrayList() }
                        .add(ReferenceOrigin(ReferenceSource.ACTOR_INFO, location, memberName = actorMemberName))
                }
                val skinPrefab = actorRoot.child("SkinPrefab")
                skinPrefab?.childrenNamed("Element")?.forEachIndexed { idx, element ->
                    actorSkinElements.add(summarizeSkinElement(idx, element))
                }
            }
        }

        val subsetIds = ArrayList<Int>()
        if (assetRefWrapped != null) {
            val refRaw = AovZstdEnvelope.decode(assetRefWrapped, dictionary, codec = codec)
            val refRoot = BinaryX.parse(refRaw)
            if (refRoot.runtimeType() != "AssetRefAnalyser.AssetReferenceSet") {
                throw ResourceFormatException("Unexpected AssetRef runtimeType: ${refRoot.runtimeType()}")
            }
            val baseSubset = refRoot.child("baseSubset")
                ?: throw ResourceFormatException("Missing AssetRef baseSubset node")
            for ((path, location) in baseSubset.collectTypedStringPaths("/baseSubset")) {
                originsByPath.getOrPut(path) { ArrayList() }
                    .add(ReferenceOrigin(ReferenceSource.ASSET_REF_BASE, location))
            }
            refRoot.child("skinSubset")?.childrenNamed("Element")?.forEachIndexed { idx, entry ->
                val v1 = entry.child("v1")?.primitiveValue()?.toIntOrNull()
                val v2 = entry.child("v2")
                if (v1 != null && v2 != null) {
                    subsetIds.add(v1)
                    for ((path, location) in v2.collectTypedStringPaths("/skinSubset/Element[$idx]/v2")) {
                        originsByPath.getOrPut(path) { ArrayList() }
                            .add(ReferenceOrigin(ReferenceSource.ASSET_REF_SKIN_SUBSET, location, skinId = v1))
                    }
                }
            }
        }

        val actionMembers = ArrayList<ActionMemberSummary>()
        if (actionsPkgZip != null) {
            val members = readZipMembersSafely(actionsPkgZip)
            for ((name, rawEntry) in members) {
                val env = AovZstdEnvelope.inspect(rawEntry)
                when (env.kind) {
                    AovEnvelopeKind.PROTECTED_LIKELY -> {
                        actionMembers.add(ActionMemberSummary(name, ActionMemberStatus.PROTECTED_SKIPPED))
                    }
                    AovEnvelopeKind.ZSTD_WRAPPED -> {
                        val xmlBytes = AovZstdEnvelope.decode(rawEntry, dictionary, codec = codec)
                        val parsed = parseActionXmlReferences(xmlBytes)
                        parsed.first.forEach { (fieldName, value) ->
                            originsByPath.getOrPut(value) { ArrayList() }
                                .add(ReferenceOrigin(ReferenceSource.ACTION_XML, fieldName, memberName = name))
                        }
                        soundEvents.addAll(parsed.second)
                        actionMembers.add(
                            ActionMemberSummary(
                                memberName = name,
                                status = ActionMemberStatus.READABLE_XML,
                                resourceReferences = parsed.first.map { it.second }.distinct(),
                                soundEvents = parsed.second.distinct(),
                            ),
                        )
                    }
                    else -> {
                        actionMembers.add(ActionMemberSummary(name, ActionMemberStatus.UNSUPPORTED))
                    }
                }
            }
        }

        val slotMappings = skins.map { skin -> mapSkinToActorSlot(heroId, skin, actorSkinElements) }

        val indexed = originsByPath.entries.sortedBy { it.key }.map { (path, origins) ->
            val key = normalizeAssetLookupKey(path)
            val candidates = bundleCatalog[key].orEmpty().distinct()
            val status = when {
                candidates.size == 1 -> ResolutionStatus.RESOLVED
                candidates.size > 1 -> ResolutionStatus.AMBIGUOUS
                else -> ResolutionStatus.UNRESOLVED
            }
            IndexedReference(path, origins, candidates, status)
        }

        return HeroResourceIndex(
            heroId = heroId,
            resourceVersion = resourceVersion,
            skins = skins,
            actorMemberName = actorMemberName,
            actorSkinElements = actorSkinElements,
            skinSlotMappings = slotMappings,
            assetRefSkinSubsetIds = subsetIds,
            actionMembers = actionMembers,
            references = indexed,
            soundEvents = soundEvents.sorted(),
        )
    }

    internal fun mapSkinToActorSlot(
        heroId: Int,
        skin: HeroSkinRecord,
        elements: List<ActorSkinElementSummary>,
    ): SkinSlotMapping {
        val skinIndex = skin.structured?.skinIndex ?: (skin.skinId % 100)
        if (skinIndex == 0) {
            return SkinSlotMapping(skin.skinId, 0, null, "${heroId}1_", SlotMappingConfidence.BASE_SLOT)
        }
        val candidatePrefixes = listOf(
            "${heroId}${skinIndex + 1}_",
            "${skin.skinId}_",
        )
        for (prefix in candidatePrefixes) {
            val matched = elements.firstOrNull { el ->
                el.prefabLodPaths.any { path ->
                    val basename = path.substringAfterLast('/')
                    basename.startsWith(prefix, ignoreCase = true)
                }
            }
            if (matched != null) {
                return SkinSlotMapping(
                    skinId = skin.skinId,
                    skinIndex = skinIndex,
                    matchedElementIndex = matched.elementIndex,
                    matchedPrefix = prefix,
                    confidence = SlotMappingConfidence.MATCHED_BY_PREFIX,
                )
            }
        }
        return SkinSlotMapping(skin.skinId, skinIndex, null, null, SlotMappingConfidence.UNRESOLVED)
    }

    internal fun summarizeSkinElement(index: Int, element: BinaryXNode): ActorSkinElementSummary {
        fun arrayStrings(childName: String): List<String> =
            element.child(childName)?.childrenNamed("Element")?.mapNotNull { it.primitiveValue() }?.filter { it.isNotEmpty() }.orEmpty()
        return ActorSkinElementSummary(
            elementIndex = index,
            prefabLodPaths = arrayStrings("ArtSkinPrefabLOD"),
            lobbyShowLodPaths = arrayStrings("ArtSkinLobbyShowLOD"),
            lobbyCameraPath = element.child("ArtSkinLobbyShowCamera")?.primitiveValue()?.takeIf { it.isNotEmpty() },
            lobbyNodePath = element.child("ArtSkinLobbyNode")?.primitiveValue()?.takeIf { it.isNotEmpty() },
            fieldNames = element.children.map { it.name }.sorted(),
        )
    }

    internal fun selectPrimaryActorInfoMember(
        members: Map<String, ByteArray>,
        heroId: Int,
    ): Pair<String, ByteArray>? {
        val candidates = members.entries.filter { it.key.endsWith("_actorinfo.bytes", ignoreCase = true) }
        val nonTutorial = candidates.firstOrNull { !it.key.contains("tutorial", ignoreCase = true) }
        return (nonTutorial ?: candidates.firstOrNull())?.let { it.key to it.value }
            ?: members.entries.firstOrNull { it.key.contains("${heroId}_") }?.let { it.key to it.value }
    }

    internal fun readZipMembersSafely(zipBytes: ByteArray): LinkedHashMap<String, ByteArray> {
        val members = LinkedHashMap<String, ByteArray>()
        val seenLower = HashSet<String>()
        // The reference ActorInfo uses ZIP64 data descriptors for small members. The central
        // directory supplies the sizes without relying on ZipInputStream's descriptor detection.
        val archive = Files.createTempFile("lunarmod-metadata-", ".zip")
        try {
            Files.write(archive, zipBytes)
            ZipFile(archive.toFile()).use { zip ->
                if (zip.size() > MAX_ZIP_ENTRIES) {
                    throw ResourceFormatException("Nested ZIP exceeds entry limit $MAX_ZIP_ENTRIES")
                }
                var total = 0
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    val name = entry.name
                    if (!ModPackagePaths.isSafeRelativePath(name)) {
                        throw ResourceFormatException("Unsafe ZIP member path: $name")
                    }
                    if (!seenLower.add(name.lowercase())) {
                        throw ResourceFormatException("Duplicate normalized ZIP member path: $name")
                    }
                    val limit = minOf(MAX_MEMBER_BYTES, MAX_NESTED_METADATA_BYTES - total)
                    if (entry.size !in 0..limit.toLong()) {
                        throw ResourceFormatException("Nested ZIP size limit at $name")
                    }
                    val content = zip.getInputStream(entry).use { readBoundedStream(it, limit) }
                    val crc = CRC32().apply { update(content) }.value
                    if (content.size.toLong() != entry.size || crc != entry.crc) {
                        throw ResourceFormatException("Nested ZIP size or CRC mismatch at $name")
                    }
                    total += content.size
                    members[name] = content
                }
            }
        } finally {
            Files.deleteIfExists(archive)
        }
        return members
    }

    internal fun parseActionXml(xmlBytes: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            isExpandEntityReferences = false
        }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
    }

    internal fun actionStrings(doc: Document): List<Pair<String, Element>> {
        val strings = linkedMapOf<Element, String>()
        val tracks = doc.getElementsByTagName("Track")
        for (i in 0 until tracks.length) {
            val track = tracks.item(i) as Element
            val eventType = track.getAttribute("eventType")
            val fields = track.getElementsByTagName("String")
            for (j in 0 until fields.length) strings[fields.item(j) as Element] = eventType
        }
        return strings.map { (field, eventType) -> eventType to field }
    }

    internal val actionReferenceFields = setOf("resourceName", "prefabName")

    private fun parseActionXmlReferences(xmlBytes: ByteArray): Pair<List<Pair<String, String>>, List<String>> {
        val refs = ArrayList<Pair<String, String>>()
        val sounds = ArrayList<String>()
        for ((eventType, field) in actionStrings(parseActionXml(xmlBytes))) {
            val attrName = field.getAttribute("name")
            val attrValue = field.getAttribute("value")
            if (attrValue.isEmpty()) continue
            if (attrName in actionReferenceFields) {
                refs.add("$eventType.$attrName" to attrValue)
            } else if (eventType == "PlayHeroSoundTick" && attrName == "eventName") {
                sounds.add(attrValue)
            }
        }
        return refs to sounds
    }

    private fun readBoundedStream(input: InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) throw ResourceFormatException("ZIP member exceeds limit $maxBytes bytes")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun normalizeAssetLookupKey(path: String): String {
        var value = path.trim()
        if (value.startsWith("Assets/Prefabs/", ignoreCase = true)) {
            value = value.substring("Assets/Prefabs/".length)
        }
        if (value.endsWith(".prefab", ignoreCase = true)) {
            value = value.substring(0, value.length - ".prefab".length)
        }
        return value.lowercase()
    }
}
