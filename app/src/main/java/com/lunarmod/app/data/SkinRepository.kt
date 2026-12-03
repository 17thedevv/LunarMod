package com.lunarmod.app.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class SkinRepository(private val dao: SkinDao, private val clock: () -> Long = System::currentTimeMillis) {
    val favoriteIds: Flow<Set<String>> = dao.observeFavoriteIds().map { it.toSet() }
    val selections: Flow<Map<String, SkinSelectionEntity>> = dao.observeSelections().map { rows ->
        rows.associateBy { it.heroId }
    }

    suspend fun toggleFavorite(heroId: String) {
        dao.toggleFavorite(heroId, clock())
    }

    suspend fun select(heroId: String, skinId: String) {
        dao.saveSelection(SkinSelectionEntity(heroId, skinId, clock()))
    }

    suspend fun selectPack(pack: SkinPack, catalog: HeroCatalog) {
        val selections = catalog.skinsForPack(pack).map { skin ->
            SkinSelectionEntity(skin.heroId, skin.id, clock())
        }
        require(selections.size == pack.skinIds.size)
        dao.applyPack(selections)
    }

    suspend fun removeSelection(skinId: String): SkinSelectionEntity? {
        return dao.removeSelectionForSkin(skinId)
    }

    suspend fun undoRemoval(selection: SkinSelectionEntity): Boolean = dao.undoIfHeroEmpty(selection)

    suspend fun clearSelections() = dao.clearSelections()
}
