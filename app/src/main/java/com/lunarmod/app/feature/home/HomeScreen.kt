package com.lunarmod.app.feature.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lunarmod.app.LoadState
import com.lunarmod.app.R
import com.lunarmod.app.data.Catalog
import com.lunarmod.app.designsystem.*

@Composable
fun HomeScreen(state: LoadState<Catalog>, onBrowse: () -> Unit, open: (String) -> Unit, retry: () -> Unit) {
    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 26.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                Column(Modifier.fillMaxWidth().padding(21.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.sandbox), style = MaterialTheme.typography.labelMedium)
                    Text(stringResource(R.string.home_title), style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.home_subtitle), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = onBrowse, shape = RoundedCornerShape(12.dp)) { Text(stringResource(R.string.browse)) }
                }
            }
        }
        when (state) {
            is LoadState.Ready -> {
                val catalog = state.data
                val featured = catalog.items.filter { it.featured }
                if (featured.isNotEmpty()) {
                    item { SectionHeader(R.string.featured) }
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(featured, key = { it.id }) {
                                ResourceCard(it, catalog.categoryName(it.categoryId), Modifier.width(230.dp)) { open(it.id) }
                            }
                        }
                    }
                }
                if (catalog.items.isNotEmpty()) {
                    item { SectionHeader(R.string.recent) }
                    items(catalog.items.takeLast(3).reversed(), key = { it.id }) { item ->
                        ResourceCard(item, catalog.categoryName(item.categoryId), Modifier.fillMaxWidth()) { open(item.id) }
                    }
                } else item { StatePanel(R.string.catalog_empty) }
            }
            else -> item { LoadPanel(state, R.string.catalog_error, retry) {} }
        }
    }
}
