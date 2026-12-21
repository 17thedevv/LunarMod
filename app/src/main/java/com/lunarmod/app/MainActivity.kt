package com.lunarmod.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.lunarmod.app.data.ThemeMode
import com.lunarmod.app.designsystem.LunarModTheme
import com.lunarmod.app.navigation.LunarNavigation

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as LunarModApplication
        val factory = viewModelFactory {
            initializer {
                LunarViewModel(
                    app.catalogRepository, app.heroCatalogRepository, app.assetRepository,
                    app.skinRepository, app.settingsRepository, createSavedStateHandle(),
                    app.modHubRepository, app.packageInstaller,
                )
            }
        }
        setContent {
            val model: LunarViewModel = viewModel(factory = factory)
            val mode by model.theme.collectAsStateWithLifecycle()
            val dark = mode == ThemeMode.DARK || (mode == ThemeMode.SYSTEM && isSystemInDarkTheme())
            SideEffect {
                val transparent = android.graphics.Color.TRANSPARENT
                val bars = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
                enableEdgeToEdge(bars, bars)
            }
            LunarModTheme(dark) { LunarNavigation(model) }
        }
    }
}
