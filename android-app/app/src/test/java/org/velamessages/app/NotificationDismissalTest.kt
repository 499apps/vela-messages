package org.velamessages.app

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.velamessages.app.data.LockScreenRedaction
import org.velamessages.app.data.SwipeAction
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.platform.notifications.MarkReadReceiver
import org.velamessages.app.platform.notifications.OtpCopyReceiver
import org.velamessages.app.platform.notifications.VelaNotificationManager
import org.velamessages.app.ui.screens.InboxScreen
import org.velamessages.app.ui.screens.ThreadScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class NotificationDismissalTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var nm: NotificationManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancelAll()
        VelaNotificationManager.activeConversationId = null
    }

    @After
    fun tearDown() {
        VelaNotificationManager.activeConversationId = null
        nm.cancelAll()
    }

    private fun postIncoming(convId: String, title: String = "Sender", body: String = "Hello") {
        VelaNotificationManager.showIncomingNotification(
            context = app,
            conversationId = convId,
            senderTitle = title,
            body = body,
            otpCode = null,
            isVaultLocked = false,
            redaction = LockScreenRedaction.SHOW_ALL
        )
    }

    private fun postReminder(convId: String, title: String = "Sender", preview: String = "Unread") {
        VelaNotificationManager.showUnreadReminder(
            context = app,
            conversationId = convId,
            title = title,
            preview = preview,
            isVaultLocked = false
        )
    }

    @Test
    fun openingThreadInApp_dismissesIncomingAndReminderNotificationsForThatThreadOnly() {
        val repo = VelaRepository(seedSampleData = false)
        val convA = repo.onIncomingSms(
            senderAddress = "+14155550101",
            body = "Hi A",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first.conversationId
        val convB = repo.onIncomingSms(
            senderAddress = "+14155550102",
            body = "Hi B",
            sentAtMs = 2_000L,
            receivedAtMs = 2_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first.conversationId

        postIncoming(convA, "Alice", "Hi A")
        postReminder(convA, "Alice", "Hi A")
        postIncoming(convB, "Bob", "Hi B")
        val shadowNm = Shadows.shadowOf(nm)
        assertEquals(3, shadowNm.allNotifications.size)

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = convA,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        assertNull(shadowNm.getNotification(VelaNotificationManager.incomingNotificationId(convA)))
        assertNull(shadowNm.getNotification(VelaNotificationManager.reminderNotificationId(convA)))
        assertEquals(1, shadowNm.allNotifications.size)
        assertNotNull(shadowNm.getNotification(VelaNotificationManager.incomingNotificationId(convB)))
        assertEquals(0, repo.conversations.value.first { it.id == convA }.unreadCount)
    }

    @Test
    fun newMessageArrivingWhileViewingThread_isSuppressedAndMarkedRead() {
        val repo = VelaRepository(seedSampleData = false)
        val convA = repo.onIncomingSms(
            senderAddress = "+14155550201",
            body = "Initial A",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first.conversationId
        val convB = "conv_other_thread"

        composeRule.setContent {
            MaterialTheme {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = convA,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        val shadowNm = Shadows.shadowOf(nm)
        assertEquals(convA, VelaNotificationManager.activeConversationId)

        // Suppress incoming & reminder for the active foreground thread
        postIncoming(convA, "Alice", "New while reading")
        postReminder(convA, "Alice", "Reminder while reading")
        assertEquals(0, shadowNm.allNotifications.size)

        // Another conversation MUST still post normally
        postIncoming(convB, "Bob", "Ping from Bob")
        assertEquals(1, shadowNm.allNotifications.size)
        assertNotNull(shadowNm.getNotification(VelaNotificationManager.incomingNotificationId(convB)))

        // Deliver a new incoming SMS into convA while viewing it
        repo.onIncomingSms(
            senderAddress = "+14155550201",
            body = "Follow-up A",
            sentAtMs = 3_000L,
            receivedAtMs = 3_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )
        composeRule.waitForIdle()
        assertEquals(0, repo.conversations.value.first { it.id == convA }.unreadCount)
        assertNull(shadowNm.getNotification(VelaNotificationManager.incomingNotificationId(convA)))
    }

    @Test
    fun leavingThread_clearsActiveConversationIdSoFutureNotificationsPost() {
        val repo = VelaRepository(seedSampleData = false)
        val convA = repo.onIncomingSms(
            senderAddress = "+14155550301",
            body = "Hello",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first.conversationId
        var showThread by mutableStateOf(true)

        composeRule.setContent {
            MaterialTheme {
                if (showThread) {
                    ThreadScreen(
                        activity = null,
                        repository = repo,
                        undoSendController = UndoSendController(repo),
                        conversationId = convA,
                        onBack = { showThread = false }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals(convA, VelaNotificationManager.activeConversationId)

        showThread = false
        composeRule.waitForIdle()
        assertNull(VelaNotificationManager.activeConversationId)

        postIncoming(convA, "Alice", "Message after closing")
        val shadowNm = Shadows.shadowOf(nm)
        assertEquals(1, shadowNm.allNotifications.size)
        assertNotNull(shadowNm.getNotification(VelaNotificationManager.incomingNotificationId(convA)))
    }

    @Test
    fun inboxSubmenuActions_markReadArchiveDeleteAndBlockSpam_dismissNotifications() {
        val repo = VelaRepository(seedSampleData = false)
        fun seed(phone: String, body: String, ts: Long): String =
            repo.onIncomingSms(
                senderAddress = phone,
                body = body,
                sentAtMs = ts,
                receivedAtMs = ts,
                simSubscriptionId = 1,
                simSlot = 0
            )!!.first.conversationId

        val cRead = seed("+14155550401", "Read me", 1_000L)
        val cArchive = seed("+14155550402", "Archive me", 2_000L)
        val cDelete = seed("+14155550403", "Delete me", 3_000L)
        val cSpam = seed("+14155550404", "Spam me", 4_000L)

        listOf(cRead, cArchive, cDelete, cSpam).forEach { id ->
            postIncoming(id, id, "body")
            postReminder(id, id, "body")
        }
        val shadowNm = Shadows.shadowOf(nm)
        assertEquals(8, shadowNm.allNotifications.size)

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

        // Mark as Read
        composeRule.onNodeWithTag("inbox_conv_row_$cRead").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inbox_submenu_read_unread").performClick()
        composeRule.waitForIdle()
        assertNull(shadowNm.getNotification(VelaNotificationManager.incomingNotificationId(cRead)))
        assertNull(shadowNm.getNotification(VelaNotificationManager.reminderNotificationId(cRead)))

        // Archive
        composeRule.onNodeWithTag("inbox_conv_row_$cArchive").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inbox_submenu_archive").performClick()
        composeRule.waitForIdle()
        assertNull(shadowNm.getNotification(VelaNotificationManager.incomingNotificationId(cArchive)))
        assertNull(shadowNm.getNotification(VelaNotificationManager.reminderNotificationId(cArchive)))

        // Delete
        composeRule.onNodeWithTag("inbox_conv_row_$cDelete").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inbox_submenu_delete").performClick()
        composeRule.waitForIdle()
        assertNull(shadowNm.getNotification(VelaNotificationManager.incomingNotificationId(cDelete)))
        assertNull(shadowNm.getNotification(VelaNotificationManager.reminderNotificationId(cDelete)))

        // Flag as Spam / Block
        composeRule.onNodeWithTag("inbox_conv_row_$cSpam").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inbox_submenu_flag_spam_block").performClick()
        composeRule.waitForIdle()
        assertTrue(shadowNm.allNotifications.isEmpty())
    }

    @Test
    fun repositoryDismissalCallback_firesOnReadArchiveDeleteSpam_notOnMarkUnreadOrUnarchive() {
        val dismissed = mutableListOf<String>()
        val repo = VelaRepository(
            seedSampleData = false,
            onDismissConversationNotification = { dismissed += it }
        )
        val convId = repo.onIncomingSms(
            senderAddress = "+14155550501",
            body = "Hello",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first.conversationId

        // 1. markConversationRead -> fires
        repo.markConversationRead(convId)
        assertEquals(listOf(convId), dismissed)

        // 2. MARK_READ_UNREAD when already read (transitions to unread) -> must NOT fire
        repo.applySwipeAction(convId, SwipeAction.MARK_READ_UNREAD)
        assertEquals(1, dismissed.size)

        // 3. MARK_READ_UNREAD when unread (transitions to read) -> fires
        repo.applySwipeAction(convId, SwipeAction.MARK_READ_UNREAD)
        assertEquals(2, dismissed.size)

        // 4. ARCHIVE (unarchived -> archived) -> fires
        repo.applySwipeAction(convId, SwipeAction.ARCHIVE)
        assertEquals(3, dismissed.size)

        // 5. ARCHIVE again (archived -> unarchived) -> must NOT fire
        repo.applySwipeAction(convId, SwipeAction.ARCHIVE)
        assertEquals(3, dismissed.size)

        // 6. softDeleteConversation -> fires
        repo.softDeleteConversation(convId)
        assertEquals(4, dismissed.size)

        // 7. markConversationAsSpam -> fires
        repo.markConversationAsSpam(convId)
        assertEquals(5, dismissed.size)
    }

    @Test
    fun markReadReceiver_andOtpCopyReceiver_cancelBothIncomingAndReminderNotifications() {
        val shadowNm = Shadows.shadowOf(nm)

        // MarkReadReceiver clears both incoming & reminder notifications
        val conv1 = "conv_mark_read_rx"
        postIncoming(conv1, "Alice", "Hi")
        postReminder(conv1, "Alice", "Hi")
        assertEquals(2, shadowNm.allNotifications.size)
        MarkReadReceiver().onReceive(
            app,
            Intent(app, MarkReadReceiver::class.java)
                .putExtra(VelaNotificationManager.EXTRA_CONVERSATION_ID, conv1)
                .putExtra(
                    VelaNotificationManager.EXTRA_NOTIFICATION_ID,
                    VelaNotificationManager.incomingNotificationId(conv1)
                )
        )
        assertTrue(shadowNm.allNotifications.isEmpty())

        // OtpCopyReceiver clears both incoming & reminder notifications
        val conv2 = "conv_otp_copy_rx"
        postIncoming(conv2, "Bank", "Code 123456")
        postReminder(conv2, "Bank", "Code 123456")
        assertEquals(2, shadowNm.allNotifications.size)
        OtpCopyReceiver().onReceive(
            app,
            Intent(app, OtpCopyReceiver::class.java)
                .putExtra(VelaNotificationManager.EXTRA_OTP_CODE, "123456")
                .putExtra(VelaNotificationManager.EXTRA_CONVERSATION_ID, conv2)
                .putExtra(
                    VelaNotificationManager.EXTRA_NOTIFICATION_ID,
                    VelaNotificationManager.incomingNotificationId(conv2)
                )
        )
        assertTrue(shadowNm.allNotifications.isEmpty())
    }
}
