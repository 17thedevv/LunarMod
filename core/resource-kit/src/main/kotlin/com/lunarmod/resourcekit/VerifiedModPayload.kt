package com.lunarmod.resourcekit

import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipFile

internal val RESOURCE_VERSION = Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:\\.[0-9]+)?")

data class VerifiedModFile(val relativePath: String, val bytes: Long, val crc32: Long, val sha256: String)

/** Validated payloads for packaging and application to a caller-owned directory. */
object VerifiedModPayload {
    const val MAX_BYTES = 256L * 1024 * 1024

    fun copyBounded(input: InputStream, output: OutputStream, limit: Long = MAX_BYTES): Long {
        val buffer = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return total
            total += n
            require(total <= limit) { "Resource data exceeds the size limit" }
            output.write(buffer, 0, n)
        }
    }

    fun unpack(archive: Path, destination: Path, version: String, extra: String = "2019.V2", overlay: Boolean = false): List<VerifiedModFile> {
        require(Files.isDirectory(destination) && Files.list(destination).use { !it.findAny().isPresent }) {
            "Expected an empty staging directory"
        }
        val report = ModPackageInspector.inspectZip(archive, version, extra)
        require(report.isSafeToExtract && report.totalUncompressedBytes in 1..MAX_BYTES) {
            "ZIP is unsafe or exceeds the unpack limit"
        }
        val manifest = report.manifest
        val specs = manifest?.entries.orEmpty().associateBy { it.path }
        val entries = report.entries.filter { it.category != ModResourceCategory.MANIFEST }
        if (report.entries.any { it.archivePath.equals("manifest.json", ignoreCase = true) }) {
            require(manifest != null && manifest.schemaVersion == 1 && manifest.resourceVersion == version) {
                "Invalid or incompatible package manifest"
            }
        }
        if (manifest != null) {
            require(specs.size == manifest.entries.size && specs.keys == entries.map { it.archivePath }.toSet()) {
                "ZIP entries differ from the manifest"
            }
        }
        require(entries.isNotEmpty()) { "ZIP has no payload" }
        val seen = HashSet<String>()
        val paths = entries.associateWith { entry ->
            val path = resourcePath(entry.archivePath, version, extra, overlay)
            require(seen.add(path.lowercase(Locale.ROOT))) { "Duplicate payload path: $path" }
            path
        }
        return ZipFile(archive.toFile()).use { zip ->
            paths.map { (entry, relative) ->
                val member = zip.getEntry(entry.archivePath) ?: error("Missing ${entry.archivePath}")
                val output = destination.resolve(relative)
                Files.createDirectories(output.parent)
                val crc = CRC32()
                val digest = MessageDigest.getInstance("SHA-256")
                val count = zip.getInputStream(member).use { input ->
                    Files.newOutputStream(output).use { out ->
                        val buffer = ByteArray(32 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            require(total <= member.size) { "Invalid size for $relative" }
                            crc.update(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            out.write(buffer, 0, n)
                        }
                        total
                    }
                }
                require(count == member.size && count == entry.uncompressedBytes && crc.value == member.crc) {
                    "CRC32 or size mismatch for $relative"
                }
                val sha = digest.digest().toHex()
                specs[entry.archivePath]?.let { spec ->
                    require(count == spec.sizeBytes && sha.equals(spec.sha256, ignoreCase = true)) {
                        "SHA-256 or size mismatch for $relative"
                    }
                }
                VerifiedModFile(relative, count, crc.value, sha)
            }
        }
    }

    fun resourcePath(input: String, version: String, extra: String, overlay: Boolean): String {
        require(RESOURCE_VERSION.matches(version) && ModPackagePaths.isSafeRelativePath(extra) && '/' !in extra)
        require(ModPackagePaths.isSafeRelativePath(input)) { "Unsafe resource path: $input" }
        val path = if (overlay) ModPackagePaths.projectDestination(input, version, extra) else input
        require(path.startsWith("Resources/$version/") || path.startsWith("Extra/$extra/")) {
            "Wrong resource version or destination: $input"
        }
        val category = ModPackagePaths.classifyPath(path)
        val overlayTypes = setOf(ModResourceCategory.ASSET_BUNDLE, ModResourceCategory.SOUND, ModResourceCategory.SOUND_DLC)
        require(category != ModResourceCategory.OTHER && category != ModResourceCategory.MANIFEST && (!overlay || category in overlayTypes)) {
            "Unsupported resource type: $input"
        }
        return path
    }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    fun sha256(file: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file).use { input ->
            input.copyTo(object : OutputStream() {
                override fun write(b: Int) = digest.update(b.toByte())
                override fun write(b: ByteArray, off: Int, len: Int) = digest.update(b, off, len)
            })
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}

data class OverlayCoverage(val present: List<String>, val missing: List<String>, val unmatchedReferences: List<String>)

/** Coverage describes physical files. A logical Unity path is resolved only by an exact, normalized match. */
fun SkinResourceProfile.compareOverlay(paths: Collection<String>): OverlayCoverage {
    fun normalized(path: String) = ModPackagePaths.stripVersionRootPrefix(path).lowercase(Locale.ROOT)
    val provided = paths.associateBy(::normalized)
    val expected = backingFiles.filter { it.category == "ASSET_BUNDLE" || it.category == "SOUND" || it.category == "SOUND_DLC" }
        .map { it.relativePath }.distinct().sorted()
    fun logicalMatch(reference: String): Boolean {
        val key = normalized(reference)
        return key in provided || "assetbundle/$key" in provided || "assetbundle/$key.assetbundle" in provided
    }
    return OverlayCoverage(
        present = expected.filter { normalized(it) in provided },
        missing = expected.filterNot { normalized(it) in provided },
        unmatchedReferences = (assetRefSkinPaths + actorInfoLodPaths).distinct().filterNot(::logicalMatch).sorted(),
    )
}
