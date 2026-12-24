package com.lunarmod.app.feature.installer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.lunarmod.app.BuildConfig
import com.lunarmod.app.feature.fileaccess.FIXTURE_PERMISSION_REQUEST
import com.lunarmod.app.feature.hub.ModHubController
import com.lunarmod.app.feature.hub.ModHubUiState
import com.lunarmod.visual.AovHeroDirectory
import rikka.shizuku.Shizuku

/**
 * Compact DN Turbo-style access backend readiness bar & inline setup panel
 * for SAF, Shizuku (UID 2000), Wireless ADB, and user-authorized Root (UID 0).
 */
@Composable
internal fun InstallerBackendCard(
    controller: ModHubController,
    state: ModHubUiState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val activeStatus = state.backendStates[state.activeBackend]
    var expanded by rememberSaveable { mutableStateOf(false) }
    var showShizukuDestEditor by rememberSaveable { mutableStateOf(false) }
    var showRootDestEditor by rememberSaveable { mutableStateOf(false) }

    val safFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) controller.selectSafInstallerDestination(uri)
    }

    DisposableEffect(Unit) {
        val onBinder = Shizuku.OnBinderReceivedListener { controller.refreshInstallerState() }
        val onDead = Shizuku.OnBinderDeadListener { controller.refreshInstallerState() }
        val onPerm = Shizuku.OnRequestPermissionResultListener { code, _ ->
            if (code == FIXTURE_PERMISSION_REQUEST) controller.refreshInstallerState()
        }
        Shizuku.addBinderReceivedListenerSticky(onBinder)
        Shizuku.addBinderDeadListener(onDead)
        Shizuku.addRequestPermissionResultListener(onPerm)
        onDispose {
            Shizuku.removeBinderReceivedListener(onBinder)
            Shizuku.removeBinderDeadListener(onDead)
            Shizuku.removeRequestPermissionResultListener(onPerm)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        controller.refreshInstallerState()
    }

    val isReady = activeStatus?.readiness == BackendReadiness.READY
    val pillBg = if (isReady) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer
    val pillFg = if (isReady) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Cài đặt 1 chạm · ${state.activeBackend.displayName}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Surface(color = pillBg, contentColor = pillFg, shape = RoundedCornerShape(8.dp)) {
                            Text(
                                when (activeStatus?.readiness) {
                                    BackendReadiness.READY -> "Sẵn sàng ✓"
                                    BackendReadiness.NEEDS_PERMISSION -> "Cần quyền"
                                    BackendReadiness.NEEDS_SETUP -> "Chưa thiết lập"
                                    BackendReadiness.UNAVAILABLE -> "Chưa khả dụng"
                                    null -> "Đang kiểm tra…"
                                },
                                Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Text(
                        activeStatus?.summary ?: "Đang kiểm tra phương thức truy cập tệp…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (activeStatus != null && activeStatus.errorCategory != AccessErrorCategory.NONE) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                "${activeStatus.controlLayer.label} · ${activeStatus.errorCategory.label}",
                                Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Thu gọn" else "Đổi / Cấp quyền")
                }
            }

            if (state.installStage != InstallStage.IDLE) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        state.installStage.label,
                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            if (expanded || !isReady) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AccessBackend.entries.forEach { option ->
                        val st = state.backendStates[option]
                        val badge = if (st?.readiness == BackendReadiness.READY) " ✓" else ""
                        FilterChip(
                            selected = state.activeBackend == option,
                            onClick = { controller.selectAccessBackend(option) },
                            enabled = !state.busy,
                            label = { Text("${option.displayName}$badge") },
                        )
                    }
                }

                activeStatus?.detail?.let { detail ->
                    Text(
                        detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                activeStatus?.probe?.let { probe ->
                    if (probe.reachable) {
                        val freeLabel = if (probe.usableSpaceBytes > 0L) {
                            " · trống ${Formatter.formatFileSize(context, probe.usableSpaceBytes)}"
                        } else ""
                        val verLabel = probe.detectedResourceVersions.takeIf { it.isNotEmpty() }
                            ?.joinToString(", ")?.let { " · Resources/$it" }.orEmpty()
                        Text(
                            "Đích thực tế: ${probe.destinationRelPath}$verLabel$freeLabel",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                when (state.activeBackend) {
                    AccessBackend.SAF -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { safFolderPicker.launch(null) },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                            ) {
                                Text(if (isReady) "Đổi thư mục đích SAF" else "Chọn thư mục đích SAF")
                            }
                            if (isReady) {
                                OutlinedButton(
                                    onClick = { controller.probeActiveBackendDestination() },
                                    enabled = !state.busy,
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) { Text("Kiểm tra") }
                            }
                        }
                    }

                    AccessBackend.SHIZUKU -> {
                        val shizukuUidReady = activeStatus?.executorUid == 2000
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (activeStatus?.readiness == BackendReadiness.NEEDS_PERMISSION) {
                                Button(
                                    onClick = {
                                        runCatching { Shizuku.requestPermission(FIXTURE_PERMISSION_REQUEST) }
                                            .onFailure { controller.showNotice("Không gửi được yêu cầu quyền Shizuku.") }
                                    },
                                    enabled = !state.busy,
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) { Text("Cấp quyền Shizuku") }
                            } else if (activeStatus?.shizukuInstalled == true && !shizukuUidReady) {
                                Button(
                                    onClick = {
                                        val launch = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                                        if (launch != null) {
                                            context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                        } else {
                                            controller.showNotice("Không mở được ứng dụng Shizuku.")
                                        }
                                    },
                                    enabled = !state.busy,
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) { Text("Mở Shizuku") }
                            }
                            if (shizukuUidReady && state.safSyncPathForShizuku != null) {
                                FilledTonalButton(
                                    onClick = controller::useSafFolderForShizuku,
                                    enabled = !state.busy,
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) { Text("Dùng thư mục SAF") }
                            }
                            if (shizukuUidReady) {
                                OutlinedButton(
                                    onClick = { controller.probeActiveBackendDestination() },
                                    enabled = !state.busy,
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) { Text("Kiểm tra truy cập") }
                                OutlinedButton(
                                    onClick = { showShizukuDestEditor = !showShizukuDestEditor },
                                    enabled = !state.busy,
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) { Text(if (showShizukuDestEditor) "Ẩn đích" else if (isReady) "Đổi thư mục đích" else "Chọn thư mục đích") }
                            }
                            OutlinedButton(
                                onClick = { controller.refreshInstallerState() },
                                enabled = !state.busy,
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) { Text("Làm mới") }
                        }

                        if (shizukuUidReady && (showShizukuDestEditor || !isReady)) {
                            OutlinedTextField(
                                value = state.shizukuDestinationDraft,
                                onValueChange = controller::setShizukuDestinationDraft,
                                label = { Text("Thư mục đích trên bộ nhớ chia sẻ (VD: LunarMod/Packs)") },
                                placeholder = { Text("LunarMod/Packages") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { controller.applyShizukuDestination() },
                                    enabled = !state.busy && state.shizukuDestinationDraft.isNotBlank(),
                                    modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                                ) { Text("Xác minh & Lưu đích") }
                                OutlinedButton(
                                    onClick = { controller.applyShizukuDestination("LunarMod/Packages") },
                                    enabled = !state.busy,
                                    modifier = Modifier.heightIn(min = 42.dp),
                                ) { Text("Gợi ý") }
                            }
                        }
                    }

                    AccessBackend.WIRELESS_ADB -> {
                        val shizukuReady = state.backendStates[AccessBackend.SHIZUKU]?.readiness == BackendReadiness.READY
                        if (shizukuReady) {
                            Button(
                                onClick = { controller.selectAccessBackend(AccessBackend.SHIZUKU) },
                                enabled = !state.busy,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                            ) { Text("Chuyển sang Shizuku UID 2000 (Sẵn sàng 1 chạm ✓)") }
                        }
                        val adbCmd = "adb shell am start -W -n com.lunarmod.app/.feature.installer.AdbPackageInstallerActivity --es operation INSTALL"
                        if (BuildConfig.DEBUG) {
                            Text(
                                adbCmd,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (activeStatus?.destinationLabel == null) {
                                Button(
                                    onClick = { safFolderPicker.launch(null) },
                                    enabled = !state.busy,
                                    modifier = Modifier.heightIn(min = 42.dp),
                                ) { Text("Chọn đích SAF") }
                            }
                            FilledTonalButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }.onFailure { controller.showNotice("Không mở được Tùy chọn nhà phát triển.") }
                                },
                                enabled = !state.busy,
                                modifier = Modifier.heightIn(min = 42.dp),
                            ) { Text("Gỡ lỗi không dây") }
                            if (BuildConfig.DEBUG) {
                                OutlinedButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("LunarMod ADB", adbCmd))
                                        controller.showNotice("Đã chép lệnh cài đặt qua Wireless ADB.")
                                    },
                                    enabled = !state.busy,
                                    modifier = Modifier.heightIn(min = 42.dp),
                                ) { Text("Chép lệnh ADB") }
                            }
                            OutlinedButton(
                                onClick = { controller.refreshInstallerState() },
                                enabled = !state.busy,
                                modifier = Modifier.heightIn(min = 42.dp),
                            ) { Text("Quét cổng Wi-Fi") }
                        }
                    }

                    AccessBackend.ROOT -> {
                        val rootUidReady = activeStatus?.executorUid == 0
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (activeStatus?.readiness == BackendReadiness.NEEDS_PERMISSION) {
                                Button(
                                    onClick = {
                                        runCatching { Shizuku.requestPermission(FIXTURE_PERMISSION_REQUEST) }
                                            .onFailure { controller.showNotice("Không gửi được yêu cầu quyền Shizuku.") }
                                    },
                                    enabled = !state.busy,
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) { Text("Cấp quyền dịch vụ Root") }
                            }
                            if (rootUidReady && state.safSyncPathForRoot != null) {
                                FilledTonalButton(
                                    onClick = { controller.useSafFolderForBackend(AccessBackend.ROOT) },
                                    enabled = !state.busy,
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) { Text("Dùng thư mục SAF") }
                            }
                            if (rootUidReady) {
                                OutlinedButton(
                                    onClick = { controller.probeActiveBackendDestination() },
                                    enabled = !state.busy,
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) { Text("Kiểm tra truy cập") }
                                OutlinedButton(
                                    onClick = { showRootDestEditor = !showRootDestEditor },
                                    enabled = !state.busy,
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) { Text(if (showRootDestEditor) "Ẩn đích" else if (isReady) "Đổi thư mục đích" else "Chọn thư mục đích") }
                            }
                            OutlinedButton(
                                onClick = { controller.refreshInstallerState() },
                                enabled = !state.busy,
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) { Text("Kiểm tra lại") }
                        }

                        if (rootUidReady && (showRootDestEditor || !isReady)) {
                            OutlinedTextField(
                                value = state.rootDestinationDraft,
                                onValueChange = controller::setRootDestinationDraft,
                                label = { Text("Thư mục đích cho Root (VD: LunarMod/Packages)") },
                                placeholder = { Text("LunarMod/Packages") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { controller.applyBackendDestination(AccessBackend.ROOT) },
                                    enabled = !state.busy && state.rootDestinationDraft.isNotBlank(),
                                    modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                                ) { Text("Xác minh & Lưu đích") }
                                OutlinedButton(
                                    onClick = { controller.applyBackendDestination(AccessBackend.ROOT, "LunarMod/Packages") },
                                    enabled = !state.busy,
                                    modifier = Modifier.heightIn(min = 42.dp),
                                ) { Text("Gợi ý") }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Full pre-install package compatibility & conflict resolution dialog showing all 7 checks
 * (STRUCTURE, VERSION, MANIFEST, INTEGRITY, DEPENDENCIES, CONFLICTS, RESTORE).
 */
@Composable
internal fun CompatibilityReportDialog(
    report: PackageCompatibilityReport,
    packId: String?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onInstall: (packId: String, allowConflictOverwrite: Boolean) -> Unit,
    onOpenMixTab: () -> Unit,
) {
    val context = LocalContext.current
    val heroes = report.detectedHeroIds.joinToString(", ") { AovHeroDirectory.displayName(it) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Kiểm tra tương thích gói",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    report.packTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    buildString {
                        append("Phiên bản gói ${report.detectedVersion}")
                        report.targetVersion?.let { append(" · Game $it") }
                        append(" · ${report.entryCount} tệp (${Formatter.formatFileSize(context, report.totalUncompressedBytes)})")
                        if (report.packageVerified) append("\nĐã xác minh cấu trúc và toàn vẹn gói.")
                        if (heroes.isNotBlank()) append("\nTướng: $heroes")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (report.protectedInnerEntryCount > 0) {
                    Text(
                        "Lưu ý: ${report.protectedInnerEntryCount} tệp mang tiêu đề 22 4A 67 được giữ nguyên trạng (không giải mã).",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                report.checks.forEach { item ->
                    val (badge, bg, fg) = when (item.severity) {
                        CompatibilitySeverity.OK -> Triple(
                            "Đạt ✓",
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        CompatibilitySeverity.WARNING -> Triple(
                            "Cảnh báo",
                            MaterialTheme.colorScheme.secondaryContainer,
                            MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        CompatibilitySeverity.BLOCKING -> Triple(
                            "Chặn ✕",
                            MaterialTheme.colorScheme.errorContainer,
                            MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    item.title,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(6.dp)) {
                                    Text(
                                        badge,
                                        Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            Text(
                                item.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            item.details.take(4).forEach { line ->
                                Text(
                                    "• $line",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (packId != null && report.canInstall) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (report.canSuggestMix) {
                        FilledTonalButton(
                            onClick = {
                                onDismiss()
                                onOpenMixTab()
                            },
                            enabled = !busy,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) { Text("Mở Gói Mix") }
                    }
                    Button(
                        onClick = { onInstall(packId, report.requiresConflictConfirmation) },
                        enabled = !busy,
                    ) {
                        Text(if (report.requiresConflictConfirmation) "Cài đè (sao lưu LIFO)" else "Cài đặt ngay")
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Đóng") }
        },
    )
}

/**
 * Installed packs manager (DN Turbo Modded Hero / Restore list) showing every active transaction,
 * its backend + UID, checksum verification, 1-tap restore, and LIFO restore-all.
 */
@Composable
internal fun InstalledPacksManagerCard(
    controller: ModHubController,
    state: ModHubUiState,
    modifier: Modifier = Modifier,
) {
    if (state.installedPacks.isEmpty()) return

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Gói đang cài đặt (${state.installedPacks.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Mọi gói đều có bản sao lưu tệp gốc để khôi phục 1 chạm.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.installedPacks.size >= 2) {
                    FilledTonalButton(
                        onClick = controller::restoreAllInstalledPacks,
                        enabled = !state.busy,
                    ) { Text("Khôi phục tất cả") }
                }
            }

            state.lastVerifyOutcome?.let { v ->
                Surface(
                    color = if (v.passed) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                    contentColor = if (v.passed) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (v.passed) {
                            "Kiểm tra SHA-256 đạt: \"${v.packTitle}\" (${v.verifiedCount} tệp khớp 100% qua ${v.backend.displayName}${v.executorUid?.let { " UID $it" }.orEmpty()})."
                        } else {
                            "Phát hiện sai lệch ở \"${v.packTitle}\": thiếu ${v.missingPaths.size} tệp, lệch hash ${v.mismatchedPaths.size} tệp."
                        },
                        Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            state.installedPacks.forEach { rec ->
                val heroes = rec.heroIds.joinToString(", ") { AovHeroDirectory.displayName(it) }
                val backedUp = rec.files.count { it.existedBefore }
                val added = rec.files.size - backedUp
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                rec.packTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Surface(
                                color = if (rec.state == TransactionState.ROLLBACK_FAILED) {
                                    MaterialTheme.colorScheme.errorContainer
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer
                                },
                                contentColor = if (rec.state == TransactionState.ROLLBACK_FAILED) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                },
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text(
                                    "${rec.backend.displayName}${rec.executorUid?.let { " · UID $it" }.orEmpty()}",
                                    Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                        if (heroes.isNotBlank()) {
                            Text(
                                "$heroes · ${rec.resourceVersion} · ${rec.files.size} tệp ($backedUp ghi đè có sao lưu, $added tạo mới)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text(
                                "${rec.resourceVersion} · ${rec.files.size} tệp ($backedUp ghi đè có sao lưu, $added tạo mới)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            "Đích: ${rec.destinationLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (rec.state == TransactionState.ROLLBACK_FAILED) {
                            Text(
                                "Cảnh báo: lần hoàn tác tự động trước chưa xong — bản sao lưu vẫn còn, hãy bấm Khôi phục bản gốc.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { controller.verifyInstalledPack(rec.transactionId) },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                            ) { Text("Kiểm SHA-256") }
                            Button(
                                onClick = { controller.restoreInstalledPack(rec.transactionId) },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                            ) { Text("Khôi phục gốc") }
                        }
                    }
                }
            }
        }
    }
}
