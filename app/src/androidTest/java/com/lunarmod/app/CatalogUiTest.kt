package com.lunarmod.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lunarmod.app.data.Catalog
import com.lunarmod.app.designsystem.LunarModTheme
import com.lunarmod.app.feature.catalog.CatalogScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CatalogUiTest {
    @get:Rule val compose = createComposeRule()
    private fun label(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test fun loadingErrorRetryAndEmptyStatesAreRendered() {
        val state = mutableStateOf<LoadState<Catalog>>(LoadState.Loading)
        compose.setContent {
            LunarModTheme {
                CatalogScreen(state.value, "", null, {}, {}, {}, {
                    state.value = LoadState.Ready(Catalog(emptyList(), emptyList()))
                })
            }
        }
        compose.onNodeWithTag("loading").assertExists()
        compose.runOnIdle { state.value = LoadState.Error }
        compose.onNodeWithText(label(R.string.catalog_error)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.catalog_retry)).performClick()
        compose.onNodeWithText(label(R.string.catalog_empty)).assertIsDisplayed()
    }
}
