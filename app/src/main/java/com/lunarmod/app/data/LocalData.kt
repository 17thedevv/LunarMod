package com.lunarmod.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode { DARK, SYSTEM, LIGHT }
enum class InstallStatus { IMPORTED, INSTALLING, INSTALLED, RESTORING, REMOVING }

@Entity(tableName = "library")
data class LibraryEntry(
    @PrimaryKey val resourceId: String,
    val version: String,
    val status: InstallStatus,
    val operationId: String?,
    val updatedAt: Long,
    val errorCode: String? = null,
) {
    val needsRecovery: Boolean get() =
        status == InstallStatus.INSTALLING || status == InstallStatus.RESTORING || status == InstallStatus.REMOVING
}

@Dao
interface LibraryDao {
    @Query("SELECT * FROM library ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<LibraryEntry>>

    @Query("SELECT * FROM library")
    suspend fun all(): List<LibraryEntry>

    @Query("SELECT * FROM library WHERE resourceId = :id")
    suspend fun find(id: String): LibraryEntry?

    @Upsert suspend fun save(entry: LibraryEntry)

    @Query("DELETE FROM library WHERE resourceId = :id")
    suspend fun delete(id: String)
}

@Entity(tableName = "skin_selections", indices = [Index("skinId")])
data class SkinSelectionEntity(
    @PrimaryKey val heroId: String,
    val skinId: String,
    val selectedAtMillis: Long,
)

@Entity(tableName = "hero_favorites")
data class HeroFavoriteEntity(
    @PrimaryKey val heroId: String,
    val favoritedAtMillis: Long,
)

@Dao
interface SkinDao {
    @Query("SELECT heroId FROM hero_favorites ORDER BY favoritedAtMillis DESC")
    fun observeFavoriteIds(): Flow<List<String>>

    @Query("SELECT * FROM hero_favorites")
    suspend fun favorites(): List<HeroFavoriteEntity>

    @Query("SELECT * FROM hero_favorites WHERE heroId = :heroId")
    suspend fun favoriteForHero(heroId: String): HeroFavoriteEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun saveFavorite(favorite: HeroFavoriteEntity)

    @Query("DELETE FROM hero_favorites WHERE heroId = :heroId")
    suspend fun deleteFavorite(heroId: String)

    @Transaction
    suspend fun toggleFavorite(heroId: String, timestamp: Long) {
        if (favoriteForHero(heroId) != null) deleteFavorite(heroId)
        else saveFavorite(HeroFavoriteEntity(heroId, timestamp))
    }

    @Query("SELECT * FROM skin_selections ORDER BY selectedAtMillis DESC")
    fun observeSelections(): Flow<List<SkinSelectionEntity>>

    @Query("SELECT * FROM skin_selections ORDER BY selectedAtMillis DESC")
    suspend fun selections(): List<SkinSelectionEntity>

    @Query("SELECT * FROM skin_selections WHERE heroId = :heroId")
    suspend fun selectionForHero(heroId: String): SkinSelectionEntity?

    @Query("SELECT * FROM skin_selections WHERE skinId = :skinId")
    suspend fun selectionForSkin(skinId: String): SkinSelectionEntity?

    @Upsert suspend fun saveSelection(selection: SkinSelectionEntity)

    @Query("DELETE FROM skin_selections WHERE heroId = :heroId")
    suspend fun deleteSelectionForHero(heroId: String)

    @Query("DELETE FROM skin_selections WHERE heroId = :heroId AND skinId = :skinId")
    suspend fun deleteSelectionIfMatches(heroId: String, skinId: String): Int

    @Query("DELETE FROM skin_selections WHERE skinId = :skinId")
    suspend fun deleteSelectionForSkin(skinId: String)

    @Query("DELETE FROM skin_selections")
    suspend fun clearSelections()

    @Transaction
    suspend fun applyPack(selections: List<SkinSelectionEntity>) {
        val heroIds = selections.map { it.heroId }.distinct()
        heroIds.forEach { deleteSelectionForHero(it) }
        selections.forEach { saveSelection(it) }
    }

    @Transaction
    suspend fun undoIfHeroEmpty(selection: SkinSelectionEntity): Boolean {
        if (selectionForHero(selection.heroId) != null) return false
        saveSelection(selection)
        return true
    }

    @Transaction
    suspend fun removeSelectionForSkin(skinId: String): SkinSelectionEntity? {
        val current = selectionForSkin(skinId) ?: return null
        return current.takeIf { deleteSelectionIfMatches(current.heroId, current.skinId) == 1 }
    }
}

@Database(entities = [LibraryEntry::class, SkinSelectionEntity::class, HeroFavoriteEntity::class], version = 2, exportSchema = true)
abstract class LunarDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao
    abstract fun skins(): SkinDao

    companion object {
        /** Adds independent Phase 2 tables and leaves every Phase 1 library row untouched. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `skin_selections` (`heroId` TEXT NOT NULL, `skinId` TEXT NOT NULL, `selectedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`heroId`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_skin_selections_skinId` ON `skin_selections` (`skinId`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `hero_favorites` (`heroId` TEXT NOT NULL, `favoritedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`heroId`))")
            }
        }
    }
}

class SettingsRepository(private val store: DataStore<Preferences>) {
    private val themeKey = stringPreferencesKey("theme")
    val theme: Flow<ThemeMode> = store.data.map { preferences ->
        ThemeMode.entries.firstOrNull { it.name == preferences[themeKey] } ?: ThemeMode.DARK
    }

    suspend fun setTheme(mode: ThemeMode) {
        store.edit { it[themeKey] = mode.name }
    }
}
