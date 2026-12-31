package org.velamessages.app

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.ui.screens.ThreadScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class ThreadHeaderVisibilityTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun threadHeader_displaysFullContactNameAndPhoneNumberWithGenerousWidth() {
        val repo = VelaRepository(seedSampleData = false)
        val conv = repo.getOrCreateConversation(
            address = "+1 (415) 555-0194",
            displayName = "Dr. Elena Vasquez"
        )
        val saved = repo.onIncomingSms(
            senderAddress = "+1 (415) 555-0194",
            body = "Heading over now",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first
        assertTrue(saved.conversationId == conv.id)

        composeRule.setContent {
            MaterialTheme {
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

        val titleNode = composeRule.onNodeWithTag("thread_header_contact_title", useUnmergedTree = true)
        val numberNode = composeRule.onNodeWithTag("thread_header_contact_number", useUnmergedTree = true)

        titleNode.assertIsDisplayed().assertTextEquals("Dr. Elena Vasquez")
        numberNode.assertIsDisplayed().assertTextEquals("+1 (415) 555-0194")

        val titleBounds = titleNode.getUnclippedBoundsInRoot()
        val numberBounds = numberNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected generous contact title width (>=200.dp), got ${titleBounds.width}",
            titleBounds.width >= 200.dp
        )
        assertTrue(
            "Expected phone number below title: number.top=${numberBounds.top}, title.bottom=${titleBounds.bottom}",
            numberBounds.top >= titleBounds.bottom - 2.dp
        )

        val actionTags = listOf(
            "thread_top_theme_button",
            "thread_translate_toggle_button",
            "thread_top_block_button",
            "thread_top_more_button"
        )
        for (tag in actionTags) {
            val actionBounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue(
                "Expected $tag (top=${actionBounds.top}) to sit below contact title (bottom=${titleBounds.bottom})",
                actionBounds.top >= titleBounds.bottom
            )
        }
    }

    @Test
    fun threadHeader_unnamedSender_displaysPhoneNumberClearlyAsPrimaryTitle() {
        val repo = VelaRepository(seedSampleData = false)
        val saved = repo.onIncomingSms(
            senderAddress = "+1 (650) 555-0148",
            body = "Quick question",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first

        composeRule.setContent {
            MaterialTheme {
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

        val titleNode = composeRule.onNodeWithTag("thread_header_contact_title", useUnmergedTree = true)
        titleNode.assertIsDisplayed().assertTextEquals("+1 (650) 555-0148")
        assertTrue(
            "Expected generous phone number width (>=200.dp), got ${titleNode.getUnclippedBoundsInRoot().width}",
            titleNode.getUnclippedBoundsInRoot().width >= 200.dp
        )
        composeRule.onNodeWithTag("thread_header_contact_number", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    @Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h780dp-xhdpi")
    fun threadHeader_compact360dpScreen_stillGivesGenerousWidthForNameAndNumber() {
        val repo = VelaRepository(seedSampleData = false)
        repo.getOrCreateConversation(
            address = "+1 (408) 555-0123",
            displayName = "Marcus Holloway"
        )
        val saved = repo.onIncomingSms(
            senderAddress = "+1 (408) 555-0123",
            body = "See you at 6",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first

        composeRule.setContent {
            MaterialTheme {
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

        val titleNode = composeRule.onNodeWithTag("thread_header_contact_title", useUnmergedTree = true)
        val numberNode = composeRule.onNodeWithTag("thread_header_contact_number", useUnmergedTree = true)
        titleNode.assertIsDisplayed().assertTextEquals("Marcus Holloway")
        numberNode.assertIsDisplayed().assertTextEquals("+1 (408) 555-0123")
        assertTrue(
            "Expected wide contact title (>=165.dp) even on 360dp phone, got ${titleNode.getUnclippedBoundsInRoot().width}",
            titleNode.getUnclippedBoundsInRoot().width >= 165.dp
        )
    }

    @Test
    fun threadHeader_keepsContactNameAndNumberVisibleDuringInThreadSearch() {
        val repo = VelaRepository(seedSampleData = false)
        repo.getOrCreateConversation(
            address = "+1 (212) 555-0177",
            displayName = "Maya Chen"
        )
        val saved = repo.onIncomingSms(
            senderAddress = "+1 (212) 555-0177",
            body = "Confirmation code 9921",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first

        composeRule.setContent {
            MaterialTheme {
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

        composeRule.onNodeWithTag("thread_top_more_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Search in thread").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Search in thread...").performTextInput("9921")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("thread_header_contact_title", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("Maya Chen")
        composeRule.onNodeWithTag("thread_header_contact_number", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("+1 (212) 555-0177")
    }
}
