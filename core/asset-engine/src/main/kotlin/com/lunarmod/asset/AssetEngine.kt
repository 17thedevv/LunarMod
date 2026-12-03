package com.lunarmod.asset

import com.google.gson.Gson
import com.google.gson.JsonParser
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.ZipFile

enum class OperationState {
    IDLE, VALIDATING, STAGING, BACKING_UP, APPLYING, VERIFYING, COMPLETED,
    FAILED, ROLLING_BACK, ROLLED_BACK, RECOVERY_REQUIRED
}

enum class EngineError {
    INVALID_MANIFEST, UNSUPPORTED_SCHEMA, INCOMPATIBLE_TARGET, INTEGRITY_FAILURE,
    MISSING_RESOURCE, UNSAFE_ARCHIVE, SIZE_LIMIT_EXCEEDED, UNSUPPORTED_RESOURCE_TYPE,
    DEPENDENCY_FAILURE, PERMISSION_DENIED, PERMISSION_REVOKED, INSUFFICIENT_STORAGE,
    OPERATION_CONFLICT, REPLACEMENT_FAILED, VERIFICATION_FAILED, ROLLBACK_FAILED,
    RECOVERY_REQUIRED, IO_FAILURE
}

enum class FailurePoint { NONE, INSUFFICIENT_STORAGE, DENY_PERMISSION, REVOKE_AFTER_BACKUP,
    REPLACE_AFTER_FIRST, INTERRUPT_AFTER_FIRST_REPLACE, FAIL_ROLLBACK, FAIL_ROLLBACK_AFTER_FIRST }

data class EngineResult(
    val state: OperationState,
    val error: EngineError? = null,
    val detail: String? = null,
    val operationId: String? = null,
    val elapsedMillis: Long = 0,
)

data class TargetContext(val targetId: String, val targetVersion: String, val androidApi: Int)

data class AssetManifest(
    val packageId: String? = null,
    val schemaVersion: Int? = null,
    val packageVersion: String? = null,
    val targetId: String? = null,
    val compatibleTargetVersions: List<String>? = null,
    val minimumAndroidApi: Int? = null,
    val resources: List<AssetResource>? = null,
    val provenance: Provenance? = null,
    val license: AssetLicense? = null,
)

data class AssetResource(
    val id: String? = null,
    val path: String? = null,
    val type: String? = null,
    val sizeBytes: Long? = null,
    val sha256: String? = null,
    val dependencies: List<String>? = null,
)

data class Provenance(
    val creator: String? = null,
    val owner: String? = null,
    val sourceUri: String? = null,
    val authorizationRef: String? = null,
)

data class AssetLicense(val spdxId: String? = null, val termsUri: String? = null)

data class RecoveryJournal(
    val operationId: String = "",
    val targetRoot: String = "",
    val backupRoot: String = "",
    val touchedPaths: List<String> = emptyList(),
    val originallyPresent: Set<String> = emptySet(),
    val backupHashes: Map<String, String> = emptyMap(),
    val phase: String = "",
)

class AssetEngine(
    private val maxArchiveBytes: Long = 256L * 1024 * 1024,
    private val maxExpandedBytes: Long = 256L * 1024 * 1024,
    private val maxResourceBytes: Long = 64L * 1024 * 1024,
    private val maxEntries: Int = 1_000,
    private val afterLock: (Path) -> Unit = {},
    private val stateListener: (OperationState) -> Unit = {},
) {
    private val gson = Gson()
    private val gsonPretty = Gson()

    fun applyPackage(
        packageFile: Path,
        targetRoot: Path,
        context: TargetContext,
        failurePoint: FailurePoint = FailurePoint.NONE,
        operationId: UUID = UUID.randomUUID(),
    ): EngineResult {
        val started = System.nanoTime()
        val target = targetRoot.toAbsolutePath().normalize()
        val lock = locks.computeIfAbsent(target) { ReentrantLock() }
        if (!lock.tryLock()) return result(OperationState.FAILED, EngineError.OPERATION_CONFLICT, "Target is busy", started)
        try {
            afterLock(target)
            transition(OperationState.VALIDATING)
            return applyLocked(packageFile, target, context, failurePoint, started, operationId.toString())
        } finally {
            lock.unlock()
        }
    }

    private fun applyLocked(file: Path, target: Path, context: TargetContext, fault: FailurePoint, started: Long, id: String): EngineResult {
        val control = target.resolve(".lunarmod")
        val journalFile = control.resolve("operation.json")
        if (Files.exists(journalFile)) return result(OperationState.RECOVERY_REQUIRED, EngineError.RECOVERY_REQUIRED, "Existing recovery journal must be resolved", started)
        if (fault == FailurePoint.DENY_PERMISSION) return result(OperationState.FAILED, EngineError.PERMISSION_DENIED, "Sandbox write permission denied", started)
        if (fault == FailurePoint.INSUFFICIENT_STORAGE) return result(OperationState.FAILED, EngineError.INSUFFICIENT_STORAGE, "Insufficient storage for stage, backup and safety margin", started)
        if (!Files.isRegularFile(file)) return result(OperationState.FAILED, EngineError.MISSING_RESOURCE, "Package file is missing", started)
        if (Files.size(file) > maxArchiveBytes) return result(OperationState.FAILED, EngineError.SIZE_LIMIT_EXCEEDED, "Archive exceeds limit", started)

        val validated = try { validatePackage(file, context) }
        catch (e: EngineException) { return result(OperationState.FAILED, e.code, e.message ?: "Validation failed", started) }
        catch (e: Exception) { return result(OperationState.FAILED, EngineError.INVALID_MANIFEST, e.message ?: "Malformed package", started) }

        val staging = control.resolve("staging").resolve(id)
        val backup = control.resolve("backups").resolve(id)
        val resourceRoot = target
        if (!resourceRoot.startsWith(target)) return result(OperationState.FAILED, EngineError.UNSAFE_ARCHIVE, "Invalid target root", started)
        val destinations = validated.resources.associate { it.path!! to resourceRoot.resolve(it.path!!).normalize() }
        if (destinations.values.any { !it.startsWith(resourceRoot) }) return result(OperationState.FAILED, EngineError.UNSAFE_ARCHIVE, "Unsafe destination", started)
        val originallyPresent = destinations.filterValues { Files.exists(it) }.keys.toSet()
        val payloadBytes = validated.resources.sumOf { it.sizeBytes!! }
        val previousBytes = originallyPresent.sumOf { relative -> runCatching { Files.size(destinations.getValue(relative)) }.getOrDefault(0L) }
        val spaceProbe = if (Files.exists(target)) target else target.parent
        val usable = runCatching { Files.getFileStore(spaceProbe).usableSpace }.getOrDefault(Long.MAX_VALUE)
        val requiredSpace = payloadBytes * 2 + previousBytes + 10L * 1024 * 1024
        if (usable < requiredSpace) return result(OperationState.FAILED, EngineError.INSUFFICIENT_STORAGE, "Insufficient storage: need approximately $requiredSpace bytes", started)
        val journal = RecoveryJournal(id, target.toString(), backup.toString(), destinations.keys.toList(), originallyPresent, phase = "STAGING")

        try {
            transition(OperationState.STAGING)
            Files.createDirectories(staging)
            extractValidated(file, validated, staging)
            transition(OperationState.BACKING_UP)
            Files.createDirectories(backup)
            originallyPresent.forEach { relative ->
                val current = destinations.getValue(relative)
                Files.createDirectories(backup.resolve(relative).parent)
                Files.copy(current, backup.resolve(relative), REPLACE_EXISTING)
            }
            if (fault == FailurePoint.REVOKE_AFTER_BACKUP) throw EngineException(EngineError.PERMISSION_REVOKED, "Permission revoked after backup")
            val backupHashes = originallyPresent.associateWith { sha256(backup.resolve(it)) }
            writeJournal(journalFile, journal.copy(phase = "APPLYING", backupHashes = backupHashes))
            val recoverableJournal = journal.copy(phase = "APPLYING", backupHashes = backupHashes)
            transition(OperationState.APPLYING)
            validated.resources.forEachIndexed { index, resource ->
                val relative = resource.path!!
                val destination = destinations.getValue(relative)
                Files.createDirectories(destination.parent)
                if ((fault == FailurePoint.REPLACE_AFTER_FIRST || fault == FailurePoint.FAIL_ROLLBACK || fault == FailurePoint.FAIL_ROLLBACK_AFTER_FIRST) && index == 1) throw EngineException(EngineError.REPLACEMENT_FAILED, "Injected replacement failure")
                moveReplace(staging.resolve(relative), destination)
                if (fault == FailurePoint.INTERRUPT_AFTER_FIRST_REPLACE && index == 0) {
                    writeJournal(journalFile, recoverableJournal)
                    return result(OperationState.RECOVERY_REQUIRED, EngineError.RECOVERY_REQUIRED, "Interrupted after first replacement; journal and backup retained", started, id)
                }
            }
            writeJournal(journalFile, recoverableJournal.copy(phase = "VERIFYING"))
            transition(OperationState.VERIFYING)
            for (resource in validated.resources) {
                val destination = destinations.getValue(resource.path!!)
                if (!matchesResource(destination, resource)) {
                    throw EngineException(EngineError.VERIFICATION_FAILED, "Post-operation verification failed for ${resource.id}")
                }
            }
            writeJournal(backup.resolve("restore.json"), recoverableJournal.copy(phase = "COMPLETED"))
            Files.deleteIfExists(journalFile)
            transition(OperationState.COMPLETED)
            return result(OperationState.COMPLETED, null, "Verified; backup retained at $backup", started, id)
        } catch (e: EngineException) {
            val failure = e
            if (!Files.exists(journalFile)) {
                transition(OperationState.FAILED)
                deleteTree(staging)
                deleteTree(backup)
                return result(OperationState.FAILED, failure.code, failure.message, started, id)
            }
            val activeJournal = runCatching { if (Files.exists(journalFile)) gson.fromJson(readUtf8(journalFile), RecoveryJournal::class.java) else journal }.getOrDefault(journal)
            return rollback(target, journalFile, activeJournal, destinations, staging, failure, fault, started, id)
        } catch (e: Exception) {
            if (!Files.exists(journalFile)) {
                transition(OperationState.FAILED)
                deleteTree(staging)
                deleteTree(backup)
                return result(OperationState.FAILED, EngineError.IO_FAILURE, e.message ?: "I/O failure", started, id)
            }
            val activeJournal = runCatching { if (Files.exists(journalFile)) gson.fromJson(readUtf8(journalFile), RecoveryJournal::class.java) else journal }.getOrDefault(journal)
            return rollback(target, journalFile, activeJournal, destinations, staging, EngineException(EngineError.IO_FAILURE, e.message ?: "I/O failure"), fault, started, id)
        }
    }

    fun restore(targetRoot: Path, operationId: String): EngineResult {
        val started = System.nanoTime()
        val target = targetRoot.toAbsolutePath().normalize()
        val lock = locks.computeIfAbsent(target) { ReentrantLock() }
        if (!lock.tryLock()) return result(OperationState.FAILED, EngineError.OPERATION_CONFLICT, "Target is busy", started)
        try {
            val control = target.resolve(".lunarmod")
            val journalFile = control.resolve("operation.json")
            if (Files.exists(journalFile)) return result(OperationState.RECOVERY_REQUIRED, EngineError.RECOVERY_REQUIRED, "Resolve interrupted operation before restore", started, operationId)
            val backupRoot = control.resolve("backups").resolve(operationId).normalize()
            if (!backupRoot.startsWith(control.resolve("backups")) || !Files.isRegularFile(backupRoot.resolve("restore.json"))) {
                return result(OperationState.FAILED, EngineError.MISSING_RESOURCE, "Restore backup not found", started, operationId)
            }
            val journal = gson.fromJson(readUtf8(backupRoot.resolve("restore.json")), RecoveryJournal::class.java)
            if (journal.operationId != operationId || Paths.get(journal.targetRoot).toAbsolutePath().normalize() != target) {
                return result(OperationState.FAILED, EngineError.RECOVERY_REQUIRED, "Restore metadata mismatch", started, operationId)
            }
            writeJournal(journalFile, journal.copy(phase = "RESTORING"))
            val destinations = journal.touchedPaths.associateWith { safeResourceDestination(target, it) }
            return rollback(target, journalFile, journal, destinations, control.resolve("staging").resolve(operationId), EngineException(EngineError.RECOVERY_REQUIRED, "User requested restore"), FailurePoint.NONE, started, operationId)
        } catch (e: Exception) {
            return result(OperationState.RECOVERY_REQUIRED, EngineError.RECOVERY_REQUIRED, e.message ?: "Restore failed", started, operationId)
        } finally { lock.unlock() }
    }

    fun recover(targetRoot: Path, failRollback: Boolean = false): EngineResult {
        val started = System.nanoTime()
        val target = targetRoot.toAbsolutePath().normalize()
        val lock = locks.computeIfAbsent(target) { ReentrantLock() }
        if (!lock.tryLock()) return result(OperationState.FAILED, EngineError.OPERATION_CONFLICT, "Target is busy", started)
        try {
            val journalFile = target.resolve(".lunarmod/operation.json")
            if (!Files.exists(journalFile)) return result(OperationState.IDLE, null, "No recovery is needed", started)
            val journal = gson.fromJson(readUtf8(journalFile), RecoveryJournal::class.java)
            if (Paths.get(journal.targetRoot).toAbsolutePath().normalize() != target) return result(OperationState.RECOVERY_REQUIRED, EngineError.RECOVERY_REQUIRED, "Journal target mismatch", started, journal.operationId)
            val backup = Paths.get(journal.backupRoot).toAbsolutePath().normalize()
            val expectedBackupRoot = target.resolve(".lunarmod/backups").normalize()
            if (!backup.startsWith(expectedBackupRoot)) return result(OperationState.RECOVERY_REQUIRED, EngineError.RECOVERY_REQUIRED, "Journal backup path is unsafe", started, journal.operationId)
            val destinations = journal.touchedPaths.associateWith { relative -> safeResourceDestination(target, relative) }
            val failure = rollback(target, journalFile, journal, destinations, target.resolve(".lunarmod/staging/${journal.operationId}"), EngineException(EngineError.RECOVERY_REQUIRED, "Restart recovery"), if (failRollback) FailurePoint.FAIL_ROLLBACK else FailurePoint.NONE, started, journal.operationId)
            return failure
        } catch (e: Exception) {
            return result(OperationState.RECOVERY_REQUIRED, EngineError.RECOVERY_REQUIRED, e.message ?: "Recovery failed", started)
        } finally { lock.unlock() }
    }

    private fun rollback(
        target: Path, journalFile: Path, journal: RecoveryJournal, destinations: Map<String, Path>, staging: Path,
        cause: EngineException, failurePoint: FailurePoint, started: Long, id: String,
    ): EngineResult {
        transition(OperationState.ROLLING_BACK)
        return try {
            val backup = Paths.get(journal.backupRoot).toAbsolutePath().normalize()
            val expectedBackupRoot = target.resolve(".lunarmod/backups").normalize()
            if (!backup.startsWith(expectedBackupRoot)) throw IllegalStateException("Unsafe backup path")
            var restoredCount = 0
            journal.touchedPaths.forEach { relative ->
                val destination = destinations[relative] ?: safeResourceDestination(target, relative)
                if (failurePoint == FailurePoint.FAIL_ROLLBACK) throw IllegalStateException("Injected rollback failure")
                if (relative in journal.originallyPresent) {
                    val saved = backup.resolve(relative).normalize()
                    if (!saved.startsWith(backup) || !Files.isRegularFile(saved)) throw IllegalStateException("Recovery backup missing: $relative")
                    val expectedHash = journal.backupHashes[relative] ?: throw IllegalStateException("Recovery checksum missing: $relative")
                    Files.createDirectories(destination.parent)
                    val restoreTemp = destination.resolveSibling(".${destination.fileName}.${UUID.randomUUID()}.restore")
                    try {
                        Files.copy(saved, restoreTemp, REPLACE_EXISTING)
                        if (sha256(restoreTemp) != expectedHash) throw IllegalStateException("Backup failed checksum: $relative")
                        moveReplace(restoreTemp, destination)
                    } finally { Files.deleteIfExists(restoreTemp) }
                    if (sha256(destination) != expectedHash) throw IllegalStateException("Restored data failed checksum: $relative")
                } else Files.deleteIfExists(destination)
                restoredCount++
                if (failurePoint == FailurePoint.FAIL_ROLLBACK_AFTER_FIRST && restoredCount == 1) throw IllegalStateException("Injected partial rollback failure")
            }
            writeJournal(backup.resolve("recovery.json"), journal.copy(phase = "RESTORED"))
            Files.deleteIfExists(journalFile)
            deleteTree(staging)
            transition(OperationState.ROLLED_BACK)
            result(OperationState.ROLLED_BACK, cause.code, "${cause.message}; original target restored", started, id)
        } catch (rollbackError: Exception) {
            try { writeJournal(journalFile, journal.copy(phase = "RECOVERY_REQUIRED")) } catch (_: Exception) { }
            transition(OperationState.RECOVERY_REQUIRED)
            result(OperationState.RECOVERY_REQUIRED, EngineError.ROLLBACK_FAILED, "${cause.message}; rollback failed: ${rollbackError.message}; recovery data retained", started, id)
        }
    }

    private data class Validated(val manifest: AssetManifest, val resources: List<AssetResource>, val entries: Map<String, String>)

    fun validate(file: Path, context: TargetContext): EngineResult = inspect {
        validatePackage(file, context)
    }

    fun verifyInstalled(file: Path, target: Path, context: TargetContext): EngineResult = inspect {
        val root = target.toAbsolutePath().normalize()
        for (resource in validatePackage(file, context).resources) {
            val destination = safeResourceDestination(root, resource.path!!)
            if (!matchesResource(destination, resource)) {
                throw EngineException(EngineError.VERIFICATION_FAILED, "Installed resource failed verification")
            }
        }
    }

    fun verifyRestored(targetRoot: Path, recoveryMarker: Path): EngineResult = inspect {
        val target = targetRoot.toAbsolutePath().normalize()
        if (!Files.isRegularFile(recoveryMarker)) throw EngineException(EngineError.MISSING_RESOURCE, "Recovery marker is missing")
        val journal = gson.fromJson(readUtf8(recoveryMarker), RecoveryJournal::class.java)
            ?: throw EngineException(EngineError.RECOVERY_REQUIRED, "Recovery marker is malformed")
        if (journal.phase != "RESTORED" || Paths.get(journal.targetRoot).toAbsolutePath().normalize() != target) {
            throw EngineException(EngineError.RECOVERY_REQUIRED, "Recovery marker target or phase mismatch")
        }
        val backup = Paths.get(journal.backupRoot).toAbsolutePath().normalize()
        val expectedBackupRoot = target.resolve(".lunarmod/backups").resolve(journal.operationId).normalize()
        if (journal.operationId.isBlank() || backup != expectedBackupRoot || !backup.startsWith(target.resolve(".lunarmod/backups"))) {
            throw EngineException(EngineError.RECOVERY_REQUIRED, "Recovery marker backup path is unsafe")
        }
        for (relative in journal.touchedPaths) {
            val destination = safeResourceDestination(target, relative)
            if (relative in journal.originallyPresent) {
                val expectedHash = journal.backupHashes[relative]
                    ?: throw EngineException(EngineError.RECOVERY_REQUIRED, "Recovery checksum is missing: $relative")
                val saved = backup.resolve(relative).normalize()
                if (!saved.startsWith(backup) || !Files.isRegularFile(saved) || sha256(saved) != expectedHash) {
                    throw EngineException(EngineError.RECOVERY_REQUIRED, "Recovery backup failed verification: $relative")
                }
                if (!matchesHash(destination, expectedHash)) {
                    throw EngineException(EngineError.VERIFICATION_FAILED, "Restored resource failed verification: $relative")
                }
            } else if (Files.exists(destination)) {
                throw EngineException(EngineError.VERIFICATION_FAILED, "Unexpected resource remains after recovery: $relative")
            }
        }
    }

    private fun matchesResource(path: Path, resource: AssetResource): Boolean =
        Files.isRegularFile(path) && Files.size(path) == resource.sizeBytes && sha256(path) == resource.sha256

    private fun matchesHash(path: Path, hash: String): Boolean = Files.isRegularFile(path) && sha256(path) == hash

    private inline fun inspect(check: () -> Unit): EngineResult {
        val started = System.nanoTime()
        return try {
            check()
            result(OperationState.COMPLETED, null, null, started)
        } catch (e: EngineException) {
            result(OperationState.FAILED, e.code, e.message, started)
        } catch (e: Exception) {
            result(OperationState.FAILED, EngineError.IO_FAILURE, e.message, started)
        }
    }

    private fun validatePackage(file: Path, context: TargetContext): Validated {
        try {
            if (!Files.isRegularFile(file)) throw EngineException(EngineError.MISSING_RESOURCE, "Package file is missing")
            if (Files.size(file) > maxArchiveBytes) throw EngineException(EngineError.SIZE_LIMIT_EXCEEDED, "Archive exceeds limit")
            ZipFile(file.toFile()).use { zip ->
                if (zip.size() > maxEntries) throw EngineException(EngineError.SIZE_LIMIT_EXCEEDED, "Too many archive entries")
                val entries = zip.entries().asSequence().toList()
                val names = HashSet<String>()
                for (entry in entries) {
                    if (entry.isDirectory) continue
                    if (!isSafePackagePath(entry.name)) throw EngineException(EngineError.UNSAFE_ARCHIVE, "Unsafe archive path: ${entry.name}")
                    if (!names.add(entry.name.lowercase())) throw EngineException(EngineError.UNSAFE_ARCHIVE, "Duplicate normalized archive path")
                    if (entry.method != java.util.zip.ZipEntry.STORED && entry.method != java.util.zip.ZipEntry.DEFLATED) throw EngineException(EngineError.UNSAFE_ARCHIVE, "Unsupported compression")
                }
                val manifestEntry = zip.getEntry("manifest.json") ?: throw EngineException(EngineError.INVALID_MANIFEST, "manifest.json missing")
                if (manifestEntry.size > 1024 * 1024) throw EngineException(EngineError.SIZE_LIMIT_EXCEEDED, "Manifest exceeds 1 MiB")
                val json = zip.getInputStream(manifestEntry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                val parsed = JsonParser.parseString(json)
                if (!parsed.isJsonObject) throw EngineException(EngineError.INVALID_MANIFEST, "Manifest must be a JSON object")
                val manifest = gson.fromJson(parsed, AssetManifest::class.java)
                validateManifest(manifest, context)
                val resources = manifest.resources!!
                val declared = resources.map { it.path!! }.toSet()
                val archiveResources = names.filter { it != "manifest.json" }.toSet()
                if (archiveResources != declared) throw EngineException(EngineError.MISSING_RESOURCE, "Archive resources do not exactly match manifest")
                var observedTotal = 0L
                for (resource in resources) {
                    val entry = zip.getEntry(resource.path!!) ?: throw EngineException(EngineError.MISSING_RESOURCE, "Missing resource ${resource.path}")
                    var observed = 0L
                    val digest = MessageDigest.getInstance("SHA-256")
                    zip.getInputStream(entry).use { input ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            observed += count
                            observedTotal += count
                            if (observed > maxResourceBytes || observedTotal > maxExpandedBytes) throw EngineException(EngineError.SIZE_LIMIT_EXCEEDED, "Expanded package exceeds limits")
                            digest.update(buffer, 0, count)
                        }
                    }
                    if (observed != resource.sizeBytes) throw EngineException(EngineError.INTEGRITY_FAILURE, "Size mismatch for ${resource.path}")
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    if (actual != resource.sha256) throw EngineException(EngineError.INTEGRITY_FAILURE, "SHA-256 mismatch for ${resource.path}")
                }
                if (entries.size != resources.size + 1) throw EngineException(EngineError.UNSAFE_ARCHIVE, "Unexpected archive entry")
                return Validated(manifest, resources, resources.associate { it.path!! to it.sha256!! })
            }
        } catch (e: EngineException) { throw e }
        catch (e: Exception) { throw EngineException(EngineError.INVALID_MANIFEST, "Malformed or unreadable package: ${e.message}") }
    }

    private fun validateManifest(m: AssetManifest, context: TargetContext) {
        fun required(value: String?, field: String, max: Int = 256): String {
            if (value.isNullOrBlank() || value != value.trim() || value.length > max) throw EngineException(EngineError.INVALID_MANIFEST, "$field is required")
            return value
        }
        fun id(value: String?, field: String) { if (!ID.matches(required(value, field, 128))) throw EngineException(EngineError.INVALID_MANIFEST, "$field format is invalid") }
        id(m.packageId, "packageId")
        if (m.schemaVersion == null) throw EngineException(EngineError.INVALID_MANIFEST, "schemaVersion is required")
        if (m.schemaVersion != 1) throw EngineException(EngineError.UNSUPPORTED_SCHEMA, "Only schemaVersion 1 is supported")
        if (m.packageVersion == null || !VERSION.matches(m.packageVersion)) throw EngineException(EngineError.INVALID_MANIFEST, "packageVersion must be major.minor.patch")
        id(m.targetId, "targetId")
        if (m.targetId != context.targetId) throw EngineException(EngineError.INCOMPATIBLE_TARGET, "targetId mismatch")
        val versions = m.compatibleTargetVersions ?: throw EngineException(EngineError.INVALID_MANIFEST, "compatibleTargetVersions missing")
        if (versions.isEmpty() || versions.any { !VERSION.matches(it) } || versions.size != versions.toSet().size) throw EngineException(EngineError.INVALID_MANIFEST, "Invalid compatibleTargetVersions")
        if (context.targetVersion !in versions) throw EngineException(EngineError.INCOMPATIBLE_TARGET, "targetVersion is incompatible")
        val minApi = m.minimumAndroidApi ?: throw EngineException(EngineError.INVALID_MANIFEST, "minimumAndroidApi missing")
        if (minApi !in 23..100) throw EngineException(EngineError.INVALID_MANIFEST, "minimumAndroidApi out of range")
        if (context.androidApi < minApi) throw EngineException(EngineError.INCOMPATIBLE_TARGET, "Android API is below package minimum")
        val list = m.resources ?: throw EngineException(EngineError.INVALID_MANIFEST, "resources missing")
        if (list.isEmpty() || list.size > maxEntries - 1) throw EngineException(EngineError.INVALID_MANIFEST, "resources count is invalid")
        if (list.mapNotNull { it.id }.toSet().size != list.size || list.mapNotNull { it.path?.lowercase() }.toSet().size != list.size) throw EngineException(EngineError.INVALID_MANIFEST, "Duplicate resource id/path")
        for (resource in list) {
            id(resource.id, "resource.id")
            val path = required(resource.path, "resource.path", 240)
            if (!isSafePackagePath(path) || path == "manifest.json" || !path.startsWith("resources/")) throw EngineException(EngineError.UNSAFE_ARCHIVE, "Unsafe resource path: $path")
            if (resource.type !in RESOURCE_TYPES) throw EngineException(EngineError.UNSUPPORTED_RESOURCE_TYPE, "Unsupported type ${resource.type}")
            val size = resource.sizeBytes ?: throw EngineException(EngineError.INVALID_MANIFEST, "sizeBytes missing")
            if (size !in 0..maxResourceBytes) throw EngineException(EngineError.SIZE_LIMIT_EXCEEDED, "Resource size out of range")
            if (resource.sha256 == null || !SHA256.matches(resource.sha256)) throw EngineException(EngineError.INVALID_MANIFEST, "sha256 must be lowercase hex")
            if (resource.dependencies == null || resource.dependencies.size != resource.dependencies.toSet().size) throw EngineException(EngineError.INVALID_MANIFEST, "Invalid dependencies")
        }
        val byId = list.associateBy { it.id!! }
        for (resource in list) for (dependency in resource.dependencies!!) if (dependency !in byId) throw EngineException(EngineError.DEPENDENCY_FAILURE, "Missing dependency $dependency")
        val visiting = HashSet<String>(); val visited = HashSet<String>()
        fun visit(resourceId: String) {
            if (resourceId in visiting) throw EngineException(EngineError.DEPENDENCY_FAILURE, "Dependency cycle")
            if (resourceId in visited) return
            visiting += resourceId
            byId.getValue(resourceId).dependencies!!.forEach(::visit)
            visiting -= resourceId; visited += resourceId
        }
        byId.keys.forEach(::visit)
        val provenance = m.provenance ?: throw EngineException(EngineError.INVALID_MANIFEST, "provenance missing")
        required(provenance.creator, "provenance.creator", 200); required(provenance.owner, "provenance.owner", 200)
        val source = required(provenance.sourceUri, "provenance.sourceUri", 2048)
        if (!source.startsWith("https://")) throw EngineException(EngineError.INVALID_MANIFEST, "sourceUri must use HTTPS")
        required(provenance.authorizationRef, "provenance.authorizationRef", 256)
        val license = m.license ?: throw EngineException(EngineError.INVALID_MANIFEST, "license missing")
        val spdx = required(license.spdxId, "license.spdxId", 128)
        if (spdx !in ALLOWED_LICENSES) throw EngineException(EngineError.INVALID_MANIFEST, "License is not in the PoC allow-list")
        val terms = required(license.termsUri, "license.termsUri", 2048)
        if (!terms.startsWith("https://")) throw EngineException(EngineError.INVALID_MANIFEST, "termsUri must use HTTPS")
    }

    private fun extractValidated(file: Path, validated: Validated, staging: Path) {
        ZipFile(file.toFile()).use { zip ->
            var total = 0L
            for (resource in validated.resources) {
                val destination = staging.resolve(resource.path!!).normalize()
                if (!destination.startsWith(staging)) throw EngineException(EngineError.UNSAFE_ARCHIVE, "Extraction escaped staging")
                Files.createDirectories(destination.parent)
                val digest = MessageDigest.getInstance("SHA-256")
                var count = 0L
                zip.getInputStream(zip.getEntry(resource.path!!)).use { input ->
                    BufferedOutputStream(FileOutputStream(destination.toFile())).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val size = input.read(buffer)
                            if (size < 0) break
                            count += size; total += size
                            if (count > maxResourceBytes || total > maxExpandedBytes) throw EngineException(EngineError.SIZE_LIMIT_EXCEEDED, "Expansion limit exceeded")
                            digest.update(buffer, 0, size); output.write(buffer, 0, size)
                        }
                    }
                }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                if (count != resource.sizeBytes || hash != resource.sha256) throw EngineException(EngineError.INTEGRITY_FAILURE, "Staged file verification failed")
            }
        }
    }

    private fun safeResourceDestination(target: Path, relative: String): Path {
        if (!isSafePackagePath(relative) || !relative.startsWith("resources/")) throw IllegalArgumentException("Unsafe journal path")
        val root = target
        val resolved = root.resolve(relative).normalize()
        if (!resolved.startsWith(root)) throw IllegalArgumentException("Journal path escapes target")
        return resolved
    }

    private fun writeJournal(path: Path, journal: RecoveryJournal) {
        Files.createDirectories(path.parent)
        val temp = path.resolveSibling("${path.fileName}.tmp")
        writeUtf8(temp, gsonPretty.toJson(journal))
        moveReplace(temp, path)
    }

    private fun readUtf8(path: Path): String = Files.newBufferedReader(path, Charsets.UTF_8).use { it.readText() }

    private fun writeUtf8(path: Path, value: String) {
        Files.newOutputStream(path).use { it.write(value.toByteArray(Charsets.UTF_8)) }
    }

    private fun moveReplace(source: Path, destination: Path) {
        try { Files.move(source, destination, ATOMIC_MOVE, REPLACE_EXISTING) }
        catch (_: AtomicMoveNotSupportedException) { Files.move(source, destination, REPLACE_EXISTING) }
    }

    private fun sha256(path: Path): String = Files.newInputStream(path).buffered().use { input ->
        val digest = MessageDigest.getInstance("SHA-256"); val buffer = ByteArray(32 * 1024)
        while (true) { val read = input.read(buffer); if (read < 0) break; digest.update(buffer, 0, read) }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun isSafePackagePath(path: String): Boolean {
        if (path.isEmpty() || path.length > 240 || path.startsWith('/') || '\\' in path || '\u0000' in path || ':' in path) return false
        val segments = path.split('/')
        return segments.all { it.isNotEmpty() && it != "." && it != ".." && SEGMENT.matches(it) }
    }

    private fun deleteTree(root: Path) {
        if (!Files.exists(root)) return
        Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
    }

    private fun result(state: OperationState, error: EngineError?, detail: String?, start: Long, id: String? = null) =
        EngineResult(state, error, detail, id, (System.nanoTime() - start) / 1_000_000)

    private fun transition(state: OperationState) { runCatching { stateListener(state) } }

    private class EngineException(val code: EngineError, override val message: String) : RuntimeException(message)

    companion object {
        private val locks = ConcurrentHashMap<Path, ReentrantLock>()
        private val ID = Regex("[a-z0-9][a-z0-9._-]{2,127}")
        private val VERSION = Regex("[0-9]+\\.[0-9]+\\.[0-9]+")
        private val SHA256 = Regex("[0-9a-f]{64}")
        private val SEGMENT = Regex("[A-Za-z0-9._-]+")
        private val RESOURCE_TYPES = setOf("MODEL", "TEXTURE", "MATERIAL", "ANIMATION", "EFFECT", "AUDIO", "METADATA")
        private val ALLOWED_LICENSES = setOf("CC0-1.0", "Apache-2.0")
    }
}
