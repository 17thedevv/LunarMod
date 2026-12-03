package com.lunarmod.app.data

import android.net.Uri
import android.util.Log
import com.google.gson.Gson
import com.lunarmod.asset.AssetEngine
import com.lunarmod.asset.EngineError
import com.lunarmod.asset.EngineResult
import com.lunarmod.asset.OperationState
import com.lunarmod.asset.RecoveryJournal
import com.lunarmod.asset.TargetContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

enum class AssetAction { INSTALL, RESTORE, RECOVER, REMOVE, CLEAR_CACHE, CHECK }
enum class AssetRecoveryOutcome { INSTALLATION_RECONCILED, ORIGINALS_RESTORED, REMOVAL_RECONCILED }
data class AssetRecoveryResult(val error: EngineError?, val outcome: AssetRecoveryOutcome?)

data class AssetJob(val itemId: String?, val action: AssetAction, val stage: OperationState? = null)
data class StorageUsage(val libraryBytes: Long, val cacheBytes: Long)

class AssetRepository(
    private val dao: LibraryDao,
    private val files: File,
    private val cache: File,
    private val openAsset: (String) -> InputStream,
    private val context: TargetContext,
    private val engineFactory: ((OperationState) -> Unit) -> AssetEngine = { AssetEngine(stateListener = it) },
    private val afterPrepare: (String) -> Unit = {},
    private val beforeRemovalDelete: (String) -> Unit = {},
    private val afterRemovalDelete: (String) -> Unit = {},
    private val afterRecoveryEngine: (String) -> Unit = {},
    private val apply: (AssetEngine, File, File, TargetContext, UUID) -> EngineResult =
        { engine, archive, target, context, id ->
            engine.applyPackage(archive.toPath(), target.toPath(), context, operationId = id)
        },
) {
    private val gson = Gson()
    private val mutex = Mutex()
    private val _progress = MutableStateFlow<AssetJob?>(null)
    private val _usage = MutableStateFlow<StorageUsage?>(null)
    val progress = _progress.asStateFlow()
    val usage = _usage.asStateFlow()
    val entries = dao.observeAll()

    suspend fun find(id: String): LibraryEntry? = dao.find(id)

    suspend fun check(): EngineError? = exclusive(null, AssetAction.CHECK) {
        val entries = dao.all()
        val knownIds = entries.mapTo(mutableSetOf()) { it.resourceId }
        for (entry in entries) {
            val id = entry.resourceId
            if (hasJournal(id)) {
                if (entry.status != InstallStatus.RESTORING || entry.errorCode != EngineError.RECOVERY_REQUIRED.name) {
                    dao.save(entry.change(InstallStatus.RESTORING, EngineError.RECOVERY_REQUIRED))
                }
                continue
            }
            when (entry.status) {
                InstallStatus.INSTALLING -> reconcileInstall(entry)
                InstallStatus.INSTALLED -> {
                    val marker = operationMarker(id, entry.operationId, "restore.json")
                    if (marker?.isFile != true || !markerMatches(id, entry.operationId, marker, "COMPLETED")) {
                        dao.save(entry.change(InstallStatus.RESTORING, EngineError.RECOVERY_REQUIRED))
                        continue
                    }
                    val result = engine().verifyInstalled(archive(id).toPath(), target(id).toPath(), context)
                    if (result.state == OperationState.COMPLETED) {
                        cleanupObsoleteBackups(id)
                    } else {
                        dao.save(entry.change(InstallStatus.RESTORING, result.error ?: EngineError.VERIFICATION_FAILED))
                    }
                }
                InstallStatus.REMOVING -> reconcileRemoval(entry)
                InstallStatus.IMPORTED -> {
                    if (entry.operationId != null) {
                        dao.save(entry.change(InstallStatus.RESTORING, EngineError.RECOVERY_REQUIRED))
                    } else {
                        cleanupObsoleteBackups(id)
                    }
                }
                InstallStatus.RESTORING -> reconcileCompletedRestore(entry)
            }
        }
        val orphanResult = reconcileOrphans(knownIds)
        if (orphanResult != null) orphanResult
        else if (cache.exists() && !cache.deleteRecursively()) EngineError.IO_FAILURE
        else null
    }

    private suspend fun reconcileInstall(entry: LibraryEntry) {
        val id = entry.resourceId
        // The engine writes restore.json before it clears a completed install journal.
        val marker = operationMarker(id, entry.operationId, "restore.json")
        if (marker?.isFile == true && !markerMatches(id, entry.operationId, marker, "COMPLETED")) {
            dao.save(entry.change(InstallStatus.RESTORING, EngineError.RECOVERY_REQUIRED))
            return
        }
        if (marker?.isFile != true) {
            val recovered = recoveryMarker(id, entry.operationId)
            if (recovered?.isFile == true) {
                val recovery = engine().verifyRestored(target(id).toPath(), recovered.toPath())
                if (recovery.state == OperationState.COMPLETED) {
                    dao.save(entry.change(InstallStatus.IMPORTED, operationId = null))
                    cleanupObsoleteBackups(id)
                } else {
                    dao.save(entry.change(InstallStatus.RESTORING, recovery.error ?: EngineError.VERIFICATION_FAILED))
                }
                return
            }
            dao.save(entry.change(InstallStatus.IMPORTED, EngineError.IO_FAILURE, operationId = null))
            File(target(id), "resources/preview.seed").delete()
            entry.operationId?.let { File(target(id), ".lunarmod/staging/$it").deleteRecursively() }
            cleanupObsoleteBackups(id)
            return
        }
        val result = engine().verifyInstalled(archive(id).toPath(), target(id).toPath(), context)
        if (result.state == OperationState.COMPLETED) {
            dao.save(entry.change(InstallStatus.INSTALLED))
            cleanupObsoleteBackups(id)
        } else {
            dao.save(entry.change(InstallStatus.RESTORING, result.error ?: EngineError.VERIFICATION_FAILED))
        }
    }

    private suspend fun reconcileCompletedRestore(entry: LibraryEntry) {
        val marker = recoveryMarker(entry.resourceId, entry.operationId) ?: return
        if (!marker.isFile) return
        val result = engine().verifyRestored(target(entry.resourceId).toPath(), marker.toPath())
        if (result.state == OperationState.COMPLETED) {
            dao.save(entry.change(InstallStatus.IMPORTED, operationId = null))
            cleanupObsoleteBackups(entry.resourceId)
        } else {
            dao.save(entry.change(InstallStatus.RESTORING, result.error ?: EngineError.VERIFICATION_FAILED))
        }
    }

    suspend fun install(item: ResourceItem): EngineError? = exclusive(item.id, AssetAction.INSTALL) {
        val reference = item.packageReference ?: return@exclusive EngineError.MISSING_RESOURCE
        val version = item.packageVersion ?: return@exclusive EngineError.INVALID_MANIFEST
        val size = item.packageSize ?: return@exclusive EngineError.INVALID_MANIFEST
        val old = dao.find(item.id)
        if (old?.needsRecovery == true || hasJournal(item.id)) return@exclusive EngineError.RECOVERY_REQUIRED
        if (old?.status == InstallStatus.INSTALLED) return@exclusive EngineError.OPERATION_CONFLICT
        if (old?.operationId != null) return@exclusive EngineError.RECOVERY_REQUIRED

        val id = UUID.randomUUID()
        stage(OperationState.VALIDATING)
        val candidate = File(cache, "$id.lmpkg")
        cache.mkdirs()
        try {
            openAsset(reference).use { input ->
                candidate.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > size || total > MAX_PACKAGE_SIZE) return@exclusive EngineError.SIZE_LIMIT_EXCEEDED
                        output.write(buffer, 0, count)
                    }
                    if (total != size) return@exclusive EngineError.INTEGRITY_FAILURE
                }
            }
            val validation = engine().validate(candidate.toPath(), context)
            if (validation.state != OperationState.COMPLETED) return@exclusive validation.error ?: EngineError.IO_FAILURE
            val pending = LibraryEntry(item.id, version, InstallStatus.INSTALLING, id.toString(), System.currentTimeMillis())
            // Persist intent before creating any files so a crash cannot leave an untracked package directory.
            dao.save(pending)
            prepare(item.id, candidate)
            afterPrepare(item.id)
            val result = apply(engine(), archive(item.id), target(item.id), context, id)
            when (result.state) {
                OperationState.COMPLETED -> {
                    dao.save(pending.change(InstallStatus.INSTALLED))
                    cleanupObsoleteBackups(item.id)
                }
                OperationState.RECOVERY_REQUIRED -> dao.save(pending.change(InstallStatus.INSTALLING, result.error))
                else -> {
                    dao.save(pending.change(InstallStatus.IMPORTED, result.error, operationId = null))
                    cleanupObsoleteBackups(item.id)
                }
            }
            result.error
        } finally {
            candidate.delete()
        }
    }

    suspend fun restore(id: String): EngineError? = exclusive(id, AssetAction.RESTORE) {
        val entry = dao.find(id) ?: return@exclusive EngineError.MISSING_RESOURCE
        if (entry.needsRecovery || hasJournal(id)) return@exclusive EngineError.RECOVERY_REQUIRED
        if (entry.status != InstallStatus.INSTALLED) return@exclusive EngineError.OPERATION_CONFLICT
        restoreSaved(entry)
    }

    suspend fun recover(id: String): EngineError? = recoverDetailed(id).error

    suspend fun recoverDetailed(id: String): AssetRecoveryResult {
        var outcome: AssetRecoveryOutcome? = null
        val error = exclusive(id, AssetAction.RECOVER) {
            val entry = dao.find(id) ?: return@exclusive EngineError.MISSING_RESOURCE
            if (hasJournal(id)) {
                val result = engine().recover(target(id).toPath())
                afterRecoveryEngine(id)
                val failure = finishRestore(entry, result)
                if (failure == null) outcome = AssetRecoveryOutcome.ORIGINALS_RESTORED
                failure
            } else when (entry.status) {
                InstallStatus.RESTORING -> {
                    val marker = recoveryMarker(id, entry.operationId)
                    if (marker?.isFile == true) {
                        val verified = engine().verifyRestored(target(id).toPath(), marker.toPath())
                        if (verified.state == OperationState.COMPLETED) {
                            dao.save(entry.change(InstallStatus.IMPORTED, operationId = null))
                            cleanupObsoleteBackups(id)
                            outcome = AssetRecoveryOutcome.ORIGINALS_RESTORED
                            null
                        } else {
                            val failure = restoreSaved(entry)
                            if (failure == null) outcome = AssetRecoveryOutcome.ORIGINALS_RESTORED
                            failure
                        }
                    } else {
                        val failure = restoreSaved(entry)
                        if (failure == null) outcome = AssetRecoveryOutcome.ORIGINALS_RESTORED
                        failure
                    }
                }
                InstallStatus.INSTALLING -> {
                    reconcileInstall(entry)
                    val reconciled = dao.find(id)
                    when {
                        reconciled?.status == InstallStatus.INSTALLED -> {
                            outcome = AssetRecoveryOutcome.INSTALLATION_RECONCILED
                            null
                        }
                        reconciled?.status == InstallStatus.IMPORTED && reconciled.errorCode == null -> {
                            outcome = AssetRecoveryOutcome.ORIGINALS_RESTORED
                            null
                        }
                        else -> reconciled?.errorCode?.let { runCatching { EngineError.valueOf(it) }.getOrNull() }
                            ?: EngineError.RECOVERY_REQUIRED
                    }
                }
                InstallStatus.REMOVING -> {
                    val failure = reconcileRemoval(entry)
                    if (failure == null) outcome = AssetRecoveryOutcome.REMOVAL_RECONCILED
                    failure
                }
                else -> EngineError.OPERATION_CONFLICT
            }
        }
        return AssetRecoveryResult(error, if (error == null) outcome else null)
    }

    suspend fun remove(id: String): EngineError? = exclusive(id, AssetAction.REMOVE) {
        val entry = dao.find(id) ?: return@exclusive EngineError.MISSING_RESOURCE
        if (hasJournal(id)) return@exclusive EngineError.RECOVERY_REQUIRED
        if (entry.status != InstallStatus.IMPORTED || entry.operationId != null) return@exclusive EngineError.OPERATION_CONFLICT
        val removing = entry.change(InstallStatus.REMOVING)
        dao.save(removing)
        beforeRemovalDelete(id)
        if (hasJournal(id)) return@exclusive EngineError.RECOVERY_REQUIRED
        if (itemRoot(id).exists() && !itemRoot(id).deleteRecursively()) return@exclusive EngineError.IO_FAILURE
        afterRemovalDelete(id)
        dao.delete(id)
        null
    }

    suspend fun clearCache(): EngineError? = exclusive(null, AssetAction.CLEAR_CACHE) {
        if (!cache.exists() || cache.deleteRecursively()) null else EngineError.IO_FAILURE
    }

    fun localPreview(entry: LibraryEntry): String =
        Uri.fromFile(preview(entry.resourceId)).buildUpon()
            .appendQueryParameter("revision", entry.operationId ?: "original-${entry.updatedAt}").build().toString()

    private suspend fun restoreSaved(entry: LibraryEntry): EngineError? {
        val id = entry.operationId ?: return EngineError.RECOVERY_REQUIRED
        val pending = entry.change(InstallStatus.RESTORING)
        dao.save(pending)
        return finishRestore(pending, engine().restore(target(entry.resourceId).toPath(), id))
    }

    private suspend fun finishRestore(entry: LibraryEntry, result: EngineResult): EngineError? {
        if (result.state == OperationState.ROLLED_BACK && result.error == EngineError.RECOVERY_REQUIRED) {
            dao.save(entry.change(InstallStatus.IMPORTED, operationId = null))
            cleanupObsoleteBackups(entry.resourceId)
            return null
        }
        val failure = result.error ?: EngineError.RECOVERY_REQUIRED
        dao.save(entry.change(entry.status, failure))
        return failure
    }

    private fun engine() = engineFactory(::stage)

    private fun stage(state: OperationState) {
        val active = _progress.value ?: return
        _progress.value = active.copy(stage = state)
    }

    private suspend fun exclusive(
        itemId: String?,
        action: AssetAction,
        work: suspend () -> EngineError?,
    ): EngineError? {
        if (!mutex.tryLock()) return EngineError.OPERATION_CONFLICT
        _progress.value = AssetJob(itemId, action)
        try {
            return withContext(NonCancellable + Dispatchers.IO) {
                try {
                    work()
                } catch (e: Exception) {
                    Log.e("LunarMod", "Asset action $action failed", e)
                    EngineError.IO_FAILURE
                } finally {
                    _usage.value = StorageUsage(treeSize(files), treeSize(cache))
                }
            }
        } finally {
            _progress.value = null
            mutex.unlock()
        }
    }

    private fun treeSize(root: File): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    private fun itemRoot(id: String): File {
        require(id.matches(Regex("[a-z0-9-]+")))
        return File(files, id)
    }
    private fun target(id: String) = File(itemRoot(id), "target")
    private fun preview(id: String): File {
        val resources = File(target(id), "resources")
        val png = File(resources, "preview.png")
        return if (png.isFile) png else File(resources, "preview.webp")
    }
    private fun archive(id: String) = File(itemRoot(id), "selected.lmpkg")
    private fun hasJournal(id: String) = File(target(id), ".lunarmod/operation.json").exists()

    private fun recoveryMarker(id: String, operationId: String?): File? = operationMarker(id, operationId, "recovery.json")

    private fun operationMarker(id: String, operationId: String?, markerName: String): File? {
        val parsed = operationId?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: return null
        if (parsed.toString() != operationId) return null
        val backupRoot = File(target(id), ".lunarmod/backups").toPath().toAbsolutePath().normalize()
        val marker = backupRoot.resolve(operationId).resolve(markerName).normalize()
        return marker.takeIf { it.startsWith(backupRoot) }?.toFile()
    }

    private suspend fun reconcileRemoval(entry: LibraryEntry): EngineError? {
        val id = entry.resourceId
        if (hasJournal(id)) {
            dao.save(entry.change(InstallStatus.RESTORING, EngineError.RECOVERY_REQUIRED))
            return EngineError.RECOVERY_REQUIRED
        }
        if (itemRoot(id).exists() && !itemRoot(id).deleteRecursively()) {
            dao.save(entry.change(InstallStatus.REMOVING, EngineError.IO_FAILURE))
            return EngineError.IO_FAILURE
        }
        dao.delete(id)
        return null
    }

    private suspend fun reconcileOrphans(knownIds: Set<String>): EngineError? {
        if (!files.exists()) return null
        for (root in files.listFiles().orEmpty()) {
            if (!root.isDirectory || !root.name.matches(Regex("[a-z0-9-]+")) || root.name in knownIds) continue
            val target = File(root, "target")
            val journal = File(target, ".lunarmod/operation.json")
            val backupRoot = File(target, ".lunarmod/backups")
            if (journal.isFile) {
                val operationId = readOperationId(journal)
                dao.save(LibraryEntry(root.name, "unknown", InstallStatus.RESTORING, operationId,
                    System.currentTimeMillis(), EngineError.RECOVERY_REQUIRED.name))
                Log.w("LunarMod", "Keeping orphaned resource ${root.name}: operation journal requires recovery")
                continue
            }
            val restoreMarker = backupRoot.walkTopDown()
                .filter { it.isFile && it.name == "restore.json" }
                .maxByOrNull(File::lastModified)
            if (restoreMarker != null) {
                val operationId = readOperationId(restoreMarker)
                dao.save(LibraryEntry(root.name, "unknown", InstallStatus.RESTORING, operationId,
                    System.currentTimeMillis(), EngineError.RECOVERY_REQUIRED.name))
                Log.w("LunarMod", "Keeping orphaned resource ${root.name}: restore backup may be needed")
                continue
            }
            if (!root.deleteRecursively()) return EngineError.IO_FAILURE
        }
        return null
    }

    private fun readOperationId(file: File): String? = runCatching {
        readJournal(file)?.operationId
            ?.takeIf { id -> runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false) }
    }.getOrNull()

    private fun readJournal(file: File): RecoveryJournal? = runCatching {
        file.reader(Charsets.UTF_8).use { gson.fromJson(it, RecoveryJournal::class.java) }
    }.getOrNull()

    private fun markerMatches(id: String, operationId: String?, marker: File, expectedPhase: String): Boolean {
        if (operationId == null || readOperationId(marker) != operationId) return false
        val journal = readJournal(marker) ?: return false
        val expectedTarget = target(id).toPath().toAbsolutePath().normalize()
        val expectedBackup = expectedTarget.resolve(".lunarmod/backups").resolve(operationId).normalize()
        return journal.phase == expectedPhase &&
            runCatching { File(journal.targetRoot).toPath().toAbsolutePath().normalize() == expectedTarget }.getOrDefault(false) &&
            runCatching { File(journal.backupRoot).toPath().toAbsolutePath().normalize() == expectedBackup }.getOrDefault(false)
    }

    /** Called only after Room reflects a reconciled state. Any operation journal protects its entire backup tree. */
    private suspend fun cleanupObsoleteBackups(id: String) {
        if (hasJournal(id)) return
        val entry = dao.find(id) ?: return
        if (entry.status in setOf(InstallStatus.INSTALLING, InstallStatus.INSTALLED, InstallStatus.RESTORING, InstallStatus.REMOVING) &&
            entry.operationId == null) return
        val backupRoot = File(target(id), ".lunarmod/backups")
        val activeOperationId = entry.operationId
        for (backup in backupRoot.listFiles().orEmpty()) {
            if (!backup.isDirectory || backup.name == activeOperationId) continue
            if (!backup.deleteRecursively()) Log.w("LunarMod", "Could not remove obsolete backup ${backup.name} for $id")
        }
    }

    private fun prepare(id: String, candidate: File) {
        val original = preview(id)
        if (!original.isFile) {
            val parent = checkNotNull(original.parentFile)
            parent.mkdirs()
            val temp = File(parent, "preview.seed")
            openAsset("art/baseline.webp").use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            if (!temp.renameTo(original)) throw IOException("Cannot seed synthetic target")
        }
        candidate.copyTo(archive(id), overwrite = true)
    }

    private fun LibraryEntry.change(
        status: InstallStatus,
        error: EngineError? = null,
        operationId: String? = this.operationId,
    ) = copy(status = status, updatedAt = System.currentTimeMillis(), errorCode = error?.name, operationId = operationId)

    private companion object {
        const val MAX_PACKAGE_SIZE = 256L * 1024 * 1024
    }
}
