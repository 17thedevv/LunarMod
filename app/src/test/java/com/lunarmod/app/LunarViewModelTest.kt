package com.lunarmod.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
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
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.awaitCancellation
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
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
        var viewModel: LunarViewModel? = null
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
            viewModel = model
            assertEquals(LoadState.Error, model.catalog.first { it != LoadState.Loading })
            fail = false
            model.loadCatalog().join()
            assertEquals(12, (model.catalog.value as LoadState.Ready).data.items.size)
            model.setQuery("ngoc")
            model.setCategory("terrain")
            assertEquals("ngoc", saved.get<String>("query"))
            assertEquals("terrain", model.category.value)
            assertTrue(model.library.first { it != LoadState.Loading } is LoadState.Ready)
            val loadedHeroCatalog = model.heroCatalog.first { it is LoadState.Ready } as LoadState.Ready
            assertEquals(24, loadedHeroCatalog.data.skins.size)
        } finally { viewModel?.let(::clearViewModel); Dispatchers.resetMain() }
    }

    @Test fun roomFlowCanBeRetriedAfterAnUpstreamException() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        var viewModel: LunarViewModel? = null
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
            viewModel = model

            assertTrue(model.library.first { it != LoadState.Loading } is LoadState.Error)
            allowRoomFlow = true
            model.retryLibrary()
            assertTrue(model.library.first { it is LoadState.Ready } is LoadState.Ready)
            assertTrue("retry must create a fresh Room Flow collection", subscriptions.get() >= 2)
        } finally { viewModel?.let(::clearViewModel); Dispatchers.resetMain() }
    }

    @Test fun skinPersistenceErrorsRemainExplicitBlockMutationsAndCanBeRetried() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        var viewModel: LunarViewModel? = null
        try {
            val skinDao = FailingSkinDao()
            val assets = AssetRepository(
                object : LibraryDao {
                    override fun observeAll() = MutableStateFlow(emptyList<LibraryEntry>())
                    override suspend fun all() = emptyList<LibraryEntry>()
                    override suspend fun find(id: String): LibraryEntry? = null
                    override suspend fun save(entry: LibraryEntry) = Unit
                    override suspend fun delete(id: String) = Unit
                }, temp.newFolder(), temp.newFolder(), { error("No asset in this test") },
                TargetContext("lunarmod-preview", "1.0.0", 34),
            )
            val model = LunarViewModel(
                CatalogRepository { File("src/main/assets/catalog.json").reader() },
                HeroCatalogRepository { File("src/main/assets/phase2/heroes.json").reader() },
                assets, SkinRepository(skinDao), SettingsRepository(testStore()), SavedStateHandle(),
            )
            viewModel = model
            assertEquals(LoadState.Error, model.favoriteIds.first { it == LoadState.Error })
            assertEquals(LoadState.Error, model.skinSelections.first { it == LoadState.Error })

            model.toggleFavorite("hao-lam").join()
            model.selectSkin("hao-lam", "hao-lam-vet-lam").join()
            model.selectSkinPack("winds-and-stone").join()
            model.removeSelection("hao-lam-vet-lam").join()
            model.clearSelections().join()
            runCurrent()
            assertEquals(0, skinDao.mutationCount)
            assertEquals(LoadState.Error, model.favoriteIds.value)
            assertEquals(LoadState.Error, model.skinSelections.value)

            skinDao.readsAvailable = true
            model.retrySkinState()
            assertTrue(model.favoriteIds.first { it is LoadState.Ready } is LoadState.Ready)
            assertTrue(model.skinSelections.first { it is LoadState.Ready } is LoadState.Ready)
        } finally { viewModel?.let(::clearViewModel); Dispatchers.resetMain() }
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

    private fun clearViewModel(model: ViewModel) {
        ViewModelStore().apply { put("test-view-model", model); clear() }
    }

    private fun emptySkinDao() = object : SkinDao {
        private val favorites = MutableStateFlow(emptyList<String>())
        private val selections = MutableStateFlow(emptyList<SkinSelectionEntity>())
        override fun observeFavoriteIds() = favorites
        override suspend fun favorites() = favorites.value.map { HeroFavoriteEntity(it, 0L) }
        override suspend fun favoriteForHero(heroId: String) = favorites.value.firstOrNull { it == heroId }?.let { HeroFavoriteEntity(it, 0L) }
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
        override suspend fun deleteSelectionIfMatches(heroId: String, skinId: String): Int {
            val current = selections.value.firstOrNull { it.heroId == heroId && it.skinId == skinId } ?: return 0
            selections.value = selections.value - current
            return 1
        }
        override suspend fun deleteSelectionForSkin(skinId: String) { selections.value = selections.value.filterNot { it.skinId == skinId } }
        override suspend fun clearSelections() { selections.value = emptyList() }
    }

    private class FailingSkinDao : SkinDao {
        var readsAvailable = false
        var mutationCount = 0
        private val favoriteRows = MutableStateFlow(emptyList<String>())
        private val selectionRows = MutableStateFlow(emptyList<SkinSelectionEntity>())
        override fun observeFavoriteIds(): Flow<List<String>> = flow {
            if (!readsAvailable) throw IOException("Simulated favorites database read failure")
            emitAll(favoriteRows)
        }
        override suspend fun favorites() = favoriteRows.value.map { HeroFavoriteEntity(it, 0L) }
        override suspend fun favoriteForHero(heroId: String) = favoriteRows.value.firstOrNull { it == heroId }?.let { HeroFavoriteEntity(it, 0L) }
        override suspend fun saveFavorite(favorite: HeroFavoriteEntity) { mutationCount++; favoriteRows.value = favoriteRows.value + favorite.heroId }
        override suspend fun deleteFavorite(heroId: String) { mutationCount++; favoriteRows.value = favoriteRows.value - heroId }
        override fun observeSelections(): Flow<List<SkinSelectionEntity>> = flow {
            if (!readsAvailable) throw IOException("Simulated selection database read failure")
            emitAll(selectionRows)
        }
        override suspend fun selections() = selectionRows.value
        override suspend fun selectionForHero(heroId: String) = selectionRows.value.firstOrNull { it.heroId == heroId }
        override suspend fun selectionForSkin(skinId: String) = selectionRows.value.firstOrNull { it.skinId == skinId }
        override suspend fun saveSelection(selection: SkinSelectionEntity) {
            mutationCount++; selectionRows.value = selectionRows.value.filterNot { it.heroId == selection.heroId } + selection
        }
        override suspend fun deleteSelectionForHero(heroId: String) {
            mutationCount++; selectionRows.value = selectionRows.value.filterNot { it.heroId == heroId }
        }
        override suspend fun deleteSelectionIfMatches(heroId: String, skinId: String): Int {
            val match = selectionRows.value.firstOrNull { it.heroId == heroId && it.skinId == skinId } ?: return 0
            mutationCount++; selectionRows.value = selectionRows.value - match; return 1
        }
        override suspend fun deleteSelectionForSkin(skinId: String) {
            mutationCount++; selectionRows.value = selectionRows.value.filterNot { it.skinId == skinId }
        }
        override suspend fun clearSelections() { mutationCount++; selectionRows.value = emptyList() }
    }
}
