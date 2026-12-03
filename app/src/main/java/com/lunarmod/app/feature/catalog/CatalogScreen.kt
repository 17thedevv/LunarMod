package com.lunarmod.app.feature.catalog

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lunarmod.app.LoadState
import com.lunarmod.app.R
import com.lunarmod.app.data.Catalog
import com.lunarmod.app.designsystem.*

@Composable
fun CatalogScreen(
    state: LoadState<Catalog>, query: String, category: String?,
    onQuery: (String) -> Unit, onCategory: (String?) -> Unit, open: (String) -> Unit, retry: () -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(155.dp), contentPadding = PaddingValues(20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { LunarSearch(query, onQuery) }
        when (state) {
            is LoadState.Ready -> {
                val catalog = state.data
                item(span = { GridItemSpan(maxLineSpan) }) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            FilterChip(category == null, { onCategory(null) },
                                label = { Text(stringResource(R.string.all)) }, modifier = Modifier.heightIn(min = 48.dp))
                        }
                        rowItems(catalog.categories, key = { it.id }) { item ->
                            FilterChip(category == item.id, { onCategory(item.id) },
                                label = { Text(item.name) }, modifier = Modifier.heightIn(min = 48.dp))
                        }
                    }
                }
                val filtered = catalog.filter(query, category)
                if (filtered.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    StatePanel(R.string.catalog_empty, R.string.empty_hint)
                }
                items(filtered, key = { it.id }) { item ->
                    ResourceCard(item, catalog.categoryName(item.categoryId)) { open(item.id) }
                }
            }
            else -> item(span = { GridItemSpan(maxLineSpan) }) {
                LoadPanel(state, R.string.catalog_error, retry) {}
            }
        }
    }
}
