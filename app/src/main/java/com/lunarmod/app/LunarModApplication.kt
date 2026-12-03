package com.lunarmod.app

import android.app.Application
import android.os.Build
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import com.lunarmod.app.data.AssetRepository
import com.lunarmod.app.data.CatalogRepository
import com.lunarmod.app.data.LunarDatabase
import com.lunarmod.app.data.SettingsRepository
import com.lunarmod.asset.TargetContext
import java.io.File

private val Application.preferences by preferencesDataStore(name = "settings")

class LunarModApplication : Application() {
    private val database by lazy { Room.databaseBuilder(this, LunarDatabase::class.java, "lunarmod.db").build() }
    val catalogRepository by lazy { CatalogRepository { assets.open("catalog.json").reader(Charsets.UTF_8) } }
    val settingsRepository by lazy { SettingsRepository(preferences) }
    val assetRepository by lazy {
        AssetRepository(
            database.library(), File(filesDir, "lunarmod-library"), File(cacheDir, "lunarmod-packages"),
            { assets.open(it) }, TargetContext("lunarmod-preview", "1.0.0", Build.VERSION.SDK_INT),
        )
    }
}
