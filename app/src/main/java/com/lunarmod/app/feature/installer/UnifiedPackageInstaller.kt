package com.lunarmod.app.feature.installer

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import com.google.gson.GsonBuilder
import com.google.gson.Strictness
import com.google.gson.reflect.TypeToken
import com.lunarmod.app.BuildConfig
import com.lunarmod.app.data.ModHubRepository
import com.lunarmod.app.data.VaultPackEntry
import com.lunarmod.app.feature.fileaccess.ROOT_UID
import com.lunarmod.app.feature.fileaccess.SHIZUKU_SHELL_UID
import com.lunarmod.app.feature.fileaccess.ShizukuStatus
import com.lunarmod.app.feature.fileaccess.shizukuStatus
import com.lunarmod.resourcekit.ModPackagePaths
import com.lunarmod.resourcekit.OverlayDependencyInspector
import com.lunarmod.resourcekit.OverlayReferenceKind
import com.lunarmod.resourcekit.VerifiedModFile
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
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

internal enum class SessionAccessMode(val createIfMissing: Boolean, val requireWrite: Boolean) {
    READ_ONLY(createIfMissing = false, requireWrite = false),
    READ_WRITE_EXISTING(createIfMissing = false, requireWrite = true),
    READ_WRITE_CREATE(createIfMissing = true, requireWrite = true),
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
            return DestinationPolicy.legacyShizukuPath(legacyId)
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
            return DestinationPolicy.legacyRootPath(legacyId)
        }
        set(value) {
            val editor = prefs.edit()
            if (value == null) editor.remove("root-dest-path") else editor.putString("root-dest-path", value)
            check(editor.commit()) { "Không lưu được thư mục đích Root." }
        }
}

/**
 * Unified multi-backend package installer for LunarMod.
 * Orchestrates: pre-transaction access verification -> compatibility check -> validate ->
 * resolve user-authorized destination -> backup originals -> atomic install ->
 * readback CRC32/SHA-256 verification -> automatic rollback on failure -> post-verified restore.
 */
class UnifiedPackageInstaller internal constructor(
    private val installerRoot: File,
    private val cacheRoot: File,
    private val config: InstallerConfigStore,
    private val stageVaultPayload: (VaultPackEntry, File) -> List<VerifiedModFile>,
    private val resolveVaultArchive: ((VaultPackEntry) -> File)? = null,
    private val openSessionFor: suspend (AccessBackend, String?, SessionAccessMode) -> PackageFileSession,
    private val inspectBackendImpl: suspend (AccessBackend) -> BackendStatus,
    private val probeBackendImpl: (suspend (AccessBackend, String?, Boolean, Boolean) -> DestinationProbeResult)? = null,
    private val persistSafGrant: ((Uri) -> String)? = null,
    private val safLabelProvider: (String) -> String = { it },
    private val safSharedPathProvider: () -> String? = { null },
    private val primarySafPathProvider: (String) -> String? = { null },
    private val gameTarget: GameResourceTarget = GameResourceTarget(),
    private val loadDictionary: suspend () -> ByteArray? = { null },
) {
    private constructor(
        app: Context,
        repository: ModHubRepository,
        prefsConfig: SharedPrefsInstallerConfig,
        shizukuClient: ShizukuPackageClient,
        destinationManager: AuthorizedDestinationManager,
    ) : this(
        installerRoot = File(app.filesDir, "lunarmod-installer"),
        cacheRoot = File(app.cacheDir, "lunarmod-installer-stage"),
        config = prefsConfig,
        stageVaultPayload = { entry, dest -> repository.stageVaultPayload(entry, dest) },
        resolveVaultArchive = { entry -> repository.vaultArchiveFile(entry) },
        openSessionFor = { backend, destinationOverride, mode ->
            openAndroidSession(app, destinationManager, shizukuClient, backend, destinationOverride, mode)
        },
        inspectBackendImpl = { backend ->
            inspectAndroidBackend(app, destinationManager, shizukuClient, backend)
        },
        probeBackendImpl = { backend, customPath, createIfMissing, verifyWrite ->
            probeAndroidDestination(app, destinationManager, shizukuClient, backend, customPath, createIfMissing, verifyWrite)
        },
        persistSafGrant = { tree ->
            SafDestinationValidator.validateAndExtractRootId(tree)
            app.contentResolver.takePersistableUriPermission(tree, SafPackageFileSession.GRANT_MODES)
            val granted = app.contentResolver.persistedUriPermissions.any {
                it.uri == tree && it.isReadPermission && it.isWritePermission
            }
            if (!granted) {
                throw AccessBackendException(
                    AccessErrorCategory.PERMISSION,
                    "Thư mục đích SAF cần cả quyền đọc và ghi.",
                    ControlLayer.BACKEND_ACCESS,
                )
            }
            SafDestinationValidator.readableLabel(tree)
        },
        safLabelProvider = { uriStr -> SafDestinationValidator.readableLabel(uriStr.toUri()) },
        safSharedPathProvider = {
            prefsConfig.safTreeUri?.let { uriStr ->
                SafDestinationValidator.toSharedRelativePath(uriStr.toUri())
            }
        },
        primarySafPathProvider = { SafDestinationValidator.toSharedRelativePath(it.toUri()) },
        gameTarget = GameResourceTarget.forDevice(app),
        loadDictionary = { repository.loadOptionalDictionary()?.second },
    )

    constructor(context: Context, repository: ModHubRepository) : this(
        app = context.applicationContext,
        repository = repository,
        prefsConfig = SharedPrefsInstallerConfig(context.applicationContext),
        shizukuClient = ShizukuPackageClient(context.applicationContext),
        destinationManager = AuthorizedDestinationManager(
            config = SharedPrefsInstallerConfig(context.applicationContext),
            safLabelProvider = { uriStr -> SafDestinationValidator.readableLabel(uriStr.toUri()) },
            safSharedPathProvider = {
                SharedPrefsInstallerConfig(context.applicationContext).safTreeUri?.let { uriStr ->
                    SafDestinationValidator.toSharedRelativePath(uriStr.toUri())
                }
            },
        ),
    )

    private val destinations = AuthorizedDestinationManager(
        config = config,
        safLabelProvider = safLabelProvider,
        safSharedPathProvider = safSharedPathProvider,
    )
    private val backupsDir: File get() = File(installerRoot, "backups")
    private val recordsFile: File get() = File(installerRoot, "installed-packs.json")
    private val gson = GsonBuilder().setStrictness(Strictness.STRICT).setPrettyPrinting().disableHtmlEscaping().create()
    private val listType = object : TypeToken<List<InstalledPackRecord>>() {}.type

    var preferredBackend: AccessBackend
        get() = config.preferredBackend
        set(value) {
            config.preferredBackend = value
            config.userSelectedBackend = true
        }

    fun authorizedDestination(backend: AccessBackend): AuthorizedDestination? = destinations.resolve(backend)

    val currentShizukuDestination: String
        get() = destinations.resolve(AccessBackend.SHIZUKU)?.displayPath.orEmpty()

    val currentRootDestination: String
        get() = destinations.resolve(AccessBackend.ROOT)?.displayPath.orEmpty()

    fun canSyncSafTo(backend: AccessBackend): String? = destinations.canSyncSafTo(backend)

    fun canSyncSafToShizuku(): String? = canSyncSafTo(AccessBackend.SHIZUKU)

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
        verifyWrite: Boolean = true,
    ): DestinationProbeResult = withContext(Dispatchers.IO) {
        val prober = probeBackendImpl ?: return@withContext DestinationProbeResult(
            destinationRelPath = customRelativePath.orEmpty(),
            controlLayer = ControlLayer.INTERNAL_POLICY,
            errorCategory = AccessErrorCategory.IMPLEMENTATION,
            message = "Không hỗ trợ kiểm tra truy cập trực tiếp trong môi trường thử nghiệm này.",
        )
        prober(backend, customRelativePath, createIfMissing, verifyWrite)
    }

    suspend fun setDestination(
        backend: AccessBackend,
        rawRelativePath: String,
        createIfMissing: Boolean = true,
    ): DestinationProbeResult = withContext(Dispatchers.IO) {
        if (backend != AccessBackend.SHIZUKU && backend != AccessBackend.ROOT) {
            throw AccessBackendException(
                category = AccessErrorCategory.IMPLEMENTATION,
                message = "Backend ${backend.displayName} sử dụng thư mục đích cấp qua Android SAF.",
                controlLayer = ControlLayer.INTERNAL_POLICY,
            )
        }
        val normalized = DestinationPolicy.validateRelativeDestination(rawRelativePath)
        val gameScope = GameResourceTarget.ownsDestination(normalized)
        val probe = probeDestination(backend, normalized, createIfMissing && !gameScope, verifyWrite = !gameScope)
        if (!probe.reachable || !probe.readable || (!gameScope && !probe.writable)) {
            val category = probe.errorCategory.takeIf { it != AccessErrorCategory.NONE } ?: AccessErrorCategory.FILESYSTEM
            val layer = probe.controlLayer.takeIf { it != ControlLayer.NONE } ?: category.defaultLayer
            throw AccessBackendException(
                category = category,
                message = probe.message.ifBlank { "Không thể đọc/ghi tại $normalized qua ${backend.displayName}." },
                controlLayer = layer,
                errno = probe.errno,
            )
        }
        destinations.saveDirectDestination(backend, probe.destinationRelPath)
        probe
    }

    suspend fun setShizukuDestination(
        rawRelativePath: String,
        createIfMissing: Boolean = true,
    ): DestinationProbeResult = setDestination(AccessBackend.SHIZUKU, rawRelativePath, createIfMissing)

    suspend fun setRootDestination(
        rawRelativePath: String,
        createIfMissing: Boolean = true,
    ): DestinationProbeResult = setDestination(AccessBackend.ROOT, rawRelativePath, createIfMissing)

    suspend fun useSafFolderForBackend(backend: AccessBackend): DestinationProbeResult {
        val safRel = safSharedPathProvider()?.takeIf { it.isNotBlank() }
            ?: throw AccessBackendException(
                category = AccessErrorCategory.POLICY_DENIED,
                message = "Chưa có thư mục SAF hợp lệ trên bộ nhớ chia sẻ để đồng bộ sang ${backend.displayName}.",
                controlLayer = ControlLayer.INTERNAL_POLICY,
            )
        return setDestination(backend, safRel, createIfMissing = false)
    }

    suspend fun useSafFolderForShizuku(): DestinationProbeResult = useSafFolderForBackend(AccessBackend.SHIZUKU)

    suspend fun inspectAllBackends(): Map<AccessBackend, BackendStatus> = withContext(Dispatchers.IO) {
        AccessBackend.entries.associateWith { inspectBackendImpl(it) }
    }

    suspend fun inspectBackend(backend: AccessBackend): BackendStatus = withContext(Dispatchers.IO) {
        inspectBackendImpl(backend)
    }

    suspend fun loadInstalledPacks(): List<InstalledPackRecord> = withContext(Dispatchers.IO) {
        readRecords().sortedByDescending { it.installedAtEpochMs }
    }

    internal suspend fun inspectGameResources(backend: AccessBackend): GameResourceInventory = withContext(Dispatchers.IO) {
        try {
            openGameReadSession(backend).use { gameTarget.inventory(backend, it, cacheRoot) }
        } catch (failure: AccessBackendException) {
            gameTarget.inventory(backend, null, cacheRoot, failure)
        }
    }

    suspend fun checkCompatibility(
        pack: VaultPackEntry,
        backendOverride: AccessBackend? = null,
        targetGameVersion: String? = null,
        gameTargetOnly: Boolean = false,
        dictionaryOverride: ByteArray? = null,
        targetSkinId: Int? = null,
    ): PackageCompatibilityReport = withContext(Dispatchers.IO) {
        val archive = resolveVaultArchive?.invoke(pack)
            ?: error("Không tìm thấy tệp lưu trữ gốc của gói ${pack.title} để kiểm tra tương thích.")
        val backend = backendOverride ?: config.preferredBackend
        val activeInstalled = readRecords()
        val selectedScope = destinations.resolve(backend)?.scopeKey
        val scope = if (gameTargetOnly && backend != AccessBackend.SAF) GameResourceTarget.RESOURCE_ROOT else selectedScope
        val gameScope = gameScope(scope)
        var accessFailure: AccessBackendException? = null
        val session = try {
            if (gameTargetOnly) openGameReadSession(backend)
            else if (scope != null) {
                openSessionFor(backend, scope, SessionAccessMode.READ_ONLY)
            } else null
        } catch (failure: AccessBackendException) {
            accessFailure = failure
            null
        }
        session.use {
            val report = PackageCompatibilityChecker.check(
                archiveFile = archive,
                vaultPack = pack,
                targetGameVersion = targetGameVersion,
                activeInstalled = activeInstalled,
                session = session,
                backupRoot = backupsDir,
            )
            if (gameScope == null && !gameTargetOnly) return@withContext report
            val assessed = gameTarget.assess(
                report, gameScope ?: GameResourceTarget.RESOURCE_ROOT, session, cacheRoot, backend, accessFailure,
            )
            if (session == null || !report.packageVerified) return@withContext assessed
            val skinIds = (pack.skinMappings.map { it.targetSkinId } + listOfNotNull(targetSkinId)).toSet()
            try {
                val dependencies = OverlayDependencyInspector.inspect(
                    archive, report.payloadPaths, report.detectedVersion, dictionaryOverride ?: loadDictionary(), skinIds,
                ) { path ->
                    GameResourceTarget.readResourceFile(session, path, cacheRoot, OverlayDependencyInspector.MAX_METADATA_BYTES)
                }
                val bankLabels = (dependencies.stockAudioReferences + dependencies.introducedReferences)
                    .filter { it.kind == OverlayReferenceKind.AUDIO_BANK }.map { it.key }.distinct()
                val bankLocations = gameTarget.findAudioBanks(
                    session, report.detectedVersion, assessed.gameInventory?.extraDirectories.orEmpty(), bankLabels,
                )
                val dependencyItem = CompatibilityCheckItem(
                    id = "GAME_REFERENCE_ANALYSIS",
                    title = "Tham chiếu tài nguyên",
                    severity = CompatibilitySeverity.WARNING,
                    summary = "Đã đối chiếu ${dependencies.comparedFiles.size} tệp cấu hình. " +
                        "${dependencies.introducedReferences.size} khóa mới, ${dependencies.retargetedReferences.size} khóa đổi vị trí. " +
                        "Cần đối chiếu object và bank vật lý cho các khóa liên quan.",
                    details = dependencies.issues,
                )
                assessed.copy(
                    checks = assessed.checks + dependencyItem,
                    overlayDependencies = dependencies,
                    checkedAudioBanks = bankLocations,
                )
            } catch (failure: AccessBackendException) {
                assessed.copy(checks = assessed.checks + CompatibilityCheckItem(
                    "GAME_REFERENCE_ANALYSIS", "Tham chiếu tài nguyên", CompatibilitySeverity.WARNING,
                    failure.message.orEmpty(), listOf("${failure.controlLayer.name}/${failure.category.name} errno=${failure.errno}"),
                ))
            }
        }
    }

    private suspend fun openGameReadSession(backend: AccessBackend): PackageFileSession {
        val scope = if (backend == AccessBackend.SAF) {
            destinations.resolve(backend)?.scopeKey?.takeIf { gameScope(it) == GameResourceTarget.RESOURCE_ROOT }
                ?: run {
                    val probe = probeDestination(backend, GameResourceTarget.RESOURCE_ROOT, verifyWrite = false)
                    throw AccessBackendException(probe.errorCategory, probe.message, probe.controlLayer, probe.errno)
                }
        } else {
            GameResourceTarget.RESOURCE_ROOT
        }
        return openSessionFor(backend, scope, SessionAccessMode.READ_ONLY)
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
            var journaled = false

            try {
                onStage(InstallStage.VERIFYING_ACCESS)
                val authorized = destinations.requireAuthorized(backend)
                val gameScope = gameScope(authorized.scopeKey)
                val profile = gameScope?.let { gameTarget.requireProfile(pack.sha256, it) }
                val mode = if (profile == null) SessionAccessMode.READ_WRITE_CREATE else SessionAccessMode.READ_WRITE_EXISTING
                verifyAccessBeforeTransaction(
                    backend = backend,
                    scopeKey = authorized.scopeKey,
                    mode = mode,
                )

                openSessionFor(backend, authorized.scopeKey, mode).use { session ->
                    var compatReport: PackageCompatibilityReport? = null
                    val archive = resolveVaultArchive?.invoke(pack)
                    if (archive != null) {
                        onStage(InstallStage.CHECKING_COMPATIBILITY)
                        val packageReport = PackageCompatibilityChecker.check(
                            archiveFile = archive,
                            vaultPack = pack,
                            targetGameVersion = targetGameVersion,
                            activeInstalled = readRecords(),
                            session = session,
                            backupRoot = backupsDir,
                        )
                        val report = if (profile == null) packageReport
                        else gameTarget.assess(packageReport, gameScope, session, verifyDir)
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
                    if (profile != null) {
                        check(compatReport != null && stagedFiles.size == profile.originalFiles.size &&
                            stagedFiles.map { it.relativePath }.toSet() == profile.originalFiles.keys
                        ) { "Danh sách tệp đã giải nén không khớp hồ sơ đích Liên Quân." }
                    }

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
                            if (profile != null) {
                                check(backupSha == profile.originalFiles[staged.relativePath]) {
                                    "Tệp gốc khác hồ sơ đã xác minh: ${staged.relativePath}."
                                }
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
                            check(profile == null) { "Thiếu tệp gốc đã xác minh: ${staged.relativePath}." }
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

                    if (profile != null) gameTarget.requireUnchangedTarget(profile, session, verifyDir)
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
                    journaled = true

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
                        val changedDependencies = PackageCompatibilityChecker.verifyTargetDependencies(
                            compatReport?.residentDependencies.orEmpty(), session, verifyDir,
                            compatReport?.detectedVersion ?: pack.resourceVersion, compatReport?.archiveResourceRevision,
                        )
                        check(changedDependencies.isEmpty()) {
                            "Phụ thuộc đổi trong lúc cài: ${changedDependencies.keys.joinToString()}."
                        }
                        if (profile != null) gameTarget.requireUnchangedTarget(profile, session, verifyDir)

                        val completed = pendingRecord.copy(state = TransactionState.INSTALLED)
                        upsertRecord(completed)
                        InstallOutcome(completed, backedUpCount, createdCount, compatReport)
                    } catch (installFailure: Exception) {
                        onStage(InstallStage.ROLLING_BACK)
                        val rollbackError = runCatching {
                            if (profile != null) gameTarget.requireUnchangedTarget(profile, session, verifyDir)
                            rollbackWrittenFiles(session, writtenRecords, txBackupDir, verifyDir)
                        }.exceptionOrNull()
                        if (rollbackError == null) {
                            removeRecord(txId)
                            journaled = false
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
                if (!journaled) {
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
                verifyAccessBeforeTransaction(
                    backend = record.backend,
                    scopeKey = record.destinationKey,
                    mode = SessionAccessMode.READ_ONLY,
                )
                openSessionFor(record.backend, record.destinationKey, SessionAccessMode.READ_ONLY).use { session ->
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
            val records = readRecords()
            val record = records.firstOrNull { it.transactionId == transactionId }
                ?: error("Không tìm thấy bản ghi cài đặt $transactionId để khôi phục.")
            val paths = record.files.map { it.relativePath.lowercase(Locale.ROOT) }.toSet()
            val scope = comparableScope(record)
            val overlappingNewer = records.takeWhile { it.transactionId != transactionId }.firstOrNull { newer ->
                comparableScope(newer) == scope && newer.files.any { it.relativePath.lowercase(Locale.ROOT) in paths }
            }
            check(overlappingNewer == null) {
                "Khôi phục gói mới hơn ${overlappingNewer?.packTitle} trước vì ghi cùng tệp tại đích."
            }
            val txBackupDir = File(backupsDir, record.transactionId)
            val verifyDir = File(cacheRoot, "verify-restore-${UUID.randomUUID()}").apply { mkdirs() }
            try {
                onStage(InstallStage.VERIFYING_ACCESS)
                val profile = gameScope(record.destinationKey)?.let { gameTarget.requireProfile(record.packSha256, it) }
                val mode = SessionAccessMode.READ_WRITE_EXISTING
                verifyAccessBeforeTransaction(
                    backend = record.backend,
                    scopeKey = record.destinationKey,
                    mode = mode,
                )
                onStage(InstallStage.RESTORING)
                openSessionFor(record.backend, record.destinationKey, mode).use { session ->
                    if (profile != null) {
                        gameTarget.verifyRestore(profile, record, session, verifyDir)
                        record.files.forEach { verifiedBackupFile(txBackupDir, it) }
                    }
                    var restoredBackups = 0
                    var deletedNew = 0
                    for ((index, item) in record.files.withIndex()) {
                        if (item.existedBefore) {
                            val backupFile = verifiedBackupFile(txBackupDir, item)
                            val expectedSize = checkNotNull(item.backupSizeBytes)
                            session.writeFromFile(item.relativePath, backupFile, expectedSize)
                            val readback = File(verifyDir, "r-$index.bin")
                            val received = session.readToFile(item.relativePath, readback)
                            val (restoredSha, _) = checksumFile(readback)
                            readback.delete()
                            check(received == expectedSize && restoredSha == item.backupSha256) {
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
                    if (profile != null) gameTarget.requireUnchangedTarget(profile, session, verifyDir)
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

    private suspend fun verifyAccessBeforeTransaction(
        backend: AccessBackend,
        scopeKey: String,
        mode: SessionAccessMode,
    ) {
        val prober = probeBackendImpl ?: return
        val probeTarget = if (scopeKey.startsWith("content://")) {
            scopeKey
        } else {
            destinations.normalizeTransactionDestination(backend, scopeKey)
        }
        val verifyWrite = mode.requireWrite && gameScope(scopeKey) == null
        val probe = prober(backend, probeTarget, mode.createIfMissing, verifyWrite)
        val ok = probe.reachable && probe.readable && (!verifyWrite || probe.writable)
        if (!ok) {
            val cat = probe.errorCategory.takeIf { it != AccessErrorCategory.NONE } ?: AccessErrorCategory.ACCESS_DENIED
            val layer = probe.controlLayer.takeIf { it != ControlLayer.NONE } ?: cat.defaultLayer
            throw AccessBackendException(
                category = cat,
                message = probe.message.ifBlank {
                    "Xác minh quyền truy cập trước giao dịch thất bại tại ${probe.destinationRelPath} (${backend.displayName})."
                },
                controlLayer = layer,
                errno = probe.errno,
            )
        }
    }

    private fun gameScope(scopeKey: String?): String? {
        val scope = scopeKey ?: return null
        if (!scope.startsWith("content://")) return scope.takeIf(GameResourceTarget::ownsDestination)
        val label = safLabelProvider(scope).takeIf(GameResourceTarget::ownsDestination) ?: return null
        return primarySafPathProvider(scope) ?: "SAF/$label"
    }

    private fun comparableScope(record: InstalledPackRecord): String {
        val key = record.destinationKey
        return if (key.startsWith("content://")) primarySafPathProvider(key)?.lowercase(Locale.ROOT) ?: key
        else destinations.normalizeTransactionDestination(record.backend, key).lowercase(Locale.ROOT)
    }

    private fun verifiedBackupFile(directory: File, item: InstalledFileRecord): File {
        val name = checkNotNull(item.backupFileName)
        check(ModPackagePaths.isSafeRelativePath(name) && '/' !in name) { "Tham chiếu sao lưu không hợp lệ." }
        val file = File(directory, name)
        val expectedPath = File(File(backupsDir.canonicalFile, directory.name), name)
        check(file.isFile && file.canonicalFile == expectedPath && file.length() == item.backupSizeBytes) {
            "Tệp sao lưu gốc bị thiếu hoặc sai dung lượng tại ${item.relativePath}."
        }
        check(checksumFile(file).first == item.backupSha256) {
            "Tệp sao lưu gốc sai SHA-256 tại ${item.relativePath}."
        }
        return file
    }

    private fun rollbackWrittenFiles(
        session: PackageFileSession,
        written: List<InstalledFileRecord>,
        txBackupDir: File,
        verifyDir: File,
    ) {
        for ((idx, item) in written.asReversed().withIndex()) {
            if (item.existedBefore) {
                val backupFile = verifiedBackupFile(txBackupDir, item)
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
                check(session.deleteAndPrune(item.relativePath) && !session.exists(item.relativePath)) {
                    "Hoàn tác không xóa được ${item.relativePath}."
                }
            }
        }
    }

    private fun readRecords(): List<InstalledPackRecord> {
        if (!recordsFile.exists()) return emptyList()
        return try {
            checkNotNull(gson.fromJson<List<InstalledPackRecord>>(recordsFile.readText(Charsets.UTF_8), listType))
        } catch (failure: Exception) {
            throw AccessBackendException(
                AccessErrorCategory.IMPLEMENTATION,
                "Không đọc được sổ giao dịch cài đặt.",
                cause = failure,
            )
        }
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
            FileOutputStream(tmp).use { output ->
                output.write(gson.toJson(records).toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            Files.move(tmp.toPath(), recordsFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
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
            destinations: AuthorizedDestinationManager,
            shizukuClient: ShizukuPackageClient,
            backend: AccessBackend,
            destinationOverride: String?,
            mode: SessionAccessMode,
        ): PackageFileSession = when (backend) {
            AccessBackend.SAF -> {
                val tree = destinationOverride ?: destinations.requireAuthorized(AccessBackend.SAF).scopeKey
                SafPackageFileSession(app, tree, AccessBackend.SAF, mode.requireWrite)
            }
            AccessBackend.SHIZUKU -> {
                val destPath = destinationOverride?.let { destinations.normalizeTransactionDestination(AccessBackend.SHIZUKU, it) }
                    ?: destinations.requireAuthorized(AccessBackend.SHIZUKU).scopeKey
                shizukuClient.openSession(AccessBackend.SHIZUKU, destPath, mode.createIfMissing, mode.requireWrite)
            }
            AccessBackend.WIRELESS_ADB -> {
                val resolvedKey = destinationOverride ?: destinations.requireAuthorized(AccessBackend.WIRELESS_ADB).scopeKey
                if (resolvedKey.startsWith("content://")) {
                    SafPackageFileSession(app, resolvedKey, AccessBackend.WIRELESS_ADB, mode.requireWrite)
                } else {
                    val destPath = destinations.normalizeTransactionDestination(AccessBackend.SHIZUKU, resolvedKey)
                    shizukuClient.openSession(AccessBackend.SHIZUKU, destPath, mode.createIfMissing, mode.requireWrite)
                }
            }
            AccessBackend.ROOT -> {
                val destPath = destinationOverride?.let { destinations.normalizeTransactionDestination(AccessBackend.ROOT, it) }
                    ?: destinations.requireAuthorized(AccessBackend.ROOT).scopeKey
                shizukuClient.openSession(AccessBackend.ROOT, destPath, mode.createIfMissing, mode.requireWrite)
            }
        }

        private suspend fun probeAndroidDestination(
            app: Context,
            destinations: AuthorizedDestinationManager,
            shizukuClient: ShizukuPackageClient,
            backend: AccessBackend,
            customTarget: String?,
            createIfMissing: Boolean,
            verifyWrite: Boolean,
        ): DestinationProbeResult = when (backend) {
            AccessBackend.SAF -> {
                if (customTarget != null && !customTarget.startsWith("content://")) {
                    SafDestinationValidator.probeNewTreePath(app, customTarget)
                } else {
                    val uriStr = customTarget ?: destinations.resolve(AccessBackend.SAF)?.scopeKey
                    if (uriStr == null) DestinationProbeResult(
                        destinationRelPath = "",
                        controlLayer = ControlLayer.BACKEND_ACCESS,
                        errorCategory = AccessErrorCategory.PERMISSION,
                        message = "Chưa chọn thư mục đích SAF.",
                    ) else SafDestinationValidator.probeSafDestination(app, uriStr, verifyWrite)
                }
            }
            AccessBackend.SHIZUKU -> {
                val target = customTarget?.trim()?.takeIf { it.isNotEmpty() }
                    ?: destinations.resolve(AccessBackend.SHIZUKU)?.scopeKey
                    ?: return DestinationProbeResult(
                        destinationRelPath = "",
                        controlLayer = ControlLayer.BACKEND_ACCESS,
                        errorCategory = AccessErrorCategory.PERMISSION,
                        message = "Chưa thiết lập thư mục đích được cấp quyền cho Shizuku.",
                    )
                val normalized = destinations.normalizeTransactionDestination(AccessBackend.SHIZUKU, target)
                shizukuClient.probeDestination(AccessBackend.SHIZUKU, normalized, createIfMissing, verifyWrite)
            }
            AccessBackend.ROOT -> {
                val target = customTarget?.trim()?.takeIf { it.isNotEmpty() }
                    ?: destinations.resolve(AccessBackend.ROOT)?.scopeKey
                    ?: return DestinationProbeResult(
                        destinationRelPath = "",
                        controlLayer = ControlLayer.BACKEND_ACCESS,
                        errorCategory = AccessErrorCategory.PERMISSION,
                        message = "Chưa thiết lập thư mục đích được cấp quyền cho Root.",
                    )
                val normalized = destinations.normalizeTransactionDestination(AccessBackend.ROOT, target)
                shizukuClient.probeDestination(AccessBackend.ROOT, normalized, createIfMissing, verifyWrite)
            }
            AccessBackend.WIRELESS_ADB -> {
                val target = customTarget?.trim()?.takeIf { it.isNotEmpty() }
                    ?: destinations.resolve(AccessBackend.WIRELESS_ADB)?.scopeKey
                    ?: return DestinationProbeResult(
                        destinationRelPath = "",
                        controlLayer = ControlLayer.BACKEND_ACCESS,
                        errorCategory = AccessErrorCategory.PERMISSION,
                        message = "ADB Wi-Fi chưa có thư mục đích được cấp quyền (SAF hoặc Shizuku).",
                    )
                if (target.startsWith("content://")) {
                    SafDestinationValidator.probeSafDestination(app, target, verifyWrite)
                } else {
                    val normalized = destinations.normalizeTransactionDestination(AccessBackend.SHIZUKU, target)
                    shizukuClient.probeDestination(AccessBackend.SHIZUKU, normalized, createIfMissing, verifyWrite)
                }
            }
        }

        private suspend fun inspectAndroidBackend(
            app: Context,
            destinations: AuthorizedDestinationManager,
            shizukuClient: ShizukuPackageClient,
            backend: AccessBackend,
        ): BackendStatus {
            val shizukuInstalled = runCatching {
                app.packageManager.getApplicationInfo("moe.shizuku.privileged.api", 0)
            }.isSuccess
            return when (backend) {
                AccessBackend.SAF -> {
                    val dest = destinations.resolve(AccessBackend.SAF)
                    if (dest == null) {
                        BackendStatus(
                            backend = AccessBackend.SAF,
                            readiness = BackendReadiness.NEEDS_SETUP,
                            summary = "Chưa chọn thư mục đích",
                            detail = "Chọn 1 thư mục đích được Android SAF cho phép để cài 1 chạm.",
                            controlLayer = ControlLayer.BACKEND_ACCESS,
                            errorCategory = AccessErrorCategory.PERMISSION,
                        )
                    } else {
                        val probe = SafDestinationValidator.probeSafDestination(app, dest.scopeKey)
                        if (probe.reachable && probe.readable && probe.writable) {
                            val verHint = probe.detectedResourceVersions.takeIf { it.isNotEmpty() }
                                ?.joinToString(", ")?.let { " · Resources/$it" }.orEmpty()
                            BackendStatus(
                                backend = AccessBackend.SAF,
                                readiness = BackendReadiness.READY,
                                summary = "Sẵn sàng · ${probe.destinationRelPath}$verHint",
                                detail = "Đã lưu quyền đọc/ghi lâu dài qua Android SAF (không cần chọn lại mỗi lần cài).",
                                destinationLabel = probe.destinationRelPath,
                                grantSource = dest.grantSource,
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
                                grantSource = dest.grantSource,
                                controlLayer = probe.controlLayer,
                                errorCategory = probe.errorCategory,
                                probe = probe,
                            )
                        }
                    }
                }

                AccessBackend.SHIZUKU -> {
                    val status = shizukuStatus()
                    val dest = destinations.resolve(AccessBackend.SHIZUKU)
                    when (status) {
                        ShizukuStatus.SHELL -> {
                            if (dest == null) {
                                BackendStatus(
                                    backend = AccessBackend.SHIZUKU,
                                    readiness = BackendReadiness.NEEDS_SETUP,
                                    summary = "Shizuku UID 2000 sẵn sàng · chưa chọn thư mục đích",
                                    detail = "Chọn thư mục đích được cấp quyền (nhập đường dẫn hoặc đồng bộ từ SAF) để bắt đầu cài 1 chạm.",
                                    executorUid = SHIZUKU_SHELL_UID,
                                    shizukuInstalled = shizukuInstalled,
                                    controlLayer = ControlLayer.BACKEND_ACCESS,
                                    errorCategory = AccessErrorCategory.PERMISSION,
                                )
                            } else {
                                val probe = shizukuClient.probeDestination(
                                    backend = AccessBackend.SHIZUKU,
                                    destinationRelPath = dest.scopeKey,
                                    createIfMissing = dest.grantSource == DestinationGrantSource.LEGACY_MIGRATED,
                                )
                                val gameScope = GameResourceTarget.ownsDestination(dest.scopeKey)
                                if (probe.reachable && probe.readable && (probe.writable || gameScope)) {
                                    val verHint = probe.detectedResourceVersions.takeIf { it.isNotEmpty() }
                                        ?.joinToString(", ")?.let { " · Resources/$it" }.orEmpty()
                                    BackendStatus(
                                        backend = AccessBackend.SHIZUKU,
                                        readiness = BackendReadiness.READY,
                                        summary = "Sẵn sàng · UID 2000 · ${probe.destinationRelPath}$verHint",
                                        detail = "${dest.grantSource.label} · ${probe.message}",
                                        destinationLabel = probe.destinationRelPath,
                                        grantSource = dest.grantSource,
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
                                        destinationLabel = dest.displayPath,
                                        grantSource = dest.grantSource,
                                        executorUid = probe.executorUid ?: SHIZUKU_SHELL_UID,
                                        shizukuInstalled = shizukuInstalled,
                                        controlLayer = probe.controlLayer,
                                        errorCategory = probe.errorCategory,
                                        probe = probe,
                                    )
                                }
                            }
                        }
                        ShizukuStatus.NEEDS_PERMISSION -> BackendStatus(
                            backend = AccessBackend.SHIZUKU,
                            readiness = BackendReadiness.NEEDS_PERMISSION,
                            summary = "Chưa cấp quyền Shizuku",
                            detail = "Bấm \"Cấp quyền Shizuku\" để cho phép LunarMod dùng UserService UID 2000.",
                            destinationLabel = dest?.displayPath,
                            grantSource = dest?.grantSource,
                            shizukuInstalled = shizukuInstalled,
                            controlLayer = ControlLayer.BACKEND_ACCESS,
                            errorCategory = AccessErrorCategory.PERMISSION,
                        )
                        ShizukuStatus.DENIED -> BackendStatus(
                            backend = AccessBackend.SHIZUKU,
                            readiness = BackendReadiness.NEEDS_PERMISSION,
                            summary = "Quyền Shizuku đã bị từ chối",
                            detail = "Mở ứng dụng Shizuku → Ứng dụng được cấp phép → bật LunarMod.",
                            destinationLabel = dest?.displayPath,
                            grantSource = dest?.grantSource,
                            shizukuInstalled = shizukuInstalled,
                            controlLayer = ControlLayer.BACKEND_ACCESS,
                            errorCategory = AccessErrorCategory.PERMISSION,
                        )
                        ShizukuStatus.ROOT -> BackendStatus(
                            backend = AccessBackend.SHIZUKU,
                            readiness = BackendReadiness.NEEDS_SETUP,
                            summary = "Shizuku đang chạy Root (UID 0)",
                            detail = "Chuyển sang phương thức Root để sử dụng dịch vụ UID 0 do người dùng khởi động.",
                            destinationLabel = dest?.displayPath,
                            grantSource = dest?.grantSource,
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
                            destinationLabel = dest?.displayPath,
                            grantSource = dest?.grantSource,
                            shizukuInstalled = shizukuInstalled,
                            controlLayer = ControlLayer.BACKEND_ACCESS,
                            errorCategory = AccessErrorCategory.PERMISSION,
                        )
                    }
                }

                AccessBackend.WIRELESS_ADB -> {
                    val snap = WirelessAdbDiscovery.inspect(app)
                    val dest = destinations.resolve(AccessBackend.WIRELESS_ADB)
                    val hasAuthorizedDest = when (dest?.grantSource) {
                        DestinationGrantSource.SAF_TREE_URI -> {
                            val uri = dest.scopeKey.toUri()
                            app.contentResolver.persistedUriPermissions.any {
                                it.uri == uri && it.isReadPermission && it.isWritePermission
                            }
                        }
                        DestinationGrantSource.SHIZUKU_USER_SELECTED -> shizukuStatus() == ShizukuStatus.SHELL
                        else -> false
                    }
                    val endpoint = snap.connectEndpoint ?: snap.pairingEndpoint
                    val debugSummary = buildString {
                        append(if (snap.wifiDebuggingEnabled == true) "Gỡ lỗi Wi-Fi: Bật" else if (snap.wifiDebuggingEnabled == false) "Gỡ lỗi Wi-Fi: Tắt" else "Gỡ lỗi Wi-Fi: Không rõ")
                        append(" · USB: ${if (snap.usbDebuggingEnabled) "Bật" else "Tắt"}")
                        if (endpoint != null) append(" · $endpoint")
                    }
                    val isDebug = BuildConfig.DEBUG
                    val readiness = when {
                        !isDebug -> BackendReadiness.UNAVAILABLE
                        snap.wifiDebuggingEnabled == true && hasAuthorizedDest -> BackendReadiness.READY
                        else -> BackendReadiness.NEEDS_SETUP
                    }
                    val detail = when {
                        !isDebug -> "Cầu lệnh ADB trực tiếp chỉ mở trong bản debug (yêu cầu quyền hệ thống DUMP). Hãy dùng Shizuku UID 2000 hoặc SAF."
                        snap.wifiDebuggingEnabled != true ->
                            "Bật Gỡ lỗi không dây trong Tùy chọn nhà phát triển và ghép đôi ADB, hoặc dùng Shizuku UID 2000."
                        !hasAuthorizedDest ->
                            "Đã phát hiện Gỡ lỗi Wi-Fi${endpoint?.let { " ($it)" } ?: ""}. Chọn thư mục đích SAF hoặc Shizuku để nhận lệnh cài từ ADB."
                        else ->
                            "Sẵn sàng nhận lệnh cài/xác minh/khôi phục qua Wireless ADB vào ${dest?.displayPath} (${dest?.grantSource?.label})."
                    }
                    BackendStatus(
                        backend = AccessBackend.WIRELESS_ADB,
                        readiness = readiness,
                        summary = debugSummary,
                        detail = detail,
                        destinationLabel = dest?.displayPath,
                        grantSource = dest?.grantSource,
                        discoveredAdbEndpoint = endpoint,
                        controlLayer = if (readiness == BackendReadiness.READY) ControlLayer.NONE else ControlLayer.BACKEND_ACCESS,
                        errorCategory = if (readiness == BackendReadiness.READY) AccessErrorCategory.NONE else AccessErrorCategory.PERMISSION,
                    )
                }

                AccessBackend.ROOT -> {
                    val status = shizukuStatus()
                    val dest = destinations.resolve(AccessBackend.ROOT)
                    when (status) {
                        ShizukuStatus.ROOT -> {
                            if (dest == null) {
                                BackendStatus(
                                    backend = AccessBackend.ROOT,
                                    readiness = BackendReadiness.NEEDS_SETUP,
                                    summary = "Root UID 0 sẵn sàng · chưa chọn thư mục đích",
                                    detail = "Chọn thư mục đích được cấp quyền (nhập đường dẫn hoặc đồng bộ từ SAF) để thao tác với UID 0.",
                                    executorUid = ROOT_UID,
                                    shizukuInstalled = shizukuInstalled,
                                    controlLayer = ControlLayer.BACKEND_ACCESS,
                                    errorCategory = AccessErrorCategory.PERMISSION,
                                )
                            } else {
                                val probe = shizukuClient.probeDestination(
                                    backend = AccessBackend.ROOT,
                                    destinationRelPath = dest.scopeKey,
                                    createIfMissing = dest.grantSource == DestinationGrantSource.LEGACY_MIGRATED,
                                )
                                val gameScope = GameResourceTarget.ownsDestination(dest.scopeKey)
                                if (probe.reachable && probe.readable && (probe.writable || gameScope)) {
                                    BackendStatus(
                                        backend = AccessBackend.ROOT,
                                        readiness = BackendReadiness.READY,
                                        summary = "Sẵn sàng · Root (UID 0) · ${probe.destinationRelPath}",
                                        detail = "${dest.grantSource.label} · ${probe.message}",
                                        destinationLabel = probe.destinationRelPath,
                                        grantSource = dest.grantSource,
                                        executorUid = probe.executorUid ?: ROOT_UID,
                                        shizukuInstalled = shizukuInstalled,
                                        controlLayer = ControlLayer.NONE,
                                        errorCategory = AccessErrorCategory.NONE,
                                        probe = probe,
                                    )
                                } else {
                                    BackendStatus(
                                        backend = AccessBackend.ROOT,
                                        readiness = if (probe.errorCategory == AccessErrorCategory.PERMISSION) {
                                            BackendReadiness.NEEDS_PERMISSION
                                        } else {
                                            BackendReadiness.NEEDS_SETUP
                                        },
                                        summary = "Root UID 0 gặp ${probe.errorCategory.label}",
                                        detail = probe.message,
                                        destinationLabel = dest.displayPath,
                                        grantSource = dest.grantSource,
                                        executorUid = probe.executorUid ?: ROOT_UID,
                                        shizukuInstalled = shizukuInstalled,
                                        controlLayer = probe.controlLayer,
                                        errorCategory = probe.errorCategory,
                                        probe = probe,
                                    )
                                }
                            }
                        }
                        ShizukuStatus.SHELL -> BackendStatus(
                            backend = AccessBackend.ROOT,
                            readiness = BackendReadiness.UNAVAILABLE,
                            summary = "Root chưa sẵn sàng (Shizuku đang chạy UID 2000)",
                            detail = "Thiết bị chưa có dịch vụ Shizuku Root (UID 0) do người dùng khởi động. Không tự nâng quyền.",
                            destinationLabel = dest?.displayPath,
                            grantSource = dest?.grantSource,
                            executorUid = SHIZUKU_SHELL_UID,
                            shizukuInstalled = shizukuInstalled,
                            controlLayer = ControlLayer.BACKEND_ACCESS,
                            errorCategory = AccessErrorCategory.PERMISSION,
                        )
                        ShizukuStatus.NEEDS_PERMISSION -> BackendStatus(
                            backend = AccessBackend.ROOT,
                            readiness = BackendReadiness.NEEDS_PERMISSION,
                            summary = "Chưa cấp quyền dịch vụ Shizuku",
                            detail = "Cấp quyền Shizuku (khi đang chạy bằng Root trên thiết bị đã được người dùng root).",
                            destinationLabel = dest?.displayPath,
                            grantSource = dest?.grantSource,
                            shizukuInstalled = shizukuInstalled,
                            controlLayer = ControlLayer.BACKEND_ACCESS,
                            errorCategory = AccessErrorCategory.PERMISSION,
                        )
                        else -> BackendStatus(
                            backend = AccessBackend.ROOT,
                            readiness = BackendReadiness.UNAVAILABLE,
                            summary = "Root chưa sẵn sàng",
                            detail = "Chỉ hoạt động trên thiết bị đã được người dùng root từ trước và khởi động Shizuku ở UID 0.",
                            destinationLabel = dest?.displayPath,
                            grantSource = dest?.grantSource,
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
