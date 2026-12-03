package com.lunarmod.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lunarmod.app.data.LunarDatabase
import com.lunarmod.app.data.SkinRepository
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class Phase2RoomMigrationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun v1MigrationPreservesPhase1RowsAndPersistsFavoritesAndSkinSelections() = runBlocking {
        val name = "migration-${UUID.randomUUID()}.db"
        var database: LunarDatabase? = null
        try {
            val legacy = context.openOrCreateDatabase(name, 0, null)
            legacy.execSQL("CREATE TABLE `library` (`resourceId` TEXT NOT NULL, `version` TEXT NOT NULL, `status` TEXT NOT NULL, `operationId` TEXT, `updatedAt` INTEGER NOT NULL, `errorCode` TEXT, PRIMARY KEY(`resourceId`))")
            legacy.execSQL("INSERT INTO `library` (`resourceId`,`version`,`status`,`operationId`,`updatedAt`,`errorCode`) VALUES ('jade-ridge','1.0.0','INSTALLED','phase1-operation',7,NULL)")
            legacy.version = 1
            legacy.close()

            val firstOpen = openMigrating(name)
            database = firstOpen
            assertEquals("phase1-operation", firstOpen.library().find("jade-ridge")?.operationId)
            assertEquals(1, firstOpen.library().all().size)
            val repository = SkinRepository(firstOpen.skins()) { 99L }
            repository.toggleFavorite("hao-lam")
            repository.select("hao-lam", "hao-lam-vet-lam")
            repository.select("hao-lam", "hao-lam-binh-minh")
            assertEquals("hao-lam-binh-minh", repository.selections.first().getValue("hao-lam").skinId)
            firstOpen.close()

            val secondOpen = openMigrating(name)
            database = secondOpen
            val reopened = SkinRepository(secondOpen.skins())
            assertEquals(setOf("hao-lam"), reopened.favoriteIds.first())
            assertEquals("hao-lam-binh-minh", reopened.selections.first().getValue("hao-lam").skinId)
            assertEquals("phase1-operation", secondOpen.library().find("jade-ridge")?.operationId)
        } finally {
            database?.close()
            context.deleteDatabase(name)
        }
    }

    private fun openMigrating(name: String) = Room.databaseBuilder(context, LunarDatabase::class.java, name)
        .addMigrations(LunarDatabase.MIGRATION_1_2)
        .build()
}
