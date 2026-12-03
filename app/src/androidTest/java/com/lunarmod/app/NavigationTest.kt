package com.lunarmod.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private fun label(id: Int) = compose.activity.getString(id)
    private fun waitFor(id: Int) = compose.waitUntil(8_000) {
        compose.onAllNodesWithText(label(id)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun browseFilterInstallRecreateRestoreAndRemoveThroughNavigation() {
        compose.onNodeWithContentDescription(label(R.string.nav_settings)).performClick()
        compose.onNodeWithText(label(R.string.phase1_catalog)).performScrollTo().performClick()
        compose.waitUntil(8_000) {
            compose.onAllNodesWithTag("catalog-search").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("catalog-search").performTextInput("suon")
        compose.onNodeWithTag("resource-jade-ridge").performClick()
        compose.onNodeWithText(label(R.string.package_metadata)).assertExists()
        val installed = label(R.string.status_installed)
        if (compose.onAllNodesWithText(installed).fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithText(label(R.string.install)).performClick()
        }
        waitFor(R.string.status_installed)
        compose.activityRule.scenario.recreate()
        waitFor(R.string.status_installed)
        compose.onNodeWithContentDescription(label(R.string.back)).performClick()
        compose.onNodeWithTag("catalog-search").assertTextContains("suon")
        compose.onNodeWithContentDescription(label(R.string.back)).performClick()
        compose.onNodeWithText(label(R.string.phase1_library)).performScrollTo().performClick()
        waitFor(R.string.restore)
        compose.onNodeWithText(label(R.string.restore)).performClick()
        compose.onNodeWithText(label(R.string.confirm)).performClick()
        waitFor(R.string.status_imported)
        compose.onNodeWithText(label(R.string.remove)).performClick()
        compose.onNodeWithText(label(R.string.confirm)).performClick()
        waitFor(R.string.library_empty)
        compose.onNodeWithContentDescription(label(R.string.back)).performClick()
        compose.onNodeWithText(label(R.string.appearance)).assertExists()
    }
}
