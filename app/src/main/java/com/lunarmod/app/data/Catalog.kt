package com.lunarmod.app.data

import com.google.gson.Gson
import java.io.Reader
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class Category(val id: String, val name: String)

data class ResourceItem(
    val id: String,
    val name: String,
    val description: String,
    val categoryId: String,
    val previewReference: String,
    val packageReference: String?,
    val packageVersion: String?,
    val packageSize: Long?,
    val license: String,
    val provenance: String,
    val featured: Boolean,
) {
    val installable: Boolean get() = packageReference != null
}

data class Catalog(val categories: List<Category>, val items: List<ResourceItem>) {
    fun filter(query: String, category: String?): List<ResourceItem> {
        val needle = searchable(query.trim())
        return items.filter { item ->
            (category == null || category == item.categoryId) &&
                searchable("${item.name} ${item.description}").contains(needle)
        }
    }

    fun categoryName(id: String): String = categories.firstOrNull { it.id == id }?.name.orEmpty()
}

private fun searchable(text: String): String = Normalizer.normalize(
    text.lowercase(Locale.ROOT).replace('đ', 'd'), Normalizer.Form.NFD,
).replace(Regex("\\p{M}+"), "")

class CatalogRepository(private val openCatalog: () -> Reader) {
    suspend fun load(): Catalog = withContext(Dispatchers.IO) {
        val catalog = openCatalog().use { Gson().fromJson(it, Catalog::class.java) }
        val categoryIds = catalog.categories.map { it.id }.toSet()
        require(categoryIds.size == catalog.categories.size)
        require(catalog.items.map { it.id }.toSet().size == catalog.items.size)
        require(catalog.items.all { item ->
            item.id.matches(Regex("[a-z0-9-]+")) &&
                item.categoryId in categoryIds &&
                item.previewReference == "art/${item.id}.webp" &&
                if (item.installable) {
                    item.packageReference == "packages/${item.id}.lmpkg" &&
                        !item.packageVersion.isNullOrBlank() && (item.packageSize ?: 0) > 0
                } else item.packageVersion == null && item.packageSize == null
        })
        catalog
    }
}
