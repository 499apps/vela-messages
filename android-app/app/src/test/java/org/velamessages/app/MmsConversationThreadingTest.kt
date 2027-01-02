package org.velamessages.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.Conversation
import org.velamessages.app.data.InboxCategory
import org.velamessages.app.data.Message
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageStatus
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.PersistedSnapshot
import org.velamessages.app.data.SimInfo
import org.velamessages.app.data.TimestampInfo
import org.velamessages.app.data.VelaLocalDatabase
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.data.inferOwnPhoneNumberFromIncomingMms
import org.velamessages.app.data.resolveIncomingMmsParticipants

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MmsConversationThreadingTest {

    @Test
    fun resolveIncomingMmsParticipants_oneOnOneWithOwnNumber_collapsesToSenderEvenWithoutSimNumber() {
        // Without own SIM number available (e.g., READ_PHONE_NUMBERS restricted by carrier/ROM)
        val withoutOwn = resolveIncomingMmsParticipants(
            fromAddress = "18016617769",
            recipients = listOf("18017455900"),
            ownPhoneNumbers = emptyList()
        )
        assertEquals(listOf("18016617769"), withoutOwn)
        assertEquals(
            "18017455900",
            inferOwnPhoneNumberFromIncomingMms("18016617769", listOf("18017455900"))
        )

        // With formatted own SIM number available
        val withOwn = resolveIncomingMmsParticipants(
            fromAddress = "18016617769",
            recipients = listOf("+1 (801) 745-5900"),
            ownPhoneNumbers = listOf("8017455900")
        )
        assertEquals(listOf("18016617769"), withOwn)

        // True 3-way group MMS strips own number and keeps both remote participants
        val group = resolveIncomingMmsParticipants(
            fromAddress = "18016617769",
            recipients = listOf("18017455900", "18015551234"),
            ownPhoneNumbers = listOf("8017455900")
        )
        assertEquals(listOf("18016617769", "18015551234"), group)
        assertNull(
            inferOwnPhoneNumberFromIncomingMms("18016617769", listOf("18017455900", "18015551234"))
        )

        // Formatting variants of the same contact collapse into one participant
        val deduped = resolveIncomingMmsParticipants(
            fromAddress = "18016617769",
            recipients = listOf("8016617769", "+1 (801) 661-7769"),
            ownPhoneNumbers = emptyList()
        )
        assertEquals(listOf("18016617769"), deduped)
    }

    @Test
    fun incomingMmsGifFromExistingContact_staysInSameOneOnOneConversation() {
        val repo = VelaRepository(seedSampleData = false)
        val sms = repo.onIncomingSms(
            senderAddress = "8016617769",
            body = "Girls night!",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0,
            displayName = "Janae (tinder)"
        )!!.first

        val resolvedParticipants = resolveIncomingMmsParticipants(
            fromAddress = "18016617769",
            recipients = listOf("18017455900"),
            ownPhoneNumbers = emptyList()
        )
        val gifAttachment = Attachment(
            id = "att_gif_1",
            messageId = "pending",
            mimeType = "image/gif",
            fileName = "party.gif",
            localUri = "file:///tmp/party.gif",
            byteSize = 42_000L
        )
        val mms = repo.onIncomingMms(
            senderAddress = "18016617769",
            participants = resolvedParticipants,
            displayName = null,
            body = "",
            attachments = listOf(gifAttachment),
            sentAtMs = 2_000L,
            receivedAtMs = 2_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )

        assertEquals(1, repo.conversations.value.size)
        val conv = repo.conversations.value.single()
        assertEquals(sms.conversationId, mms.conversationId)
        assertFalse(conv.isGroup)
        assertEquals("Janae (tinder)", conv.displayName)
        assertEquals("GIF", conv.lastMessagePreview)
        val msgs = repo.messagesByConversation.value[conv.id].orEmpty()
        assertEquals(2, msgs.size)
        assertEquals("Girls night!", msgs[0].body)
        assertEquals("image/gif", msgs[1].attachments.single().mimeType)
    }

    @Test
    fun mergeSelfNumberDuplicateConversations_healsAlreadySplitJanaeThreadAndPersistsToSqlite() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val dbName = "vela_mms_merge_test.db"
        ctx.deleteDatabase(dbName)
        val prefs = ctx.getSharedPreferences("vela_mms_merge_prefs_${System.nanoTime()}", Context.MODE_PRIVATE)
        val db = VelaLocalDatabase(ctx, databaseName = dbName)
        try {
            val smsConv = Conversation(
                id = "conv_janae_sms",
                participants = listOf("8016617769"),
                displayName = "Janae (tinder)",
                isGroup = false,
                category = InboxCategory.PERSONAL,
                unreadCount = 0,
                lastMessageId = "m_sms_1",
                lastMessagePreview = "Girls night!",
                lastMessageAtMs = 1_000L,
                lastSimSlot = 0,
                lastTransport = MessageTransport.SMS
            )
            val dupMmsConv = Conversation(
                id = "conv_janae_mms_dup",
                participants = listOf("18016617769", "18017455900"),
                displayName = null,
                isGroup = true,
                category = InboxCategory.PERSONAL,
                unreadCount = 1,
                lastMessageId = "m_mms_1",
                lastMessagePreview = "GIF",
                lastMessageAtMs = 2_000L,
                lastSimSlot = 0,
                lastTransport = MessageTransport.MMS
            )
            val smsMsg = Message(
                id = "m_sms_1",
                conversationId = smsConv.id,
                senderAddress = "8016617769",
                body = "Girls night!",
                direction = MessageDirection.INCOMING,
                status = MessageStatus.DELIVERED,
                transport = MessageTransport.SMS,
                timestamps = TimestampInfo(sentAtMs = 1_000L, receivedAtMs = 1_000L),
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = true,
                dedupKey = "sms:101"
            )
            val mmsMsg = Message(
                id = "m_mms_1",
                conversationId = dupMmsConv.id,
                senderAddress = "18016617769",
                body = "",
                direction = MessageDirection.INCOMING,
                status = MessageStatus.DELIVERED,
                transport = MessageTransport.MMS,
                timestamps = TimestampInfo(sentAtMs = 2_000L, receivedAtMs = 2_000L),
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = false,
                dedupKey = "mms:202",
                attachments = listOf(
                    Attachment(
                        id = "att_202",
                        messageId = "m_mms_1",
                        mimeType = "image/gif",
                        fileName = "reaction.gif",
                        localUri = "file:///tmp/reaction.gif",
                        byteSize = 18_000L
                    )
                )
            )
            db.saveSnapshot(
                PersistedSnapshot(
                    conversations = listOf(smsConv, dupMmsConv),
                    messagesByConversation = mapOf(
                        smsConv.id to listOf(smsMsg),
                        dupMmsConv.id to listOf(mmsMsg)
                    )
                )
            )

            val repo = VelaRepository(prefs = prefs, seedSampleData = false, localDb = db, asyncInit = false)
            assertEquals(2, repo.conversations.value.size)

            repo.updateSims(
                listOf(
                    SimInfo(
                        subscriptionId = 1,
                        slotIndex = 0,
                        displayName = "SIM 1",
                        carrierName = "Carrier",
                        colorArgb = 0xFF38BDF8L,
                        phoneNumber = "+18017455900"
                    )
                )
            )

            assertEquals(1, repo.conversations.value.size)
            val surviving = repo.conversations.value.single()
            assertEquals(smsConv.id, surviving.id)
            assertFalse(surviving.isGroup)
            assertEquals("Janae (tinder)", surviving.displayName)
            assertEquals(1, surviving.unreadCount)
            assertEquals("GIF", surviving.lastMessagePreview)
            assertEquals(MessageTransport.MMS, surviving.lastTransport)

            val mergedMsgs = repo.messagesByConversation.value[surviving.id].orEmpty()
            assertEquals(2, mergedMsgs.size)
            assertTrue(mergedMsgs.all { it.conversationId == surviving.id })
            assertEquals("Girls night!", mergedMsgs[0].body)
            assertEquals("image/gif", mergedMsgs[1].attachments.single().mimeType)

            // Wait briefly for async SQLite upsert-then-delete to finish
            val deadline = System.currentTimeMillis() + 5_000L
            var persisted = db.loadSnapshot()
            while (persisted.conversations.size != 1 && System.currentTimeMillis() < deadline) {
                Thread.sleep(50L)
                persisted = db.loadSnapshot()
            }
            assertEquals(1, persisted.conversations.size)
            assertEquals(smsConv.id, persisted.conversations.single().id)
            val persistedMsgs = persisted.messagesByConversation[smsConv.id].orEmpty()
            assertEquals(2, persistedMsgs.size)
            assertNotNull(persistedMsgs.firstOrNull { it.id == "m_mms_1" })
        } finally {
            db.close()
            ctx.deleteDatabase(dbName)
        }
    }

    @Test
    fun mergeSelfNumberDuplicateConversations_convertsOrphanSelfPollutedThreadToOneOnOne() {
        val repo = VelaRepository(seedSampleData = false)
        val orphan = repo.getOrCreateConversation(
            address = "18016617769",
            participants = listOf("18016617769", "18017455900"),
            persist = false
        )
        assertTrue(orphan.isGroup)
        assertEquals(2, orphan.participants.size)

        val healed = repo.mergeSelfNumberDuplicateConversations(listOf("+1 (801) 745-5900"))
        assertEquals(1, healed)
        assertEquals(1, repo.conversations.value.size)
        val updated = repo.conversations.value.single()
        assertEquals(orphan.id, updated.id)
        assertFalse(updated.isGroup)
        assertEquals(listOf("18016617769"), updated.participants)
    }
}
