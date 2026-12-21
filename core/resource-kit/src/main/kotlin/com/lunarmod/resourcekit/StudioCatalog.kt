package com.lunarmod.resourcekit

import com.google.gson.GsonBuilder
import java.util.Locale

data class StudioCatalogPack(
    val id: String,
    val title: String,
    val resourceVersion: String,
    val heroId: Int,
    val heroIds: List<Int>,
    val fileName: String,
    val sha256: String,
    val sizeBytes: Long,
    val restoreFor: String? = null,
    val sourceSkinId: Int = 0,
    val targetSkinId: Int = 0,
    val downloadUrl: String = fileName,
)

data class StudioCatalog(
    val packs: List<StudioCatalogPack>,
    val schemaVersion: Int = 1,
    val catalogName: String = "LunarMod Studio",
) {
    fun encode(): String = gson.toJson(validate()) + "\n"

    private fun validate(): StudioCatalog {
        require(schemaVersion == 1 && packs.size in 1..100) { "Unsupported Studio catalog" }
        val byId = packs.associateBy { it.id }
        require(byId.size == packs.size && packs.map { it.fileName.lowercase(Locale.ROOT) }.toSet().size == packs.size &&
            packs.map { it.sha256.lowercase(Locale.ROOT) }.toSet().size == packs.size) {
            "Duplicate pack ID, filename, or digest in Studio catalog"
        }
        for (pack in packs) {
            require(pack.id.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,99}")) && pack.title.isNotBlank() && pack.title.length <= 200)
            require(RESOURCE_VERSION.matches(pack.resourceVersion))
            require(pack.fileName.endsWith(".zip") && '/' !in pack.fileName && ModPackagePaths.isSafeRelativePath(pack.fileName))
            require(pack.downloadUrl == pack.fileName && pack.sizeBytes in 1..VerifiedModPayload.MAX_BYTES)
            require(pack.sha256.matches(Regex("[a-fA-F0-9]{64}")))
            require(pack.heroIds.isNotEmpty() && pack.heroIds.all { it in 1..9999 } && pack.heroId in pack.heroIds)
            pack.restoreFor?.let { modId ->
                val mod = byId[modId]
                require(mod != null && mod.restoreFor == null && mod.resourceVersion == pack.resourceVersion &&
                    pack.heroIds == listOf(pack.heroId) && pack.heroId in mod.heroIds) { "Invalid restore association" }
            }
        }
        return this
    }

    companion object {
        const val FILE_NAME = "catalog.json"
        const val MAX_BYTES = 256 * 1024
        private val gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

        fun decode(bytes: ByteArray): StudioCatalog {
            require(bytes.size <= MAX_BYTES) { "Studio catalog exceeds the size limit" }
            return try {
                gson.fromJson(bytes.toString(Charsets.UTF_8), StudioCatalog::class.java).validate()
            } catch (e: RuntimeException) {
                throw ResourceFormatException("Catalog Studio không hợp lệ: ${e.message}")
            }
        }
    }
}
