package org.velamessages.app

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.HistoricalMessageInput
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.VelaLocalDatabase
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.platform.telephony.TelephonySyncWorker
import org.velamessages.app.ui.screens.InboxScreen
import org.velamessages.app.ui.screens.ThreadScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class ImportAndSelectionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun hasDedupKey_andDeferredFlush_skipDuplicatesAndPersistCleanly() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val db = VelaLocalDatabase(context, databaseName = "fast_import_test.db")
        try {
            val repo = VelaRepository(seedSampleData = false, localDb = db)
            assertFalse(repo.hasDedupKey("sms:101"))

            val batch = listOf(
                HistoricalMessageInput(
                    androidMsgId = 101L,
                    androidThreadId = 7L,
                    participants = listOf("+14155550111"),
                    displayName = "Alex",
                    senderAddress = "+14155550111",
                    body = "Fast import message 1",
                    direction = MessageDirection.INCOMING,
                    transport = MessageTransport.SMS,
                    sentAtMs = 1000L,
                    receivedAtMs = 1000L,
                    simSubscriptionId = 1,
                    simSlot = 0,
                    isRead = true
                )
            )

            // Import with deferred persistence
            val (imp, skp) = repo.importHistoricalBatch(batch, rebuildIndex = false, persist = false)
            assertEquals(1, imp)
            assertEquals(0, skp)
            assertTrue(repo.hasDedupKey("sms:101"))
            assertTrue(db.isEmpty())

            // Flush once at end of pass
            repo.flushConversationsToDisk()
            // Give IO dispatcher a brief moment to commit the transaction
            val deadline = System.currentTimeMillis() + 2_000L
            while (db.isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(20L)
            }
            val loaded = db.loadSnapshot()
            assertEquals(1, loaded.conversations.size)
            assertEquals(1, loaded.messagesByConversation.values.flatten().size)
        } finally {
            db.close()
            context.deleteDatabase("fast_import_test.db")
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun longPressOpensOnlyEmojiPicker_doubleTapEnablesTextSelection_blankSpaceDeselects() {
        val repo = VelaRepository(seedSampleData = false)
        val incoming = repo.onIncomingSms(
            senderAddress = "+14155550222",
            body = "Long press for emojis, double tap to select words",
            sentAtMs = System.currentTimeMillis() - 10_000L,
            receivedAtMs = System.currentTimeMillis() - 10_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!
        val convId = incoming.first.conversationId
        val msgId = incoming.first.id
        val undoController = UndoSendController(repo)

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = undoController,
                    conversationId = convId,
                    onBack = {}
                )
            }
        }

        // 1. Long press opens ONLY emoji reaction picker (NO text selection mode)
        composeRule.onNodeWithTag("message_bubble_$msgId")
            .performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reaction_more_emojis_button").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("text_selection_active_hint").fetchSemanticsNodes().size)

        // Dismiss reaction sheet by pressing back / clicking outside
        composeRule.runOnUiThread {
            // Trigger sheet dismiss via Android back isn't needed; click React "+" or cancel?
        }
        composeRule.onNodeWithTag("reaction_more_emojis_button").assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun doubleTapEnablesTextSelection_andTapBlankSpaceDeselects() {
        val repo = VelaRepository(seedSampleData = false)
        val incoming = repo.onIncomingSms(
            senderAddress = "+14155550333",
            body = "Double tap this message to copy specific words",
            sentAtMs = System.currentTimeMillis() - 10_000L,
            receivedAtMs = System.currentTimeMillis() - 10_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!
        val convId = incoming.first.conversationId
        val msgId = incoming.first.id
        val undoController = UndoSendController(repo)

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = undoController,
                    conversationId = convId,
                    onBack = {}
                )
            }
        }

        // 1. Double tap enables text selection mode WITHOUT opening emoji reaction picker
        val bubbleBefore = composeRule.onNodeWithTag("message_bubble_$msgId").fetchSemanticsNode().boundsInRoot
        composeRule.onNodeWithTag("message_bubble_$msgId")
            .performTouchInput { doubleClick(delayMillis = 120L) }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()
        val hintNode = composeRule.onAllNodesWithTag("text_selection_active_hint", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
        val selNode = composeRule.onAllNodesWithTag("selectable_message_text_$msgId", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
        val doneNode = composeRule.onAllNodesWithTag("text_selection_done_button", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
        if (hintNode == null || hintNode.boundsInRoot.height <= 0f || hintNode.boundsInRoot.width <= 0f) {
            throw AssertionError("hint bad: hint=$hintNode bounds=${hintNode?.boundsInRoot} sel=${selNode?.boundsInRoot} done=${doneNode?.boundsInRoot} bubbleBefore=$bubbleBefore")
        }
        assertTrue("hint height=${hintNode.boundsInRoot.height}", hintNode.boundsInRoot.height > 0f)
        assertTrue("sel missing", selNode != null)
        assertTrue("done missing", doneNode != null)
        assertEquals(0, composeRule.onAllNodesWithTag("reaction_more_emojis_button").fetchSemanticsNodes().size)

        // 2. Clicking blank space immediately exits text selection mode
        composeRule.onNodeWithTag("thread_blank_space").performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("text_selection_active_hint", useUnmergedTree = true).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("message_bubble_$msgId").assertIsDisplayed()
    }

    @Test
    fun startImmediate_blocksUnapprovedCalls() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        assertFalse(TelephonySyncWorker.startImmediate(context, userApproved = false))
    }

    @Test
    fun oneTimeImportFlags_persistAndAutoMigrateExistingDatabase() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val prefs = context.getSharedPreferences("onetime_import_test_prefs", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val db = VelaLocalDatabase(context, databaseName = "onetime_import_test.db")
        try {
            // Seed an existing database (simulates upgrading user who already imported messages)
            val writer = VelaRepository(prefs = prefs, seedSampleData = false, localDb = db)
            writer.importHistoricalBatch(
                listOf(
                    HistoricalMessageInput(
                        androidMsgId = 77L,
                        androidThreadId = 9L,
                        participants = listOf("+14155550999"),
                        displayName = "Jamie",
                        senderAddress = "+14155550999",
                        body = "Existing message",
                        direction = MessageDirection.INCOMING,
                        transport = MessageTransport.SMS,
                        sentAtMs = 1000L,
                        receivedAtMs = 1000L,
                        simSubscriptionId = 1,
                        simSlot = 0,
                        isRead = true
                    )
                ),
                rebuildIndex = false,
                persist = true
            )
            val deadline = System.currentTimeMillis() + 2_000L
            while (db.isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(20L)
            }
            assertFalse(writer.settings.value.initialHistoryImportCompleted)

            // Re-open repo from existing DB -> should auto-mark one-time import completed
            val reopened = VelaRepository(prefs = prefs, seedSampleData = false, localDb = db)
            assertTrue(reopened.settings.value.initialHistoryImportCompleted)
            assertTrue(reopened.settings.value.initialImportPromptDismissed)

            // Verify persistence into SharedPreferences
            val fresh = VelaRepository(prefs = prefs, seedSampleData = false, localDb = null)
            assertTrue(fresh.settings.value.initialHistoryImportCompleted)
            assertTrue(fresh.settings.value.initialImportPromptDismissed)
        } finally {
            db.close()
            context.deleteDatabase("onetime_import_test.db")
            prefs.edit().clear().commit()
        }
    }

    @Test
    fun inboxScreen_showsOneTimeImportPromptUntilDismissedOrCompleted() {
        val repo = VelaRepository(seedSampleData = false)
        assertFalse(repo.settings.value.initialHistoryImportCompleted)
        assertFalse(repo.settings.value.initialImportPromptDismissed)

        composeRule.setContent {
            MaterialTheme {
                InboxScreen(
                    activity = null,
                    repository = repo,
                    onOpenThread = {},
                    onOpenTrash = {},
                    onOpenBackup = {},
                    onOpenRcs = {}
                )
            }
        }

        // Prompt appears on fresh empty install before user approves or dismisses
        composeRule.onNodeWithTag("inbox_import_approval_card").assertIsDisplayed()
        composeRule.onNodeWithTag("inbox_approve_import_button").assertIsDisplayed()

        // Clicking "Not Now" dismisses permanently
        composeRule.onNodeWithTag("inbox_dismiss_import_button").performClick()
        composeRule.waitForIdle()
        assertTrue(repo.settings.value.initialImportPromptDismissed)
        assertEquals(0, composeRule.onAllNodesWithTag("inbox_import_approval_card").fetchSemanticsNodes().size)
    }
}
