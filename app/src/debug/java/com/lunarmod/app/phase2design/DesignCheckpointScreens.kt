package com.lunarmod.app.phase2design

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lunarmod.app.R
import java.text.Normalizer
import java.util.Locale

private val DesignNavy = Color(0xFF07111D)
private val DesignSurface = Color(0xFF101C2A)
private val DesignRaised = Color(0xFF172638)
private val DesignAccent = Color(0xFF49D7B5)
private val DesignMuted = Color(0xFF9AAABD)
private val DesignLine = Color(0xFF293B50)
private val LocalPortraitSheet = staticCompositionLocalOf<ImageBitmap?> { null }
private val LocalSkinVariantSheet = staticCompositionLocalOf<ImageBitmap?> { null }

@Composable
internal fun Phase2DesignTheme(content: @Composable () -> Unit) {
    val colors = darkColorScheme(
        primary = DesignAccent,
        onPrimary = Color(0xFF06211C),
        primaryContainer = Color(0xFF14443D),
        onPrimaryContainer = Color(0xFFB9F5E7),
        secondary = Color(0xFFAAC0D0),
        onSecondary = Color(0xFF152331),
        background = DesignNavy,
        onBackground = Color(0xFFF1F5F8),
        surface = DesignSurface,
        onSurface = Color(0xFFF1F5F8),
        surfaceVariant = DesignRaised,
        onSurfaceVariant = DesignMuted,
        surfaceContainer = DesignRaised,
        outline = DesignLine,
        error = Color(0xFFFFAFA8),
        errorContainer = Color(0xFF502623),
        onErrorContainer = Color(0xFFFFDAD6),
    )
    MaterialTheme(colorScheme = colors, content = content)
}

private enum class DesignScreen { HOME, HEROES, SKINS, DETAIL, SELECTED }

private data class DemoHero(
    val id: String,
    val name: String,
    val role: String,
    val portrait: Int,
    val aliases: List<String>,
)

private data class DemoSkin(
    val id: String,
    val heroId: String,
    val name: String,
    val sampleTier: String,
    val accent: Color,
    val packageLabel: String,
    val previewVariant: Int? = null,
)

private val demoHeroes = listOf(
    DemoHero("hao-lam", "Hạo Lam", "Xạ thủ", 0, listOf("Hao Lam", "Hạo Lâm")),
    DemoHero("ky-son", "Kỳ Sơn", "Đỡ đòn", 1, listOf("Ky Son", "Kỳ Sơn")),
    DemoHero("tich-duong", "Tịch Dương", "Sát thủ", 2, listOf("Tich Duong")),
    DemoHero("lam-thu", "Lam Thư", "Pháp sư", 3, listOf("Lam Thu")),
    DemoHero("moc-chi", "Mộc Chi", "Trợ thủ", 4, listOf("Moc Chi")),
    DemoHero("van-hao", "Vân Hạo", "Đấu sĩ", 5, listOf("Van Hao")),
)

private val demoSkins = listOf(
    DemoSkin("hao-lam-wind", "hao-lam", "Gió Rạng", "Bậc mẫu 01", Color(0xFF42CBB4), "Chưa nối", 0),
    DemoSkin("hao-lam-blue", "hao-lam", "Vệt Lam", "Bậc mẫu 02", Color(0xFF5E9ED7), "Chưa nối", 1),
    DemoSkin("hao-lam-dawn", "hao-lam", "Bình Minh", "Bậc mẫu 03", Color(0xFFC5A36B), "Chưa nối", 2),
    DemoSkin("hao-lam-night", "hao-lam", "Đêm Rừng", "Bậc mẫu 04", Color(0xFF8C84CE), "Chưa nối", 3),
    DemoSkin("ky-son-stone", "ky-son", "Thạch Vệ", "Bậc mẫu 01", Color(0xFFC39A69), "Chưa nối"),
    DemoSkin("ky-son-forge", "ky-son", "Lò Rèn", "Bậc mẫu 02", Color(0xFFCC785F), "Chưa nối"),
    DemoSkin("ky-son-iron", "ky-son", "Thiết Giáp", "Bậc mẫu 03", Color(0xFF7895A9), "Chưa nối"),
    DemoSkin("ky-son-dusk", "ky-son", "Hoàng Hôn", "Bậc mẫu 04", Color(0xFF9784C9), "Chưa nối"),
    DemoSkin("tich-duong-amber", "tich-duong", "Cát Hổ Phách", "Bậc mẫu 01", Color(0xFFD09A4A), "Chưa nối"),
    DemoSkin("tich-duong-veil", "tich-duong", "Màn Sương", "Bậc mẫu 02", Color(0xFF6D90B8), "Chưa nối"),
    DemoSkin("tich-duong-ember", "tich-duong", "Tàn Lửa", "Bậc mẫu 03", Color(0xFFC76562), "Chưa nối"),
    DemoSkin("tich-duong-moon", "tich-duong", "Trăng Non", "Bậc mẫu 04", Color(0xFF9B90CB), "Chưa nối"),
    DemoSkin("lam-thu-tide", "lam-thu", "Triều Xanh", "Bậc mẫu 01", Color(0xFF4CAFC0), "Chưa nối"),
    DemoSkin("lam-thu-rain", "lam-thu", "Mưa Nhẹ", "Bậc mẫu 02", Color(0xFF658FC4), "Chưa nối"),
    DemoSkin("lam-thu-cloud", "lam-thu", "Mây Ngà", "Bậc mẫu 03", Color(0xFFC5B88C), "Chưa nối"),
    DemoSkin("lam-thu-deep", "lam-thu", "Lam Thẳm", "Bậc mẫu 04", Color(0xFF766BB7), "Chưa nối"),
    DemoSkin("moc-chi-leaf", "moc-chi", "Lá Non", "Bậc mẫu 01", Color(0xFF65A66F), "Chưa nối"),
    DemoSkin("moc-chi-mist", "moc-chi", "Vườn Sương", "Bậc mẫu 02", Color(0xFF71AFA6), "Chưa nối"),
    DemoSkin("moc-chi-petal", "moc-chi", "Cánh Hoa", "Bậc mẫu 03", Color(0xFFC77D9C), "Chưa nối"),
    DemoSkin("moc-chi-sun", "moc-chi", "Nắng Mềm", "Bậc mẫu 04", Color(0xFFD1AA69), "Chưa nối"),
    DemoSkin("van-hao-guard", "van-hao", "Hộ Vệ", "Bậc mẫu 01", Color(0xFF728EAA), "Chưa nối"),
    DemoSkin("van-hao-storm", "van-hao", "Giông Tố", "Bậc mẫu 02", Color(0xFF5B9DB1), "Chưa nối"),
    DemoSkin("van-hao-ridge", "van-hao", "Sườn Núi", "Bậc mẫu 03", Color(0xFFAD9068), "Chưa nối"),
    DemoSkin("van-hao-glow", "van-hao", "Ánh Ngọc", "Bậc mẫu 04", Color(0xFF70B99C), "Chưa nối"),
)

private val roleFilters = listOf("Tất cả", "Đấu sĩ", "Xạ thủ", "Pháp sư", "Trợ thủ", "Đỡ đòn", "Sát thủ")
private val initialSelections = listOf("hao-lam-wind", "moc-chi-mist")

@Composable
internal fun DesignCheckpointApp(initialScreen: String? = null) {
    val start = when (initialScreen?.lowercase(Locale.ROOT)) {
        "catalog", "heroes" -> DesignScreen.HEROES
        "skins" -> DesignScreen.SKINS
        "detail" -> DesignScreen.DETAIL
        "selected" -> DesignScreen.SELECTED
        else -> DesignScreen.HOME
    }
    val context = LocalContext.current
    val portraitSheet = remember {
        runCatching {
            context.assets.open("phase2/hero-portraits.png").use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
        }.getOrNull()
    }
    val skinVariantSheet = remember {
        runCatching {
            context.assets.open("phase2/hero-skin-variants.png").use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
        }.getOrNull()
    }
    var screen by remember { mutableStateOf(start) }
    var selectedHeroId by remember { mutableStateOf("hao-lam") }
    var selectedSkinId by remember { mutableStateOf("hao-lam-wind") }
    val selectedSkins = remember { mutableStateListOf(*initialSelections.toTypedArray()) }
    val favorites = remember { mutableStateListOf<String>() }

    val selectedHero = demoHeroes.firstOrNull { it.id == selectedHeroId } ?: demoHeroes.first()
    val selectedSkin = demoSkins.firstOrNull { it.id == selectedSkinId }
        ?: demoSkins.first { it.heroId == selectedHeroId }
    val navigateToHero: (String) -> Unit = { heroId ->
        selectedHeroId = heroId
        screen = DesignScreen.SKINS
    }
    val openSkin: (String) -> Unit = { skinId ->
        selectedSkinId = skinId
        screen = DesignScreen.DETAIL
    }
    val setSelection: (String) -> Unit = { skinId ->
        val skin = demoSkins.first { it.id == skinId }
        selectedSkins.removeAll { current -> demoSkins.first { it.id == current }.heroId == skin.heroId }
        selectedSkins.add(skinId)
        selectedHeroId = skin.heroId
        selectedSkinId = skinId
        screen = DesignScreen.SKINS
    }

    val title = when (screen) {
        DesignScreen.HOME -> "LunarMod"
        DesignScreen.HEROES -> "Chọn tướng"
        DesignScreen.SKINS -> selectedHero.name
        DesignScreen.DETAIL -> selectedSkin.name
        DesignScreen.SELECTED -> "Skin đã chọn"
    }
    val onBack: (() -> Unit)? = when (screen) {
        DesignScreen.SKINS -> ({ screen = DesignScreen.HEROES })
        DesignScreen.DETAIL -> ({ screen = DesignScreen.SKINS })
        else -> null
    }

    CompositionLocalProvider(
        LocalPortraitSheet provides portraitSheet,
        LocalSkinVariantSheet provides skinVariantSheet,
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = { DesignTopBar(title = title, onBack = onBack) },
            bottomBar = {
                if (screen in setOf(DesignScreen.HOME, DesignScreen.HEROES, DesignScreen.SELECTED)) {
                    DesignBottomBar(screen = screen, onNavigate = { screen = it })
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (screen) {
                    DesignScreen.HOME -> HomePrototype(
                        selectedCount = selectedSkins.size,
                        onBrowse = { screen = DesignScreen.HEROES },
                        onSelected = { screen = DesignScreen.SELECTED },
                    )
                    DesignScreen.HEROES -> HeroCatalogPrototype(
                        favorites = favorites,
                        onToggleFavorite = { id -> if (id in favorites) favorites.remove(id) else favorites.add(id) },
                        onSelectHero = navigateToHero,
                    )
                    DesignScreen.SKINS -> HeroSkinsPrototype(
                        hero = selectedHero,
                        skins = demoSkins.filter { it.heroId == selectedHero.id },
                        selectedSkinId = selectedSkins.firstOrNull { selectedId ->
                            demoSkins.first { it.id == selectedId }.heroId == selectedHero.id
                        },
                        onOpenSkin = openSkin,
                    )
                    DesignScreen.DETAIL -> SkinDetailPrototype(
                        hero = selectedHero,
                        skin = selectedSkin,
                        selected = selectedSkin.id in selectedSkins,
                        onSelect = { setSelection(selectedSkin.id) },
                        onBackToSkins = { screen = DesignScreen.SKINS },
                    )
                    DesignScreen.SELECTED -> SelectedSkinsPrototype(
                        skins = selectedSkins.mapNotNull { id -> demoSkins.firstOrNull { it.id == id } },
                        onOpenSkin = openSkin,
                        onChange = { heroId ->
                            selectedHeroId = heroId
                            screen = DesignScreen.SKINS
                        },
                        onRemove = { selectedSkins.remove(it) },
                        onClear = { selectedSkins.clear() },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DesignTopBar(title: String, onBack: (() -> Unit)?) {
    TopAppBar(
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                if (onBack == null) Text("BẢN THIẾT KẾ", fontSize = 9.sp, color = DesignAccent, letterSpacing = 1.sp)
            }
        },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) { Text("‹", color = DesignAccent, fontSize = 30.sp, lineHeight = 30.sp) }
            } else {
                Box(
                    Modifier.padding(start = 16.dp, end = 10.dp).size(32.dp)
                        .clip(RoundedCornerShape(10.dp)).background(DesignAccent),
                    contentAlignment = Alignment.Center,
                ) { Text("LM", color = Color(0xFF06211C), fontSize = 11.sp, fontWeight = FontWeight.Bold) }
            }
        },
        actions = {
            Surface(color = Color(0xFF123A37), shape = RoundedCornerShape(30.dp), modifier = Modifier.padding(end = 14.dp)) {
                Text("MẪU", Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    fontSize = 10.sp, color = DesignAccent, fontWeight = FontWeight.Bold)
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = DesignNavy, titleContentColor = Color(0xFFF1F5F8)),
    )
}

@Composable
private fun DesignBottomBar(screen: DesignScreen, onNavigate: (DesignScreen) -> Unit) {
    NavigationBar(containerColor = DesignSurface, tonalElevation = 0.dp) {
        val destinations = listOf(
            Triple(DesignScreen.HOME, "Trang chủ", R.drawable.ic_home),
            Triple(DesignScreen.HEROES, "Tướng", R.drawable.ic_catalog),
            Triple(DesignScreen.SELECTED, "Đã chọn", R.drawable.ic_library),
        )
        destinations.forEach { (destination, label, icon) ->
            NavigationBarItem(
                selected = screen == destination,
                onClick = { onNavigate(destination) },
                icon = { Icon(painterResource(icon), contentDescription = null) },
                label = { Text(label, fontSize = 10.sp, maxLines = 1) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = DesignAccent,
                    selectedTextColor = DesignAccent,
                    indicatorColor = Color(0xFF153D39),
                    unselectedIconColor = DesignMuted,
                    unselectedTextColor = DesignMuted,
                ),
            )
        }
    }
}

@Composable
private fun HomePrototype(selectedCount: Int, onBrowse: () -> Unit, onSelected: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("CÔNG CỤ SKIN THEO TƯỚNG", color = DesignAccent, fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold)
            Text("Chọn nhanh, quản lý gọn", fontSize = 23.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp)
            Text("Bộ nhân vật MOBA hư cấu do LunarMod tạo.", color = DesignMuted, fontSize = 13.sp)
        }

        Card(colors = CardDefaults.cardColors(containerColor = DesignSurface), shape = RoundedCornerShape(16.dp)) {
            Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                SummaryValue("06", "tướng mẫu")
                SummaryValue("24", "skin mẫu")
                SummaryValue("0", "đã áp dụng")
            }
        }

        Card(
            onClick = onBrowse,
            colors = CardDefaults.cardColors(containerColor = Color(0xFF132B38)),
            shape = RoundedCornerShape(17.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HeroArtwork(0, Modifier.size(width = 64.dp, height = 78.dp).clip(RoundedCornerShape(11.dp)), "Hạo Lam")
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Duyệt theo tướng", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("Vai trò, chân dung và skin mẫu", fontSize = 12.sp, color = DesignMuted)
                    Text("MỞ DANH SÁCH  →", fontSize = 10.sp, color = DesignAccent, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
                }
            }
        }

        Text("Lối tắt", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickAction("Skin đã chọn", "$selectedCount trong phiên mẫu", onSelected, Modifier.weight(1f))
                QuickAction("Bộ sưu tập", "Chưa có màn hình mẫu", null, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickAction("Khôi phục", "Chưa có tệp áp dụng", null, Modifier.weight(1f))
                QuickAction("Trợ giúp", "Chưa có luồng hỗ trợ", null, Modifier.weight(1f))
            }
        }

        Surface(color = DesignRaised, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Chỉ trong LunarMod", color = DesignAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Prototype này chưa kết nối với Liên Quân Mobile hay dữ liệu game. Lựa chọn chỉ tồn tại trong phiên xem trước.",
                    color = DesignMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
        }
        Text("Các mục chưa khả dụng được làm mờ trong prototype.", color = DesignMuted, fontSize = 11.sp)
    }
}

@Composable
private fun SummaryValue(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = DesignAccent)
        Text(label, fontSize = 10.sp, color = DesignMuted)
    }
}

@Composable
private fun QuickAction(title: String, value: String, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    Card(
        onClick = onClick ?: {},
        enabled = onClick != null,
        modifier = modifier.heightIn(min = 82.dp),
        colors = CardDefaults.cardColors(containerColor = DesignSurface, disabledContainerColor = DesignSurface),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(value, fontSize = 10.sp, color = if (onClick == null) DesignMuted else DesignAccent)
        }
    }
}

@Composable
private fun HeroCatalogPrototype(
    favorites: List<String>,
    onToggleFavorite: (String) -> Unit,
    onSelectHero: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("Tất cả") }
    val filtered = remember(query, role) {
        val needle = normalize(query.trim())
        demoHeroes.filter { hero ->
            (role == "Tất cả" || hero.role == role) &&
                normalize((listOf(hero.name) + hero.aliases + hero.role).joinToString(" ")).contains(needle)
        }
    }
    Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("phase2-search"),
            placeholder = { Text("Tìm tướng", fontSize = 13.sp) },
            leadingIcon = { Text("⌕", fontSize = 22.sp, color = DesignMuted) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            shape = RoundedCornerShape(13.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = DesignAccent,
                unfocusedBorderColor = DesignLine,
                focusedContainerColor = DesignSurface,
                unfocusedContainerColor = DesignSurface,
            ),
        )
        Text("Lọc vai trò", Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp), fontSize = 11.sp, color = DesignMuted)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            items(roleFilters) { item ->
                FilterChip(
                    selected = role == item,
                    onClick = { role = item },
                    label = { Text(item, fontSize = 11.sp) },
                    shape = RoundedCornerShape(30.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFF153D39),
                        selectedLabelColor = DesignAccent,
                    ),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Tất cả tướng", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(filtered.size.toString() + " tướng", fontSize = 11.sp, color = DesignMuted)
        }
        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Không tìm thấy tướng", color = DesignMuted)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 82.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 3.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(filtered, key = { it.id }) { hero ->
                    HeroCard(
                        hero = hero,
                        favorite = hero.id in favorites,
                        onClick = { onSelectHero(hero.id) },
                        onFavorite = { onToggleFavorite(hero.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroCard(hero: DemoHero, favorite: Boolean, onClick: () -> Unit, onFavorite: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().testTag("hero-" + hero.id),
        colors = CardDefaults.cardColors(containerColor = DesignSurface),
        shape = RoundedCornerShape(13.dp),
    ) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(0.79f)) {
                HeroArtwork(hero.portrait, Modifier.fillMaxSize(), hero.name)
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(46.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEE07111D)))),
                )
                Text(
                    if (favorite) "♥" else "♡",
                    Modifier.align(Alignment.TopEnd).padding(5.dp).size(22.dp)
                        .clip(CircleShape).background(Color(0x9907111D)).clickable(onClick = onFavorite),
                    color = if (favorite) DesignAccent else Color.White,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
                Text(
                    hero.name,
                    Modifier.align(Alignment.BottomStart).padding(horizontal = 7.dp, vertical = 6.dp).fillMaxWidth(),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 7.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(hero.role, fontSize = 9.sp, color = DesignMuted, maxLines = 1, overflow = TextOverflow.Clip)
                Text("4 skin", fontSize = 9.sp, color = DesignAccent, maxLines = 1)
            }
        }
    }
}

@Composable
private fun HeroSkinsPrototype(
    hero: DemoHero,
    skins: List<DemoSkin>,
    selectedSkinId: String?,
    onOpenSkin: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HeroArtwork(hero.portrait, Modifier.size(width = 46.dp, height = 58.dp).clip(RoundedCornerShape(10.dp)), hero.name)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(hero.role + " · " + skins.size + " skin mẫu", fontSize = 12.sp, color = DesignMuted)
                Text("Chọn skin để xem chi tiết", fontSize = 11.sp, color = DesignAccent)
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            items(skins, key = { it.id }) { skin ->
                SkinCard(skin, hero, selected = skin.id == selectedSkinId, onClick = { onOpenSkin(skin.id) })
            }
        }
        PrototypeFootnote("Bậc và gói trong màn hình này là dữ liệu minh họa.")
    }
}

@Composable
private fun SkinCard(skin: DemoSkin, hero: DemoHero, selected: Boolean, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = DesignSurface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().testTag("skin-" + skin.id),
    ) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(0.90f)) {
                SkinArtwork(skin, hero, Modifier.fillMaxSize(), hero.name + " — " + skin.name)
                Surface(
                    color = if (selected) Color(0xFF153D39) else Color(0xDD101C2A),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.align(Alignment.TopStart).padding(7.dp),
                ) {
                    Text(
                        if (selected) "ĐANG CHỌN" else skin.sampleTier.uppercase(Locale.ROOT),
                        Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                        color = if (selected) DesignAccent else Color.White,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
                Text(
                    skin.name,
                    Modifier.align(Alignment.BottomStart).fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xF007111D))))
                        .padding(horizontal = 9.dp, vertical = 8.dp),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Skin mẫu", fontSize = 10.sp, color = DesignMuted)
                Text("Chi tiết  ›", fontSize = 10.sp, color = DesignAccent)
            }
        }
    }
}

@Composable
private fun SkinDetailPrototype(
    hero: DemoHero,
    skin: DemoSkin,
    selected: Boolean,
    onSelect: () -> Unit,
    onBackToSkins: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 270.dp)) {
            SkinArtwork(skin, hero, Modifier.fillMaxSize().clip(RoundedCornerShape(17.dp)), hero.name + " — " + skin.name)
            Surface(
                color = Color(0xDD07111D),
                shape = RoundedCornerShape(9.dp),
                modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
            ) {
                Text("ẢNH NHÂN VẬT MẪU", Modifier.padding(horizontal = 9.dp, vertical = 6.dp), color = DesignAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(hero.name, color = DesignAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(skin.name, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(hero.role + "  ·  " + skin.sampleTier, color = DesignMuted, fontSize = 12.sp)
        }
        HorizontalDivider(color = DesignLine)
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("Trạng thái mẫu", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            DetailStatus("Lựa chọn", if (selected) "Đang chọn trong prototype" else "Chưa chọn")
            DetailStatus("Gói synthetic", skin.packageLabel)
            DetailStatus("Áp dụng cục bộ", "Chưa áp dụng")
        }
        Button(
            onClick = onSelect,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("phase2-select-skin"),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (selected) Color(0xFF153D39) else DesignAccent,
                contentColor = if (selected) DesignAccent else Color(0xFF06211C),
            ),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(if (selected) "Đang chọn · chọn lại" else "Chọn skin cho tướng", fontWeight = FontWeight.Bold)
        }
        TextButton(onClick = onBackToSkins, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Xem các skin khác", color = DesignMuted)
        }
        PrototypeFootnote("Prototype tĩnh: lựa chọn chỉ tồn tại trong phiên này; chưa kết nối Room hoặc Asset Engine.")
    }
}

@Composable
private fun DetailStatus(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = DesignMuted, fontSize = 11.sp)
        Text(value, color = Color(0xFFE3EAF1), fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SelectedSkinsPrototype(
    skins: List<DemoSkin>,
    onOpenSkin: (String) -> Unit,
    onChange: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
) {
    var confirmClear by remember { mutableStateOf(false) }
    val grouped = skins.groupBy { it.heroId }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(skins.size.toString() + " lựa chọn mẫu", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("Lựa chọn không đồng nghĩa với đã áp dụng.", color = DesignMuted, fontSize = 11.sp)
            }
            TextButton(onClick = { confirmClear = true }, enabled = skins.isNotEmpty()) {
                Text("Xóa tất cả", color = if (skins.isEmpty()) DesignMuted else DesignAccent, fontSize = 11.sp)
            }
        }
        if (skins.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Chưa chọn skin nào", fontWeight = FontWeight.SemiBold)
                    Text("Mở Danh sách tướng để chọn mẫu.", color = DesignMuted, fontSize = 12.sp)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                grouped.forEach { (heroId, heroSkins) ->
                    val hero = demoHeroes.first { it.id == heroId }
                    item(key = "header-" + heroId) {
                        Text(hero.name, Modifier.padding(top = 3.dp), fontSize = 12.sp, color = DesignAccent, fontWeight = FontWeight.Bold)
                    }
                    items(heroSkins, key = { it.id }) { skin ->
                        SelectedSkinCard(
                            skin = skin,
                            hero = hero,
                            onOpen = { onOpenSkin(skin.id) },
                            onChange = { onChange(hero.id) },
                            onRemove = { onRemove(skin.id) },
                        )
                    }
                }
            }
        }
        PrototypeFootnote("Chưa có tài nguyên được áp dụng trong LunarMod. Không có thao tác nào tác động tới game.")
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Xóa lựa chọn mẫu?") },
            text = { Text("Chỉ xóa trạng thái xem trước trong phiên này.") },
            confirmButton = {
                TextButton(onClick = { onClear(); confirmClear = false }) { Text("Xóa", color = DesignAccent) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Giữ lại", color = DesignMuted) }
            },
            containerColor = DesignSurface,
        )
    }
}

@Composable
private fun SelectedSkinCard(
    skin: DemoSkin,
    hero: DemoHero,
    onOpen: () -> Unit,
    onChange: () -> Unit,
    onRemove: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = DesignSurface), shape = RoundedCornerShape(13.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(9.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SkinArtwork(skin, hero, Modifier.size(width = 66.dp, height = 88.dp).clip(RoundedCornerShape(9.dp)), hero.name + " — " + skin.name)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(skin.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("ĐÃ CHỌN · PHIÊN MẪU", color = DesignAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Text("Cục bộ: chưa áp dụng", color = DesignMuted, fontSize = 10.sp)
                Text("Gói: chưa nối", color = DesignMuted, fontSize = 10.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    TextButton(onClick = onOpen, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp)) { Text("Chi tiết", fontSize = 10.sp) }
                    TextButton(onClick = onChange, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp)) { Text("Đổi", fontSize = 10.sp) }
                    TextButton(onClick = onRemove, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp)) { Text("Bỏ chọn", fontSize = 10.sp, color = DesignMuted) }
                }
            }
        }
    }
}

@Composable
private fun PrototypeFootnote(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(vertical = 7.dp), color = DesignMuted, fontSize = 10.sp, lineHeight = 14.sp)
}

@Composable
private fun HeroArtwork(index: Int, modifier: Modifier, description: String, accent: Color = DesignAccent) {
    val bitmap = LocalPortraitSheet.current
    Box(modifier.background(Color(0xFF142236))) {
        if (bitmap != null) {
            val column = index % 3
            val row = index / 3
            val left = column * 512 + 2
            val top = row * 512 + 2
            Image(
                painter = BitmapPainter(bitmap, srcOffset = IntOffset(left, top), srcSize = IntSize(508, 508)),
                contentDescription = description,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(DesignRaised, DesignNavy))),
                contentAlignment = Alignment.Center) {
                Text(description.take(1), fontSize = 34.sp, color = accent, fontWeight = FontWeight.Bold)
            }
        }
        Box(Modifier.fillMaxSize().background(accent.copy(alpha = 0.16f)))
    }
}

@Composable
private fun SkinArtwork(skin: DemoSkin, hero: DemoHero, modifier: Modifier, description: String) {
    val sheet = LocalSkinVariantSheet.current
    val variant = skin.previewVariant
    if (hero.id == "hao-lam" && variant != null && sheet != null) {
        val column = variant % 2
        val row = variant / 2
        val left = column * 627 + 2
        val top = row * 627 + 2
        Box(modifier.background(Color(0xFF142236))) {
            Image(
                painter = BitmapPainter(sheet, srcOffset = IntOffset(left, top), srcSize = IntSize(621, 621)),
                contentDescription = description,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(Modifier.fillMaxSize().background(skin.accent.copy(alpha = 0.08f)))
        }
    } else {
        HeroArtwork(hero.portrait, modifier, description, skin.accent)
    }
}

private fun normalize(value: String): String = Normalizer.normalize(
    value.lowercase(Locale.ROOT).replace('đ', 'd'),
    Normalizer.Form.NFD,
).replace(Regex("\\p{M}+"), "")

@Preview(name = "Phase 2 Home", showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun HomeDesignPreview() {
    Phase2DesignTheme { DesignCheckpointApp("home") }
}

@Preview(name = "Phase 2 Hero Catalog", showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun HeroCatalogDesignPreview() {
    Phase2DesignTheme { DesignCheckpointApp("catalog") }
}

@Preview(name = "Phase 2 Hero Skins", showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun HeroSkinsDesignPreview() {
    Phase2DesignTheme { DesignCheckpointApp("skins") }
}

@Preview(name = "Phase 2 Skin Detail", showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun SkinDetailDesignPreview() {
    Phase2DesignTheme { DesignCheckpointApp("detail") }
}

@Preview(name = "Phase 2 Selected Skins", showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun SelectedSkinsDesignPreview() {
    Phase2DesignTheme { DesignCheckpointApp("selected") }
}
