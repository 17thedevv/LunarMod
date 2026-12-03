package com.lunarmod.app.data

import android.net.Uri
import android.util.Log
import com.lunarmod.asset.AssetEngine
import com.lunarmod.asset.EngineError
import com.lunarmod.asset.EngineResult
import com.lunarmod.asset.OperationState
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

data class AssetJob(val itemId: String?, val action: AssetAction, val stage: OperationState? = null)
data class StorageUsage(val libraryBytes: Long, val cacheBytes: Long)

class AssetRepository(
    private val dao: LibraryDao,
    private val files: File,
    private val cache: File,
    private val openAsset: (String) -> InputStream,
    private val context: TargetContext,
    private val engineFactory: ((OperationState) -> Unit) -> AssetEngine = { AssetEngine(stateListener = it) },
    private val apply: (AssetEngine, File, File, TargetContext, UUID) -> EngineResult =
        { engine, archive, target, context, id ->
            engine.applyPackage(archive.toPath(), target.toPath(), context, operationId = id)
        },
) {
    private val mutex = Mutex()
    private val _progress = MutableStateFlow<AssetJob?>(null)
    private val _usage = MutableStateFlow<StorageUsage?>(null)
    val progress = _progress.asStateFlow()
    val usage = _usage.asStateFlow()
    val entries = dao.observeAll()

    suspend fun check(): EngineError? = exclusive(null, AssetAction.CHECK) {
        for (entry in dao.all()) {
            if (hasJournal(entry.resourceId)) {
                if (!entry.needsRecovery) dao.save(entry.change(InstallStatus.RESTORING, EngineError.RECOVERY_REQUIRED))
            } else if (entry.status == InstallStatus.INSTALLING) {
                reconcileInstall(entry)
            }
        }
        null
    }

    private suspend fun reconcileInstall(entry: LibraryEntry) {
        val id = entry.resourceId
        // The engine writes restore.json before it clears a completed install journal.
        val marker = File(target(id), ".lunarmod/backups/${entry.operationId}/restore.json")
        if (!marker.isFile) {
            dao.save(entry.change(InstallStatus.IMPORTED, EngineError.IO_FAILURE, operationId = null))
            return
        }
        val result = engine().verifyInstalled(archive(id).toPath(), target(id).toPath(), context)
        dao.save(if (result.state == OperationState.COMPLETED) entry.change(InstallStatus.INSTALLED)
            else entry.change(InstallStatus.RESTORING, result.error))
    }

    suspend fun install(item: ResourceItem): EngineError? = exclusive(item.id, AssetAction.INSTALL) {
        val reference = item.packageReference ?: return@exclusive EngineError.MISSING_RESOURCE
        val version = item.packageVersion ?: return@exclusive EngineError.INVALID_MANIFEST
        val size = item.packageSize ?: return@exclusive EngineError.INVALID_MANIFEST
        val old = dao.find(item.id)
        if (old?.needsRecovery == true || hasJournal(item.id)) return@exclusive EngineError.RECOVERY_REQUIRED
        if (old?.status == InstallStatus.INSTALLED) return@exclusive EngineError.OPERATION_CONFLICT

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
            prepare(item.id, candidate)
        } finally {
            candidate.delete()
        }
        val pending = LibraryEntry(item.id, version, InstallStatus.INSTALLING, id.toString(), System.currentTimeMillis())
        dao.save(pending)
        val result = apply(engine(), archive(item.id), target(item.id), context, id)
        when (result.state) {
            OperationState.COMPLETED -> dao.save(pending.change(InstallStatus.INSTALLED))
            OperationState.RECOVERY_REQUIRED -> dao.save(pending.change(InstallStatus.INSTALLING, result.error))
            else -> dao.save(pending.change(InstallStatus.IMPORTED, result.error, operationId = null))
        }
        result.error
    }

    suspend fun restore(id: String): EngineError? = exclusive(id, AssetAction.RESTORE) {
        val entry = dao.find(id) ?: return@exclusive EngineError.MISSING_RESOURCE
        if (entry.needsRecovery || hasJournal(id)) return@exclusive EngineError.RECOVERY_REQUIRED
        if (entry.status != InstallStatus.INSTALLED) return@exclusive EngineError.OPERATION_CONFLICT
        restoreSaved(entry)
    }

    suspend fun recover(id: String): EngineError? = exclusive(id, AssetAction.RECOVER) {
        val entry = dao.find(id) ?: return@exclusive EngineError.MISSING_RESOURCE
        if (hasJournal(id)) {
            finishRestore(entry, engine().recover(target(id).toPath()))
        } else when (entry.status) {
            InstallStatus.RESTORING -> restoreSaved(entry)
            InstallStatus.INSTALLING -> {
                reconcileInstall(entry)
                dao.find(id)?.errorCode?.let(EngineError::valueOf)
            }
            else -> EngineError.OPERATION_CONFLICT
        }
    }

    suspend fun remove(id: String): EngineError? = exclusive(id, AssetAction.REMOVE) {
        val entry = dao.find(id) ?: return@exclusive EngineError.MISSING_RESOURCE
        if (entry.status != InstallStatus.IMPORTED || hasJournal(id)) return@exclusive EngineError.OPERATION_CONFLICT
        if (!itemRoot(id).deleteRecursively()) return@exclusive EngineError.IO_FAILURE
        dao.delete(id)
        null
    }

    suspend fun clearCache(): EngineError? = exclusive(null, AssetAction.CLEAR_CACHE) {
        if (cache.deleteRecursively()) null else EngineError.IO_FAILURE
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
    private fun preview(id: String) = File(target(id), "resources/preview.webp")
    private fun archive(id: String) = File(itemRoot(id), "selected.lmpkg")
    private fun hasJournal(id: String) = File(target(id), ".lunarmod/operation.json").exists()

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
