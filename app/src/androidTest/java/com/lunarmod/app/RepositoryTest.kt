package com.lunarmod.app

import android.os.Build
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lunarmod.app.data.*
import com.lunarmod.asset.*
import java.io.File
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
    ) = AssetRepository(database.library(), files, cache, openAsset, engineContext, engineFactory) {
            engine, archive, target, context, operationId ->
        engine.applyPackage(archive.toPath(), target.toPath(), context, fault, operationId)
    }

    private fun preview() = File(files, "${item.id}/target/resources/preview.webp")
    private fun original() = app.assets.open("art/baseline.webp").use { it.readBytes() }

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
        assertEquals(EngineError.RECOVERY_REQUIRED, reopened.install(item))
        assertNull(reopened.recover(item.id))
        assertArrayEquals(original(), preview().readBytes())
        assertEquals(InstallStatus.IMPORTED, reopened.entries.first().single().status)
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
