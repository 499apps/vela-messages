package org.velamessages.app

import android.app.Application
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowToast
import org.velamessages.app.data.Conversation
import org.velamessages.app.data.Message
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageStatus
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.PersistedSnapshot
import org.velamessages.app.data.SearchQuery
import org.velamessages.app.data.SwipeAction
import org.velamessages.app.data.TimestampInfo
import org.velamessages.app.data.VelaLocalDatabase
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.platform.security.VelaClipboard
import org.velamessages.app.platform.security.VelaVaultCrypto
import org.velamessages.app.ui.screens.ThreadScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class FinalAuditFixesTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun fts5SearchAndSchemaUpgradeBackfillWork() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val dbName = "final_audit_fts_test.db"
        context.deleteDatabase(dbName)
        val db = VelaLocalDatabase(context, databaseName = dbName)
        try {
            val conv = Conversation(
                id = "conv_fts_1",
                participants = listOf("+14155550199"),
                displayName = "Travel Desk",
                lastMessagePreview = "Boarding gate B12",
                lastMessageAtMs = 15_000L
            )
            val messages = (1..15).map { idx ->
                Message(
                    id = "msg_fts_$idx",
                    conversationId = conv.id,
                    senderAddress = "+14155550199",
                    recipientAddresses = listOf("me"),
                    body = when (idx) {
                        3 -> "Flight confirmation UA412 departing soon"
                        12 -> "Secret vault code 999888"
                        else -> "Routine status update number $idx"
                    },
                    direction = MessageDirection.INCOMING,
                    status = MessageStatus.DELIVERED,
                    transport = MessageTransport.SMS,
                    timestamps = TimestampInfo(sentAtMs = idx * 1_000L, receivedAtMs = idx * 1_000L),
                    isVaultEncrypted = (idx == 12)
                )
            }
            db.saveSnapshot(
                PersistedSnapshot(
                    conversations = listOf(conv),
                    messagesByConversation = mapOf(conv.id to messages)
                )
            )

            // Verify FTS4 prefix search finds non-vault message and excludes vault-encrypted row
            val flightHits = db.searchMessageIdsFts("flig")
            assertNotNull("Expected FTS4 to be available in SQLite", flightHits)
            assertTrue(flightHits!!.contains("msg_fts_3"))
            val vaultHits = db.searchMessageIdsFts("vault")
            assertNotNull(vaultHits)
            assertFalse("Vault-encrypted messages must not be indexed in FTS4", vaultHits!!.contains("msg_fts_12"))

            // Verify onUpgrade(1 -> 2) backfill path runs safely
            val writable = db.writableDatabase
            writable.execSQL("DROP TABLE IF EXISTS messages_fts")
            db.onUpgrade(writable, 1, 2)
            val reindexedHits = db.searchMessageIdsFts("flight")
            assertNotNull(reindexedHits)
            assertTrue(reindexedHits!!.contains("msg_fts_3"))

            // Verify paged loading returns latest 10 chronologically, then earlier 5
            val latestPage = db.loadMessagesForConversationPaged(conv.id, limit = 10)
            assertEquals(10, latestPage.size)
            assertEquals("msg_fts_6", latestPage.first().id)
            assertEquals("msg_fts_15", latestPage.last().id)

            val earlierPage = db.loadMessagesForConversationPaged(
                conversationId = conv.id,
                limit = 10,
                beforeReceivedAtMs = latestPage.first().timestamps.receivedAtMs
            )
            assertEquals(5, earlierPage.size)
            assertEquals("msg_fts_1", earlierPage.first().id)
            assertEquals("msg_fts_5", earlierPage.last().id)

            // Verify repository search uses FTS path cleanly
            val repo = VelaRepository(seedSampleData = false, localDb = db, asyncInit = false)
            val repoHits = repo.search(SearchQuery(text = "confirmation"))
            assertEquals(1, repoHits.size)
            assertEquals("msg_fts_3", repoHits.first().messageId)
        } finally {
            db.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun vaultAtRestEncryptionPersistsCiphertextAndUnlocksCleanly() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val dbName = "final_audit_vault_test.db"
        val vaultPrefsName = "final_audit_vault_prefs"
        context.deleteDatabase(dbName)
        context.getSharedPreferences(vaultPrefsName, Context.MODE_PRIVATE).edit().clear().commit()
        val vaultPrefs = context.getSharedPreferences(vaultPrefsName, Context.MODE_PRIVATE)
        val db = VelaLocalDatabase(context, databaseName = dbName)
        try {
            val repo = VelaRepository(seedSampleData = false, localDb = db, asyncInit = false)
            repo.attachVaultPrefs(vaultPrefs)

            assertTrue(repo.configureVaultPassphrase("StrongVaultPass!2026"))
            val incoming = repo.onIncomingSms(
                senderAddress = "+14155550888",
                body = "Top secret bank PIN 4321",
                sentAtMs = 5_000L,
                receivedAtMs = 5_000L,
                simSubscriptionId = 1,
                simSlot = 0
            )!!
            val convId = incoming.first.conversationId
            val msgId = incoming.first.id

            // Move conversation into Vault and flush synchronously to SQLite
            repo.applySwipeAction(convId, SwipeAction.MOVE_TO_VAULT)
            repo.persistNowSyncForTest()

            // Verify raw SQLite rows contain ONLY ciphertext envelope & redacted preview
            val rawDb: SQLiteDatabase = db.readableDatabase
            val rawBody = rawDb.rawQuery(
                "SELECT body, is_vault_encrypted FROM messages WHERE id = ?",
                arrayOf(msgId)
            ).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(1))
                c.getString(0)
            }
            assertTrue("Expected encrypted envelope, got: $rawBody", rawBody.startsWith(VelaVaultCrypto.ENVELOPE_PREFIX))
            assertFalse(rawBody.contains("Top secret"))
            assertFalse(rawBody.contains("4321"))

            val rawPreview = rawDb.rawQuery(
                "SELECT last_message_preview FROM conversations WHERE id = ?",
                arrayOf(convId)
            ).use { c ->
                assertTrue(c.moveToFirst())
                c.getString(0)
            }
            assertEquals("Locked conversation", rawPreview)

            // Verify lockVault() redacts in-memory bodies and clears key
            repo.lockVault()
            assertFalse(repo.isVaultKeyLoaded())
            val lockedMemBody = repo.messagesByConversation.value[convId]!!.first().body
            assertTrue(lockedMemBody.startsWith(VelaVaultCrypto.ENVELOPE_PREFIX))

            // Wrong passphrase fails unlock
            assertFalse(repo.unlockVaultWithPassphrase("WrongPassphrase"))
            assertFalse(repo.isVaultKeyLoaded())

            // Right passphrase unlocks and restores plaintext in memory
            assertTrue(repo.unlockVaultWithPassphrase("StrongVaultPass!2026"))
            assertTrue(repo.isVaultKeyLoaded())
            val unlockedBody = repo.messagesByConversation.value[convId]!!.first().body
            assertEquals("Top secret bank PIN 4321", unlockedBody)
            val unlockedPreview = repo.conversations.value.first { it.id == convId }.lastMessagePreview
            assertEquals("Top secret bank PIN 4321", unlockedPreview)
        } finally {
            db.close()
            context.deleteDatabase(dbName)
            context.getSharedPreferences(vaultPrefsName, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    @Test
    fun sensitiveOtpClipboardMarksExtraIsSensitiveAndRedactsToast() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        VelaClipboard.copyText(context, "849201", label = "OTP Code", isSensitive = true)

        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        assertNotNull(clip)
        assertEquals("849201", clip!!.getItemAt(0).text.toString())
        val extras = clip.description.extras
        assertNotNull("Expected EXTRA_IS_SENSITIVE extras on API 34", extras)
        assertTrue(extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false))

        val toastText = ShadowToast.getTextOfLatestToast().orEmpty()
        assertFalse("Toast must not leak raw OTP digits: $toastText", toastText.contains("849201"))
        assertEquals("OTP code copied", toastText)
    }

    @Test
    fun threadScreenProgressiveWindowingLoadsEarlierMessagesOnClick() {
        val repo = VelaRepository(seedSampleData = false)
        var convId = ""
        for (i in 1..120) {
            val saved = repo.onIncomingSms(
                senderAddress = "+14155550777",
                body = "Window test message $i",
                sentAtMs = i * 1_000L,
                receivedAtMs = i * 1_000L,
                simSubscriptionId = 1,
                simSlot = 0
            )!!
            convId = saved.first.conversationId
        }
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

        composeRule.waitForIdle()
        // Scroll to the top of the windowed LazyColumn (latest 80 of 120)
        composeRule.onNodeWithTag("thread_messages_list", useUnmergedTree = true)
            .performScrollToIndex(0)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("thread_load_earlier_button")
            .assertIsDisplayed()
            .assertTextContains("+40 of 40", substring = true)

        // Clicking loads the remaining 40 messages and removes the button
        composeRule.onNodeWithTag("thread_load_earlier_button")
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("thread_load_earlier_button")
            .assertDoesNotExist()
    }
}
