package com.lunarmod.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lunarmod.app.data.LunarDatabase
import com.lunarmod.app.data.SkinRepository
import com.lunarmod.app.data.SkinSelectionEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Phase2SkinDaoConcurrencyTest {
    private lateinit var database: LunarDatabase

    @Before fun openDatabase() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            LunarDatabase::class.java,
        ).build()
    }

    @After fun closeDatabase() = database.close()

    @Test fun concurrentRemovalAndReplacementNeverDeleteTheNewHeroSelection() = runBlocking {
        val dao = database.skins()
        val repository = SkinRepository(dao) { 100L }
        repeat(60) { index ->
            val oldSkin = "hero-old-$index"
            val newSkin = "hero-new-$index"
            repository.select("hero", oldSkin)
            val start = CompletableDeferred<Unit>()
            val remove = async(Dispatchers.IO) { start.await(); repository.removeSelection(oldSkin) }
            val replace = async(Dispatchers.IO) {
                start.await()
                repository.select("hero", newSkin)
            }
            start.complete(Unit)
            awaitAll(remove, replace)
            assertEquals(newSkin, dao.selectionForHero("hero")?.skinId)
        }
    }

    @Test fun rapidAndConcurrentFavoriteTogglesPreserveAtomicParity() = runBlocking {
        val dao = database.skins()
        val repository = SkinRepository(dao) { 1L }
        repeat(30) {
            val start = CompletableDeferred<Unit>()
            val toggles = (0 until 2).map {
                async(Dispatchers.IO) { start.await(); repository.toggleFavorite("hero") }
            }
            start.complete(Unit)
            toggles.awaitAll()
            assertNull(dao.favoriteForHero("hero"))
        }

        val start = CompletableDeferred<Unit>()
        val rapidToggles = (0 until 20).map { index ->
            async(Dispatchers.IO) { start.await(); repository.toggleFavorite("hero") }
        }
        start.complete(Unit)
        rapidToggles.awaitAll()
        assertNull(dao.favoriteForHero("hero"))
    }
}
