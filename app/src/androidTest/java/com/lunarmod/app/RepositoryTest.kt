package com.lunarmod.app

import android.os.Build
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lunarmod.app.data.*
import com.lunarmod.asset.*
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RepositoryTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val id = UUID.randomUUID().toString()
    private val dbName = "test-$id.db"
    private val working = File(app.cacheDir, "repo-test-$id")
    private val files = File(working, "files")
    private val cache = File(working, "cache")
    private val engineContext = TargetContext("lunarmod-preview", "1.0.0", Build.VERSION.SDK_INT)
    private lateinit var database: LunarDatabase
    private lateinit var item: ResourceItem

    private fun openDatabase() = Room.databaseBuilder(app, LunarDatabase::class.java, dbName).build()

    @Before fun setUp() = runBlocking {
        database = openDatabase()
        item = CatalogRepository { app.assets.open("catalog.json").reader() }.load().items.first { it.installable }
    }

    @After fun cleanUp() {
        database.close()
        app.deleteDatabase(dbName)
        working.deleteRecursively()
    }

    private fun repository(
        openAsset: (String) -> java.io.InputStream = { app.assets.open(it) },
        engineFactory: ((OperationState) -> Unit) -> AssetEngine = { AssetEngine(stateListener = it) },
        fault: FailurePoint = FailurePoint.NONE,
        afterPrepare: (String) -> Unit = {},
        beforeRemovalDelete: (String) -> Unit = {},
        afterRemovalDelete: (String) -> Unit = {},
        afterRecoveryEngine: (String) -> Unit = {},
    ) = AssetRepository(database.library(), files, cache, openAsset, engineContext, engineFactory,
        afterPrepare, beforeRemovalDelete, afterRemovalDelete, afterRecoveryEngine) {
            engine, archive, target, context, operationId ->
        engine.applyPackage(archive.toPath(), target.toPath(), context, fault, operationId)
    }

    private fun preview() = File(files, "${item.id}/target/resources/preview.webp")
    private fun original() = app.assets.open("art/baseline.webp").use { it.readBytes() }
    private fun backups(resourceId: String = item.id) = File(files, "$resourceId/target/.lunarmod/backups")
        .listFiles().orEmpty().filter(File::isDirectory)
    private fun backup(operationId: String, resourceId: String = item.id) =
        File(files, "$resourceId/target/.lunarmod/backups/$operationId")

    @Test fun installVerifiesBytesPersistsAcrossDatabaseReopenAndRestores() = runBlocking {
        val repo = repository()
        assertNull(repo.install(item))
        assertTrue(app.assets.open(item.previewReference).use { it.readBytes() }.contentEquals(preview().readBytes()))
        assertEquals(InstallStatus.INSTALLED, repo.entries.first().single().status)
        database.close()
        database = openDatabase()
        val reopened = repository()
        assertNull(reopened.check())
        assertEquals(InstallStatus.INSTALLED, reopened.entries.first().single().status)
        assertNull(reopened.restore(item.id))
        assertArrayEquals(original(), preview().readBytes())
        assertEquals(InstallStatus.IMPORTED, reopened.entries.first().single().status)
        assertTrue(backups().isEmpty())
        assertNull(reopened.remove(item.id))
        assertTrue(reopened.entries.first().isEmpty())
    }

    @Test fun everyInstallablePackageCanBeAppliedAndRestored() = runBlocking {
        val repo = repository()
        val installable = CatalogRepository { app.assets.open("catalog.json").reader() }
            .load().items.filter { it.installable }
        assertEquals(3, installable.size)
        for (resource in installable) {
            assertNull(repo.install(resource))
            val image = File(files, "${resource.id}/target/resources/preview.webp")
            assertArrayEquals(app.assets.open(resource.previewReference).use { it.readBytes() }, image.readBytes())
            assertNull(repo.restore(resource.id))
            assertArrayEquals(original(), image.readBytes())
            assertTrue(backups(resource.id).isEmpty())
        }
    }

    @Test fun everyBundledPhase2SkinPackageIsVerifiedInLunarModStorageAndRestorable() = runBlocking {
        val catalog = HeroCatalogRepository { app.assets.open("phase2/heroes.json").reader() }.load()
        val packagedSkins = catalog.skins.filter { it.hasLocalPackage }
        assertEquals(9, packagedSkins.size)
        val repo = repository()
        for (skin in packagedSkins) {
            val hero = catalog.hero(skin.heroId)!!
            val resource = skin.asResourceItem(hero)
            assertNull("${skin.id} install", repo.install(resource))
            val targetPng = File(files, "${skin.id}/target/resources/preview.png")
            assertTrue("${skin.id} is installed in the app-owned target", targetPng.isFile)
            val installed = database.library().find(skin.id)!!
            assertEquals(InstallStatus.INSTALLED, installed.status)
            assertNull("${skin.id} verification", repo.check())
            assertEquals(InstallStatus.INSTALLED, database.library().find(skin.id)?.status)
            val operationId = installed.operationId!!
            assertTrue(File(files, "${skin.id}/target/.lunarmod/backups/$operationId/restore.json").isFile)
            assertNull("${skin.id} restore", repo.restore(skin.id))
            assertFalse(targetPng.exists())
            assertEquals(InstallStatus.IMPORTED, database.library().find(skin.id)?.status)
            assertTrue(File(files, "${skin.id}/target/.lunarmod/backups").listFiles().orEmpty().isEmpty())
            assertNull(repo.remove(skin.id))
        }
    }

    @Test fun startupReconcilesAnEngineCommitBeforeTheRoomCommit() = runBlocking {
        val stages = mutableListOf<OperationState>()
        val repo = repository(engineFactory = { publish ->
            AssetEngine(stateListener = { state -> stages += state; publish(state) })
        })
        assertNull(repo.install(item))
        assertTrue(stages.containsAll(listOf(OperationState.VALIDATING, OperationState.STAGING,
            OperationState.BACKING_UP, OperationState.APPLYING, OperationState.VERIFYING, OperationState.COMPLETED)))
        val row = database.library().find(item.id)!!
        database.library().save(row.copy(status = InstallStatus.INSTALLING))
        assertNull(repository().check())
        assertEquals(InstallStatus.INSTALLED, database.library().find(item.id)?.status)
    }

    @Test fun malformedPackageIsRejectedWithoutLibraryEntry() = runBlocking {
        val repo = repository(openAsset = { ByteArray(item.packageSize!!.toInt()).inputStream() })
        assertEquals(EngineError.INVALID_MANIFEST, repo.install(item))
        assertTrue(repo.entries.first().isEmpty())
        assertFalse(preview().exists())
    }

    @Test fun interruptedApplyIsVisibleAfterReopenAndRecoverRestoresBackup() = runBlocking {
        assertEquals(EngineError.RECOVERY_REQUIRED, repository(fault = FailurePoint.INTERRUPT_AFTER_FIRST_REPLACE).install(item))
        database.close()
        database = openDatabase()
        val reopened = repository()
        assertNull(reopened.check())
        assertTrue(reopened.entries.first().single().needsRecovery)
        val operationId = reopened.entries.first().single().operationId!!
        assertTrue(File(backups().first { it.name == operationId }, "resources/preview.webp").isFile)
        assertEquals(EngineError.RECOVERY_REQUIRED, reopened.install(item))
        assertNull(reopened.recover(item.id))
        assertArrayEquals(original(), preview().readBytes())
        assertEquals(InstallStatus.IMPORTED, reopened.entries.first().single().status)
        assertTrue(backups().isEmpty())
    }

    @Test fun repeatedInstallRestoreCyclesDoNotAccumulateObsoleteBackups() = runBlocking {
        val repo = repository()
        repeat(6) {
            assertNull(repo.install(item))
            assertEquals(1, backups().size)
            assertNull(repo.restore(item.id))
            assertTrue(backups().isEmpty())
            assertEquals(InstallStatus.IMPORTED, database.library().find(item.id)?.status)
        }
    }

    @Test fun recoveryInterruptionKeepsBackupUntilRoomReconciliationCompletes() = runBlocking {
        assertEquals(EngineError.RECOVERY_REQUIRED,
            repository(fault = FailurePoint.INTERRUPT_AFTER_FIRST_REPLACE).install(item))
        assertNull(repository().check())
        val operationId = database.library().find(item.id)!!.operationId!!
        assertTrue(backup(operationId).resolve("resources/preview.webp").isFile)

        var interrupt = true
        val interruptedRecovery = repository(afterRecoveryEngine = {
            if (interrupt) {
                interrupt = false
                throw IOException("Simulated process interruption before Room reconciliation")
            }
        })
        assertEquals(EngineError.IO_FAILURE, interruptedRecovery.recover(item.id))
        assertEquals(InstallStatus.RESTORING, database.library().find(item.id)?.status)
        assertTrue(backup(operationId).exists())

        assertNull(repository().recover(item.id))
        assertEquals(InstallStatus.IMPORTED, database.library().find(item.id)?.status)
        assertTrue(backups().isEmpty())
        assertArrayEquals(original(), preview().readBytes())
    }

    @Test fun interruptedAfterPrepareIsReconciledFromRoomIntent() = runBlocking {
        val interrupted = repository(afterPrepare = { throw IOException("Simulated interruption after prepare") })
        assertEquals(EngineError.IO_FAILURE, interrupted.install(item))
        assertEquals(InstallStatus.INSTALLING, database.library().find(item.id)?.status)
        assertTrue(File(files, "${item.id}/selected.lmpkg").isFile)

        val interruptedSeed = File(files, "${item.id}/target/resources/preview.seed")
        interruptedSeed.parentFile!!.mkdirs()
        interruptedSeed.writeText("partial seed")
        assertNull(repository().check())
        val reconciled = database.library().find(item.id)!!
        assertEquals(InstallStatus.IMPORTED, reconciled.status)
        assertNull(reconciled.operationId)
        assertFalse(interruptedSeed.exists())
        assertTrue(backups().isEmpty())
    }

    @Test fun startupRemovesLegacyOrphanCreatedBeforeRoomPersistence() = runBlocking {
        val orphan = File(files, item.id)
        File(orphan, "target/resources").mkdirs()
        File(orphan, "target/resources/preview.webp").writeBytes(original())
        File(orphan, "selected.lmpkg").writeText("prepared package")
        val abandonedCandidate = File(cache, "interrupted-download.lmpkg")
        cache.mkdirs()
        abandonedCandidate.writeText("incomplete cache candidate")
        assertNull(database.library().find(item.id))

        assertNull(repository().check())
        assertFalse(orphan.exists())
        assertFalse(cache.exists())
        assertNull(database.library().find(item.id))
    }

    @Test fun startupPromotesOrphanedJournalToActionableRecoveryEntry() = runBlocking {
        assertEquals(EngineError.RECOVERY_REQUIRED,
            repository(fault = FailurePoint.INTERRUPT_AFTER_FIRST_REPLACE).install(item))
        val operationId = database.library().find(item.id)!!.operationId!!
        database.library().delete(item.id)

        assertNull(repository().check())
        val orphaned = database.library().find(item.id)!!
        assertEquals(InstallStatus.RESTORING, orphaned.status)
        assertEquals(operationId, orphaned.operationId)
        assertEquals(EngineError.RECOVERY_REQUIRED.name, orphaned.errorCode)
        assertTrue(backup(operationId).resolve("resources/preview.webp").isFile)

        assertNull(repository().recover(item.id))
        assertEquals(InstallStatus.IMPORTED, database.library().find(item.id)?.status)
        assertTrue(backups().isEmpty())
    }

    @Test fun startupPromotesOrphanedCompletedInstallBackupToRecoverableEntry() = runBlocking {
        assertNull(repository().install(item))
        val operationId = database.library().find(item.id)!!.operationId!!
        database.library().delete(item.id)

        assertNull(repository().check())
        val orphaned = database.library().find(item.id)!!
        assertEquals(InstallStatus.RESTORING, orphaned.status)
        assertEquals(operationId, orphaned.operationId)
        assertTrue(backup(operationId).resolve("restore.json").isFile)

        assertNull(repository().recover(item.id))
        assertArrayEquals(original(), preview().readBytes())
        assertEquals(InstallStatus.IMPORTED, database.library().find(item.id)?.status)
        assertTrue(backups().isEmpty())
    }

    @Test fun missingInstalledResourceIsNeverReportedVerifiedAndCanRestoreFromBackup() = runBlocking {
        assertNull(repository().install(item))
        val operationId = database.library().find(item.id)!!.operationId!!
        assertTrue(preview().delete())

        val caller = Thread.currentThread()
        var verificationThread: Thread? = null
        val checking = repository(engineFactory = { publish ->
            verificationThread = Thread.currentThread()
            AssetEngine(stateListener = publish)
        })
        assertNull(checking.check())
        val invalid = database.library().find(item.id)!!
        assertEquals(InstallStatus.RESTORING, invalid.status)
        assertEquals(EngineError.VERIFICATION_FAILED.name, invalid.errorCode)
        assertNotSame(caller, verificationThread)
        assertTrue(backup(operationId).resolve("resources/preview.webp").isFile)

        assertNull(checking.recover(item.id))
        assertArrayEquals(original(), preview().readBytes())
        assertEquals(InstallStatus.IMPORTED, database.library().find(item.id)?.status)
        assertTrue(backups().isEmpty())
    }

    @Test fun corruptedInstalledResourceIsNeverReportedVerifiedAndCanRestoreFromBackup() = runBlocking {
        assertNull(repository().install(item))
        val operationId = database.library().find(item.id)!!.operationId!!
        preview().writeText("corrupted synthetic resource")

        val checking = repository()
        assertNull(checking.check())
        val invalid = database.library().find(item.id)!!
        assertEquals(InstallStatus.RESTORING, invalid.status)
        assertEquals(EngineError.VERIFICATION_FAILED.name, invalid.errorCode)
        assertTrue(backup(operationId).resolve("resources/preview.webp").isFile)

        assertNull(checking.recover(item.id))
        assertArrayEquals(original(), preview().readBytes())
        assertEquals(InstallStatus.IMPORTED, database.library().find(item.id)?.status)
        assertTrue(backups().isEmpty())
    }

    @Test fun removalIntentIsReconciledAfterInterruptionBeforeFilesAreDeleted() = runBlocking {
        val repo = repository()
        assertNull(repo.install(item))
        assertNull(repo.restore(item.id))
        val interrupted = repository(beforeRemovalDelete = { throw IOException("Simulated interruption before delete") })
        assertEquals(EngineError.IO_FAILURE, interrupted.remove(item.id))
        assertEquals(InstallStatus.REMOVING, database.library().find(item.id)?.status)
        assertFalse(File(files, "${item.id}/target/.lunarmod/operation.json").exists())

        assertNull(repository().check())
        assertNull(database.library().find(item.id))
        assertFalse(File(files, item.id).exists())
    }

    @Test fun removalIntentIsReconciledAfterFilesAreDeletedBeforeRoomCommit() = runBlocking {
        val repo = repository()
        assertNull(repo.install(item))
        assertNull(repo.restore(item.id))
        val interrupted = repository(afterRemovalDelete = { throw IOException("Simulated interruption before Room delete") })
        assertEquals(EngineError.IO_FAILURE, interrupted.remove(item.id))
        assertEquals(InstallStatus.REMOVING, database.library().find(item.id)?.status)
        assertFalse(File(files, item.id).exists())

        assertNull(repository().check())
        assertNull(database.library().find(item.id))
    }

    @Test fun interruptedRemovalRecoveryReturnsAnExplicitRemovalReconciledOutcome() = runBlocking {
        val repo = repository()
        assertNull(repo.install(item))
        assertNull(repo.restore(item.id))
        val interrupted = repository(afterRemovalDelete = { throw IOException("Simulated interruption after file removal") })
        assertEquals(EngineError.IO_FAILURE, interrupted.remove(item.id))
        assertEquals(InstallStatus.REMOVING, database.library().find(item.id)?.status)

        val recovered = repository().recoverDetailed(item.id)
        assertNull(recovered.error)
        assertEquals(AssetRecoveryOutcome.REMOVAL_RECONCILED, recovered.outcome)
        assertNull(database.library().find(item.id))
    }

    @Test fun concurrentAndDuplicateOperationsAreRejected() = runBlocking {
        val reached = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val repo = repository(engineFactory = { publish ->
            AssetEngine(afterLock = { runBlocking { reached.complete(Unit); release.await() } }, stateListener = publish)
        })
        val task = async { repo.install(item) }
        try {
            withTimeout(5_000) { reached.await() }
            assertEquals(EngineError.OPERATION_CONFLICT, repo.install(item))
        } finally { release.complete(Unit) }
        assertNull(task.await())
        assertEquals(EngineError.OPERATION_CONFLICT, repo.install(item))
    }

    @Test fun editedThemeSurvivesSettingsStoreReopen() = runBlocking {
        working.mkdirs()
        val path = File(working, "settings.preferences_pb")
        suspend fun readOrWrite(write: Boolean): ThemeMode {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            return try {
                val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = scope) { path })
                if (write) settings.setTheme(ThemeMode.LIGHT)
                settings.theme.first()
            } finally { scope.coroutineContext.job.cancelAndJoin() }
        }
        assertEquals(ThemeMode.LIGHT, readOrWrite(true))
        assertEquals(ThemeMode.LIGHT, readOrWrite(false))
    }
}
