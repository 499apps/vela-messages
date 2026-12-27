package org.velamessages.app

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.ui.components.EnglishTextFormatting
import org.velamessages.app.ui.screens.ThreadScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class EnglishCapitalizationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun typeCharByChar(input: String): String {
        var text = ""
        for (ch in input) {
            text = EnglishTextFormatting.applyIncrementalEdit(text, ch.toString())
        }
        return text
    }

    @Test
    fun englishRules_capitalizesStartOfMessageAfterPunctuationAndNewline() {
        val sample = "hello there. how are you? great! thanks.\nsee you soon."
        val expected = "Hello there. How are you? Great! Thanks.\nSee you soon."

        assertEquals(expected, typeCharByChar(sample))
        assertEquals(expected, EnglishTextFormatting.applyIncrementalEdit("", sample))
        assertEquals("\"Hi there", typeCharByChar("\"hi there"))
    }

    @Test
    fun englishRules_capitalizesStandalonePronounIAndContractions() {
        val sample = "hi, i think i'm ready and i'll bring it in is fine."
        val expected = "Hi, I think I'm ready and I'll bring it in is fine."

        assertEquals(expected, typeCharByChar(sample))
        assertEquals(expected, EnglishTextFormatting.applyIncrementalEdit("", sample))
    }

    @Test
    fun englishRules_preservesAbbreviationsUrlsEmailsAndDecimals() {
        val sample = "meet dr. smith at 4.50 or visit example.com or e.g. test.user@gmail.com"
        val expected = "Meet dr. smith at 4.50 or visit example.com or e.g. test.user@gmail.com"
        assertEquals(expected, typeCharByChar(sample))

        val withScheme = "check https://499apps.com today"
        assertEquals("Check https://499apps.com today", typeCharByChar(withScheme))
    }

    @Test
    fun threadScreenComposer_appliesEnglishSentenceCapitalizationLive() {
        val repo = VelaRepository(seedSampleData = false)
        val saved = repo.onIncomingSms(
            senderAddress = "+14155550123",
            body = "Ping",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!
        val undoController = UndoSendController(repo)

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = undoController,
                    conversationId = saved.first.conversationId,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        val composer = composeRule.onNodeWithTag("composer_text_field")
        composer.performClick()
        composer.performTextInput("hello. ")
        composer.performTextInput("how are you? ")
        composer.performTextInput("i'm good.")
        composeRule.waitForIdle()

        composer.assertTextEquals("Hello. How are you? I'm good.")
    }
}
