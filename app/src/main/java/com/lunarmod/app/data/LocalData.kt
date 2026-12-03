package com.lunarmod.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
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

@Database(entities = [LibraryEntry::class], version = 1, exportSchema = true)
abstract class LunarDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao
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
