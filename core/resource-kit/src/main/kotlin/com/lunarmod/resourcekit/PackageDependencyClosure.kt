package com.lunarmod.resourcekit

data class SkinClosureFile(val path: String, val sha256: String, val source: SkinDependencySource)

data class SkinPackageClosure(
    val kind: SkinPackageKind,
    val complete: Boolean,
    val reason: String,
    val files: List<SkinClosureFile>,
    val unresolved: List<SkinDependencyNode>,
    val unmappedPayloads: List<String>,
)

object PackageDependencyClosure {
    private val sha256 = Regex("[0-9a-f]{64}")

    internal fun classify(graphs: List<SkinDependencyGraph>, supplementalPaths: Set<String>): SkinPackageClosure {
        val resolved = graphs.flatMap { it.nodes }.mapNotNull { node ->
            node.fulfilledBy?.let { SkinClosureFile(checkNotNull(node.physicalPath), checkNotNull(node.sha256), it) }
        }.distinct().sortedBy(SkinClosureFile::path)
        val unmapped = (supplementalPaths - resolved.map { it.path }.toSet()).sorted()
        val unresolved = graphs.flatMap { graph -> graph.nodes.filter { it.status != SkinDependencyStatus.RESOLVED } }
        val complete = graphs.isNotEmpty() && graphs.all(SkinDependencyGraph::complete) && unmapped.isEmpty()
        val allInPackage = resolved.isNotEmpty() && resolved.all { it.source == SkinDependencySource.PACKAGE }
        val definiteFailure = unresolved.any { it.status == SkinDependencyStatus.MISSING || it.status == SkinDependencyStatus.VERSION_MISMATCH }
        val kind = when {
            definiteFailure || !complete && supplementalPaths.isNotEmpty() -> SkinPackageKind.INCOMPLETE_PACKAGE
            supplementalPaths.isEmpty() -> SkinPackageKind.REFERENCE_ONLY
            allInPackage -> SkinPackageKind.FULL_RESOURCE_PACKAGE
            else -> SkinPackageKind.RESOURCE_OVERLAY
        }
        val reason = when (kind) {
            SkinPackageKind.REFERENCE_ONLY -> if (complete) "Cấu hình tham chiếu đến tài nguyên đã xác minh." else "Gói tham chiếu đang thiếu bằng chứng phụ thuộc."
            SkinPackageKind.RESOURCE_OVERLAY -> "Gói bổ sung tài nguyên và dùng một phần tài nguyên đã xác minh ở đích."
            SkinPackageKind.FULL_RESOURCE_PACKAGE -> "ZIP chứa mọi tệp thuộc closure đã xác minh."
            SkinPackageKind.INCOMPLETE_PACKAGE -> "Có phụ thuộc thiếu, sai phiên bản hoặc chưa xác minh được."
        }
        return SkinPackageClosure(kind, complete, reason, resolved, unresolved, unmapped)
    }

    /** Verifies the closure contract against the ZIP manifest before any target reads. */
    fun validateManifest(manifest: VersionedModManifest) {
        val generation = manifest.generation ?: return
        val closure = generation.closure
        require(generation.kind in SkinPackageKind.entries) { "Phân loại gói không hợp lệ." }
        require(closure == null || closure.size in 1..SkinDependencyResolver.MAX_NODES && generation.dependenciesComplete) {
            "Danh sách phụ thuộc trong manifest không hợp lệ."
        }
        if (closure == null) return
        require(generation.kind != SkinPackageKind.INCOMPLETE_PACKAGE) { "Phân loại không khớp với closure." }
        val packageEntries = manifest.entries.associateBy { it.path.lowercase() }
        val seen = hashSetOf<String>()
        for (file in closure) {
            val path = file.path
            require(seen.add(path.lowercase()) && ModPackagePaths.isSafeRelativePath(path) && sha256.matches(file.sha256) &&
                (path.startsWith("Resources/${manifest.resourceVersion}/") ||
                    manifest.extraDirectory?.let { path.startsWith("Extra/$it/") } == true) &&
                ModPackagePaths.classifyPath(path) !in setOf(ModResourceCategory.MANIFEST, ModResourceCategory.OTHER)
            ) { "Đường dẫn hoặc SHA-256 phụ thuộc không hợp lệ: $path" }
            val entry = packageEntries[path.lowercase()]
            when (file.source) {
                SkinDependencySource.PACKAGE -> require(entry?.path == path && entry.sha256 == file.sha256) {
                    "Phụ thuộc trong ZIP không khớp manifest: $path"
                }
                SkinDependencySource.TARGET_BASELINE -> require(entry == null) {
                    "ZIP ghi đè phụ thuộc thuộc bản nền: $path"
                }
            }
        }
        require(generation.kind != SkinPackageKind.FULL_RESOURCE_PACKAGE || closure.none { it.source == SkinDependencySource.TARGET_BASELINE }) {
            "Gói đầy đủ đang phụ thuộc vào tệp ngoài ZIP."
        }
    }
}
