package com.lunarmod.app

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lunarmod.app.data.AssetAction
import com.lunarmod.app.data.AssetRepository
import com.lunarmod.app.data.AssetRecoveryOutcome
import com.lunarmod.app.data.Catalog
import com.lunarmod.app.data.CatalogRepository
import com.lunarmod.app.data.HeroCatalog
import com.lunarmod.app.data.HeroCatalogRepository
import com.lunarmod.app.data.LibraryEntry
import com.lunarmod.app.data.ModHubRepository
import com.lunarmod.app.data.ResourceItem
import com.lunarmod.app.data.SkinRepository
import com.lunarmod.app.data.SkinSelectionEntity
import com.lunarmod.app.data.asResourceItem
import com.lunarmod.app.data.SettingsRepository
import com.lunarmod.app.data.ThemeMode
import com.lunarmod.app.feature.hub.ModHubController
import com.lunarmod.app.feature.installer.UnifiedPackageInstaller
import com.lunarmod.asset.EngineError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface LoadState<out T> {
    data object Loading : LoadState<Nothing>
    data object Error : LoadState<Nothing>
    data class Ready<T>(val data: T) : LoadState<T>
}

enum class RecoveryOutcome { INSTALLATION_RECONCILED, ORIGINALS_RESTORED, REMOVAL_RECONCILED }

data class ActionNotice(
    val action: AssetAction?,
    val error: EngineError?,
    val recoveryOutcome: RecoveryOutcome? = null,
)

class LunarViewModel(
    private val catalogRepository: CatalogRepository,
    private val heroCatalogRepository: HeroCatalogRepository,
    private val assets: AssetRepository,
    private val skins: SkinRepository,
    private val settings: SettingsRepository,
    private val savedState: SavedStateHandle,
    val modHub: ModHubRepository? = null,
    val packageInstaller: UnifiedPackageInstaller? = null,
) : ViewModel() {
    val hubController: ModHubController? = modHub?.let { ModHubController(it, viewModelScope, packageInstaller) }
    private val _catalog = MutableStateFlow<LoadState<Catalog>>(LoadState.Loading)
    val catalog = _catalog.asStateFlow()
    private val _heroCatalog = MutableStateFlow<LoadState<HeroCatalog>>(LoadState.Loading)
    val heroCatalog = _heroCatalog.asStateFlow()
    val query = savedState.getStateFlow("query", "")
    val category = savedState.getStateFlow<String?>("category", null)
    val heroQuery = savedState.getStateFlow("heroQuery", "")
    val heroRole = savedState.getStateFlow<String?>("heroRole", null)
    val favoritesOnly = savedState.getStateFlow("favoritesOnly", false)
    private val favoriteAttempt = MutableStateFlow(0)
    private val selectionAttempt = MutableStateFlow(0)
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val favoriteIds = favoriteAttempt.flatMapLatest {
        skins.favoriteIds.map<Set<String>, LoadState<Set<String>>> { LoadState.Ready(it) }
            .onStart { emit(LoadState.Loading) }
            .catch { emit(LoadState.Error) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LoadState.Loading)
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val skinSelections = selectionAttempt.flatMapLatest {
        skins.selections.map<Map<String, SkinSelectionEntity>, LoadState<Map<String, SkinSelectionEntity>>> { LoadState.Ready(it) }
            .onStart { emit(LoadState.Loading) }
            .catch { emit(LoadState.Error) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LoadState.Loading)

    private val libraryAttempt = MutableStateFlow(0)
    private val libraryCheck = MutableStateFlow<LoadState<Unit>>(LoadState.Loading)
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val library = libraryAttempt.flatMapLatest {
        combine(assets.entries, libraryCheck) { entries, checked ->
            when (checked) {
                LoadState.Loading -> LoadState.Loading
                LoadState.Error -> LoadState.Error
                is LoadState.Ready -> LoadState.Ready(entries)
            }
        }.onStart { emit(LoadState.Loading) }
            .catch { emit(LoadState.Error) }
    }
        .stateIn(viewModelScope, SharingStarted.Eagerly, LoadState.Loading)

    val progress = assets.progress
    val usage = assets.usage
    private val _notice = MutableStateFlow<ActionNotice?>(null)
    val theme = settings.theme.catch { _notice.value = ActionNotice(null, EngineError.IO_FAILURE) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.DARK)
    val notice = _notice.asStateFlow()

    init {
        loadCatalog()
        loadHeroCatalog()
        retryLibrary()
    }

    fun loadCatalog() = viewModelScope.launch {
        _catalog.value = LoadState.Loading
        _catalog.value = try {
            LoadState.Ready(catalogRepository.load())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            LoadState.Error
        }
    }

    fun loadHeroCatalog() = viewModelScope.launch {
        _heroCatalog.value = LoadState.Loading
        _heroCatalog.value = try {
            LoadState.Ready(heroCatalogRepository.load())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            LoadState.Error
        }
    }

    fun retryLibrary() {
        libraryCheck.value = LoadState.Loading
        libraryAttempt.value++
        viewModelScope.launch {
            val error = assets.check()
            libraryCheck.value = if (error == null) LoadState.Ready(Unit) else LoadState.Error
            if (error != null) _notice.value = ActionNotice(AssetAction.CHECK, error)
        }
    }
    fun setQuery(value: String) { savedState["query"] = value }
    fun setCategory(value: String?) { savedState["category"] = value }
    fun setHeroQuery(value: String) { savedState["heroQuery"] = value }
    fun setHeroRole(value: String?) { savedState["heroRole"] = value }
    fun setFavoritesOnly(value: Boolean) { savedState["favoritesOnly"] = value }
    fun retrySkinState() {
        favoriteAttempt.update { it + 1 }
        selectionAttempt.update { it + 1 }
    }
    fun toggleFavorite(heroId: String) = viewModelScope.launch {
        if (favoriteIds.value !is LoadState.Ready) return@launch
        try { skins.toggleFavorite(heroId) } catch (e: CancellationException) { throw e }
        catch (_: Exception) { _notice.value = ActionNotice(null, EngineError.IO_FAILURE) }
    }
    fun selectSkin(heroId: String, skinId: String) = viewModelScope.launch {
        if (skinSelections.value !is LoadState.Ready) return@launch
        val catalog = (_heroCatalog.value as? LoadState.Ready)?.data ?: return@launch
        if (catalog.skin(skinId)?.heroId != heroId) return@launch
        try { skins.select(heroId, skinId) } catch (e: CancellationException) { throw e }
        catch (_: Exception) { _notice.value = ActionNotice(null, EngineError.IO_FAILURE) }
    }
    fun selectSkinPack(packId: String) = viewModelScope.launch {
        if (skinSelections.value !is LoadState.Ready) return@launch
        val catalog = (_heroCatalog.value as? LoadState.Ready)?.data ?: return@launch
        val pack = catalog.pack(packId) ?: return@launch
        try { skins.selectPack(pack, catalog) } catch (e: CancellationException) { throw e }
        catch (_: Exception) { _notice.value = ActionNotice(null, EngineError.IO_FAILURE) }
    }
    fun removeSelection(skinId: String, onRemoved: (SkinSelectionEntity?) -> Unit = {}) = viewModelScope.launch {
        if (skinSelections.value !is LoadState.Ready) return@launch
        try { onRemoved(skins.removeSelection(skinId)) } catch (e: CancellationException) { throw e }
        catch (_: Exception) { _notice.value = ActionNotice(null, EngineError.IO_FAILURE) }
    }
    fun undoSelection(selection: SkinSelectionEntity, onRestored: (Boolean) -> Unit = {}) = viewModelScope.launch {
        if (skinSelections.value !is LoadState.Ready) return@launch
        try { onRestored(skins.undoRemoval(selection)) } catch (e: CancellationException) { throw e }
        catch (_: Exception) { _notice.value = ActionNotice(null, EngineError.IO_FAILURE) }
    }
    fun clearSelections() = viewModelScope.launch {
        if (skinSelections.value !is LoadState.Ready) return@launch
        try { skins.clearSelections() } catch (e: CancellationException) { throw e }
        catch (_: Exception) { _notice.value = ActionNotice(null, EngineError.IO_FAILURE) }
    }
    fun install(item: ResourceItem) = run(AssetAction.INSTALL) { assets.install(item) }
    fun installSkin(skinId: String) = run(AssetAction.INSTALL) {
        skinResource(skinId)?.let { assets.install(it) } ?: EngineError.MISSING_RESOURCE
    }
    fun restore(id: String) = run(AssetAction.RESTORE) { assets.restore(id) }
    fun restoreSkin(skinId: String) = restore(skinId)
    fun recover(id: String) = viewModelScope.launch {
        val result = assets.recoverDetailed(id)
        val outcome = when (result.outcome) {
            AssetRecoveryOutcome.INSTALLATION_RECONCILED -> RecoveryOutcome.INSTALLATION_RECONCILED
            AssetRecoveryOutcome.ORIGINALS_RESTORED -> RecoveryOutcome.ORIGINALS_RESTORED
            AssetRecoveryOutcome.REMOVAL_RECONCILED -> RecoveryOutcome.REMOVAL_RECONCILED
            null -> null
        }
        _notice.value = ActionNotice(AssetAction.RECOVER, result.error, outcome)
    }
    fun remove(id: String) = run(AssetAction.REMOVE) { assets.remove(id) }
    fun clearCache() = run(AssetAction.CLEAR_CACHE) { assets.clearCache() }
    fun localPreview(entry: LibraryEntry) = assets.localPreview(entry)
    fun clearNotice() { _notice.value = null }

    private fun skinResource(skinId: String): ResourceItem? {
        val catalog = (_heroCatalog.value as? LoadState.Ready)?.data ?: return null
        val skin = catalog.skin(skinId) ?: return null
        val hero = catalog.hero(skin.heroId) ?: return null
        return skin.asResourceItem(hero)
    }

    fun setTheme(mode: ThemeMode) = viewModelScope.launch {
        try {
            settings.setTheme(mode)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _notice.value = ActionNotice(null, EngineError.IO_FAILURE)
        }
    }

    private fun run(action: AssetAction, work: suspend () -> EngineError?) = viewModelScope.launch {
        val error = work()
        if (action != AssetAction.CHECK || error != null) _notice.value = ActionNotice(action, error)
    }
}
