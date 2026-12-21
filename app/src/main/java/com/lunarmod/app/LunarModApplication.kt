package com.lunarmod.app

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import com.lunarmod.app.data.AssetRepository
import com.lunarmod.app.data.CatalogRepository
import com.lunarmod.app.data.LunarDatabase
import com.lunarmod.app.data.HeroCatalogRepository
import com.lunarmod.app.data.ModHubRepository
import com.lunarmod.app.data.SkinRepository
import com.lunarmod.app.data.SettingsRepository
import com.lunarmod.app.feature.installer.UnifiedPackageInstaller
import com.lunarmod.asset.TargetContext
import java.io.File
import rikka.shizuku.ShizukuProvider

private val Application.preferences by preferencesDataStore(name = "settings")

class LunarModApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        ShizukuProvider.disableAutomaticSuiInitialization()
    }

    private val database by lazy {
        Room.databaseBuilder(this, LunarDatabase::class.java, "lunarmod.db")
            .addMigrations(LunarDatabase.MIGRATION_1_2)
            .build()
    }
    val catalogRepository by lazy { CatalogRepository { assets.open("catalog.json").reader(Charsets.UTF_8) } }
    val heroCatalogRepository by lazy {
        HeroCatalogRepository { assets.open("phase2/heroes.json").reader(Charsets.UTF_8) }
    }
    val skinRepository by lazy { SkinRepository(database.skins()) }
    val settingsRepository by lazy { SettingsRepository(preferences) }
    val assetRepository by lazy {
        AssetRepository(
            database.library(), File(filesDir, "lunarmod-library"), File(cacheDir, "lunarmod-packages"),
            { assets.open(it) }, TargetContext("lunarmod-preview", "1.0.0", Build.VERSION.SDK_INT),
        )
    }
    val modHubRepository by lazy {
        ModHubRepository(File(filesDir, "lunarmod-vault"), File(cacheDir, "lunarmod-hub-cache"))
    }
    val packageInstaller by lazy {
        UnifiedPackageInstaller(this, modHubRepository)
    }
}
