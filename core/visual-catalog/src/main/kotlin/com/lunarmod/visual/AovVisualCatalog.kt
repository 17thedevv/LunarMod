package com.lunarmod.visual

import com.lunarmod.resourcekit.HeroSkinRecord
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer

data class HeroDirectoryEntry(
    val heroId: Int,
    val displayName: String,
    val siteSlug: String,
)

data class OfficialHeroPreview(
    val slug: String,
    val displayName: String,
    val detailUrl: String,
    val portraitUrl: String,
)

data class OfficialSkinPreview(
    val orderIndex: Int,
    val displayName: String,
    val imageUrl: String,
    val badgeUrl: String?,
    val detectedSkinId: Int?,
)

data class ResolvedSkinVisual(
    val heroId: Int,
    val skinId: Int,
    val heroName: String,
    val skinName: String,
    val imageModel: Any?,
    val heroPortraitModel: Any?,
    val isExactSkinImage: Boolean,
)

/**
 * Pure factual ID -> Vietnamese hero name & official slug directory verified against
 * public lienquan.garena.vn pages and MSES v7 1.64.1 hero IDs. Contains zero third-party media.
 */
object AovHeroDirectory {
    val entries: Map<Int, HeroDirectoryEntry> = listOf(
        HeroDirectoryEntry(105, "Toro", "toro"),
        HeroDirectoryEntry(106, "Krixi", "krixi"),
        HeroDirectoryEntry(107, "Zephys", "zephys"),
        HeroDirectoryEntry(108, "Gildur", "gildur"),
        HeroDirectoryEntry(109, "Veera", "veera"),
        HeroDirectoryEntry(110, "Kahlii", "kahlii"),
        HeroDirectoryEntry(111, "Violet", "violet"),
        HeroDirectoryEntry(112, "Yorn", "yorn"),
        HeroDirectoryEntry(113, "Chaugnar", "chaugnar"),
        HeroDirectoryEntry(114, "Omega", "omega"),
        HeroDirectoryEntry(115, "Jinna", "jinna"),
        HeroDirectoryEntry(116, "Butterfly", "butterfly"),
        HeroDirectoryEntry(117, "Ormarr", "ormarr"),
        HeroDirectoryEntry(118, "Alice", "alice"),
        HeroDirectoryEntry(119, "Mganga", "mganga"),
        HeroDirectoryEntry(120, "Mina", "mina"),
        HeroDirectoryEntry(121, "Marja", "marja"),
        HeroDirectoryEntry(123, "Maloch", "maloch"),
        HeroDirectoryEntry(124, "Ignis", "ignis"),
        HeroDirectoryEntry(126, "Arduin", "arduin"),
        HeroDirectoryEntry(127, "Azzen'Ka", "azzenka"),
        HeroDirectoryEntry(128, "Lữ Bố", "lu-bo"),
        HeroDirectoryEntry(129, "Triệu Vân", "trieu-van"),
        HeroDirectoryEntry(130, "Airi", "airi"),
        HeroDirectoryEntry(131, "Murad", "murad"),
        HeroDirectoryEntry(132, "Hayate", "hayate"),
        HeroDirectoryEntry(133, "Valhein", "valhein"),
        HeroDirectoryEntry(134, "Skud", "skud"),
        HeroDirectoryEntry(135, "Thane", "thane"),
        HeroDirectoryEntry(136, "Ilumia", "ilumia"),
        HeroDirectoryEntry(137, "Paine", "paine"),
        HeroDirectoryEntry(139, "Kil'Groth", "kilgroth"),
        HeroDirectoryEntry(140, "Superman", "superman"),
        HeroDirectoryEntry(141, "Lauriel", "lauriel"),
        HeroDirectoryEntry(142, "Natalya", "natalya"),
        HeroDirectoryEntry(144, "Taara", "taara"),
        HeroDirectoryEntry(146, "Zill", "zill"),
        HeroDirectoryEntry(148, "Preyta", "preyta"),
        HeroDirectoryEntry(149, "Xeniel", "xeniel"),
        HeroDirectoryEntry(150, "Nakroth", "nakroth"),
        HeroDirectoryEntry(152, "Điêu Thuyền", "dieu-thuyen"),
        HeroDirectoryEntry(153, "Kaine", "kaine"),
        HeroDirectoryEntry(154, "Yena", "yena"),
        HeroDirectoryEntry(156, "Aleister", "aleister"),
        HeroDirectoryEntry(157, "Raz", "raz"),
        HeroDirectoryEntry(159, "Dolia", "dolia"),
        HeroDirectoryEntry(162, "Kriknak", "kriknak"),
        HeroDirectoryEntry(163, "Ryoma", "ryoma"),
        HeroDirectoryEntry(166, "Arthur", "arthur"),
        HeroDirectoryEntry(167, "Ngộ Không", "ngo-khong"),
        HeroDirectoryEntry(168, "Lumburr", "lumburr"),
        HeroDirectoryEntry(169, "Slimz", "slimz"),
        HeroDirectoryEntry(170, "Moren", "moren"),
        HeroDirectoryEntry(171, "Cresht", "cresht"),
        HeroDirectoryEntry(173, "Fennik", "fennik"),
        HeroDirectoryEntry(174, "Stuart", "stuart"),
        HeroDirectoryEntry(175, "Grakk", "grakk"),
        HeroDirectoryEntry(177, "Lindis", "lindis"),
        HeroDirectoryEntry(180, "Max", "max"),
        HeroDirectoryEntry(184, "Helen", "helen"),
        HeroDirectoryEntry(186, "TeeMee", "teemee"),
        HeroDirectoryEntry(187, "Arum", "arum"),
        HeroDirectoryEntry(189, "Krizzix", "krizzix"),
        HeroDirectoryEntry(190, "Tulen", "tulen"),
        HeroDirectoryEntry(191, "Rouie", "rouie"),
        HeroDirectoryEntry(192, "Celica", "celica"),
        HeroDirectoryEntry(193, "Amily", "amily"),
        HeroDirectoryEntry(194, "Wiro", "wiro"),
        HeroDirectoryEntry(195, "Enzo", "enzo"),
        HeroDirectoryEntry(196, "Elsu", "elsu"),
        HeroDirectoryEntry(199, "Eland'orr", "elandorr"),
        HeroDirectoryEntry(206, "Charlotte", "charlotte"),
        HeroDirectoryEntry(501, "Tel'Annas", "telannas"),
        HeroDirectoryEntry(502, "Astrid", "astrid"),
        HeroDirectoryEntry(503, "Zuka", "zuka"),
        HeroDirectoryEntry(504, "Wonder Woman", "wonder-woman"),
        HeroDirectoryEntry(505, "Baldum", "baldum"),
        HeroDirectoryEntry(506, "Omen", "omen"),
        HeroDirectoryEntry(508, "Wisp", "wisp"),
        HeroDirectoryEntry(507, "The Flash", "the-flash"),
        HeroDirectoryEntry(509, "Y'bneth", "ybneth"),
        HeroDirectoryEntry(510, "Liliana", "liliana"),
        HeroDirectoryEntry(511, "Ata", "ata"),
        HeroDirectoryEntry(512, "Rourke", "rourke"),
        HeroDirectoryEntry(513, "Zata", "zata"),
        HeroDirectoryEntry(514, "Roxie", "roxie"),
        HeroDirectoryEntry(515, "Richter", "richter"),
        HeroDirectoryEntry(518, "Quillen", "quillen"),
        HeroDirectoryEntry(519, "Annette", "annette"),
        HeroDirectoryEntry(520, "Veres", "veres"),
        HeroDirectoryEntry(521, "Florentino", "florentino"),
        HeroDirectoryEntry(522, "Errol", "errol"),
        HeroDirectoryEntry(523, "D'Arcy", "darcy"),
        HeroDirectoryEntry(524, "Capheny", "capheny"),
        HeroDirectoryEntry(525, "Zip", "zip"),
        HeroDirectoryEntry(526, "Ishar", "ishar"),
        HeroDirectoryEntry(527, "Sephera", "sephera"),
        HeroDirectoryEntry(528, "Qi", "qi"),
        HeroDirectoryEntry(529, "Volkath", "volkath"),
        HeroDirectoryEntry(530, "Dirak", "dirak"),
        HeroDirectoryEntry(531, "Keera", "keera"),
        HeroDirectoryEntry(532, "Thorne", "thorne"),
        HeroDirectoryEntry(533, "Laville", "laville"),
        HeroDirectoryEntry(534, "Dextra", "dextra"),
        HeroDirectoryEntry(535, "Sinestrea", "sinestrea"),
        HeroDirectoryEntry(536, "Aoi", "aoi"),
        HeroDirectoryEntry(537, "Allain", "allain"),
        HeroDirectoryEntry(538, "Iggy", "iggy"),
        HeroDirectoryEntry(539, "Lorion", "lorion"),
        HeroDirectoryEntry(540, "Bright", "bright"),
        HeroDirectoryEntry(541, "Bonnie", "bonnie"),
        HeroDirectoryEntry(542, "Tachi", "tachi"),
        HeroDirectoryEntry(543, "Aya", "aya"),
        HeroDirectoryEntry(544, "Yan", "yan"),
        HeroDirectoryEntry(545, "Yue", "yue"),
        HeroDirectoryEntry(546, "Teeri", "teeri"),
        HeroDirectoryEntry(548, "Bijan", "bijan"),
        HeroDirectoryEntry(563, "Heino", "heino"),
        HeroDirectoryEntry(567, "Erin", "erin"),
        HeroDirectoryEntry(568, "Ming", "ming"),
        HeroDirectoryEntry(577, "Dyadia", "dyadia"),
        HeroDirectoryEntry(582, "Flowborn (Pháp sư)", "flowborn-2"),
        HeroDirectoryEntry(584, "Flowborn (Xạ thủ)", "flowborn"),
        HeroDirectoryEntry(589, "Evita", "evita"),
        HeroDirectoryEntry(593, "Tamyn", "tamyn"),
        HeroDirectoryEntry(595, "Edras", "11596"),
        HeroDirectoryEntry(596, "Goverra", "goverra"),
        HeroDirectoryEntry(597, "Biron", "biron"),
        HeroDirectoryEntry(598, "Bolt Baron", "bolt-baron"),
        HeroDirectoryEntry(599, "Billow", "billow"),
    ).associateBy { it.heroId }

    fun displayName(heroId: Int, languageMap: Map<String, String> = emptyMap(), heroNameKey: String? = null): String {
        val fromLang = heroNameKey?.let { languageMap[it] }?.takeIf { it.isNotBlank() }
        if (fromLang != null) return fromLang
        return entries[heroId]?.displayName ?: "Hero $heroId"
    }

    fun isPlayableHero(heroId: Int): Boolean = heroId in entries || heroId in 105..599
}

object LanguageMapParser {
    fun parse(bytes: ByteArray, filterKeys: Set<String>? = null): Map<String, String> {
        val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        val map = LinkedHashMap<String, String>(filterKeys?.size ?: 4096)
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) return@forEach
            val eq = line.indexOf('=')
            if (eq <= 0) return@forEach
            val key = line.substring(0, eq).trim()
            if (filterKeys != null && key !in filterKeys) return@forEach
            val value = line.substring(eq + 1).trim()
            if (key.isNotEmpty() && value.isNotEmpty()) {
                map[key] = value
            }
        }
        return map
    }
}

/**
 * Fetches and caches public hero portraits & skin preview URLs directly from official
 * https://lienquan.garena.vn pages on the user's device. Never bundles copyrighted assets.
 */
class OfficialPreviewRepository(private val cacheDir: File) {
    private val indexCacheFile: File get() = File(cacheDir, "lq-hero-index.html")
    private val heroCacheDir: File get() = File(cacheDir, "lq-heroes")

    fun loadHeroIndexBlocking(): Map<String, OfficialHeroPreview> {
        val html = readFreshCache(indexCacheFile) ?: fetchText(HERO_INDEX_URL)?.also { writeCache(indexCacheFile, it) }
            ?: return emptyMap()
        return parseHeroIndexHtml(html)
    }

    fun loadHeroSkinsBlocking(slug: String): List<OfficialSkinPreview> {
        if (slug.isBlank() || !SAFE_SLUG.matches(slug)) return emptyList()
        val cacheFile = File(heroCacheDir, "$slug.html")
        val url = "${HERO_INDEX_URL}d/$slug/"
        val html = readFreshCache(cacheFile) ?: fetchText(url)?.also { writeCache(cacheFile, it) }
            ?: return emptyList()
        return parseHeroSkinsHtml(html)
    }

    private fun readFreshCache(file: File): String? {
        if (!file.isFile) return null
        val ageMs = System.currentTimeMillis() - file.lastModified()
        if (ageMs > CACHE_TTL_MS) return null
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }

    private fun writeCache(file: File, content: String) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(content, Charsets.UTF_8)
        }
    }

    private fun fetchText(urlString: String): String? = runCatching {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 10_000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Android 15; LunarMod)")
        }
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    companion object {
        private const val HERO_INDEX_URL = "https://lienquan.garena.vn/hoc-vien/tuong-skin/"
        private const val CACHE_TTL_MS = 7L * 24L * 60L * 60L * 1000L
        private val SAFE_SLUG = Regex("[a-z0-9-]+")
        private val HERO_CARD_REGEX = Regex(
            """<a[^>]+href="(https://lienquan\.garena\.vn/hoc-vien/tuong-skin/d/([^"/]+)/?)"[^>]*>(.*?)</a>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val IMG_SRC_REGEX = Regex("""<img[^>]+src="([^"]+)"""", RegexOption.IGNORE_CASE)
        private val SKIN_SECTION_REGEX = Regex(
            """<section class="hero__skins">(.*?)</section>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val SKIN_BLOCK_REGEX = Regex(
            """<div class="hero__skins--detail[^"]*"\s+id="heroSkin-(\d+)">(.*?)</div>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val H3_REGEX = Regex("""<h3>(.*?)</h3>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val PICTURE_IMG_REGEX = Regex(
            """<picture>.*?<img[^>]+src="([^"]+)"""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
        private val MULTI_SPACE_REGEX = Regex("""\s+""")
        private val SKIN_ID_IN_URL = Regex("""(?:SkinLabel/|/uploads/\d{4}/\d{2}/)(\d{5})(?:[_.-])""")

        fun parseHeroIndexHtml(html: String): Map<String, OfficialHeroPreview> {
            val out = LinkedHashMap<String, OfficialHeroPreview>()
            for (m in HERO_CARD_REGEX.findAll(html)) {
                val url = m.groupValues[1]
                val slug = m.groupValues[2].lowercase()
                val inner = m.groupValues[3]
                val portrait = IMG_SRC_REGEX.find(inner)?.groupValues?.get(1) ?: continue
                val title = unescapeHtml(HTML_TAG_REGEX.replace(inner, " ").replace(MULTI_SPACE_REGEX, " ").trim())
                if (title.isNotEmpty()) {
                    out[slug] = OfficialHeroPreview(slug, title, url, portrait)
                }
            }
            return out
        }

        fun parseHeroSkinsHtml(html: String): List<OfficialSkinPreview> {
            val scope = SKIN_SECTION_REGEX.find(html)?.groupValues?.get(1) ?: html
            val list = ArrayList<OfficialSkinPreview>()
            for (m in SKIN_BLOCK_REGEX.findAll(scope)) {
                val order = m.groupValues[1].toIntOrNull() ?: (list.size + 1)
                val body = m.groupValues[2]
                val h3 = H3_REGEX.find(body)?.groupValues?.get(1) ?: ""
                val badgeUrl = IMG_SRC_REGEX.find(h3)?.groupValues?.get(1)
                val title = unescapeHtml(HTML_TAG_REGEX.replace(h3, " ").replace(MULTI_SPACE_REGEX, " ").trim())
                val imageUrl = PICTURE_IMG_REGEX.find(body)?.groupValues?.get(1) ?: continue
                val detectedSkinId = extractSkinId(imageUrl) ?: badgeUrl?.let(::extractSkinId)
                list.add(
                    OfficialSkinPreview(
                        orderIndex = order,
                        displayName = title,
                        imageUrl = imageUrl,
                        badgeUrl = badgeUrl,
                        detectedSkinId = detectedSkinId,
                    ),
                )
            }
            return list
        }

        fun resolveSkinVisual(
            record: HeroSkinRecord,
            languageMap: Map<String, String>,
            heroIndex: Map<String, OfficialHeroPreview>,
            officialSkinsByHero: Map<Int, List<OfficialSkinPreview>>,
            localImagesByKey: Map<String, Any>,
        ): ResolvedSkinVisual {
            val heroId = record.heroId
            val skinId = record.skinId
            val skinIndex = record.structured?.skinIndex ?: (skinId % 100)
            val heroName = AovHeroDirectory.displayName(heroId, languageMap, record.structured?.heroNameKey)
            val heroPreview = findHeroPreview(heroId, heroName, heroIndex)
            val heroSkins = officialSkinsByHero[heroId].orEmpty()

            val langSkinName = record.structured?.skinNameKey?.let { languageMap[it] }?.takeIf { it.isNotBlank() }
            val matchedById = heroSkins.firstOrNull {
                it.detectedSkinId == skinId || (skinIndex == 0 && it.orderIndex == 1)
            }
            val matchedByName = if (matchedById == null && langSkinName != null) {
                val needle = normalizeSearch(stripHeroPrefix(langSkinName, heroName))
                if (needle.length >= 2) {
                    heroSkins.firstOrNull { skin ->
                        val cand = normalizeSearch(stripHeroPrefix(skin.displayName, heroName))
                        cand == needle || (cand.length >= 3 && (cand.contains(needle) || needle.contains(cand)))
                    }
                } else {
                    null
                }
            } else {
                null
            }
            val officialMatch = matchedById ?: matchedByName

            val skinName = when {
                langSkinName != null -> langSkinName
                officialMatch != null && officialMatch.displayName.isNotBlank() -> {
                    val trimmed = stripHeroPrefix(officialMatch.displayName, heroName)
                    if (skinIndex == 0) "Mặc định" else trimmed.ifBlank { officialMatch.displayName }
                }
                skinIndex == 0 -> "Mặc định"
                else -> "Trang phục #$skinIndex"
            }

            val localExact = findLocalSkinImage(record, localImagesByKey)
            val heroLocal = localImagesByKey[heroId.toString()] ?: localImagesByKey["${heroId}00"]
            val heroPortrait: Any? = heroLocal ?: heroPreview?.portraitUrl
            val imageModel: Any? = localExact ?: officialMatch?.imageUrl ?: heroPortrait
            val isExact = localExact != null || officialMatch != null

            return ResolvedSkinVisual(
                heroId = heroId,
                skinId = skinId,
                heroName = heroName,
                skinName = skinName,
                imageModel = imageModel,
                heroPortraitModel = heroPortrait,
                isExactSkinImage = isExact,
            )
        }

        fun findHeroPreview(
            heroId: Int,
            heroName: String,
            heroIndex: Map<String, OfficialHeroPreview>,
        ): OfficialHeroPreview? {
            AovHeroDirectory.entries[heroId]?.siteSlug?.let { slug ->
                heroIndex[slug]?.let { return it }
            }
            val norm = normalizeSearch(heroName)
            return heroIndex.values.firstOrNull { normalizeSearch(it.displayName) == norm }
        }

        fun normalizeSearch(text: String): String {
            val nfd = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            return nfd
                .replace('đ', 'd')
                .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
                .replace(Regex("[^a-z0-9]+"), " ")
                .trim()
        }

        fun stripHeroPrefix(skinTitle: String, heroName: String): String {
            val clean = skinTitle.trim()
            if (clean.equals(heroName, ignoreCase = true)) return "Mặc định"
            if (clean.lowercase().startsWith(heroName.lowercase() + " ")) {
                return clean.substring(heroName.length).trim().replaceFirstChar { it.titlecase() }
            }
            return clean.replaceFirstChar { it.titlecase() }
        }

        private fun findLocalSkinImage(record: HeroSkinRecord, localImages: Map<String, Any>): Any? {
            if (localImages.isEmpty()) return null
            val keys = buildList {
                add(record.skinId.toString())
                record.structured?.skinPicId?.takeIf { it.isNotBlank() }?.let { pic ->
                    add(pic)
                    add("${pic}head")
                }
                add("share_${record.skinId}")
            }
            for (k in keys) {
                localImages[k.lowercase()]?.let { return it }
            }
            return null
        }

        private fun extractSkinId(url: String): Int? =
            SKIN_ID_IN_URL.find(url)?.groupValues?.getOrNull(1)?.toIntOrNull()

        private fun unescapeHtml(s: String): String = s
            .replace("&#8217;", "'")
            .replace("&#038;", "&")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#8211;", "-")
            .replace("&nbsp;", " ")
    }
}
