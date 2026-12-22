package com.lunarmod.app.feature.installer

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import com.lunarmod.app.BuildConfig
import com.lunarmod.app.data.ModHubRepository
import com.lunarmod.app.data.VaultPackEntry
import com.lunarmod.app.feature.fileaccess.ROOT_UID
import com.lunarmod.app.feature.fileaccess.SHIZUKU_SHELL_UID
import com.lunarmod.app.feature.fileaccess.ShizukuStatus
import com.lunarmod.app.feature.fileaccess.shizukuStatus
import com.lunarmod.resourcekit.VerifiedModFile
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.CRC32
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal interface InstallerConfigStore {
    var preferredBackend: AccessBackend
    var userSelectedBackend: Boolean
    var safTreeUri: String?
    var shizukuDestinationPath: String?
    var rootDestinationPath: String?
}

private class SharedPrefsInstallerConfig(context: Context) : InstallerConfigStore {
    private val prefs = context.applicationContext.getSharedPreferences("lunarmod-unified-installer", Context.MODE_PRIVATE)

    override var preferredBackend: AccessBackend
        get() = AccessBackend.entries.firstOrNull { it.name == prefs.getString("preferred-backend", null) }
            ?: AccessBackend.SAF
        set(value) {
            prefs.edit().putString("preferred-backend", value.name).apply()
        }

    override var userSelectedBackend: Boolean
        get() = prefs.getBoolean("user-selected-backend", false)
        set(value) {
            prefs.edit().putBoolean("user-selected-backend", value).apply()
        }

    override var safTreeUri: String?
        get() = prefs.getString("saf-tree-uri", null)
        set(value) {
            val editor = prefs.edit()
            if (value == null) editor.remove("saf-tree-uri") else editor.putString("saf-tree-uri", value)
            check(editor.commit()) { "Không lưu được thư mục đích SAF." }
        }

    override var shizukuDestinationPath: String?
        get() {
            val saved = prefs.getString("shizuku-dest-path", null)
            if (!saved.isNullOrBlank()) return saved
            val legacyId = prefs.getString("shizuku-workspace-id", null) ?: return null
            return DestinationPolicy.defaultShizukuPath(legacyId)
        }
        set(value) {
            val editor = prefs.edit()
            if (value == null) editor.remove("shizuku-dest-path") else editor.putString("shizuku-dest-path", value)
            check(editor.commit()) { "Không lưu được thư mục đích Shizuku." }
        }

    override var rootDestinationPath: String?
        get() {
            val saved = prefs.getString("root-dest-path", null)
            if (!saved.isNullOrBlank()) return saved
            val legacyId = prefs.getString("root-workspace-id", null) ?: return null
            return DestinationPolicy.defaultRootPath(legacyId)
        }
        set(value) {
            val editor = prefs.edit()
            if (value == null) editor.remove("root-dest-path") else editor.putString("root-dest-path", value)
            check(editor.commit()) { "Không lưu được thư mục đích Root." }
        }
}

/**
 * Unified multi-backend package installer for LunarMod.
 * Orchestrates: compatibility check -> validate -> resolve permitted destination -> backup originals ->
 * atomic install -> readback CRC32/SHA-256 verification -> automatic rollback on failure -> post-verified restore.
 */
class UnifiedPackageInstaller internal constructor(
    private val installerRoot: File,
    private val cacheRoot: File,
    private val config: InstallerConfigStore,
    private val stageVaultPayload: (VaultPackEntry, File) -> List<VerifiedModFile>,
    private val resolveVaultArchive: ((VaultPackEntry) -> File)? = null,
    private val openSessionFor: suspend (AccessBackend, String?) -> PackageFileSession,
    private val inspectBackendImpl: suspend (AccessBackend) -> BackendStatus,
    private val probeBackendImpl: (suspend (AccessBackend, String?, Boolean) -> DestinationProbeResult)? = null,
    private val persistSafGrant: ((Uri) -> String)? = null,
    private val safSharedPathProvider: (() -> String?)? = null,
) {
    private constructor(
        app: Context,
        repository: ModHubRepository,
        prefsConfig: SharedPrefsInstallerConfig,
        shizukuClient: ShizukuPackageClient,
    ) : this(
        installerRoot = File(app.filesDir, "lunarmod-installer"),
        cacheRoot = File(app.cacheDir, "lunarmod-installer-stage"),
        config = prefsConfig,
        stageVaultPayload = { entry, dest -> repository.stageVaultPayload(entry, dest) },
        resolveVaultArchive = { entry -> repository.vaultArchiveFile(entry) },
        openSessionFor = { backend, destinationOverride ->
            openAndroidSession(app, prefsConfig, shizukuClient, backend, destinationOverride)
        },
        inspectBackendImpl = { backend ->
            inspectAndroidBackend(app, prefsConfig, shizukuClient, backend)
        },
        probeBackendImpl = { backend, customPath, createIfMissing ->
            probeAndroidDestination(app, prefsConfig, shizukuClient, backend, customPath, createIfMissing)
        },
        persistSafGrant = { tree ->
            SafDestinationValidator.validateAndExtractRootId(tree)
            app.contentResolver.takePersistableUriPermission(tree, SafPackageFileSession.GRANT_MODES)
            val granted = app.contentResolver.persistedUriPermissions.any {
                it.uri == tree && it.isReadPermission && it.isWritePermission
            }
            if (!granted) {
                throw AccessBackendException(AccessErrorCategory.PERMISSION, "Thư mục đích SAF cần cả quyền đọc và ghi.")
            }
            SafDestinationValidator.readableLabel(tree)
        },
        safSharedPathProvider = {
            prefsConfig.safTreeUri?.let { uriStr ->
                SafDestinationValidator.toSharedRelativePath(uriStr.toUri())
            }
        },
    )

    constructor(context: Context, repository: ModHubRepository) : this(
        app = context.applicationContext,
        repository = repository,
        prefsConfig = SharedPrefsInstallerConfig(context.applicationContext),
        shizukuClient = ShizukuPackageClient(context.applicationContext),
    )

    private val backupsDir: File get() = File(installerRoot, "backups")
    private val recordsFile: File get() = File(installerRoot, "installed-packs.json")
    private val gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
    private val listType = object : TypeToken<List<InstalledPackRecord>>() {}.type

    var preferredBackend: AccessBackend
        get() = config.preferredBackend
        set(value) {
            config.preferredBackend = value
            config.userSelectedBackend = true
        }

    val currentShizukuDestination: String
        get() = resolveShizukuPath(config)

    fun canSyncSafToShizuku(): String? {
        val safRel = safSharedPathProvider?.invoke() ?: return null
        return safRel.takeUnless { it.equals(config.shizukuDestinationPath, ignoreCase = true) }
    }

    /**
     * Automatically selects the highest-readiness backend on first launch when the user has not
     * explicitly pinned a backend yet (preferring zero-friction Shizuku UID 2000 -> SAF -> Root).
     */
    fun resolveAutoPreferredBackend(states: Map<AccessBackend, BackendStatus>): AccessBackend {
        val current = config.preferredBackend
        if (config.userSelectedBackend) return current
        if (states[current]?.readiness == BackendReadiness.READY) return current
        val priority = listOf(
            AccessBackend.SHIZUKU,
            AccessBackend.SAF,
            AccessBackend.ROOT,
            AccessBackend.WIRELESS_ADB,
        )
        val best = priority.firstOrNull { states[it]?.readiness == BackendReadiness.READY } ?: current
        if (best != current) {
            config.preferredBackend = best
        }
        return best
    }

    fun selectSafDestination(tree: Uri): String {
        val label = checkNotNull(persistSafGrant) { "Không hỗ trợ cấp quyền SAF trong môi trường này." }.invoke(tree)
        config.safTreeUri = tree.toString()
        return label
    }

    suspend fun probeDestination(
        backend: AccessBackend,
        customRelativePath: String? = null,
        createIfMissing: Boolean = false,
    ): DestinationProbeResult = withContext(Dispatchers.IO) {
        val prober = probeBackendImpl ?: return@withContext DestinationProbeResult(
            destinationRelPath = customRelativePath.orEmpty(),
            errorCategory = AccessErrorCategory.IMPLEMENTATION,
            message = "Không hỗ trợ kiểm tra truy cập trực tiếp trong môi trường thử nghiệm này.",
        )
        prober(backend, customRelativePath, createIfMissing)
    }

    suspend fun setShizukuDestination(
        rawRelativePath: String,
        createIfMissing: Boolean = true,
    ): DestinationProbeResult = withContext(Dispatchers.IO) {
        val normalized = DestinationPolicy.validateRelativeDestination(rawRelativePath)
        val probe = probeDestination(AccessBackend.SHIZUKU, normalized, createIfMissing)
        if (!probe.reachable || !probe.readable || !probe.writable) {
            val category = probe.errorCategory.takeIf { it != AccessErrorCategory.NONE } ?: AccessErrorCategory.FILESYSTEM
            val layer = probe.controlLayer.takeIf { it != ControlLayer.NONE } ?: category.defaultLayer
            throw AccessBackendException(
                category = category,
                message = probe.message.ifBlank { "Không thể ghi vào $normalized qua Shizuku UID 2000." },
                controlLayer = layer,
                errno = probe.errno,
            )
        }
        config.shizukuDestinationPath = probe.destinationRelPath
        probe
    }

    suspend fun useSafFolderForShizuku(): DestinationProbeResult {
        val safRel = safSharedPathProvider?.invoke()
            ?: throw AccessBackendException(
                category = AccessErrorCategory.POLICY_DENIED,
                message = "Chưa có thư mục SAF hợp lệ trên bộ nhớ chia sẻ để đồng bộ sang Shizuku.",
                controlLayer = ControlLayer.INTERNAL_POLICY,
            )
        return setShizukuDestination(safRel, createIfMissing = false)
    }

    suspend fun inspectAllBackends(): Map<AccessBackend, BackendStatus> = withContext(Dispatchers.IO) {
        AccessBackend.entries.associateWith { inspectBackendImpl(it) }
    }

    suspend fun inspectBackend(backend: AccessBackend): BackendStatus = withContext(Dispatchers.IO) {
        inspectBackendImpl(backend)
    }

    suspend fun loadInstalledPacks(): List<InstalledPackRecord> = withContext(Dispatchers.IO) {
        readRecords().sortedByDescending { it.installedAtEpochMs }
    }

    suspend fun checkCompatibility(
        pack: VaultPackEntry,
        backendOverride: AccessBackend? = null,
        targetGameVersion: String? = null,
    ): PackageCompatibilityReport = withContext(Dispatchers.IO) {
        val archive = resolveVaultArchive?.invoke(pack)
            ?: error("Không tìm thấy tệp lưu trữ gốc của gói ${pack.title} để kiểm tra tương thích.")
        val backend = backendOverride ?: config.preferredBackend
        val activeInstalled = readRecords()
        val session = runCatching { openSessionFor(backend, null) }.getOrNull()
        try {
            PackageCompatibilityChecker.check(
                archiveFile = archive,
                vaultPack = pack,
                targetGameVersion = targetGameVersion,
                activeInstalled = activeInstalled,
                session = session,
                backupRoot = backupsDir,
            )
        } finally {
            runCatching { session?.close() }
        }
    }

    suspend fun install(
        pack: VaultPackEntry,
        backendOverride: AccessBackend? = null,
        targetGameVersion: String? = null,
        allowConflictOverwrite: Boolean = false,
        onStage: (InstallStage) -> Unit = {},
    ): InstallOutcome = withContext(Dispatchers.IO) {
        operationLock.withLock {
            require(pack.restoreForSha256 == null) { "Chọn gói mod để cài đặt, không cài gói khôi phục gốc." }
            val backend = backendOverride ?: config.preferredBackend
            val txId = "tx-${UUID.randomUUID().toString().take(10)}"
            val stageDir = File(cacheRoot, "stage-$txId").apply { mkdirs() }
            val verifyDir = File(cacheRoot, "verify-$txId").apply { mkdirs() }
            val txBackupDir = File(backupsDir, txId).apply { mkdirs() }

            try {
                openSessionFor(backend, null).use { session ->
                    var compatReport: PackageCompatibilityReport? = null
                    val archive = resolveVaultArchive?.invoke(pack)
                    if (archive != null) {
                        onStage(InstallStage.CHECKING_COMPATIBILITY)
                        val report = PackageCompatibilityChecker.check(
                            archiveFile = archive,
                            vaultPack = pack,
                            targetGameVersion = targetGameVersion,
                            activeInstalled = readRecords(),
                            session = session,
                            backupRoot = backupsDir,
                        )
                        compatReport = report
                        if (!report.canInstall) {
                            throw PackageIncompatibleException(report)
                        }
                        if (report.requiresConflictConfirmation && !allowConflictOverwrite) {
                            throw PackageConflictException(report)
                        }
                    }

                    onStage(InstallStage.VALIDATING)
                    val stagedFiles = stageVaultPayload(pack, stageDir)
                    check(stagedFiles.isNotEmpty()) { "Gói không chứa tệp tài nguyên hợp lệ." }

                    onStage(InstallStage.BACKING_UP)
                    val fileRecords = ArrayList<InstalledFileRecord>(stagedFiles.size)
                    var backedUpCount = 0
                    var createdCount = 0

                    for ((index, staged) in stagedFiles.withIndex()) {
                        if (session.exists(staged.relativePath)) {
                            val backupName = "bak-$index.bin"
                            val backupFile = File(txBackupDir, backupName)
                            val backupSize = session.readToFile(staged.relativePath, backupFile)
                            val (backupSha, _) = checksumFile(backupFile)
                            check(backupFile.length() == backupSize) {
                                "Sao lưu tệp gốc thất bại tại ${staged.relativePath}."
                            }
                            backedUpCount++
                            fileRecords.add(
                                InstalledFileRecord(
                                    relativePath = staged.relativePath,
                                    bytes = staged.bytes,
                                    crc32 = staged.crc32,
                                    sha256 = staged.sha256,
                                    existedBefore = true,
                                    backupSha256 = backupSha,
                                    backupSizeBytes = backupSize,
                                    backupFileName = backupName,
                                ),
                            )
                        } else {
                            createdCount++
                            fileRecords.add(
                                InstalledFileRecord(
                                    relativePath = staged.relativePath,
                                    bytes = staged.bytes,
                                    crc32 = staged.crc32,
                                    sha256 = staged.sha256,
                                    existedBefore = false,
                                ),
                            )
                        }
                    }

                    val pendingRecord = InstalledPackRecord(
                        transactionId = txId,
                        packId = pack.id,
                        packTitle = pack.title,
                        packSha256 = pack.sha256,
                        resourceVersion = compatReport?.detectedVersion ?: pack.resourceVersion,
                        heroIds = compatReport?.detectedHeroIds?.takeIf { it.isNotEmpty() } ?: pack.heroIds,
                        backend = session.backend,
                        executorUid = session.executorUid,
                        destinationKey = session.destinationKey,
                        destinationLabel = session.destinationLabel,
                        installedAtEpochMs = System.currentTimeMillis(),
                        files = fileRecords,
                        state = TransactionState.IN_PROGRESS,
                    )
                    upsertRecord(pendingRecord)

                    val writtenRecords = ArrayList<InstalledFileRecord>()
                    try {
                        onStage(InstallStage.INSTALLING)
                        for (record in fileRecords) {
                            val sourceFile = File(stageDir, record.relativePath)
                            writtenRecords.add(record)
                            session.writeFromFile(record.relativePath, sourceFile, record.bytes)
                        }

                        onStage(InstallStage.VERIFYING)
                        for ((index, record) in fileRecords.withIndex()) {
                            val readbackFile = File(verifyDir, "check-$index.bin")
                            val received = session.readToFile(record.relativePath, readbackFile)
                            val (actualSha, actualCrc) = checksumFile(readbackFile)
                            readbackFile.delete()
                            check(received == record.bytes && actualCrc == record.crc32 && actualSha == record.sha256) {
                                "Kiểm tra SHA-256/CRC32 sau khi cài không khớp tại ${record.relativePath}."
                            }
                        }

                        val completed = pendingRecord.copy(state = TransactionState.INSTALLED)
                        upsertRecord(completed)
                        InstallOutcome(completed, backedUpCount, createdCount, compatReport)
                    } catch (installFailure: Exception) {
                        onStage(InstallStage.ROLLING_BACK)
                        val rollbackError = runCatching {
                            rollbackWrittenFiles(session, writtenRecords, txBackupDir, verifyDir)
                        }.exceptionOrNull()
                        if (rollbackError == null) {
                            removeRecord(txId)
                            txBackupDir.deleteRecursively()
                            throw IllegalStateException(
                                "Cài đặt thất bại và đã tự động hoàn tác nguyên trạng: ${installFailure.message}",
                                installFailure,
                            )
                        } else {
                            upsertRecord(pendingRecord.copy(state = TransactionState.ROLLBACK_FAILED))
                            throw IllegalStateException(
                                "Cài đặt thất bại (${installFailure.message}); hoàn tác gặp lỗi (${rollbackError.message}). Bản sao lưu vẫn được giữ trong Xóa mod để khôi phục lại.",
                                installFailure,
                            )
                        }
                    }
                }
            } catch (earlyFailure: Exception) {
                if (readRecords().none { it.transactionId == txId }) {
                    txBackupDir.deleteRecursively()
                }
                throw earlyFailure
            } finally {
                stageDir.deleteRecursively()
                verifyDir.deleteRecursively()
                onStage(InstallStage.IDLE)
            }
        }
    }

    suspend fun verifyInstalled(transactionId: String): VerifyOutcome = withContext(Dispatchers.IO) {
        operationLock.withLock {
            val record = readRecords().firstOrNull { it.transactionId == transactionId }
                ?: error("Không tìm thấy giao dịch cài đặt $transactionId.")
            val verifyDir = File(cacheRoot, "verify-installed-${UUID.randomUUID()}").apply { mkdirs() }
            try {
                openSessionFor(record.backend, record.destinationKey).use { session ->
                    val missing = ArrayList<String>()
                    val mismatched = ArrayList<String>()
                    var verified = 0
                    for ((index, file) in record.files.withIndex()) {
                        if (!session.exists(file.relativePath)) {
                            missing.add(file.relativePath)
                            continue
                        }
                        val tempCheck = File(verifyDir, "v-$index.bin")
                        val received = session.readToFile(file.relativePath, tempCheck)
                        val (sha, crc) = checksumFile(tempCheck)
                        tempCheck.delete()
                        if (received == file.bytes && crc == file.crc32 && sha == file.sha256) {
                            verified++
                        } else {
                            mismatched.add(file.relativePath)
                        }
                    }
                    VerifyOutcome(
                        transactionId = record.transactionId,
                        packTitle = record.packTitle,
                        backend = session.backend,
                        executorUid = session.executorUid,
                        verifiedCount = verified,
                        missingPaths = missing,
                        mismatchedPaths = mismatched,
                    )
                }
            } finally {
                verifyDir.deleteRecursively()
            }
        }
    }

    suspend fun restoreInstalled(
        transactionId: String,
        onStage: (InstallStage) -> Unit = {},
    ): RestoreOutcome = withContext(Dispatchers.IO) {
        operationLock.withLock {
            val record = readRecords().firstOrNull { it.transactionId == transactionId }
                ?: error("Không tìm thấy bản ghi cài đặt $transactionId để khôi phục.")
            val txBackupDir = File(backupsDir, record.transactionId)
            val verifyDir = File(cacheRoot, "verify-restore-${UUID.randomUUID()}").apply { mkdirs() }
            try {
                onStage(InstallStage.RESTORING)
                openSessionFor(record.backend, record.destinationKey).use { session ->
                    var restoredBackups = 0
                    var deletedNew = 0
                    for ((index, item) in record.files.withIndex()) {
                        if (item.existedBefore) {
                            val backupName = checkNotNull(item.backupFileName) {
                                "Thiếu tham chiếu tệp sao lưu cho ${item.relativePath}."
                            }
                            val expectedSha = checkNotNull(item.backupSha256) {
                                "Thiếu SHA-256 sao lưu cho ${item.relativePath}."
                            }
                            val expectedSize = checkNotNull(item.backupSizeBytes) {
                                "Thiếu dung lượng sao lưu cho ${item.relativePath}."
                            }
                            val backupFile = File(txBackupDir, backupName)
                            check(backupFile.isFile && backupFile.length() == expectedSize) {
                                "Tệp sao lưu gốc bị thiếu hoặc sai dung lượng cho ${item.relativePath}."
                            }
                            val (backupActualSha, _) = checksumFile(backupFile)
                            check(backupActualSha == expectedSha) {
                                "Tệp sao lưu gốc bị hỏng checksum tại ${item.relativePath}."
                            }
                            session.writeFromFile(item.relativePath, backupFile, expectedSize)
                            val readback = File(verifyDir, "r-$index.bin")
                            val received = session.readToFile(item.relativePath, readback)
                            val (restoredSha, _) = checksumFile(readback)
                            readback.delete()
                            check(received == expectedSize && restoredSha == expectedSha) {
                                "Xác minh tệp sau khi khôi phục không khớp tại ${item.relativePath}. Bản sao lưu vẫn được giữ."
                            }
                            restoredBackups++
                        } else {
                            if (session.exists(item.relativePath)) {
                                check(session.deleteAndPrune(item.relativePath)) {
                                    "Không thể xóa tệp cài thêm ${item.relativePath}."
                                }
                                check(!session.exists(item.relativePath)) {
                                    "Trình cung cấp chưa xác nhận xóa ${item.relativePath}."
                                }
                                deletedNew++
                            }
                        }
                    }
                    // Preserve backups until post-restore verification completes 100%.
                    removeRecord(record.transactionId)
                    txBackupDir.deleteRecursively()
                    RestoreOutcome(
                        transactionId = record.transactionId,
                        packTitle = record.packTitle,
                        backend = session.backend,
                        executorUid = session.executorUid,
                        restoredBackupCount = restoredBackups,
                        deletedNewFileCount = deletedNew,
                    )
                }
            } finally {
                verifyDir.deleteRecursively()
                onStage(InstallStage.IDLE)
            }
        }
    }

    suspend fun restoreAll(onStage: (InstallStage) -> Unit = {}): List<RestoreOutcome> {
        val ordered = loadInstalledPacks() // newest-first LIFO so overlapping backups unwind accurately
        val results = ArrayList<RestoreOutcome>(ordered.size)
        for (record in ordered) {
            results.add(restoreInstalled(record.transactionId, onStage))
        }
        return results
    }

    private fun rollbackWrittenFiles(
        session: PackageFileSession,
        written: List<InstalledFileRecord>,
        txBackupDir: File,
        verifyDir: File,
    ) {
        for ((idx, item) in written.asReversed().withIndex()) {
            if (item.existedBefore) {
                val backupFile = File(txBackupDir, checkNotNull(item.backupFileName))
                val expectedSize = checkNotNull(item.backupSizeBytes)
                val expectedSha = checkNotNull(item.backupSha256)
                session.writeFromFile(item.relativePath, backupFile, expectedSize)
                val readback = File(verifyDir, "rb-$idx.bin")
                val received = session.readToFile(item.relativePath, readback)
                val (sha, _) = checksumFile(readback)
                readback.delete()
                check(received == expectedSize && sha == expectedSha) {
                    "Hoàn tác không khớp SHA-256 tại ${item.relativePath}."
                }
            } else if (session.exists(item.relativePath)) {
                check(session.deleteAndPrune(item.relativePath)) {
                    "Hoàn tác không xóa được ${item.relativePath}."
                }
            }
        }
    }

    private fun readRecords(): List<InstalledPackRecord> {
        if (!recordsFile.isFile) return emptyList()
        return runCatching {
            gson.fromJson<List<InstalledPackRecord>>(recordsFile.readText(Charsets.UTF_8), listType).orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun upsertRecord(record: InstalledPackRecord) {
        val list = readRecords().filterNot { it.transactionId == record.transactionId }.toMutableList()
        list.add(0, record)
        writeRecords(list)
    }

    private fun removeRecord(transactionId: String) {
        val list = readRecords().filterNot { it.transactionId == transactionId }
        writeRecords(list)
    }

    private fun writeRecords(records: List<InstalledPackRecord>) {
        installerRoot.mkdirs()
        val tmp = File(installerRoot, ".installed-packs-${UUID.randomUUID()}.tmp")
        try {
            tmp.writeText(gson.toJson(records), Charsets.UTF_8)
            if (!tmp.renameTo(recordsFile)) {
                tmp.copyTo(recordsFile, overwrite = true)
                tmp.delete()
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    companion object {
        private val operationLock = Mutex()
        private val LEGACY_UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        internal fun checksumFile(file: File): Pair<String, Long> {
            val md = MessageDigest.getInstance("SHA-256")
            val crc = CRC32()
            file.inputStream().use { input ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                    crc.update(buf, 0, n)
                }
            }
            val shaHex = md.digest().joinToString("") { "%02x".format(it) }
            return shaHex to crc.value
        }

        private fun resolveShizukuPath(config: InstallerConfigStore): String =
            config.shizukuDestinationPath ?: DestinationPolicy.defaultShizukuPath(UUID.randomUUID().toString())
                .also { config.shizukuDestinationPath = it }

        private fun resolveRootPath(config: InstallerConfigStore): String =
            config.rootDestinationPath ?: DestinationPolicy.defaultRootPath(UUID.randomUUID().toString())
                .also { config.rootDestinationPath = it }

        private fun normalizeOverrideDestination(backend: AccessBackend, rawOverride: String): String {
            if ('/' !in rawOverride && LEGACY_UUID_REGEX.matches(rawOverride)) {
                return if (backend == AccessBackend.ROOT) {
                    DestinationPolicy.defaultRootPath(rawOverride)
                } else {
                    DestinationPolicy.defaultShizukuPath(rawOverride)
                }
            }
            return rawOverride
        }

        private suspend fun openAndroidSession(
            app: Context,
            config: InstallerConfigStore,
            shizukuClient: ShizukuPackageClient,
            backend: AccessBackend,
            destinationOverride: String?,
        ): PackageFileSession = when (backend) {
            AccessBackend.SAF -> {
                val tree = destinationOverride ?: config.safTreeUri
                    ?: throw AccessBackendException(
                        AccessErrorCategory.PERMISSION,
                        "Chưa chọn thư mục đích SAF. Hãy chạm \"Chọn thư mục đích SAF\" trước khi cài.",
                    )
                SafPackageFileSession(app, tree, AccessBackend.SAF)
            }
            AccessBackend.SHIZUKU -> {
                val destPath = destinationOverride?.let { normalizeOverrideDestination(AccessBackend.SHIZUKU, it) }
                    ?: resolveShizukuPath(config)
                shizukuClient.openSession(AccessBackend.SHIZUKU, destPath)
            }
            AccessBackend.WIRELESS_ADB -> {
                if (destinationOverride != null) {
                    if (destinationOverride.startsWith("content://")) {
                        SafPackageFileSession(app, destinationOverride, AccessBackend.WIRELESS_ADB)
                    } else {
                        val destPath = normalizeOverrideDestination(AccessBackend.SHIZUKU, destinationOverride)
                        shizukuClient.openSession(AccessBackend.SHIZUKU, destPath)
                    }
                } else {
                    val tree = config.safTreeUri
                    if (tree != null) {
                        SafPackageFileSession(app, tree, AccessBackend.WIRELESS_ADB)
                    } else {
                        throw AccessBackendException(
                            AccessErrorCategory.PERMISSION,
                            "ADB Wi-Fi cần thư mục đích SAF đã cấp quyền (hoặc chuyển sang Shizuku UID 2000). " +
                                "LunarMod không tích hợp máy khách ADB TLS bỏ qua xác thực chứng chỉ.",
                        )
                    }
                }
            }
            AccessBackend.ROOT -> {
                val destPath = destinationOverride?.let { normalizeOverrideDestination(AccessBackend.ROOT, it) }
                    ?: resolveRootPath(config)
                shizukuClient.openSession(AccessBackend.ROOT, destPath)
            }
        }

        private suspend fun probeAndroidDestination(
            app: Context,
            config: InstallerConfigStore,
            shizukuClient: ShizukuPackageClient,
            backend: AccessBackend,
            customRelativePath: String?,
            createIfMissing: Boolean,
        ): DestinationProbeResult = when (backend) {
            AccessBackend.SAF -> {
                val uriStr = config.safTreeUri
                    ?: return DestinationProbeResult(
                        destinationRelPath = customRelativePath.orEmpty(),
                        errorCategory = AccessErrorCategory.PERMISSION,
                        message = "Chưa chọn thư mục đích SAF.",
                    )
                SafDestinationValidator.probeSafDestination(app, uriStr)
            }
            AccessBackend.SHIZUKU -> {
                val target = customRelativePath?.trim()?.takeIf { it.isNotEmpty() } ?: resolveShizukuPath(config)
                shizukuClient.probeDestination(AccessBackend.SHIZUKU, target, createIfMissing)
            }
            AccessBackend.ROOT -> {
                val target = customRelativePath?.trim()?.takeIf { it.isNotEmpty() } ?: resolveRootPath(config)
                shizukuClient.probeDestination(AccessBackend.ROOT, target, createIfMissing)
            }
            AccessBackend.WIRELESS_ADB -> {
                val uriStr = config.safTreeUri
                if (uriStr != null) {
                    SafDestinationValidator.probeSafDestination(app, uriStr)
                } else {
                    DestinationProbeResult(
                        destinationRelPath = customRelativePath.orEmpty(),
                        errorCategory = AccessErrorCategory.PERMISSION,
                        message = "ADB Wi-Fi chưa có thư mục đích SAF đã cấp quyền.",
                    )
                }
            }
        }

        private suspend fun inspectAndroidBackend(
            app: Context,
            config: InstallerConfigStore,
            shizukuClient: ShizukuPackageClient,
            backend: AccessBackend,
        ): BackendStatus {
            val shizukuInstalled = runCatching {
                app.packageManager.getApplicationInfo("moe.shizuku.privileged.api", 0)
            }.isSuccess
            return when (backend) {
                AccessBackend.SAF -> {
                    val uriStr = config.safTreeUri
                    if (uriStr == null) {
                        BackendStatus(
                            backend = AccessBackend.SAF,
                            readiness = BackendReadiness.NEEDS_SETUP,
                            summary = "Chưa chọn thư mục đích",
                            detail = "Chọn 1 thư mục đích được Android SAF cho phép để cài 1 chạm.",
                            controlLayer = ControlLayer.BACKEND_ACCESS,
                            errorCategory = AccessErrorCategory.PERMISSION,
                        )
                    } else {
                        val probe = SafDestinationValidator.probeSafDestination(app, uriStr)
                        if (probe.reachable && probe.readable && probe.writable) {
                            val verHint = probe.detectedResourceVersions.takeIf { it.isNotEmpty() }
                                ?.joinToString(", ")?.let { " · Resources/$it" }.orEmpty()
                            BackendStatus(
                                backend = AccessBackend.SAF,
                                readiness = BackendReadiness.READY,
                                summary = "Sẵn sàng · ${probe.destinationRelPath}$verHint",
                                detail = "Đã lưu quyền đọc/ghi lâu dài qua Android SAF (không cần chọn lại mỗi lần cài).",
                                destinationLabel = probe.destinationRelPath,
                                controlLayer = ControlLayer.NONE,
                                errorCategory = AccessErrorCategory.NONE,
                                probe = probe,
                            )
                        } else {
                            BackendStatus(
                                backend = AccessBackend.SAF,
                                readiness = if (probe.errorCategory == AccessErrorCategory.PERMISSION) {
                                    BackendReadiness.NEEDS_PERMISSION
                                } else {
                                    BackendReadiness.NEEDS_SETUP
                                },
                                summary = "SAF chưa sẵn sàng (${probe.errorCategory.label})",
                                detail = probe.message,
                                destinationLabel = probe.destinationRelPath,
                                controlLayer = probe.controlLayer,
                                errorCategory = probe.errorCategory,
                                probe = probe,
                            )
                        }
                    }
                }

                AccessBackend.SHIZUKU -> {
                    val status = shizukuStatus()
                    val destPath = resolveShizukuPath(config)
                    when (status) {
                        ShizukuStatus.SHELL -> {
                            val probe = shizukuClient.probeDestination(AccessBackend.SHIZUKU, destPath, createIfMissing = true)
                            if (probe.reachable && probe.readable && probe.writable) {
                                val freeMb = probe.usableSpaceBytes / (1024 * 1024)
                                val verHint = probe.detectedResourceVersions.takeIf { it.isNotEmpty() }
                                    ?.joinToString(", ")?.let { " · Resources/$it" }.orEmpty()
                                BackendStatus(
                                    backend = AccessBackend.SHIZUKU,
                                    readiness = BackendReadiness.READY,
                                    summary = "Sẵn sàng · UID 2000 · ${probe.destinationRelPath}$verHint",
                                    detail = "Phiên UserService UID 2000 đã kiểm chứng đọc/ghi thực tế (${probe.existingFileCount} tệp hiện có · trống $freeMb MiB). Dùng lại phiên liên tục không cần bind lại mỗi lần.",
                                    destinationLabel = probe.destinationRelPath,
                                    executorUid = probe.executorUid ?: SHIZUKU_SHELL_UID,
                                    shizukuInstalled = shizukuInstalled,
                                    controlLayer = ControlLayer.NONE,
                                    errorCategory = AccessErrorCategory.NONE,
                                    probe = probe,
                                )
                            } else {
                                BackendStatus(
                                    backend = AccessBackend.SHIZUKU,
                                    readiness = if (probe.errorCategory == AccessErrorCategory.PERMISSION) {
                                        BackendReadiness.NEEDS_PERMISSION
                                    } else {
                                        BackendReadiness.NEEDS_SETUP
                                    },
                                    summary = "Shizuku UID 2000 gặp ${probe.errorCategory.label}",
                                    detail = probe.message,
                                    destinationLabel = destPath,
                                    executorUid = probe.executorUid ?: SHIZUKU_SHELL_UID,
                                    shizukuInstalled = shizukuInstalled,
                                    controlLayer = probe.controlLayer,
                                    errorCategory = probe.errorCategory,
                                    probe = probe,
                                )
                            }
                        }
                        ShizukuStatus.NEEDS_PERMISSION -> BackendStatus(
                            backend = AccessBackend.SHIZUKU,
                            readiness = BackendReadiness.NEEDS_PERMISSION,
                            summary = "Chưa cấp quyền Shizuku",
                            detail = "Bấm \"Cấp quyền Shizuku\" để cho phép LunarMod dùng UserService UID 2000.",
                            destinationLabel = destPath,
                            shizukuInstalled = shizukuInstalled,
                            controlLayer = ControlLayer.BACKEND_ACCESS,
                            errorCategory = AccessErrorCategory.PERMISSION,
                        )
                        ShizukuStatus.DENIED -> BackendStatus(
                            backend = AccessBackend.SHIZUKU,
                            readiness = BackendReadiness.NEEDS_PERMISSION,
                            summary = "Quyền Shizuku đã bị từ chối",
                            detail = "Mở ứng dụng Shizuku → Ứng dụng được cấp phép → bật LunarMod.",
                            destinationLabel = destPath,
                            shizukuInstalled = shizukuInstalled,
                            controlLayer = ControlLayer.BACKEND_ACCESS,
                            errorCategory = AccessErrorCategory.PERMISSION,
                        )
                        ShizukuStatus.ROOT -> BackendStatus(
                            backend = AccessBackend.SHIZUKU,
                            readiness = BackendReadiness.NEEDS_SETUP,
                            summary = "Shizuku đang chạy Root (UID 0)",
                            detail = "Hãy chọn phương thức Root nếu thiết bị thử nghiệm được phép chạy UID 0.",
                            destinationLabel = destPath,
                            executorUid = ROOT_UID,
                            shizukuInstalled = shizukuInstalled,
                            controlLayer = ControlLayer.BACKEND_ACCESS,
                            errorCategory = AccessErrorCategory.PERMISSION,
                        )
                        ShizukuStatus.UNSUPPORTED -> BackendStatus(
                            backend = AccessBackend.SHIZUKU,
                            readiness = BackendReadiness.UNAVAILABLE,
                            summary = "Shizuku quá cũ",
                            detail = "Cần Shizuku phiên bản 13 trở lên.",
                            shizukuInstalled = shizukuInstalled,
                            controlLayer = ControlLayer.INTERNAL_POLICY,
                            errorCategory = AccessErrorCategory.IMPLEMENTATION,
                        )
                        ShizukuStatus.OFFLINE -> BackendStatus(
                            backend = AccessBackend.SHIZUKU,
                            readiness = BackendReadiness.NEEDS_SETUP,
                            summary = if (shizukuInstalled) "Shizuku chưa khởi động" else "Chưa cài Shizuku",
                            detail = if (shizukuInstalled) "Mở Shizuku và khởi động bằng Gỡ lỗi không dây (Wireless Debugging)."
                            else "Cài Shizuku rồi khởi động bằng Gỡ lỗi không dây (Android 11+).",
                            destinationLabel = destPath,
                            shizukuInstalled = shizukuInstalled,
                            controlLayer = ControlLayer.BACKEND_ACCESS,
                            errorCategory = AccessErrorCategory.PERMISSION,
                        )
                    }
                }

                AccessBackend.WIRELESS_ADB -> {
                    val snap = WirelessAdbDiscovery.inspect(app)
                    val hasSafDest = config.safTreeUri?.let { uriStr ->
                        val uri = uriStr.toUri()
                        app.contentResolver.persistedUriPermissions.any {
                            it.uri == uri && it.isReadPermission && it.isWritePermission
                        }
                    } == true
                    val destLabel = config.safTreeUri?.let { SafDestinationValidator.readableLabel(it.toUri()) }
                    val endpoint = snap.connectEndpoint ?: snap.pairingEndpoint
                    val debugSummary = buildString {
                        append(if (snap.wifiDebuggingEnabled == true) "Gỡ lỗi Wi-Fi: Bật" else if (snap.wifiDebuggingEnabled == false) "Gỡ lỗi Wi-Fi: Tắt" else "Gỡ lỗi Wi-Fi: Không rõ")
                        append(" · USB: ${if (snap.usbDebuggingEnabled) "Bật" else "Tắt"}")
                        if (endpoint != null) append(" · $endpoint")
                    }
                    val isDebug = BuildConfig.DEBUG
                    val readiness = when {
                        !isDebug -> BackendReadiness.UNAVAILABLE
                        snap.wifiDebuggingEnabled == true && hasSafDest -> BackendReadiness.READY
                        else -> BackendReadiness.NEEDS_SETUP
                    }
                    val detail = when {
                        !isDebug -> "Cầu lệnh ADB trực tiếp chỉ mở trong bản debug (yêu cầu quyền hệ thống DUMP). Hãy dùng Shizuku UID 2000 hoặc SAF."
                        snap.wifiDebuggingEnabled != true ->
                            "Bật Gỡ lỗi không dây trong Tùy chọn nhà phát triển; hoặc khởi động Shizuku qua Wireless ADB để cài 1 chạm trực tiếp trên máy."
                        !hasSafDest ->
                            "Đã phát hiện Gỡ lỗi Wi-Fi${endpoint?.let { " ($it)" } ?: ""}. Chọn thêm thư mục đích SAF để nhận lệnh cài từ ADB, hoặc chuyển sang Shizuku UID 2000."
                        else ->
                            "Sẵn sàng nhận lệnh cài/xác minh/khôi phục qua Wireless ADB vào $destLabel. Máy khách ADB TLS nội bộ được tạm hoãn do Shizuku UID 2000 đã đáp ứng truy cập hợp lệ mà không cần TrustManager bỏ qua chứng chỉ."
                    }
                    BackendStatus(
                        backend = AccessBackend.WIRELESS_ADB,
                        readiness = readiness,
                        summary = debugSummary,
                        detail = detail,
                        destinationLabel = destLabel,
                        discoveredAdbEndpoint = endpoint,
                        controlLayer = if (readiness == BackendReadiness.READY) ControlLayer.NONE else ControlLayer.BACKEND_ACCESS,
                        errorCategory = if (readiness == BackendReadiness.READY) AccessErrorCategory.NONE else AccessErrorCategory.PERMISSION,
                    )
                }

                AccessBackend.ROOT -> {
                    val status = shizukuStatus()
                    val destPath = config.rootDestinationPath ?: "Download/${ROOT_WORKSPACE_PREFIX}<tự tạo>"
                    when (status) {
                        ShizukuStatus.ROOT -> {
                            val resolved = resolveRootPath(config)
                            val probe = shizukuClient.probeDestination(AccessBackend.ROOT, resolved, createIfMissing = true)
                            if (probe.reachable && probe.readable && probe.writable) {
                                BackendStatus(
                                    backend = AccessBackend.ROOT,
                                    readiness = BackendReadiness.READY,
                                    summary = "Sẵn sàng · Dịch vụ Root được cấp quyền (UID 0) · ${probe.destinationRelPath}",
                                    detail = "Chỉ thao tác trong ${probe.destinationRelPath} theo phạm vi đích người dùng cấp quyền. Không tự chiếm root.",
                                    destinationLabel = probe.destinationRelPath,
                                    executorUid = probe.executorUid ?: ROOT_UID,
                                    shizukuInstalled = shizukuInstalled,
                                    controlLayer = ControlLayer.NONE,
                                    errorCategory = AccessErrorCategory.NONE,
                                    probe = probe,
                                )
                            } else {
                                BackendStatus(
                                    backend = AccessBackend.ROOT,
                                    readiness = BackendReadiness.NEEDS_SETUP,
                                    summary = "Root UID 0 gặp ${probe.errorCategory.label}",
                                    detail = probe.message,
                                    destinationLabel = resolved,
                                    executorUid = probe.executorUid ?: ROOT_UID,
                                    shizukuInstalled = shizukuInstalled,
                                    controlLayer = probe.controlLayer,
                                    errorCategory = probe.errorCategory,
                                    probe = probe,
                                )
                            }
                        }
                        ShizukuStatus.SHELL -> BackendStatus(
                            backend = AccessBackend.ROOT,
                            readiness = BackendReadiness.UNAVAILABLE,
                            summary = "Root chưa sẵn sàng (Shizuku đang chạy UID 2000)",
                            detail = "Thiết bị này chưa có dịch vụ Shizuku Root (UID 0) do người dùng khởi động. Không tự nâng quyền.",
                            destinationLabel = destPath,
                            executorUid = SHIZUKU_SHELL_UID,
                            shizukuInstalled = shizukuInstalled,
                            controlLayer = ControlLayer.BACKEND_ACCESS,
                            errorCategory = AccessErrorCategory.PERMISSION,
                        )
                        ShizukuStatus.NEEDS_PERMISSION -> BackendStatus(
                            backend = AccessBackend.ROOT,
                            readiness = BackendReadiness.NEEDS_PERMISSION,
                            summary = "Chưa cấp quyền dịch vụ Shizuku",
                            detail = "Cấp quyền Shizuku (khi đang chạy bằng Root trên thiết bị được phép).",
                            destinationLabel = destPath,
                            shizukuInstalled = shizukuInstalled,
                            controlLayer = ControlLayer.BACKEND_ACCESS,
                            errorCategory = AccessErrorCategory.PERMISSION,
                        )
                        else -> BackendStatus(
                            backend = AccessBackend.ROOT,
                            readiness = BackendReadiness.UNAVAILABLE,
                            summary = "Root chưa sẵn sàng",
                            detail = "Chỉ dùng khi người dùng chủ động cấp quyền Root qua Shizuku (UID 0).",
                            destinationLabel = destPath,
                            shizukuInstalled = shizukuInstalled,
                            controlLayer = ControlLayer.BACKEND_ACCESS,
                            errorCategory = AccessErrorCategory.PERMISSION,
                        )
                    }
                }
            }
        }
    }
}
