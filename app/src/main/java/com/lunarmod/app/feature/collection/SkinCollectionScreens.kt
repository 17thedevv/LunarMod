package com.lunarmod.app.feature.collection

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lunarmod.app.LoadState
import com.lunarmod.app.R
import com.lunarmod.app.data.*
import com.lunarmod.app.designsystem.ConfirmAction
import com.lunarmod.app.designsystem.SkinPortrait
import com.lunarmod.app.designsystem.StatePanel
import kotlinx.coroutines.launch
import androidx.compose.material3.SnackbarResult

@Composable
fun SkinPackListScreen(
    catalog: HeroCatalog,
    selections: LoadState<Map<String, SkinSelectionEntity>>,
    openPack: (String) -> Unit,
    retrySelections: () -> Unit,
) {
    val selectionMap = (selections as? LoadState.Ready)?.data.orEmpty()
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (selections is LoadState.Loading) item { StatePanel(R.string.skin_state_loading) }
        if (selections is LoadState.Error) item { StatePanel(R.string.skin_state_error, retry = retrySelections) }
        items(catalog.packs, key = { it.id }) { pack ->
            val skins = catalog.skinsForPack(pack)
            val packages = skins.count { it.hasLocalPackage }
            Card(
                onClick = { openPack(pack.id) },
                modifier = Modifier.fillMaxWidth().testTag("skin-pack-${pack.id}"),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pack.name, style = MaterialTheme.typography.titleLarge)
                    Text(pack.description, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(skins, key = { it.id }) { skin ->
                            val hero = catalog.hero(skin.heroId) ?: return@items
                            SkinPortrait(skin.previewReference, skin.previewCell,
                                stringResource(R.string.skin_artwork_description, hero.displayName, skin.displayName),
                                Modifier.size(width = 76.dp, height = 96.dp))
                        }
                    }
                    Text(pluralStringResource(R.plurals.skin_pack_count, skins.size, skins.size, packages),
                        color = MaterialTheme.colorScheme.primary)
                    val selectedCount = skins.count { selectionMap[it.heroId]?.skinId == it.id }
                    if (selectedCount > 0) Text(pluralStringResource(R.plurals.skin_pack_selected_count, selectedCount, selectedCount),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun SkinPackDetailScreen(
    catalog: HeroCatalog,
    packId: String,
    selections: LoadState<Map<String, SkinSelectionEntity>>,
    openSkin: (String) -> Unit,
    onChoose: (String) -> Unit,
    retrySelections: () -> Unit,
) {
    val pack = catalog.pack(packId)
    if (pack == null) {
        StatePanel(R.string.resource_missing)
        return
    }
    val skins = catalog.skinsForPack(pack)
    val selectionMap = (selections as? LoadState.Ready)?.data
    val replacesExisting = skins.any { skin ->
        selectionMap?.get(skin.heroId)?.skinId?.let { it != skin.id } == true
    }
    var confirmChoice by rememberSaveable { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (selections is LoadState.Loading) item { StatePanel(R.string.skin_state_loading) }
        if (selections is LoadState.Error) item { StatePanel(R.string.skin_state_error, retry = retrySelections) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(pack.name, style = MaterialTheme.typography.headlineSmall)
                Text(pack.description, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.skin_pack_composition), style = MaterialTheme.typography.titleMedium)
            }
        }
        items(skins, key = { it.id }) { skin ->
            val hero = catalog.hero(skin.heroId) ?: return@items
            Card(
                onClick = { openSkin(skin.id) },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SkinPortrait(skin.previewReference, skin.previewCell,
                        stringResource(R.string.skin_artwork_description, hero.displayName, skin.displayName),
                        Modifier.size(width = 70.dp, height = 92.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(hero.displayName, color = MaterialTheme.colorScheme.primary)
                        Text(skin.displayName, style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(if (skin.hasLocalPackage) R.string.skin_package_available else R.string.skin_package_unavailable),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (selectionMap?.get(hero.id)?.skinId == skin.id) Text(stringResource(R.string.skin_selected_badge),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    TextButton(onClick = { openSkin(skin.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.skin_details))
                    }
                }
            }
        }
        item {
            Button(onClick = {
                if (selectionMap == null) return@Button
                if (replacesExisting) confirmChoice = true else onChoose(pack.id)
            }, enabled = selectionMap != null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("choose-pack-$packId")) {
                Text(stringResource(R.string.skin_pack_choose))
            }
        }
        item { Text(stringResource(R.string.skin_pack_selection_note), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    if (confirmChoice && selectionMap != null) ConfirmAction(
        stringResource(R.string.skin_pack_replace_title), stringResource(R.string.skin_pack_replace_body),
        onDismiss = { confirmChoice = false }, onConfirm = { confirmChoice = false; onChoose(pack.id) },
    )
}

@Composable
fun SelectedSkinsScreen(
    catalog: HeroCatalog,
    selections: LoadState<Map<String, SkinSelectionEntity>>,
    library: LoadState<List<LibraryEntry>>,
    openSkin: (String) -> Unit,
    changeHero: (String) -> Unit,
    removeSelection: (String, (SkinSelectionEntity?) -> Unit) -> Unit,
    undoSelection: (SkinSelectionEntity, (Boolean) -> Unit) -> Unit,
    clearAll: () -> Unit,
    retrySelections: () -> Unit,
) {
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val undoLabel = stringResource(R.string.selected_undo)
    val undoConflictMessage = stringResource(R.string.selected_undo_conflict)
    val libraryEntries = (library as? LoadState.Ready)?.data.orEmpty().associateBy { it.resourceId }
    val selectionMap = (selections as? LoadState.Ready)?.data
    val ordered = selectionMap?.values?.sortedByDescending { it.selectedAtMillis }.orEmpty()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 76.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    if (selectionMap != null) Text(pluralStringResource(R.plurals.selected_skin_count, ordered.size, ordered.size), style = MaterialTheme.typography.headlineSmall)
                    if (selectionMap != null && ordered.isNotEmpty()) TextButton(onClick = { confirmClear = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.selected_clear_all))
                    }
                }
                Text(stringResource(R.string.selected_scope_note), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (selections is LoadState.Loading) item { StatePanel(R.string.skin_state_loading) }
            if (selections is LoadState.Error) item { StatePanel(R.string.skin_state_error, retry = retrySelections) }
            if (selectionMap != null && ordered.isEmpty()) item { StatePanel(R.string.selected_empty_title, R.string.selected_empty_hint) }
            items(if (selectionMap == null) emptyList() else ordered, key = { it.heroId }) { selection ->
                val skin = catalog.skin(selection.skinId) ?: return@items
                val hero = catalog.hero(selection.heroId) ?: return@items
                val entry = libraryEntries[skin.id]
                val removedMessage = stringResource(R.string.selected_removed_message, hero.displayName, skin.displayName)
                SelectedSkinRow(
                    heroName = hero.displayName,
                    skin = skin,
                    entry = entry,
                    library = library,
                    openSkin = { openSkin(skin.id) },
                    change = { changeHero(hero.id) },
                    remove = {
                        removeSelection(skin.id) { removed ->
                            if (removed != null) scope.launch {
                                val result = snackbar.showSnackbar(
                                    message = removedMessage,
                                    actionLabel = undoLabel,
                                    withDismissAction = true,
                                )
                                if (result == SnackbarResult.ActionPerformed) {
                                    undoSelection(removed) { restored ->
                                        if (!restored) scope.launch {
                                            snackbar.showSnackbar(undoConflictMessage)
                                        }
                                    }
                                }
                            }
                        }
                    },
                )
            }
            item {
                Text(stringResource(R.string.skin_sandbox_notice), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
    if (confirmClear && selectionMap != null) ConfirmAction(
        stringResource(R.string.selected_clear_title), stringResource(R.string.selected_clear_body),
        onDismiss = { confirmClear = false }, onConfirm = { confirmClear = false; clearAll() },
    )
}

@Composable
private fun SelectedSkinRow(
    heroName: String,
    skin: Skin,
    entry: LibraryEntry?,
    library: LoadState<List<LibraryEntry>>,
    openSkin: () -> Unit,
    change: () -> Unit,
    remove: () -> Unit,
) {
    val appliedStatus = when {
        library is LoadState.Loading -> R.string.selected_application_checking
        library is LoadState.Error -> R.string.selected_application_unknown
        entry?.needsRecovery == true -> R.string.skin_application_recovery
        entry?.status == InstallStatus.INSTALLED -> R.string.skin_application_verified
        else -> R.string.skin_application_not_applied
    }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SkinPortrait(skin.previewReference, skin.previewCell,
                stringResource(R.string.skin_artwork_description, heroName, skin.displayName),
                Modifier.size(width = 64.dp, height = 82.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(heroName, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                Text(skin.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(if (skin.hasLocalPackage) R.string.selected_package_local else R.string.selected_package_missing),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(appliedStatus), style = MaterialTheme.typography.labelSmall,
                    color = if (entry?.needsRecovery == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    TextButton(onClick = openSkin, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.skin_details)) }
                    TextButton(onClick = change, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.selected_change)) }
                    TextButton(onClick = remove, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.selected_remove)) }
                }
            }
        }
    }
}
