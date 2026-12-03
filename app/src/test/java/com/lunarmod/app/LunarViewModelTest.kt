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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.awaitCancellation
import java.io.IOException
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
            val skinDao = emptySkinDao()
            val saved = SavedStateHandle()
            val model = LunarViewModel(catalog,
                HeroCatalogRepository { File("src/main/assets/phase2/heroes.json").reader() },
                assets, SkinRepository(skinDao), SettingsRepository(store), saved)
            assertEquals(LoadState.Error, model.catalog.first { it != LoadState.Loading })
            fail = false
            model.loadCatalog().join()
            assertEquals(12, (model.catalog.value as LoadState.Ready).data.items.size)
            model.setQuery("ngoc")
            model.setCategory("terrain")
            assertEquals("ngoc", saved.get<String>("query"))
            assertEquals("terrain", model.category.value)
            assertTrue(model.library.first { it != LoadState.Loading } is LoadState.Ready)
            assertEquals(24, (model.heroCatalog.value as LoadState.Ready).data.skins.size)
        } finally { Dispatchers.resetMain() }
    }

    @Test fun roomFlowCanBeRetriedAfterAnUpstreamException() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            var allowRoomFlow = false
            val subscriptions = java.util.concurrent.atomic.AtomicInteger()
            val dao = object : LibraryDao {
                override fun observeAll(): Flow<List<LibraryEntry>> = flow {
                    subscriptions.incrementAndGet()
                    if (!allowRoomFlow) throw IOException("Simulated Room Flow failure")
                    emit(emptyList<LibraryEntry>())
                    awaitCancellation()
                }
                override suspend fun all() = emptyList<LibraryEntry>()
                override suspend fun find(id: String): LibraryEntry? = null
                override suspend fun save(entry: LibraryEntry) = Unit
                override suspend fun delete(id: String) = Unit
            }
            val store = testStore()
            val assets = AssetRepository(dao, temp.newFolder(), temp.newFolder(),
                { error("No asset in this test") }, TargetContext("lunarmod-preview", "1.0.0", 34))
            val model = LunarViewModel(CatalogRepository { File("src/main/assets/catalog.json").reader() },
                HeroCatalogRepository { File("src/main/assets/phase2/heroes.json").reader() },
                assets, SkinRepository(emptySkinDao()), SettingsRepository(store), SavedStateHandle())

            assertTrue(model.library.first { it != LoadState.Loading } is LoadState.Error)
            allowRoomFlow = true
            model.retryLibrary()
            assertTrue(model.library.first { it is LoadState.Ready } is LoadState.Ready)
            assertTrue("retry must create a fresh Room Flow collection", subscriptions.get() >= 2)
        } finally { Dispatchers.resetMain() }
    }

    @Test fun recoveryNoticesDistinguishReconciliationRestorationFailureAndRequiredRecovery() {
        assertEquals(R.string.message_reconciled_install, actionNoticeMessageId(
            ActionNotice(AssetAction.RECOVER, null, RecoveryOutcome.INSTALLATION_RECONCILED)))
        assertEquals(R.string.message_recovered_originals, actionNoticeMessageId(
            ActionNotice(AssetAction.RECOVER, null, RecoveryOutcome.ORIGINALS_RESTORED)))
        assertEquals(R.string.message_reconciled_removal, actionNoticeMessageId(
            ActionNotice(AssetAction.RECOVER, null, RecoveryOutcome.REMOVAL_RECONCILED)))
        assertEquals(R.string.error_recovery_failed, actionNoticeMessageId(
            ActionNotice(AssetAction.RECOVER, EngineError.IO_FAILURE)))
        assertEquals(R.string.error_recovery, actionNoticeMessageId(
            ActionNotice(AssetAction.RECOVER, EngineError.RECOVERY_REQUIRED)))
    }

    private fun testStore() = object : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    private fun emptySkinDao() = object : SkinDao {
        private val favorites = MutableStateFlow(emptyList<String>())
        private val selections = MutableStateFlow(emptyList<SkinSelectionEntity>())
        override fun observeFavoriteIds() = favorites
        override suspend fun favorites() = favorites.value.map { HeroFavoriteEntity(it, 0L) }
        override suspend fun saveFavorite(favorite: HeroFavoriteEntity) { favorites.value = favorites.value + favorite.heroId }
        override suspend fun deleteFavorite(heroId: String) { favorites.value = favorites.value - heroId }
        override fun observeSelections() = selections
        override suspend fun selections() = selections.value
        override suspend fun selectionForHero(heroId: String) = selections.value.firstOrNull { it.heroId == heroId }
        override suspend fun selectionForSkin(skinId: String) = selections.value.firstOrNull { it.skinId == skinId }
        override suspend fun saveSelection(selection: SkinSelectionEntity) {
            selections.value = selections.value.filterNot { it.heroId == selection.heroId } + selection
        }
        override suspend fun deleteSelectionForHero(heroId: String) { selections.value = selections.value.filterNot { it.heroId == heroId } }
        override suspend fun deleteSelectionForSkin(skinId: String) { selections.value = selections.value.filterNot { it.skinId == skinId } }
        override suspend fun clearSelections() { selections.value = emptyList() }
    }
}
