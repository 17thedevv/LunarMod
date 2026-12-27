package com.lunarmod.studio

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import com.lunarmod.resourcekit.HeroSkinRecord
import com.lunarmod.resourcekit.ModArchiveFormat
import com.lunarmod.resourcekit.SkinDependencyBinding
import com.lunarmod.resourcekit.SkinDependencyCatalog
import com.lunarmod.resourcekit.SkinDependencyStatus
import com.lunarmod.resourcekit.SkinDependencySource
import com.lunarmod.resourcekit.SkinGenerationEvidence
import com.lunarmod.resourcekit.SkinResourceProfile
import com.lunarmod.visual.AovHeroDirectory
import com.lunarmod.visual.OfficialPreviewRepository
import com.lunarmod.visual.ResolvedSkinVisual
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.channels.SeekableByteChannel
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import com.lunarmod.resourcekit.ModPackagePaths
import com.lunarmod.resourcekit.StudioCatalog
import com.lunarmod.resourcekit.VerifiedModPayload
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun StudioBuildTab(
    controller: ModStudioController,
    openHeroBrowser: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by controller.state.collectAsStateWithLifecycle()

    var sourceSkinText by rememberSaveable { mutableStateOf("15000") }
    var targetSkinText by rememberSaveable { mutableStateOf("15009") }
    var showManualFiles by rememberSaveable { mutableStateOf(false) }
    var showManualSkinIds by rememberSaveable { mutableStateOf(false) }
    val installedGame = remember(context) { detectInstalledAovGame(context) }

    val fallbackHeroId = remember(targetSkinText) { targetSkinText.toIntOrNull()?.div(100) }
    LaunchedEffect(fallbackHeroId, state.previewOnlineEnabled) {
        if (fallbackHeroId != null && fallbackHeroId >= 100) {
            controller.ensureHeroSkinsLoaded(fallbackHeroId)
        }
    }

    val readUri: suspend (Uri) -> ByteArray = { uri -> readUriBounded(context, uri) }
    var selectedTextureOverlay by rememberSaveable { mutableStateOf<Uri?>(null) }
    val texturePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            selectedTextureOverlay = uri
            controller.clearTexturePackage()
        }
    }
    val textureBaselinePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { baseline ->
        val uri = selectedTextureOverlay
        if (uri != null && baseline != null) {
            controller.buildTexturePack(StudioOverlay.Archive(displayNameFor(context, uri)) {
                context.contentResolver.openInputStream(uri) ?: throw IOException("Không đọc được ZIP Texture2D.")
            }) { context.contentResolver.openInputStream(baseline) ?: throw IOException("Không đọc được bundle gốc.") }
        }
    }
    val textureExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val pack = state.texturePackage
        if (uri != null && pack != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    writeVerifiedZip(context, uri, pack.outputZip, pack.archiveBytes, pack.archiveSha256)
                }
                controller.showNotice("Đã lưu ZIP Texture2D.")
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                controller.showNotice(failure.message ?: "Xuất ZIP Texture2D thất bại.")
            }
        }
    }
    var overlay by remember { mutableStateOf<StudioOverlay?>(null) }
    var dependencyBindings by remember { mutableStateOf<List<SkinDependencyBinding>>(emptyList()) }
    var dependencyCatalogName by remember { mutableStateOf<String?>(null) }
    var showDependencies by rememberSaveable { mutableStateOf(false) }
    var includeRestore by rememberSaveable { mutableStateOf(false) }
    var exportingBundle by remember { mutableStateOf(false) }
    val overlayZipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) overlay = StudioOverlay.Archive(displayNameFor(context, uri)) {
            context.contentResolver.openInputStream(uri) ?: throw IOException("Không mở được ZIP overlay.")
        }
    }
    val overlayFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val root = requireSharedStudioTree(uri)
                val scanned = scanSafTree(context, uri, root, maxDepth = 14, strict = true)
                overlay = StudioOverlay.Folder(root.substringAfterLast('/').substringAfterLast(':'), scanned.mapValues { (_, file) ->
                    { context.contentResolver.openInputStream(file) ?: throw IOException("Không mở được tệp overlay.") }
                })
            }.onFailure { controller.showNotice(it.message ?: "Không đọc được thư mục overlay.") }
        }
    }
    val dependencyCatalogPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val bytes = readUriBounded(context, uri, maxBytes = 4 * 1024 * 1024)
                dependencyBindings = withContext(Dispatchers.Default) { SkinDependencyCatalog.parse(bytes.decodeToString()) }
                dependencyCatalogName = displayNameFor(context, uri)
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                controller.showNotice("Không đọc được catalog phụ thuộc. ${failure.message.orEmpty()}")
            }
        }
    }
    val generation = state.buildResult?.generation
    if (showDependencies && generation != null) {
        GenerationDependenciesDialog(generation) { showDependencies = false }
    }
    val bundleExportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val result = state.buildResult
        if (uri != null && result != null) scope.launch {
            exportingBundle = true
            try {
                val folder = withContext(Dispatchers.IO) { exportStudioBundle(context, uri, result) }
                controller.showNotice("Đã lưu ZIP, catalog.json và báo cáo phụ thuộc vào $folder.")
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                controller.showNotice(failure.message ?: "Xuất bộ gói thất bại.")
            } finally {
                exportingBundle = false
            }
        }
    }

    val resourcesZipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        controller.importResourcesZip(
            displayName = displayNameFor(context, uri),
            openChannel = { openSeekableChannel(context, uri) },
            openStream = {
                context.contentResolver.openInputStream(uri) ?: throw IOException("Không mở được Resources.zip")
            },
        )
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            if (treeDocId.contains("Android/data/com.garena.game", ignoreCase = true)) {
                controller.clearMessages()
                return@launch
            }
            val scanned = scanSafTree(context, treeUri, treeDocId)
            val rootName = treeDocId.substringAfterLast('/').substringAfterLast(':')
            controller.importSafFolder(rootName, scanned, readUri)
        }
    }

    val dictPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = readUriBounded(context, uri, maxBytes = 2 * 1024 * 1024)
            controller.importDictionary(displayNameFor(context, uri), bytes, readUri)
        }
    }

    val heroSkinPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = readUriBounded(context, uri, maxBytes = 16 * 1024 * 1024)
            controller.importManualFile(ResolvedResourceTree.HERO_SKIN_REL, displayNameFor(context, uri), bytes)
        }
    }

    val assetRefPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val name = displayNameFor(context, uri)
            val bytes = readUriBounded(context, uri, maxBytes = 8 * 1024 * 1024)
            val heroId = Regex("(\\d+)_AssetRef\\.bytes", RegexOption.IGNORE_CASE).find(name)?.groupValues?.get(1)
                ?: (targetSkinText.toIntOrNull()?.div(100))?.toString()
                ?: "150"
            controller.importManualFile("AssetRefs/Hero/${heroId}_AssetRef.bytes", name, bytes)
        }
    }

    val actorInfoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val name = displayNameFor(context, uri)
            val bytes = readUriBounded(context, uri, maxBytes = 16 * 1024 * 1024)
            val heroId = Regex("Actor_(\\d+)_Infos\\.pkg\\.bytes", RegexOption.IGNORE_CASE).find(name)?.groupValues?.get(1)
                ?: (targetSkinText.toIntOrNull()?.div(100))?.toString()
                ?: "150"
            controller.importManualFile("Prefab_Characters/Actor_${heroId}_Infos.pkg.bytes", name, bytes)
        }
    }

    val actionsPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val name = displayNameFor(context, uri)
            val bytes = readUriBounded(context, uri, maxBytes = 32 * 1024 * 1024)
            val heroId = Regex("Actor_(\\d+)_Actions\\.pkg\\.bytes", RegexOption.IGNORE_CASE).find(name)?.groupValues?.get(1)
                ?: (targetSkinText.toIntOrNull()?.div(100))?.toString()
                ?: "150"
            controller.importManualFile("Ages/Prefab_Characters/Prefab_Hero/Actor_${heroId}_Actions.pkg.bytes", name, bytes)
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val pack = state.buildResult?.builtPackage ?: return@launch
            try {
                withContext(Dispatchers.IO) {
                    writeVerifiedZip(context, uri, pack.outputZip, pack.archiveBytes, pack.archiveSha256)
                }
                controller.showNotice("Đã xuất tệp gói mod .zip thành công.")
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                controller.showNotice(failure.message ?: "Xuất gói mod thất bại.")
            }
        }
    }

    val hotfixZipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        controller.mergeHotfixZip(
            displayName = displayNameFor(context, uri),
            openChannel = { openSeekableChannel(context, uri) },
            openStream = {
                context.contentResolver.openInputStream(uri) ?: throw IOException("Không mở được tệp bản vá Hotfix")
            },
        )
    }

    val exportRawZipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val data = controller.readRawExportBytes() ?: return@launch
            withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri)?.use { it.write(data) }
                    ?: throw IOException("Không ghi được tệp tài nguyên gốc .zip")
            }
            controller.showNotice("Đã lưu gói tài nguyên gốc .zip thành công.")
        }
    }

    val recordsBySkinId = remember(state.msesSummary) {
        state.msesSummary?.records?.associateBy { it.skinId }.orEmpty()
    }

    fun visualForSkin(skinId: Int): ResolvedSkinVisual {
        val rec = recordsBySkinId[skinId] ?: HeroSkinRecord(
            skinId = skinId,
            heroId = skinId / 100,
            rawPayload = ByteArray(0),
            structured = null,
            assetTokens = emptyList(),
        )
        return OfficialPreviewRepository.resolveSkinVisual(
            record = rec,
            languageMap = state.languageMap,
            heroIndex = if (state.previewOnlineEnabled) state.officialHeroIndex else emptyMap(),
            officialSkinsByHero = if (state.previewOnlineEnabled) state.officialSkinsByHero else emptyMap(),
            localImagesByKey = state.localSkinImages,
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (state.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }

        state.errorMessage?.let { msg ->
            item {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(msg, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium) }
            }
        }
        state.statusMessage?.let { msg ->
            item {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(msg, Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall) }
            }
        }

        item { Text(stringResource(R.string.studio_source_heading), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (installedGame != null) {
                        Button(
                            onClick = {
                                controller.extractFromInstalledGameApk(
                                    packageName = installedGame.packageName,
                                    versionName = installedGame.versionName,
                                    apkFiles = installedGame.apkFiles,
                                )
                            },
                            enabled = !state.busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        ) {
                            Text("Tự lấy tài nguyên từ Liên Quân trên máy (${installedGame.shortVersion})")
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = state.extractionMode == ApkExtractionMode.ALL_SKIN_METADATA,
                                onClick = { controller.setExtractionMode(ApkExtractionMode.ALL_SKIN_METADATA) },
                                enabled = !state.busy,
                                label = { Text("Toàn bộ Skin + Âm thanh (~13 MB)") },
                            )
                            FilterChip(
                                selected = state.extractionMode == ApkExtractionMode.FULL_APK_WITH_BUNDLES,
                                onClick = { controller.setExtractionMode(ApkExtractionMode.FULL_APK_WITH_BUNDLES) },
                                enabled = !state.busy,
                                label = { Text("Đầy đủ 5 chunk (+Bundle/Icon/WEM)") },
                            )
                        }
                        OutlinedButton(
                            onClick = { resourcesZipPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                            enabled = !state.busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                        ) { Text(stringResource(R.string.studio_pick_resources_zip)) }
                    } else {
                        Button(
                            onClick = { resourcesZipPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                            enabled = !state.busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                        ) { Text(stringResource(R.string.studio_pick_resources_zip)) }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { folderPicker.launch(null) },
                            enabled = !state.busy,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.studio_pick_folder), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        OutlinedButton(
                            onClick = { dictPicker.launch(arrayOf("*/*")) },
                            enabled = !state.busy,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Text(
                                if (state.dictName != null) "Từ điển ✓" else stringResource(R.string.studio_pick_dict),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    state.activeTree?.let { tree ->
                        val cov = state.coverageSummary
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    "${tree.rootLabel} · Bản ${tree.detectedVersion ?: state.resourceVersion}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                if (cov != null) {
                                    Text(
                                        "Độ phủ tướng chính: ${cov.playableHeroesCovered}/${cov.playableHeroesTotal} tướng · Tổng ${cov.totalSourceFiles} tệp",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (cov.playableHeroesCovered == cov.playableHeroesTotal) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Text(
                                    "AssetRef=${tree.heroAssetRefCount} · ActorInfo=${tree.actorInfoCount} · Actions=${tree.actionPackageCount} · Âm thanh=${tree.soundDatabinCount} · Bảng phụ=${tree.skinAuxDatabinCount}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                if (tree.heroAssetBundleCount > 0 || tree.soundWemCount > 0) {
                                    Text(
                                        "Tài nguyên 5 chunk: ${tree.heroAssetBundleCount} AssetBundle (Hero/Icon) · ${tree.soundWemCount} tệp âm thanh .wem",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                state.msesSummary?.let { mses ->
                                    Text(
                                        "MSES v7: ${mses.recordCount} skin (${mses.heroCount} actor)" +
                                            (if (cov != null && cov.skinsWithVietnameseName > 0) " · ${cov.skinsWithVietnameseName} tên tiếng Việt ✓" else ""),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.tertiary,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (state.indexedZip != null) {
                                        OutlinedButton(
                                            onClick = { hotfixZipPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                                            enabled = !state.busy,
                                            modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                                        ) { Text("+ Gộp Hotfix", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            controller.prepareAllResourcesExport(readUri) { pack ->
                                                exportRawZipLauncher.launch(pack.outputZip.fileName.toString())
                                            }
                                        },
                                        enabled = !state.busy,
                                        modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                                    ) { Text("Xuất toàn bộ gốc", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                }
                            }
                        }
                    }

                    state.dictName?.let { name ->
                        Text(
                            "Từ điển Zstd: $name (${Formatter.formatFileSize(context, (state.dictBytes?.size ?: 0).toLong())})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { showManualFiles = !showManualFiles }) {
                            Text(if (showManualFiles) "Ẩn chọn tệp rời" else "Hoặc chọn từng tệp rời")
                        }
                        if (state.hasAnySource || state.dictName != null) {
                            TextButton(onClick = { controller.clearSources() }, enabled = !state.busy) {
                                Text("Xóa nguồn", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                    if (showManualFiles) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { heroSkinPicker.launch(arrayOf("*/*")) }, enabled = !state.busy, modifier = Modifier.weight(1f)) {
                                Text(if (ResolvedResourceTree.HERO_SKIN_REL in state.manualFiles) "heroSkin ✓" else "heroSkin", maxLines = 1)
                            }
                            OutlinedButton(onClick = { assetRefPicker.launch(arrayOf("*/*")) }, enabled = !state.busy, modifier = Modifier.weight(1f)) {
                                Text("AssetRef", maxLines = 1)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { actorInfoPicker.launch(arrayOf("*/*")) }, enabled = !state.busy, modifier = Modifier.weight(1f)) {
                                Text("ActorInfo", maxLines = 1)
                            }
                            OutlinedButton(onClick = { actionsPicker.launch(arrayOf("*/*")) }, enabled = !state.busy, modifier = Modifier.weight(1f)) {
                                Text("Actions", maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        item { Text(stringResource(R.string.studio_builder_heading), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = state.packTitle,
                            onValueChange = controller::setPackTitle,
                            label = { Text(stringResource(R.string.studio_pack_title_label)) },
                            singleLine = true,
                            modifier = Modifier.weight(1.4f),
                        )
                        OutlinedTextField(
                            value = state.resourceVersion,
                            onValueChange = controller::setResourceVersion,
                            label = { Text(stringResource(R.string.studio_version_label)) },
                            singleLine = true,
                            modifier = Modifier.weight(0.8f),
                        )
                    }

                    FilledTonalButton(
                        onClick = openHeroBrowser,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(
                            if (state.msesSummary != null) {
                                "Chọn Tướng & Skin bằng hình ảnh (${state.msesSummary!!.recordCount} skin)"
                            } else {
                                "Mở thư viện Tướng & Skin (có ảnh)"
                            },
                        )
                    }

                    if (state.queuedTasks.isNotEmpty()) {
                        Text("Skin đã chọn (${state.queuedTasks.size}):", style = MaterialTheme.typography.labelLarge)
                        state.queuedTasks.forEach { task ->
                            val srcVis = visualForSkin(task.sourceSkinId)
                            val dstVis = visualForSkin(task.targetSkinId)
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    HeroAvatarThumb(dstVis.heroName, dstVis.heroId, dstVis.imageModel, 52.dp)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text("${dstVis.heroName} · ${dstVis.skinName}", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${srcVis.skinName} (${task.sourceSkinId}) → ${task.targetSkinId}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    TextButton(onClick = { controller.removeQueuedTask(task) }) {
                                        Text(stringResource(R.string.studio_queue_remove), color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    } else {
                        val dstId = targetSkinText.toIntOrNull()
                        val srcId = sourceSkinText.toIntOrNull()
                        if (dstId != null && srcId != null) {
                            val dstVis = visualForSkin(dstId)
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    HeroAvatarThumb(dstVis.heroName, dstVis.heroId, dstVis.imageModel, 52.dp)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text("Mặc định thử nhanh: ${dstVis.heroName}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        Text(dstVis.skinName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("$srcId → $dstId", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }

                    TextButton(
                        onClick = { showManualSkinIds = !showManualSkinIds },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    ) { Text(if (showManualSkinIds) "Ẩn nhập mã ID thủ công" else "Hoặc nhập thủ công bằng mã ID") }

                    if (showManualSkinIds) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = sourceSkinText,
                                onValueChange = { sourceSkinText = it.filter(Char::isDigit) },
                                label = { Text("Mã Skin gốc") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = targetSkinText,
                                onValueChange = { targetSkinText = it.filter(Char::isDigit) },
                                label = { Text("Mã Skin đích") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val src = sourceSkinText.toIntOrNull()
                                val dst = targetSkinText.toIntOrNull()
                                if (src != null && dst != null) controller.toggleQueuedSkin(src, dst)
                            },
                            enabled = !state.busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                        ) { Text(stringResource(R.string.studio_queue_add)) }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.studio_include_manifest), style = MaterialTheme.typography.bodySmall)
                        Switch(checked = state.includeManifest, onCheckedChange = controller::setIncludeManifest)
                    }

                    Button(
                        onClick = {
                            controller.buildPack(
                                fallbackSourceSkinId = sourceSkinText.toIntOrNull(),
                                fallbackTargetSkinId = targetSkinText.toIntOrNull(),
                                readUri = readUri,
                                overlay = overlay,
                                includeRestore = includeRestore,
                                dependencyBindings = dependencyBindings,
                            )
                        },
                        enabled = !state.busy && state.hasAnySource,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    ) { Text(stringResource(R.string.studio_build_zip)) }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { overlayZipPicker.launch(arrayOf("application/zip", "application/octet-stream")) }, enabled = !state.busy) {
                            Text("ZIP overlay")
                        }
                        OutlinedButton(onClick = { overlayFolderPicker.launch(null) }, enabled = !state.busy) { Text("Thư mục overlay") }
                    }
                    overlay?.let { choice ->
                        Text(choice.name, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { overlay = null }, enabled = !state.busy) { Text("Bỏ overlay") }
                    }
                    Text("Texture2D", style = MaterialTheme.typography.titleSmall)
                    Text("Dùng công cụ Texture2D của Studio trên máy tính để chỉnh ảnh và tạo ZIP overlay.",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(
                        onClick = { texturePicker.launch(arrayOf("application/zip", "application/octet-stream")) },
                        enabled = !state.busy,
                    ) { Text("Chọn ZIP Texture2D") }
                    selectedTextureOverlay?.let { selection ->
                        Text(displayNameFor(context, selection), style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = { textureBaselinePicker.launch(arrayOf("*/*")) }, enabled = !state.busy) {
                            Text("Chọn bundle gốc và tạo gói")
                        }
                    }
                    state.texturePackage?.let { pack ->
                        Button(onClick = { textureExport.launch(pack.outputZip.fileName.toString()) }, enabled = !state.busy) {
                            Text("Lưu gói Texture2D")
                        }
                    }
                    OutlinedButton(
                        onClick = { dependencyCatalogPicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                        enabled = !state.busy,
                    ) { Text("Chọn catalog phụ thuộc JSON") }
                    dependencyCatalogName?.let { name ->
                        Text("$name · ${dependencyBindings.size} ánh xạ", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = {
                            dependencyCatalogName = null
                            dependencyBindings = emptyList()
                        }, enabled = !state.busy) { Text("Bỏ catalog phụ thuộc") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = includeRestore, onCheckedChange = { includeRestore = it }, enabled = !state.busy)
                        Text("Tạo kèm ZIP khôi phục cho từng tướng")
                    }

                    state.buildResult?.let { result ->
                        HorizontalDivider()
                        Text(
                            "${result.builtPackage.outputZip.fileName} (${Formatter.formatFileSize(context, result.builtPackage.archiveBytes)})",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "SHA-256: ${result.builtPackage.archiveSha256.take(24)}… · ${result.builtPackage.manifest.entries.size} tệp · ${result.diffs.size} thay đổi",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                        )
                        Text(
                            "${result.generation.kind} · ${result.generation.resourceVersion} · " +
                                if (result.generation.dependenciesComplete) "Đã đối chiếu phụ thuộc" else "Phụ thuộc chưa đủ bằng chứng",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedButton(onClick = { showDependencies = true }) { Text("Xem đồ thị phụ thuộc") }
                        result.warnings.take(6).forEach { warn ->
                            Text("⚠ $warn", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                        }
                        result.diffs.take(6).forEach { diff ->
                            Text(
                                "• ${diff.fieldPath}: ${diff.before ?: "null"} → ${diff.after ?: "null"}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Button(
                            onClick = { exportZipLauncher.launch(result.builtPackage.outputZip.fileName.toString()) },
                            enabled = !state.busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.studio_export_zip)) }
                        OutlinedButton(
                            onClick = { bundleExportPicker.launch(null) },
                            enabled = !state.busy && !exportingBundle,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Xuất ZIP và báo cáo JSON") }
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("LunarMod Catalog Entry", result.catalogEntryJson))
                                controller.showNotice("Đã chép mục JSON (sẵn SHA-256) vào bộ nhớ tạm để dán lên kho LunarMod.")
                            },
                            enabled = result.generation.dependenciesComplete,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                        ) { Text(stringResource(R.string.studio_copy_catalog_json)) }
                    }
                }
            }
        }

        item {
            Text(
                stringResource(R.string.studio_scope_footer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun GenerationDependenciesDialog(evidence: SkinGenerationEvidence, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Phụ thuộc và thay đổi") },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 510.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { Text(evidence.closure.reason, style = MaterialTheme.typography.bodySmall) }
                for (graph in evidence.graphs) {
                    val needsEvidence = graph.nodes.filter { it.status != SkinDependencyStatus.RESOLVED }
                    val edges = graph.edges.groupBy { it.from }
                    item {
                        Text("Skin ${graph.skinId} · ${needsEvidence.size}/${graph.nodes.size} mục cần đối chiếu")
                        if (!graph.closureAttested) Text("Chưa có dữ liệu xác nhận toàn bộ phụ thuộc của skin.")
                    }
                    items(needsEvidence + graph.nodes.filter { it.status == SkinDependencyStatus.RESOLVED }) { node ->
                        Column {
                            Text("${node.key.kind} · ${node.status}", style = MaterialTheme.typography.labelMedium)
                            Text(node.key.logicalPath, style = MaterialTheme.typography.bodySmall)
                            node.physicalPath?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            val location = when (node.fulfilledBy) {
                                SkinDependencySource.PACKAGE -> "Trong ZIP"
                                SkinDependencySource.TARGET_BASELINE -> "Trong bản nền"
                                null -> null
                            }
                            location?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                            node.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            edges[node.key].orEmpty().forEach {
                                Text("→ ${it.to.logicalPath}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                item { Text("Thay đổi trường (${evidence.semanticDiff.size})") }
                items(evidence.semanticDiff) { diff ->
                    Text("${diff.fieldPath}\n${diff.before.orEmpty()} → ${diff.after.orEmpty()}", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Đóng") } },
    )
}

@Composable
fun StudioCatalogTab(
    controller: ModStudioController,
    openBuildTab: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by controller.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var onlyAvailableInSource by rememberSaveable { mutableStateOf(false) }
    var onlyMainHeroes by rememberSaveable { mutableStateOf(true) }
    var expandedHeroId by rememberSaveable { mutableStateOf<Int?>(null) }

    val readUri: suspend (Uri) -> ByteArray = { uri -> readUriBounded(context, uri) }

    val rawExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val data = controller.readRawExportBytes() ?: return@launch
            withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri)?.use { it.write(data) }
                    ?: throw IOException("Không ghi được tệp tài nguyên gốc .zip")
            }
            controller.showNotice("Đã xuất gói tài nguyên gốc .zip thành công.")
        }
    }

    val localImageFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            if (treeDocId.contains("Android/data/com.garena.game", ignoreCase = true)) return@launch
            val scanned = scanSafTree(context, treeUri, treeDocId, maxDepth = 3, maxEntries = 5_000)
            val rootName = treeDocId.substringAfterLast('/').substringAfterLast(':')
            controller.importLocalSkinImages(rootName, scanned)
        }
    }

    LaunchedEffect(expandedHeroId, state.previewOnlineEnabled) {
        expandedHeroId?.let { controller.ensureHeroSkinsLoaded(it) }
    }

    val summary = state.msesSummary
    val availableHeroes = state.availableHeroIds
    val queuedTargets = remember(state.queuedTasks) { state.queuedTasks.map { it.targetSkinId }.toSet() }
    val heroIndex = if (state.previewOnlineEnabled) state.officialHeroIndex else emptyMap()
    val officialSkinsByHero = if (state.previewOnlineEnabled) state.officialSkinsByHero else emptyMap()

    val heroEntries: List<Pair<Int, List<HeroSkinRecord>>> = remember(
        summary, query, onlyAvailableInSource, onlyMainHeroes, availableHeroes, state.languageMap, officialSkinsByHero,
    ) {
        val normQ = OfficialPreviewRepository.normalizeSearch(query)
        val rawGroups: Map<Int, List<HeroSkinRecord>> = if (summary != null) {
            summary.records.groupBy { it.heroId }
        } else {
            AovHeroDirectory.entries.keys.associateWith { emptyList() }
        }
        rawGroups.entries
            .filter { (heroId, skins) ->
                (!onlyMainHeroes || AovHeroDirectory.isPlayableHero(heroId)) &&
                    (!onlyAvailableInSource || heroId in availableHeroes) &&
                    run {
                        if (normQ.isEmpty()) return@run true
                        val heroName = AovHeroDirectory.displayName(heroId, state.languageMap, skins.firstOrNull()?.structured?.heroNameKey)
                        if (OfficialPreviewRepository.normalizeSearch(heroName).contains(normQ)) return@run true
                        if (heroId.toString().contains(normQ)) return@run true
                        if (officialSkinsByHero[heroId].orEmpty().any { OfficialPreviewRepository.normalizeSearch(it.displayName).contains(normQ) }) return@run true
                        skins.any { rec ->
                            rec.skinId.toString().contains(normQ) ||
                                rec.structured?.skinNameKey?.let { k ->
                                    state.languageMap[k]?.let { OfficialPreviewRepository.normalizeSearch(it).contains(normQ) }
                                } == true
                        }
                    }
            }
            .sortedWith(
                compareByDescending<Map.Entry<Int, List<HeroSkinRecord>>> { it.key in availableHeroes }
                    .thenBy { AovHeroDirectory.displayName(it.key, state.languageMap, it.value.firstOrNull()?.structured?.heroNameKey) },
            )
            .map { it.key to it.value }
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (summary == null) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Chế độ xem trước 125 tướng", style = MaterialTheme.typography.titleSmall)
                        Text("Trích xuất từ Liên Quân trên máy (hoặc chọn Resources.zip) + Từ điển Zstd ở tab Tạo gói để chọn skin tạo gói.", style = MaterialTheme.typography.bodySmall)
                        FilledTonalButton(onClick = openBuildTab) { Text(stringResource(R.string.studio_go_load_source)) }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Tìm tướng hoặc skin (vd: Nakroth, Tulen, Edras...)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = onlyMainHeroes, onClick = { onlyMainHeroes = !onlyMainHeroes }, label = { Text("Tướng chính (${AovHeroDirectory.entries.size})") })
                if (availableHeroes.isNotEmpty()) {
                    FilterChip(selected = onlyAvailableInSource, onClick = { onlyAvailableInSource = !onlyAvailableInSource }, label = { Text("Sẵn sàng (${availableHeroes.size})") })
                }
                FilterChip(selected = state.previewOnlineEnabled, onClick = { controller.setPreviewOnlineEnabled(!state.previewOnlineEnabled) }, label = { Text(if (state.previewOnlineEnabled) "Ảnh web ✓" else "Ảnh web: Tắt") })
                AssistChip(onClick = { localImageFolderPicker.launch(null) }, label = { Text(if (state.localSkinImages.isNotEmpty()) "Ảnh máy (${state.localSkinImages.size})" else "+ Ảnh máy") })
            }
        }

        items(heroEntries, key = { it.first }) { (heroId, skins) ->
            val expanded = expandedHeroId == heroId
            val hasFiles = heroId in availableHeroes
            val heroName = AovHeroDirectory.displayName(heroId, state.languageMap, skins.firstOrNull()?.structured?.heroNameKey)
            val heroPreview = OfficialPreviewRepository.findHeroPreview(heroId, heroName, heroIndex)
            val heroPortrait: Any? = state.localSkinImages[heroId.toString()] ?: state.localSkinImages["${heroId}00"] ?: heroPreview?.portraitUrl
            val isLoadingSkins = heroId in state.loadingHeroSkins

            Card(
                onClick = { expandedHeroId = if (expanded) null else heroId },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HeroAvatarThumb(heroName, heroId, heroPortrait, 56.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(heroName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(6.dp)) {
                                    Text("#$heroId", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                }
                            }
                            Text(
                                buildString {
                                    if (skins.isNotEmpty()) append("${skins.size} skin") else append("Xem ảnh trang phục")
                                    if (hasFiles) append(" · Đủ tệp tạo gói ✓")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (hasFiles) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(if (expanded) "Ẩn ▲" else "Xem ▼", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }

                    if (expanded) {
                        HorizontalDivider()
                        if (hasFiles) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        controller.prepareHeroRawExport(heroId, null, readUri) { pack ->
                                            rawExportLauncher.launch(pack.outputZip.fileName.toString())
                                        }
                                    },
                                    enabled = !state.busy,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                                ) { Text("Xuất toàn bộ tài nguyên gốc của $heroName (.zip)") }
                            }
                        }
                        if (isLoadingSkins) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text("Đang tải ảnh trang phục $heroName…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (skins.isNotEmpty()) {
                            val resolvedList = skins.map { rec ->
                                rec to OfficialPreviewRepository.resolveSkinVisual(rec, state.languageMap, heroIndex, officialSkinsByHero, state.localSkinImages)
                            }.sortedWith(
                                compareByDescending<Pair<HeroSkinRecord, ResolvedSkinVisual>> { it.first.skinId in queuedTargets }
                                    .thenByDescending { it.second.isExactSkinImage && it.first.skinId % 100 != 0 }
                                    .thenBy { it.first.skinId },
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                resolvedList.chunked(2).forEach { pair ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        pair.forEach { (rec, visual) ->
                                            val isBase = rec.skinId % 100 == 0
                                            val isQueued = rec.skinId in queuedTargets
                                            SkinVisualCard(
                                                visual = visual,
                                                isBase = isBase,
                                                isQueued = isQueued,
                                                canQueue = true,
                                                canInspect = hasFiles,
                                                onToggle = { controller.toggleQueuedSkin(heroId * 100, rec.skinId) },
                                                onInspect = {
                                                    controller.inspectSkinResources(
                                                        heroId = heroId,
                                                        skinId = rec.skinId,
                                                        heroName = visual.heroName,
                                                        skinName = visual.skinName,
                                                        readUri = readUri,
                                                    )
                                                },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    state.activeSkinProfile?.let { profile ->
        SkinResourceProfileDialog(
            profile = profile,
            busy = state.busy,
            onDismiss = controller::closeSkinProfile,
            onExportRaw = {
                controller.prepareHeroRawExport(profile.heroId, profile.skinId, readUri) { pack ->
                    rawExportLauncher.launch(pack.outputZip.fileName.toString())
                }
            },
        )
    }
}

@Composable
fun StudioInspectTab(controller: ModStudioController) {
    val context = LocalContext.current
    val state by controller.state.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf("") }

    val zipInspectPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        controller.inspectModZip(
            displayName = displayNameFor(context, uri),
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
        state.errorMessage?.let { msg ->
            item {
                Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(msg, Modifier.padding(14.dp))
                }
            }
        }
        item { Text(stringResource(R.string.studio_inspect_heading), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(value = state.resourceVersion, onValueChange = controller::setResourceVersion, label = { Text(stringResource(R.string.studio_version_label)) }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = state.extraDirectory, onValueChange = controller::setExtraDirectory, label = { Text(stringResource(R.string.studio_extra_label)) }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Button(
                        onClick = { zipInspectPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    ) { Text(stringResource(R.string.studio_pick_zip)) }
                }
            }
        }
        state.inspectionReport?.let { report ->
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(report.archiveName, style = MaterialTheme.typography.titleMedium)
                        val formatLabel = if (report.format == ModArchiveFormat.LUNARMOD_VERSIONED_PACK) stringResource(R.string.studio_format_lunarmod) else stringResource(R.string.studio_format_external)
                        Text("$formatLabel · ${report.entries.size} tệp · ${Formatter.formatFileSize(context, report.totalUncompressedBytes)}", style = MaterialTheme.typography.bodySmall)
                        if (report.encryptedEntryCount > 0) {
                            Text(stringResource(R.string.studio_encrypted_notice, report.encryptedEntryCount), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        if (report.detectedHeroIds.isNotEmpty()) {
                            val labels = report.detectedHeroIds.joinToString(", ") { id -> AovHeroDirectory.entries[id]?.displayName?.let { "$it (#$id)" } ?: "#$id" }
                            Text("Tướng: $labels", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        HorizontalDivider()
                        report.categoryCounts.entries.forEach { (cat, count) -> Text("• ${cat.name}: $count", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            item {
                OutlinedTextField(value = filter, onValueChange = { filter = it }, label = { Text("Lọc đường dẫn tệp trong ZIP") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            val needle = filter.trim().lowercase()
            val filtered = report.entries.filter { needle.isEmpty() || it.archivePath.lowercase().contains(needle) || it.projectedDestination.lowercase().contains(needle) }
            itemsIndexed(filtered.take(400), key = { idx, e -> "$idx:${e.archivePath}" }) { _, entry ->
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(entry.archivePath, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                        Text(
                            "→ ${entry.projectedDestination} (${Formatter.formatFileSize(context, entry.uncompressedBytes)})" + if (entry.encrypted) " [MÃ HÓA]" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (entry.encrypted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroAvatarThumb(heroName: String, heroId: Int, imageModel: Any?, size: Dp) {
    val context = LocalContext.current
    val (bgStart, bgEnd) = remember(heroId) { heroPalette(heroId) }
    val initials = remember(heroName) {
        heroName.split(' ', '\'').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifBlank { heroId.toString().takeLast(2) }
    }
    Box(
        modifier = Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(listOf(bgStart, bgEnd))),
        contentAlignment = Alignment.Center,
    ) {
        Text(initials, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White)
        if (imageModel != null) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(imageModel).crossfade(true).build(),
                contentDescription = heroName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun SkinVisualCard(
    visual: ResolvedSkinVisual,
    isBase: Boolean,
    isQueued: Boolean,
    canQueue: Boolean,
    canInspect: Boolean = false,
    onToggle: () -> Unit,
    onInspect: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val (bgStart, bgEnd) = remember(visual.skinId) { heroPalette(visual.skinId) }
    Surface(
        color = if (isQueued) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier,
    ) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(1.5f).background(Brush.linearGradient(listOf(bgStart, bgEnd)))) {
                if (visual.imageModel != null) {
                    AsyncImage(
                        model = ImageRequest.Builder(context).data(visual.imageModel).crossfade(true).build(),
                        contentDescription = "${visual.heroName} ${visual.skinName}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)))))
                Surface(color = Color.Black.copy(alpha = 0.58f), shape = RoundedCornerShape(6.dp), modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)) {
                    Text("#${visual.skinId}", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = Color.White, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                }
                if (isBase) {
                    Surface(color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f), shape = RoundedCornerShape(6.dp), modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                        Text("Gốc", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                } else if (isQueued) {
                    Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(6.dp), modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                        Text("Đã chọn ✓", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                }
            }
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(visual.skinName, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!isBase && canQueue) {
                        FilledTonalButton(
                            onClick = onToggle,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            modifier = Modifier.weight(1f).height(34.dp),
                        ) {
                            Text(if (isQueued) "Bỏ" else "+ Mod", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                    if (canInspect) {
                        OutlinedButton(
                            onClick = onInspect,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            modifier = Modifier.weight(1f).height(34.dp),
                        ) {
                            Text("Soi tệp", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    } else if (isBase) {
                        Spacer(Modifier.height(34.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SkinResourceProfileDialog(
    profile: SkinResourceProfile,
    busy: Boolean,
    onDismiss: () -> Unit,
    onExportRaw: () -> Unit,
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${profile.heroName} — ${profile.skinName}", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Skin #${profile.skinId} · Index ${profile.skinIndex}" +
                        (profile.msesPicId?.let { " · Pic $it" } ?: ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "Tệp nguồn sẵn có: ${profile.presentFileCount}/${profile.backingFiles.size}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                        profile.actorInfoMatchedElement?.let {
                            Text("ActorInfo: $it", style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            "AssetRef: ${profile.assetRefSkinPaths.size} đường dẫn riêng / ${profile.assetRefAllPaths.size} tổng",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "Actions: ${profile.actionXmlCount} XML đọc được · ${profile.actionProtectedCount} bảo vệ (22 4A 67) · ${profile.actionSoundEvents.size} sự kiện âm thanh",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }

                if (profile.warnings.isNotEmpty()) {
                    profile.warnings.forEach { w ->
                        Text("⚠ $w", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }

                Text("Danh sách tệp tài nguyên (${profile.presentFileCount} có mặt)", style = MaterialTheme.typography.labelLarge)
                profile.backingFiles.forEach { f ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                f.relativePath,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${f.category} · ${if (f.present) Formatter.formatFileSize(context, f.sizeBytes.toLong()) else "Thiếu"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (f.present) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                            )
                        }
                        Text(
                            if (f.present) "✓" else "✗",
                            color = if (f.present) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                if (profile.actorInfoLodPaths.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Model / Lobby LOD trong ActorInfo (${profile.actorInfoLodPaths.size})", style = MaterialTheme.typography.labelLarge)
                    profile.actorInfoLodPaths.take(12).forEach { p ->
                        Text("• $p", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    }
                }

                if (profile.assetRefSkinPaths.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Prefab / Hiệu ứng riêng của skin (${profile.assetRefSkinPaths.size})", style = MaterialTheme.typography.labelLarge)
                    profile.assetRefSkinPaths.take(15).forEach { p ->
                        Text("• $p", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    }
                }

                if (profile.soundDatabinHints.isNotEmpty() || profile.actionSoundEvents.isNotEmpty()) {
                    HorizontalDivider()
                    Text(
                        "Âm thanh & Giọng nói (${profile.soundDatabinHints.size} Databin · ${profile.actionSoundEvents.size} Wwise)",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    (profile.soundDatabinHints.take(8) + profile.actionSoundEvents.take(8)).forEach { s ->
                        Text("• $s", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Đóng") }
        },
        confirmButton = {
            Button(onClick = onExportRaw, enabled = !busy) {
                Text("Xuất tệp gốc (.zip)")
            }
        },
    )
}

private fun heroPalette(seed: Int): Pair<Color, Color> {
    val palettes = listOf(
        Color(0xFF1D4ED8) to Color(0xFF0F172A),
        Color(0xFF7C3AED) to Color(0xFF1E1B4B),
        Color(0xFF0F766E) to Color(0xFF042F2E),
        Color(0xFFB45309) to Color(0xFF451A03),
        Color(0xFFBE123C) to Color(0xFF4C0519),
        Color(0xFF0369A1) to Color(0xFF082F49),
        Color(0xFF4338CA) to Color(0xFF1E1B4B),
        Color(0xFF047857) to Color(0xFF064E3B),
    )
    return palettes[abs(seed) % palettes.size]
}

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

private fun openSeekableChannel(context: Context, uri: Uri): Pair<Closeable, SeekableByteChannel>? {
    val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull() ?: return null
    val fis = runCatching { FileInputStream(pfd.fileDescriptor) }.getOrElse {
        runCatching { pfd.close() }
        return null
    }
    val handle = Closeable {
        runCatching { fis.close() }
        runCatching { pfd.close() }
    }
    return handle to fis.channel
}

private fun displayNameFor(context: Context, uri: Uri): String {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) return c.getString(0)
    }
    return uri.lastPathSegment ?: "selected-file"
}

private suspend fun readUriBounded(context: Context, uri: Uri, maxBytes: Int = 32 * 1024 * 1024): ByteArray =
    withContext(Dispatchers.IO) {
        val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("Không mở được tệp đã chọn")
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) throw IOException("Tệp vượt quá giới hạn ${maxBytes / (1024 * 1024)} MiB")
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }

private suspend fun scanSafTree(
    context: Context,
    treeUri: Uri,
    rootDocId: String,
    maxDepth: Int = 6,
    maxEntries: Int = 10_000,
    strict: Boolean = false,
): Map<String, Uri> = withContext(Dispatchers.IO) {
    val result = LinkedHashMap<String, Uri>()
    val projection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
    )
    var visited = 0
    fun walk(parentDocId: String, prefix: String, depth: Int) {
        if (depth > maxDepth || visited >= maxEntries) {
            check(!strict) { "Vượt giới hạn thư mục overlay." }
            return
        }
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val rows = context.contentResolver.query(childrenUri, projection, null, null, null)
        check(rows != null || !strict) { "Không liệt kê được thư mục overlay." }
        rows?.use { cursor ->
            while (cursor.moveToNext()) {
                if (visited >= maxEntries) {
                    check(!strict) { "Vượt giới hạn số tệp overlay." }
                    break
                }
                visited++
                val docId = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                val mime = cursor.getString(2) ?: ""
                val rel = if (prefix.isEmpty()) name else "$prefix/$name"
                if (strict) require('/' !in name && ModPackagePaths.isSafeRelativePath(rel)) { "Tên overlay không hợp lệ: $name" }
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    walk(docId, rel, depth + 1)
                } else {
                    result[rel] = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                }
            }
        }
    }
    walk(rootDocId, "", 0)
    result
}

private fun requireSharedStudioTree(uri: Uri): String {
    require(uri.authority == "com.android.externalstorage.documents" && DocumentsContract.isTreeUri(uri)) {
        "Chọn thư mục trong bộ nhớ chia sẻ của thiết bị."
    }
    val id = DocumentsContract.getTreeDocumentId(uri)
    val path = id.substringAfter(':', "")
    require(path.split('/').all { it.isNotEmpty() && it != "." && it != ".." && '\\' !in it && '\u0000' !in it } &&
        !path.substringBefore('/').equals("Android", true)) {
        "Hãy chọn thư mục con trong Download hoặc Documents."
    }
    return id
}

private fun exportStudioBundle(context: Context, tree: Uri, result: StudioBuildResult): String {
    val parent = DocumentsContract.buildDocumentUriUsingTree(tree, requireSharedStudioTree(tree))
    val resolver = context.contentResolver
    val label = "LunarMod-${UUID.randomUUID().toString().take(8)}"
    val folder = checkNotNull(DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, label))
    try {
        for (pack in listOf(result.builtPackage) + result.restorePackages) {
            val uri = checkNotNull(DocumentsContract.createDocument(resolver, folder, "application/zip", pack.outputZip.fileName.toString()))
            check(displayNameFor(context, uri) == pack.outputZip.fileName.toString()) { "Tên tệp ZIP xuất ra đã thay đổi." }
            writeVerifiedZip(context, uri, pack.outputZip, pack.archiveBytes, pack.archiveSha256)
        }
        for ((name, json) in listOf(StudioCatalog.FILE_NAME to result.catalogJson, "dependency-evidence.json" to result.generation.encode())) {
            val uri = checkNotNull(DocumentsContract.createDocument(resolver, folder, "application/json", name))
            check(displayNameFor(context, uri) == name) { "Tên tệp JSON xuất ra đã thay đổi." }
            val bytes = json.encodeToByteArray()
            checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
            val readback = ByteArrayOutputStream(bytes.size)
            checkNotNull(resolver.openInputStream(uri)).use { VerifiedModPayload.copyBounded(it, readback, bytes.size.toLong()) }
            check(bytes.contentEquals(readback.toByteArray())) { "Nội dung tệp JSON xuất ra không khớp." }
        }
        return displayNameFor(context, folder)
    } catch (failure: Exception) {
        runCatching { DocumentsContract.deleteDocument(resolver, folder) }
        throw failure
    }
}

private fun writeVerifiedZip(context: Context, uri: Uri, source: java.nio.file.Path, size: Long, sha256: String) {
    val resolver = context.contentResolver
    Files.newInputStream(source).use { input ->
        checkNotNull(resolver.openOutputStream(uri, "wt")).use { VerifiedModPayload.copyBounded(input, it, size) }
    }
    val digest = MessageDigest.getInstance("SHA-256")
    checkNotNull(resolver.openInputStream(uri)).use { input ->
        val buffer = ByteArray(32 * 1024)
        var bytes = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            bytes += n
            check(bytes <= size) { "Tệp xuất không đúng dung lượng." }
            digest.update(buffer, 0, n)
        }
        check(bytes == size && digest.digest().joinToString("") { "%02x".format(it) } == sha256) {
            "SHA-256 của ZIP xuất không khớp."
        }
    }
}
