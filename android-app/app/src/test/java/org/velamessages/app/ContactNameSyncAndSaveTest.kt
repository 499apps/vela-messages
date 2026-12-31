package org.velamessages.app

import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.velamessages.app.data.VelaLocalDatabase
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.data.canonicalPhoneMatchKey
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.platform.contacts.buildSaveToPhoneContactsIntent
import org.velamessages.app.ui.components.NewChatContactDialog
import org.velamessages.app.ui.screens.ThreadScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class ContactNameSyncAndSaveTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createSqliteBackedRepository(dbName: String): Pair<VelaRepository, VelaLocalDatabase> {
        val context = ApplicationProvider.getApplicationContext<Application>()
        context.deleteDatabase(dbName)
        val db = VelaLocalDatabase(context, dbName)
        val repo = VelaRepository(seedSampleData = false, localDb = db)
        return repo to db
    }

    @Test
    fun newChatDialog_manualNumberWithContactName_persistsDisplayNameToConversationAndSqlite() {
        val (repo, db) = createSqliteBackedRepository("vela_contact_new_chat.db")
        var createdConvId: String? = null

        composeRule.setContent {
            MaterialTheme {
                NewChatContactDialog(
                    contacts = emptyList(),
                    onStartChat = { participants, displayName ->
                        createdConvId = repo.getOrCreateConversation(
                            address = participants.first(),
                            displayName = displayName,
                            participants = participants
                        ).id
                    },
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("new_chat_recipient_input")
            .performTextInput("+1 415 555 0198")
        composeRule.onNodeWithTag("new_chat_add_manual_button")
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("new_chat_contact_name_input")
            .assertIsDisplayed()
            .performTextInput("Jordan Patel")
        composeRule.onNodeWithTag("new_chat_start_button")
            .performClick()
        composeRule.waitForIdle()

        assertNotNull(createdConvId)
        val conv = repo.conversations.value.first { it.id == createdConvId }
        assertEquals("Jordan Patel", conv.displayName)
        assertEquals("Jordan Patel", conv.title)

        // Wait briefly for async persistScope upsert to finish
        Thread.sleep(200)
        val reloaded = db.loadSnapshot().conversations.firstOrNull { it.id == createdConvId }
        assertNotNull("Expected conversation persisted to SQLite", reloaded)
        assertEquals("Jordan Patel", reloaded!!.displayName)
        db.close()
    }

    @Test
    fun syncContactNamesFromMap_updatesUnnamedAndPhoneFormattedConversationsAndPersists() {
        val (repo, db) = createSqliteBackedRepository("vela_contact_sync_map.db")

        val unnamed = repo.getOrCreateConversation(address = "+1 (415) 555-0111")
        val phoneOnly = repo.getOrCreateConversation(
            address = "1-650-555-0122",
            displayName = "6505550122"
        )
        val alreadyNamed = repo.getOrCreateConversation(
            address = "+1 (212) 555-0133",
            displayName = "Existing Friend"
        )

        val updatedCount = repo.syncContactNamesFromMap(
            mapOf(
                canonicalPhoneMatchKey("+14155550111") to "Alice Morgan",
                canonicalPhoneMatchKey("(650) 555-0122") to "Marcus Chen",
                canonicalPhoneMatchKey("212-555-0133") to "Should Not Overwrite"
            )
        )

        assertEquals(2, updatedCount)
        assertEquals("Alice Morgan", repo.conversations.value.first { it.id == unnamed.id }.displayName)
        assertEquals("Marcus Chen", repo.conversations.value.first { it.id == phoneOnly.id }.displayName)
        assertEquals("Existing Friend", repo.conversations.value.first { it.id == alreadyNamed.id }.displayName)

        Thread.sleep(200)
        val diskById = db.loadSnapshot().conversations.associateBy { it.id }
        assertEquals("Alice Morgan", diskById[unnamed.id]?.displayName)
        assertEquals("Marcus Chen", diskById[phoneOnly.id]?.displayName)
        assertEquals("Existing Friend", diskById[alreadyNamed.id]?.displayName)
        db.close()
    }

    @Test
    fun threadScreen_contactSettings_editsContactName_updatesHeaderImmediately_andBuildsSaveToPhoneIntent() {
        val repo = VelaRepository(seedSampleData = false)
        val conv = repo.getOrCreateConversation(address = "+1 (415) 555-0188")
        repo.onIncomingSms(
            senderAddress = "+1 (415) 555-0188",
            body = "Hi from new number",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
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

        composeRule.onNodeWithTag("thread_top_more_button").performClick()
        composeRule.onNodeWithText("Contact settings").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("contact_sheet_name_input")
            .assertIsDisplayed()
            .performTextClearance()
        composeRule.onNodeWithTag("contact_sheet_name_input")
            .performTextInput("Priya Nair")
        composeRule.onNodeWithTag("contact_sheet_save_button")
            .performClick()
        composeRule.waitForIdle()

        assertEquals("Priya Nair", repo.conversations.value.first { it.id == conv.id }.displayName)
        composeRule.onNodeWithTag("thread_header_contact_title", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("Priya Nair")

        val intent = buildSaveToPhoneContactsIntent("+1 (415) 555-0188", "Priya Nair")
        assertEquals(ContactsContract.Intents.Insert.ACTION, intent.action)
        assertEquals(ContactsContract.RawContacts.CONTENT_TYPE, intent.type)
        assertEquals("+1 (415) 555-0188", intent.getStringExtra(ContactsContract.Intents.Insert.PHONE))
        assertEquals("Priya Nair", intent.getStringExtra(ContactsContract.Intents.Insert.NAME))
    }

    @Test
    fun threadScreen_contactSheet_saveToPhoneContactsButton_savesInVelaAndLaunchesContactsIntent() {
        val repo = VelaRepository(seedSampleData = false)
        val conv = repo.getOrCreateConversation(address = "+1 (310) 555-0177")
        repo.onIncomingSms(
            senderAddress = "+1 (310) 555-0177",
            body = "Call me back",
            sentAtMs = 2_000L,
            receivedAtMs = 2_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )

        val capturedIntents = mutableListOf<Intent>()
        val baseContext = ApplicationProvider.getApplicationContext<Application>()

        composeRule.setContent {
            val hostContext = LocalContext.current
            val registryOwner = LocalActivityResultRegistryOwner.current
            val recordingContext = object : ContextWrapper(hostContext) {
                override fun startActivity(intent: Intent?) {
                    if (intent != null) capturedIntents.add(intent)
                }
            }
            val providers = buildList {
                add(LocalContext provides recordingContext)
                if (registryOwner != null) {
                    add(LocalActivityResultRegistryOwner provides registryOwner)
                }
            }.toTypedArray()
            CompositionLocalProvider(*providers) {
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
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("thread_top_more_button").performClick()
        composeRule.onNodeWithText("Contact settings").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("contact_sheet_name_input")
            .performTextInput("Sam Rivera")
        composeRule.onNodeWithTag("contact_sheet_save_to_phone_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertEquals("Sam Rivera", repo.conversations.value.first { it.id == conv.id }.displayName)
        val launched = capturedIntents.firstOrNull {
            it.action == ContactsContract.Intents.Insert.ACTION
        } ?: Shadows.shadowOf(baseContext).nextStartedActivity
        assertNotNull("Expected Contacts ACTION_INSERT intent to be launched", launched)
        assertEquals(ContactsContract.Intents.Insert.ACTION, launched.action)
        assertEquals(ContactsContract.RawContacts.CONTENT_TYPE, launched.type)
        assertEquals("+1 (310) 555-0177", launched.getStringExtra(ContactsContract.Intents.Insert.PHONE))
        assertEquals("Sam Rivera", launched.getStringExtra(ContactsContract.Intents.Insert.NAME))
        assertTrue(capturedIntents.isNotEmpty())
    }

    @Test
    fun onIncomingSms_withResolvedDisplayName_setsContactNameOnNewConversation() {
        val repo = VelaRepository(seedSampleData = false)
        val saved = repo.onIncomingSms(
            senderAddress = "+1 (206) 555-0144",
            body = "Just landed",
            sentAtMs = 3_000L,
            receivedAtMs = 3_000L,
            simSubscriptionId = 1,
            simSlot = 0,
            displayName = "Elena Torres"
        )

        assertNotNull(saved)
        val conv = repo.conversations.value.first { it.id == saved!!.first.conversationId }
        assertEquals("Elena Torres", conv.displayName)
        assertEquals("Elena Torres", conv.title)
    }
}
