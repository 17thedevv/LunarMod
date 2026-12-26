package com.lunarmod.resourcekit

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

data class SkinTransformTask(
    val sourceSkinId: Int,
    val targetSkinId: Int,
) {
    val heroId: Int get() = sourceSkinId / 100
    val sourceSkinIndex: Int get() = sourceSkinId % 100
    val targetSkinIndex: Int get() = targetSkinId % 100

    init {
        if (sourceSkinId <= 0 || targetSkinId <= 0) {
            throw ResourceFormatException("Skin IDs must be positive: $sourceSkinId -> $targetSkinId")
        }
        if (sourceSkinId == targetSkinId) {
            throw ResourceFormatException("Source and target skin IDs must differ: $sourceSkinId")
        }
        if (sourceSkinId / 100 != targetSkinId / 100) {
            throw ResourceFormatException("Source $sourceSkinId and target $targetSkinId belong to different heroes")
        }
    }

    companion object {
        fun fromTargetSkinId(targetSkinId: Int): SkinTransformTask {
            val baseSkinId = (targetSkinId / 100) * 100
            if (targetSkinId == baseSkinId) {
                throw ResourceFormatException("Target skin ID $targetSkinId cannot be the hero base slot $baseSkinId")
            }
            return SkinTransformTask(baseSkinId, targetSkinId)
        }
    }
}

data class TransformDiffEntry(
    val resourcePath: String,
    val fieldPath: String,
    val before: String?,
    val after: String?,
)

data class AssetRefTransformResult(
    val outputBinaryX: ByteArray,
    val diffs: List<TransformDiffEntry>,
    val pathRewriteMap: Map<String, String>,
)

data class ActorInfoTransformResult(
    val outputZipBytes: ByteArray,
    val changedMember: String,
    val matchedSkinElementIndex: Int,
    val diffs: List<TransformDiffEntry>,
)

data class ActionPackageTransformResult(
    val outputZipBytes: ByteArray,
    val rewrittenMembers: List<String>,
    val protectedSkippedMembers: List<String>,
    val diffs: List<TransformDiffEntry>,
    val unsupportedMembers: List<String> = emptyList(),
)

data class TransformOptions(
    val includeAssetRef: Boolean = true,
    val includeActorInfo: Boolean = true,
    val includeHeroSkinDatabin: Boolean = true,
    val includeActions: Boolean = true,
    val includeSoundDatabin: Boolean = true,
    val includeSkinAuxDatabin: Boolean = true,
)

data class SkinBuildPlan(
    val resourceVersion: String,
    val tasks: List<SkinTransformTask>,
    val outputFiles: Map<String, ByteArray>,
    val diffs: List<TransformDiffEntry>,
    val warnings: List<String>,
)

object SkinModTransformer {
    private val EFFECT_GROUPS = setOf(
        "particlesInFirstLayer",
        "hurtParticlesInFirstLayer",
        "particlesInOtherLayer",
        "hurtParticlesInOtherLayer",
    )

    private val EXCLUDED_EFFECT_PATTERNS = listOf(
        Regex("^[^/]+/[^/]+/[^/]+/skill/[^/]+$", RegexOption.IGNORE_CASE),
        Regex("^[^/]+/[^/]+/commonresource/[^/]+$", RegexOption.IGNORE_CASE),
        Regex("^[^/]+/commonempty", RegexOption.IGNORE_CASE),
        Regex("^[^/]+/[^/]+/ui_fx/[^/]+$", RegexOption.IGNORE_CASE),
        Regex("^[^/]+/common_effects/[^/]+$", RegexOption.IGNORE_CASE),
        Regex("^[^/]+/huijidi_01", RegexOption.IGNORE_CASE),
        Regex("^[^/]+/tongyong_effects/tongyong_hurt/.+", RegexOption.IGNORE_CASE),
        Regex("^[^/]+/tongyong_effects/Indicator/[^/]+$", RegexOption.IGNORE_CASE),
    )

    private val BASE_SKIN_FIELD_RENAMES = mapOf(
        "ArtSkinPrefabLOD" to "ArtPrefabLOD",
        "ArtSkinPrefabLODEx" to "ArtPrefabLODEx",
        "ArtSkinLobbyShowLOD" to "ArtLobbyShowLOD",
        "ArtSkinLobbyIdleShowLOD" to "ArtLobbyIdleShowLOD",
        "ArtEnemySkinPrefabLOD" to "ArtEnemyPrefabLOD",
        "ArtEnemySkinPrefabLODEx" to "ArtEnemyPrefabLODEx",
    )

    private val PROMOTED_CONFIG_FIELDS = setOf(
        "ArtSkinLobbyShowCamera",
        "ArtSkinLobbyNode",
        "useNewMecanim",
        "MSAA",
        "PreloadAnimatorEffects",
        "LookAt",
        "LightConfig",
    )

    fun transformAssetRef(
        rawBinaryX: ByteArray,
        heroId: Int,
        targetSkinId: Int,
        resourcePath: String = "AssetRefs/Hero/${heroId}_AssetRef.bytes",
    ): AssetRefTransformResult {
        val root = BinaryX.parse(rawBinaryX)
        if (root.runtimeType() != "AssetRefAnalyser.AssetReferenceSet") {
            throw ResourceFormatException("Unexpected AssetRef runtimeType: ${root.runtimeType()}")
        }
        val diffs = ArrayList<TransformDiffEntry>()
        val rewriteMap = LinkedHashMap<String, String>()
        val heroPrefix = "${heroId}_"
        val targetSegment = targetSkinId.toString()

        val updatedChildren = root.children.map { section ->
            if (section.name != "baseSubset") {
                section
            } else {
                val updatedGroups = section.children.map { group ->
                    if (group.name !in EFFECT_GROUPS) {
                        group
                    } else {
                        val updatedElements = group.children.mapIndexed { idx, element ->
                            if (element.name != "Element") {
                                element
                            } else {
                                val updatedPair = element.children.map { field ->
                                    if (field.name == "v1" && field.runtimeType() == "System.String") {
                                        val before = field.primitiveValue() ?: ""
                                        val after = rewriteEffectPath(before, heroPrefix, targetSegment)
                                        if (after != before) {
                                            diffs.add(
                                                TransformDiffEntry(
                                                    resourcePath = resourcePath,
                                                    fieldPath = "AssetRef/baseSubset/${group.name}/Element[$idx]/v1",
                                                    before = before,
                                                    after = after,
                                                ),
                                            )
                                            rewriteMap[before] = after
                                            field.withAttrString("V", after)
                                        } else {
                                            field
                                        }
                                    } else {
                                        field
                                    }
                                }
                                element.copy(children = updatedPair)
                            }
                        }
                        group.copy(children = updatedElements)
                    }
                }
                section.copy(children = updatedGroups)
            }
        }
        val outRoot = root.copy(children = updatedChildren)
        return AssetRefTransformResult(BinaryX.serialize(outRoot), diffs, rewriteMap)
    }

    internal fun rewriteEffectPath(path: String, heroPrefix: String, targetSegment: String): String {
        if (path.isBlank()) return path
        if (EXCLUDED_EFFECT_PATTERNS.any { it.containsMatchIn(path) }) return path
        val segments = path.split('/')
        if (segments.size == 3) {
            if (segments[2].equals(targetSegment, ignoreCase = true)) return path
            return "${segments[0]}/${segments[1]}/$targetSegment/${segments[2]}"
        }
        if (segments.size >= 4 && segments[2].startsWith(heroPrefix, ignoreCase = true)) {
            if (segments[3].equals(targetSegment, ignoreCase = true)) return path
            val rebuilt = ArrayList<String>(segments.size + 1)
            rebuilt.add(segments[0])
            rebuilt.add(segments[1])
            rebuilt.add(segments[2])
            rebuilt.add(targetSegment)
            for (i in 3 until segments.size) rebuilt.add(segments[i])
            return rebuilt.joinToString("/")
        }
        return path
    }

    fun transformActorInfoPackage(
        pkgZipBytes: ByteArray,
        task: SkinTransformTask,
        dictionary: ByteArray?,
        resourcePath: String = "Prefab_Characters/Actor_${task.heroId}_Infos.pkg.bytes",
        codec: ZstdCodec = ZstdJniCodec,
    ): ActorInfoTransformResult {
        val members = PrefabReferenceIndexer.readZipMembersSafely(pkgZipBytes)
        val primary = PrefabReferenceIndexer.selectPrimaryActorInfoMember(members, task.heroId)
            ?: throw ResourceFormatException("No primary actorinfo member found in $resourcePath")

        val decoded = AovZstdEnvelope.decode(primary.second, dictionary, codec = codec)
        val root = BinaryX.parse(decoded)
        if (root.runtimeType() != "Assets.Scripts.GameLogic.CActorInfo") {
            throw ResourceFormatException("Unexpected ActorInfo runtimeType: ${root.runtimeType()}")
        }
        val skinPrefabNode = root.child("SkinPrefab")
            ?: throw ResourceFormatException("ActorInfo missing SkinPrefab node")
        val skinElements = skinPrefabNode.childrenNamed("Element")
        val summaries = skinElements.mapIndexed { idx, el -> PrefabReferenceIndexer.summarizeSkinElement(idx, el) }

        val targetElementIndex = findSkinElementIndex(task.heroId, task.targetSkinId, summaries)
            ?: throw ResourceFormatException(
                "Could not locate SkinPrefab/Element matching skinId ${task.targetSkinId} in ${primary.first}",
            )
        val targetElement = skinElements[targetElementIndex].deepCopy()
        val diffs = ArrayList<TransformDiffEntry>()

        val updatedRoot = if (task.sourceSkinIndex == 0) {
            promoteSkinElementToBase(root, targetElement, primary.first, resourcePath, diffs)
        } else {
            val sourceElementIndex = findSkinElementIndex(task.heroId, task.sourceSkinId, summaries)
                ?: throw ResourceFormatException(
                    "Could not locate source SkinPrefab/Element matching skinId ${task.sourceSkinId} in ${primary.first}",
                )
            replaceSkinElementInList(root, sourceElementIndex, targetElement, primary.first, resourcePath, diffs)
        }

        val reEncodedMember = AovZstdEnvelope.encode(BinaryX.serialize(updatedRoot), dictionary, codec = codec)
        val outMembers = LinkedHashMap(members)
        outMembers[primary.first] = reEncodedMember
        return ActorInfoTransformResult(
            outputZipBytes = packZipMembers(outMembers),
            changedMember = primary.first,
            matchedSkinElementIndex = targetElementIndex,
            diffs = diffs,
        )
    }

    fun transformActionPackage(
        pkgZipBytes: ByteArray,
        pathRewriteMap: Map<String, String>,
        dictionary: ByteArray?,
        resourcePath: String,
        codec: ZstdCodec = ZstdJniCodec,
    ): ActionPackageTransformResult {
        val members = PrefabReferenceIndexer.readZipMembersSafely(pkgZipBytes)
        val outMembers = LinkedHashMap<String, ByteArray>(members.size)
        val rewritten = ArrayList<String>()
        val protectedSkipped = ArrayList<String>()
        val unsupported = ArrayList<String>()
        val diffs = ArrayList<TransformDiffEntry>()

        for ((name, rawEntry) in members) {
            val env = AovZstdEnvelope.inspect(rawEntry)
            when (env.kind) {
                AovEnvelopeKind.PROTECTED_LIKELY -> {
                    protectedSkipped.add(name)
                    outMembers[name] = rawEntry
                }
                AovEnvelopeKind.ZSTD_WRAPPED -> {
                    val xmlBytes = AovZstdEnvelope.decode(rawEntry, dictionary, codec = codec)
                    val doc = try {
                        PrefabReferenceIndexer.parseActionXml(xmlBytes)
                    } catch (_: org.xml.sax.SAXException) {
                        unsupported.add(name)
                        outMembers[name] = rawEntry
                        continue
                    }
                    val fields = PrefabReferenceIndexer.actionStrings(doc)
                    val expected = fields.map { (event, element) -> Triple(event, element.getAttribute("name"), element.getAttribute("value")) }.toMutableList()
                    val changes = ArrayList<TransformDiffEntry>()
                    fields.forEachIndexed { index, (event, element) ->
                        val (_, field, before) = expected[index]
                        if (field in PrefabReferenceIndexer.actionReferenceFields) {
                            val after = pathRewriteMap[before]
                            if (after != null && after != before) {
                                require(after.isNotBlank() && after.none(Char::isISOControl)) { "Invalid Action resource reference" }
                                element.setAttribute("value", after)
                                expected[index] = Triple(event, field, after)
                                changes.add(TransformDiffEntry(resourcePath, "$name/$event/$field[$index]", before, after))
                            }
                        }
                    }
                    if (changes.isNotEmpty()) {
                        val updated = ByteArrayOutputStream()
                        TransformerFactory.newInstance().newTransformer().apply {
                            setOutputProperty(OutputKeys.ENCODING, "UTF-8")
                        }.transform(DOMSource(doc), StreamResult(updated))
                        val updatedBytes = updated.toByteArray()
                        val readBack = PrefabReferenceIndexer.actionStrings(PrefabReferenceIndexer.parseActionXml(updatedBytes))
                            .map { (event, element) -> Triple(event, element.getAttribute("name"), element.getAttribute("value")) }
                        check(readBack == expected) { "Action references changed during serialization: $name" }
                        rewritten.add(name)
                        diffs.addAll(changes)
                        outMembers[name] = AovZstdEnvelope.encode(updatedBytes, dictionary, codec = codec)
                    } else {
                        outMembers[name] = rawEntry
                    }
                }
                else -> {
                    unsupported.add(name)
                    outMembers[name] = rawEntry
                }
            }
        }
        return ActionPackageTransformResult(
            outputZipBytes = packZipMembers(outMembers),
            rewrittenMembers = rewritten,
            protectedSkippedMembers = protectedSkipped,
            diffs = diffs,
            unsupportedMembers = unsupported,
        )
    }

    fun transformVersionedResourceTree(
        resourcesVersionRoot: Path,
        resourceVersion: String,
        tasks: List<SkinTransformTask>,
        dictionary: ByteArray?,
        options: TransformOptions = TransformOptions(),
        codec: ZstdCodec = ZstdJniCodec,
    ): SkinBuildPlan {
        if (tasks.isEmpty()) throw ResourceFormatException("At least one skin transform task is required")
        val duplicateSource = tasks.groupBy { it.sourceSkinId }.filterValues { it.size > 1 }.keys
        if (duplicateSource.isNotEmpty()) {
            throw ResourceFormatException("Duplicate sourceSkinId in tasks: $duplicateSource")
        }
        if (options.includeAssetRef && tasks.map { it.heroId }.distinct().size != tasks.size) {
            throw ResourceFormatException("Mỗi tướng chỉ nhận một phép chuyển trong cùng gói vì AssetRef có vùng tham chiếu gốc dùng chung.")
        }

        val outputs = LinkedHashMap<String, ByteArray>()
        val diffs = ArrayList<TransformDiffEntry>()
        val warnings = ArrayList<String>()
        val prefix = "Resources/$resourceVersion/"
        val sourceRoot by lazy { resourcesVersionRoot.toRealPath() }

        fun readSource(path: Path): ByteArray {
            val resolved = path.toRealPath()
            require(resolved.startsWith(sourceRoot)) { "Resource metadata is outside the selected baseline: $path" }
            return Files.newInputStream(resolved).use { input ->
                ByteArrayOutputStream().also { VerifiedModPayload.copyBounded(input, it, 32L * 1024 * 1024) }.toByteArray()
            }
        }

        // 1. Shared heroSkin.bytes (MSES v7)
        val heroSkinRel = "Databin/Client/Actor/heroSkin.bytes"
        val heroSkinPath = resourcesVersionRoot.resolve(heroSkinRel)
        if (options.includeHeroSkinDatabin && Files.isRegularFile(heroSkinPath)) {
            val decoded = AovZstdEnvelope.decode(readSource(heroSkinPath), dictionary, codec = codec)
            var table = MsesHeroSkinTable.parse(decoded)
            for (task in tasks) {
                val src = table.findSkin(task.sourceSkinId)
                val dst = table.findSkin(task.targetSkinId)
                if (src != null && dst != null && src.structured != null && dst.structured != null) {
                    table = table.rebaseSkin(task.sourceSkinId, task.targetSkinId)
                    diffs.add(
                        TransformDiffEntry(
                            resourcePath = prefix + heroSkinRel,
                            fieldPath = "heroSkin[${task.sourceSkinId}]",
                            before = "skinId=${task.sourceSkinId},pic=${src.structured.skinPicId}",
                            after = "rebasedFrom=${task.targetSkinId},pic=30${task.heroId}${src.structured.skinIndex}",
                        ),
                    )
                } else {
                    warnings.add("Skipped MSES heroSkin rebase for ${task.sourceSkinId}->${task.targetSkinId}: record missing or non-standard layout")
                }
            }
            outputs[prefix + heroSkinRel] = AovZstdEnvelope.encode(table.serialize(), dictionary, codec = codec)
        } else if (options.includeHeroSkinDatabin) {
            warnings.add("Missing $heroSkinRel in source resource tree")
        }

        val soundPaths = SkinSoundDatabin.transformablePaths.toSet()
        for (relative in (SkinResourceProfiler.CORE_SOUND_DATABINS + SkinResourceProfiler.SKIN_AUX_DATABINS)) {
            val isSound = relative.startsWith("Databin/Client/Sound/")
            if (isSound && !options.includeSoundDatabin || !isSound && !options.includeSkinAuxDatabin) continue
            val file = resourcesVersionRoot.resolve(relative)
            if (!Files.isRegularFile(file)) continue
            val stored = readSource(file)
            val envelope = AovZstdEnvelope.inspect(stored).kind
            if (envelope == AovEnvelopeKind.PROTECTED_LIKELY) {
                warnings.add("Bảng được bảo vệ, giữ nguyên: $relative")
                continue
            }
            if (relative !in soundPaths) continue
            if (envelope != AovEnvelopeKind.MSES_RAW && envelope != AovEnvelopeKind.ZSTD_WRAPPED) {
                warnings.add("Định dạng bảng chưa được xác nhận: $relative")
                continue
            }
            val raw = AovZstdEnvelope.decode(stored, dictionary, codec = codec)
            if (AovZstdEnvelope.inspect(raw).kind != AovEnvelopeKind.MSES_RAW) {
                warnings.add("Bảng sau giải nén không có schema MSES đã xác minh: $relative")
                continue
            }
            val result = SkinSoundDatabin.rebase(relative, raw, tasks)
            if (result.diffs.isNotEmpty()) {
                outputs[prefix + relative] = if (envelope == AovEnvelopeKind.MSES_RAW) result.bytes
                else AovZstdEnvelope.encode(result.bytes, dictionary, codec = codec)
                diffs.addAll(result.diffs.map { it.copy(resourcePath = prefix + it.resourcePath) })
            }
            warnings.addAll(result.warnings)
        }

        // Per-hero AssetRef, ActorInfo, Actions
        for (task in tasks) {
            var rewriteMap: Map<String, String> = emptyMap()
            val assetRefRel = "AssetRefs/Hero/${task.heroId}_AssetRef.bytes"
            val assetRefPath = resourcesVersionRoot.resolve(assetRefRel)
            if (options.includeAssetRef && Files.isRegularFile(assetRefPath)) {
                val decoded = AovZstdEnvelope.decode(readSource(assetRefPath), dictionary, codec = codec)
                val res = transformAssetRef(decoded, task.heroId, task.targetSkinId, prefix + assetRefRel)
                outputs[prefix + assetRefRel] = AovZstdEnvelope.encode(res.outputBinaryX, dictionary, codec = codec)
                diffs.addAll(res.diffs)
                rewriteMap = res.pathRewriteMap
            } else if (options.includeAssetRef) {
                warnings.add("Missing $assetRefRel for hero ${task.heroId}")
            }

            val actorInfoRel = "Prefab_Characters/Actor_${task.heroId}_Infos.pkg.bytes"
            val actorInfoPath = resourcesVersionRoot.resolve(actorInfoRel)
            if (options.includeActorInfo && Files.isRegularFile(actorInfoPath)) {
                val res = transformActorInfoPackage(
                    readSource(actorInfoPath), task, dictionary, prefix + actorInfoRel, codec,
                )
                outputs[prefix + actorInfoRel] = res.outputZipBytes
                diffs.addAll(res.diffs)
            } else if (options.includeActorInfo) {
                warnings.add("Missing $actorInfoRel for hero ${task.heroId}")
            }

            val actionsRel = "Ages/Prefab_Characters/Prefab_Hero/Actor_${task.heroId}_Actions.pkg.bytes"
            val actionsPath = resourcesVersionRoot.resolve(actionsRel)
            if (options.includeActions && Files.isRegularFile(actionsPath) && rewriteMap.isNotEmpty()) {
                val res = transformActionPackage(
                    readSource(actionsPath), rewriteMap, dictionary, prefix + actionsRel, codec,
                )
                if (res.protectedSkippedMembers.isNotEmpty()) {
                    warnings.add(
                        "Preserved ${res.protectedSkippedMembers.size} protected (22 4A 67) member(s) untouched in $actionsRel",
                    )
                }
                if (res.unsupportedMembers.isNotEmpty()) {
                    warnings.add("${res.unsupportedMembers.size} unsupported Action member(s) preserved in $actionsRel")
                }
                if (res.rewrittenMembers.isNotEmpty()) {
                    outputs[prefix + actionsRel] = res.outputZipBytes
                    diffs.addAll(res.diffs)
                }
            }
        }

        return SkinBuildPlan(resourceVersion, tasks, outputs, diffs, warnings)
    }

    private fun findSkinElementIndex(
        heroId: Int,
        skinId: Int,
        summaries: List<ActorSkinElementSummary>,
    ): Int? {
        val skinIndex = skinId % 100
        val prefixes = listOf("${heroId}${skinIndex + 1}_", "${skinId}_")
        for (prefix in prefixes) {
            val hit = summaries.firstOrNull { el ->
                el.prefabLodPaths.any { it.substringAfterLast('/').startsWith(prefix, ignoreCase = true) }
            }
            if (hit != null) return hit.elementIndex
        }
        return null
    }

    private fun promoteSkinElementToBase(
        root: BinaryXNode,
        skinElement: BinaryXNode,
        memberName: String,
        resourcePath: String,
        diffs: MutableList<TransformDiffEntry>,
    ): BinaryXNode {
        val promotedByName = LinkedHashMap<String, BinaryXNode>()
        for (child in skinElement.children) {
            val mappedName = BASE_SKIN_FIELD_RENAMES[child.name]
            if (mappedName != null) {
                // Skip empty/null enemy override arrays so existing base enemy LODs are not wiped out.
                if (mappedName.startsWith("ArtEnemy") && isAllNullOrBlankArray(child)) continue
                promotedByName[mappedName] = child.rename(mappedName)
            } else if (child.name in PROMOTED_CONFIG_FIELDS) {
                promotedByName[child.name] = child.deepCopy()
            }
        }

        val replacedNames = HashSet<String>()
        val nextChildren = ArrayList<BinaryXNode>(root.children.size + promotedByName.size)
        for (existing in root.children) {
            val replacement = promotedByName[existing.name]
            if (replacement != null && replacedNames.add(existing.name)) {
                recordNodeChange(resourcePath, "$memberName/${existing.name}", existing, replacement, diffs)
                nextChildren.add(replacement)
            } else {
                nextChildren.add(existing)
            }
        }
        // Insert any newly introduced fields (e.g., ArtSkinLobbyNode, PreloadAnimatorEffects) right before SkinPrefab.
        val insertIndex = nextChildren.indexOfFirst { it.name == "SkinPrefab" }.let { if (it >= 0) it else nextChildren.size }
        val additions = promotedByName.filterKeys { it !in replacedNames }.values.toList()
        for (added in additions) {
            recordNodeChange(resourcePath, "$memberName/${added.name}", null, added, diffs)
        }
        nextChildren.addAll(insertIndex, additions)
        return root.copy(children = nextChildren)
    }

    private fun replaceSkinElementInList(
        root: BinaryXNode,
        sourceIndex: Int,
        targetElement: BinaryXNode,
        memberName: String,
        resourcePath: String,
        diffs: MutableList<TransformDiffEntry>,
    ): BinaryXNode {
        val nextChildren = root.children.map { child ->
            if (child.name != "SkinPrefab") {
                child
            } else {
                val updated = child.children.mapIndexed { idx, el ->
                    if (idx == sourceIndex) {
                        recordNodeChange(resourcePath, "$memberName/SkinPrefab/Element[$sourceIndex]", el, targetElement, diffs)
                        targetElement
                    } else {
                        el
                    }
                }
                child.copy(children = updated)
            }
        }
        return root.copy(children = nextChildren)
    }

    private fun isAllNullOrBlankArray(node: BinaryXNode): Boolean =
        node.children.all { child ->
            child.nodeType() == "NULLY" || child.primitiveValue().isNullOrBlank()
        }

    private fun recordNodeChange(
        resourcePath: String,
        fieldPath: String,
        before: BinaryXNode?,
        after: BinaryXNode,
        diffs: MutableList<TransformDiffEntry>,
    ) {
        val beforeSummary = before?.let(::summarizeNodeValue)
        val afterSummary = summarizeNodeValue(after)
        if (beforeSummary != afterSummary) {
            diffs.add(TransformDiffEntry(resourcePath, fieldPath, beforeSummary, afterSummary))
        }
    }

    private fun summarizeNodeValue(node: BinaryXNode): String {
        val prim = node.primitiveValue()
        if (prim != null) return prim
        val elems = node.childrenNamed("Element").mapNotNull { it.primitiveValue() }
        if (elems.isNotEmpty()) return elems.joinToString(", ")
        return "${node.name}(${node.children.size} children)"
    }

    private fun packZipMembers(members: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.setLevel(Deflater.DEFAULT_COMPRESSION)
            for ((name, bytes) in members) {
                val entry = ZipEntry(name).apply { time = 0L }
                zos.putNextEntry(entry)
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
