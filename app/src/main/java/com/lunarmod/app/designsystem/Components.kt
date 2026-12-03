package com.lunarmod.app.designsystem

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lunarmod.app.LoadState
import com.lunarmod.app.R
import com.lunarmod.app.data.AssetAction
import com.lunarmod.app.data.AssetJob
import com.lunarmod.app.data.InstallStatus
import com.lunarmod.app.data.LibraryEntry
import com.lunarmod.app.data.ResourceItem
import com.lunarmod.asset.OperationState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LunarTopBar(
    @StringRes title: Int,
    onBack: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    titleText: String? = null,
) {
    TopAppBar(
        title = { Text(titleText ?: stringResource(title), style = MaterialTheme.typography.titleLarge) },
        navigationIcon = {
            if (onBack != null) IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back))
            }
        },
        actions = {
            if (onSettings != null) IconButton(onClick = onSettings, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.nav_settings))
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
}

@Composable
fun Artwork(reference: String, description: String, modifier: Modifier = Modifier) {
    val model = if (reference.startsWith("art/") || reference.startsWith("phase2/")) "file:///android_asset/$reference" else reference
    Surface(
        modifier = modifier.clip(RoundedCornerShape(16.dp)),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        AsyncImage(model = model, contentDescription = description, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize())
    }
}

@Composable
fun ResourceCard(item: ResourceItem, category: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = modifier.testTag("resource-${item.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(20.dp),
    ) {
        Artwork(item.previewReference, stringResource(R.string.preview_caption, item.name),
            Modifier.fillMaxWidth().aspectRatio(1.62f))
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(category, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Text(item.name, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(if (item.installable) R.string.installable else R.string.preview_only),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun LunarSearch(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("catalog-search"),
        shape = RoundedCornerShape(16.dp),
        label = { Text(stringResource(R.string.search)) },
        trailingIcon = {
            if (value.isNotEmpty()) TextButton(onClick = { onChange("") }) {
                Text(stringResource(R.string.clear_search))
            }
        },
    )
}

@Composable
fun SectionHeader(@StringRes title: Int) {
    Text(stringResource(title), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
}

@Composable
fun StatePanel(@StringRes title: Int, @StringRes detail: Int? = null, retry: (() -> Unit)? = null) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
            if (detail != null) Text(stringResource(detail), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (retry != null) TextButton(onClick = retry) { Text(stringResource(R.string.catalog_retry)) }
        }
    }
}

@Composable
fun <T> LoadPanel(state: LoadState<T>, @StringRes failure: Int, retry: () -> Unit, ready: @Composable (T) -> Unit) {
    when (state) {
        LoadState.Loading -> Column(
            Modifier.fillMaxWidth().padding(28.dp).testTag("loading"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator()
            Text(stringResource(R.string.loading))
        }
        LoadState.Error -> StatePanel(failure, retry = retry)
        is LoadState.Ready -> ready(state.data)
    }
}

@Composable
fun ResourceStatus(entry: LibraryEntry?, active: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val (label, container, content) = when {
        active -> Triple(R.string.status_progress, colors.primaryContainer, colors.onPrimaryContainer)
        entry?.needsRecovery == true -> Triple(R.string.status_recovery, colors.errorContainer, colors.onErrorContainer)
        entry?.status == InstallStatus.INSTALLED -> Triple(R.string.status_installed, colors.tertiaryContainer, colors.onTertiaryContainer)
        entry?.status == InstallStatus.IMPORTED -> Triple(R.string.status_imported, colors.surfaceVariant, colors.onSurfaceVariant)
        else -> return
    }
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(9.dp)) {
        Text(stringResource(label), modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun PrimaryAction(@StringRes label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(15.dp)) {
        Text(stringResource(label))
    }
}

@Composable
fun ConfirmAction(title: String, body: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { Button(onClick = onConfirm) { Text(stringResource(R.string.confirm)) } },
    )
}

@Composable
fun EngineProgress(job: AssetJob) {
    val label = when (job.stage) {
        OperationState.VALIDATING -> R.string.progress_validate
        OperationState.STAGING -> R.string.progress_stage
        OperationState.BACKING_UP -> R.string.progress_backup
        OperationState.APPLYING -> R.string.progress_apply
        OperationState.VERIFYING, OperationState.COMPLETED -> R.string.progress_verify
        OperationState.ROLLING_BACK, OperationState.ROLLED_BACK -> R.string.progress_restore
        else -> if (job.action == AssetAction.CHECK) R.string.progress_check else R.string.progress_pending
    }
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Preview(showBackground = true)
@Composable
private fun EmptyLibraryPreview() {
    LunarModTheme { StatePanel(R.string.library_empty, R.string.library_hint) }
}
