package com.lunarmod.studio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope

class StudioViewModel(repository: ModStudioRepository) : ViewModel() {
    val controller = ModStudioController(repository, viewModelScope)
}

private val StudioDarkColors = darkColorScheme(
    primary = Color(0xFFF59E0B),
    onPrimary = Color(0xFF1F1600),
    primaryContainer = Color(0xFF4A3200),
    onPrimaryContainer = Color(0xFFFFDEA6),
    secondary = Color(0xFFA78BFA),
    onSecondary = Color(0xFF1F103F),
    secondaryContainer = Color(0xFF33205C),
    onSecondaryContainer = Color(0xFFE9DDFF),
    tertiary = Color(0xFF34D399),
    onTertiary = Color(0xFF002114),
    tertiaryContainer = Color(0xFF0B3B2B),
    onTertiaryContainer = Color(0xFFA7F3D0),
    background = Color(0xFF110E1A),
    surface = Color(0xFF151221),
    surfaceContainer = Color(0xFF1D192B),
    surfaceContainerHigh = Color(0xFF262138),
    surfaceContainerHighest = Color(0xFF312B47),
    surfaceContainerLow = Color(0xFF181424),
)

class StudioActivity : ComponentActivity() {
    private val viewModel by viewModels<StudioViewModel> {
        val repo = (application as StudioApplication).repository
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = StudioViewModel(repo) as T
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = StudioDarkColors) {
                var selectedTab by rememberSaveable { mutableIntStateOf(0) }
                val tabs = listOf(
                    R.string.nav_studio_build to "⚒",
                    R.string.nav_studio_catalog to "★",
                    R.string.nav_studio_inspect to "⛨",
                )
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text(stringResource(R.string.app_name)) },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surface,
                            ),
                        )
                    },
                    bottomBar = {
                        NavigationBar {
                            tabs.forEachIndexed { idx, (labelRes, glyph) ->
                                NavigationBarItem(
                                    selected = selectedTab == idx,
                                    onClick = { selectedTab = idx },
                                    icon = { Text(glyph, style = MaterialTheme.typography.titleMedium) },
                                    label = { Text(stringResource(labelRes)) },
                                )
                            }
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.background,
                ) { padding ->
                    Box(Modifier.padding(padding)) {
                        when (selectedTab) {
                            0 -> StudioBuildTab(viewModel.controller, openHeroBrowser = { selectedTab = 1 })
                            1 -> StudioCatalogTab(viewModel.controller, openBuildTab = { selectedTab = 0 })
                            else -> StudioInspectTab(viewModel.controller)
                        }
                    }
                }
            }
        }
    }
}
