package com.lunarmod.app

import com.lunarmod.app.data.ModHubRepository
import com.lunarmod.app.data.VaultPackEntry
import com.lunarmod.app.feature.installer.AccessBackend
import com.lunarmod.app.feature.installer.AccessBackendException
import com.lunarmod.app.feature.installer.AccessErrorCategory
import com.lunarmod.app.feature.installer.AuthorizedDestinationManager
import com.lunarmod.app.feature.installer.BackendReadiness
import com.lunarmod.app.feature.installer.BackendStatus
import com.lunarmod.app.feature.installer.CompatibilitySeverity
import com.lunarmod.app.feature.installer.ControlLayer
import com.lunarmod.app.feature.installer.DestinationGrantSource
import com.lunarmod.app.feature.installer.DestinationPolicy
import com.lunarmod.app.feature.installer.DestinationProbeResult
import com.lunarmod.app.feature.installer.GameClientBuild
import com.lunarmod.app.feature.installer.GameResourceProfile
import com.lunarmod.app.feature.installer.GameResourceTarget
import com.lunarmod.app.feature.installer.InstallStage
import com.lunarmod.app.feature.installer.InstallerConfigStore
import com.lunarmod.app.feature.installer.PackageCompatibilityChecker
import com.lunarmod.app.feature.installer.PackageConflictException
import com.lunarmod.app.feature.installer.PackageFileSession
import com.lunarmod.app.feature.installer.PackageIncompatibleException
import com.lunarmod.app.feature.installer.SessionAccessMode
import com.lunarmod.app.feature.installer.TransactionState
import com.lunarmod.app.feature.installer.UnifiedPackageInstaller
import com.lunarmod.app.feature.installer.classifyOsErrno
import org.junit.Assert.assertNull
import com.lunarmod.resourcekit.ModPackExportFormat
import com.lunarmod.resourcekit.ModPackageBuilder
import com.lunarmod.resourcekit.SkinGenerationManifest
import com.lunarmod.resourcekit.SkinPackageKind
import com.lunarmod.resourcekit.VersionedSkinMapping
import com.lunarmod.resourcekit.VerifiedModPayload
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UnifiedPackageInstallerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private class MemoryConfig(
        override var preferredBackend: AccessBackend = AccessBackend.SAF,
        override var userSelectedBackend: Boolean = false,
        override var safTreeUri: String? = "content://com.android.externalstorage.documents/tree/primary:Download/MockSaf",
        override var shizukuDestinationPath: String? = "Download/LunarMod-Shizuku-Test",
        override var rootDestinationPath: String? = "Download/LunarMod-Root-Test",
    ) : InstallerConfigStore

    private class FakePackageFileSession(
        override val backend: AccessBackend,
        override val executorUid: Int?,
        private val rootDir: File,
        private val failOnWritePath: String? = null,
        private var remainingWriteFailures: Int = if (failOnWritePath != null) 1 else 0,
        override val destinationKey: String = rootDir.absolutePath,
    ) : PackageFileSession {
        override val destinationLabel: String = "Download/${rootDir.name}"

        override fun exists(relativePath: String): Boolean = File(rootDir, relativePath).isFile

        override fun readToFile(relativePath: String, destination: File, maxBytes: Long): Long {
            val src = File(rootDir, relativePath)
            check(src.isFile) { "Missing $relativePath" }
            require(src.length() <= maxBytes) { "Resource data exceeds the size limit" }
            destination.parentFile?.mkdirs()
            src.copyTo(destination, overwrite = true)
            return destination.length()
        }

        override fun writeFromFile(relativePath: String, source: File, expectedBytes: Long) {
            if (failOnWritePath != null && relativePath == failOnWritePath && remainingWriteFailures > 0) {
                remainingWriteFailures--
                throw IOException("Simulated I/O failure on $relativePath")
            }
            val dst = File(rootDir, relativePath)
            dst.parentFile?.mkdirs()
            source.copyTo(dst, overwrite = true)
            check(dst.length() == expectedBytes)
        }

        override fun deleteAndPrune(relativePath: String): Boolean {
            val dst = File(rootDir, relativePath)
            if (!dst.isFile) return false
            val deleted = dst.delete()
            var parent = dst.parentFile
            while (parent != null && parent != rootDir && parent.list().isNullOrEmpty()) {
                parent.delete()
                parent = parent.parentFile
            }
            return deleted
        }

        override fun detectedResourceVersions(): List<String> =
            File(rootDir, "Resources").listFiles()
                ?.filter { it.isDirectory && DestinationPolicy.isVersionDirName(it.name) }
                ?.map { it.name }
                ?.sorted()
                .orEmpty()

        override fun close() = Unit
    }

    private fun buildPack(
        name: String,
        heroId: Int,
        payloads: Map<String, ByteArray>,
        version: String = "1.64.1",
        format: ModPackExportFormat = ModPackExportFormat.VERSIONED_WITH_MANIFEST,
    ): File {
        val zip = temp.newFile("$name-${System.nanoTime()}.zip")
        ModPackageBuilder.buildVersionedPack(
            outputZip = zip.toPath(),
            title = name,
            resourceVersion = version,
            payloads = payloads,
            skinMappings = listOf(VersionedSkinMapping(heroId, heroId * 100, heroId * 100 + 9)),
            exportFormat = format,
        )
        return zip
    }

    @Test
    fun installsBacksUpVerifiesAndRestoresAcrossAllFourBackends() = runTest {
        val repo = ModHubRepository(temp.newFolder("vault-all"), temp.newFolder("cache-all"))
        val installerRoot = temp.newFolder("inst-all")
        val stageRoot = temp.newFolder("stage-all")

        val backendDirs = AccessBackend.entries.associateWith { temp.newFolder("dest-${it.name}") }
        val uids = mapOf(
            AccessBackend.SAF to null,
            AccessBackend.SHIZUKU to 2000,
            AccessBackend.WIRELESS_ADB to null,
            AccessBackend.ROOT to 0,
        )
        val config = MemoryConfig()
        val installer = UnifiedPackageInstaller(
            installerRoot = installerRoot,
            cacheRoot = stageRoot,
            config = config,
            stageVaultPayload = { entry, dest -> repo.stageVaultPayload(entry, dest) },
            resolveVaultArchive = { entry -> repo.vaultArchiveFile(entry) },
            openSessionFor = { backend, _, _ ->
                FakePackageFileSession(backend, uids[backend], backendDirs.getValue(backend))
            },
            inspectBackendImpl = { backend ->
                BackendStatus(backend, BackendReadiness.READY, "Ready", executorUid = uids[backend])
            },
        )

        val relExisting = "Resources/1.64.1/Databin/Client/Actor/heroSkin.bytes"
        val relRef = "Resources/1.64.1/AssetRefs/Hero/150_AssetRef.bytes"
        val relPrefab = "Resources/1.64.1/Prefab_Characters/Prefab_Hero/Actor_150_Infos.bytes"
        val relNew = "Resources/1.64.1/AssetBundle/150_skin9.assetbundle"
        val zip = buildPack(
            "Nakroth Unified",
            150,
            mapOf(
                relExisting to "modded-heroskin".encodeToByteArray(),
                relRef to "modded-ref".encodeToByteArray(),
                relPrefab to "modded-infos".encodeToByteArray(),
                relNew to "modded-bundle".encodeToByteArray(),
            ),
        )
        val vaultPack = repo.importZipToVault(zip.name, { zip.inputStream() })

        for (backend in AccessBackend.entries) {
            val destRoot = backendDirs.getValue(backend)
            val preExisting = File(destRoot, relExisting).apply {
                parentFile?.mkdirs()
                writeText("original-heroskin-${backend.name}")
            }

            val stages = ArrayList<InstallStage>()
            val outcome = installer.install(vaultPack, backendOverride = backend, targetGameVersion = "1.64.1") {
                stages.add(it)
            }
            assertEquals(backend, outcome.record.backend)
            assertEquals(uids[backend], outcome.record.executorUid)
            assertEquals(1, outcome.backedUpFileCount)
            assertEquals(3, outcome.createdFileCount)
            assertEquals(TransactionState.INSTALLED, outcome.record.state)
            assertNotNull(outcome.compatibilityReport)
            assertTrue(outcome.compatibilityReport!!.canInstall)
            assertTrue(InstallStage.CHECKING_COMPATIBILITY in stages)
            assertTrue(InstallStage.BACKING_UP in stages && InstallStage.VERIFYING in stages)
            assertEquals("modded-heroskin", preExisting.readText())
            assertEquals("modded-bundle", File(destRoot, relNew).readText())

            val verifyOk = installer.verifyInstalled(outcome.record.transactionId)
            assertTrue(verifyOk.passed)
            assertEquals(4, verifyOk.verifiedCount)

            File(destRoot, relNew).writeText("corrupted")
            val verifyTampered = installer.verifyInstalled(outcome.record.transactionId)
            assertFalse(verifyTampered.passed)
            assertEquals(listOf(relNew), verifyTampered.mismatchedPaths)

            val restore = installer.restoreInstalled(outcome.record.transactionId)
            assertEquals(1, restore.restoredBackupCount)
            assertEquals(3, restore.deletedNewFileCount)
            assertEquals("original-heroskin-${backend.name}", preExisting.readText())
            assertFalse(File(destRoot, relNew).exists())
            assertFalse(File(destRoot, "Resources/1.64.1/AssetBundle").exists())
            assertTrue(installer.loadInstalledPacks().isEmpty())
        }
    }

    @Test
    fun installsAndRestoresTheStudioTextureOverlayOnAnOwnedFilesystem() = runTest {
        val trialPath = System.getenv("LUNARMOD_TEXTURE_TRIAL_DIR")
        assumeTrue(trialPath != null)
        val trial = File(requireNotNull(trialPath))
        val packArchive = File(trial, "studio-package.zip")
        val baseline = File(trial, "preview.assetbundle")
        val (path, expectedHash) = ZipFile(packArchive).use { zip ->
            val entry = zip.entries().toList().single()
            entry.name to VerifiedModPayload.sha256(zip.getInputStream(entry).use { it.readBytes() })
        }
        val repository = ModHubRepository(temp.newFolder(), temp.newFolder())
        val ownedDestination = temp.newFolder("texture-runtime-target")
        val target = File(ownedDestination, path).apply {
            parentFile?.mkdirs()
            baseline.copyTo(this)
        }
        val installer = UnifiedPackageInstaller(
            installerRoot = temp.newFolder(), cacheRoot = temp.newFolder(), config = MemoryConfig(),
            stageVaultPayload = { entry, root -> repository.stageVaultPayload(entry, root) },
            resolveVaultArchive = { repository.vaultArchiveFile(it) },
            openSessionFor = { backend, _, _ -> FakePackageFileSession(backend, null, ownedDestination) },
            inspectBackendImpl = { BackendStatus(it, BackendReadiness.READY, "Test fixture") },
        )
        val pack = repository.importZipToVault(packArchive.name, { packArchive.inputStream() })
        val installed = installer.install(pack)
        assertEquals(1, installed.backedUpFileCount)
        assertEquals(0, installed.createdFileCount)
        assertTrue(installed.compatibilityReport?.packageVerified == true)
        assertTrue(installer.verifyInstalled(installed.record.transactionId).passed)
        assertEquals(expectedHash, VerifiedModPayload.sha256(target.toPath()))
        target.copyTo(File(trial, "transaction-installed.assetbundle"), overwrite = true)
        val restored = installer.restoreInstalled(installed.record.transactionId)
        assertEquals(1, restored.restoredBackupCount)
        assertEquals(VerifiedModPayload.sha256(baseline.toPath()), VerifiedModPayload.sha256(target.toPath()))
        assertTrue(installer.loadInstalledPacks().isEmpty())
        target.copyTo(File(trial, "transaction-restored.assetbundle"), overwrite = true)
    }

    @Test
    fun rollsBackOnWriteFailureDetectsConflictsAndUnwindsLifo() = runTest {
        val repo = ModHubRepository(temp.newFolder("vault-rb"), temp.newFolder("cache-rb"))
        val destRoot = temp.newFolder("dest-rb")
        val relA = "Resources/1.64.1/AssetRefs/Hero/150_AssetRef.bytes"
        val relB = "Resources/1.64.1/Databin/Client/Actor/heroSkin.bytes"
        val relC = "Resources/1.64.1/AssetBundle/190_skin5.assetbundle"

        File(destRoot, relB).apply {
            parentFile?.mkdirs()
            writeText("base-heroskin")
        }

        // 1. Mid-write failure on relB triggers automatic rollback of relA and preserves base-heroskin.
        val failingInstaller = UnifiedPackageInstaller(
            installerRoot = temp.newFolder("inst-fail"),
            cacheRoot = temp.newFolder("stage-fail"),
            config = MemoryConfig(preferredBackend = AccessBackend.SHIZUKU),
            stageVaultPayload = { entry, dest -> repo.stageVaultPayload(entry, dest) },
            resolveVaultArchive = { entry -> repo.vaultArchiveFile(entry) },
            openSessionFor = { backend, _, _ ->
                FakePackageFileSession(backend, 2000, destRoot, failOnWritePath = relB)
            },
            inspectBackendImpl = { b -> BackendStatus(b, BackendReadiness.READY, "Ready", executorUid = 2000) },
        )
        val zip1 = buildPack("Fail Pack", 150, mapOf(relA to "new-assetref".encodeToByteArray(), relB to "mod-heroskin-1".encodeToByteArray()))
        val pack1 = repo.importZipToVault(zip1.name, { zip1.inputStream() })

        val err = runCatching { failingInstaller.install(pack1) }.exceptionOrNull()
        assertTrue(err?.message.orEmpty().contains("tự động hoàn tác"))
        assertEquals("base-heroskin", File(destRoot, relB).readText())
        assertFalse(File(destRoot, relA).exists())
        assertTrue(failingInstaller.loadInstalledPacks().isEmpty())

        // 2. Overlapping second pack stops with PackageConflictException (suggesting Mix) unless explicitly confirmed.
        val okInstaller = UnifiedPackageInstaller(
            installerRoot = temp.newFolder("inst-lifo"),
            cacheRoot = temp.newFolder("stage-lifo"),
            config = MemoryConfig(preferredBackend = AccessBackend.SHIZUKU),
            stageVaultPayload = { entry, dest -> repo.stageVaultPayload(entry, dest) },
            resolveVaultArchive = { entry -> repo.vaultArchiveFile(entry) },
            openSessionFor = { backend, _, _ -> FakePackageFileSession(backend, 2000, destRoot) },
            inspectBackendImpl = { b -> BackendStatus(b, BackendReadiness.READY, "Ready", executorUid = 2000) },
        )
        val zip2 = buildPack("Pack 2", 190, mapOf(relB to "mod-heroskin-2".encodeToByteArray(), relC to "bundle-190".encodeToByteArray()))
        val pack2 = repo.importZipToVault(zip2.name, { zip2.inputStream() })

        val firstInstall = okInstaller.install(pack1)
        assertEquals("mod-heroskin-1", File(destRoot, relB).readText())

        val conflictErr = runCatching { okInstaller.install(pack2, allowConflictOverwrite = false) }.exceptionOrNull()
        assertTrue(conflictErr is PackageConflictException)
        val conflictReport = (conflictErr as PackageConflictException).report
        assertEquals(1, conflictReport.conflictsWithInstalled.size)
        assertEquals(relB, conflictReport.conflictsWithInstalled.single().relativePath)
        assertTrue(conflictReport.canSuggestMix)
        assertEquals("mod-heroskin-1", File(destRoot, relB).readText())

        // Confirmed overwrite backs up pack1's relB and unwinds cleanly in LIFO order.
        okInstaller.install(pack2, allowConflictOverwrite = true)
        assertEquals("mod-heroskin-2", File(destRoot, relB).readText())
        assertEquals(2, okInstaller.loadInstalledPacks().size)
        val unorderedRestore = runCatching { okInstaller.restoreInstalled(firstInstall.record.transactionId) }.exceptionOrNull()
        assertTrue(unorderedRestore?.message.orEmpty().contains("Pack 2"))
        assertEquals("mod-heroskin-2", File(destRoot, relB).readText())

        val restoredAll = okInstaller.restoreAll()
        assertEquals(2, restoredAll.size)
        assertEquals("base-heroskin", File(destRoot, relB).readText())
        assertFalse(File(destRoot, relA).exists())
        assertFalse(File(destRoot, relC).exists())
        assertTrue(okInstaller.loadInstalledPacks().isEmpty())
    }

    @Test
    fun destinationPolicySeparatesInternalPolicyFromOsProtectionAndAllowsFlexiblePermittedTargets() {
        // Flexible user-permitted directories outside Download/ and Documents/ are accepted by Layer 1 policy.
        assertEquals("LunarMod-Packs", DestinationPolicy.validateRelativeDestination("LunarMod-Packs/"))
        assertEquals("Games/LunarMod/Skins", DestinationPolicy.validateRelativeDestination("Games\\LunarMod\\Skins"))
        assertEquals("Download/LunarMod-Packs", DestinationPolicy.validateRelativeDestination("/storage/emulated/0/Download/LunarMod-Packs/"))
        assertEquals("Documents/AoV/Trial", DestinationPolicy.validateRelativeDestination("/sdcard/Documents/AoV/Trial"))
        assertEquals("Pictures/LunarMod-Assets", DestinationPolicy.validateRelativeDestination("Pictures/LunarMod-Assets"))
        assertEquals(
            "Android/media/com.lunarmod.app/packs",
            DestinationPolicy.validateRelativeDestination("Android/media/com.lunarmod.app/packs"),
        )
        assertEquals(
            "Android/data/com.example.target/files/Resources",
            DestinationPolicy.validateRelativeDestination("Android/data/com.example.target/files/Resources"),
        )

        // Bare shared/system container roots are rejected by INTERNAL_POLICY as POLICY_DENIED (NOT SCOPED_STORAGE).
        for (bareRoot in listOf("Download", "Documents", "Android", "Android/data", "Android/obb", "/storage/emulated/0", "/system/app")) {
            val denied = runCatching {
                DestinationPolicy.validateRelativeDestination(bareRoot)
            }.exceptionOrNull() as? AccessBackendException
            assertNotNull("Expected POLICY_DENIED for $bareRoot", denied)
            assertEquals("Wrong category for $bareRoot", AccessErrorCategory.POLICY_DENIED, denied!!.category)
            assertEquals("Wrong layer for $bareRoot", ControlLayer.INTERNAL_POLICY, denied.controlLayer)
        }

        // Path traversal and unsafe segments fail closed as IMPLEMENTATION under INTERNAL_POLICY.
        for (unsafe in listOf("", "Download/../Android/data", "./LunarMod", "Games/a:b", "Games/bad\u0000name")) {
            val err = runCatching {
                DestinationPolicy.validateRelativeDestination(unsafe)
            }.exceptionOrNull() as? AccessBackendException
            assertNotNull("Expected IMPLEMENTATION error for $unsafe", err)
            assertEquals("Wrong category for $unsafe", AccessErrorCategory.IMPLEMENTATION, err!!.category)
            assertEquals("Wrong layer for $unsafe", ControlLayer.INTERNAL_POLICY, err.controlLayer)
        }
    }

    @Test
    fun osErrnoClassificationReportsAccessDeniedInsteadOfGuessingSelinux() {
        val eacces = classifyOsErrno(13, 2000, "Android/data/com.example.app/files")
        assertEquals(ControlLayer.OS_PROTECTION, eacces.controlLayer)
        assertEquals(AccessErrorCategory.ACCESS_DENIED, eacces.category)

        val eperm = classifyOsErrno(1, 2000, "Games/Restricted")
        assertEquals(ControlLayer.OS_PROTECTION, eperm.controlLayer)
        assertEquals(AccessErrorCategory.ACCESS_DENIED, eperm.category)

        val enoent = classifyOsErrno(2, 2000, "Games/Missing")
        assertEquals(ControlLayer.OS_PROTECTION, enoent.controlLayer)
        assertEquals(AccessErrorCategory.FILESYSTEM, enoent.category)

        val eloop = classifyOsErrno(40, 2000, "Games/Symlink")
        assertEquals(ControlLayer.OS_PROTECTION, eloop.controlLayer)
        assertEquals(AccessErrorCategory.FILESYSTEM, eloop.category)
    }

    @Test
    fun authorizedDestinationManagerReplacesUuidWorkspacesAndVerifiesAccessBeforeTransactions() = runTest {
        val repo = ModHubRepository(temp.newFolder("vault-auth"), temp.newFolder("cache-auth"))
        val destRoot = temp.newFolder("dest-auth")

        // 1. Fresh config has NO auto-generated UUID destination; returns null until authorized.
        val emptyConfig = MemoryConfig(
            preferredBackend = AccessBackend.SHIZUKU,
            safTreeUri = null,
            shizukuDestinationPath = null,
            rootDestinationPath = null,
        )
        val manager = AuthorizedDestinationManager(emptyConfig, safSharedPathProvider = { null })
        assertNull(manager.resolve(AccessBackend.SHIZUKU))
        assertNull(manager.resolve(AccessBackend.ROOT))
        assertNull(manager.resolve(AccessBackend.SAF))

        // 2. When SAF is granted, Shizuku and Root can inherit it cleanly without inventing UUID workspaces.
        emptyConfig.safTreeUri = "content://com.android.externalstorage.documents/tree/primary:Games/LunarMod"
        val inheritedManager = AuthorizedDestinationManager(
            config = emptyConfig,
            safLabelProvider = { "Games/LunarMod" },
            safSharedPathProvider = { "Games/LunarMod" },
        )
        val inherited = inheritedManager.resolve(AccessBackend.SHIZUKU)
        assertNotNull(inherited)
        assertEquals("Games/LunarMod", inherited!!.displayPath)
        assertEquals(DestinationGrantSource.INHERITED_FROM_SAF, inherited.grantSource)

        // 3. Pre-transaction access verification blocks install on read-only OS-restricted target before writes,
        //    while verifyInstalled (READ_ONLY) succeeds when readable=true & writable=false.
        var writableNow = true
        val config = MemoryConfig(
            preferredBackend = AccessBackend.ROOT,
            safTreeUri = null,
            shizukuDestinationPath = null,
            rootDestinationPath = null,
        )
        val installer = UnifiedPackageInstaller(
            installerRoot = temp.newFolder("inst-auth"),
            cacheRoot = temp.newFolder("stage-auth"),
            config = config,
            stageVaultPayload = { entry, dest -> repo.stageVaultPayload(entry, dest) },
            resolveVaultArchive = { entry -> repo.vaultArchiveFile(entry) },
            openSessionFor = { backend, _, _ -> FakePackageFileSession(backend, 0, destRoot) },
            inspectBackendImpl = { b -> BackendStatus(b, BackendReadiness.READY, "Ready", executorUid = 0) },
            probeBackendImpl = { _, customPath, _, _ ->
                val target = customPath ?: config.rootDestinationPath.orEmpty()
                DestinationProbeResult(
                    destinationRelPath = target,
                    canonicalPath = "/storage/emulated/0/$target",
                    reachable = true,
                    readable = true,
                    writable = writableNow,
                    executorUid = 0,
                    controlLayer = if (writableNow) ControlLayer.NONE else ControlLayer.OS_PROTECTION,
                    errorCategory = if (writableNow) AccessErrorCategory.NONE else AccessErrorCategory.ACCESS_DENIED,
                    errno = if (writableNow) null else 13,
                    message = if (writableNow) "OK" else "OS denied write (EACCES)",
                )
            },
        )
        val zip = buildPack(
            "Root Custom Target",
            150,
            mapOf("Resources/1.64.1/AssetRefs/Hero/150_AssetRef.bytes" to "ref-150".encodeToByteArray()),
        )
        val pack = repo.importZipToVault(zip.name, { zip.inputStream() })

        // Unconfigured destination fails closed at VERIFYING_ACCESS (BACKEND_ACCESS · PERMISSION).
        val unconfiguredErr = runCatching { installer.install(pack, backendOverride = AccessBackend.ROOT) }.exceptionOrNull() as? AccessBackendException
        assertNotNull(unconfiguredErr)
        assertEquals(ControlLayer.BACKEND_ACCESS, unconfiguredErr!!.controlLayer)
        assertEquals(AccessErrorCategory.PERMISSION, unconfiguredErr.category)

        // User explicitly authorizes a flexible non-Download destination for Root.
        val probeSaved = installer.setDestination(AccessBackend.ROOT, "Games/LunarMod-Root")
        assertEquals("Games/LunarMod-Root", probeSaved.destinationRelPath)
        assertEquals("Games/LunarMod-Root", installer.authorizedDestination(AccessBackend.ROOT)?.displayPath)
        assertEquals(DestinationGrantSource.ROOT_USER_SELECTED, installer.authorizedDestination(AccessBackend.ROOT)?.grantSource)

        // Read-only OS restriction fails closed BEFORE writing anything.
        writableNow = false
        val readOnlyErr = runCatching { installer.install(pack, backendOverride = AccessBackend.ROOT) }.exceptionOrNull() as? AccessBackendException
        assertNotNull(readOnlyErr)
        assertEquals(ControlLayer.OS_PROTECTION, readOnlyErr!!.controlLayer)
        assertEquals(AccessErrorCategory.ACCESS_DENIED, readOnlyErr.category)
        assertTrue(installer.loadInstalledPacks().isEmpty())

        // Once writable, install succeeds; flipping back to read-only still allows READ_ONLY verifyInstalled!
        writableNow = true
        val stages = ArrayList<InstallStage>()
        val outcome = installer.install(pack, backendOverride = AccessBackend.ROOT) { stages.add(it) }
        assertTrue(InstallStage.VERIFYING_ACCESS in stages)

        writableNow = false
        val verifyReadOnly = installer.verifyInstalled(outcome.record.transactionId)
        assertTrue(verifyReadOnly.passed)

        // Restore requires write and fails closed while read-only, keeping backups intact.
        val restoreBlocked = runCatching { installer.restoreInstalled(outcome.record.transactionId) }.exceptionOrNull() as? AccessBackendException
        assertNotNull(restoreBlocked)
        assertEquals(AccessErrorCategory.ACCESS_DENIED, restoreBlocked!!.category)
        assertEquals(1, installer.loadInstalledPacks().size)

        // Once writable again, restore succeeds cleanly.
        writableNow = true
        val restored = installer.restoreInstalled(outcome.record.transactionId)
        assertEquals(1, restored.deletedNewFileCount)
        assertTrue(installer.loadInstalledPacks().isEmpty())
    }

    @Test
    fun autoPreferredBackendChoosesReadyShizukuUntilUserSelectsExplicitly() {
        val repo = ModHubRepository(temp.newFolder("vault-auto"), temp.newFolder("cache-auto"))
        val config = MemoryConfig(preferredBackend = AccessBackend.SAF, userSelectedBackend = false)
        val installer = UnifiedPackageInstaller(
            installerRoot = temp.newFolder("inst-auto"),
            cacheRoot = temp.newFolder("stage-auto"),
            config = config,
            stageVaultPayload = { entry, dest -> repo.stageVaultPayload(entry, dest) },
            openSessionFor = { b, _, _ -> FakePackageFileSession(b, 2000, temp.newFolder()) },
            inspectBackendImpl = { b -> BackendStatus(b, BackendReadiness.NEEDS_SETUP, "Not ready") },
        )

        val states = mapOf(
            AccessBackend.SAF to BackendStatus(AccessBackend.SAF, BackendReadiness.NEEDS_SETUP, "No SAF"),
            AccessBackend.SHIZUKU to BackendStatus(AccessBackend.SHIZUKU, BackendReadiness.READY, "UID 2000", executorUid = 2000),
            AccessBackend.WIRELESS_ADB to BackendStatus(AccessBackend.WIRELESS_ADB, BackendReadiness.NEEDS_SETUP, "Off"),
            AccessBackend.ROOT to BackendStatus(AccessBackend.ROOT, BackendReadiness.UNAVAILABLE, "No root"),
        )
        assertEquals(AccessBackend.SHIZUKU, installer.resolveAutoPreferredBackend(states))

        // Explicit user selection is respected even when SAF needs setup.
        installer.preferredBackend = AccessBackend.SAF
        assertEquals(AccessBackend.SAF, installer.resolveAutoPreferredBackend(states))
    }

    @Test
    fun gameTargetChecksRealArchiveAgainstBaselineAndReusesVerifiedRestore() = runTest {
        val samples = File("D:/Games/LunarMod-Lab/artifacts/skin-15009-1.64.1")
        val archive = File(samples, "LunarMod-15009-1.64.1-reference-trial.zip")
        val originals = File(samples, "input")
        assumeTrue(archive.isFile && originals.isDirectory)
        val rootPath = GameResourceTarget.RESOURCE_ROOT
        val destination = temp.newFolder("game-target")
        val installerRoot = temp.newFolder("game-installer")
        val cache = temp.newFolder("game-cache")
        val repo = ModHubRepository(temp.newFolder("game-vault"), cache)
        val pack = repo.importZipToVault(archive.name, { archive.inputStream() })
        val client = GameClientBuild("1.64.1.14", 181013064L)
        var detectedClient = client
        val marker = File(destination, "Resources/1.64.1/version.txt").apply {
            checkNotNull(parentFile).mkdirs()
            writeText("1.64.1.15|1823833")
        }
        val originalPaths = listOf(
            "Resources/1.64.1/AssetRefs/Hero/150_AssetRef.bytes",
            "Resources/1.64.1/Prefab_Characters/Actor_150_Infos.pkg.bytes",
        )
        val dependency = "Resources/1.64.1/Databin/Client/Actor/heroSkin.bytes"
        val profile = GameResourceProfile(
            authorizationReference = "JVM test of the project-owned temporary destination",
            client = client, resourceVersion = "1.64.1", extraDirectory = null,
            resourceMarkerSha256 = UnifiedPackageInstaller.checksumFile(marker).first,
            archiveSha256 = pack.sha256,
            originalFiles = originalPaths.associateWith {
                File(originals, it).copyTo(File(destination, it))
                UnifiedPackageInstaller.checksumFile(File(originals, it)).first
            },
            externalDependencies = mapOf(dependency to UnifiedPackageInstaller.checksumFile(File(originals, dependency)).first),
        )
        val installer = UnifiedPackageInstaller(
            installerRoot = installerRoot,
            cacheRoot = cache,
            config = MemoryConfig(preferredBackend = AccessBackend.SHIZUKU, shizukuDestinationPath = rootPath),
            stageVaultPayload = { entry, dir -> repo.stageVaultPayload(entry, dir) },
            resolveVaultArchive = { entry -> repo.vaultArchiveFile(entry) },
            openSessionFor = { backend, scope, mode ->
                assertEquals(rootPath, scope)
                assertFalse(mode.createIfMissing)
                FakePackageFileSession(backend, 2000, destination, destinationKey = rootPath)
            },
            inspectBackendImpl = { BackendStatus(it, BackendReadiness.READY, "Test") },
            probeBackendImpl = { _, scope, create, writeProbe ->
                assertFalse(create)
                assertFalse(writeProbe)
                DestinationProbeResult(checkNotNull(scope), reachable = true, readable = true)
            },
            gameTarget = GameResourceTarget(detectClient = { detectedClient }, profiles = listOf(profile)),
        )

        val missing = runCatching { installer.install(pack) }.exceptionOrNull()
        assertTrue(missing is PackageIncompatibleException)
        assertEquals(listOf(dependency), (missing as PackageIncompatibleException).report.missingDependencies)
        assertTrue(installer.loadInstalledPacks().isEmpty())
        File(originals, dependency).copyTo(File(destination, dependency))

        val readiness = installer.checkCompatibility(pack, gameTargetOnly = true)
        assertTrue(readiness.packageVerified)
        assertTrue(readiness.canInstall)
        assertEquals("1.64.1.15", readiness.gameInventory?.resourceMarkers?.single()?.patchVersion)
        assertEquals(profile.resourceMarkerSha256, readiness.gameInventory?.resourceMarkers?.single()?.sha256)

        val outcome = installer.install(pack)
        assertEquals(2, outcome.backedUpFileCount)
        assertEquals(0, outcome.createdFileCount)
        assertTrue(installer.verifyInstalled(outcome.record.transactionId).passed)
        detectedClient = client.copy(versionCode = client.versionCode + 1)
        val changedClient = runCatching { installer.restoreInstalled(outcome.record.transactionId) }.exceptionOrNull()
        assertEquals(AccessErrorCategory.POLICY_DENIED, (changedClient as AccessBackendException).category)
        assertEquals(1, installer.loadInstalledPacks().size)
        detectedClient = client
        val restored = installer.restoreInstalled(outcome.record.transactionId)
        assertEquals(2, restored.restoredBackupCount)
        assertTrue(installer.loadInstalledPacks().isEmpty())
        for ((path, sha) in profile.originalFiles) {
            assertEquals(sha, UnifiedPackageInstaller.checksumFile(File(destination, path)).first)
        }

        // A patch change after writes prevents an unsafe rollback over a different game baseline.
        val patchChanged = runCatching {
            installer.install(pack, onStage = { stage ->
                if (stage == InstallStage.VERIFYING) marker.writeText("1.64.1.16|1823834")
            })
        }.exceptionOrNull()
        assertNotNull(patchChanged)
        val pending = installer.loadInstalledPacks().single()
        assertEquals(TransactionState.ROLLBACK_FAILED, pending.state)
        assertTrue(File(installerRoot, "backups/${pending.transactionId}/bak-0.bin").isFile)

        marker.writeText("1.64.1.15|1823833")
        assertEquals(2, installer.restoreInstalled(pending.transactionId).restoredBackupCount)
        assertTrue(installer.loadInstalledPacks().isEmpty())
        for ((path, sha) in profile.originalFiles) {
            assertEquals(sha, UnifiedPackageInstaller.checksumFile(File(destination, path)).first)
        }
    }

    @Test
    fun compatibilityCheckerValidatesRealArtifactsAndBlocksBrokenPackages() = runTest {
        val backupDir = temp.newFolder("compat-backups")

        // 1. Corrupt / tampered archive fails closed on INTEGRITY.
        val goodZip = buildPack(
            "Valid Nakroth",
            150,
            mapOf(
                "Resources/1.64.1/Databin/Client/Actor/heroSkin.bytes" to byteArrayOf(0x22, 0x4A, 0x67, 0x01, 0x04, 0x00, 0x00, 0x00, 0x11, 0x22),
                "Resources/1.64.1/AssetRefs/Hero/150_AssetRef.bytes" to "ref".encodeToByteArray(),
            ),
        )
        val (sha, _) = UnifiedPackageInstaller.checksumFile(goodZip)
        val entry = VaultPackEntry(
            id = "p1",
            title = "Valid Nakroth",
            fileName = goodZip.name,
            sha256 = sha,
            sizeBytes = goodZip.length(),
            resourceVersion = "1.64.1",
            heroIds = listOf(150),
            skinMappings = emptyList(),
            entryCount = 3,
            sourceLabel = "Test",
            addedAtEpochMs = 1L,
        )
        val destDir = temp.newFolder("compat-dest")
        val session = FakePackageFileSession(AccessBackend.SHIZUKU, 2000, destDir)

        val reportOk = PackageCompatibilityChecker.check(goodZip, entry, "1.64.1", emptyList(), session, backupDir)
        assertTrue(reportOk.canInstall)
        assertTrue(reportOk.packageVerified)
        assertEquals(1, reportOk.protectedInnerEntryCount)
        assertTrue(reportOk.missingDependencies.any { it.contains("Actor_150") })

        val research = ModPackageBuilder.buildVersionedPack(
            temp.root.toPath().resolve("research.zip"), "Studio reference", "1.64.1",
            mapOf("Resources/1.64.1/AssetRefs/Hero/150_AssetRef.bytes" to byteArrayOf(1, 2, 3)),
            generation = SkinGenerationManifest(SkinPackageKind.REFERENCE_ONLY, false, "1.64.1.15"),
        )
        val researchReport = PackageCompatibilityChecker.check(
            research.outputZip.toFile(),
            entry.copy(fileName = "research.zip", sha256 = research.archiveSha256, sizeBytes = research.archiveBytes),
            "1.64.1", emptyList(), session, backupDir,
        )
        assertTrue(researchReport.packageVerified)
        assertFalse(researchReport.canInstall)
        assertEquals("1.64.1.15", researchReport.archiveResourceRevision)
        assertEquals(CompatibilitySeverity.BLOCKING, researchReport.checks.first { it.id == "DEPENDENCIES" }.severity)

        // Version mismatch surfaces WARNING without falsely crashing.
        val reportMismatch = PackageCompatibilityChecker.check(goodZip, entry, "1.65.1", emptyList(), session, backupDir)
        assertTrue(reportMismatch.canInstall)
        assertEquals(CompatibilitySeverity.WARNING, reportMismatch.checks.first { it.id == "VERSION" }.severity)

        // Tampered Vault SHA-256 fails closed (BLOCKING).
        val tamperedEntry = entry.copy(sha256 = "0".repeat(64))
        val reportTampered = PackageCompatibilityChecker.check(goodZip, tamperedEntry, "1.64.1", emptyList(), session, backupDir)
        assertFalse(reportTampered.canInstall)
        assertFalse(reportTampered.packageVerified)
        assertEquals(CompatibilitySeverity.BLOCKING, reportTampered.checks.first { it.id == "INTEGRITY" }.severity)

        // Unsupported OTHER file path fails closed (BLOCKING).
        val badZip = temp.newFile("bad-other.zip")
        ZipOutputStream(FileOutputStream(badZip)).use { zos ->
            zos.putNextEntry(ZipEntry("Resources/1.64.1/Unknown/random.exe"))
            zos.write("nope".encodeToByteArray())
            zos.closeEntry()
        }
        val (badSha, _) = UnifiedPackageInstaller.checksumFile(badZip)
        val badEntry = entry.copy(id = "bad", fileName = badZip.name, sha256 = badSha, sizeBytes = badZip.length())
        val reportBad = PackageCompatibilityChecker.check(badZip, badEntry, "1.64.1", emptyList(), session, backupDir)
        assertFalse(reportBad.canInstall)
        assertEquals(CompatibilitySeverity.BLOCKING, reportBad.checks.first { it.id == "STRUCTURE" }.severity)

        // Real-world local artifact check (runs when lab sample is present on developer machine).
        val realRefZip = File("D:/Games/LunarMod-Lab/artifacts/skin-15009-1.64.1/LunarMod-15009-1.64.1-reference-trial.zip")
        if (realRefZip.isFile) {
            val (refSha, _) = UnifiedPackageInstaller.checksumFile(realRefZip)
            val realEntry = entry.copy(
                id = "real-15009",
                title = "Nakroth 15000 -> 15009 Reference",
                fileName = realRefZip.name,
                sha256 = refSha,
                sizeBytes = realRefZip.length(),
                heroIds = listOf(150),
            )
            val realReport = PackageCompatibilityChecker.check(realRefZip, realEntry, "1.64.1", emptyList(), session, backupDir)
            assertTrue("Expected real Nakroth reference ZIP to pass compatibility", realReport.canInstall)
            assertEquals("1.64.1", realReport.detectedVersion)
            assertEquals(2, realReport.entryCount)
            assertTrue("Real Actor_150_Infos.pkg.bytes and 150_AssetRef.bytes must satisfy hero 150 companions", realReport.missingDependencies.isEmpty())
            val gameReport = GameResourceTarget().assess(realReport, GameResourceTarget.RESOURCE_ROOT, session, backupDir)
            assertTrue(gameReport.packageVerified)
            assertFalse(gameReport.canInstall)
            assertEquals(CompatibilitySeverity.BLOCKING, gameReport.checks.first { it.id == "GAME_TARGET" }.severity)
        }

        val realSoundZip = File("D:/Games/LunarMod-research-direct-client/experiments/sandbox-target/direct-client/lunarmod-saf-pipeline/sound-sample.zip")
        if (realSoundZip.isFile) {
            val (sndSha, _) = UnifiedPackageInstaller.checksumFile(realSoundZip)
            val sndEntry = entry.copy(
                id = "real-sound-29",
                title = "Real 1.64.1 Databin Sample",
                fileName = realSoundZip.name,
                sha256 = sndSha,
                sizeBytes = realSoundZip.length(),
                heroIds = emptyList(),
            )
            val sndReport = PackageCompatibilityChecker.check(realSoundZip, sndEntry, "1.64.1", emptyList(), session, backupDir)
            assertTrue("Expected real 29-file 1.64.1 Databin ZIP to pass compatibility", sndReport.canInstall)
            assertEquals("1.64.1", sndReport.detectedVersion)
            assertEquals(29, sndReport.entryCount)
        }

        // Real-world encrypted ZIP check (must fail closed without attempting decryption).
        val realEncryptedZip = File("C:/Users/84387/Downloads/android_edras_van_tam_kiem_full.zip")
        if (realEncryptedZip.isFile) {
            val (encSha, _) = UnifiedPackageInstaller.checksumFile(realEncryptedZip)
            val encEntry = entry.copy(
                id = "real-enc",
                title = "Encrypted External ZIP",
                fileName = realEncryptedZip.name,
                sha256 = encSha,
                sizeBytes = realEncryptedZip.length(),
            )
            val encReport = PackageCompatibilityChecker.check(realEncryptedZip, encEntry, "1.64.1", emptyList(), session, backupDir)
            assertFalse("Encrypted external ZIP must be blocked fail-closed", encReport.canInstall)
            assertEquals(CompatibilitySeverity.BLOCKING, encReport.checks.first { it.id == "STRUCTURE" }.severity)
        }
    }
}
