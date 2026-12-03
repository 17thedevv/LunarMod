package com.lunarmod.app.feature.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lunarmod.app.LoadState
import com.lunarmod.app.R
import com.lunarmod.app.data.AssetJob
import com.lunarmod.app.data.InstallStatus
import com.lunarmod.app.data.LibraryEntry
import com.lunarmod.app.data.ResourceItem
import com.lunarmod.app.designsystem.*

@Composable
fun LibraryScreen(
    state: LoadState<List<LibraryEntry>>, catalog: List<ResourceItem>, job: AssetJob?,
    open: (String) -> Unit, restore: (String) -> Unit, recover: (String) -> Unit,
    remove: (String) -> Unit, browse: () -> Unit, retry: () -> Unit,
) {
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    var restoring by rememberSaveable { mutableStateOf<String?>(null) }
    val catalogById = catalog.associateBy { it.id }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Text(stringResource(R.string.library_scope), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (job != null && job.itemId == null) EngineProgress(job)
        }
        when (state) {
            is LoadState.Ready -> if (state.data.isEmpty()) {
                item {
                    StatePanel(R.string.library_empty, R.string.library_hint)
                    Spacer(Modifier.height(12.dp))
                    PrimaryAction(R.string.browse, onClick = browse)
                }
            } else items(state.data, key = { it.resourceId }) { entry ->
                val id = entry.resourceId
                val resource = catalogById[id]
                val ownJob = job?.takeIf { it.itemId == id }
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        if (resource != null) {
                            TextButton(onClick = { open(id) }) { Text(resource.name, style = MaterialTheme.typography.titleLarge) }
                        } else Text(stringResource(R.string.library_unknown, id), style = MaterialTheme.typography.titleLarge)
                        ResourceStatus(entry, ownJob != null)
                        if (ownJob != null) EngineProgress(ownJob)
                        when {
                            ownJob != null -> Unit
                            entry.needsRecovery -> {
                                Text(stringResource(R.string.recovery_description))
                                if (entry.errorCode != null) Text(stringResource(R.string.recovery_error),
                                    color = MaterialTheme.colorScheme.error)
                                PrimaryAction(R.string.recover, job == null) { recover(id) }
                            }
                            entry.status == InstallStatus.INSTALLED -> {
                                PrimaryAction(R.string.restore, job == null) { restoring = id }
                            }
                            else -> OutlinedButton(onClick = { removing = id }, enabled = job == null,
                                modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.remove)) }
                        }
                    }
                }
            }
            else -> item { LoadPanel(state, R.string.library_error, retry) {} }
        }
    }
    removing?.let { id ->
        val label = catalogById[id]?.name ?: id
        ConfirmAction(stringResource(R.string.remove), stringResource(R.string.confirm_remove, label),
            onDismiss = { removing = null }, onConfirm = { removing = null; remove(id) })
    }
    restoring?.let { id ->
        val label = catalogById[id]?.name ?: id
        ConfirmAction(stringResource(R.string.restore), stringResource(R.string.confirm_restore, label),
            onDismiss = { restoring = null }, onConfirm = { restoring = null; restore(id) })
    }
}
