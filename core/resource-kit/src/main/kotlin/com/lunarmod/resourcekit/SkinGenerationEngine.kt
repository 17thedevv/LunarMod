package com.lunarmod.resourcekit

import com.google.gson.GsonBuilder
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

enum class SkinPackageKind { REFERENCE_ONLY, RESOURCE_OVERLAY, FULL_RESOURCE_PACKAGE, INCOMPLETE_PACKAGE }
enum class SkinPackageFileChange { ADDED, CHANGED, UNCHANGED, BASELINE_UNVERIFIED }

data class SkinGenerationManifest(val kind: SkinPackageKind, val dependenciesComplete: Boolean, val resourceRevision: String? = null)
data class SkinPackageFile(val path: String, val change: SkinPackageFileChange, val sha256: String, val crc32: Long)

data class SkinGenerationEvidence(
    val schemaVersion: Int = 1,
    val layoutVersion: String,
    val resourceVersion: String,
    val kind: SkinPackageKind,
    val dependenciesComplete: Boolean,
    val archiveSha256: String,
    val graphs: List<SkinDependencyGraph>,
    val files: List<SkinPackageFile>,
    val semanticDiff: List<TransformDiffEntry>,
    val issues: List<String>,
) {
    fun encode(): String = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(this) + "\n"
}

data class GeneratedSkinPackage(
    val archive: BuiltModPackage,
    val inspection: ModPackageInspectionReport,
    val evidence: SkinGenerationEvidence,
)

object SkinGenerationEngine {
    fun transform(
        versionRoot: Path,
        layoutVersion: String,
        tasks: List<SkinTransformTask>,
        dictionary: ByteArray?,
    ): SkinBuildPlan {
        val sorted = tasks.sortedWith(compareBy({ it.heroId }, { it.sourceSkinId }, { it.targetSkinId }))
        return SkinModTransformer.transformVersionedResourceTree(versionRoot, layoutVersion, sorted, dictionary)
    }

    /** Translates typed observations to exact graph keys. A name seen in metadata is only an observation. */
    fun resolve(
        skinId: Int,
        resourceVersion: String,
        report: OverlayDependencyReport,
        bindings: List<SkinDependencyBinding> = emptyList(),
        inventory: SkinResourceInventory = SkinResourceInventory(),
        issues: List<String> = emptyList(),
    ): SkinDependencyGraph {
        val references = (report.introducedReferences + report.retargetedReferences + report.stockAudioReferences)
            .distinct().map { reference ->
                val kind = when (reference.kind) {
                    OverlayReferenceKind.CHARACTER_PREFAB -> SkinDependencyKind.PREFAB
                    OverlayReferenceKind.EFFECT_PREFAB -> SkinDependencyKind.SKILL_EFFECT
                    OverlayReferenceKind.AUDIO_EVENT -> SkinDependencyKind.SOUND_EVENT
                    OverlayReferenceKind.AUDIO_BANK -> SkinDependencyKind.SOUND_BANK
                    OverlayReferenceKind.OTHER -> SkinDependencyKind.RESOURCE_REFERENCE
                }
                SkinDependencySeed(SkinDependencyKey(kind, reference.key), SkinDependencyOrigin(reference.sourcePath, "Parsed resource metadata"))
            }
        return SkinDependencyResolver.resolve(
            skinId / 100, skinId, resourceVersion, references, bindings, inventory, issues + report.issues,
        )
    }

    fun build(
        output: Path,
        title: String,
        plan: SkinBuildPlan,
        resourceVersion: String,
        dictionary: ByteArray?,
        extraDirectory: String?,
        inventory: SkinResourceInventory,
        bindings: List<SkinDependencyBinding> = emptyList(),
        format: ModPackExportFormat = ModPackExportFormat.VERSIONED_WITH_MANIFEST,
        readBaseline: (String) -> ByteArray?,
    ): GeneratedSkinPackage {
        require(resourceVersion == plan.resourceVersion || resourceVersion.substringBeforeLast('.') == plan.resourceVersion) {
            "Resource revision does not match the package layout"
        }
        require(plan.tasks.isNotEmpty() && plan.outputFiles.isNotEmpty()) { "No transformed files to package" }
        val allPaths = plan.outputFiles.keys + inventory.suppliedFiles.keys
        val folded = allPaths.map(String::lowercase).toSet()
        require(folded.size == plan.outputFiles.size + inventory.suppliedFiles.size &&
            folded.none { name -> name.indices.any { name[it] == '/' && name.substring(0, it) in folded } }) {
            "Conflicting package destinations"
        }
        fun matchesScope(path: String): Boolean = path.startsWith("Resources/${plan.resourceVersion}/") ||
            extraDirectory != null && path.startsWith("Extra/$extraDirectory/")
        for (path in allPaths) {
            require(ModPackagePaths.isSafeRelativePath(path) &&
                ModPackagePaths.classifyPath(path) !in setOf(ModResourceCategory.OTHER, ModResourceCategory.MANIFEST) &&
                matchesScope(path)) { "Unsupported package path: $path" }
        }
        require(inventory.suppliedFiles.values.all { Files.isRegularFile(it, NOFOLLOW_LINKS) }) { "A supplied file is missing or is a symlink" }
        require(!Files.exists(output) || inventory.suppliedFiles.values.none { Files.isSameFile(output, it) }) {
            "Package output would overwrite a supplied file"
        }
        val scopedBindings = bindings.filter { matchesScope(it.physicalPath) }
        val graphInventory = inventory.copy(generatedHashes = plan.outputFiles.mapValues { VerifiedModPayload.sha256(it.value) })

        val graphs = plan.tasks.sortedBy { it.targetSkinId }.map { task ->
            val paths = plan.outputFiles.keys.filter { path -> ModPackagePaths.detectHeroId(path)?.let { it == task.heroId } ?: true }
            val report = OverlayDependencyInspector.inspectFiles(
                paths, plan.resourceVersion, dictionary, setOf(task.targetSkinId), setOf(task.sourceSkinId), readBaseline,
                plan.outputFiles::getValue,
            )
            val issues = plan.warnings + bindings.filter { it.version == resourceVersion && !matchesScope(it.physicalPath) }
                .map { "Dependency mapping outside the package scope: ${it.physicalPath}" }
            resolve(task.targetSkinId, resourceVersion, report, scopedBindings, graphInventory, issues)
        }
        val complete = graphs.all(SkinDependencyGraph::complete)
        val physical = inventory.suppliedFiles.keys
        val mapped = graphs.flatMap { it.nodes }.filter { it.status == SkinDependencyStatus.RESOLVED && it.physicalPath != null }
        val used = mapped.mapNotNull { it.physicalPath }.toSet()
        val unmapped = physical - used
        val kind = when {
            physical.isEmpty() -> SkinPackageKind.REFERENCE_ONLY
            !complete || unmapped.isNotEmpty() -> SkinPackageKind.INCOMPLETE_PACKAGE
            used.isNotEmpty() && allPaths.containsAll(used) -> SkinPackageKind.FULL_RESOURCE_PACKAGE
            else -> SkinPackageKind.RESOURCE_OVERLAY
        }
        val completePackage = complete && unmapped.isEmpty()
        val effectiveFormat = if (completePackage) format else ModPackExportFormat.VERSIONED_WITH_MANIFEST
        val mappingHashes = mapped.filter { it.supplied }.associate { checkNotNull(it.physicalPath) to checkNotNull(it.sha256) }
        val packageZip = ModPackageBuilder.buildVersionedPack(
            output, title, plan.resourceVersion, plan.outputFiles,
            skinMappings = plan.tasks.sortedBy { it.sourceSkinId }.map { VersionedSkinMapping(it.heroId, it.sourceSkinId, it.targetSkinId) },
            extraDirectory = extraDirectory,
            exportFormat = effectiveFormat,
            stagedPayloads = inventory.suppliedFiles,
            generation = SkinGenerationManifest(kind, completePackage, resourceVersion.takeIf { it != plan.resourceVersion }),
            expectedPayloadHashes = mappingHashes,
        )
        val inspection = ModPackageInspector.inspectZip(output, plan.resourceVersion)
        require(inspection.isSafeToExtract) { "Generated ZIP failed inspection" }
        val files = java.util.zip.ZipFile(output.toFile()).use { zip ->
            packageZip.manifest.entries.map { entry ->
                val original = inventory.baselineHash(entry.path)
                val change = when {
                    original == entry.sha256 -> SkinPackageFileChange.UNCHANGED
                    original != null -> SkinPackageFileChange.CHANGED
                    inventory.baselineComplete && entry.path !in inventory.baselinePaths -> SkinPackageFileChange.ADDED
                    else -> SkinPackageFileChange.BASELINE_UNVERIFIED
                }
                SkinPackageFile(entry.path, change, entry.sha256, zip.getEntry(entry.path).crc)
            }
        }
        val issues = (plan.warnings + graphs.flatMap { it.issues } +
            unmapped.sorted().map { "No verified dependency mapping: $it" }).distinct().sorted()
        val evidence = SkinGenerationEvidence(
            layoutVersion = plan.resourceVersion, resourceVersion = resourceVersion, kind = kind,
            dependenciesComplete = completePackage, archiveSha256 = packageZip.archiveSha256,
            graphs = graphs, files = files,
            semanticDiff = plan.diffs.sortedWith(compareBy({ it.resourcePath }, { it.fieldPath }, { it.before }, { it.after })),
            issues = issues,
        )
        return GeneratedSkinPackage(packageZip, inspection, evidence)
    }
}
