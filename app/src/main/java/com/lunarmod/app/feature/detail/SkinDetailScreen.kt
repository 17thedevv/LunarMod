package com.lunarmod.app.feature.detail

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lunarmod.app.R
import com.lunarmod.app.LoadState
import com.lunarmod.app.data.AssetJob
import com.lunarmod.app.data.InstallStatus
import com.lunarmod.app.data.LibraryEntry
import com.lunarmod.app.data.Skin
import com.lunarmod.app.data.Hero
import com.lunarmod.app.data.SkinSelectionEntity
import com.lunarmod.app.designsystem.Artwork
import com.lunarmod.app.designsystem.EngineProgress
import com.lunarmod.app.designsystem.PrimaryAction
import com.lunarmod.app.designsystem.SkinPortrait
import com.lunarmod.app.designsystem.ConfirmAction

@Composable
fun SkinDetailScreen(
    skin: Skin,
    hero: Hero,
    selections: LoadState<Map<String, SkinSelectionEntity>>,
    entry: LibraryEntry?,
    localImage: String?,
    libraryReady: Boolean,
    job: AssetJob?,
    onSelect: () -> Unit,
    onApply: () -> Unit,
    onRestore: () -> Unit,
    onRecover: () -> Unit,
    retrySelections: () -> Unit,
) {
    var showFullScreen by rememberSaveable { mutableStateOf(false) }
    var confirmRestore by rememberSaveable { mutableStateOf(false) }
    val ownJob = job?.takeIf { it.itemId == skin.id }
    val selection = (selections as? LoadState.Ready)?.data?.get(hero.id)
    val appliedAndVerified = libraryReady && entry?.status == InstallStatus.INSTALLED && !entry.needsRecovery
    val needsRecovery = entry?.needsRecovery == true
    val displayState = when {
        !libraryReady -> R.string.skin_application_checking
        needsRecovery -> R.string.skin_application_recovery
        appliedAndVerified -> R.string.skin_application_verified
        else -> R.string.skin_application_not_applied
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (appliedAndVerified && localImage != null) {
            Artwork(localImage, stringResource(R.string.skin_preview_fullscreen),
                Modifier.fillMaxWidth().aspectRatio(.9f))
        } else {
            SkinPortrait(skin.previewReference, skin.previewCell,
                stringResource(R.string.skin_artwork_description, hero.displayName, skin.displayName),
                Modifier.fillMaxWidth().aspectRatio(.9f))
        }
        OutlinedButton(onClick = { showFullScreen = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.skin_preview_fullscreen))
        }
        Text(hero.displayName, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(skin.displayName, style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.skin_tier, skin.tier), color = MaterialTheme.colorScheme.onSurfaceVariant)
        when (selections) {
            LoadState.Loading -> Text(stringResource(R.string.skin_state_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LoadState.Error -> Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(stringResource(R.string.skin_state_error), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = retrySelections, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.catalog_retry))
                }
            }
            is LoadState.Ready -> Unit
        }
        OutlinedButton(
            onClick = onSelect,
            enabled = selections is LoadState.Ready && selection?.skinId != skin.id,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(stringResource(if (selection?.skinId == skin.id) R.string.skin_selected_action else R.string.skin_select))
        }
        if (ownJob != null) EngineProgress(ownJob)
        if (needsRecovery) {
            PrimaryAction(R.string.recover, libraryReady && job == null, onRecover)
        } else if (skin.hasLocalPackage) {
            if (appliedAndVerified) {
                PrimaryAction(R.string.skin_restore_local, job == null) { confirmRestore = true }
            } else {
                PrimaryAction(R.string.skin_apply_local, libraryReady && job == null, onApply)
            }
        } else {
            Text(stringResource(R.string.skin_package_unavailable), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(stringResource(displayState), color = if (needsRecovery) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)

        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.skin_technical_metadata), style = MaterialTheme.typography.titleMedium)
                MetadataRow(stringResource(R.string.skin_package_state), stringResource(
                    if (skin.hasLocalPackage) R.string.skin_package_available else R.string.skin_package_unavailable))
                if (skin.hasLocalPackage) {
                    MetadataRow(stringResource(R.string.version), skin.version.orEmpty())
                    MetadataRow(stringResource(R.string.package_size),
                        Formatter.formatFileSize(LocalContext.current, skin.packageSize ?: 0))
                }
                MetadataRow(stringResource(R.string.license), skin.license)
                MetadataRow(stringResource(R.string.provenance), skin.provenance)
            }
        }
        Text(stringResource(R.string.skin_sandbox_notice), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall)
    }
    if (showFullScreen) {
        Dialog(onDismissRequest = { showFullScreen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Box(Modifier.fillMaxSize()) {
                    if (appliedAndVerified && localImage != null) {
                        Artwork(localImage, skin.displayName, Modifier.fillMaxSize())
                    } else SkinPortrait(skin.previewReference, skin.previewCell,
                        stringResource(R.string.skin_artwork_description, hero.displayName, skin.displayName), Modifier.fillMaxSize())
                    TextButton(onClick = { showFullScreen = false }, modifier = Modifier.padding(14.dp)) {
                        Text(stringResource(R.string.close))
                    }
                }
            }
        }
    }
    if (confirmRestore) ConfirmAction(
        stringResource(R.string.skin_restore_confirm_title), stringResource(R.string.skin_restore_confirm_body),
        onDismiss = { confirmRestore = false }, onConfirm = { confirmRestore = false; onRestore() },
    )
}

@Composable
private fun MetadataRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
