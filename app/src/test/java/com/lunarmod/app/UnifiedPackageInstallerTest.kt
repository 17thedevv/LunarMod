package com.lunarmod.app

import com.lunarmod.app.data.ModHubRepository
import com.lunarmod.app.feature.installer.AccessBackend
import com.lunarmod.app.feature.installer.BackendReadiness
import com.lunarmod.app.feature.installer.BackendStatus
import com.lunarmod.app.feature.installer.InstallStage
import com.lunarmod.app.feature.installer.InstallerConfigStore
import com.lunarmod.app.feature.installer.PackageFileSession
import com.lunarmod.app.feature.installer.TransactionState
import com.lunarmod.app.feature.installer.UnifiedPackageInstaller
import com.lunarmod.resourcekit.ModPackageBuilder
import com.lunarmod.resourcekit.VersionedSkinMapping
import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UnifiedPackageInstallerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private class MemoryConfig(
        override var preferredBackend: AccessBackend = AccessBackend.SAF,
        override var safTreeUri: String? = "content://com.android.externalstorage.documents/tree/primary:Download/MockSaf",
        override var shizukuWorkspaceId: String? = "11111111-1111-4111-8111-111111111111",
        override var rootWorkspaceId: String? = "22222222-2222-4222-8222-222222222222",
    ) : InstallerConfigStore

    private class FakePackageFileSession(
        override val backend: AccessBackend,
        override val executorUid: Int?,
        private val rootDir: File,
        private val failOnWritePath: String? = null,
        private var remainingWriteFailures: Int = if (failOnWritePath != null) 1 else 0,
    ) : PackageFileSession {
        override val destinationKey: String = rootDir.absolutePath
        override val destinationLabel: String = "Download/${rootDir.name}"

        override fun exists(relativePath: String): Boolean = File(rootDir, relativePath).isFile

        override fun readToFile(relativePath: String, destination: File): Long {
            val src = File(rootDir, relativePath)
            check(src.isFile) { "Missing $relativePath" }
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

        override fun close() = Unit
    }

    private fun buildPack(repo: ModHubRepository, name: String, heroId: Int, payloads: Map<String, String>) = run {
        val zip = temp.newFile("$name-${System.nanoTime()}.zip")
        ModPackageBuilder.buildVersionedPack(
            outputZip = zip.toPath(),
            title = name,
            resourceVersion = "1.64.1",
            payloads = payloads.mapValues { it.value.encodeToByteArray() },
            skinMappings = listOf(VersionedSkinMapping(heroId, heroId * 100, heroId * 100 + 9)),
        )
        zip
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
            openSessionFor = { backend, _ ->
                FakePackageFileSession(backend, uids[backend], backendDirs.getValue(backend))
            },
            inspectBackendImpl = { backend ->
                BackendStatus(backend, BackendReadiness.READY, "Ready", executorUid = uids[backend])
            },
        )

        val relExisting = "Resources/1.64.1/Databin/Client/Actor/heroSkin.bytes"
        val relNew = "Resources/1.64.1/AssetBundle/150_skin9.assetbundle"
        val zip = buildPack(
            repo,
            "Nakroth Unified",
            150,
            mapOf(relExisting to "modded-heroskin", relNew to "modded-bundle"),
        )
        val vaultPack = repo.importZipToVault(zip.name, { zip.inputStream() })

        for (backend in AccessBackend.entries) {
            val destRoot = backendDirs.getValue(backend)
            val preExisting = File(destRoot, relExisting).apply {
                parentFile?.mkdirs()
                writeText("original-heroskin-${backend.name}")
            }

            val stages = ArrayList<InstallStage>()
            val outcome = installer.install(vaultPack, backendOverride = backend) { stages.add(it) }
            assertEquals(backend, outcome.record.backend)
            assertEquals(uids[backend], outcome.record.executorUid)
            assertEquals(1, outcome.backedUpFileCount)
            assertEquals(1, outcome.createdFileCount)
            assertEquals(TransactionState.INSTALLED, outcome.record.state)
            assertTrue(InstallStage.BACKING_UP in stages && InstallStage.VERIFYING in stages)
            assertEquals("modded-heroskin", preExisting.readText())
            assertEquals("modded-bundle", File(destRoot, relNew).readText())

            // Verify checksum passes cleanly
            val verifyOk = installer.verifyInstalled(outcome.record.transactionId)
            assertTrue(verifyOk.passed)
            assertEquals(2, verifyOk.verifiedCount)

            // Tampering target is caught by verifyInstalled
            File(destRoot, relNew).writeText("corrupted")
            val verifyTampered = installer.verifyInstalled(outcome.record.transactionId)
            assertFalse(verifyTampered.passed)
            assertEquals(listOf(relNew), verifyTampered.mismatchedPaths)

            // Restore returns pre-existing file to exact original bytes and deletes newly created file + empty dirs
            val restore = installer.restoreInstalled(outcome.record.transactionId)
            assertEquals(1, restore.restoredBackupCount)
            assertEquals(1, restore.deletedNewFileCount)
            assertEquals("original-heroskin-${backend.name}", preExisting.readText())
            assertFalse(File(destRoot, relNew).exists())
            assertFalse(File(destRoot, "Resources/1.64.1/AssetBundle").exists())
            assertTrue(installer.loadInstalledPacks().isEmpty())
        }
    }

    @Test
    fun rollsBackAutomaticallyWhenMidInstallWriteFailsAndUnwindsMultiPackLifo() = runTest {
        val repo = ModHubRepository(temp.newFolder("vault-rb"), temp.newFolder("cache-rb"))
        val destRoot = temp.newFolder("dest-rb")
        val relA = "Resources/1.64.1/AssetRefs/Hero/150_AssetRef.bytes"
        val relB = "Resources/1.64.1/Databin/Client/Actor/heroSkin.bytes"
        val relC = "Resources/1.64.1/AssetBundle/190_skin5.assetbundle"

        File(destRoot, relB).apply {
            parentFile?.mkdirs()
            writeText("base-heroskin")
        }

        // 1. Mid-write failure on relB triggers automatic rollback of relA (deleted) and preserves base-heroskin.
        val failingInstaller = UnifiedPackageInstaller(
            installerRoot = temp.newFolder("inst-fail"),
            cacheRoot = temp.newFolder("stage-fail"),
            config = MemoryConfig(preferredBackend = AccessBackend.SHIZUKU),
            stageVaultPayload = { entry, dest -> repo.stageVaultPayload(entry, dest) },
            openSessionFor = { backend, _ ->
                FakePackageFileSession(backend, 2000, destRoot, failOnWritePath = relB)
            },
            inspectBackendImpl = { b -> BackendStatus(b, BackendReadiness.READY, "Ready", executorUid = 2000) },
        )
        val zip1 = buildPack(repo, "Fail Pack", 150, mapOf(relA to "new-assetref", relB to "mod-heroskin-1"))
        val pack1 = repo.importZipToVault(zip1.name, { zip1.inputStream() })

        val err = runCatching { failingInstaller.install(pack1) }.exceptionOrNull()
        assertTrue(err?.message.orEmpty().contains("tự động hoàn tác"))
        assertEquals("base-heroskin", File(destRoot, relB).readText())
        assertFalse(File(destRoot, relA).exists())
        assertTrue(failingInstaller.loadInstalledPacks().isEmpty())

        // 2. Two overlapping packs installed sequentially unwind cleanly in LIFO order via restoreAll().
        val okInstaller = UnifiedPackageInstaller(
            installerRoot = temp.newFolder("inst-lifo"),
            cacheRoot = temp.newFolder("stage-lifo"),
            config = MemoryConfig(preferredBackend = AccessBackend.SHIZUKU),
            stageVaultPayload = { entry, dest -> repo.stageVaultPayload(entry, dest) },
            openSessionFor = { backend, _ -> FakePackageFileSession(backend, 2000, destRoot) },
            inspectBackendImpl = { b -> BackendStatus(b, BackendReadiness.READY, "Ready", executorUid = 2000) },
        )
        val zip2 = buildPack(repo, "Pack 2", 190, mapOf(relB to "mod-heroskin-2", relC to "bundle-190"))
        val pack2 = repo.importZipToVault(zip2.name, { zip2.inputStream() })

        okInstaller.install(pack1)
        assertEquals("mod-heroskin-1", File(destRoot, relB).readText())
        okInstaller.install(pack2)
        assertEquals("mod-heroskin-2", File(destRoot, relB).readText())
        assertEquals(2, okInstaller.loadInstalledPacks().size)

        val restoredAll = okInstaller.restoreAll()
        assertEquals(2, restoredAll.size)
        assertEquals("base-heroskin", File(destRoot, relB).readText())
        assertFalse(File(destRoot, relA).exists())
        assertFalse(File(destRoot, relC).exists())
        assertTrue(okInstaller.loadInstalledPacks().isEmpty())
    }
}
