package com.lunarmod.app.feature.hub

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import androidx.core.net.toUri
import com.lunarmod.app.R
import com.lunarmod.app.data.RemoteCatalogPack
import com.lunarmod.app.data.VaultPackEntry
import com.lunarmod.app.designsystem.ConfirmAction
import com.lunarmod.app.feature.installer.BackendReadiness
import com.lunarmod.app.feature.installer.CompatibilityReportDialog
import com.lunarmod.app.feature.installer.InstalledPacksManagerCard
import com.lunarmod.app.feature.installer.InstallerBackendCard
import com.lunarmod.resourcekit.ModArchiveFormat
import com.lunarmod.visual.AovHeroDirectory
import com.lunarmod.visual.HeroDirectoryEntry
import com.lunarmod.visual.OfficialPreviewRepository
import com.lunarmod.visual.OfficialSkinPreview
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.channels.SeekableByteChannel
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun StudioBundleImport(controller: ModHubController, enabled: Boolean) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) controller.importStudioBundle(context, tree)
    }
    OutlinedButton(onClick = { picker.launch(null) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text("Nhập thư mục Studio có catalog.json")
    }
}

@Composable
fun HubCatalogTab(
    controller: ModHubController,
    openMixTab: () -> Unit,
    openFileTab: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by controller.state.collectAsStateWithLifecycle()
    val installedGame = remember(context) { detectInstalledAovGame(context) }

    LaunchedEffect(installedGame?.shortVersion) {
        controller.updateDetectedGameVersion(installedGame?.shortVersion)
    }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var onlyWithPacks by rememberSaveable { mutableStateOf(false) }
    var showFeedConnector by rememberSaveable { mutableStateOf(false) }
    var expandedHeroId by rememberSaveable { mutableStateOf<Int?>(null) }
    var pendingExportPackId by rememberSaveable { mutableStateOf<String?>(null) }

    val exportZipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val packId = pendingExportPackId
        pendingExportPackId = null
        if (uri == null || packId == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val data = controller.readVaultPackBytes(packId)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(data) }
                        ?: throw IOException("Không ghi được tệp ZIP xuất ra")
                }
            }.onSuccess {
                controller.showNotice("Đã xuất gói mod .zip thành công.")
            }.onFailure { err ->
                controller.showNotice("Lỗi xuất tệp: ${err.message}")
            }
        }
    }

    LaunchedEffect(expandedHeroId, state.previewOnlineEnabled) {
        val hid = expandedHeroId
        if (hid != null && state.previewOnlineEnabled) {
            controller.ensureHeroSkinsLoaded(hid)
        }
    }

    val vaultShaSet = remember(state.vaultPacks) {
        state.vaultPacks.map { it.sha256.lowercase() }.toSet()
    }
    val vaultByHero = remember(state.vaultPacks) {
        val map = LinkedHashMap<Int, MutableList<VaultPackEntry>>()
        for (pack in state.vaultPacks) {
            for (hid in pack.heroIds) {
                map.getOrPut(hid) { ArrayList() }.add(pack)
            }
        }
        map
    }
    val remotePacks = state.remoteFeed?.packs.orEmpty()
    val remoteByHero = remember(remotePacks) {
        remotePacks.groupBy { it.heroId }
    }
    val heroesWithAnyPack = remember(vaultByHero, remoteByHero) {
        vaultByHero.keys + remoteByHero.keys
    }

    val allHeroes = remember {
        AovHeroDirectory.entries.values.sortedBy { it.displayName }
    }
    val filteredHeroes = remember(allHeroes, searchQuery, onlyWithPacks, heroesWithAnyPack, state.officialSkinsByHero, vaultByHero, remoteByHero) {
        val q = OfficialPreviewRepository.normalizeSearch(searchQuery)
        allHeroes.filter { hero ->
            if (onlyWithPacks && hero.heroId !in heroesWithAnyPack) return@filter false
            if (q.isEmpty()) return@filter true
            val nameMatch = OfficialPreviewRepository.normalizeSearch(hero.displayName).contains(q)
            val idMatch = hero.heroId.toString().contains(q)
            val skinMatch = state.officialSkinsByHero[hero.heroId].orEmpty().any {
                OfficialPreviewRepository.normalizeSearch(it.displayName).contains(q)
            }
            val packMatch = vaultByHero[hero.heroId].orEmpty().any {
                OfficialPreviewRepository.normalizeSearch(it.title).contains(q)
            } || remoteByHero[hero.heroId].orEmpty().any {
                OfficialPreviewRepository.normalizeSearch(it.title).contains(q)
            }
            nameMatch || idMatch || skinMatch || packMatch
        }.sortedWith(
            compareByDescending<HeroDirectoryEntry> { it.heroId in heroesWithAnyPack }
                .thenBy { it.displayName },
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (state.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }

        state.errorMessage?.let { msg ->
            item { StatusBanner(msg, isError = true) }
        }
        state.statusMessage?.let { msg ->
            item { StatusBanner(msg, isError = false) }
        }

        item { InstallerBackendCard(controller, state) }

        item { StudioBundleImport(controller, !state.busy) }

        // DN Turbo-style top status & quick Remote Catalog connector card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                state.remoteFeed?.catalogName ?: "Kho Skin Liên Quân",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "${allHeroes.size} tướng · ${state.vaultPacks.size} gói trên máy · ${remotePacks.size} gói trực tuyến",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(
                            onClick = { showFeedConnector = !showFeedConnector },
                            modifier = Modifier.heightIn(min = 42.dp),
                        ) {
                            Text(if (showFeedConnector) "Ẩn link" else "Kho JSON")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = openMixTab,
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                        ) { Text("Gói Mix (${state.vaultPacks.size})") }
                        OutlinedButton(
                            onClick = openFileTab,
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                        ) { Text("Mod từ tệp") }
                    }

                    if (showFeedConnector) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            stringResource(R.string.hub_feed_connect),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        OutlinedTextField(
                            value = state.remoteFeedUrl,
                            onValueChange = controller::setRemoteFeedUrl,
                            label = { Text(stringResource(R.string.hub_feed_url_label)) },
                            placeholder = { Text("https://example.com/lunarmod-catalog.json") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { controller.syncRemoteFeed() },
                                enabled = !state.busy && state.remoteFeedUrl.isNotBlank(),
                                modifier = Modifier.weight(1f).heightIn(min = 46.dp),
                            ) { Text(stringResource(R.string.hub_feed_sync)) }
                            if (state.remoteFeed != null || state.remoteFeedUrl.isNotBlank()) {
                                OutlinedButton(
                                    onClick = controller::clearRemoteFeed,
                                    enabled = !state.busy,
                                    modifier = Modifier.heightIn(min = 46.dp),
                                ) { Text("Ngắt") }
                            }
                        }
                        Text(
                            "Mẹo: Dùng LunarMod Studio để tự tạo gói .zip và bấm \"Chép JSON cho kho LunarMod\", sau đó lưu lên host HTTPS của bạn để cả người dùng tải trực tiếp với kiểm tra SHA-256.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Featured horizontal strip for connected Remote Catalog packs
        if (remotePacks.isNotEmpty()) {
            item {
                Text(
                    "Gói trực tuyến sẵn sàng (${remotePacks.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(remotePacks, key = { it.id }) { pack ->
                        val inVault = pack.sha256.lowercase() in vaultShaSet
                        val heroSlug = AovHeroDirectory.entries[pack.heroId]?.siteSlug
                        val portraitModel = pack.previewUrl
                            ?: heroSlug?.let { state.officialHeroIndex[it]?.portraitUrl }
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.width(210.dp),
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    HeroPortraitThumb(
                                        imageModel = if (state.previewOnlineEnabled) portraitModel else null,
                                        heroName = AovHeroDirectory.displayName(pack.heroId),
                                        size = 46.dp,
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            pack.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            "${AovHeroDirectory.displayName(pack.heroId)} · ${pack.resourceVersion}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (pack.sizeBytes > 0L) {
                                    Text(
                                        "${Formatter.formatFileSize(context, pack.sizeBytes)} · SHA-256 ✓",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (inVault) {
                                    val vaultMatch = state.vaultPacks.firstOrNull { it.sha256.equals(pack.sha256, ignoreCase = true) }
                                    val installedMatch = state.installedPacks.firstOrNull { it.packSha256.equals(pack.sha256, ignoreCase = true) }
                                    if (installedMatch != null) {
                                        FilledTonalButton(
                                            onClick = { controller.restoreInstalledPack(installedMatch.transactionId) },
                                            enabled = !state.busy,
                                            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                                        ) { Text("Đã cài ✓ · Khôi phục") }
                                    } else if (vaultMatch != null) {
                                        Button(
                                            onClick = { controller.installVaultPack(vaultMatch.id) },
                                            enabled = !state.busy,
                                            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                                        ) { Text("Cài đặt") }
                                    } else {
                                        OutlinedButton(
                                            onClick = openMixTab,
                                            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                                        ) { Text(stringResource(R.string.hub_in_vault)) }
                                    }
                                } else {
                                    val backendReady = state.backendStates[state.activeBackend]?.readiness == BackendReadiness.READY
                                    Button(
                                        onClick = {
                                            if (backendReady) controller.downloadAndInstallRemotePack(pack)
                                            else controller.downloadRemotePack(pack)
                                        },
                                        enabled = !state.busy,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                                    ) { Text(if (backendReady) "Tải & Cài" else stringResource(R.string.hub_download_pack)) }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Search & filters
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text(stringResource(R.string.hub_search_hint)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        TextButton(onClick = { searchQuery = "" }) { Text("Xóa") }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = !onlyWithPacks,
                    onClick = { onlyWithPacks = false },
                    label = { Text("${stringResource(R.string.hub_filter_all)} (${allHeroes.size})") },
                )
                FilterChip(
                    selected = onlyWithPacks,
                    onClick = { onlyWithPacks = true },
                    label = { Text("${stringResource(R.string.hub_filter_available)} (${heroesWithAnyPack.size})") },
                )
                FilterChip(
                    selected = state.previewOnlineEnabled,
                    onClick = { controller.setPreviewOnlineEnabled(!state.previewOnlineEnabled) },
                    label = { Text(if (state.previewOnlineEnabled) "Ảnh web ✓" else "Ảnh web: Tắt") },
                )
            }
        }

        if (filteredHeroes.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Không tìm thấy tướng phù hợp", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (onlyWithPacks) "Chưa có gói mod nào trong Kho máy hoặc Kho JSON. Nhập tệp .zip ở mục Gói Mix hoặc kết nối link JSON."
                            else "Thử nhập tên tướng khác không cần dấu (VD: nakroth, tulen, ngo khong).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        items(filteredHeroes, key = { it.heroId }) { hero ->
            val heroVaultPacks = vaultByHero[hero.heroId].orEmpty()
            val heroRemotePacks = remoteByHero[hero.heroId].orEmpty()
            val totalAvailable = heroVaultPacks.size + heroRemotePacks.count { it.sha256.lowercase() !in vaultShaSet }
            val isExpanded = expandedHeroId == hero.heroId
            val portraitUrl = if (state.previewOnlineEnabled) state.officialHeroIndex[hero.siteSlug]?.portraitUrl else null

            Card(
                onClick = { expandedHeroId = if (isExpanded) null else hero.heroId },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HeroPortraitThumb(portraitUrl, hero.displayName, size = 56.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                hero.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                buildString {
                                    append("Mã tướng ${hero.heroId}")
                                    if (heroVaultPacks.isNotEmpty()) append(" · ${heroVaultPacks.size} trong Kho")
                                    if (heroRemotePacks.isNotEmpty()) append(" · ${heroRemotePacks.size} trực tuyến")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (totalAvailable > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (totalAvailable > 0) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text(
                                    "$totalAvailable gói",
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        } else {
                            Text(
                                if (isExpanded) "Thu gọn" else "Xem skin",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    if (isExpanded) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        // Matching local vault packs for this hero
                        if (heroVaultPacks.isNotEmpty()) {
                            Text(
                                "Gói có sẵn trên máy (${heroVaultPacks.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            heroVaultPacks.forEach { vp ->
                                val installedTx = state.installedPacks.firstOrNull { it.packSha256.equals(vp.sha256, ignoreCase = true) }
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(vp.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(
                                                    "${vp.resourceVersion} · ${Formatter.formatFileSize(context, vp.sizeBytes)} · ${vp.entryCount} tệp" +
                                                        if (installedTx != null) " · Đã cài (${installedTx.backend.displayName})" else "",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (installedTx != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (vp.restoreForSha256 == null) {
                                                if (installedTx != null) {
                                                    FilledTonalButton(
                                                        onClick = { controller.restoreInstalledPack(installedTx.transactionId) },
                                                        enabled = !state.busy,
                                                        modifier = Modifier.weight(1f).heightIn(min = 38.dp),
                                                    ) { Text("Khôi phục gốc") }
                                                } else {
                                                    Button(
                                                        onClick = { controller.installVaultPack(vp.id) },
                                                        enabled = !state.busy,
                                                        modifier = Modifier.weight(1f).heightIn(min = 38.dp),
                                                    ) { Text("Cài đặt") }
                                                    OutlinedButton(
                                                        onClick = { controller.checkPackCompatibility(vp.id) },
                                                        enabled = !state.busy,
                                                        modifier = Modifier.heightIn(min = 38.dp),
                                                    ) { Text("Kiểm tra") }
                                                }
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        pendingExportPackId = vp.id
                                                        exportZipLauncher.launch(controller.suggestedExportFileName(vp.id))
                                                    }
                                                },
                                                enabled = !state.busy,
                                                modifier = Modifier.heightIn(min = 38.dp),
                                            ) { Text(stringResource(R.string.hub_export_zip)) }
                                        }
                                    }
                                }
                            }
                        }

                        // Matching remote catalog packs for this hero
                        if (heroRemotePacks.isNotEmpty()) {
                            Text(
                                "Gói từ Kho trực tuyến (${heroRemotePacks.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                            heroRemotePacks.forEach { rp ->
                                val alreadyDownloaded = rp.sha256.lowercase() in vaultShaSet
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        Modifier.padding(10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(rp.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                buildString {
                                                    append(rp.resourceVersion)
                                                    if (rp.targetSkinId > 0) append(" · Skin ${rp.targetSkinId}")
                                                    if (rp.sizeBytes > 0L) append(" · ${Formatter.formatFileSize(context, rp.sizeBytes)}")
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        if (alreadyDownloaded) {
                                            Text(
                                                stringResource(R.string.hub_in_vault),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        } else {
                                            Button(
                                                onClick = { controller.downloadRemotePack(rp) },
                                                enabled = !state.busy,
                                                modifier = Modifier.heightIn(min = 38.dp),
                                            ) { Text(stringResource(R.string.hub_download_pack)) }
                                        }
                                    }
                                }
                            }
                        }

                        // Official skin splash art grid
                        val skins = state.officialSkinsByHero[hero.heroId].orEmpty()
                        val loading = hero.heroId in state.loadingHeroSkins
                        if (loading) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text(
                                    "Đang tải ảnh trang phục chính thức của ${hero.displayName}…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else if (skins.isNotEmpty()) {
                            Text(
                                "Trang phục chính thức (${skins.size})",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            val targetSkinIdsWithPack = remember(heroVaultPacks, heroRemotePacks) {
                                (heroVaultPacks.flatMap { it.skinMappings }.map { it.targetSkinId } +
                                    heroRemotePacks.map { it.targetSkinId }).filter { it > 0 }.toSet()
                            }
                            skins.chunked(2).forEach { pair ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    pair.forEach { skin ->
                                        OfficialSkinSplashCard(
                                            skin = skin,
                                            hasPack = skin.detectedSkinId != null && skin.detectedSkinId in targetSkinIdsWithPack,
                                            previewOnline = state.previewOnlineEnabled,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        } else if (!state.previewOnlineEnabled) {
                            Text(
                                "Bật \"Ảnh web ✓\" để xem toàn bộ ảnh trang phục của ${hero.displayName}.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        item {
            Text(
                stringResource(R.string.hub_scope_footer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    state.pendingCompatibilityReport?.let { report ->
        CompatibilityReportDialog(
            report = report,
            packId = state.pendingInstallPackId,
            busy = state.busy,
            onDismiss = controller::dismissCompatibilityReport,
            onInstall = { id, allowConflict -> controller.installVaultPack(id, allowConflict) },
            onOpenMixTab = openMixTab,
        )
    }
}

@Composable
fun HubMixTab(controller: ModHubController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by controller.state.collectAsStateWithLifecycle()
    val installedGame = remember(context) { detectInstalledAovGame(context) }

    LaunchedEffect(installedGame?.shortVersion) {
        controller.updateDetectedGameVersion(installedGame?.shortVersion)
    }
    val mixablePacks = state.vaultPacks.filter { it.restoreForSha256 == null }
    LaunchedEffect(Unit) {
        controller.syncSafTrialState(context)
        controller.refreshInstallerState()
    }

    var showAdvancedDict by rememberSaveable { mutableStateOf(false) }
    var pendingDeletePack by remember { mutableStateOf<VaultPackEntry?>(null) }
    var pendingExportPackId by rememberSaveable { mutableStateOf<String?>(null) }

    val importZipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        controller.importZipToVault(
            displayName = displayNameFor(context, uri),
            openStream = {
                context.contentResolver.openInputStream(uri) ?: throw IOException("Không mở được tệp ZIP")
            },
            sourceLabel = "Nhập từ máy",
        )
    }

    val dictPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val bytes = readUriBounded(context, uri, maxBytes = 2 * 1024 * 1024)
                controller.importOptionalDictionary(displayNameFor(context, uri), bytes)
            }.onFailure { err ->
                controller.showNotice("Không đọc được từ điển: ${err.message}")
            }
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val packId = pendingExportPackId
        pendingExportPackId = null
        if (uri == null || packId == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val data = controller.readVaultPackBytes(packId)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(data) }
                        ?: throw IOException("Không ghi được tệp ZIP xuất ra")
                }
            }.onSuccess {
                controller.showNotice("Đã xuất gói mod .zip thành công.")
            }.onFailure { err ->
                controller.showNotice("Lỗi xuất tệp: ${err.message}")
            }
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (state.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }

        state.errorMessage?.let { msg -> item { StatusBanner(msg, isError = true) } }
        state.statusMessage?.let { msg -> item { StatusBanner(msg, isError = false) } }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        stringResource(R.string.hub_mix_heading),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Chọn nhiều gói mod khác tướng trong Kho trên máy để trộn thành 1 tệp Custom Pack .zip duy nhất (tự kiểm tra xung đột & giữ nguyên SHA-256).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = { importZipPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.hub_import_zip)) }
                    StudioBundleImport(controller, !state.busy)
                }
            }
        }

        if (mixablePacks.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.hub_vault_empty_title), style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(R.string.hub_vault_empty_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            item {
                Text(
                    "Kho gói trên máy (${mixablePacks.size}) · đã chọn trộn: ${state.selectedMixIds.size}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            items(mixablePacks, key = { it.id }) { pack ->
                val checked = pack.id in state.selectedMixIds
                val primaryHeroId = pack.heroIds.firstOrNull()
                val primarySlug = primaryHeroId?.let { AovHeroDirectory.entries[it]?.siteSlug }
                val portraitModel = if (state.previewOnlineEnabled) primarySlug?.let { state.officialHeroIndex[it]?.portraitUrl } else null
                val heroNames = pack.heroIds.map { AovHeroDirectory.displayName(it) }.joinToString(", ")

                Card(
                    onClick = { controller.toggleMixSelection(pack.id) },
                    colors = CardDefaults.cardColors(
                        containerColor = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        else MaterialTheme.colorScheme.surfaceContainer,
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { controller.toggleMixSelection(pack.id) },
                            )
                            HeroPortraitThumb(
                                imageModel = portraitModel,
                                heroName = primaryHeroId?.let { AovHeroDirectory.displayName(it) } ?: pack.title,
                                size = 48.dp,
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        pack.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (pack.isMixedPack) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.tertiaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                            shape = RoundedCornerShape(6.dp),
                                        ) {
                                            Text(
                                                "MIX",
                                                Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                                Text(
                                    buildString {
                                        if (heroNames.isNotBlank()) append("$heroNames · ")
                                        append(pack.resourceVersion)
                                        append(" · ${Formatter.formatFileSize(context, pack.sizeBytes)}")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${pack.entryCount} tệp · ${pack.sourceLabel} · SHA ${pack.sha256.take(10)}…",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        if (pack.skinMappings.isNotEmpty()) {
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                pack.skinMappings.take(6).forEach { m ->
                                    AssistChip(
                                        onClick = {},
                                        label = {
                                            Text(
                                                "${AovHeroDirectory.displayName(m.heroId)}: ${m.sourceSkinId} → ${m.targetSkinId}",
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        },
                                    )
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { controller.installVaultPack(pack.id) },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                            ) { Text("Cài đặt") }
                            OutlinedButton(
                                onClick = { controller.checkPackCompatibility(pack.id) },
                                enabled = !state.busy,
                                modifier = Modifier.heightIn(min = 42.dp),
                            ) { Text("Kiểm tra") }
                            FilledTonalButton(
                                onClick = {
                                    scope.launch {
                                        pendingExportPackId = pack.id
                                        exportZipLauncher.launch(controller.suggestedExportFileName(pack.id))
                                    }
                                },
                                enabled = !state.busy,
                                modifier = Modifier.heightIn(min = 42.dp),
                            ) { Text(stringResource(R.string.hub_export_zip)) }
                            OutlinedButton(
                                onClick = { pendingDeletePack = pack },
                                enabled = !state.busy,
                                modifier = Modifier.heightIn(min = 42.dp),
                            ) { Text(stringResource(R.string.hub_delete_pack)) }
                        }
                    }
                }
            }

            // Custom Pack Mixer Action Card
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Cấu hình trộn (${state.selectedMixIds.size} gói đã chọn)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        OutlinedTextField(
                            value = state.mixTitle,
                            onValueChange = controller::setMixTitle,
                            label = { Text(stringResource(R.string.hub_mix_title_label)) },
                            placeholder = { Text("VD: Mix Nakroth + Tulen 1.64.1") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.hub_mix_include_manifest),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = state.mixIncludeManifest,
                                onCheckedChange = controller::setMixIncludeManifest,
                            )
                        }

                        TextButton(
                            onClick = { showAdvancedDict = !showAdvancedDict },
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            Text(
                                if (showAdvancedDict) "Ẩn tùy chọn gộp heroSkin.bytes ▲"
                                else "Nâng cao: Từ điển Zstd (khi trộn nhiều gói có heroSkin.bytes) ▼",
                            )
                        }
                        if (showAdvancedDict) {
                            Text(
                                state.optionalDictName?.let {
                                    "Đang dùng: $it (${Formatter.formatFileSize(context, state.optionalDictSizeBytes.toLong())})"
                                } ?: "Chỉ cần nếu các gói bạn trộn đều chứa heroSkin.bytes nén Zstd cần gộp chung bảng skin.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { dictPicker.launch(arrayOf("*/*")) },
                                    enabled = !state.busy,
                                    modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                                ) { Text("Chọn từ điển Zstd") }
                                if (state.optionalDictName != null) {
                                    OutlinedButton(
                                        onClick = controller::clearOptionalDictionary,
                                        enabled = !state.busy,
                                        modifier = Modifier.heightIn(min = 42.dp),
                                    ) { Text("Gỡ") }
                                }
                            }
                        }

                        Button(
                            onClick = controller::mixSelectedPacks,
                            enabled = !state.busy && state.selectedMixIds.size >= 2,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                        ) { Text(stringResource(R.string.hub_mix_action)) }

                        state.lastMixedPack?.let { mixed ->
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        "Gói Mix vừa tạo: ${mixed.entry.title}",
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        "Đã gộp ${mixed.mergedPackCount} gói · ${mixed.entry.entryCount} tệp · ${Formatter.formatFileSize(context, mixed.entry.sizeBytes)}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    Text(
                                        "SHA-256: ${mixed.entry.sha256.take(24)}…",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                    mixed.warnings.forEach { w ->
                                        Text("Lưu ý: $w", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { controller.installVaultPack(mixed.entry.id) },
                                            enabled = !state.busy,
                                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                                        ) { Text("Cài Gói Mix ngay") }
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    pendingExportPackId = mixed.entry.id
                                                    exportZipLauncher.launch(controller.suggestedExportFileName(mixed.entry.id))
                                                }
                                            },
                                            enabled = !state.busy,
                                            modifier = Modifier.heightIn(min = 44.dp),
                                        ) { Text("Xuất .zip") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDeletePack?.let { target ->
        ConfirmAction(
            title = "Xóa gói khỏi Kho?",
            body = "Xóa \"${target.title}\" khỏi Kho lưu trữ của LunarMod? Tệp gốc bạn từng xuất ra ngoài sẽ không bị ảnh hưởng.",
            onDismiss = { pendingDeletePack = null },
            onConfirm = {
                val id = target.id
                pendingDeletePack = null
                controller.deleteVaultPack(id)
            },
        )
    }

    state.pendingCompatibilityReport?.let { report ->
        CompatibilityReportDialog(
            report = report,
            packId = state.pendingInstallPackId,
            busy = state.busy,
            onDismiss = controller::dismissCompatibilityReport,
            onInstall = { id, allowConflict -> controller.installVaultPack(id, allowConflict) },
            onOpenMixTab = {},
        )
    }
}

@Composable
fun HubFileTab(
    controller: ModHubController,
    openMixTab: () -> Unit,
    openRestoreTab: () -> Unit = {},
) {
    val context = LocalContext.current
    val state by controller.state.collectAsStateWithLifecycle()
    val installedGame = remember(context) { detectInstalledAovGame(context) }
    var pathFilter by rememberSaveable { mutableStateOf("") }
    var showProjectionSettings by rememberSaveable { mutableStateOf(false) }
    var lastPickedUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var lastPickedDisplayName by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingTrialId by rememberSaveable { mutableStateOf<String?>(null) }
    var chooseTrialPack by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        controller.syncSafTrialState(context)
        controller.refreshInstallerState()
    }
    LaunchedEffect(installedGame?.shortVersion) {
        controller.updateDetectedGameVersion(installedGame?.shortVersion)
    }
    val trialLabel = state.activeSafTrialLabel
    val trialPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val id = pendingTrialId
        pendingTrialId = null
        if (tree != null && id != null) controller.installSafTrial(context, tree, id)
    }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = displayNameFor(context, uri)
        lastPickedUriString = uri.toString()
        lastPickedDisplayName = name
        controller.inspectExternalZip(
            displayName = name,
            openChannel = { openSeekableChannel(context, uri) },
            openStream = {
                context.contentResolver.openInputStream(uri) ?: throw IOException("Không mở được tệp ZIP")
            },
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (state.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }

        state.errorMessage?.let { msg -> item { StatusBanner(msg, isError = true) } }
        state.statusMessage?.let { msg -> item { StatusBanner(msg, isError = false) } }

        item { InstallerBackendCard(controller, state) }

        item {
            Text(
                stringResource(R.string.hub_file_heading),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Chọn bất kỳ tệp gói mod .zip nào trên máy để kiểm tra tướng, danh mục tài nguyên, trạng thái mã hóa và lưu vào Kho gói (nếu an toàn).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = { zipPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    ) { Text(stringResource(R.string.hub_file_pick_zip)) }
                    StudioBundleImport(controller, !state.busy)

                    TextButton(
                        onClick = { showProjectionSettings = !showProjectionSettings },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text(
                            if (showProjectionSettings) "Ẩn cấu hình phiên bản đích ▲"
                            else "Tùy chỉnh phiên bản đích (${state.resourceVersion} / ${state.extraDirectory}) ▼",
                        )
                    }
                    if (showProjectionSettings) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = state.resourceVersion,
                                onValueChange = controller::setResourceVersion,
                                label = { Text(stringResource(R.string.studio_version_label)) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = state.extraDirectory,
                                onValueChange = controller::setExtraDirectory,
                                label = { Text(stringResource(R.string.studio_extra_label)) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Cài gói thử qua SAF", style = MaterialTheme.typography.titleMedium)
                    if (trialLabel != null) {
                        Text("Đang dùng $trialLabel")
                        TextButton(onClick = openRestoreTab, enabled = !state.busy) { Text("Mở Khôi phục") }
                    } else {
                        val packs = state.vaultPacks.filter { it.restoreForSha256 == null }
                        Text("LunarMod tạo thư mục thử riêng trong thư mục anh chọn.", style = MaterialTheme.typography.bodySmall)
                        Box {
                            OutlinedButton(onClick = { chooseTrialPack = true }, enabled = !state.busy && packs.isNotEmpty()) {
                                Text("Chọn gói trong Kho")
                            }
                            DropdownMenu(expanded = chooseTrialPack, onDismissRequest = { chooseTrialPack = false }) {
                                packs.forEach { pack ->
                                    DropdownMenuItem(text = { Text(pack.title) }, onClick = {
                                        chooseTrialPack = false
                                        pendingTrialId = pack.id
                                        trialPicker.launch(null)
                                    })
                                }
                            }
                        }
                    }
                }
            }
        }

        state.inspectionReport?.let { report ->
            val heroIds = (report.manifest?.heroIds.orEmpty() + report.detectedHeroIds).distinct().sorted()
            val primaryHeroId = heroIds.firstOrNull()
            val heroSlug = primaryHeroId?.let { AovHeroDirectory.entries[it]?.siteSlug }
            val heroPortrait = if (state.previewOnlineEnabled) heroSlug?.let { state.officialHeroIndex[it]?.portraitUrl } else null

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (primaryHeroId != null) {
                                HeroPortraitThumb(heroPortrait, AovHeroDirectory.displayName(primaryHeroId), size = 56.dp)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(report.archiveName, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    stringResource(
                                        if (report.format == ModArchiveFormat.LUNARMOD_VERSIONED_PACK) R.string.hub_format_lunarmod
                                        else R.string.hub_format_external,
                                    ),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    buildString {
                                        if (heroIds.isNotEmpty()) {
                                            val names = heroIds.joinToString(", ") { "${AovHeroDirectory.displayName(it)} ($it)" }
                                            append("Tướng: $names · ")
                                        }
                                        append("${report.entries.size} tệp · ${Formatter.formatFileSize(context, report.totalUncompressedBytes)}")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        if (report.encryptedEntryCount > 0) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    stringResource(R.string.hub_encrypted_notice, report.encryptedEntryCount),
                                    Modifier.padding(12.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        } else if (report.isSafeToExtract) {
                            val savedUri = lastPickedUriString
                            if (savedUri != null) {
                                Button(
                                    onClick = {
                                        val uri = savedUri.toUri()
                                        controller.importAndInstallZip(
                                            displayName = lastPickedDisplayName ?: report.archiveName,
                                            openStream = {
                                                context.contentResolver.openInputStream(uri)
                                                    ?: throw IOException("Không mở lại được tệp ZIP")
                                            },
                                            sourceLabel = "Mod từ tệp",
                                        )
                                    },
                                    enabled = !state.busy,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                ) { Text("Cài đặt ngay (${state.activeBackend.displayName})") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (savedUri != null) {
                                    FilledTonalButton(
                                        onClick = {
                                            val uri = savedUri.toUri()
                                            controller.importZipToVault(
                                                displayName = lastPickedDisplayName ?: report.archiveName,
                                                openStream = {
                                                    context.contentResolver.openInputStream(uri)
                                                        ?: throw IOException("Không mở lại được tệp ZIP")
                                                },
                                                sourceLabel = "Mod từ tệp",
                                            )
                                        },
                                        enabled = !state.busy,
                                        modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                                    ) { Text(stringResource(R.string.hub_file_save_vault)) }
                                }
                                OutlinedButton(
                                    onClick = openMixTab,
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) { Text("Mở Gói Mix") }
                            }
                        }

                        if (installedGame != null) {
                            FilledTonalButton(
                                onClick = {
                                    controller.createSmartRestoreFromInspectedReport(
                                        versionName = installedGame.versionName,
                                        apkFiles = installedGame.apkFiles,
                                        onDone = openRestoreTab,
                                    )
                                },
                                enabled = !state.busy,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                            ) { Text(stringResource(R.string.hub_restore_from_file)) }
                        }

                        if (report.categoryCounts.isNotEmpty()) {
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                report.categoryCounts.forEach { (cat, count) ->
                                    AssistChip(onClick = {}, label = { Text("${cat.name}: $count") })
                                }
                            }
                        }

                        OutlinedTextField(
                            value = pathFilter,
                            onValueChange = { pathFilter = it },
                            label = { Text("Lọc đường dẫn tệp trong gói") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        val filtered = remember(report.entries, pathFilter) {
                            val q = pathFilter.trim().lowercase()
                            if (q.isEmpty()) report.entries
                            else report.entries.filter {
                                it.archivePath.lowercase().contains(q) ||
                                    it.projectedDestination.lowercase().contains(q)
                            }
                        }
                        Text(
                            "Hiển thị ${minOf(filtered.size, 80)} / ${filtered.size} tệp",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        filtered.take(80).forEach { entry ->
                            Column(Modifier.padding(vertical = 4.dp)) {
                                Text(
                                    entry.archivePath,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "→ ${entry.projectedDestination} (${Formatter.formatFileSize(context, entry.uncompressedBytes)})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        }
                    }
                }
            }
        }

        item {
            Text(
                stringResource(R.string.hub_scope_footer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    state.pendingCompatibilityReport?.let { report ->
        CompatibilityReportDialog(
            report = report,
            packId = state.pendingInstallPackId,
            busy = state.busy,
            onDismiss = controller::dismissCompatibilityReport,
            onInstall = { id, allowConflict -> controller.installVaultPack(id, allowConflict) },
            onOpenMixTab = openMixTab,
        )
    }
}

@Composable
fun HubRestoreTab(controller: ModHubController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by controller.state.collectAsStateWithLifecycle()
    val installedGame = remember(context) { detectInstalledAovGame(context) }

    LaunchedEffect(installedGame?.shortVersion) {
        controller.updateDetectedGameVersion(installedGame?.shortVersion)
    }
    LaunchedEffect(Unit) {
        controller.syncSafTrialState(context)
        controller.refreshInstallerState()
    }

    var showFromModFile by rememberSaveable { mutableStateOf(false) }

    val exportRestoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val data = controller.readLastRestoreBytes() ?: throw IOException("Chưa có gói Khôi phục để lưu.")
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(data) }
                        ?: throw IOException("Không ghi được tệp .zip")
                }
            }.onSuccess {
                controller.showNotice("Đã lưu gói Khôi phục gốc .zip thành công.")
            }.onFailure { err ->
                controller.showNotice("Lỗi lưu tệp: ${err.message}")
            }
        }
    }

    val smartModPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || installedGame == null) return@rememberLauncherForActivityResult
        val name = displayNameFor(context, uri)
        controller.createSmartRestoreFromZip(
            versionName = installedGame.versionName,
            apkFiles = installedGame.apkFiles,
            displayName = name,
            openChannel = { openSeekableChannel(context, uri) },
            openStream = {
                context.contentResolver.openInputStream(uri) ?: throw IOException("Không mở được tệp ZIP")
            },
            onReady = { res -> exportRestoreLauncher.launch(res.outputZip.fileName.toString()) },
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (state.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }

        state.errorMessage?.let { msg -> item { StatusBanner(msg, isError = true) } }
        state.statusMessage?.let { msg -> item { StatusBanner(msg, isError = false) } }

        // 0. Unified Installed Packs manager (1-tap SHA-256 verify + restore across SAF/Shizuku/ADB/Root)
        if (state.installedPacks.isNotEmpty()) {
            item { InstalledPacksManagerCard(controller, state) }
        }

        // 1. DN Turbo-style Delete Mod (Restore original pack from installed APK)
        state.activeSafTrialLabel?.let { label ->
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Khôi phục lượt cài thử qua SAF", style = MaterialTheme.typography.titleMedium)
                        Text(label, style = MaterialTheme.typography.bodySmall)
                        Button(onClick = { controller.restoreSafTrial(context) }, enabled = !state.busy) {
                            Text("Xóa mod thử và khôi phục")
                        }
                    }
                }
            }
        }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Xóa mod (Khôi phục gốc)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (installedGame != null) {
                            "Tự lấy bản gốc từ Liên Quân ${installedGame.shortVersion} trên máy — không cần bản sao lưu cũ."
                        } else {
                            "Chưa tìm thấy Liên Quân Mobile trên máy."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = {
                            val game = installedGame ?: return@Button
                            controller.createFullRestorePack(game.versionName, game.apkFiles) { res ->
                                exportRestoreLauncher.launch(res.outputZip.fileName.toString())
                            }
                        },
                        enabled = !state.busy && installedGame != null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    ) { Text(stringResource(R.string.hub_restore_build_full)) }
                }
            }
        }

        // 2. DN Turbo-style "Delete / Redownload clean game resources" -> open game Repair directly
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Xóa sạch tài nguyên mod để game tải lại",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Mở Liên Quân → bấm biểu tượng cờ-lê (Sửa chữa) ở góc trên phải màn hình đăng nhập để game tự khôi phục 100% cả 3D và âm thanh.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(
                        onClick = {
                            val pkg = installedGame?.packageName
                            val launch = pkg?.let { context.packageManager.getLaunchIntentForPackage(it) }
                            if (launch != null) {
                                context.startActivity(launch)
                            } else {
                                controller.showNotice("Không mở được Liên Quân Mobile.")
                            }
                        },
                        enabled = installedGame != null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text("Mở Liên Quân để Sửa chữa gốc") }
                }
            }
        }

        // Latest result banner (compact)
        state.lastRestoreResult?.let { res ->
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Gói vừa tạo: ${res.restoredPaths.size} tệp gốc · ${Formatter.formatFileSize(context, res.archiveBytes)}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                        if (res.requiresInGameRepair) {
                            Text(
                                "Lưu ý: còn ${res.residualFilesOutsideApk.size} tệp DLC (.assetbundle / Sound_DLC) ngoài APK — bấm nút \"Mở Liên Quân để Sửa chữa gốc\" ở trên để xóa sạch 100%.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { exportRestoreLauncher.launch(res.outputZip.fileName.toString()) },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                            ) { Text(stringResource(R.string.hub_restore_export)) }
                            OutlinedButton(
                                onClick = controller::saveLastRestoreToVault,
                                enabled = !state.busy,
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) { Text("Lưu Kho") }
                        }
                    }
                }
            }
        }

        // Compact collapsible optional helper: revert from an old mod .zip
        item {
            TextButton(
                onClick = { showFromModFile = !showFromModFile },
                contentPadding = PaddingValues(0.dp),
            ) {
                Text(if (showFromModFile) "Ẩn quét từ tệp mod .zip cũ ▲" else "Tùy chọn: Quét từ tệp mod .zip cũ ▼")
            }
            if (showFromModFile) {
                OutlinedButton(
                    onClick = { smartModPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                    enabled = !state.busy && installedGame != null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                ) { Text(stringResource(R.string.hub_restore_pick_mod)) }
            }
        }
    }
}

@Composable
private fun StatusBanner(message: String, isError: Boolean) {
    Surface(
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(message, Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun HeroPortraitThumb(
    imageModel: Any?,
    heroName: String,
    size: Dp,
) {
    val context = LocalContext.current
    val fallbackBrush = remember(heroName) { gradientForSeed(heroName.hashCode()) }
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(14.dp))
            .background(fallbackBrush),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            heroName.take(2).uppercase(),
            style = MaterialTheme.typography.titleSmall,
            color = Color.White,
            fontWeight = FontWeight.Bold,
        )
        if (imageModel != null) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(imageModel)
                    .crossfade(true)
                    .build(),
                contentDescription = heroName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun OfficialSkinSplashCard(
    skin: OfficialSkinPreview,
    hasPack: Boolean,
    previewOnline: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val fallbackBrush = remember(skin.displayName) { gradientForSeed(skin.displayName.hashCode()) }
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = modifier,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(148.dp)
                .background(fallbackBrush),
        ) {
            if (previewOnline) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(skin.imageUrl)
                        .crossfade(true)
                        .build(),
                    contentDescription = skin.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)),
                            startY = 120f,
                        ),
                    ),
            )
            if (hasPack) {
                Surface(
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                ) {
                    Text(
                        "Có gói ✓",
                        Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(9.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    skin.displayName,
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                skin.detectedSkinId?.let { sid ->
                    Text(
                        "ID $sid",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.8f),
                    )
                }
            }
        }
    }
}

private fun gradientForSeed(seed: Int): Brush {
    val palettes = listOf(
        listOf(Color(0xFF0F4C5C), Color(0xFF1F7A8C)),
        listOf(Color(0xFF3A1C71), Color(0xFF7B2CBF)),
        listOf(Color(0xFF1B4332), Color(0xFF2D6A4F)),
        listOf(Color(0xFF5F0F40), Color(0xFF9A031E)),
        listOf(Color(0xFF1D3557), Color(0xFF457B9D)),
        listOf(Color(0xFF4A2511), Color(0xFFB5651D)),
    )
    return Brush.linearGradient(palettes[abs(seed) % palettes.size])
}

private fun displayNameFor(context: Context, uri: Uri): String {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) {
                val n = c.getString(idx)
                if (!n.isNullOrBlank()) return n
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "pack.zip"
}

private fun openSeekableChannel(context: Context, uri: Uri): Pair<Closeable, SeekableByteChannel>? =
    runCatching {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
        val fis = FileInputStream(pfd.fileDescriptor)
        val channel = fis.channel
        val closeable = Closeable {
            runCatching { fis.close() }
            runCatching { pfd.close() }
        }
        closeable to channel
    }.getOrNull()

private data class InstalledAovGame(
    val packageName: String,
    val versionName: String,
    val shortVersion: String,
    val apkFiles: List<File>,
)

private fun detectInstalledAovGame(context: Context): InstalledAovGame? {
    val packages = listOf(
        "com.garena.game.kgvn",
        "com.garena.game.kgtw",
        "com.garena.game.kgth",
        "com.garena.game.kgid",
        "com.ngame.allstar.eu",
    )
    val pm = context.packageManager
    for (pkg in packages) {
        val info = runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull() ?: continue
        val appInfo = info.applicationInfo ?: continue
        val files = buildList {
            appInfo.splitPublicSourceDirs?.forEach { add(File(it)) }
            appInfo.publicSourceDir?.let { add(File(it)) }
        }.filter { it.isFile && it.canRead() }
        if (files.isEmpty()) continue
        val ver = info.versionName ?: "1.64.1"
        val shortVer = Regex("""\d+\.\d+\.\d+""").find(ver)?.value ?: ver
        return InstalledAovGame(pkg, ver, shortVer, files)
    }
    return null
}

private suspend fun readUriBounded(context: Context, uri: Uri, maxBytes: Int): ByteArray =
    withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) throw IOException("Tệp vượt quá giới hạn đọc cho phép.")
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } ?: throw IOException("Không mở được tệp đã chọn.")
    }
