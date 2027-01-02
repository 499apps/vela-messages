package org.velamessages.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.ui.screens.ThreadScreen
import org.velamessages.app.ui.theme.VelaTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class ThreadComposerAutoScrollTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun seedThread(
        repo: VelaRepository,
        count: Int,
        labelPrefix: (Int) -> String
    ): String {
        val sender = "+14155550188"
        var convId = ""
        for (i in 0 until count) {
            val ts = 1_700_000_000_000L + (i * 60_000L)
            val saved = repo.onIncomingSms(
                senderAddress = sender,
                body = labelPrefix(i),
                sentAtMs = ts,
                receivedAtMs = ts,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = true,
                displayName = "Jordan Lee"
            )!!.first
            convId = saved.conversationId
        }
        return convId
    }

    @Test
    fun typingInComposer_chronologicalOrder_scrollsFromOldHistoryToLatestMessage() {
        val repo = VelaRepository(seedSampleData = false)
        repo.updateSettings { it.copy(threadNewestFirst = false) }
        val convId = seedThread(repo, count = 30) { i ->
            if (i == 29) "Latest msg #29" else "History msg #$i"
        }

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = convId,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("thread_messages_list", useUnmergedTree = true).performScrollToIndex(0)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("History msg #0").assertIsDisplayed()
        composeRule.onNodeWithText("Latest msg #29").assertDoesNotExist()

        composeRule.onNodeWithTag("composer_text_field").performTextInput("Sounds good!")
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Latest msg #29").assertIsDisplayed()
    }

    @Test
    fun typingWhileAlreadyFocusedAfterScrollingUp_scrollsBackToLatestMessage() {
        val repo = VelaRepository(seedSampleData = false)
        repo.updateSettings { it.copy(threadNewestFirst = false) }
        val convId = seedThread(repo, count = 30) { i ->
            if (i == 29) "Latest msg #29" else "History msg #$i"
        }

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = convId,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Focus composer first
        composeRule.onNodeWithTag("composer_text_field").performClick()
        composeRule.waitForIdle()

        // Scroll back up to oldest history while composer remains focused
        composeRule.onNodeWithTag("thread_messages_list", useUnmergedTree = true).performScrollToIndex(0)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("History msg #0").assertIsDisplayed()

        // Typing should snap history back to the latest message
        composeRule.onNodeWithTag("composer_text_field").performTextInput("On my way")
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Latest msg #29").assertIsDisplayed()
    }

    @Test
    fun typingInComposer_newestFirstOrder_scrollsBackToTopLatestMessage() {
        val repo = VelaRepository(seedSampleData = false)
        repo.updateSettings { it.copy(threadNewestFirst = true) }
        val convId = seedThread(repo, count = 30) { i ->
            if (i == 29) "Latest msg #29" else "History msg #$i"
        }

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = convId,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("thread_messages_list", useUnmergedTree = true).performScrollToIndex(29)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("History msg #0").assertIsDisplayed()

        composeRule.onNodeWithTag("composer_text_field").performTextInput("Replying now")
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Latest msg #29").assertIsDisplayed()
    }

    @Test
    fun longThreadWithLoadEarlierHeader_autoScrollsPastHeaderOffsetToTrueLatestMessage() {
        val repo = VelaRepository(seedSampleData = false)
        repo.updateSettings { it.copy(threadNewestFirst = false) }
        val convId = seedThread(repo, count = 95) { i -> "Msg #$i" }

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = convId,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("thread_messages_list", useUnmergedTree = true).performScrollToIndex(0)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("thread_load_earlier_button").assertIsDisplayed()

        composeRule.onNodeWithTag("composer_text_field").performTextInput("Confirmed")
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Msg #94").assertIsDisplayed()
    }

    @Test
    fun keyboardOpen_eliminatesDeadGapAboveComposer_hidesRotaryAndCollapsesTopAndComposerActionRows() {
        val repo = VelaRepository(seedSampleData = false)
        repo.updateSettings { it.copy(threadNewestFirst = false) }
        val convId = seedThread(repo, count = 20) { i -> "Msg #$i" }

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = convId,
                    imeVisibleOverrideForTest = true,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Option 2: Row 1 contact header stays visible; Row 2 actions collapse
        composeRule.onNodeWithTag("thread_header_contact_title", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("thread_top_theme_button", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("thread_top_block_button", useUnmergedTree = true).assertDoesNotExist()

        // Option 1: Floating Rotary FAB hides while typing
        composeRule.onNodeWithTag("thread_rotary_fab", useUnmergedTree = true).assertDoesNotExist()

        // Option 3: 2nd composer toolbar collapses behind compact + toggle
        composeRule.onNodeWithTag("composer_actions_row", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("composer_expand_actions_button", useUnmergedTree = true).assertIsDisplayed()

        // Dead 116dp gap above composer is eliminated: latest message sits tightly above text field
        val latestMsgBounds = composeRule.onNodeWithText("Msg #19").assertIsDisplayed().getUnclippedBoundsInRoot()
        val composerBounds = composeRule.onNodeWithTag("composer_text_field").getUnclippedBoundsInRoot()
        val gap = composerBounds.top - latestMsgBounds.bottom
        assertTrue(
            "Expected latest message right above composer (< 48.dp gap), got $gap (msgBottom=${latestMsgBounds.bottom}, composerTop=${composerBounds.top})",
            gap < 48.dp
        )
    }

    @Test
    fun keyboardOpen_tappingPlusToggleExpandsAndCollapsesComposerToolsRow() {
        val repo = VelaRepository(seedSampleData = false)
        val convId = seedThread(repo, count = 5) { i -> "Hello #$i" }

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = convId,
                    imeVisibleOverrideForTest = true,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("composer_attach_button", useUnmergedTree = true).assertDoesNotExist()

        composeRule.onNodeWithTag("composer_expand_actions_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("composer_actions_row", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("composer_attach_button", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("composer_emoji_gif_button", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("composer_pinned_snippets_button", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("composer_schedule_button", useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithTag("composer_expand_actions_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("composer_actions_row", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun keyboardClosed_restoresFullTopBarComposerToolsAndRotaryFab() {
        val repo = VelaRepository(seedSampleData = false)
        val convId = seedThread(repo, count = 10) { i -> "Msg #$i" }
        var keyboardOpen by mutableStateOf(true)

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = convId,
                    imeVisibleOverrideForTest = keyboardOpen,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("thread_top_theme_button", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("composer_actions_row", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("thread_rotary_fab", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("composer_expand_actions_button", useUnmergedTree = true).assertIsDisplayed()

        keyboardOpen = false
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("thread_top_theme_button", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("composer_actions_row", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("thread_rotary_fab", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("composer_expand_actions_button", useUnmergedTree = true).assertDoesNotExist()
    }
}
