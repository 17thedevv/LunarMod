package com.lunarmod.resourcekit

import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import java.io.StringReader
import java.nio.file.Path
import java.util.ArrayDeque

enum class SkinDependencyKind {
    SKIN, HERO, MESH, MATERIAL, TEXTURE, SHADER, RIG, ANIMATION, PREFAB, PARTICLE_EFFECT, SKILL_EFFECT,
    SOUND_BANK, SOUND_EVENT, ACTION_CONFIGURATION, RESOURCE_REFERENCE,
}

enum class SkinDependencyStatus { RESOLVED, MISSING, AMBIGUOUS, VERSION_MISMATCH, PROTECTED, UNSUPPORTED, UNVERIFIED }
enum class SkinDependencySource { PACKAGE, TARGET_BASELINE }

data class SkinDependencyKey(val kind: SkinDependencyKind, val logicalPath: String) {
    init {
        require(logicalPath.isNotBlank() && logicalPath.length <= 1024 && logicalPath.none(Char::isISOControl))
    }
}

data class SkinDependencyOrigin(val sourcePath: String, val evidence: String)

data class SkinDependencySeed(val key: SkinDependencyKey, val origin: SkinDependencyOrigin)

/** Object-level mapping supplied by a catalog/exporter for an exact resource revision. */
data class SkinDependencyBinding(
    val key: SkinDependencyKey,
    val version: String,
    val physicalPath: String,
    val sha256: String,
    val objectId: String,
    val evidence: String,
    val dependencies: List<SkinDependencyKey> = emptyList(),
    val dependenciesComplete: Boolean = false,
    val status: SkinDependencyStatus = SkinDependencyStatus.RESOLVED,
) {
    init {
        require(ModPackagePaths.isSafeRelativePath(physicalPath) &&
            (physicalPath.startsWith("Resources/") || physicalPath.startsWith("Extra/")))
        require(version.isNotBlank() && objectId.isNotBlank() && evidence.isNotBlank())
        require(sha256.matches(Regex("[0-9a-f]{64}")))
        require(status in setOf(SkinDependencyStatus.RESOLVED, SkinDependencyStatus.PROTECTED, SkinDependencyStatus.UNSUPPORTED))
    }
}

/** A missing hash can mean an unscanned source. Absence is conclusive only in an exhaustive inventory. */
data class SkinResourceInventory(
    val suppliedFiles: Map<String, Path> = emptyMap(),
    val baselinePaths: Set<String> = emptySet(),
    val baselineComplete: Boolean = false,
    val baselineHash: (String) -> String? = { null },
    internal val generatedHashes: Map<String, String> = emptyMap(),
) {
    internal fun digest(path: String): String? =
        generatedHashes[path] ?: suppliedFiles[path]?.let(VerifiedModPayload::sha256) ?: baselineHash(path)

    internal fun source(path: String): SkinDependencySource =
        if (path in suppliedFiles || path in generatedHashes) SkinDependencySource.PACKAGE else SkinDependencySource.TARGET_BASELINE
}

data class SkinDependencyNode(
    val key: SkinDependencyKey,
    val status: SkinDependencyStatus,
    val version: String,
    val origins: List<SkinDependencyOrigin>,
    val physicalPath: String? = null,
    val objectId: String? = null,
    val sha256: String? = null,
    val candidates: List<String> = emptyList(),
    val detail: String? = null,
    val supplied: Boolean = false,
    val fulfilledBy: SkinDependencySource? = null,
)

data class SkinDependencyEdge(val from: SkinDependencyKey, val to: SkinDependencyKey)

data class SkinDependencyGraph(
    val heroId: Int,
    val skinId: Int,
    val version: String,
    val nodes: List<SkinDependencyNode>,
    val edges: List<SkinDependencyEdge>,
    val issues: List<String>,
    val closureAttested: Boolean,
) {
    val complete: Boolean
        get() = closureAttested && issues.isEmpty() && nodes.size > 2 &&
            nodes.all { it.status == SkinDependencyStatus.RESOLVED }
}

object SkinDependencyCatalog {
    /** JSON sidecar from an authorized source. The graph keeps the catalog's evidence label for review. */
    fun parse(json: String): List<SkinDependencyBinding> {
        val root = JsonReader(StringReader(json)).use { reader ->
            reader.strictness = Strictness.STRICT
            val document = JsonParser.parseReader(reader)
            require(reader.peek() == com.google.gson.stream.JsonToken.END_DOCUMENT) { "Unexpected content after dependency catalog" }
            document.asJsonObject
        }
        require(root.get("schemaVersion")?.let { it.isJsonPrimitive && it.asJsonPrimitive.isNumber && it.asString == "1" } == true) {
            "Unsupported dependency catalog schema"
        }
        val bindings = root.getAsJsonArray("bindings") ?: error("Missing dependency bindings")
        require(bindings.size() <= SkinDependencyResolver.MAX_NODES) { "Dependency catalog is too large" }
        return bindings.map { item ->
            val entry = item.asJsonObject
            val dependencies = entry.getAsJsonArray("dependencies") ?: error("Missing dependency list")
            require(dependencies.size() <= SkinDependencyResolver.MAX_NODES) { "Dependency list is too large" }
            SkinDependencyBinding(
                SkinDependencyKey(SkinDependencyKind.valueOf(entry.get("kind").asString), entry.get("logicalPath").asString),
                entry.get("version").asString, entry.get("physicalPath").asString, entry.get("sha256").asString,
                entry.get("objectId").asString, entry.get("evidence").asString,
                dependencies.map {
                    val key = it.asJsonObject
                    SkinDependencyKey(SkinDependencyKind.valueOf(key.get("kind").asString), key.get("logicalPath").asString)
                },
                entry.get("dependenciesComplete")?.let { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean && it.asBoolean } == true,
                entry.get("status")?.asString?.let(SkinDependencyStatus::valueOf) ?: SkinDependencyStatus.RESOLVED,
            )
        }
    }
}

object SkinDependencyResolver {
    internal const val MAX_NODES = 10_000
    private const val MAX_EDGES = 50_000
    private val keyOrder = compareBy<SkinDependencyKey>({ it.kind.name }, { it.logicalPath })

    fun resolve(
        heroId: Int,
        skinId: Int,
        version: String,
        references: List<SkinDependencySeed>,
        bindings: List<SkinDependencyBinding> = emptyList(),
        inventory: SkinResourceInventory = SkinResourceInventory(),
        issues: List<String> = emptyList(),
    ): SkinDependencyGraph {
        require(heroId > 0 && skinId / 100 == heroId && version.isNotBlank())
        require(bindings.size <= MAX_NODES && references.size <= MAX_EDGES) { "Dependency graph is too large" }
        val hero = SkinDependencyKey(SkinDependencyKind.HERO, heroId.toString())
        val skin = SkinDependencyKey(SkinDependencyKind.SKIN, skinId.toString())
        val target = SkinDependencyOrigin("skin-selection", "Hero and skin identifiers in the selected resource scope")
        val origins = mutableMapOf(hero to linkedSetOf(target), skin to linkedSetOf(target))
        val edges = linkedSetOf(SkinDependencyEdge(skin, hero))
        val catalog = bindings.distinct().groupBy { it.key }
        val nodes = linkedMapOf(
            hero to SkinDependencyNode(hero, SkinDependencyStatus.RESOLVED, version, listOf(target)),
            skin to SkinDependencyNode(skin, SkinDependencyStatus.RESOLVED, version, listOf(target)),
        )
        val queue = ArrayDeque<SkinDependencyKey>()
        val queued = mutableSetOf(hero, skin)
        val hashes = mutableMapOf<String, String?>()
        fun digest(path: String): String? {
            if (path !in hashes) hashes[path] = inventory.digest(path)
            return hashes[path]
        }
        fun addLink(from: SkinDependencyKey, to: SkinDependencyKey, origin: SkinDependencyOrigin) {
            edges.add(SkinDependencyEdge(from, to))
            require(edges.size <= MAX_EDGES) { "Dependency graph exceeds the edge limit" }
            origins.getOrPut(to) { linkedSetOf() }.add(origin)
            if (queued.add(to)) {
                require(queued.size <= MAX_NODES) { "Dependency graph exceeds the node limit" }
                queue.addLast(to)
            }
        }
        references.forEach { addLink(skin, it.key, it.origin) }
        val roots = catalog[skin].orEmpty()
        val matchingRoots = roots.filter { it.version == version }
        val root = matchingRoots.singleOrNull()
        val rootStatus = when {
            roots.isEmpty() -> SkinDependencyStatus.UNVERIFIED
            matchingRoots.isEmpty() -> SkinDependencyStatus.VERSION_MISMATCH
            root == null -> SkinDependencyStatus.AMBIGUOUS
            root.status != SkinDependencyStatus.RESOLVED -> root.status
            digest(root.physicalPath) == null && inventory.baselineComplete && root.physicalPath !in inventory.baselinePaths ->
                SkinDependencyStatus.MISSING
            !root.dependenciesComplete || root.dependencies.none { it.kind != SkinDependencyKind.SKIN && it.kind != SkinDependencyKind.HERO } ||
                digest(root.physicalPath) != root.sha256 -> SkinDependencyStatus.UNVERIFIED
            else -> SkinDependencyStatus.RESOLVED
        }
        val closureAttested = rootStatus == SkinDependencyStatus.RESOLVED
        if (closureAttested) {
            checkNotNull(root)
            val origin = SkinDependencyOrigin(root.physicalPath, root.evidence)
            origins.getValue(skin).add(origin)
            root.dependencies.forEach { addLink(skin, it, origin) }
        }
        nodes[skin] = SkinDependencyNode(
            skin, rootStatus, version, emptyList(), root?.physicalPath, root?.objectId, root?.sha256,
            detail = if (closureAttested) null else "No matching, complete skin closure for the selected baseline",
            supplied = root?.let { inventory.source(it.physicalPath) == SkinDependencySource.PACKAGE } == true,
            fulfilledBy = root?.takeIf { closureAttested }?.let { inventory.source(it.physicalPath) },
        )
        while (queue.isNotEmpty()) {
            val key = queue.removeFirst()
            val candidates = catalog[key].orEmpty()
            val matching = candidates.filter { it.version == version }
            val binding = matching.singleOrNull()
            val actual = binding?.takeIf { it.status == SkinDependencyStatus.RESOLVED }?.let { digest(it.physicalPath) }
            val status = when {
                candidates.isEmpty() -> SkinDependencyStatus.UNVERIFIED
                matching.isEmpty() -> SkinDependencyStatus.VERSION_MISMATCH
                binding == null -> SkinDependencyStatus.AMBIGUOUS
                binding.status != SkinDependencyStatus.RESOLVED -> binding.status
                else -> {
                    when {
                        actual == null && inventory.baselineComplete && binding.physicalPath !in inventory.baselinePaths ->
                            SkinDependencyStatus.MISSING
                        actual != binding.sha256 || !binding.dependenciesComplete -> SkinDependencyStatus.UNVERIFIED
                        else -> SkinDependencyStatus.RESOLVED
                    }
                }
            }
            if (binding != null) {
                val origin = SkinDependencyOrigin(binding.physicalPath, binding.evidence)
                origins.getOrPut(key) { linkedSetOf() }.add(origin)
                binding.dependencies.forEach { addLink(key, it, origin) }
            }
            val paths = candidates.map { "${it.version}:${it.physicalPath}#${it.objectId}" }.distinct().sorted()
            nodes[key] = SkinDependencyNode(
                key, status, version, emptyList(), binding?.physicalPath, binding?.objectId, binding?.sha256, paths,
                when {
                    candidates.isEmpty() -> "No exact typed mapping"
                    matching.isEmpty() -> "Mapped for a different resource revision"
                    binding == null -> "Multiple mappings for this resource revision"
                    binding.status != SkinDependencyStatus.RESOLVED -> "Catalog reports ${binding.status}"
                    status == SkinDependencyStatus.MISSING -> "Required path is absent from the target inventory"
                    actual == null -> "Target path could not be verified"
                    actual != binding.sha256 -> "Selected resource bytes differ from the catalog SHA-256"
                    !binding.dependenciesComplete -> "Direct dependency list not verified"
                    else -> null
                },
                binding?.physicalPath?.let { it in inventory.suppliedFiles || it in inventory.generatedHashes } == true,
                binding?.takeIf { status == SkinDependencyStatus.RESOLVED }?.let { inventory.source(it.physicalPath) },
            )
        }
        return SkinDependencyGraph(
            heroId, skinId, version,
            nodes.values.sortedWith(compareBy(keyOrder) { it.key }).map { node ->
                node.copy(origins = origins.getValue(node.key).sortedWith(compareBy({ it.sourcePath }, { it.evidence })))
            },
            edges.sortedWith(compareBy(keyOrder) { edge: SkinDependencyEdge -> edge.from }.thenBy(keyOrder) { it.to }),
            issues.distinct().sorted(), closureAttested,
        )
    }
}
