package org.velamessages.app

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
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
import org.velamessages.app.data.InboxCategory
import org.velamessages.app.data.SpamRuleKind
import org.velamessages.app.data.VelaLocalDatabase
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.ui.screens.InboxScreen
import org.velamessages.app.ui.screens.ThreadScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class LongPressSubmenuAndBlockTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun inbox_longPressOpensSubmenu_flagSpamBlockIsFirst_blocksPersistsAndUndoes() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val dbName = "inbox_spam_submenu_test.db"
        context.deleteDatabase(dbName)
        val db = VelaLocalDatabase(context, databaseName = dbName)
        try {
            val repo = VelaRepository(seedSampleData = false, localDb = db, asyncInit = false)
            val conv = repo.onIncomingSms(
                senderAddress = "+14155550111",
                body = "Win a free prize now!",
                sentAtMs = 1_000L,
                receivedAtMs = 1_000L,
                simSubscriptionId = 1,
                simSlot = 0
            )!!.first.let { msg -> repo.conversations.value.first { it.id == msg.conversationId } }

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

            composeRule.onNodeWithTag("inbox_conv_row_${conv.id}")
                .performTouchInput { longClick() }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("inbox_conversation_submenu").assertIsDisplayed()
            val flagBounds = composeRule.onNodeWithTag("inbox_submenu_flag_spam_block").getUnclippedBoundsInRoot()
            val otherTags = listOf(
                "inbox_submenu_pin",
                "inbox_submenu_read_unread",
                "inbox_submenu_mute",
                "inbox_submenu_archive",
                "inbox_submenu_select_multiple",
                "inbox_submenu_delete"
            )
            for (tag in otherTags) {
                val otherBounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
                assertTrue(
                    "Expected Flag as Spam / Block (top=${flagBounds.top}) above $tag (top=${otherBounds.top})",
                    flagBounds.top < otherBounds.top
                )
            }

            // Click Flag as Spam / Block -> moves to SPAM, clears unread, adds EXACT_SENDER rule
            composeRule.onNodeWithTag("inbox_submenu_flag_spam_block").performClick()
            composeRule.waitForIdle()

            val updated = repo.conversations.value.first { it.id == conv.id }
            assertEquals(InboxCategory.SPAM, updated.category)
            assertEquals(0, updated.unreadCount)
            assertEquals(
                1,
                repo.spamRules.value.count { it.kind == SpamRuleKind.EXACT_SENDER && it.pattern == "+14155550111" }
            )

            // Calling markConversationAsSpam again must NOT duplicate the EXACT_SENDER rule
            repo.markConversationAsSpam(conv.id)
            assertEquals(
                1,
                repo.spamRules.value.count { it.kind == SpamRuleKind.EXACT_SENDER && it.pattern == "+14155550111" }
            )

            // Wait briefly for async IO persistence to SQLite and verify reloaded snapshot
            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline) {
                val snap = db.loadSnapshot()
                val persistedConv = snap.conversations.firstOrNull { it.id == conv.id }
                if (persistedConv?.category == InboxCategory.SPAM && persistedConv.unreadCount == 0) {
                    break
                }
                Thread.sleep(25L)
            }
            val reloaded = db.loadSnapshot().conversations.firstOrNull { it.id == conv.id }
            assertEquals(InboxCategory.SPAM, reloaded?.category)
            assertEquals(0, reloaded?.unreadCount)

            // Undo / restore removes rule and restores category
            repo.restoreConversationFromSpam(conv.id, InboxCategory.PERSONAL)
            val restored = repo.conversations.value.first { it.id == conv.id }
            assertEquals(InboxCategory.PERSONAL, restored.category)
            assertEquals(
                0,
                repo.spamRules.value.count { it.kind == SpamRuleKind.EXACT_SENDER && it.pattern == "+14155550111" }
            )
        } finally {
            db.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun inbox_longPressSubmenu_pinMuteReadUnreadAndSelectMultipleBulkBlock() {
        val repo = VelaRepository(seedSampleData = false)
        val c1 = repo.onIncomingSms(
            senderAddress = "+14155550121",
            body = "First message",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first.let { m -> repo.conversations.value.first { it.id == m.conversationId } }
        val c2 = repo.onIncomingSms(
            senderAddress = "+14155550122",
            body = "Second message",
            sentAtMs = 2_000L,
            receivedAtMs = 2_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first.let { m -> repo.conversations.value.first { it.id == m.conversationId } }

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

        // Pin via submenu
        composeRule.onNodeWithTag("inbox_conv_row_${c1.id}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inbox_submenu_pin").performClick()
        composeRule.waitForIdle()
        assertTrue(repo.conversations.value.first { it.id == c1.id }.isPinned)

        // Mute via submenu
        composeRule.onNodeWithTag("inbox_conv_row_${c1.id}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inbox_submenu_mute").performClick()
        composeRule.waitForIdle()
        assertTrue(repo.conversations.value.first { it.id == c1.id }.isMuted)

        // Mark Read via submenu
        assertTrue(repo.conversations.value.first { it.id == c1.id }.unreadCount > 0)
        composeRule.onNodeWithTag("inbox_conv_row_${c1.id}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inbox_submenu_read_unread").performClick()
        composeRule.waitForIdle()
        assertEquals(0, repo.conversations.value.first { it.id == c1.id }.unreadCount)

        // Select Multiple -> select second conversation -> bulk block from top bar
        composeRule.onNodeWithTag("inbox_conv_row_${c1.id}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inbox_submenu_select_multiple").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inbox_conv_row_${c2.id}").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inbox_bulk_block_spam_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(InboxCategory.SPAM, repo.conversations.value.first { it.id == c1.id }.category)
        assertEquals(InboxCategory.SPAM, repo.conversations.value.first { it.id == c2.id }.category)
    }

    @Test
    fun threadScreen_topBarBlockButton_cancelAndConfirmFlow() {
        val repo = VelaRepository(seedSampleData = false)
        val saved = repo.onIncomingSms(
            senderAddress = "+14155550131",
            body = "Suspicious link",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first
        val undoController = UndoSendController(repo)
        var backCalled = false

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = undoController,
                    conversationId = saved.conversationId,
                    onBack = { backCalled = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("thread_top_block_button").assertIsDisplayed()

        // Cancel leaves conversation untouched and stays in thread
        composeRule.onNodeWithTag("thread_top_block_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("thread_cancel_block_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertFalse(backCalled)
        assertTrue(repo.conversations.value.first { it.id == saved.conversationId }.category != InboxCategory.SPAM)

        // Confirm blocks sender, moves to SPAM, and invokes onBack
        composeRule.onNodeWithTag("thread_top_block_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("thread_confirm_block_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(backCalled)
        assertEquals(InboxCategory.SPAM, repo.conversations.value.first { it.id == saved.conversationId }.category)
        assertEquals(
            1,
            repo.spamRules.value.count { it.kind == SpamRuleKind.EXACT_SENDER && it.pattern == "+14155550131" }
        )
    }

    @Test
    fun threadScreen_longPressMessage_showsSubmenuWithFlagSpamFirst_andActionsWork() {
        val repo = VelaRepository(seedSampleData = false)
        val saved = repo.onIncomingSms(
            senderAddress = "+14155550141",
            body = "Gate code is 8842",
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

        // Open submenu and assert Flag as Spam / Block is strictly FIRST above all other actions
        composeRule.onNodeWithTag("message_bubble_${saved.id}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reaction_more_emojis_button").assertIsDisplayed()
        composeRule.onNodeWithTag("message_action_flag_spam_block").assertIsDisplayed()

        val flagBounds = composeRule.onNodeWithTag("message_action_flag_spam_block").getUnclippedBoundsInRoot()
        val otherTags = listOf(
            "message_action_reply",
            "message_action_copy",
            "message_action_star",
            "message_action_forward",
            "message_action_save_pinned",
            "message_action_info",
            "message_action_delete"
        )
        for (tag in otherTags) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Flag as Spam / Block (top=${flagBounds.top}) above $tag (top=${bounds.top})",
                flagBounds.top < bounds.top
            )
        }

        // Copy Text
        composeRule.onNodeWithTag("message_action_copy").performClick()
        composeRule.waitForIdle()
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals("Gate code is 8842", cm.primaryClip?.getItemAt(0)?.text?.toString())

        // Star Message
        composeRule.onNodeWithTag("message_bubble_${saved.id}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("message_action_star").performClick()
        composeRule.waitForIdle()
        assertTrue(repo.messagesByConversation.value[saved.conversationId]!!.first { it.id == saved.id }.isStarred)

        // Save to Pinned Messages
        composeRule.onNodeWithTag("message_bubble_${saved.id}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("message_action_save_pinned").performClick()
        composeRule.waitForIdle()
        assertTrue(repo.pinnedSnippets.value.any { it.body == "Gate code is 8842" })

        // Delete Message
        composeRule.onNodeWithTag("message_bubble_${saved.id}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("message_action_delete").performClick()
        composeRule.waitForIdle()
        assertTrue(repo.messagesByConversation.value[saved.conversationId].orEmpty().none { it.id == saved.id })
    }

    @Test
    fun threadScreen_longPressMessage_flagSpamBlockTriggersConfirmAndBlocks() {
        val repo = VelaRepository(seedSampleData = false)
        val saved = repo.onIncomingSms(
            senderAddress = "+14155550151",
            body = "Fake bank alert",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first
        val undoController = UndoSendController(repo)
        var backCalled = false

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = undoController,
                    conversationId = saved.conversationId,
                    onBack = { backCalled = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("message_bubble_${saved.id}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("message_action_flag_spam_block").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("thread_confirm_block_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertTrue(backCalled)
        assertEquals(InboxCategory.SPAM, repo.conversations.value.first { it.id == saved.conversationId }.category)
        assertEquals(
            1,
            repo.spamRules.value.count { it.kind == SpamRuleKind.EXACT_SENDER && it.pattern == "+14155550151" }
        )
    }
}
