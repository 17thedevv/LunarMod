package com.lunarmod.app.feature.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lunarmod.app.LoadState
import com.lunarmod.app.R
import com.lunarmod.app.data.HeroCatalog
import com.lunarmod.app.data.SkinSelectionEntity
import com.lunarmod.app.designsystem.SkinPortrait
import com.lunarmod.app.designsystem.StatePanel

@Composable
fun HomeDashboardScreen(
    state: LoadState<HeroCatalog>,
    selections: LoadState<Map<String, SkinSelectionEntity>>,
    openHeroes: () -> Unit,
    openPacks: () -> Unit,
    openSelected: () -> Unit,
    openRestore: () -> Unit,
    openSkin: (String) -> Unit,
    retry: () -> Unit,
    retrySelections: () -> Unit,
    openStudio: () -> Unit = {},
) {
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Box(Modifier.fillMaxWidth(), contentAlignment = androidx.compose.ui.Alignment.CenterEnd) {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(20.dp)) {
                    Text(stringResource(R.string.home_preview_status), Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
        item { Text(stringResource(R.string.home_utility_heading), style = MaterialTheme.typography.titleMedium) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                UtilityCard(R.string.utility_costumes, R.drawable.ic_wardrobe, openHeroes, Modifier.weight(1f), "utility-costumes")
                UtilityCard(R.string.utility_packs, R.drawable.ic_packs, openPacks, Modifier.weight(1f), "utility-packs")
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                UtilityCard(R.string.utility_selected, R.drawable.ic_selected, openSelected, Modifier.weight(1f), "utility-selected",
                    (selections as? LoadState.Ready)?.data?.size?.takeIf { it > 0 }?.toString())
                UtilityCard(R.string.utility_restore, R.drawable.ic_restore, openRestore, Modifier.weight(1f), "utility-restore")
            }
        }
        item {
            UtilityCard(
                R.string.utility_studio,
                R.drawable.ic_packs,
                openStudio,
                Modifier.fillMaxWidth(),
                "utility-studio",
                stringResource(R.string.utility_studio_subtitle),
            )
        }
        if (selections is LoadState.Loading) item { StatePanel(R.string.skin_state_loading) }
        if (selections is LoadState.Error) item { StatePanel(R.string.skin_state_error, retry = retrySelections) }
        item { Text(stringResource(R.string.home_recent_heading), style = MaterialTheme.typography.titleMedium) }
        when (state) {
            is LoadState.Ready -> {
                val recent = state.data.recentSkins(4)
                if (recent.isEmpty()) item { StatePanel(R.string.home_recent_empty) }
                else item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(recent, key = { it.id }) { skin ->
                            val hero = state.data.hero(skin.heroId) ?: return@items
                            Card(
                                onClick = { openSkin(skin.id) },
                                modifier = Modifier.width(142.dp).testTag("recent-${skin.id}"),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                            SkinPortrait(skin.previewReference, skin.previewCell,
                                stringResource(R.string.skin_artwork_description, hero.displayName, skin.displayName),
                                    Modifier.fillMaxWidth().height(152.dp))
                                Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(hero.displayName, style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(skin.displayName, style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
            LoadState.Loading -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            LoadState.Error -> item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.catalog_error))
                        TextButton(onClick = retry, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.catalog_retry))
                        }
                    }
                }
            }
        }
        item { Text(stringResource(R.string.skin_sandbox_notice),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun UtilityCard(
    label: Int,
    icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String,
    detail: String? = null,
) {
    Card(
        onClick = onClick,
        modifier = modifier.heightIn(min = 98.dp).testTag(testTag),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(label), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (detail != null) Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
