package org.velamessages.app

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.Conversation
import org.velamessages.app.data.InboxCategory
import org.velamessages.app.data.InboxFilterState
import org.velamessages.app.data.PersistedSnapshot
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.ui.components.AvatarBadge
import org.velamessages.app.ui.screens.InboxScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class UnreadFilterAndBadgeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun filterConversations_unreadOnlyFiltersAndCombinesWithCategory() {
        val repo = VelaRepository(seedSampleData = false)
        repo.restorePersistedSnapshot(
            PersistedSnapshot(
                conversations = listOf(
                    Conversation(
                        id = "c_personal_unread",
                        participants = listOf("+14155550101"),
                        displayName = "Alice",
                        category = InboxCategory.PERSONAL,
                        unreadCount = 2,
                        lastMessagePreview = "Ping!",
                        lastMessageAtMs = 5_000L
                    ),
                    Conversation(
                        id = "c_personal_read",
                        participants = listOf("+14155550102"),
                        displayName = "Bob",
                        category = InboxCategory.PERSONAL,
                        unreadCount = 0,
                        lastMessagePreview = "Seen",
                        lastMessageAtMs = 4_000L
                    ),
                    Conversation(
                        id = "c_promo_unread",
                        participants = listOf("PROMO"),
                        displayName = "Store Deal",
                        category = InboxCategory.PROMOTIONS,
                        unreadCount = 1,
                        lastMessagePreview = "50% off",
                        lastMessageAtMs = 3_000L
                    ),
                    Conversation(
                        id = "c_archived_unread",
                        participants = listOf("+14155550103"),
                        displayName = "Archived Friend",
                        category = InboxCategory.PERSONAL,
                        isArchived = true,
                        unreadCount = 1,
                        lastMessagePreview = "Old",
                        lastMessageAtMs = 2_000L
                    ),
                    Conversation(
                        id = "c_deleted_unread",
                        participants = listOf("+14155550104"),
                        displayName = "Deleted Friend",
                        category = InboxCategory.PERSONAL,
                        deletedAtMs = 1_500L,
                        unreadCount = 1,
                        lastMessagePreview = "Gone",
                        lastMessageAtMs = 1_000L
                    ),
                    Conversation(
                        id = "c_spam_unread",
                        participants = listOf("+14155550105"),
                        displayName = "Spammer",
                        category = InboxCategory.SPAM,
                        unreadCount = 3,
                        lastMessagePreview = "Win prize",
                        lastMessageAtMs = 500L
                    )
                )
            )
        )

        val unreadAll = repo.filterConversations(unreadOnly = true)
        assertEquals(listOf("c_personal_unread", "c_promo_unread"), unreadAll.map { it.id })

        val unreadPersonal = repo.filterConversations(
            category = InboxCategory.PERSONAL,
            unreadOnly = true
        )
        assertEquals(listOf("c_personal_unread"), unreadPersonal.map { it.id })

        val readAndUnread = repo.filterConversations(unreadOnly = false)
        assertTrue(readAndUnread.any { it.id == "c_personal_read" })
    }

    @Test
    fun inboxScreen_unreadFilterChipFiltersUnreadAndShowsCaughtUpEmptyState() {
        val repo = VelaRepository(seedSampleData = false)
        repo.updateSettings {
            it.copy(
                initialHistoryImportCompleted = true,
                initialImportPromptDismissed = true
            )
        }
        repo.restorePersistedSnapshot(
            PersistedSnapshot(
                conversations = listOf(
                    Conversation(
                        id = "conv_alice",
                        participants = listOf("+14155550201"),
                        displayName = "Alice Unread",
                        category = InboxCategory.PERSONAL,
                        unreadCount = 1,
                        lastMessagePreview = "Hey are we still on?",
                        lastMessageAtMs = 20_000L
                    ),
                    Conversation(
                        id = "conv_bob",
                        participants = listOf("+14155550202"),
                        displayName = "Bob Read",
                        category = InboxCategory.PERSONAL,
                        unreadCount = 0,
                        lastMessagePreview = "All good!",
                        lastMessageAtMs = 10_000L
                    )
                )
            )
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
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
        composeRule.waitForIdle()

        // Unread chip shows live count and only the unread avatar displays the wrapped UNREAD banner
        composeRule.onNodeWithTag("inbox_filter_unread_chip")
            .assertIsDisplayed()
            .assertTextContains("Unread (1)", substring = true)
        composeRule.onAllNodesWithTag("avatar_unread_badge", useUnmergedTree = true)
            .assertCountEquals(1)

        // Activating the Unread filter keeps Alice and hides Bob
        composeRule.onNodeWithTag("inbox_filter_unread_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Alice Unread").assertIsDisplayed()
        composeRule.onNodeWithText("Bob Read").assertDoesNotExist()

        // Clearing unread shows the dedicated "All caught up!" empty state and reset button
        composeRule.runOnIdle { repo.markConversationRead("conv_alice") }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("All caught up!").assertIsDisplayed()
        composeRule.onNodeWithTag("inbox_clear_unread_filter_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Bob Read").assertIsDisplayed()
    }

    @Test
    fun avatarBadge_rendersCurvedUnreadOverlayInDarkTheme() {
        composeRule.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Column {
                    AvatarBadge(
                        title = "Jane Doe",
                        seed = 1,
                        size = 52.dp,
                        isUnread = true
                    )
                    AvatarBadge(
                        title = "John Smith",
                        seed = 2,
                        size = 52.dp,
                        isUnread = false
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("avatar_unread_badge", useUnmergedTree = true)
            .assertCountEquals(1)
    }

    @Test
    fun inboxScreen_filtersStayStickyAcrossThreadNavigationAndBack() {
        val repo = VelaRepository(seedSampleData = false)
        repo.updateSettings {
            it.copy(
                initialHistoryImportCompleted = true,
                initialImportPromptDismissed = true
            )
        }
        repo.restorePersistedSnapshot(
            PersistedSnapshot(
                conversations = listOf(
                    Conversation(
                        id = "conv_alice",
                        participants = listOf("+14155550201"),
                        displayName = "Alice Unread",
                        category = InboxCategory.PERSONAL,
                        unreadCount = 1,
                        lastMessagePreview = "First unread",
                        lastMessageAtMs = 30_000L
                    ),
                    Conversation(
                        id = "conv_cara",
                        participants = listOf("+14155550203"),
                        displayName = "Cara Unread",
                        category = InboxCategory.PERSONAL,
                        unreadCount = 1,
                        lastMessagePreview = "Second unread",
                        lastMessageAtMs = 20_000L
                    ),
                    Conversation(
                        id = "conv_bob",
                        participants = listOf("+14155550202"),
                        displayName = "Bob Read",
                        category = InboxCategory.PERSONAL,
                        unreadCount = 0,
                        lastMessagePreview = "Already read",
                        lastMessageAtMs = 10_000L
                    )
                )
            )
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                var openThreadId by remember { mutableStateOf<String?>(null) }
                if (openThreadId == null) {
                    InboxScreen(
                        activity = null,
                        repository = repo,
                        onOpenThread = { id -> openThreadId = id },
                        onOpenTrash = {},
                        onOpenBackup = {},
                        onOpenRcs = {}
                    )
                } else {
                    Column {
                        Text("Thread: $openThreadId")
                        Button(onClick = { openThreadId = null }) {
                            Text("Back to Inbox")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Activate sticky Unread filter
        composeRule.onNodeWithTag("inbox_filter_unread_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Bob Read").assertDoesNotExist()
        composeRule.onNodeWithText("Alice Unread").assertIsDisplayed()

        // Open Alice's thread (disposes InboxScreen from composition just like NavHost)
        composeRule.onNodeWithText("Alice Unread").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Thread: conv_alice").assertIsDisplayed()

        // Mark Alice read and return to Inbox
        composeRule.runOnIdle { repo.markConversationRead("conv_alice") }
        composeRule.onNodeWithText("Back to Inbox").performClick()
        composeRule.waitForIdle()

        // Unread filter MUST remain selected and keep hiding read chats
        composeRule.onNodeWithTag("inbox_filter_unread_chip")
            .assertIsSelected()
            .assertTextContains("Unread (1)", substring = true)
        composeRule.onNodeWithText("Cara Unread").assertIsDisplayed()
        composeRule.onNodeWithText("Alice Unread").assertDoesNotExist()
        composeRule.onNodeWithText("Bob Read").assertDoesNotExist()
    }

    @Test
    fun repository_inboxFilterPersistsAcrossRestartWithSharedPreferences() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val prefsName = "sticky_inbox_filter_test_prefs"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val first = VelaRepository(prefs = prefs, seedSampleData = false)
            first.updateInboxFilter {
                it.copy(category = InboxCategory.PERSONAL, unreadOnly = true)
            }

            // Simulate cold restart reading from the same SharedPreferences
            val restarted = VelaRepository(prefs = prefs, seedSampleData = false)
            assertEquals(
                InboxFilterState(
                    category = InboxCategory.PERSONAL,
                    folderId = null,
                    unreadOnly = true
                ),
                restarted.inboxFilter.value
            )
        } finally {
            prefs.edit().clear().commit()
        }
    }
}
