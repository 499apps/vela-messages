package org.velamessages.app

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.VelaBackupCrypto
import org.velamessages.app.data.VelaLocalDatabase
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.platform.translation.TranslationResult
import org.velamessages.app.platform.translation.VelaTranslationService
import org.velamessages.app.ui.screens.ThreadScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class PinnedSnippetsAndTranslateTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun pinnedSnippets_sqlitePersistenceCrudAndBackupRoundTrip() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val dbName = "pinned_snippets_test.db"
        context.deleteDatabase(dbName)
        val db = VelaLocalDatabase(context, databaseName = dbName)
        try {
            val repo = VelaRepository(seedSampleData = false, localDb = db, asyncInit = false)
            val created = repo.savePinnedSnippet("Home Address", "123 Vela Way, Austin, TX")
            assertEquals("Home Address", created.title)
            assertEquals(1, repo.pinnedSnippets.value.size)

            repo.savePinnedSnippet("Home", "123 Vela Way, Suite 4", existingId = created.id)
            repo.markPinnedSnippetUsed(created.id)
            assertEquals(1, repo.pinnedSnippets.value.first().useCount)

            // Give IO persistence a brief moment to commit
            val deadline = System.currentTimeMillis() + 2_000L
            while (db.loadSnapshot().pinnedSnippets.isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(20L)
            }

            val reloaded = db.loadSnapshot().pinnedSnippets
            assertEquals(1, reloaded.size)
            assertEquals("Home", reloaded.first().title)
            assertEquals("123 Vela Way, Suite 4", reloaded.first().body)

            // Encrypted backup JSON round-trip preserves pinnedSnippets
            val json = VelaBackupCrypto.snapshotToJson(repo.exportPersistedSnapshot())
            val restored = VelaBackupCrypto.snapshotFromJson(json)
            assertEquals(1, restored.pinnedSnippets.size)
            assertEquals("Home", restored.pinnedSnippets.first().title)

            repo.deletePinnedSnippet(created.id)
            assertTrue(repo.pinnedSnippets.value.isEmpty())
        } finally {
            db.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun translationService_parsesGtxAndMyMemoryResponsesAndCachesResults() = runBlocking {
        VelaTranslationService.clearCache()
        val gtxJson = """[[["Hello ","Hola ",null,null,10],["friend","amigo",null,null,10]],null,"es"]"""
        val gtxParsed = VelaTranslationService.parseGtxResponse(gtxJson)
        assertNotNull(gtxParsed)
        assertEquals("Hello friend", gtxParsed!!.first)
        assertEquals("es", gtxParsed.second)

        val myMemJson = """{"responseStatus":200,"responseData":{"translatedText":"Buenos días","detectedLanguage":"en"}}"""
        assertEquals("Buenos días", VelaTranslationService.parseMyMemoryResponse(myMemJson))

        val myMemErrJson = """{"responseStatus":403,"responseData":{"translatedText":"PLEASE SELECT TWO DISTINCT LANGUAGES"}}"""
        assertEquals(null, VelaTranslationService.parseMyMemoryResponse(myMemErrJson))

        assertEquals("autodetect|en", VelaTranslationService.resolveMyMemoryLangPair("auto", "en"))
        assertEquals("en|es", VelaTranslationService.resolveMyMemoryLangPair("en", "es"))
        assertTrue(VelaTranslationService.HTTP_USER_AGENT.contains("Mozilla/5.0"))
        assertTrue(!VelaTranslationService.HTTP_USER_AGENT.contains("Dalvik"))

        var calls = 0
        try {
            VelaTranslationService.overrideTranslatorForTest =
                org.velamessages.app.platform.translation.VelaTranslator { text, src, tgt, _ ->
                    calls++
                    TranslationResult(translatedText = "[$src->$tgt] $text", provider = "fake")
                }
            val r1 = VelaTranslationService.translate("Hola", sourceLang = "auto", targetLang = "en")
            val r2 = VelaTranslationService.translate("Hola", sourceLang = "auto", targetLang = "en")
            assertEquals("[auto->en] Hola", r1.translatedText)
            assertEquals(r1.translatedText, r2.translatedText)
            assertEquals("Second identical call must hit LRU cache", 1, calls)
        } finally {
            VelaTranslationService.overrideTranslatorForTest = null
            VelaTranslationService.clearCache()
        }
    }

    @Test
    fun threadScreen_pinnedSnippetsCreateAndInsertIntoComposer() {
        val repo = VelaRepository(seedSampleData = false)
        val saved = repo.onIncomingSms(
            senderAddress = "+14155550155",
            body = "Where are you?",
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

        // Open Pinned Snippets sheet and create a reusable snippet
        composeRule.onNodeWithTag("composer_pinned_snippets_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pinned_snippets_add_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pinned_snippet_title_input").performTextInput("ETA")
        composeRule.onNodeWithTag("pinned_snippet_body_input").performTextInput("On my way in 10 mins!")
        composeRule.onNodeWithTag("pinned_snippet_save_button").performClick()
        composeRule.waitForIdle()

        val snippet = repo.pinnedSnippets.value.first()
        composeRule.onNodeWithTag("pinned_snippet_item_${snippet.id}").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("composer_text_field")
            .assertTextContains("On my way in 10 mins!", substring = true)
    }

    @Test
    fun threadScreen_translateModeShowsTOnReceivedMessagesAndTwoColumnTranslator() {
        VelaTranslationService.clearCache()
        VelaTranslationService.overrideTranslatorForTest =
            org.velamessages.app.platform.translation.VelaTranslator { text, _, tgt, _ ->
                TranslationResult(translatedText = "[${tgt.uppercase()}] $text", provider = "test")
            }
        try {
            val repo = VelaRepository(seedSampleData = false)
            val incoming = repo.onIncomingSms(
                senderAddress = "+14155550177",
                body = "Hola amigo",
                sentAtMs = 1_000L,
                receivedAtMs = 1_000L,
                simSubscriptionId = 1,
                simSlot = 0
            )!!.first
            val outgoing = repo.queueOutgoingMessage(
                conversationId = incoming.conversationId,
                body = "Hey there",
                sim = null,
                transport = MessageTransport.SMS,
                pendingUndo = false
            )
            val undoController = UndoSendController(repo)

            composeRule.setContent {
                MaterialTheme {
                    ThreadScreen(
                        activity = null,
                        repository = repo,
                        undoSendController = undoController,
                        conversationId = incoming.conversationId,
                        onBack = {}
                    )
                }
            }
            composeRule.waitForIdle()

            // Toggle Translate Mode on
            composeRule.onNodeWithTag("thread_translate_toggle_button").performClick()
            composeRule.waitForIdle()

            // "T" button appears ONLY on received message, NOT on outgoing message
            composeRule.onNodeWithTag("translate_msg_btn_${incoming.id}").assertIsDisplayed()
            composeRule.onNodeWithTag("translate_msg_btn_${outgoing.id}").assertDoesNotExist()

            // Tap "T" on received message to translate into user's receive language (en)
            composeRule.onNodeWithTag("translate_msg_btn_${incoming.id}").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                runCatching {
                    composeRule.onNodeWithText("[EN] Hola amigo").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            composeRule.onNodeWithTag("translated_msg_text_${incoming.id}", useUnmergedTree = true).assertIsDisplayed()

            // 2-Column translator panel is displayed & live-translates left -> right
            composeRule.onNodeWithTag("translate_two_column_panel").assertIsDisplayed()
            composeRule.onNodeWithTag("translate_left_input").performTextInput("Good morning")
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                runCatching {
                    composeRule.onNodeWithText("[ES] Good morning").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            // Copy translation puts translated text onto clipboard
            composeRule.onNodeWithTag("translate_copy_button").performClick()
            composeRule.waitForIdle()
            val ctx = ApplicationProvider.getApplicationContext<Application>()
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            assertEquals("[ES] Good morning", cm.primaryClip?.getItemAt(0)?.text?.toString())

            // Use in Chat inserts translation straight into composer
            composeRule.onNodeWithTag("translate_insert_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("composer_text_field")
                .assertTextContains("[ES] Good morning", substring = true)
        } finally {
            VelaTranslationService.overrideTranslatorForTest = null
            VelaTranslationService.clearCache()
        }
    }

    @Test
    fun threadScreen_composerActionsSitBelowWideMessageField() {
        val repo = VelaRepository(seedSampleData = false)
        val saved = repo.onIncomingSms(
            senderAddress = "+14155550188",
            body = "Testing composer layout",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first
        val undoController = UndoSendController(repo)

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = undoController,
                    conversationId = saved.conversationId,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        val fieldBounds = composeRule.onNodeWithTag("composer_text_field").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected wide message entry field (>=220.dp), got ${fieldBounds.width}",
            fieldBounds.width >= 220.dp
        )

        val actionTags = listOf(
            "composer_attach_button",
            "composer_emoji_gif_button",
            "composer_pinned_snippets_button",
            "composer_schedule_button"
        )
        for (tag in actionTags) {
            val btnBounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue(
                "Expected $tag (top=${btnBounds.top}) to sit below message field (bottom=${fieldBounds.bottom})",
                btnBounds.top >= fieldBounds.bottom
            )
        }
    }
}
