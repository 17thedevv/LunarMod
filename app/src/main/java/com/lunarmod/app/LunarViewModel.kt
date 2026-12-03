package com.lunarmod.app

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lunarmod.app.data.AssetAction
import com.lunarmod.app.data.AssetRepository
import com.lunarmod.app.data.Catalog
import com.lunarmod.app.data.CatalogRepository
import com.lunarmod.app.data.LibraryEntry
import com.lunarmod.app.data.ResourceItem
import com.lunarmod.app.data.SettingsRepository
import com.lunarmod.app.data.ThemeMode
import com.lunarmod.asset.EngineError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface LoadState<out T> {
    data object Loading : LoadState<Nothing>
    data object Error : LoadState<Nothing>
    data class Ready<T>(val data: T) : LoadState<T>
}

enum class RecoveryOutcome { INSTALLATION_RECONCILED, ORIGINALS_RESTORED }

data class ActionNotice(
    val action: AssetAction?,
    val error: EngineError?,
    val recoveryOutcome: RecoveryOutcome? = null,
)

class LunarViewModel(
    private val catalogRepository: CatalogRepository,
    private val assets: AssetRepository,
    private val settings: SettingsRepository,
    private val savedState: SavedStateHandle,
) : ViewModel() {
    private val _catalog = MutableStateFlow<LoadState<Catalog>>(LoadState.Loading)
    val catalog = _catalog.asStateFlow()
    val query = savedState.getStateFlow("query", "")
    val category = savedState.getStateFlow<String?>("category", null)

    private val libraryAttempt = MutableStateFlow(0)
    private val libraryCheck = MutableStateFlow<LoadState<Unit>>(LoadState.Loading)
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val library = combine(libraryAttempt, assets.entries, libraryCheck) { _, entries, checked ->
        when (checked) {
            LoadState.Loading -> LoadState.Loading
            LoadState.Error -> LoadState.Error
            is LoadState.Ready -> LoadState.Ready(entries)
        }
    }.onStart { emit(LoadState.Loading) }
        .catch { emit(LoadState.Error) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, LoadState.Loading)

    val progress = assets.progress
    val usage = assets.usage
    private val _notice = MutableStateFlow<ActionNotice?>(null)
    val theme = settings.theme.catch { _notice.value = ActionNotice(null, EngineError.IO_FAILURE) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.DARK)
    val notice = _notice.asStateFlow()

    init {
        loadCatalog()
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

    fun retryLibrary() {
        libraryAttempt.value++
        viewModelScope.launch {
            libraryCheck.value = LoadState.Loading
            val error = assets.check()
            libraryCheck.value = if (error == null) LoadState.Ready(Unit) else LoadState.Error
            if (error != null) _notice.value = ActionNotice(AssetAction.CHECK, error)
        }
    }
    fun setQuery(value: String) { savedState["query"] = value }
    fun setCategory(value: String?) { savedState["category"] = value }
    fun install(item: ResourceItem) = run(AssetAction.INSTALL) { assets.install(item) }
    fun restore(id: String) = run(AssetAction.RESTORE) { assets.restore(id) }
    fun recover(id: String) = viewModelScope.launch {
        val error = assets.recover(id)
        val outcome = if (error == null) when (assets.find(id)?.status) {
            com.lunarmod.app.data.InstallStatus.INSTALLED -> RecoveryOutcome.INSTALLATION_RECONCILED
            com.lunarmod.app.data.InstallStatus.IMPORTED -> RecoveryOutcome.ORIGINALS_RESTORED
            else -> null
        } else null
        _notice.value = ActionNotice(AssetAction.RECOVER, error, outcome)
    }
    fun remove(id: String) = run(AssetAction.REMOVE) { assets.remove(id) }
    fun clearCache() = run(AssetAction.CLEAR_CACHE) { assets.clearCache() }
    fun localPreview(entry: LibraryEntry) = assets.localPreview(entry)
    fun clearNotice() { _notice.value = null }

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
