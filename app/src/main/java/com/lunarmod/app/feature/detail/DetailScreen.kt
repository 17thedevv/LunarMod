package com.lunarmod.app.feature.detail

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lunarmod.app.R
import com.lunarmod.app.data.AssetJob
import com.lunarmod.app.data.InstallStatus
import com.lunarmod.app.data.LibraryEntry
import com.lunarmod.app.data.ResourceItem
import com.lunarmod.app.designsystem.*

@Composable
fun DetailScreen(
    item: ResourceItem, category: String, entry: LibraryEntry?, job: AssetJob?,
    libraryReady: Boolean, localImage: String?, install: () -> Unit,
    restore: () -> Unit, recover: () -> Unit,
) {
    val ownJob = job?.takeIf { it.itemId == item.id }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val caption = when {
            localImage == null -> R.string.preview_caption
            entry?.status == InstallStatus.INSTALLED -> R.string.installed_caption
            else -> R.string.original_caption
        }
        Artwork(localImage ?: item.previewReference, stringResource(caption, item.name),
            Modifier.fillMaxWidth().aspectRatio(1.52f))
        Text(stringResource(if (localImage == null) R.string.preview_image else R.string.installed_preview),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(item.name, style = MaterialTheme.typography.headlineMedium)
        Text(item.description, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ResourceStatus(entry, ownJob != null)
        if (ownJob != null) EngineProgress(ownJob)
        if (ownJob == null && entry?.needsRecovery == true) {
            Text(stringResource(R.string.recovery_description), color = MaterialTheme.colorScheme.error)
        }
        if (ownJob == null && entry?.status == InstallStatus.IMPORTED && entry.errorCode == null) {
            Text(stringResource(R.string.restored_description), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (item.installable) {
            when {
                entry?.needsRecovery == true -> PrimaryAction(R.string.recover, libraryReady && job == null, recover)
                entry?.status == InstallStatus.INSTALLED -> PrimaryAction(R.string.restore, libraryReady && job == null, restore)
                else -> PrimaryAction(R.string.install, libraryReady && job == null, install)
            }
        } else StatePanel(R.string.preview_only, R.string.no_package)

        Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionHeader(if (item.installable) R.string.package_metadata else R.string.metadata)
                Metadata(R.string.category, category)
                if (item.installable) {
                    Metadata(R.string.version, item.packageVersion.orEmpty())
                    Metadata(R.string.package_size, Formatter.formatFileSize(LocalContext.current, item.packageSize ?: 0))
                    Metadata(R.string.compatibility, stringResource(R.string.compatibility_value))
                }
                Metadata(R.string.license, item.license)
                Metadata(R.string.provenance, item.provenance)
            }
        }
    }
}

@Composable
private fun Metadata(label: Int, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}
