package com.lunarmod.app

import com.lunarmod.app.data.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SkinRepositoryTest {
    @Test fun favoritesPersistAsIndependentRowsAndSelectionsReplaceOnlyWithinOneHero() = runBlocking {
        val dao = MemorySkinDao()
        val repository = SkinRepository(dao) { 42L }
        repository.toggleFavorite("hao-lam")
        repository.toggleFavorite("moc-chi")
        assertEquals(setOf("hao-lam", "moc-chi"), repository.favoriteIds.first())
        repository.toggleFavorite("hao-lam")
        assertEquals(setOf("moc-chi"), repository.favoriteIds.first())

        repository.select("hao-lam", "hao-lam-gio-rang")
        repository.select("ky-son", "ky-son-cu-thach")
        repository.select("hao-lam", "hao-lam-vet-lam")
        assertEquals("hao-lam-vet-lam", repository.selections.first().getValue("hao-lam").skinId)
        assertEquals("ky-son-cu-thach", repository.selections.first().getValue("ky-son").skinId)
    }

    @Test fun packSelectionIsAtomicAndDoesNotTouchOtherHeroes() = runBlocking {
        val dao = MemorySkinDao()
        val catalog = HeroCatalogRepository { java.io.File("src/main/assets/phase2/heroes.json").reader() }.load()
        val repository = SkinRepository(dao) { 77L }
        repository.select("hao-lam", "hao-lam-vet-lam")
        repository.select("van-hao", "van-hao-bao-sa")

        repository.selectPack(catalog.pack("winds-and-stone")!!, catalog)
        val selections = repository.selections.first()
        assertEquals("hao-lam-gio-rang", selections.getValue("hao-lam").skinId)
        assertEquals("ky-son-cu-thach", selections.getValue("ky-son").skinId)
        assertEquals("lam-thu-nguyet-minh", selections.getValue("lam-thu").skinId)
        assertEquals("van-hao-bao-sa", selections.getValue("van-hao").skinId)
    }

    @Test fun removalCanBeUndoneOnlyWhenNoNewSelectionHasReplacedItAndClearAllRemovesSelections() = runBlocking {
        val repository = SkinRepository(MemorySkinDao()) { 10L }
        repository.select("hao-lam", "hao-lam-gio-rang")
        val removed = repository.removeSelection("hao-lam-gio-rang")!!
        assertTrue(repository.undoRemoval(removed))
        assertFalse(repository.undoRemoval(removed.copy(skinId = "hao-lam-vet-lam")))
        repository.clearSelections()
        assertTrue(repository.selections.first().isEmpty())
    }

    private class MemorySkinDao : SkinDao {
        private val favoriteRows = linkedMapOf<String, HeroFavoriteEntity>()
        private val selectionRows = linkedMapOf<String, SkinSelectionEntity>()
        private val favoriteState = MutableStateFlow<List<String>>(emptyList())
        private val selectionState = MutableStateFlow<List<SkinSelectionEntity>>(emptyList())

        override fun observeFavoriteIds(): Flow<List<String>> = favoriteState
        override suspend fun favorites() = favoriteRows.values.toList()
        override suspend fun favoriteForHero(heroId: String) = favoriteRows[heroId]
        override suspend fun saveFavorite(favorite: HeroFavoriteEntity) {
            favoriteRows[favorite.heroId] = favorite
            favoriteState.value = favoriteRows.keys.toList()
        }
        override suspend fun deleteFavorite(heroId: String) {
            favoriteRows.remove(heroId)
            favoriteState.value = favoriteRows.keys.toList()
        }
        override fun observeSelections(): Flow<List<SkinSelectionEntity>> = selectionState
        override suspend fun selections() = selectionRows.values.toList()
        override suspend fun selectionForHero(heroId: String) = selectionRows[heroId]
        override suspend fun selectionForSkin(skinId: String) = selectionRows.values.firstOrNull { it.skinId == skinId }
        override suspend fun saveSelection(selection: SkinSelectionEntity) {
            selectionRows[selection.heroId] = selection
            selectionState.value = selectionRows.values.toList()
        }
        override suspend fun deleteSelectionForHero(heroId: String) {
            selectionRows.remove(heroId)
            selectionState.value = selectionRows.values.toList()
        }
        override suspend fun deleteSelectionIfMatches(heroId: String, skinId: String): Int {
            val current = selectionRows[heroId]
            if (current?.skinId != skinId) return 0
            selectionRows.remove(heroId)
            selectionState.value = selectionRows.values.toList()
            return 1
        }
        override suspend fun deleteSelectionForSkin(skinId: String) {
            selectionRows.entries.removeAll { it.value.skinId == skinId }
            selectionState.value = selectionRows.values.toList()
        }
        override suspend fun clearSelections() {
            selectionRows.clear()
            selectionState.value = emptyList()
        }
    }
}
