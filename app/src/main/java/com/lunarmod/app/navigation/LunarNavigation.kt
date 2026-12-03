package com.lunarmod.app.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.lunarmod.app.ActionNotice
import com.lunarmod.app.LoadState
import com.lunarmod.app.LunarViewModel
import com.lunarmod.app.RecoveryOutcome
import com.lunarmod.app.R
import com.lunarmod.app.data.AssetAction
import com.lunarmod.app.data.InstallStatus
import com.lunarmod.app.designsystem.*
import com.lunarmod.app.feature.catalog.CatalogScreen
import com.lunarmod.app.feature.detail.DetailScreen
import com.lunarmod.app.feature.home.HomeScreen
import com.lunarmod.app.feature.library.LibraryScreen
import com.lunarmod.app.feature.settings.SettingsScreen
import com.lunarmod.asset.EngineError

private enum class Tab(val route: String, val label: Int, val icon: Int) {
    HOME("home", R.string.nav_home, R.drawable.ic_home),
    CATALOG("catalog", R.string.nav_catalog, R.drawable.ic_catalog),
    LIBRARY("library", R.string.nav_library, R.drawable.ic_library),
    SETTINGS("settings", R.string.nav_settings, R.drawable.ic_settings),
}

private const val DETAIL = "detail/{id}"

@Composable
fun LunarNavigation(model: LunarViewModel) {
    val catalog by model.catalog.collectAsStateWithLifecycle()
    val library by model.library.collectAsStateWithLifecycle()
    val query by model.query.collectAsStateWithLifecycle()
    val category by model.category.collectAsStateWithLifecycle()
    val job by model.progress.collectAsStateWithLifecycle()
    val usage by model.usage.collectAsStateWithLifecycle()
    val theme by model.theme.collectAsStateWithLifecycle()
    val notice by model.notice.collectAsStateWithLifecycle()

    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: Tab.HOME.route
    val currentTab = Tab.entries.firstOrNull { it.route == route }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(notice) {
        val message = notice?.let(::actionNoticeMessageId) ?: return@LaunchedEffect
        snackbar.showSnackbar(context.getString(message))
        model.clearNotice()
    }

    val browse = { nav.openTab(Tab.CATALOG) }
    val open: (String) -> Unit = { id -> nav.navigate("detail/$id") { launchSingleTop = true } }
    val retry: () -> Unit = { model.loadCatalog() }
    Scaffold(
        topBar = {
            val title = currentTab?.let { if (it == Tab.HOME) R.string.app_name else it.label } ?: R.string.nav_detail
            LunarTopBar(title, if (currentTab == null) ({ nav.popBackStack() }) else null)
        },
        bottomBar = {
            if (currentTab != null) {
                NavigationBar {
                    Tab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = currentTab == tab,
                            onClick = { nav.openTab(tab) },
                            icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                            label = { Text(stringResource(tab.label)) },
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { insets ->
        NavHost(navController = nav, startDestination = Tab.HOME.route, modifier = Modifier.padding(insets)) {
            composable(Tab.HOME.route) { HomeScreen(catalog, browse, open, retry) }
            composable(Tab.CATALOG.route) {
                CatalogScreen(catalog, query, category, model::setQuery, model::setCategory, open, retry)
            }
            composable(Tab.LIBRARY.route) {
                LibraryScreen(library, (catalog as? LoadState.Ready)?.data?.items.orEmpty(), job, open,
                    { model.restore(it) }, { model.recover(it) }, { model.remove(it) }, browse, model::retryLibrary)
            }
            composable(Tab.SETTINGS.route) {
                SettingsScreen(theme, usage, job != null, { model.setTheme(it) }, { model.clearCache() })
            }
            composable(DETAIL) { destination ->
                val id = destination.arguments?.getString("id")
                Box(Modifier.fillMaxSize()) {
                    LoadPanel(catalog, R.string.catalog_error, retry) { data ->
                        val item = data.items.firstOrNull { it.id == id }
                        if (item == null) StatePanel(R.string.resource_missing)
                        else {
                            val saved = (library as? LoadState.Ready)?.data?.firstOrNull { it.resourceId == item.id }
                            val localImage = saved?.takeIf {
                                it.status == InstallStatus.INSTALLED ||
                                    (it.status == InstallStatus.IMPORTED && it.errorCode == null)
                            }?.let(model::localPreview)
                            DetailScreen(item, data.categoryName(item.categoryId), saved, job,
                                library is LoadState.Ready, localImage, { model.install(item) },
                                { model.restore(item.id) }, { model.recover(item.id) })
                        }
                    }
                }
            }
        }
    }
}

private fun NavController.openTab(tab: Tab) = navigate(tab.route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

internal fun actionNoticeMessageId(notice: ActionNotice): Int? {
    if (notice.error != null) {
        if (notice.action == AssetAction.RECOVER) {
            return if (notice.error == EngineError.RECOVERY_REQUIRED) R.string.error_recovery
            else R.string.error_recovery_failed
        }
        return when (notice.error) {
            EngineError.INSUFFICIENT_STORAGE -> R.string.error_space
            EngineError.OPERATION_CONFLICT -> R.string.error_busy
            EngineError.RECOVERY_REQUIRED -> R.string.error_recovery
            EngineError.ROLLBACK_FAILED -> R.string.error_recovery_failed
            EngineError.INVALID_MANIFEST, EngineError.UNSUPPORTED_SCHEMA, EngineError.INCOMPATIBLE_TARGET,
            EngineError.INTEGRITY_FAILURE, EngineError.SIZE_LIMIT_EXCEEDED, EngineError.UNSAFE_ARCHIVE,
            EngineError.UNSUPPORTED_RESOURCE_TYPE, EngineError.DEPENDENCY_FAILURE -> R.string.error_package
            else -> R.string.error_io
        }
    }
    return when (notice.action) {
        AssetAction.INSTALL -> R.string.message_installed
        AssetAction.RESTORE -> R.string.message_restored
        AssetAction.RECOVER -> when (notice.recoveryOutcome) {
            RecoveryOutcome.INSTALLATION_RECONCILED -> R.string.message_reconciled_install
            RecoveryOutcome.ORIGINALS_RESTORED -> R.string.message_recovered_originals
            null -> R.string.error_recovery
        }
        AssetAction.REMOVE -> R.string.message_removed
        AssetAction.CLEAR_CACHE -> R.string.message_cache
        else -> null
    }
}
