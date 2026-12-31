package org.velamessages.app

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.AppSettings
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.ui.components.ReactionPickerSheet
import org.velamessages.app.ui.screens.ThreadScreen
import org.velamessages.app.ui.theme.VelaTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class ReactionRecentRowTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun reactionPickerSheet_showsCommonRowFirst_recentRowSecond_andSubmenuBelow() {
        composeRule.setContent {
            VelaTheme(settings = AppSettings()) {
                ReactionPickerSheet(
                    recentEmojis = listOf("❤️", "🥳", "🎯", "🔥", "👍", "🚀"),
                    onSelectEmoji = {},
                    onReply = {},
                    onMessageInfo = {},
                    onDismiss = {},
                    onFlagSpamOrBlock = {}
                )
            }
        }
        composeRule.waitForIdle()

        val commonBounds = composeRule.onNodeWithTag("reaction_common_emojis_row")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val recentBounds = composeRule.onNodeWithTag("reaction_recent_emojis_row")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val submenuBounds = composeRule.onNodeWithTag("message_long_press_submenu")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected common row (bottom=${commonBounds.bottom}) above recent row (top=${recentBounds.top})",
            commonBounds.bottom <= recentBounds.top + 2.dp
        )
        assertTrue(
            "Expected recent row (bottom=${recentBounds.bottom}) above submenu (top=${submenuBounds.top})",
            recentBounds.bottom <= submenuBounds.top + 2.dp
        )

        // Common emojis (❤️, 👍) must be excluded from Row 2; MRU order preserved left-to-right
        val e0 = composeRule.onNodeWithTag("reaction_recent_emoji_0")
        val e1 = composeRule.onNodeWithTag("reaction_recent_emoji_1")
        val e2 = composeRule.onNodeWithTag("reaction_recent_emoji_2")
        val e3 = composeRule.onNodeWithTag("reaction_recent_emoji_3")

        e0.assertIsDisplayed().assertTextEquals("🥳")
        e1.assertIsDisplayed().assertTextEquals("🎯")
        e2.assertIsDisplayed().assertTextEquals("🔥")
        e3.assertIsDisplayed().assertTextEquals("🚀")

        val b0 = e0.getUnclippedBoundsInRoot()
        val b1 = e1.getUnclippedBoundsInRoot()
        val b2 = e2.getUnclippedBoundsInRoot()
        assertTrue(b0.left < b1.left && b1.left < b2.left)
    }

    @Test
    fun reactionPickerSheet_tappingRecentEmoji_invokesOnSelectEmoji() {
        var selected: String? = null
        composeRule.setContent {
            VelaTheme(settings = AppSettings()) {
                ReactionPickerSheet(
                    recentEmojis = listOf("🥳", "🎯", "🔥"),
                    onSelectEmoji = { selected = it },
                    onReply = {},
                    onMessageInfo = {},
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("reaction_recent_emoji_0").performClick()
        assertEquals("🥳", selected)
    }

    @Test
    fun threadScreen_reactingWithEmoji_updatesRecentRowOrderMostRecentlyUsedFirst() {
        val repo = VelaRepository(seedSampleData = false)
        val saved = repo.onIncomingSms(
            senderAddress = "+14155550199",
            body = "Dinner tonight?",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first
        val second = repo.onIncomingSms(
            senderAddress = "+14155550199",
            body = "7pm works!",
            sentAtMs = 2_000L,
            receivedAtMs = 2_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first

        composeRule.setContent {
            VelaTheme(settings = AppSettings()) {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = saved.conversationId,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        // React with 🎯 via full picker
        composeRule.onNodeWithTag("message_bubble_${saved.id}").performTouchInput { longClick() }
        composeRule.onNodeWithTag("reaction_more_emojis_button").performClick()
        composeRule.onNodeWithTag("reaction_emoji_search_field").performTextInput("target")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("🎯").performClick()
        composeRule.waitForIdle()

        // React with 🥳 via full picker (now most recent)
        composeRule.onNodeWithTag("message_bubble_${saved.id}").performTouchInput { longClick() }
        composeRule.onNodeWithTag("reaction_more_emojis_button").performClick()
        composeRule.onNodeWithTag("reaction_emoji_search_field").performTextInput("partying")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("🥳").performClick()
        composeRule.waitForIdle()

        // Long-press second message -> Row 2 shows 🥳 first, then 🎯 without tapping '+'
        composeRule.onNodeWithTag("message_bubble_${second.id}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reaction_recent_emojis_row").assertIsDisplayed()
        composeRule.onNodeWithTag("reaction_recent_emoji_0").assertTextEquals("🥳")
        composeRule.onNodeWithTag("reaction_recent_emoji_1").assertTextEquals("🎯")

        // Tap 🎯 in Row 2 on the second message -> adds reaction and moves 🎯 back to index 0
        composeRule.onNodeWithTag("reaction_recent_emoji_1").performClick()
        composeRule.waitForIdle()
        assertEquals("🎯", repo.recentEmojis.value.first())
    }

    @Test
    fun reactionPickerSheet_whenRecentOnlyContainsCommonEmojis_hidesEmptyRecentRow() {
        composeRule.setContent {
            VelaTheme(settings = AppSettings()) {
                ReactionPickerSheet(
                    recentEmojis = listOf("❤️", "👍"),
                    onSelectEmoji = {},
                    onReply = {},
                    onMessageInfo = {},
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("reaction_common_emojis_row").assertIsDisplayed()
        composeRule.onNodeWithTag("reaction_recent_emojis_row").assertDoesNotExist()
    }
}
