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
    var safTreeUri: String?
    var shizukuWorkspaceId: String?
    var rootWorkspaceId: String?
}

private class SharedPrefsInstallerConfig(context: Context) : InstallerConfigStore {
    private val prefs = context.applicationContext.getSharedPreferences("lunarmod-unified-installer", Context.MODE_PRIVATE)

    override var preferredBackend: AccessBackend
        get() = AccessBackend.entries.firstOrNull { it.name == prefs.getString("preferred-backend", null) }
            ?: AccessBackend.SAF
        set(value) {
            prefs.edit().putString("preferred-backend", value.name).apply()
        }

    override var safTreeUri: String?
        get() = prefs.getString("saf-tree-uri", null)
        set(value) {
            val editor = prefs.edit()
            if (value == null) editor.remove("saf-tree-uri") else editor.putString("saf-tree-uri", value)
            check(editor.commit()) { "Không lưu được thư mục đích SAF." }
        }

    override var shizukuWorkspaceId: String?
        get() = prefs.getString("shizuku-workspace-id", null)
        set(value) {
            val editor = prefs.edit()
            if (value == null) editor.remove("shizuku-workspace-id") else editor.putString("shizuku-workspace-id", value)
            check(editor.commit()) { "Không lưu được vùng làm việc Shizuku." }
        }

    override var rootWorkspaceId: String?
        get() = prefs.getString("root-workspace-id", null)
        set(value) {
            val editor = prefs.edit()
            if (value == null) editor.remove("root-workspace-id") else editor.putString("root-workspace-id", value)
            check(editor.commit()) { "Không lưu được vùng làm việc Root." }
        }
}

/**
 * Unified multi-backend package installer for LunarMod.
 * Orchestrates: validate -> resolve permitted destination -> backup originals -> atomic install ->
 * readback CRC32/SHA-256 verification -> automatic rollback on failure -> post-verified restore.
 */
class UnifiedPackageInstaller internal constructor(
    private val installerRoot: File,
    private val cacheRoot: File,
    private val config: InstallerConfigStore,
    private val stageVaultPayload: (VaultPackEntry, File) -> List<VerifiedModFile>,
    private val openSessionFor: suspend (AccessBackend, String?) -> PackageFileSession,
    private val inspectBackendImpl: suspend (AccessBackend) -> BackendStatus,
    private val persistSafGrant: ((Uri) -> String)? = null,
) {
    constructor(context: Context, repository: ModHubRepository) : this(
        installerRoot = File(context.applicationContext.filesDir, "lunarmod-installer"),
        cacheRoot = File(context.applicationContext.cacheDir, "lunarmod-installer-stage"),
        config = SharedPrefsInstallerConfig(context.applicationContext),
        stageVaultPayload = { entry, dest -> repository.stageVaultPayload(entry, dest) },
        openSessionFor = { backend, destinationOverride ->
            openAndroidSession(context.applicationContext, SharedPrefsInstallerConfig(context.applicationContext), backend, destinationOverride)
        },
        inspectBackendImpl = { backend ->
            inspectAndroidBackend(context.applicationContext, SharedPrefsInstallerConfig(context.applicationContext), backend)
        },
        persistSafGrant = { tree ->
            val app = context.applicationContext
            SafDestinationValidator.validateAndExtractRootId(tree)
            app.contentResolver.takePersistableUriPermission(tree, SafPackageFileSession.GRANT_MODES)
            val granted = app.contentResolver.persistedUriPermissions.any {
                it.uri == tree && it.isReadPermission && it.isWritePermission
            }
            check(granted) { "Thư mục đích SAF cần cả quyền đọc và ghi." }
            SafDestinationValidator.readableLabel(tree)
        },
    )

    private val backupsDir: File get() = File(installerRoot, "backups")
    private val recordsFile: File get() = File(installerRoot, "installed-packs.json")
    private val gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
    private val listType = object : TypeToken<List<InstalledPackRecord>>() {}.type

    var preferredBackend: AccessBackend
        get() = config.preferredBackend
        set(value) {
            config.preferredBackend = value
        }

    fun selectSafDestination(tree: Uri): String {
        val label = checkNotNull(persistSafGrant) { "Không hỗ trợ cấp quyền SAF trong môi trường này." }.invoke(tree)
        config.safTreeUri = tree.toString()
        return label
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

    suspend fun install(
        pack: VaultPackEntry,
        backendOverride: AccessBackend? = null,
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
                onStage(InstallStage.VALIDATING)
                val stagedFiles = stageVaultPayload(pack, stageDir)
                check(stagedFiles.isNotEmpty()) { "Gói không chứa tệp tài nguyên hợp lệ." }

                openSessionFor(backend, null).use { session ->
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
                        resourceVersion = pack.resourceVersion,
                        heroIds = pack.heroIds,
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
                        InstallOutcome(completed, backedUpCount, createdCount)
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

        private suspend fun openAndroidSession(
            app: Context,
            config: InstallerConfigStore,
            backend: AccessBackend,
            destinationOverride: String?,
        ): PackageFileSession = when (backend) {
            AccessBackend.SAF -> {
                val tree = destinationOverride ?: config.safTreeUri
                    ?: error("Chưa chọn thư mục đích SAF. Hãy chạm \"Chọn thư mục đích\" trước khi cài.")
                SafPackageFileSession(app, tree, AccessBackend.SAF)
            }
            AccessBackend.SHIZUKU -> {
                val workspaceId = destinationOverride ?: config.shizukuWorkspaceId
                    ?: UUID.randomUUID().toString().also { config.shizukuWorkspaceId = it }
                ShizukuPackageClient(app).openSession(AccessBackend.SHIZUKU, workspaceId)
            }
            AccessBackend.WIRELESS_ADB -> {
                if (destinationOverride != null) {
                    // Restoring/verifying a Wireless ADB transaction: either SAF tree or Shizuku UID 2000 workspace.
                    if (destinationOverride.startsWith("content://")) {
                        SafPackageFileSession(app, destinationOverride, AccessBackend.WIRELESS_ADB)
                    } else {
                        ShizukuPackageClient(app).openSession(AccessBackend.SHIZUKU, destinationOverride)
                    }
                } else {
                    val tree = config.safTreeUri
                    if (tree != null) {
                        SafPackageFileSession(app, tree, AccessBackend.WIRELESS_ADB)
                    } else {
                        error(
                            "ADB Wi-Fi cần thư mục đích SAF đã cấp quyền (hoặc chạy lệnh ADB từ máy tính, hoặc chuyển sang Shizuku UID 2000). " +
                                "LunarMod không tích hợp máy khách ADB TLS bỏ qua xác thực chứng chỉ.",
                        )
                    }
                }
            }
            AccessBackend.ROOT -> {
                val workspaceId = destinationOverride ?: config.rootWorkspaceId
                    ?: UUID.randomUUID().toString().also { config.rootWorkspaceId = it }
                ShizukuPackageClient(app).openSession(AccessBackend.ROOT, workspaceId)
            }
        }

        private suspend fun inspectAndroidBackend(
            app: Context,
            config: InstallerConfigStore,
            backend: AccessBackend,
        ): BackendStatus {
            val shizukuInstalled = runCatching {
                app.packageManager.getApplicationInfo("moe.shizuku.privileged.api", 0)
            }.isSuccess
            return when (backend) {
                AccessBackend.SAF -> {
                    val uriStr = config.safTreeUri
                    val uri = uriStr?.toUri()
                    val granted = uri != null && app.contentResolver.persistedUriPermissions.any {
                        it.uri == uri && it.isReadPermission && it.isWritePermission
                    }
                    if (granted && uri != null) {
                        val label = SafDestinationValidator.readableLabel(uri)
                        BackendStatus(
                            backend = AccessBackend.SAF,
                            readiness = BackendReadiness.READY,
                            summary = "Sẵn sàng · $label",
                            detail = "Đã lưu quyền đọc/ghi lâu dài qua Android SAF (không cần chọn lại mỗi lần cài).",
                            destinationLabel = label,
                        )
                    } else {
                        BackendStatus(
                            backend = AccessBackend.SAF,
                            readiness = BackendReadiness.NEEDS_SETUP,
                            summary = "Chưa chọn thư mục đích",
                            detail = "Chọn 1 thư mục chia sẻ trong Download hoặc Documents để cài 1 chạm.",
                        )
                    }
                }

                AccessBackend.SHIZUKU -> {
                    val status = shizukuStatus()
                    val wsLabel = config.shizukuWorkspaceId?.let { "Download/$SHIZUKU_WORKSPACE_PREFIX${it.take(8)}…" }
                        ?: "Download/${SHIZUKU_WORKSPACE_PREFIX}<tự tạo>"
                    when (status) {
                        ShizukuStatus.SHELL -> BackendStatus(
                            backend = AccessBackend.SHIZUKU,
                            readiness = BackendReadiness.READY,
                            summary = "Sẵn sàng · Shizuku ADB (UID 2000)",
                            detail = "UserService đọc/ghi trực tiếp qua FD trong $wsLabel (không giới hạn 1 MiB Binder).",
                            destinationLabel = wsLabel,
                            executorUid = SHIZUKU_SHELL_UID,
                            shizukuInstalled = shizukuInstalled,
                        )
                        ShizukuStatus.NEEDS_PERMISSION -> BackendStatus(
                            backend = AccessBackend.SHIZUKU,
                            readiness = BackendReadiness.NEEDS_PERMISSION,
                            summary = "Chưa cấp quyền Shizuku",
                            detail = "Bấm \"Cấp quyền Shizuku\" để cho phép LunarMod dùng UserService UID 2000.",
                            shizukuInstalled = shizukuInstalled,
                        )
                        ShizukuStatus.DENIED -> BackendStatus(
                            backend = AccessBackend.SHIZUKU,
                            readiness = BackendReadiness.NEEDS_PERMISSION,
                            summary = "Quyền Shizuku đã bị từ chối",
                            detail = "Mở ứng dụng Shizuku → Ứng dụng được cấp phép → bật LunarMod.",
                            shizukuInstalled = shizukuInstalled,
                        )
                        ShizukuStatus.ROOT -> BackendStatus(
                            backend = AccessBackend.SHIZUKU,
                            readiness = BackendReadiness.NEEDS_SETUP,
                            summary = "Shizuku đang chạy Root (UID 0)",
                            detail = "Hãy chọn phương thức Root nếu thiết bị thử nghiệm được phép chạy UID 0.",
                            executorUid = ROOT_UID,
                            shizukuInstalled = shizukuInstalled,
                        )
                        ShizukuStatus.UNSUPPORTED -> BackendStatus(
                            backend = AccessBackend.SHIZUKU,
                            readiness = BackendReadiness.UNAVAILABLE,
                            summary = "Shizuku quá cũ",
                            detail = "Cần Shizuku phiên bản 13 trở lên.",
                            shizukuInstalled = shizukuInstalled,
                        )
                        ShizukuStatus.OFFLINE -> BackendStatus(
                            backend = AccessBackend.SHIZUKU,
                            readiness = BackendReadiness.NEEDS_SETUP,
                            summary = if (shizukuInstalled) "Shizuku chưa khởi động" else "Chưa cài Shizuku",
                            detail = if (shizukuInstalled) "Mở Shizuku và khởi động bằng Gỡ lỗi không dây (Wireless Debugging)."
                            else "Cài Shizuku rồi khởi động bằng Gỡ lỗi không dây (Android 11+).",
                            shizukuInstalled = shizukuInstalled,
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
                        !isDebug -> "Cầu lệnh ADB trực tiếp chỉ mở trong bản debug (yêu cầu quyền hệ thống DUMP)."
                        snap.wifiDebuggingEnabled != true ->
                            "Bật Gỡ lỗi không dây trong Tùy chọn nhà phát triển; hoặc khởi động Shizuku qua Wireless ADB để cài trực tiếp trên máy."
                        !hasSafDest ->
                            "Đã phát hiện Gỡ lỗi Wi-Fi${endpoint?.let { " ($it)" } ?: ""}. Chọn thêm thư mục đích SAF để nhận lệnh cài từ ADB."
                        else ->
                            "Sẵn sàng nhận lệnh cài/xác minh/khôi phục qua Wireless ADB vào $destLabel (máy khách ADB TLS tự ghép đôi nội bộ chưa bật do cần SPAKE2 native + chứng chỉ ghim an toàn)."
                    }
                    BackendStatus(
                        backend = AccessBackend.WIRELESS_ADB,
                        readiness = readiness,
                        summary = debugSummary,
                        detail = detail,
                        destinationLabel = destLabel,
                        discoveredAdbEndpoint = endpoint,
                    )
                }

                AccessBackend.ROOT -> {
                    val status = shizukuStatus()
                    val wsLabel = config.rootWorkspaceId?.let { "Download/$ROOT_WORKSPACE_PREFIX${it.take(8)}…" }
                        ?: "Download/${ROOT_WORKSPACE_PREFIX}<tự tạo>"
                    when (status) {
                        ShizukuStatus.ROOT -> BackendStatus(
                            backend = AccessBackend.ROOT,
                            readiness = BackendReadiness.READY,
                            summary = "Sẵn sàng · Dịch vụ Root được cấp quyền (UID 0)",
                            detail = "Chỉ thao tác trong $wsLabel trên thiết bị thử nghiệm được phép. Không tự chiếm root.",
                            destinationLabel = wsLabel,
                            executorUid = ROOT_UID,
                            shizukuInstalled = shizukuInstalled,
                        )
                        ShizukuStatus.SHELL -> BackendStatus(
                            backend = AccessBackend.ROOT,
                            readiness = BackendReadiness.UNAVAILABLE,
                            summary = "Root chưa sẵn sàng (Shizuku đang chạy UID 2000)",
                            detail = "Thiết bị này chưa có dịch vụ Shizuku Root (UID 0) do người dùng khởi động. Không tự nâng quyền.",
                            executorUid = SHIZUKU_SHELL_UID,
                            shizukuInstalled = shizukuInstalled,
                        )
                        ShizukuStatus.NEEDS_PERMISSION -> BackendStatus(
                            backend = AccessBackend.ROOT,
                            readiness = BackendReadiness.NEEDS_PERMISSION,
                            summary = "Chưa cấp quyền dịch vụ Shizuku",
                            detail = "Cấp quyền Shizuku (khi đang chạy bằng Root trên thiết bị thử nghiệm được phép).",
                            shizukuInstalled = shizukuInstalled,
                        )
                        else -> BackendStatus(
                            backend = AccessBackend.ROOT,
                            readiness = BackendReadiness.UNAVAILABLE,
                            summary = "Root chưa sẵn sàng",
                            detail = "Chỉ dùng trên thiết bị thử nghiệm có Root được người dùng chủ động khởi động qua Shizuku (UID 0).",
                            shizukuInstalled = shizukuInstalled,
                        )
                    }
                }
            }
        }
    }
}
