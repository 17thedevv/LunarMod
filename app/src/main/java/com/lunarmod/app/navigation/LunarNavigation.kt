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
import com.lunarmod.app.R
import com.lunarmod.app.RecoveryOutcome
import com.lunarmod.app.data.AssetAction
import com.lunarmod.app.data.Catalog
import com.lunarmod.app.data.HeroCatalog
import com.lunarmod.app.data.InstallStatus
import com.lunarmod.app.data.asResourceItem
import com.lunarmod.app.designsystem.LunarTopBar
import com.lunarmod.app.designsystem.LoadPanel
import com.lunarmod.app.designsystem.LunarModTheme
import com.lunarmod.app.designsystem.StatePanel
import com.lunarmod.app.feature.catalog.CatalogScreen
import com.lunarmod.app.feature.catalog.HeroCatalogScreen
import com.lunarmod.app.feature.catalog.HeroSkinsScreen
import com.lunarmod.app.feature.collection.SelectedSkinsScreen
import com.lunarmod.app.feature.collection.SkinPackDetailScreen
import com.lunarmod.app.feature.collection.SkinPackListScreen
import com.lunarmod.app.feature.detail.DetailScreen
import com.lunarmod.app.feature.detail.SkinDetailScreen
import com.lunarmod.app.feature.home.HomeDashboardScreen
import com.lunarmod.app.feature.library.LibraryScreen
import com.lunarmod.app.feature.settings.SettingsScreen
import com.lunarmod.app.feature.hub.HubCatalogTab
import com.lunarmod.app.feature.hub.HubFileTab
import com.lunarmod.app.feature.hub.HubMixTab
import com.lunarmod.app.feature.hub.HubRestoreTab
import com.lunarmod.asset.EngineError

private enum class Tab(val route: String, val label: Int, val icon: Int) {
    HUB_CATALOG("hub-catalog", R.string.nav_hub_catalog, R.drawable.ic_catalog),
    HUB_MIX("hub-mix", R.string.nav_hub_mix, R.drawable.ic_packs),
    HUB_FILE("hub-file", R.string.nav_hub_file, R.drawable.ic_selected),
    HUB_RESTORE("hub-restore", R.string.nav_hub_restore, R.drawable.ic_restore),
}

private const val LEGACY_HOME = "home"
private const val LEGACY_HEROES = "heroes"
private const val LEGACY_COLLECTION = "collection"
private const val LEGACY_SELECTED = "selected"
private const val HERO_SKINS = "hero/{heroId}"
private const val SKIN_DETAIL = "skin/{skinId}"
private const val PACK_DETAIL = "pack/{packId}"
private const val LEGACY_LIBRARY = "asset-library"
private const val LEGACY_CATALOG = "asset-catalog"
private const val LEGACY_DETAIL = "asset-detail/{id}"
private const val SETTINGS = "settings"

@Composable
fun LunarNavigation(model: LunarViewModel) {
    val catalogState by model.catalog.collectAsStateWithLifecycle()
    val heroCatalogState by model.heroCatalog.collectAsStateWithLifecycle()
    val library by model.library.collectAsStateWithLifecycle()
    val query by model.query.collectAsStateWithLifecycle()
    val category by model.category.collectAsStateWithLifecycle()
    val heroQuery by model.heroQuery.collectAsStateWithLifecycle()
    val heroRole by model.heroRole.collectAsStateWithLifecycle()
    val favoritesOnly by model.favoritesOnly.collectAsStateWithLifecycle()
    val favoriteIds by model.favoriteIds.collectAsStateWithLifecycle()
    val selections by model.skinSelections.collectAsStateWithLifecycle()
    val job by model.progress.collectAsStateWithLifecycle()
    val usage by model.usage.collectAsStateWithLifecycle()
    val theme by model.theme.collectAsStateWithLifecycle()
    val notice by model.notice.collectAsStateWithLifecycle()

    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: Tab.HUB_CATALOG.route
    val currentTab = Tab.entries.firstOrNull { it.route == route }
    val heroCatalog = (heroCatalogState as? LoadState.Ready)?.data
    val readyHeroCatalog = (heroCatalogState as? LoadState.Ready)?.data
    val legacyCatalog = (catalogState as? LoadState.Ready)?.data
    val libraryCatalog = remember(legacyCatalog, heroCatalog) {
        val categories = legacyCatalog?.categories.orEmpty() + heroCatalog?.roles.orEmpty().map { com.lunarmod.app.data.Category(it.id, it.name) }
        val skins = heroCatalog?.skins.orEmpty().mapNotNull { skin ->
            heroCatalog?.hero(skin.heroId)?.let { hero -> skin.asResourceItem(hero) }
        }
        Catalog(categories, legacyCatalog?.items.orEmpty() + skins)
    }
    val phase2ResourceById = remember(heroCatalog) {
        heroCatalog?.skins.orEmpty().mapNotNull { skin -> heroCatalog?.hero(skin.heroId)?.let { skin.id to skin.asResourceItem(it) } }.toMap()
    }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(notice) {
        val message = notice?.let(::actionNoticeMessageId) ?: return@LaunchedEffect
        snackbar.showSnackbar(context.getString(message))
        model.clearNotice()
    }

    val openTab: (Tab) -> Unit = { tab -> nav.openTab(tab) }
    val openHero: (String) -> Unit = { id -> nav.navigate("hero/$id") { launchSingleTop = true } }
    val openSkin: (String) -> Unit = { id -> nav.navigate("skin/$id") { launchSingleTop = true } }
    val openPack: (String) -> Unit = { id -> nav.navigate("pack/$id") { launchSingleTop = true } }
    val openLibrary: () -> Unit = { nav.navigate(LEGACY_LIBRARY) }

    val titleRes = when (route) {
        Tab.HUB_CATALOG.route -> R.string.hub_catalog_title
        Tab.HUB_MIX.route -> R.string.nav_hub_mix
        Tab.HUB_FILE.route -> R.string.nav_hub_file
        Tab.HUB_RESTORE.route -> R.string.nav_hub_restore
        LEGACY_HOME -> R.string.app_name
        LEGACY_HEROES -> R.string.hero_catalog_title
        LEGACY_COLLECTION -> R.string.skin_pack_title
        LEGACY_SELECTED -> R.string.utility_selected
        SETTINGS -> R.string.nav_settings
        LEGACY_LIBRARY -> R.string.nav_library
        LEGACY_CATALOG -> R.string.phase1_catalog
        HERO_SKINS -> R.string.nav_heroes
        else -> R.string.nav_detail
    }
    val titleText = when (route) {
        LEGACY_DETAIL -> libraryCatalog.items.firstOrNull { it.id == entry?.arguments?.getString("id") }?.name
        else -> null
    }

    Scaffold(
        topBar = {
            LunarTopBar(
                title = titleRes,
                titleText = titleText,
                onBack = if (currentTab == null) ({ nav.popBackStack() }) else null,
                onSettings = if (currentTab != null) ({ nav.navigate(SETTINGS) }) else null,
            )
        },
        bottomBar = {
            if (currentTab != null) NavigationBar {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { openTab(tab) },
                        icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                        label = { Text(stringResource(tab.label)) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { insets ->
        NavHost(navController = nav, startDestination = Tab.HUB_CATALOG.route, modifier = Modifier.padding(insets)) {
            composable(Tab.HUB_CATALOG.route) {
                val controller = model.hubController
                if (controller == null) StatePanel(R.string.resource_missing)
                else HubCatalogTab(
                    controller = controller,
                    openMixTab = { openTab(Tab.HUB_MIX) },
                    openFileTab = { openTab(Tab.HUB_FILE) },
                )
            }
            composable(Tab.HUB_MIX.route) {
                val controller = model.hubController
                if (controller == null) StatePanel(R.string.resource_missing)
                else HubMixTab(controller)
            }
            composable(Tab.HUB_FILE.route) {
                val controller = model.hubController
                if (controller == null) StatePanel(R.string.resource_missing)
                else HubFileTab(
                    controller = controller,
                    openMixTab = { openTab(Tab.HUB_MIX) },
                    openRestoreTab = { openTab(Tab.HUB_RESTORE) },
                )
            }
            composable(Tab.HUB_RESTORE.route) {
                val controller = model.hubController
                if (controller == null) StatePanel(R.string.resource_missing)
                else HubRestoreTab(controller)
            }
            composable(LEGACY_HOME) {
                HomeDashboardScreen(
                    state = heroCatalogState,
                    selections = selections,
                    openHeroes = { nav.navigate(LEGACY_HEROES) },
                    openPacks = { nav.navigate(LEGACY_COLLECTION) },
                    openSelected = { nav.navigate(LEGACY_SELECTED) },
                    openRestore = openLibrary,
                    openSkin = openSkin,
                    retry = model::loadHeroCatalog,
                    retrySelections = model::retrySkinState,
                    openStudio = { openTab(Tab.HUB_CATALOG) },
                )
            }
            composable(LEGACY_HEROES) {
                HeroCatalogScreen(
                    state = heroCatalogState, query = heroQuery, roleId = heroRole,
                    favoriteIds = favoriteIds, favoritesOnly = favoritesOnly,
                    onQuery = model::setHeroQuery, onRole = model::setHeroRole,
                    onFavoritesOnly = model::setFavoritesOnly, onFavorite = { model.toggleFavorite(it) },
                    openHero = openHero, retry = model::retrySkinState,
                )
            }
            composable(HERO_SKINS) { destination ->
                val heroId = destination.arguments?.getString("heroId").orEmpty()
                when (heroCatalogState) {
                    LoadState.Loading -> StatePanel(R.string.loading)
                    LoadState.Error -> StatePanel(R.string.catalog_error, retry = model::loadHeroCatalog)
                    is LoadState.Ready -> readyHeroCatalog?.let { loaded -> HeroSkinsScreen(
                        loaded, heroId, selections, library,
                        onSelect = { model.selectSkin(heroId, it) }, openSkin = openSkin,
                        retrySelections = model::retrySkinState,
                    ) } ?: StatePanel(R.string.catalog_error, retry = { model.loadHeroCatalog() })
                }
            }
            composable(SKIN_DETAIL) { destination ->
                val skinId = destination.arguments?.getString("skinId").orEmpty()
                val skin = heroCatalog?.skin(skinId)
                val hero = skin?.let { heroCatalog?.hero(it.heroId) }
                if (skin == null || hero == null) {
                    if (heroCatalogState is LoadState.Loading) StatePanel(R.string.loading)
                    else StatePanel(R.string.resource_missing)
                } else {
                    val entryState = (library as? LoadState.Ready)?.data?.associateBy { it.resourceId }
                    val installed = entryState?.get(skin.id)?.takeIf { it.status == InstallStatus.INSTALLED && !it.needsRecovery }
                    SkinDetailScreen(
                        skin = skin, hero = hero, selections = selections,
                        entry = entryState?.get(skin.id), localImage = installed?.let(model::localPreview),
                        libraryReady = library is LoadState.Ready, job = job,
                        onSelect = { model.selectSkin(hero.id, skin.id) }, onApply = { model.installSkin(skin.id) },
                        onRestore = { model.restoreSkin(skin.id) }, onRecover = { model.recover(skin.id) },
                        retrySelections = model::retrySkinState,
                    )
                }
            }
            composable(LEGACY_COLLECTION) {
                if (heroCatalog == null) LoadPanel(heroCatalogState, R.string.catalog_error, model::loadHeroCatalog) {}
                else SkinPackListScreen(heroCatalog, selections, openPack, model::retrySkinState)
            }
            composable(PACK_DETAIL) { destination ->
                val packId = destination.arguments?.getString("packId").orEmpty()
                if (heroCatalog == null) {
                    if (heroCatalogState is LoadState.Loading) StatePanel(R.string.loading)
                    else StatePanel(R.string.resource_missing)
                } else SkinPackDetailScreen(heroCatalog, packId, selections, openSkin, model::selectSkinPack, model::retrySkinState)
            }
            composable(LEGACY_SELECTED) {
                if (heroCatalog == null) LoadPanel(heroCatalogState, R.string.catalog_error, model::loadHeroCatalog) {}
                else SelectedSkinsScreen(
                    catalog = heroCatalog, selections = selections, library = library,
                    openSkin = openSkin, changeHero = openHero, removeSelection = model::removeSelection,
                    undoSelection = model::undoSelection, clearAll = model::clearSelections,
                    retrySelections = model::retrySkinState,
                )
            }
            composable(SETTINGS) {
                SettingsScreen(theme, usage, job != null, model::setTheme, { model.clearCache() }, openLibrary,
                    { nav.navigate(LEGACY_CATALOG) }, { openTab(Tab.HUB_CATALOG) })
            }
            composable(LEGACY_LIBRARY) {
                LibraryScreen(library, libraryCatalog.items, job, { id ->
                    if (id in phase2ResourceById) openSkin(id) else nav.navigate("asset-detail/$id")
                }, model::restore, model::recover, model::remove,
                    { nav.navigate(LEGACY_CATALOG) }, model::retryLibrary)
            }
            composable(LEGACY_CATALOG) {
                CatalogScreen(catalogState, query, category, model::setQuery, model::setCategory,
                    { id -> nav.navigate("asset-detail/$id") { launchSingleTop = true } }, model::loadCatalog)
            }
            composable(LEGACY_DETAIL) { destination ->
                val id = destination.arguments?.getString("id")
                val item = libraryCatalog.items.firstOrNull { it.id == id }
                if (item == null) StatePanel(R.string.resource_missing)
                else {
                    val saved = (library as? LoadState.Ready)?.data?.firstOrNull { it.resourceId == item.id }
                    val localImage = saved?.takeIf {
                        it.status == InstallStatus.INSTALLED ||
                            (it.status == InstallStatus.IMPORTED && it.errorCode == null)
                    }?.let(model::localPreview)
                    DetailScreen(item, libraryCatalog.categoryName(item.categoryId), saved, job,
                        library is LoadState.Ready, localImage, { model.install(item) },
                        { model.restore(item.id) }, { model.recover(item.id) })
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
            RecoveryOutcome.REMOVAL_RECONCILED -> R.string.message_reconciled_removal
            null -> R.string.error_recovery
        }
        AssetAction.REMOVE -> R.string.message_removed
        AssetAction.CLEAR_CACHE -> R.string.message_cache
        else -> null
    }
}
