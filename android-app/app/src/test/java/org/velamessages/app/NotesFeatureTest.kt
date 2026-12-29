package org.velamessages.app

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.IndexBucket
import org.velamessages.app.data.SearchQuery
import org.velamessages.app.data.VelaBackupCrypto
import org.velamessages.app.data.VelaLocalDatabase
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.ui.screens.InboxScreen
import org.velamessages.app.ui.screens.StarredMessagesScreen
import org.velamessages.app.ui.screens.ThreadScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class NotesFeatureTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun notes_sqlitePersistenceV3ToV4Upgrade_backupRoundTripAndSearch() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val dbName = "notes_v3_to_v4_test.db"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        // Create a legacy v3 schema database WITHOUT the note columns
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { legacyDb ->
            legacyDb.execSQL(
                """
                CREATE TABLE conversations (
                    id TEXT PRIMARY KEY,
                    android_thread_id INTEGER,
                    participants_json TEXT NOT NULL,
                    display_name TEXT,
                    is_group INTEGER NOT NULL DEFAULT 0,
                    category TEXT NOT NULL,
                    category_manual_override INTEGER NOT NULL DEFAULT 0,
                    folder_ids_json TEXT NOT NULL,
                    contact_tag TEXT,
                    is_pinned INTEGER NOT NULL DEFAULT 0,
                    pin_order INTEGER,
                    is_archived INTEGER NOT NULL DEFAULT 0,
                    is_muted INTEGER NOT NULL DEFAULT 0,
                    is_vault_locked INTEGER NOT NULL DEFAULT 0,
                    unread_count INTEGER NOT NULL DEFAULT 0,
                    last_message_id TEXT,
                    last_message_preview TEXT NOT NULL DEFAULT '',
                    last_message_at_ms INTEGER NOT NULL DEFAULT 0,
                    last_sim_slot INTEGER,
                    last_transport TEXT NOT NULL,
                    rcs_capable INTEGER NOT NULL DEFAULT 0,
                    draft_text TEXT,
                    deleted_at_ms INTEGER
                )
                """.trimIndent()
            )
            legacyDb.execSQL(
                """
                CREATE TABLE messages (
                    id TEXT PRIMARY KEY,
                    conversation_id TEXT NOT NULL,
                    android_msg_id INTEGER,
                    rcs_message_id TEXT,
                    sender_address TEXT NOT NULL,
                    recipient_addresses_json TEXT NOT NULL,
                    body TEXT NOT NULL,
                    direction TEXT NOT NULL,
                    status TEXT NOT NULL,
                    transport TEXT NOT NULL,
                    sent_at_ms INTEGER NOT NULL,
                    received_at_ms INTEGER NOT NULL,
                    sim_subscription_id INTEGER,
                    sim_slot INTEGER,
                    is_read INTEGER NOT NULL DEFAULT 1,
                    is_starred INTEGER NOT NULL DEFAULT 0,
                    is_vault_encrypted INTEGER NOT NULL DEFAULT 0,
                    edited_at_ms INTEGER,
                    reply_to_message_id TEXT,
                    deleted_at_ms INTEGER,
                    dedup_key TEXT NOT NULL DEFAULT '',
                    attachments_json TEXT NOT NULL,
                    reactions_json TEXT NOT NULL,
                    error_message TEXT
                )
                """.trimIndent()
            )
            legacyDb.execSQL(
                """
                INSERT INTO conversations (id, participants_json, category, folder_ids_json, last_message_preview, last_message_at_ms, last_transport)
                VALUES ('c_legacy', '["+14155550999"]', 'PERSONAL', '[]', 'Legacy hi', 1000, 'SMS')
                """.trimIndent()
            )
            legacyDb.execSQL(
                """
                INSERT INTO messages (id, conversation_id, sender_address, recipient_addresses_json, body, direction, status, transport, sent_at_ms, received_at_ms, attachments_json, reactions_json)
                VALUES ('m_legacy', 'c_legacy', '+14155550999', '[]', 'Legacy hi', 'INCOMING', 'DELIVERED', 'SMS', 1000, 1000, '[]', '[]')
                """.trimIndent()
            )
            legacyDb.version = 3
        }

        val db = VelaLocalDatabase(context, databaseName = dbName)
        try {
            val repo = VelaRepository(seedSampleData = false, localDb = db, asyncInit = false)
            assertEquals(1, repo.conversations.value.size)
            assertNull(repo.conversations.value.first().note)

            repo.setConversationNote("c_legacy", "  VIP landlord contact  ")
            repo.setMessageNote("c_legacy", "m_legacy", "  Ask about parking spot  ")

            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline) {
                val snap = db.loadSnapshot()
                if (snap.conversations.firstOrNull()?.note == "VIP landlord contact" &&
                    snap.messagesByConversation["c_legacy"]?.firstOrNull()?.note == "Ask about parking spot"
                ) break
                Thread.sleep(20L)
            }

            val reloaded = db.loadSnapshot()
            assertEquals("VIP landlord contact", reloaded.conversations.first().note)
            assertEquals("Ask about parking spot", reloaded.messagesByConversation["c_legacy"]!!.first().note)

            // Search finds both contact note and message note
            assertEquals(1, repo.search(SearchQuery(text = "landlord")).size)
            assertEquals(1, repo.search(SearchQuery(text = "parking")).size)

            // Encrypted backup JSON round-trip preserves both notes
            val json = VelaBackupCrypto.snapshotToJson(repo.exportPersistedSnapshot())
            val restored = VelaBackupCrypto.snapshotFromJson(json)
            assertEquals("VIP landlord contact", restored.conversations.first().note)
            assertEquals("Ask about parking spot", restored.messagesByConversation["c_legacy"]!!.first().note)
        } finally {
            db.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun inbox_longPressSubmenu_addEditAndClearContactNote() {
        val repo = VelaRepository(seedSampleData = false)
        val convId = repo.onIncomingSms(
            senderAddress = "+14155550601",
            body = "Hi there",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first.conversationId

        composeRule.setContent {
            MaterialTheme {
                InboxScreen(
                    activity = null,
                    repository = repo,
                    onOpenThread = {},
                    onOpenTrash = {},
                    onOpenBackup = {},
                    onOpenRcs = {},
                    onOpenStarred = {},
                    onOpenHelp = {},
                    onOpenSettings = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Long-press -> Flag Spam/Block strictly above Add Note
        composeRule.onNodeWithTag("inbox_conv_row_$convId").performTouchInput { longClick() }
        composeRule.waitForIdle()
        val flagTop = composeRule.onNodeWithTag("inbox_submenu_flag_spam_block").getUnclippedBoundsInRoot().top
        val noteTop = composeRule.onNodeWithTag("inbox_submenu_note").getUnclippedBoundsInRoot().top
        assertTrue("Flag as Spam / Block must remain first (above Add Note)", flagTop < noteTop)

        // Add contact note
        composeRule.onNodeWithTag("inbox_submenu_note").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("note_editor_input").performTextInput("Prefers texts after 6 PM")
        composeRule.onNodeWithTag("note_editor_save_button").performClick()
        composeRule.waitForIdle()

        assertEquals("Prefers texts after 6 PM", repo.conversations.value.first { it.id == convId }.note)
        composeRule.onNodeWithTag("inbox_conv_note_$convId", useUnmergedTree = true).assertIsDisplayed()

        // Edit & Remove note
        composeRule.onNodeWithTag("inbox_conv_row_$convId").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inbox_submenu_note").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("note_editor_clear_button").performClick()
        composeRule.waitForIdle()
        assertNull(repo.conversations.value.first { it.id == convId }.note)
    }

    @Test
    fun threadScreen_contactNoteBanner_displaysAndEdits() {
        val repo = VelaRepository(seedSampleData = false)
        val convId = repo.onIncomingSms(
            senderAddress = "+14155550602",
            body = "Ready to meet?",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first.conversationId
        repo.setConversationNote(convId, "Initial contact note")

        composeRule.setContent {
            MaterialTheme {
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

        composeRule.onNodeWithTag("thread_contact_note_banner").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("note_editor_input").performTextClearance()
        composeRule.onNodeWithTag("note_editor_input").performTextInput("Updated contact note")
        composeRule.onNodeWithTag("note_editor_save_button").performClick()
        composeRule.waitForIdle()

        assertEquals("Updated contact note", repo.conversations.value.first { it.id == convId }.note)
        composeRule.onNodeWithText("Note: Updated contact note", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun threadScreen_longPressMessage_addEditAndClearMessageNote() {
        val repo = VelaRepository(seedSampleData = false)
        val msg = repo.onIncomingSms(
            senderAddress = "+14155550603",
            body = "Table booked at 7pm",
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

        composeRule.onNodeWithTag("message_bubble_${msg.id}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        val flagTop = composeRule.onNodeWithTag("message_action_flag_spam_block").getUnclippedBoundsInRoot().top
        val noteTop = composeRule.onNodeWithTag("message_action_note").getUnclippedBoundsInRoot().top
        assertTrue("Flag as Spam / Block must remain first (above Add Note)", flagTop < noteTop)

        composeRule.onNodeWithTag("message_action_note").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("note_editor_input").performTextInput("Confirm reservation #441")
        composeRule.onNodeWithTag("note_editor_save_button").performClick()
        composeRule.waitForIdle()

        assertEquals(
            "Confirm reservation #441",
            repo.messagesByConversation.value[msg.conversationId]!!.first { it.id == msg.id }.note
        )
        composeRule.onNodeWithTag("message_note_badge_${msg.id}", useUnmergedTree = true)
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("note_editor_clear_button").performClick()
        composeRule.waitForIdle()
        assertNull(repo.messagesByConversation.value[msg.conversationId]!!.first { it.id == msg.id }.note)
    }

    @Test
    fun starredMessagesScreen_displaysNotesSearchesNotesAndEditsViaLongPressAndTap() {
        val repo = VelaRepository(seedSampleData = false)
        val msg = repo.onIncomingSms(
            senderAddress = "+14155550604",
            body = "Bring the signed forms",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first
        repo.toggleStarMessage(msg.conversationId, msg.id)
        repo.setConversationNote(msg.conversationId, "CPA Office")
        repo.setMessageNote(msg.conversationId, msg.id, "Checklist item alpha")

        var lastNoteUpdate: Pair<String, String?>? = null
        val starredItems = repo.starredMessages()

        composeRule.setContent {
            MaterialTheme {
                StarredMessagesScreen(
                    starredItems = starredItems,
                    onOpenMessage = { _, _ -> },
                    onUnstar = { _, _ -> },
                    onBack = {},
                    onUpdateMessageNote = { _, msgId, note -> lastNoteUpdate = msgId to note }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("starred_contact_note_${msg.id}", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("starred_msg_note_${msg.id}", useUnmergedTree = true).assertIsDisplayed()

        // Searching by note text finds the starred card
        composeRule.onNodeWithTag("starred_search_input").performTextInput("alpha")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("starred_card_${msg.id}").assertIsDisplayed()

        // Long-press submenu -> Edit Note -> Save
        composeRule.onNodeWithTag("starred_card_${msg.id}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("starred_submenu_note").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("note_editor_input").performTextClearance()
        composeRule.onNodeWithTag("note_editor_input").performTextInput("Updated starred note")
        composeRule.onNodeWithTag("note_editor_save_button").performClick()
        composeRule.waitForIdle()
        assertEquals(msg.id to "Updated starred note", lastNoteUpdate)

        // Tap quick Note button -> Remove Note -> callback receives null
        composeRule.onNodeWithTag("starred_note_btn_${msg.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("note_editor_clear_button").performClick()
        composeRule.waitForIdle()
        assertEquals(msg.id to null, lastNoteUpdate)
    }

    @Test
    fun starredMessages_repositoryIntegration_propagatesMessageNote() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val dbName = "starred_notes_repo_test.db"
        context.deleteDatabase(dbName)
        val db = VelaLocalDatabase(context, databaseName = dbName)
        try {
            val repo = VelaRepository(seedSampleData = false, localDb = db, asyncInit = false)
            val msg = repo.onIncomingSms(
                senderAddress = "+14155550605",
                body = "Flight confirmation ZX92",
                sentAtMs = 5_000L,
                receivedAtMs = 5_000L,
                simSubscriptionId = 1,
                simSlot = 0
            )!!.first
            repo.toggleStarMessage(msg.conversationId, msg.id)
            repo.setMessageNote(msg.conversationId, msg.id, "Check in 24h early")

            val starred = repo.starredMessages()
            assertEquals(1, starred.size)
            assertEquals("Check in 24h early", starred.first().second.note)

            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline) {
                val loaded = db.loadSnapshot().messagesByConversation[msg.conversationId]?.firstOrNull()
                if (loaded?.note == "Check in 24h early" && loaded.isStarred) break
                Thread.sleep(20L)
            }
            val loaded = db.loadSnapshot().messagesByConversation[msg.conversationId]!!.first()
            assertTrue(loaded.isStarred)
            assertEquals("Check in 24h early", loaded.note)
        } finally {
            db.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun rotaryMenu_includesNotesOrbInInboxAndThread_withLiveCountsAndSearch() {
        val repo = VelaRepository(seedSampleData = false)
        val m1 = repo.onIncomingSms(
            senderAddress = "+14155550701",
            body = "Booking confirmation",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first
        val m2 = repo.onIncomingSms(
            senderAddress = "+14155550702",
            body = "House sitting details",
            sentAtMs = 2_000L,
            receivedAtMs = 2_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first
        repo.setConversationNote(m1.conversationId, "Call before Friday")
        repo.setMessageNote(m1.conversationId, m1.id, "Passport renewal #901")
        repo.setMessageNote(m2.conversationId, m2.id, "Garage door PIN")

        assertEquals(3, repo.indexBucketCounts()[IndexBucket.NOTES])
        assertEquals(2, repo.conversationIndexBucketCounts(m1.conversationId)[IndexBucket.NOTES])
        assertEquals(3, repo.searchIndexedBucket(IndexBucket.NOTES, "").size)
        assertEquals(1, repo.searchIndexedBucket(IndexBucket.NOTES, "passport").size)
        assertEquals(1, repo.searchIndexedBucket(IndexBucket.NOTES, "Friday").size)
        assertEquals(1, repo.searchConversationIndexedBucket(m1.conversationId, IndexBucket.NOTES, "passport").size)
        assertEquals(0, repo.searchConversationIndexedBucket(m1.conversationId, IndexBucket.NOTES, "Garage").size)

        val showThread = androidx.compose.runtime.mutableStateOf(false)
        composeRule.setContent {
            MaterialTheme {
                if (!showThread.value) {
                    InboxScreen(
                        activity = null,
                        repository = repo,
                        onOpenThread = {},
                        onOpenTrash = {},
                        onOpenBackup = {},
                        onOpenRcs = {},
                        onOpenStarred = {},
                        onOpenHelp = {},
                        onOpenSettings = {}
                    )
                } else {
                    ThreadScreen(
                        activity = null,
                        repository = repo,
                        undoSendController = UndoSendController(repo),
                        conversationId = m1.conversationId,
                        onBack = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Inbox rotary menu contains Notes orb
        composeRule.onNodeWithTag("small_rotary_fab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rotary_orb_notes", useUnmergedTree = true).assertExists()

        // Thread rotary menu also contains Notes orb
        composeRule.runOnUiThread { showThread.value = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("small_rotary_fab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rotary_orb_notes", useUnmergedTree = true).assertExists()
    }

    @Test
    fun inboxRotary_selectNotesBucket_displaysAndFiltersContactAndMessageNotes() {
        val repo = VelaRepository(seedSampleData = false)
        val m1 = repo.onIncomingSms(
            senderAddress = "+14155550711",
            body = "Dentist reminder",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first
        repo.setConversationNote(m1.conversationId, "Dr. Patel downtown")
        repo.setMessageNote(m1.conversationId, m1.id, "Bring insurance card")

        composeRule.setContent {
            MaterialTheme {
                InboxScreen(
                    activity = null,
                    repository = repo,
                    onOpenThread = {},
                    onOpenTrash = {},
                    onOpenBackup = {},
                    onOpenRcs = {},
                    onOpenStarred = {},
                    onOpenHelp = {},
                    onOpenSettings = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("small_rotary_fab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rotary_orb_notes", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        runCatching {
            composeRule.onNodeWithTag("rotary_center_hub").performClick()
            composeRule.waitForIdle()
        }

        composeRule.onNodeWithText("Indexed Notes (2)", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Dr. Patel downtown", substring = true, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Bring insurance card", substring = true, useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithTag("inbox_bucket_search_input").performTextInput("insurance")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Indexed Notes (1)", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Bring insurance card", substring = true, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun threadScreen_inThreadSearch_matchesMessageNoteText() {
        val repo = VelaRepository(seedSampleData = false)
        val m1 = repo.onIncomingSms(
            senderAddress = "+14155550721",
            body = "Receipt from hardware store",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first
        val m2 = repo.onIncomingSms(
            senderAddress = "+14155550721",
            body = "Lunch plans tomorrow",
            sentAtMs = 2_000L,
            receivedAtMs = 2_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first
        repo.setMessageNote(m1.conversationId, m1.id, "tax_deductible_receipt")

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = m1.conversationId,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("thread_top_more_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Search in thread").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Search in thread...").performTextInput("tax_deductible")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("message_bubble_${m1.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("message_bubble_${m2.id}").assertDoesNotExist()
    }
}
