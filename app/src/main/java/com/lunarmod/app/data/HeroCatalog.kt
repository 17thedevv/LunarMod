package com.lunarmod.app.data

import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Reader
import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale

data class HeroRole(val id: String, val name: String)

data class Hero(
    val id: String,
    val displayName: String,
    val roleId: String,
    val portraitReference: String,
    val portraitCell: Int,
    val searchAliases: List<String>,
)

data class Skin(
    val id: String,
    val heroId: String,
    val displayName: String,
    val tier: String,
    val previewReference: String,
    val previewCell: Int,
    val packageReference: String?,
    val version: String?,
    val packageSize: Long?,
    val addedOn: String,
    val provenance: String,
    val license: String,
) {
    val hasLocalPackage: Boolean get() = packageReference != null
}

data class SkinPack(
    val id: String,
    val name: String,
    val description: String,
    val skinIds: List<String>,
)

data class HeroCatalog(
    val roles: List<HeroRole>,
    val heroes: List<Hero>,
    val skins: List<Skin>,
    val packs: List<SkinPack>,
) {
    fun roleName(id: String) = roles.firstOrNull { it.id == id }?.name.orEmpty()
    fun hero(id: String) = heroes.firstOrNull { it.id == id }
    fun skin(id: String) = skins.firstOrNull { it.id == id }
    fun pack(id: String) = packs.firstOrNull { it.id == id }
    fun skinsForHero(heroId: String) = skins.filter { it.heroId == heroId }
    fun skinsForPack(pack: SkinPack) = pack.skinIds.mapNotNull(::skin)

    fun filterHeroes(query: String, roleId: String?, favoriteIds: Set<String>, favoritesOnly: Boolean): List<Hero> {
        val needle = normalizeSearch(query.trim())
        return heroes.filter { hero ->
            (roleId == null || hero.roleId == roleId) &&
                (!favoritesOnly || hero.id in favoriteIds) &&
                (needle.isEmpty() || normalizeSearch(
                    listOf(hero.displayName, roleName(hero.roleId))
                        .plus(hero.searchAliases)
                        .plus(skinsForHero(hero.id).map { it.displayName })
                        .joinToString(" "),
                ).contains(needle))
        }
    }

    fun recentSkins(limit: Int = 3): List<Skin> = skins.sortedByDescending { it.addedOn }.take(limit)
}

fun Skin.asResourceItem(hero: Hero): ResourceItem = ResourceItem(
    id = id,
    name = displayName,
    description = "${hero.displayName} · $tier",
    categoryId = hero.roleId,
    previewReference = previewReference,
    packageReference = packageReference,
    packageVersion = version,
    packageSize = packageSize,
    license = license,
    provenance = provenance,
    featured = packageReference != null,
)

class HeroCatalogRepository(private val openCatalog: () -> Reader) {
    suspend fun load(): HeroCatalog = withContext(Dispatchers.IO) {
        val catalog = openCatalog().use { Gson().fromJson(it, HeroCatalog::class.java) }
        validate(catalog)
        catalog
    }

    private fun validate(catalog: HeroCatalog) {
        require(catalog.roles.size == 6 && unique(catalog.roles.map { it.id }))
        require(unique(catalog.heroes.map { it.id }) && unique(catalog.skins.map { it.id }))
        require(unique(catalog.packs.map { it.id }))
        val roleIds = catalog.roles.mapTo(mutableSetOf()) { it.id }
        val heroes = catalog.heroes.associateBy { it.id }
        require(catalog.heroes.all { hero ->
            hero.id.validId() && hero.displayName.isNotBlank() && hero.roleId in roleIds &&
                hero.portraitReference == PORTRAIT_SHEET && hero.portraitCell in 0..5 &&
                hero.searchAliases.isNotEmpty()
        })
        require(catalog.skins.all { skin ->
            val hero = heroes[skin.heroId]
            val validArtwork = skin.previewReference == PORTRAIT_SHEET && hero?.portraitCell == skin.previewCell ||
                skin.previewReference == HAO_LAM_VARIANTS && skin.heroId == HAO_LAM_ID && skin.previewCell in 0..3
            skin.id.validId() && hero != null && skin.displayName.isNotBlank() && skin.tier.isNotBlank() &&
                validArtwork && LocalDate.parse(skin.addedOn) != null &&
                skin.provenance.isNotBlank() && skin.license == "CC0-1.0" &&
                if (skin.packageReference == null) skin.version == null && skin.packageSize == null
                else skin.packageReference == "packages/phase2/${skin.id}.lmpkg" &&
                    skin.version == "1.0.0" && (skin.packageSize ?: 0) in 1..MAX_PACKAGE_BYTES
        })
        val skinById = catalog.skins.associateBy { it.id }
        require(catalog.packs.all { pack ->
            pack.id.validId() && pack.name.isNotBlank() && pack.description.isNotBlank() &&
                pack.skinIds.isNotEmpty() && unique(pack.skinIds) &&
                pack.skinIds.all { skinById[it] != null } &&
                pack.skinIds.map { skinById.getValue(it).heroId }.let(::unique)
        })
    }

    private fun String.validId() = matches(Regex("[a-z0-9-]+"))
    private fun unique(values: List<String>) = values.size == values.toSet().size

    private companion object {
        const val HAO_LAM_ID = "hao-lam"
        const val PORTRAIT_SHEET = "phase2/hero-portraits.png"
        const val HAO_LAM_VARIANTS = "phase2/hero-skin-variants.png"
        const val MAX_PACKAGE_BYTES = 256L * 1024 * 1024
    }
}

fun normalizeSearch(text: String): String = Normalizer.normalize(
    text.lowercase(Locale.ROOT).replace('đ', 'd'), Normalizer.Form.NFD,
).replace(Regex("\\p{M}+"), "")
