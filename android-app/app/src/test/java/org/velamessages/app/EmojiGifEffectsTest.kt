package org.velamessages.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.AppSettings
import org.velamessages.app.data.EmojiCatalog
import org.velamessages.app.data.EmojiCategory
import org.velamessages.app.data.Gif89aEncoder
import org.velamessages.app.data.VELA_GIF_CATEGORIES
import org.velamessages.app.data.VELA_GIF_PRESETS
import org.velamessages.app.data.parseOpenGraphMeta
import org.velamessages.app.data.searchGifPresets
import org.velamessages.app.ui.components.EmojiGifPickerSheet
import org.velamessages.app.ui.components.ReactionPickerSheet
import org.velamessages.app.ui.components.ScreenEffectKind
import org.velamessages.app.ui.components.detectScreenEffect
import org.velamessages.app.ui.theme.VelaTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class EmojiGifEffectsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun emojiCatalog_hasRichCoverageAcrossAllCategoriesAndSearch() {
        assertTrue(
            "Expected 300+ emojis, got ${EmojiCatalog.entries.size}",
            EmojiCatalog.entries.size >= 300
        )
        EmojiCategory.entries
            .filter { it != EmojiCategory.RECENT }
            .forEach { category ->
                val count = EmojiCatalog.search("", category = category).size
                assertTrue("Category ${category.label} must be populated (got $count)", count >= 20)
            }

        val rocketHits = EmojiCatalog.search("rocket")
        assertTrue("Expected rocket search to include 🚀", rocketHits.any { it.emoji == "🚀" })

        val pizzaHits = EmojiCatalog.search("pizza")
        assertTrue("Expected pizza search to include 🍕", pizzaHits.any { it.emoji == "🍕" })

        assertEquals("👨‍👩‍👧‍👦", EmojiCatalog.extractCustomEmojiFromInput("👨‍👩‍👧‍👦"))
        assertEquals("🇺🇸", EmojiCatalog.extractCustomEmojiFromInput("🇺🇸"))
        assertNull(EmojiCatalog.extractCustomEmojiFromInput("hello world"))
    }

    @Test
    fun gif89aEncoder_emitsValidHeaderLoopFourFramesAndTrailer() {
        val w = 48
        val h = 36
        val frames = List(4) { f ->
            IntArray(w * h) { idx ->
                val x = idx % w
                val y = idx / w
                val r = ((x * 5 + f * 40) and 0xFF)
                val g = ((y * 6 + f * 25) and 0xFF)
                val b = ((f * 60 + 80) and 0xFF)
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        val startedNs = System.nanoTime()
        val gif = Gif89aEncoder.encode(w, h, frames, delayCs = 10)
        val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L

        assertTrue("GIF encoding took too long: ${elapsedMs}ms", elapsedMs < 3_000L)
        assertTrue("GIF payload unexpectedly small: ${gif.size}", gif.size > 800)

        val header = String(gif, 0, 6, Charsets.US_ASCII)
        assertEquals("GIF89a", header)
        assertEquals(0x3B.toByte(), gif.last())

        val ascii = String(gif, Charsets.ISO_8859_1)
        assertTrue("Missing NETSCAPE2.0 loop extension", ascii.contains("NETSCAPE2.0"))

        var gceCount = 0
        for (i in 0..gif.size - 4) {
            if (gif[i] == 0x21.toByte() &&
                gif[i + 1] == 0xF9.toByte() &&
                gif[i + 2] == 0x04.toByte() &&
                gif[i + 3] == 0x04.toByte()
            ) {
                gceCount++
            }
        }
        assertEquals("Expected 4 Graphic Control Extensions", 4, gceCount)
    }

    @Test
    fun gifPresets_searchAndCategoriesWork() {
        assertEquals(24, VELA_GIF_PRESETS.size)
        assertTrue(VELA_GIF_PRESETS.any { it.id == "party_time" })
        VELA_GIF_CATEGORIES.forEach { category ->
            assertTrue(
                "Expected presets for category $category",
                searchGifPresets("", category).isNotEmpty()
            )
        }
        val hits = searchGifPresets("confetti", "Celebrate")
        assertTrue(hits.any { it.id == "party_time" })
    }

    @Test
    fun screenEffectDetector_mapsCelebratoryMessages() {
        assertEquals(ScreenEffectKind.CONFETTI, detectScreenEffect("Congrats on the launch! 🎉"))
        assertEquals(ScreenEffectKind.HEARTS, detectScreenEffect("I love you so much!"))
        assertEquals(ScreenEffectKind.FIREWORKS, detectScreenEffect("Happy New Year 2027!"))
        assertNull(detectScreenEffect("Can you pick up milk on the way home?"))
    }

    @Test
    fun openGraphParser_handlesOgTagsTitleFallbackEntitiesAndRejectsHttp() {
        val ogHtml = """
            <html><head>
            <meta property="og:title" content="Vela &amp; Friends &quot;Launch&quot;" />
            <meta content="Private &#39;fast&#39; SMS &lt;app&gt;" property="og:description" />
            <meta property="og:site_name" content="Vela Blog" />
            </head></html>
        """.trimIndent()
        val parsed = parseOpenGraphMeta("https://velamessages.org/release", ogHtml)
        assertNotNull(parsed)
        assertEquals("Vela & Friends \"Launch\"", parsed?.title)
        assertEquals("Private 'fast' SMS <app>", parsed?.description)
        assertEquals("Vela Blog", parsed?.siteName)

        val fallbackHtml = "<html><head><title>Plain &amp; Simple</title></head></html>"
        val fallback = parseOpenGraphMeta("https://example.com/page", fallbackHtml)
        assertNotNull(fallback)
        assertEquals("Plain & Simple", fallback?.title)

        assertNull(parseOpenGraphMeta("http://insecure.example.com/page", ogHtml))
    }

    @Test
    fun reactionPickerSheet_expandsAndSelectsRocketEmoji() {
        var selectedEmoji: String? = null
        composeRule.setContent {
            VelaTheme(settings = AppSettings()) {
                ReactionPickerSheet(
                    recentEmojis = EmojiCatalog.defaultRecentEmojis,
                    onSelectEmoji = { selectedEmoji = it },
                    onReply = {},
                    onMessageInfo = {},
                    onDismiss = {},
                    onStar = {},
                    onForward = {}
                )
            }
        }

        composeRule.onNodeWithTag("reaction_more_emojis_button").performClick()
        composeRule.onNodeWithTag("reaction_full_emoji_picker").assertIsDisplayed()
        composeRule.onNodeWithTag("reaction_emoji_search_field").performTextInput("rocket")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("🚀").performClick()
        assertEquals("🚀", selectedEmoji)
    }

    @Test
    fun emojiGifPickerSheet_searchesEmojiSwitchesToGifAndCreatesCustomGif() {
        var createdText: String? = null
        composeRule.setContent {
            VelaTheme(settings = AppSettings()) {
                EmojiGifPickerSheet(
                    recentEmojis = EmojiCatalog.defaultRecentEmojis,
                    onEmojiSelected = {},
                    onGifPresetSelected = {},
                    onCreateCustomGif = { createdText = it },
                    onBrowseDeviceGif = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("emoji_gif_picker_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("emoji_search_field").performTextInput("pizza")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("🍕").assertIsDisplayed()

        composeRule.onNodeWithTag("picker_tab_gif").performClick()
        composeRule.onNodeWithTag("gif_grid").assertIsDisplayed()
        composeRule.onNodeWithTag("gif_preset_party_time").assertIsDisplayed()

        composeRule.onNodeWithTag("gif_search_field").performTextInput("SHIP IT")
        composeRule.onNodeWithTag("create_custom_gif_button").performClick()
        assertEquals("SHIP IT", createdText)
    }
}
