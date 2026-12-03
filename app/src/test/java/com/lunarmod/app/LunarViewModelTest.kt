package com.lunarmod.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.SavedStateHandle
import com.lunarmod.app.data.*
import com.lunarmod.app.navigation.actionNoticeMessageId
import com.lunarmod.asset.TargetContext
import com.lunarmod.asset.EngineError
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class LunarViewModelTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun stateStartsLoadingThenSupportsRetryAndSavedSearch() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            var fail = true
            val catalog = CatalogRepository {
                if (fail) error("Unreadable catalog")
                File("src/main/assets/catalog.json").reader()
            }
            val dao = object : LibraryDao {
                override fun observeAll() = MutableStateFlow(emptyList<LibraryEntry>())
                override suspend fun all() = emptyList<LibraryEntry>()
                override suspend fun find(id: String): LibraryEntry? = null
                override suspend fun save(entry: LibraryEntry) = Unit
                override suspend fun delete(id: String) = Unit
            }
            val store = object : DataStore<Preferences> {
                override val data = MutableStateFlow(emptyPreferences())
                override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                    transform(data.value).also { data.value = it }
            }
            val assets = AssetRepository(dao, temp.newFolder(), temp.newFolder(),
                { error("No asset in this test") }, TargetContext("lunarmod-preview", "1.0.0", 34))
            val saved = SavedStateHandle()
            val model = LunarViewModel(catalog, assets, SettingsRepository(store), saved)
            assertEquals(LoadState.Error, model.catalog.first { it != LoadState.Loading })
            fail = false
            model.loadCatalog().join()
            assertEquals(12, (model.catalog.value as LoadState.Ready).data.items.size)
            model.setQuery("ngoc")
            model.setCategory("terrain")
            assertEquals("ngoc", saved.get<String>("query"))
            assertEquals("terrain", model.category.value)
            assertTrue(model.library.first { it != LoadState.Loading } is LoadState.Ready)
        } finally { Dispatchers.resetMain() }
    }

    @Test fun recoveryNoticesDistinguishReconciliationRestorationFailureAndRequiredRecovery() {
        assertEquals(R.string.message_reconciled_install, actionNoticeMessageId(
            ActionNotice(AssetAction.RECOVER, null, RecoveryOutcome.INSTALLATION_RECONCILED)))
        assertEquals(R.string.message_recovered_originals, actionNoticeMessageId(
            ActionNotice(AssetAction.RECOVER, null, RecoveryOutcome.ORIGINALS_RESTORED)))
        assertEquals(R.string.error_recovery_failed, actionNoticeMessageId(
            ActionNotice(AssetAction.RECOVER, EngineError.IO_FAILURE)))
        assertEquals(R.string.error_recovery, actionNoticeMessageId(
            ActionNotice(AssetAction.RECOVER, EngineError.RECOVERY_REQUIRED)))
    }
}
