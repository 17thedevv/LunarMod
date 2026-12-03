package com.lunarmod.app.feature.catalog

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lunarmod.app.LoadState
import com.lunarmod.app.R
import com.lunarmod.app.data.HeroCatalog
import com.lunarmod.app.data.LibraryEntry
import com.lunarmod.app.data.SkinSelectionEntity
import com.lunarmod.app.data.InstallStatus
import com.lunarmod.app.designsystem.SkinPortrait
import com.lunarmod.app.designsystem.StatePanel

@Composable
fun HeroSkinsScreen(
    catalog: HeroCatalog,
    heroId: String,
    selections: LoadState<Map<String, SkinSelectionEntity>>,
    libraryState: LoadState<List<LibraryEntry>>,
    onSelect: (String) -> Unit,
    openSkin: (String) -> Unit,
    retrySelections: () -> Unit,
) {
    val hero = catalog.hero(heroId)
    if (hero == null) {
        StatePanel(R.string.resource_missing)
        return
    }
    val gridState = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    val library = (libraryState as? LoadState.Ready)?.data.orEmpty().associateBy { it.resourceId }
    val selected = (selections as? LoadState.Ready)?.data?.get(heroId)
    val skins = catalog.skinsForHero(heroId)
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.hero_skin_title, hero.displayName), style = MaterialTheme.typography.headlineSmall)
                Text("${catalog.roleName(hero.roleId)} · ${pluralStringResource(R.plurals.hero_skin_count, skins.size, skins.size)}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (selections !is LoadState.Ready) item(span = { GridItemSpan(maxLineSpan) }) {
            when (selections) {
                LoadState.Loading -> StatePanel(R.string.skin_state_loading)
                LoadState.Error -> StatePanel(R.string.skin_state_error, retry = retrySelections)
                is LoadState.Ready -> Unit
            }
        }
        items(skins, key = { it.id }) { skin ->
            SkinChoiceCard(
                skin = skin,
                heroName = hero.displayName,
                isSelected = selected?.skinId == skin.id,
                selectionEnabled = selections is LoadState.Ready,
                isApplied = library[skin.id]?.status == InstallStatus.INSTALLED && !library.getValue(skin.id).needsRecovery,
                onSelect = { onSelect(skin.id) },
                openSkin = { openSkin(skin.id) },
            )
        }
    }
}

@Composable
private fun SkinChoiceCard(
    skin: com.lunarmod.app.data.Skin,
    heroName: String,
    isSelected: Boolean,
    selectionEnabled: Boolean,
    isApplied: Boolean,
    onSelect: () -> Unit,
    openSkin: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("skin-card-${skin.id}"),
        shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column {
            SkinPortrait(skin.previewReference, skin.previewCell,
                stringResource(R.string.skin_artwork_description, heroName, skin.displayName),
                Modifier.fillMaxWidth().aspectRatio(.78f))
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(skin.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.skin_tier, skin.tier), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(when {
                        isApplied -> R.string.skin_application_verified
                        skin.hasLocalPackage -> R.string.skin_package_available
                        else -> R.string.skin_package_unavailable
                    }),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isApplied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isSelected) Text(stringResource(R.string.skin_selected_badge),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            Button(
                onClick = onSelect,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 48.dp)
                    .testTag("select-${skin.id}"),
                enabled = selectionEnabled && !isSelected,
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(stringResource(if (isSelected) R.string.skin_selected_action else R.string.skin_select), maxLines = 1)
            }
            TextButton(onClick = openSkin, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.skin_details))
            }
        }
    }
}
