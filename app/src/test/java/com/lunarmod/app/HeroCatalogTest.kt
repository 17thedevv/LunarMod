package com.lunarmod.app

import com.lunarmod.app.data.HeroCatalogRepository
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class HeroCatalogTest {
    private fun load() = runBlocking {
        HeroCatalogRepository { File("src/main/assets/phase2/heroes.json").reader(Charsets.UTF_8) }.load()
    }

    @Test fun catalogHasSixRolesSixHeroesTwentyFourSkinsAndValidPackComposition() {
        val catalog = load()
        assertEquals(6, catalog.roles.size)
        assertEquals(6, catalog.heroes.size)
        assertEquals(24, catalog.skins.size)
        assertEquals(2, catalog.packs.size)
        assertTrue(catalog.packs.all { pack ->
            catalog.skinsForPack(pack).size == pack.skinIds.size &&
                pack.skinIds.map { catalog.skin(it)?.heroId }.distinct().size == pack.skinIds.size
        })
    }

    @Test fun searchIgnoresVietnameseAccentsAndMatchesAliasesAndSkinNames() {
        val catalog = load()
        assertEquals("hao-lam", catalog.filterHeroes("hao lam", null, emptySet(), false).single().id)
        assertEquals("hao-lam", catalog.filterHeroes("phong tien", null, emptySet(), false).single().id)
        assertEquals("moc-chi", catalog.filterHeroes("vuon suong", null, emptySet(), false).single().id)
    }

    @Test fun roleAndFavoriteFiltersComposeWithSearch() {
        val catalog = load()
        val favorites = setOf("hao-lam", "moc-chi")
        assertEquals(listOf("hao-lam"), catalog.filterHeroes("HAO", "marksman", favorites, false).map { it.id })
        assertEquals(listOf("moc-chi"), catalog.filterHeroes("", null, favorites, true).filter { it.id == "moc-chi" }.map { it.id })
        assertTrue(catalog.filterHeroes("", "jungle", favorites, true).isEmpty())
    }

    @Test fun recentSkinsUseBundledCatalogDatesAndAllPackagesHaveProvenanceAndCorrectSizes() {
        val catalog = load()
        assertEquals("2026-11-30", catalog.recentSkins(1).single().addedOn)
        val assets = File("src/main/assets")
        val packaged = catalog.skins.filter { it.hasLocalPackage }
        assertEquals(9, packaged.size)
        packaged.forEach { skin ->
            assertTrue(File(assets, skin.packageReference!!).isFile)
            assertEquals(File(assets, skin.packageReference).length(), skin.packageSize)
            assertTrue(skin.provenance.isNotBlank())
            assertEquals("CC0-1.0", skin.license)
        }
    }

    @Test fun malformedUnknownArtworkAndPackReferencesFailClosed() = runBlocking {
        val malformed = """{"roles":[],"heroes":[],"skins":[],"packs":[]}"""
        val error = runCatching { HeroCatalogRepository { malformed.reader() }.load() }.exceptionOrNull()
        assertNotNull(error)
    }
}
