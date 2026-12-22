package com.lunarmod.app.feature.hub

import android.content.Context
import android.net.Uri
import com.lunarmod.app.data.ModHubRepository
import com.lunarmod.app.data.RemoteCatalogFeed
import com.lunarmod.app.data.RemoteCatalogPack
import com.lunarmod.app.data.VaultMixResult
import com.lunarmod.app.data.VaultPackEntry
import com.lunarmod.app.feature.installer.AccessBackend
import com.lunarmod.app.feature.installer.BackendStatus
import com.lunarmod.app.feature.installer.DestinationProbeResult
import com.lunarmod.app.feature.installer.InstallStage
import com.lunarmod.app.feature.installer.InstalledPackRecord
import com.lunarmod.app.feature.installer.PackageCompatibilityReport
import com.lunarmod.app.feature.installer.PackageConflictException
import com.lunarmod.app.feature.installer.PackageIncompatibleException
import com.lunarmod.app.feature.installer.UnifiedPackageInstaller
import com.lunarmod.app.feature.installer.VerifyOutcome
import com.lunarmod.resourcekit.ModPackExportFormat
import com.lunarmod.resourcekit.ModPackageInspectionReport
import com.lunarmod.resourcekit.RestorePackResult
import com.lunarmod.visual.AovHeroDirectory
import com.lunarmod.visual.OfficialHeroPreview
import com.lunarmod.visual.OfficialSkinPreview
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.nio.channels.SeekableByteChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ModHubUiState(
    val officialHeroIndex: Map<String, OfficialHeroPreview> = emptyMap(),
    val officialSkinsByHero: Map<Int, List<OfficialSkinPreview>> = emptyMap(),
    val loadingHeroSkins: Set<Int> = emptySet(),
    val previewOnlineEnabled: Boolean = true,
    val remoteFeedUrl: String = "",
    val remoteFeed: RemoteCatalogFeed? = null,
    val vaultPacks: List<VaultPackEntry> = emptyList(),
    val selectedMixIds: Set<String> = emptySet(),
    val mixTitle: String = "",
    val mixIncludeManifest: Boolean = true,
    val lastMixedPack: VaultMixResult? = null,
    val inspectionReport: ModPackageInspectionReport? = null,
    val selectedRestoreHeroIds: Set<Int> = emptySet(),
    val restoreIncludeLua: Boolean = true,
    val restoreIncludeManifest: Boolean = false,
    val lastRestoreResult: RestorePackResult? = null,
    val resourceVersion: String = "1.64.1",
    val extraDirectory: String = "2019.V2",
    val detectedGameVersion: String? = null,
    val optionalDictName: String? = null,
    val optionalDictSizeBytes: Int = 0,
    val activeSafTrialLabel: String? = null,
    val activeSafTrialProtectedShas: Set<String> = emptySet(),
    val activeBackend: AccessBackend = AccessBackend.SAF,
    val backendStates: Map<AccessBackend, BackendStatus> = emptyMap(),
    val safSyncPathForShizuku: String? = null,
    val safSyncPathForRoot: String? = null,
    val shizukuDestinationDraft: String = "",
    val rootDestinationDraft: String = "",
    val lastDestinationProbe: DestinationProbeResult? = null,
    val pendingCompatibilityReport: PackageCompatibilityReport? = null,
    val pendingInstallPackId: String? = null,
    val installedPacks: List<InstalledPackRecord> = emptyList(),
    val installStage: InstallStage = InstallStage.IDLE,
    val lastVerifyOutcome: VerifyOutcome? = null,
    val busy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

class ModHubController(
    private val repository: ModHubRepository,
    private val scope: CoroutineScope,
    private val packageInstaller: UnifiedPackageInstaller? = null,
) {
    private val _state = MutableStateFlow(ModHubUiState())
    val state: StateFlow<ModHubUiState> = _state.asStateFlow()

    @Volatile
    private var optionalDictBytes: ByteArray? = null

    init {
        restoreSavedState()
        refreshOfficialHeroIndex()
    }

    private fun restoreSavedState() {
        scope.launch {
            val packs = runCatching { repository.loadVaultPacks() }.getOrDefault(emptyList())
            val savedUrl = runCatching { repository.loadSavedFeedUrl() }.getOrDefault("")
            val cachedFeed = runCatching { repository.loadCachedFeed() }.getOrNull()
            val savedDict = runCatching { repository.loadOptionalDictionary() }.getOrNull()
            val activeBackend = packageInstaller?.preferredBackend ?: AccessBackend.SAF
            val installed = runCatching { packageInstaller?.loadInstalledPacks().orEmpty() }.getOrDefault(emptyList())
            optionalDictBytes = savedDict?.second
            _state.update {
                it.copy(
                    vaultPacks = packs,
                    remoteFeedUrl = savedUrl,
                    remoteFeed = cachedFeed,
                    optionalDictName = savedDict?.first,
                    optionalDictSizeBytes = savedDict?.second?.size ?: 0,
                    activeBackend = activeBackend,
                    installedPacks = installed,
                )
            }
            refreshInstallerState()
        }
    }

    fun updateDetectedGameVersion(shortVersion: String?) {
        val clean = shortVersion?.trim()?.takeIf { it.isNotEmpty() } ?: return
        _state.update { current ->
            if (current.detectedGameVersion == clean) current
            else current.copy(detectedGameVersion = clean, resourceVersion = clean)
        }
    }

    fun refreshInstallerState() {
        val installer = packageInstaller ?: return
        scope.launch {
            val states = runCatching { installer.inspectAllBackends() }.getOrDefault(emptyMap())
            val resolvedBackend = installer.resolveAutoPreferredBackend(states)
            val installed = runCatching { installer.loadInstalledPacks() }.getOrDefault(_state.value.installedPacks)
            val safSyncShizuku = runCatching { installer.canSyncSafTo(AccessBackend.SHIZUKU) }.getOrNull()
            val safSyncRoot = runCatching { installer.canSyncSafTo(AccessBackend.ROOT) }.getOrNull()
            val shizukuDest = runCatching { installer.currentShizukuDestination }.getOrDefault("")
            val rootDest = runCatching { installer.currentRootDestination }.getOrDefault("")
            _state.update {
                it.copy(
                    activeBackend = resolvedBackend,
                    backendStates = states,
                    installedPacks = installed,
                    safSyncPathForShizuku = safSyncShizuku,
                    safSyncPathForRoot = safSyncRoot,
                    shizukuDestinationDraft = it.shizukuDestinationDraft.ifBlank { shizukuDest },
                    rootDestinationDraft = it.rootDestinationDraft.ifBlank { rootDest },
                    lastDestinationProbe = states[resolvedBackend]?.probe ?: it.lastDestinationProbe,
                )
            }
        }
    }

    fun selectAccessBackend(backend: AccessBackend) {
        val installer = packageInstaller ?: return
        installer.preferredBackend = backend
        _state.update { it.copy(activeBackend = backend, errorMessage = null) }
        refreshInstallerState()
    }

    fun setShizukuDestinationDraft(path: String) {
        _state.update { it.copy(shizukuDestinationDraft = path) }
    }

    fun setRootDestinationDraft(path: String) {
        _state.update { it.copy(rootDestinationDraft = path) }
    }

    fun applyBackendDestination(backend: AccessBackend, pathOverride: String? = null) {
        val installer = packageInstaller ?: return
        val draft = if (backend == AccessBackend.ROOT) _state.value.rootDestinationDraft else _state.value.shizukuDestinationDraft
        val target = (pathOverride ?: draft).trim()
        runJob("Đang xác minh quyền đọc/ghi ${backend.displayName} tại $target…") {
            val probe = installer.setDestination(backend, target, createIfMissing = true)
            val states = installer.inspectAllBackends()
            val safSyncShizuku = installer.canSyncSafTo(AccessBackend.SHIZUKU)
            val safSyncRoot = installer.canSyncSafTo(AccessBackend.ROOT)
            _state.update {
                it.copy(
                    backendStates = states,
                    safSyncPathForShizuku = safSyncShizuku,
                    safSyncPathForRoot = safSyncRoot,
                    shizukuDestinationDraft = if (backend == AccessBackend.SHIZUKU) probe.destinationRelPath else it.shizukuDestinationDraft,
                    rootDestinationDraft = if (backend == AccessBackend.ROOT) probe.destinationRelPath else it.rootDestinationDraft,
                    lastDestinationProbe = probe,
                    statusMessage = "Đã xác minh và lưu đích ${backend.displayName} (UID ${probe.executorUid ?: "?"}): ${probe.destinationRelPath} (${probe.existingFileCount} tệp hiện có).",
                )
            }
        }
    }

    fun applyShizukuDestination(pathOverride: String? = null) =
        applyBackendDestination(AccessBackend.SHIZUKU, pathOverride)

    fun useSafFolderForBackend(backend: AccessBackend) {
        val installer = packageInstaller ?: return
        runJob("Đang đồng bộ thư mục đích SAF sang ${backend.displayName}…") {
            val probe = installer.useSafFolderForBackend(backend)
            val states = installer.inspectAllBackends()
            val safSyncShizuku = installer.canSyncSafTo(AccessBackend.SHIZUKU)
            val safSyncRoot = installer.canSyncSafTo(AccessBackend.ROOT)
            _state.update {
                it.copy(
                    backendStates = states,
                    safSyncPathForShizuku = safSyncShizuku,
                    safSyncPathForRoot = safSyncRoot,
                    shizukuDestinationDraft = if (backend == AccessBackend.SHIZUKU) probe.destinationRelPath else it.shizukuDestinationDraft,
                    rootDestinationDraft = if (backend == AccessBackend.ROOT) probe.destinationRelPath else it.rootDestinationDraft,
                    lastDestinationProbe = probe,
                    statusMessage = "${backend.displayName} (UID ${probe.executorUid ?: "?"}) đã dùng chung thư mục SAF: ${probe.destinationRelPath}.",
                )
            }
        }
    }

    fun useSafFolderForShizuku() = useSafFolderForBackend(AccessBackend.SHIZUKU)

    fun probeActiveBackendDestination(customPath: String? = null) {
        val installer = packageInstaller ?: return
        val backend = _state.value.activeBackend
        runJob("Đang kiểm tra truy cập thực tế (${backend.displayName})…") {
            val probe = installer.probeDestination(backend, customPath, createIfMissing = false)
            val states = installer.inspectAllBackends()
            _state.update {
                it.copy(
                    backendStates = states,
                    lastDestinationProbe = probe,
                    statusMessage = if (probe.reachable && probe.readable && probe.writable) {
                        "Truy cập thực tế đạt: ${probe.message}"
                    } else null,
                    errorMessage = if (!probe.reachable || !probe.readable || !probe.writable) {
                        "[${probe.controlLayer.label} · ${probe.errorCategory.label}] ${probe.message}"
                    } else null,
                )
            }
        }
    }

    fun selectSafInstallerDestination(tree: Uri) {
        val installer = packageInstaller ?: return
        runJob("Đang lưu thư mục đích SAF…") {
            val label = withContext(Dispatchers.IO) { installer.selectSafDestination(tree) }
            val states = installer.inspectAllBackends()
            val safSync = installer.canSyncSafToShizuku()
            _state.update {
                it.copy(
                    backendStates = states,
                    safSyncPathForShizuku = safSync,
                    statusMessage = "Đã lưu thư mục đích SAF: $label (sẵn sàng cài 1 chạm).",
                )
            }
        }
    }

    fun checkPackCompatibility(packId: String) {
        val installer = packageInstaller ?: run {
            _state.update { it.copy(errorMessage = "Trình cài đặt gói chưa được khởi tạo.") }
            return
        }
        runJob("Đang kiểm tra tương thích gói (7 hạng mục)…") {
            val pack = repository.loadVaultPacks().firstOrNull { it.id == packId }
                ?: error("Không tìm thấy gói này trong Kho.")
            val report = installer.checkCompatibility(
                pack = pack,
                targetGameVersion = _state.value.detectedGameVersion,
            )
            _state.update {
                it.copy(
                    pendingCompatibilityReport = report,
                    pendingInstallPackId = pack.id,
                    statusMessage = if (report.canInstall) {
                        "Kiểm tra tương thích hoàn tất cho \"${report.packTitle}\" (${report.entryCount} tệp)."
                    } else {
                        "Gói \"${report.packTitle}\" có lỗi chặn cài đặt."
                    },
                )
            }
        }
    }

    fun dismissCompatibilityReport() {
        _state.update { it.copy(pendingCompatibilityReport = null, pendingInstallPackId = null) }
    }

    fun installVaultPack(packId: String, allowConflictOverwrite: Boolean = false) {
        val installer = packageInstaller ?: run {
            _state.update { it.copy(errorMessage = "Trình cài đặt gói chưa được khởi tạo.") }
            return
        }
        runJob("Đang kiểm tra tương thích và cài đặt gói…") {
            val pack = repository.loadVaultPacks().firstOrNull { it.id == packId }
                ?: error("Không tìm thấy gói này trong Kho.")
            try {
                val outcome = installer.install(
                    pack = pack,
                    targetGameVersion = _state.value.detectedGameVersion,
                    allowConflictOverwrite = allowConflictOverwrite,
                ) { stage ->
                    _state.update { it.copy(installStage = stage, statusMessage = stage.label.ifEmpty { it.statusMessage }) }
                }
                val installed = installer.loadInstalledPacks()
                val states = installer.inspectAllBackends()
                val uidHint = outcome.record.executorUid?.let { " (UID $it)" }.orEmpty()
                _state.update {
                    it.copy(
                        installedPacks = installed,
                        backendStates = states,
                        installStage = InstallStage.IDLE,
                        pendingCompatibilityReport = null,
                        pendingInstallPackId = null,
                        lastVerifyOutcome = null,
                        statusMessage = "Đã cài \"${outcome.record.packTitle}\" qua ${outcome.record.backend.displayName}$uidHint: " +
                            "${outcome.record.files.size} tệp đạt SHA-256 (${outcome.backedUpFileCount} sao lưu gốc, ${outcome.createdFileCount} tệp mới).",
                    )
                }
            } catch (conflict: PackageConflictException) {
                _state.update {
                    it.copy(
                        pendingCompatibilityReport = conflict.report,
                        pendingInstallPackId = pack.id,
                        installStage = InstallStage.IDLE,
                        statusMessage = "Phát hiện ${conflict.report.conflictsWithInstalled.size} tệp trùng với gói đang cài — xác nhận cài đè hoặc dùng Gói Mix.",
                    )
                }
            } catch (incompatible: PackageIncompatibleException) {
                _state.update {
                    it.copy(
                        pendingCompatibilityReport = incompatible.report,
                        pendingInstallPackId = pack.id,
                        installStage = InstallStage.IDLE,
                        errorMessage = incompatible.message,
                        statusMessage = null,
                    )
                }
            }
        }
    }

    fun importAndInstallZip(
        displayName: String,
        openStream: () -> InputStream,
        sourceLabel: String = "Mod từ tệp",
    ) {
        val installer = packageInstaller ?: run {
            _state.update { it.copy(errorMessage = "Trình cài đặt gói chưa được khởi tạo.") }
            return
        }
        runJob("Đang nhập, kiểm tra tương thích và cài đặt $displayName…") {
            val imported = repository.importZipToVault(displayName, openStream, sourceLabel)
            val refreshedVault = repository.loadVaultPacks()
            try {
                val outcome = installer.install(
                    pack = imported,
                    targetGameVersion = _state.value.detectedGameVersion,
                ) { stage ->
                    _state.update { it.copy(installStage = stage, statusMessage = stage.label.ifEmpty { it.statusMessage }) }
                }
                val installed = installer.loadInstalledPacks()
                val states = installer.inspectAllBackends()
                val uidHint = outcome.record.executorUid?.let { " (UID $it)" }.orEmpty()
                _state.update {
                    it.copy(
                        vaultPacks = refreshedVault,
                        installedPacks = installed,
                        backendStates = states,
                        installStage = InstallStage.IDLE,
                        pendingCompatibilityReport = null,
                        pendingInstallPackId = null,
                        lastVerifyOutcome = null,
                        statusMessage = "Đã nhập và cài \"${outcome.record.packTitle}\" qua ${outcome.record.backend.displayName}$uidHint (${outcome.record.files.size} tệp khớp SHA-256).",
                    )
                }
            } catch (conflict: PackageConflictException) {
                _state.update {
                    it.copy(
                        vaultPacks = refreshedVault,
                        pendingCompatibilityReport = conflict.report,
                        pendingInstallPackId = imported.id,
                        installStage = InstallStage.IDLE,
                        statusMessage = "Đã nhập gói vào Kho; phát hiện ${conflict.report.conflictsWithInstalled.size} tệp xung đột cần xác nhận.",
                    )
                }
            } catch (incompatible: PackageIncompatibleException) {
                _state.update {
                    it.copy(
                        vaultPacks = refreshedVault,
                        pendingCompatibilityReport = incompatible.report,
                        pendingInstallPackId = imported.id,
                        installStage = InstallStage.IDLE,
                        errorMessage = incompatible.message,
                        statusMessage = null,
                    )
                }
            }
        }
    }

    fun downloadAndInstallRemotePack(pack: RemoteCatalogPack) {
        val installer = packageInstaller ?: run {
            downloadRemotePack(pack)
            return
        }
        runJob("Đang tải, xác minh SHA-256 và cài đặt \"${pack.title}\"…") {
            val imported = repository.downloadRemotePackToVault(pack)
            val refreshedVault = repository.loadVaultPacks()
            try {
                val outcome = installer.install(
                    pack = imported,
                    targetGameVersion = _state.value.detectedGameVersion,
                ) { stage ->
                    _state.update { it.copy(installStage = stage, statusMessage = stage.label.ifEmpty { it.statusMessage }) }
                }
                val installed = installer.loadInstalledPacks()
                val states = installer.inspectAllBackends()
                val uidHint = outcome.record.executorUid?.let { " (UID $it)" }.orEmpty()
                _state.update {
                    it.copy(
                        vaultPacks = refreshedVault,
                        installedPacks = installed,
                        backendStates = states,
                        installStage = InstallStage.IDLE,
                        pendingCompatibilityReport = null,
                        pendingInstallPackId = null,
                        lastVerifyOutcome = null,
                        statusMessage = "Đã tải & cài \"${outcome.record.packTitle}\" qua ${outcome.record.backend.displayName}$uidHint (${outcome.record.files.size} tệp khớp SHA-256).",
                    )
                }
            } catch (conflict: PackageConflictException) {
                _state.update {
                    it.copy(
                        vaultPacks = refreshedVault,
                        pendingCompatibilityReport = conflict.report,
                        pendingInstallPackId = imported.id,
                        installStage = InstallStage.IDLE,
                        statusMessage = "Đã tải gói vào Kho; phát hiện ${conflict.report.conflictsWithInstalled.size} tệp xung đột cần xác nhận.",
                    )
                }
            } catch (incompatible: PackageIncompatibleException) {
                _state.update {
                    it.copy(
                        vaultPacks = refreshedVault,
                        pendingCompatibilityReport = incompatible.report,
                        pendingInstallPackId = imported.id,
                        installStage = InstallStage.IDLE,
                        errorMessage = incompatible.message,
                        statusMessage = null,
                    )
                }
            }
        }
    }

    fun verifyInstalledPack(transactionId: String) {
        val installer = packageInstaller ?: return
        runJob("Đang đọc lại tệp và kiểm tra SHA-256…") {
            val result = installer.verifyInstalled(transactionId)
            _state.update {
                it.copy(
                    lastVerifyOutcome = result,
                    statusMessage = if (result.passed) {
                        "Toàn vẹn 100%: ${result.verifiedCount} tệp của \"${result.packTitle}\" khớp SHA-256."
                    } else null,
                    errorMessage = if (!result.passed) {
                        "Sai lệch toàn vẹn ở \"${result.packTitle}\": thiếu ${result.missingPaths.size}, lệch hash ${result.mismatchedPaths.size}."
                    } else null,
                )
            }
        }
    }

    fun restoreInstalledPack(transactionId: String) {
        val installer = packageInstaller ?: return
        runJob("Đang khôi phục bản gốc…") {
            val outcome = installer.restoreInstalled(transactionId) { stage ->
                _state.update { it.copy(installStage = stage, statusMessage = stage.label.ifEmpty { it.statusMessage }) }
            }
            val installed = installer.loadInstalledPacks()
            val states = installer.inspectAllBackends()
            val uidHint = outcome.executorUid?.let { " (UID $it)" }.orEmpty()
            _state.update {
                it.copy(
                    installedPacks = installed,
                    backendStates = states,
                    installStage = InstallStage.IDLE,
                    lastVerifyOutcome = null,
                    statusMessage = "Đã khôi phục \"${outcome.packTitle}\" qua ${outcome.backend.displayName}$uidHint: " +
                        "trả ${outcome.restoredBackupCount} tệp gốc (khớp SHA-256), xóa ${outcome.deletedNewFileCount} tệp cài thêm.",
                )
            }
        }
    }

    fun restoreAllInstalledPacks() {
        val installer = packageInstaller ?: return
        runJob("Đang khôi phục tất cả gói đã cài…") {
            val results = installer.restoreAll { stage ->
                _state.update { it.copy(installStage = stage, statusMessage = stage.label.ifEmpty { it.statusMessage }) }
            }
            val installed = installer.loadInstalledPacks()
            val states = installer.inspectAllBackends()
            _state.update {
                it.copy(
                    installedPacks = installed,
                    backendStates = states,
                    installStage = InstallStage.IDLE,
                    lastVerifyOutcome = null,
                    statusMessage = "Đã khôi phục sạch toàn bộ ${results.size} gói đã cài về trạng thái gốc.",
                )
            }
        }
    }

    fun refreshOfficialHeroIndex() {
        if (!_state.value.previewOnlineEnabled) return
        scope.launch {
            val index = runCatching {
                withContext(Dispatchers.IO) { repository.officialPreviews.loadHeroIndexBlocking() }
            }.getOrDefault(emptyMap())
            if (index.isNotEmpty()) {
                _state.update { it.copy(officialHeroIndex = index) }
            }
        }
    }

    fun ensureHeroSkinsLoaded(heroId: Int) {
        val current = _state.value
        if (!current.previewOnlineEnabled) return
        if (heroId in current.officialSkinsByHero || heroId in current.loadingHeroSkins) return
        val slug = AovHeroDirectory.entries[heroId]?.siteSlug ?: return
        _state.update { it.copy(loadingHeroSkins = it.loadingHeroSkins + heroId) }
        scope.launch {
            val skins = runCatching {
                withContext(Dispatchers.IO) { repository.officialPreviews.loadHeroSkinsBlocking(slug) }
            }.getOrDefault(emptyList())
            _state.update {
                it.copy(
                    officialSkinsByHero = it.officialSkinsByHero + (heroId to skins),
                    loadingHeroSkins = it.loadingHeroSkins - heroId,
                )
            }
        }
    }

    fun setPreviewOnlineEnabled(enabled: Boolean) {
        _state.update { it.copy(previewOnlineEnabled = enabled) }
        if (enabled && _state.value.officialHeroIndex.isEmpty()) {
            refreshOfficialHeroIndex()
        }
    }

    fun setRemoteFeedUrl(url: String) = _state.update { it.copy(remoteFeedUrl = url) }
    fun setMixTitle(title: String) = _state.update { it.copy(mixTitle = title) }
    fun setMixIncludeManifest(include: Boolean) = _state.update { it.copy(mixIncludeManifest = include) }
    fun setResourceVersion(version: String) = _state.update { it.copy(resourceVersion = version) }
    fun setExtraDirectory(extra: String) = _state.update { it.copy(extraDirectory = extra) }
    fun showNotice(message: String) = _state.update { it.copy(statusMessage = message, errorMessage = null) }
    fun clearMessages() = _state.update { it.copy(statusMessage = null, errorMessage = null) }

    internal fun syncSafTrialState(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            val (label, protectedShas) = withContext(Dispatchers.IO) {
                runCatching {
                    val trial = SafPackTrial(appContext, repository)
                    trial.activeLabel to trial.protectedPackShas
                }.getOrDefault(null to emptySet())
            }
            _state.update {
                it.copy(
                    activeSafTrialLabel = label,
                    activeSafTrialProtectedShas = protectedShas,
                )
            }
        }
    }

    internal fun importStudioBundle(context: Context, folder: Uri) = runJob("Đang kiểm tra catalog và ZIP từ Studio…") {
        val imported = SafPackTrial(context, repository).importCatalog(folder)
        val packs = repository.loadVaultPacks()
        _state.update {
            it.copy(vaultPacks = packs, statusMessage = "Đã kiểm tra và nhập ${imported.size} gói Studio vào Kho.")
        }
    }

    internal fun installSafTrial(context: Context, folder: Uri, packId: String) = runJob("Đang kiểm tra và cài vào thư mục thử…") {
        val allPacks = repository.loadVaultPacks()
        val pack = allPacks.firstOrNull { it.id == packId } ?: error("Gói này không còn trong Kho.")
        val trial = SafPackTrial(context, repository)
        val name = trial.install(folder, pack, allPacks)
        _state.update {
            it.copy(
                activeSafTrialLabel = name,
                activeSafTrialProtectedShas = trial.protectedPackShas,
                statusMessage = "Đã cài và đối chiếu CRC32 trong $name.",
            )
        }
    }

    internal fun restoreSafTrial(context: Context) = runJob("Đang khôi phục thư mục thử qua SAF…") {
        val trial = SafPackTrial(context, repository)
        val restored = trial.restore(repository.loadVaultPacks())
        _state.update {
            it.copy(
                activeSafTrialLabel = trial.activeLabel,
                activeSafTrialProtectedShas = trial.protectedPackShas,
                statusMessage = if (restored == null) "Đã xóa lượt cài thử và trả đích về trạng thái ban đầu."
                else "Đã xác minh bản gốc trong $restored và xóa thư mục mod thử.",
            )
        }
    }

    fun toggleMixSelection(packId: String) {
        _state.update { s ->
            val next = if (packId in s.selectedMixIds) s.selectedMixIds - packId else s.selectedMixIds + packId
            s.copy(selectedMixIds = next)
        }
    }

    fun syncRemoteFeed(urlOverride: String? = null) {
        val targetUrl = (urlOverride ?: _state.value.remoteFeedUrl).trim()
        if (targetUrl.isBlank()) {
            _state.update { it.copy(errorMessage = "Hãy nhập đường dẫn HTTPS tới tệp catalog.json của bạn.") }
            return
        }
        runJob("Đang đồng bộ danh sách gói từ kho trực tuyến…") {
            val feed = repository.fetchRemoteFeed(targetUrl)
            _state.update {
                it.copy(
                    remoteFeedUrl = targetUrl,
                    remoteFeed = feed,
                    statusMessage = "Đã đồng bộ \"${feed.catalogName}\": ${feed.packs.size} gói sẵn sàng.",
                )
            }
        }
    }

    fun clearRemoteFeed() {
        runJob("Đang ngắt kết nối kho trực tuyến…") {
            repository.clearRemoteFeed()
            _state.update {
                it.copy(
                    remoteFeedUrl = "",
                    remoteFeed = null,
                    statusMessage = "Đã xóa cấu hình kho trực tuyến.",
                )
            }
        }
    }

    fun downloadRemotePack(pack: RemoteCatalogPack) {
        runJob("Đang tải và xác minh SHA-256 cho \"${pack.title}\"…") {
            val imported = repository.downloadRemotePackToVault(pack)
            val refreshed = repository.loadVaultPacks()
            _state.update {
                it.copy(
                    vaultPacks = refreshed,
                    statusMessage = "Đã tải và xác minh SHA-256 thành công: \"${imported.title}\" (${imported.entryCount} tệp).",
                )
            }
        }
    }

    fun importZipToVault(
        displayName: String,
        openStream: () -> InputStream,
        sourceLabel: String = "Nhập từ máy",
    ) {
        runJob("Đang kiểm tra và lưu $displayName vào Kho gói…") {
            val imported = repository.importZipToVault(
                displayName = displayName,
                openStream = openStream,
                sourceLabel = sourceLabel,
            )
            val refreshed = repository.loadVaultPacks()
            _state.update {
                it.copy(
                    vaultPacks = refreshed,
                    statusMessage = "Đã lưu \"${imported.title}\" vào Kho gói (${imported.entryCount} tệp · SHA-256 ${imported.sha256.take(10)}…).",
                )
            }
        }
    }

    fun inspectExternalZip(
        displayName: String,
        openChannel: (() -> Pair<Closeable, SeekableByteChannel>?)? = null,
        openStream: () -> InputStream,
    ) {
        runJob("Đang đọc danh mục $displayName…") {
            val report = repository.inspectExternalArchive(
                displayName = displayName,
                openChannel = openChannel,
                openStream = openStream,
                resourceVersion = _state.value.resourceVersion.ifBlank { "1.64.1" },
                extraDirectory = _state.value.extraDirectory.ifBlank { "2019.V2" },
            )
            val notice = if (report.encryptedEntryCount > 0) {
                "Đã kiểm kê ${report.entries.size} tệp (${report.encryptedEntryCount} tệp mã hóa — chỉ xem, chặn nhập vào Kho)."
            } else {
                "Đã kiểm kê ${report.entries.size} tệp an toàn. Bạn có thể lưu gói này vào Kho hoặc cài đặt 1 chạm."
            }
            _state.update { it.copy(inspectionReport = report, statusMessage = notice) }
        }
    }

    fun mixSelectedPacks() {
        val current = _state.value
        val orderedIds = current.vaultPacks.filter { it.id in current.selectedMixIds }.map { it.id }
        if (orderedIds.size < 2) {
            _state.update { it.copy(errorMessage = "Hãy tick chọn ít nhất 2 gói trong Kho để trộn thành Gói Mix.") }
            return
        }
        runJob("Đang trộn ${orderedIds.size} gói thành Custom Pack…") {
            val format = if (current.mixIncludeManifest) {
                ModPackExportFormat.VERSIONED_WITH_MANIFEST
            } else {
                ModPackExportFormat.RAW_RESOURCES_ONLY
            }
            val result = repository.mixVaultPacks(
                packIds = orderedIds,
                title = current.mixTitle,
                exportFormat = format,
                dictionaryBytes = optionalDictBytes,
            )
            val refreshed = repository.loadVaultPacks()
            val mergedHint = if (result.mergedHeroSkinRecordIds.isNotEmpty()) {
                " · đã gộp ${result.mergedHeroSkinRecordIds.size} bản ghi heroSkin.bytes"
            } else {
                ""
            }
            _state.update {
                it.copy(
                    vaultPacks = refreshed,
                    selectedMixIds = emptySet(),
                    lastMixedPack = result,
                    statusMessage = "Đã tạo Gói Mix \"${result.entry.title}\" từ ${result.mergedPackCount} gói$mergedHint!",
                )
            }
        }
    }

    fun deleteVaultPack(packId: String) {
        val current = _state.value
        val target = current.vaultPacks.firstOrNull { it.id == packId }
        if (target != null && target.sha256 in current.activeSafTrialProtectedShas) {
            _state.update {
                it.copy(
                    errorMessage = "Gói \"${target.title}\" đang được dùng cho lượt cài thử SAF (${current.activeSafTrialLabel ?: "đang mở"}). Hãy khôi phục lượt thử trước khi xóa.",
                )
            }
            return
        }
        runJob("Đang xóa gói khỏi Kho…") {
            val refreshed = repository.deleteVaultPack(packId)
            _state.update {
                it.copy(
                    vaultPacks = refreshed,
                    selectedMixIds = it.selectedMixIds - packId,
                    lastMixedPack = it.lastMixedPack?.takeUnless { m -> m.entry.id == packId },
                    statusMessage = "Đã xóa gói khỏi Kho.",
                )
            }
        }
    }

    fun importOptionalDictionary(displayName: String, bytes: ByteArray) {
        runJob("Đang lưu từ điển Zstd hỗ trợ gộp MSES v7…") {
            repository.saveOptionalDictionary(displayName, bytes)
            optionalDictBytes = bytes
            _state.update {
                it.copy(
                    optionalDictName = displayName,
                    optionalDictSizeBytes = bytes.size,
                    statusMessage = "Đã lưu từ điển $displayName cho tính năng gộp heroSkin.bytes.",
                )
            }
        }
    }

    fun clearOptionalDictionary() {
        runJob("Đang xóa từ điển Zstd…") {
            repository.clearOptionalDictionary()
            optionalDictBytes = null
            _state.update {
                it.copy(
                    optionalDictName = null,
                    optionalDictSizeBytes = 0,
                    statusMessage = "Đã xóa từ điển Zstd tùy chọn.",
                )
            }
        }
    }

    suspend fun readVaultPackBytes(packId: String): ByteArray = repository.readVaultPackBytes(packId)

    suspend fun suggestedExportFileName(packId: String): String = repository.vaultPackFileName(packId)

    fun toggleRestoreHero(heroId: Int) {
        _state.update { s ->
            val next = if (heroId in s.selectedRestoreHeroIds) s.selectedRestoreHeroIds - heroId else s.selectedRestoreHeroIds + heroId
            s.copy(selectedRestoreHeroIds = next)
        }
    }

    fun clearRestoreHeroes() = _state.update { it.copy(selectedRestoreHeroIds = emptySet()) }
    fun setRestoreIncludeLua(include: Boolean) = _state.update { it.copy(restoreIncludeLua = include) }
    fun setRestoreIncludeManifest(include: Boolean) = _state.update { it.copy(restoreIncludeManifest = include) }

    fun createHeroRestorePack(versionName: String, apkFiles: List<File>) {
        val selected = _state.value.selectedRestoreHeroIds
        if (selected.isEmpty()) {
            _state.update { it.copy(errorMessage = "Hãy chọn ít nhất 1 tướng cần khôi phục dữ liệu gốc.") }
            return
        }
        runJob("Đang trích bản gốc sạch từ APK Liên Quân cho ${selected.size} tướng…") {
            val result = repository.buildHeroRestorePack(
                versionName = versionName,
                apkFiles = apkFiles,
                heroIds = selected,
                includeManifest = _state.value.restoreIncludeManifest,
            )
            _state.update {
                it.copy(
                    lastRestoreResult = result,
                    statusMessage = "Đã tạo gói Khôi phục gốc cho ${selected.size} tướng (${result.restoredPaths.size} tệp gốc khớp 100% CRC32).",
                )
            }
        }
    }

    fun createFullRestorePack(
        versionName: String,
        apkFiles: List<File>,
        onReady: (RestorePackResult) -> Unit = {},
    ) {
        val current = _state.value
        runJob("Đang tạo gói Khôi phục gốc từ APK Liên Quân…") {
            val result = repository.buildFullRestorePack(
                versionName = versionName,
                apkFiles = apkFiles,
                includeLuaPackages = current.restoreIncludeLua,
                includeManifest = current.restoreIncludeManifest,
            )
            _state.update {
                it.copy(
                    lastRestoreResult = result,
                    statusMessage = "Đã tạo gói Khôi phục gốc (${result.restoredPaths.size} tệp sạch từ APK).",
                )
            }
            onReady(result)
        }
    }

    fun createSmartRestoreFromZip(
        versionName: String,
        apkFiles: List<File>,
        displayName: String,
        openChannel: (() -> Pair<Closeable, SeekableByteChannel>?)? = null,
        openStream: () -> InputStream,
        onReady: (RestorePackResult) -> Unit = {},
    ) {
        runJob("Đang tạo gói Xóa mod từ $displayName…") {
            val report = repository.inspectExternalArchive(
                displayName = displayName,
                openChannel = openChannel,
                openStream = openStream,
                resourceVersion = _state.value.resourceVersion.ifBlank { "1.64.1" },
                extraDirectory = _state.value.extraDirectory.ifBlank { "2019.V2" },
            )
            val result = repository.buildSmartRestoreFromReport(
                versionName = versionName,
                apkFiles = apkFiles,
                modReport = report,
                includeManifest = _state.value.restoreIncludeManifest,
            )
            val dlcNote = if (result.requiresInGameRepair) {
                " · ${result.residualFilesOutsideApk.size} tệp DLC ngoài APK cần bấm Sửa chữa trong game"
            } else {
                ""
            }
            _state.update {
                it.copy(
                    inspectionReport = report,
                    lastRestoreResult = result,
                    statusMessage = "Đã lấy ${result.restoredPaths.size}/${report.entries.size} tệp gốc từ APK$dlcNote.",
                )
            }
            onReady(result)
        }
    }

    fun createSmartRestoreFromInspectedReport(
        versionName: String,
        apkFiles: List<File>,
        onDone: () -> Unit = {},
    ) {
        val report = _state.value.inspectionReport ?: return
        runJob("Đang đối chiếu ${report.archiveName} với APK Liên Quân gốc…") {
            val result = repository.buildSmartRestoreFromReport(
                versionName = versionName,
                apkFiles = apkFiles,
                modReport = report,
                includeManifest = _state.value.restoreIncludeManifest,
            )
            _state.update {
                it.copy(
                    lastRestoreResult = result,
                    statusMessage = "Đã tạo gói Khôi phục ngược từ ${report.archiveName}: ${result.restoredPaths.size}/${report.entries.size} tệp gốc từ APK.",
                )
            }
            onDone()
        }
    }

    fun saveLastRestoreToVault() {
        val result = _state.value.lastRestoreResult ?: return
        runJob("Đang lưu gói Khôi phục gốc vào Kho…") {
            val entry = repository.saveRestorePackToVault(result)
            val refreshed = repository.loadVaultPacks()
            _state.update {
                it.copy(
                    vaultPacks = refreshed,
                    statusMessage = "Đã lưu \"${entry.title}\" vào Kho gói trên máy.",
                )
            }
        }
    }

    suspend fun readLastRestoreBytes(): ByteArray? {
        val result = _state.value.lastRestoreResult ?: return null
        return repository.readRestorePackBytes(result)
    }

    private fun runJob(busyLabel: String, block: suspend () -> Unit) {
        scope.launch {
            _state.update { it.copy(busy = true, statusMessage = busyLabel, errorMessage = null) }
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update {
                    it.copy(errorMessage = e.message ?: e::class.java.simpleName, statusMessage = null)
                }
            } finally {
                _state.update { it.copy(busy = false, installStage = InstallStage.IDLE) }
            }
        }
    }
}
