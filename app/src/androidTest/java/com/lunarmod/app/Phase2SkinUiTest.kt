package com.lunarmod.app

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lunarmod.app.data.*
import com.lunarmod.app.designsystem.LunarModTheme
import com.lunarmod.app.feature.catalog.HeroCatalogScreen
import com.lunarmod.app.feature.catalog.HeroSkinsScreen
import com.lunarmod.app.feature.collection.SelectedSkinsScreen
import com.lunarmod.app.feature.collection.SkinPackDetailScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Phase2SkinUiTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val catalog by lazy { runBlocking { HeroCatalogRepository { context.assets.open("phase2/heroes.json").reader() }.load() } }
    private fun label(id: Int, vararg args: Any) = context.getString(id, *args)

    @Test fun heroSearchIsAccentInsensitiveAndFavoriteButtonHasAnAccessibleTouchTarget() {
        compose.setContent {
            var query by remember { mutableStateOf("") }
            var favorites by remember { mutableStateOf(emptySet<String>()) }
            LunarModTheme {
                HeroCatalogScreen(LoadState.Ready(catalog), query, null, LoadState.Ready(favorites), false,
                    { query = it }, {}, {}, { id -> favorites = favorites + id }, {}, {})
            }
        }
        compose.onNodeWithTag("hero-search").performTextInput("hao lam")
        compose.onNodeWithTag("hero-card-hao-lam").assertExists()
        compose.onNodeWithTag("hero-card-ky-son").assertDoesNotExist()
        compose.onNodeWithContentDescription(label(R.string.favorite_add, "Hạo Lam"))
            .assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithContentDescription(label(R.string.favorite_remove, "Hạo Lam")).assertExists()
    }

    @Test fun skinGridSupportsDirectSelectionSeparatelyFromSkinDetails() {
        var selected: String? = null
        compose.setContent {
            var choice by remember { mutableStateOf<String?>(null) }
            selected = choice
            LunarModTheme {
                HeroSkinsScreen(catalog, "hao-lam", LoadState.Ready(choice?.let {
                    mapOf("hao-lam" to SkinSelectionEntity("hao-lam", it, 1))
                }.orEmpty()), LoadState.Ready(emptyList()), { choice = it }, {}, {})
            }
        }
        compose.onNodeWithTag("select-hao-lam-vet-lam").performClick()
        compose.onNodeWithText(label(R.string.skin_selected_action)).assertExists()
        compose.onAllNodesWithText(label(R.string.skin_details)).assertCountEquals(4)
        compose.runOnIdle { assertEquals("hao-lam-vet-lam", selected) }
    }

    @Test fun packPreviewSelectsItsComposition() {
        var selectedPack: String? = null
        compose.setContent {
            var selected by remember { mutableStateOf<String?>(null) }
            selectedPack = selected
            LunarModTheme {
                SkinPackDetailScreen(catalog, "winds-and-stone", LoadState.Ready(emptyMap()), {}, { selected = it }, {})
            }
        }
        compose.onNodeWithTag("choose-pack-winds-and-stone").performClick()
        compose.runOnIdle { assertEquals("winds-and-stone", selectedPack) }
    }

    @Test fun packSelectionConfirmsReplacingAnExistingHeroChoice() {
        var selectedPack: String? = null
        compose.setContent {
            LunarModTheme {
                SkinPackDetailScreen(catalog, "winds-and-stone",
                    LoadState.Ready(mapOf("hao-lam" to SkinSelectionEntity("hao-lam", "hao-lam-vet-lam", 1))), {}, { selectedPack = it }, {})
            }
        }
        compose.onNodeWithTag("choose-pack-winds-and-stone").performClick()
        compose.onNodeWithText(label(R.string.skin_pack_replace_title)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.confirm)).performClick()
        compose.runOnIdle { assertEquals("winds-and-stone", selectedPack) }
    }

    @Test fun selectedSkinRemovalOffersUndoAndClearAllRequiresConfirmation() {
        val selection = SkinSelectionEntity("hao-lam", "hao-lam-gio-rang", 1)
        var removed = false
        var undone = false
        var cleared = false
        compose.setContent {
            LunarModTheme {
                SelectedSkinsScreen(catalog, LoadState.Ready(mapOf(selection.heroId to selection)), LoadState.Ready(emptyList()),
                    {}, {}, { _, onRemoved -> removed = true; onRemoved(selection) },
                    { _, onRestored -> undone = true; onRestored(true) }, { cleared = true }, {})
            }
        }
        compose.onNodeWithText(label(R.string.selected_remove)).performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithText(label(R.string.selected_undo)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(label(R.string.selected_undo)).performClick()
        compose.runOnIdle { assertTrue(removed && undone) }

        compose.onNodeWithText(label(R.string.selected_clear_all)).performClick()
        compose.onNodeWithText(label(R.string.selected_clear_title)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.confirm)).performClick()
        compose.runOnIdle { assertTrue(cleared) }
    }

    @Test fun favoriteReadErrorShowsRetryAndDisablesFavoriteMutation() {
        compose.setContent {
            LunarModTheme {
                HeroCatalogScreen(LoadState.Ready(catalog), "", null, LoadState.Error, false,
                    {}, {}, {}, {}, {}, {})
            }
        }
        compose.onNodeWithContentDescription(label(R.string.favorite_add, "Hạo Lam")).assertIsNotEnabled()
        compose.onNodeWithText(label(R.string.skin_state_error)).assertIsDisplayed()
    }

    @Test fun unresolvedPackSelectionDisablesMutationAndOffersRetry() {
        var retryCount = 0
        var selectedPack: String? = null
        compose.setContent {
            LunarModTheme {
                SkinPackDetailScreen(catalog, "winds-and-stone", LoadState.Error, {}, { selectedPack = it }, { retryCount++ })
            }
        }
        compose.onNodeWithTag("choose-pack-winds-and-stone").assertIsNotEnabled().performClick()
        compose.onNodeWithText(label(R.string.catalog_retry)).performClick()
        compose.runOnIdle { assertNull(selectedPack); assertEquals(1, retryCount) }
    }

    @Test fun packSelectionWaitsForPersistentStateBeforeDecidingWhetherConfirmationIsNeeded() {
        var selectedPack: String? = null
        compose.setContent {
            LunarModTheme {
                SkinPackDetailScreen(catalog, "winds-and-stone", LoadState.Loading, {}, { selectedPack = it }, {})
            }
        }
        compose.onNodeWithTag("choose-pack-winds-and-stone").assertIsNotEnabled()
        compose.onNodeWithText(label(R.string.skin_pack_replace_title)).assertDoesNotExist()
        compose.runOnIdle { assertNull(selectedPack) }
    }

    @Test fun selectedSkinsErrorDoesNotRenderEmptyStateOrMutationActions() {
        var retryCount = 0
        compose.setContent {
            LunarModTheme {
                SelectedSkinsScreen(catalog, LoadState.Error, LoadState.Ready(emptyList()),
                    {}, {}, { _, _ -> fail("remove must be unavailable while persistent state is unknown") },
                    { _, _ -> fail("undo must be unavailable while persistent state is unknown") },
                    { fail("clear must be unavailable while persistent state is unknown") }, { retryCount++ })
            }
        }
        compose.onNodeWithText(label(R.string.skin_state_error)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.selected_empty_title)).assertDoesNotExist()
        compose.onNodeWithText(label(R.string.selected_clear_all)).assertDoesNotExist()
        compose.onNodeWithText(label(R.string.catalog_retry)).performClick()
        compose.runOnIdle { assertEquals(1, retryCount) }
    }
}
