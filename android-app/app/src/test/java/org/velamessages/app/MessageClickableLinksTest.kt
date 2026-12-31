package org.velamessages.app

import android.app.Application
import android.content.Intent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.style.TextDecoration
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.ui.components.MESSAGE_LINK_TAG
import org.velamessages.app.ui.components.buildLinkifiedMessageText
import org.velamessages.app.ui.components.extractMessageLinks
import org.velamessages.app.ui.screens.ThreadScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class MessageClickableLinksTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val threeMapsBody = """
        https://maps.app.goo.gl/noxqvqR4cLLtRrF4A?g_st=ac
        https://maps.app.goo.gl/Nks59ScEsWjporQK6?g_st=ac

        https://maps.app.goo.gl/ASa8d6VMuwoXoZeX7?g_st=ac
    """.trimIndent()

    @Test
    fun extractMessageLinks_extractsMultipleMapsLinks_www_bareDomains_andSkipsEmailsAndVersions() {
        val sample = """
            $threeMapsBody
            Also visit www.nasa.gov/image-of-the-day/, check 499apps.com/vela!
            Wiki: https://en.wikipedia.org/wiki/Moon_(disambiguation).
            Contact support@499apps.com about v1.2.28.
        """.trimIndent()

        val links = extractMessageLinks(sample)
        val urls = links.map { it.normalizedUrl }
        assertEquals(
            listOf(
                "https://maps.app.goo.gl/noxqvqR4cLLtRrF4A?g_st=ac",
                "https://maps.app.goo.gl/Nks59ScEsWjporQK6?g_st=ac",
                "https://maps.app.goo.gl/ASa8d6VMuwoXoZeX7?g_st=ac",
                "https://www.nasa.gov/image-of-the-day/",
                "https://499apps.com/vela",
                "https://en.wikipedia.org/wiki/Moon_(disambiguation)"
            ),
            urls
        )
    }

    @Test
    fun buildLinkifiedMessageText_appliesUnderlineAndUrlAnnotationToEveryLink() {
        val annotated = buildLinkifiedMessageText(threeMapsBody, Color(0xFFE0F2FE))
        val urlAnnotations = annotated.getStringAnnotations(MESSAGE_LINK_TAG, 0, annotated.length)
        assertEquals(3, urlAnnotations.size)
        assertEquals("https://maps.app.goo.gl/noxqvqR4cLLtRrF4A?g_st=ac", urlAnnotations[0].item)
        assertEquals("https://maps.app.goo.gl/Nks59ScEsWjporQK6?g_st=ac", urlAnnotations[1].item)
        assertEquals("https://maps.app.goo.gl/ASa8d6VMuwoXoZeX7?g_st=ac", urlAnnotations[2].item)

        val underlinedSpans = annotated.spanStyles.filter { it.item.textDecoration == TextDecoration.Underline }
        assertEquals(3, underlinedSpans.size)
    }

    @Test
    fun threadScreen_multipleLinksInBubble_eachLinkOpensExactUrlViaActionView() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)
        val repo = VelaRepository(seedSampleData = false)
        val msg = repo.onIncomingSms(
            senderAddress = "+14155550155",
            body = threeMapsBody,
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
                    conversationId = msg.conversationId,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        val textNode = composeRule.onNodeWithTag("message_text_${msg.id}", useUnmergedTree = true)
            .fetchSemanticsNode()
        val actions = textNode.config[SemanticsActions.CustomActions]
        assertEquals(3, actions.size)

        val expected = listOf(
            "https://maps.app.goo.gl/noxqvqR4cLLtRrF4A?g_st=ac",
            "https://maps.app.goo.gl/Nks59ScEsWjporQK6?g_st=ac",
            "https://maps.app.goo.gl/ASa8d6VMuwoXoZeX7?g_st=ac"
        )
        for ((idx, url) in expected.withIndex()) {
            assertTrue("Action $idx should invoke link", actions[idx].action())
            val started = shadowApp.nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, started.action)
            assertEquals(url, started.dataString)
        }
        assertNull(shadowApp.nextStartedActivity)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun threadScreen_linkOnlyBubble_longPressOpensReactionsAndDoubleTapEnablesSelection() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)
        val repo = VelaRepository(seedSampleData = false)
        val conv = repo.getOrCreateConversation("+14155550166", displayName = "Travel Buddy")
        val msg = repo.queueOutgoingMessage(
            conversationId = conv.id,
            body = threeMapsBody,
            sim = null,
            transport = org.velamessages.app.data.MessageTransport.SMS,
            pendingUndo = false
        )
        assertEquals(MessageDirection.OUTGOING, msg.direction)

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = conv.id,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Long-press on link bubble opens reactions menu, NOT a browser Intent
        composeRule.onNodeWithTag("message_text_${msg.id}", useUnmergedTree = true)
            .performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reaction_more_emojis_button").assertIsDisplayed()
        assertNull(shadowApp.nextStartedActivity)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun threadScreen_linkOnlyBubble_doubleTapEnablesTextSelectionWithoutOpeningBrowser() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)
        val repo = VelaRepository(seedSampleData = false)
        val conv = repo.getOrCreateConversation("+14155550177", displayName = "Alex")
        val msg = repo.queueOutgoingMessage(
            conversationId = conv.id,
            body = threeMapsBody,
            sim = null,
            transport = org.velamessages.app.data.MessageTransport.SMS,
            pendingUndo = false
        )

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = conv.id,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("message_text_${msg.id}", useUnmergedTree = true)
            .performTouchInput { doubleClick(delayMillis = 120L) }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()
        assertTrue(
            composeRule.onAllNodesWithTag("text_selection_active_hint", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
        assertNull(shadowApp.nextStartedActivity)
    }
}
