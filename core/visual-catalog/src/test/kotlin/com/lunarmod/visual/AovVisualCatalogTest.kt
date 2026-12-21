package com.lunarmod.visual

import com.lunarmod.resourcekit.HeroSkinRecord
import com.lunarmod.resourcekit.HeroSkinStructuredFields
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AovVisualCatalogTest {
    @Test
    fun heroDirectoryContainsVerifiedCoreHeroes() {
        assertEquals(130, AovHeroDirectory.entries.size)
        assertEquals("Nakroth", AovHeroDirectory.displayName(150))
        assertEquals("Edras", AovHeroDirectory.displayName(595))
        assertEquals("Dyadia", AovHeroDirectory.displayName(577))
        assertEquals("Evita", AovHeroDirectory.displayName(589))
        assertEquals("Tamyn", AovHeroDirectory.displayName(593))
        assertEquals("Tulen", AovHeroDirectory.displayName(190))
        assertEquals("Triệu Vân", AovHeroDirectory.displayName(129))
    }

    @Test
    fun parsesLanguageMapAndResolvesOfficialHtmlPreviews() {
        val langBytes = """
            # comment
            HERO_150_KEY = Nakroth
            SKIN_15009_KEY = Thứ Nguyên Vệ Thần
            SKIN_15002_KEY = BBoy công nghệ
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val lang = LanguageMapParser.parse(langBytes, filterKeys = setOf("HERO_150_KEY", "SKIN_15002_KEY"))
        assertEquals("Nakroth", lang["HERO_150_KEY"])
        assertEquals("BBoy công nghệ", lang["SKIN_15002_KEY"])
        assertEquals(2, lang.size)

        val indexHtml = """
            <a href="https://lienquan.garena.vn/hoc-vien/tuong-skin/d/nakroth/">
              <img src="https://lienquan.garena.vn/wp-content/uploads/2024/05/nak.jpg" />
              <span>Nakroth</span>
            </a>
        """.trimIndent()
        val heroIndex = OfficialPreviewRepository.parseHeroIndexHtml(indexHtml)
        assertEquals("https://lienquan.garena.vn/wp-content/uploads/2024/05/nak.jpg", heroIndex["nakroth"]?.portraitUrl)

        val skinsHtml = """
            <section class="hero__skins">
              <div class="hero__skins--detail active" id="heroSkin-1">
                <h3>Nakroth</h3>
                <picture><img src="https://lienquan.garena.vn/wp-content/uploads/2024/05/default.jpg"></picture>
              </div>
              <div class="hero__skins--detail" id="heroSkin-3">
                <h3>Nakroth BBoy công nghệ</h3>
                <picture><img src="https://lienquan.garena.vn/wp-content/uploads/2024/05/bboy.jpg"></picture>
              </div>
              <div class="hero__skins--detail" id="heroSkin-11">
                <h3><img src="https://dl.ops.kgvn.garenanow.com/hok/SkinLabel/15009_1.png">Nakroth thứ nguyên vệ thần</h3>
                <picture><img src="https://lienquan.garena.vn/wp-content/uploads/2024/05/tnvt.jpg"></picture>
              </div>
            </section>
        """.trimIndent()
        val officialSkins = OfficialPreviewRepository.parseHeroSkinsHtml(skinsHtml)
        assertEquals(3, officialSkins.size)
        assertEquals(15009, officialSkins[2].detectedSkinId)

        val rec15009 = HeroSkinRecord(
            skinId = 15009,
            heroId = 150,
            rawPayload = ByteArray(0),
            structured = HeroSkinStructuredFields("H", 9, "S", "301509", 0),
            assetTokens = emptyList(),
        )
        val vis15009 = OfficialPreviewRepository.resolveSkinVisual(
            record = rec15009,
            languageMap = emptyMap(),
            heroIndex = heroIndex,
            officialSkinsByHero = mapOf(150 to officialSkins),
            localImagesByKey = emptyMap(),
        )
        assertEquals("Nakroth", vis15009.heroName)
        assertEquals("Thứ nguyên vệ thần", vis15009.skinName)
        assertEquals("https://lienquan.garena.vn/wp-content/uploads/2024/05/tnvt.jpg", vis15009.imageModel)
        assertTrue(vis15009.isExactSkinImage)

        val rec15002 = HeroSkinRecord(
            skinId = 15002,
            heroId = 150,
            rawPayload = ByteArray(0),
            structured = HeroSkinStructuredFields("HERO_150_KEY", 2, "SKIN_15002_KEY", "301502", 0),
            assetTokens = emptyList(),
        )
        val vis15002 = OfficialPreviewRepository.resolveSkinVisual(
            record = rec15002,
            languageMap = lang,
            heroIndex = heroIndex,
            officialSkinsByHero = mapOf(150 to officialSkins),
            localImagesByKey = emptyMap(),
        )
        assertEquals("BBoy công nghệ", vis15002.skinName)
        assertEquals("https://lienquan.garena.vn/wp-content/uploads/2024/05/bboy.jpg", vis15002.imageModel)
        assertTrue(vis15002.isExactSkinImage)
    }

    @Test
    fun normalizesVietnameseDiacriticsForSearch() {
        assertEquals("trieu van", OfficialPreviewRepository.normalizeSearch("Triệu Vân"))
        assertEquals("dieu thuyen", OfficialPreviewRepository.normalizeSearch("Điêu Thuyền"))
        assertEquals("thu nguyen ve than", OfficialPreviewRepository.normalizeSearch("Thứ Nguyên Vệ Thần"))
    }
}
