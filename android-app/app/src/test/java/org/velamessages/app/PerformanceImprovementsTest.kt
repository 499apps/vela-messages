package org.velamessages.app

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.Conversation
import org.velamessages.app.data.HistoricalMessageInput
import org.velamessages.app.data.IndexBucket
import org.velamessages.app.data.Message
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageStatus
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.TimestampInfo
import org.velamessages.app.data.VelaLocalDatabase
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.ui.components.MediaThumbnailCache

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PerformanceImprovementsTest {

    @Test
    fun incrementalDbUpsertAndDelete_preserveUntouchedConversationsAndMessages() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val db = VelaLocalDatabase(context, databaseName = "perf_test_incremental.db")
        try {
            val c1 = Conversation(id = "c1", participants = listOf("+15550001111"), displayName = "Alice")
            val c2 = Conversation(id = "c2", participants = listOf("+15550002222"), displayName = "Bob")
            val m1 = Message(
                id = "m1",
                conversationId = "c1",
                senderAddress = "+15550001111",
                body = "Hello Alice",
                direction = MessageDirection.INCOMING,
                status = MessageStatus.DELIVERED,
                timestamps = TimestampInfo(1000L, 1000L)
            )
            val m2 = Message(
                id = "m2",
                conversationId = "c2",
                senderAddress = "+15550002222",
                body = "Hello Bob",
                direction = MessageDirection.INCOMING,
                status = MessageStatus.DELIVERED,
                timestamps = TimestampInfo(2000L, 2000L)
            )
            db.upsertConversationsAndMessages(listOf(c1, c2), mapOf("c1" to listOf(m1), "c2" to listOf(m2)))

            // Incrementally update c1 and insert m3 without touching c2/m2
            val c1Updated = c1.copy(displayName = "Alice Updated", draftText = "Draft!")
            val m3 = Message(
                id = "m3",
                conversationId = "c1",
                senderAddress = "Me",
                body = "Follow up",
                direction = MessageDirection.OUTGOING,
                status = MessageStatus.SENT,
                timestamps = TimestampInfo(3000L, 3000L)
            )
            db.upsertConversationsAndMessages(listOf(c1Updated), mapOf("c1" to listOf(m3)))

            val loaded = db.loadSnapshot()
            assertEquals(2, loaded.conversations.size)
            assertEquals("Alice Updated", loaded.conversations.first { it.id == "c1" }.displayName)
            assertEquals("Draft!", loaded.conversations.first { it.id == "c1" }.draftText)
            assertEquals(listOf("m1", "m3"), loaded.messagesByConversation["c1"]?.map { it.id })
            assertEquals(listOf("m2"), loaded.messagesByConversation["c2"]?.map { it.id })

            // Delete only m1
            db.deleteMessagesByIds(listOf("m1"))
            val afterDelete = db.loadSnapshot()
            assertEquals(listOf("m3"), afterDelete.messagesByConversation["c1"]?.map { it.id })
            assertEquals(listOf("m2"), afterDelete.messagesByConversation["c2"]?.map { it.id })
        } finally {
            db.close()
            context.deleteDatabase("perf_test_incremental.db")
        }
    }

    @Test
    fun incrementalEntityIndexAndSinglePassCounts_matchFullRebuild() {
        val repo = VelaRepository(seedSampleData = false)
        val incoming = repo.onIncomingSms(
            senderAddress = "+14155550199",
            body = "Docs at https://499apps.com/vela/ and call (415) 555-0199",
            sentAtMs = 1000L,
            receivedAtMs = 1000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!
        val convId = incoming.first.conversationId
        val msgId = incoming.first.id

        // O(1) lookup returns link and phone immediately
        val byMsg = repo.indexedEntitiesForMessage(msgId)
        assertTrue(byMsg.any { it.bucket == IndexBucket.LINKS })
        assertTrue(byMsg.any { it.bucket == IndexBucket.PHONES })
        assertEquals(byMsg.size, repo.entitiesByMessageId.value[msgId]?.size)

        // Add outgoing video message and star incoming message
        val outgoing = repo.queueOutgoingMessage(
            conversationId = convId,
            body = "",
            sim = null,
            transport = MessageTransport.MMS,
            pendingUndo = false,
            attachments = listOf(
                Attachment(
                    messageId = "pending",
                    mimeType = "video/mp4",
                    fileName = "demo.mp4",
                    localUri = "content://media/video/1"
                )
            )
        )
        repo.toggleStarMessage(convId, msgId)

        val globalCounts = repo.indexBucketCounts()
        val threadCounts = repo.conversationIndexBucketCounts(convId)
        assertEquals(1, globalCounts[IndexBucket.STARRED])
        assertEquals(1, threadCounts[IndexBucket.STARRED])
        assertEquals(1, globalCounts[IndexBucket.VIDEOS])
        assertEquals(1, threadCounts[IndexBucket.VIDEOS])
        assertEquals(1, globalCounts[IndexBucket.LINKS])

        // Compare incremental result against a full rebuild
        val incrementalSnapshot = repo.indexedEntities.value.map { it.bucket to it.value }.toSet()
        repo.rebuildEntityIndex()
        val rebuiltSnapshot = repo.indexedEntities.value.map { it.bucket to it.value }.toSet()
        assertEquals(rebuiltSnapshot, incrementalSnapshot)

        // Incremental delete removes only that message's entities
        repo.softDeleteMessage(convId, outgoing.id)
        assertTrue(repo.indexedEntitiesForMessage(outgoing.id).isEmpty())
        assertEquals(0, repo.indexBucketCounts()[IndexBucket.VIDEOS])
        assertEquals(1, repo.indexBucketCounts()[IndexBucket.LINKS])
    }

    @Test
    fun importHistoricalBatch_indexedMatchingMergesSmsMmsAndGroups() {
        val repo = VelaRepository(seedSampleData = false)
        val batch = listOf(
            HistoricalMessageInput(
                androidMsgId = 101L,
                androidThreadId = 42L,
                participants = listOf("+14155551234"),
                displayName = "Sam",
                senderAddress = "+14155551234",
                body = "Hey via SMS",
                direction = MessageDirection.INCOMING,
                transport = MessageTransport.SMS,
                sentAtMs = 1000L,
                receivedAtMs = 1000L,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = true
            ),
            HistoricalMessageInput(
                androidMsgId = 202L,
                androidThreadId = 42L,
                participants = listOf("1-415-555-1234"),
                displayName = "Sam",
                senderAddress = "1-415-555-1234",
                body = "Hey via MMS",
                direction = MessageDirection.INCOMING,
                transport = MessageTransport.MMS,
                sentAtMs = 2000L,
                receivedAtMs = 2000L,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = true
            ),
            HistoricalMessageInput(
                androidMsgId = 303L,
                androidThreadId = 99L,
                participants = listOf("+14155551234", "+14155559876"),
                displayName = null,
                senderAddress = "+14155559876",
                body = "Group hello",
                direction = MessageDirection.INCOMING,
                transport = MessageTransport.MMS,
                sentAtMs = 3000L,
                receivedAtMs = 3000L,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = true
            )
        )
        val (imported, skipped) = repo.importHistoricalBatch(batch)
        assertEquals(3, imported)
        assertEquals(0, skipped)
        assertEquals(2, repo.conversations.value.size)
        val samConv = repo.conversations.value.first { !it.isGroup }
        assertEquals(2, repo.messagesByConversation.value[samConv.id]?.size)
    }

    @Test
    fun mediaThumbnailCache_storesRetrievesAndClears() {
        MediaThumbnailCache.clear()
        val key = "img|content://sample/1|720"
        assertNull(MediaThumbnailCache.get(key))
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        MediaThumbnailCache.put(key, bmp.asImageBitmap(), bmp.byteCount)
        assertNotNull(MediaThumbnailCache.get(key))
        assertTrue(MediaThumbnailCache.sizeKb() >= 1)
        MediaThumbnailCache.clear()
        assertNull(MediaThumbnailCache.get(key))
    }

    @Test
    fun updateDraft_shortCircuitsUnchangedText() {
        val repo = VelaRepository(seedSampleData = false)
        val conv = repo.getOrCreateConversation("+15551234567")
        val initialRef = repo.conversations.value
        repo.updateDraft(conv.id, "")
        // Unchanged empty draft should keep the exact same list reference
        assertTrue(repo.conversations.value === initialRef)
        repo.updateDraft(conv.id, "Hello")
        assertEquals("Hello", repo.conversations.value.first { it.id == conv.id }.draftText)
        val afterSetRef = repo.conversations.value
        repo.updateDraft(conv.id, "Hello")
        assertTrue(repo.conversations.value === afterSetRef)
    }
}
