package com.lunarmod.app.feature.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lunarmod.app.LoadState
import com.lunarmod.app.R
import com.lunarmod.app.data.Hero
import com.lunarmod.app.data.HeroCatalog
import com.lunarmod.app.designsystem.HeroPortrait
import com.lunarmod.app.designsystem.LoadPanel
import com.lunarmod.app.designsystem.StatePanel
import kotlinx.coroutines.launch

@Composable
fun HeroCatalogScreen(
    state: LoadState<HeroCatalog>,
    query: String,
    roleId: String?,
    favoriteIds: LoadState<Set<String>>,
    favoritesOnly: Boolean,
    onQuery: (String) -> Unit,
    onRole: (String?) -> Unit,
    onFavoritesOnly: (Boolean) -> Unit,
    onFavorite: (String) -> Unit,
    openHero: (String) -> Unit,
    retry: () -> Unit,
) {
    val gridState = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    val scope = rememberCoroutineScope()
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(78.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            OutlinedTextField(
                value = query,
                onValueChange = onQuery,
                modifier = Modifier.fillMaxWidth().testTag("hero-search"),
                singleLine = true,
                label = { Text(stringResource(R.string.hero_search)) },
                shape = RoundedCornerShape(14.dp),
            )
        }
        when (state) {
            is LoadState.Ready -> {
                val catalog = state.data
                val favorites = (favoriteIds as? LoadState.Ready)?.data.orEmpty()
                if (favoriteIds !is LoadState.Ready) item(span = { GridItemSpan(maxLineSpan) }) {
                    when (favoriteIds) {
                        LoadState.Loading -> StatePanel(R.string.skin_state_loading)
                        LoadState.Error -> StatePanel(R.string.skin_state_error, retry = retry)
                        is LoadState.Ready -> Unit
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(stringResource(R.string.role_filter), style = MaterialTheme.typography.labelLarge)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            item(key = "all-roles") {
                                FilterChip(roleId == null, { onRole(null) },
                                    label = { Text(stringResource(R.string.all)) },
                                    modifier = Modifier.heightIn(min = 48.dp))
                            }
                            items(catalog.roles, key = { it.id }) { role ->
                                FilterChip(roleId == role.id, { onRole(role.id) },
                                    label = { Text(role.name) }, modifier = Modifier.heightIn(min = 48.dp))
                            }
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    FilterChip(
                        selected = favoritesOnly,
                        onClick = { onFavoritesOnly(!favoritesOnly) },
                        label = { Text(stringResource(R.string.filter_favorites)) },
                        leadingIcon = {
                            Icon(painterResource(if (favoritesOnly) R.drawable.ic_favorite_filled else R.drawable.ic_favorite_outline),
                                contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("favorites-filter"),
                    )
                }
                val favoritesUnknown = favoriteIds !is LoadState.Ready
                val heroes = if (favoritesOnly && favoritesUnknown) emptyList()
                    else catalog.filterHeroes(query, roleId, favorites, favoritesOnly)
                if (heroes.isEmpty() && !(favoritesOnly && favoritesUnknown)) item(span = { GridItemSpan(maxLineSpan) }) {
                    StatePanel(if (favoritesOnly) R.string.favorites_empty else R.string.heroes_empty)
                }
                items(heroes, key = { it.id }) { hero ->
                    HeroCard(
                        hero = hero,
                        skinCount = catalog.skinsForHero(hero.id).size,
                        favorite = hero.id in favorites,
                        favoriteEnabled = favoriteIds is LoadState.Ready,
                        onOpen = { openHero(hero.id) },
                        onFavorite = { onFavorite(hero.id) },
                    )
                }
            }
            else -> item(span = { GridItemSpan(maxLineSpan) }) {
                LoadPanel(state, R.string.catalog_error, retry) {}
            }
        }
    }
}

@Composable
private fun HeroCard(hero: Hero, skinCount: Int, favorite: Boolean, favoriteEnabled: Boolean, onOpen: () -> Unit, onFavorite: () -> Unit) {
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth().testTag("hero-card-${hero.id}"),
        shape = RoundedCornerShape(15.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(.76f)) {
                HeroPortrait(hero.portraitReference, hero.portraitCell, hero.displayName, Modifier.fillMaxSize())
                IconButton(
                    onClick = onFavorite,
                    enabled = favoriteEnabled,
                    modifier = Modifier.align(Alignment.TopEnd).sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(CircleShape).background(MaterialTheme.colorScheme.surface.copy(alpha = .82f)),
                ) {
                    Icon(
                        painterResource(if (favorite) R.drawable.ic_favorite_filled else R.drawable.ic_favorite_outline),
                        contentDescription = stringResource(if (favorite) R.string.favorite_remove else R.string.favorite_add, hero.displayName),
                        tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Column(Modifier.padding(horizontal = 7.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(hero.displayName, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(pluralStringResource(R.plurals.hero_skin_count, skinCount, skinCount),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
