package org.velamessages.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs

/**
 * Real-device Instrumentation Compose UI tests for Vela Messages.
 * Run on a connected Android phone via:
 *   ./gradlew.bat connectedDebugAndroidTest
 */
class VelaAndroidUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun inboxLaunchesCleanlyAndOpensHorizontalImageGallery() {
        composeRule.onNodeWithText("Vela Messages").assertIsDisplayed()
        composeRule.onNodeWithTag("small_rotary_fab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rotary_orb_image").performClick()
        composeRule.waitForIdle()
        if (composeRule.onAllNodesWithText("Indexed Images", substring = true).fetchSemanticsNodes().isEmpty()) {
            composeRule.onNodeWithTag("rotary_center_hub").performClick()
            composeRule.waitForIdle()
        }
        if (composeRule.onAllNodesWithText("No indexed images", substring = true).fetchSemanticsNodes().isEmpty()) {
            composeRule.onNodeWithTag("inbox_horizontal_gallery").assertIsDisplayed()
            val item0 = composeRule.onNodeWithTag("inbox_gallery_item_0").getUnclippedBoundsInRoot()
            val nodes1 = composeRule.onAllNodesWithText("1 / ", substring = true).fetchSemanticsNodes()
            if (nodes1.isNotEmpty()) {
                val item1 = composeRule.onNodeWithTag("inbox_gallery_item_1").getUnclippedBoundsInRoot()
                assertTrue("Gallery must scroll horizontally", item1.left >= item0.right)
                assertTrue("Gallery items must share top Y", abs(item0.top.value - item1.top.value) < 4f)
            }
        }
    }

    @Test
    fun settingsTabIsReachableAndShowsThemeOptions() {
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Appearance").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("True AMOLED Pure Black (#000000)").assertIsDisplayed()

        val sys = composeRule.onNodeWithTag("settings_theme_system").getUnclippedBoundsInRoot()
        val light = composeRule.onNodeWithTag("settings_theme_light").getUnclippedBoundsInRoot()
        val dark = composeRule.onNodeWithTag("settings_theme_dark").getUnclippedBoundsInRoot()
        assertTrue("Light theme button must stack below System", light.top >= sys.bottom)
        assertTrue("Dark theme button must stack below Light", dark.top >= light.bottom)
    }
}
