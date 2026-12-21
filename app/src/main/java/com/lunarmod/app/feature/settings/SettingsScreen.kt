package com.lunarmod.app.feature.settings

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.lunarmod.app.BuildConfig
import com.lunarmod.app.R
import com.lunarmod.app.data.StorageUsage
import com.lunarmod.app.data.ThemeMode
import com.lunarmod.app.designsystem.*
import com.lunarmod.app.feature.fileaccess.FileAccessCard

@Composable
fun SettingsScreen(
    theme: ThemeMode, usage: StorageUsage?, busy: Boolean,
    onTheme: (ThemeMode) -> Unit, onClear: () -> Unit,
    openLibrary: () -> Unit, openLegacyCatalog: () -> Unit,
    openStudio: () -> Unit = {},
) {
    val context = LocalContext.current
    var confirm by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        SectionHeader(R.string.appearance)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.selectableGroup().padding(horizontal = 8.dp, vertical = 4.dp)) {
                ThemeMode.entries.forEach { mode ->
                    val label = when (mode) {
                        ThemeMode.DARK -> R.string.theme_dark
                        ThemeMode.SYSTEM -> R.string.theme_system
                        ThemeMode.LIGHT -> R.string.theme_light
                    }
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .selectable(theme == mode, role = Role.RadioButton, onClick = { onTheme(mode) }).padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = theme == mode, onClick = null)
                        Text(stringResource(label))
                    }
                }
            }
        }
        SectionHeader(R.string.storage)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.library_size), style = MaterialTheme.typography.labelLarge)
                Text(if (usage == null) stringResource(R.string.loading) else Formatter.formatFileSize(context, usage.libraryBytes))
                Text(stringResource(R.string.cache_size), style = MaterialTheme.typography.labelLarge)
                Text(if (usage == null) stringResource(R.string.loading) else Formatter.formatFileSize(context, usage.cacheBytes))
                OutlinedButton(onClick = { confirm = true }, enabled = !busy && usage != null,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.clear_cache)) }
            }
        }
        FileAccessCard()
        SectionHeader(R.string.about)
        Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.hub_about_companion))
        Text(stringResource(R.string.about_license), color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = openStudio, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.hub_open_catalog))
        }
        OutlinedButton(onClick = openLibrary, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.phase1_library))
        }
        OutlinedButton(onClick = openLegacyCatalog, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.phase1_catalog))
        }
    }
    if (confirm) ConfirmAction(stringResource(R.string.clear_cache), stringResource(R.string.clear_cache_hint),
        onDismiss = { confirm = false }, onConfirm = { confirm = false; onClear() })
}
