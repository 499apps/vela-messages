package org.velamessages.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.velamessages.app.data.AppSettings
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.HistoricalMessageInput
import org.velamessages.app.data.InboxCategory
import org.velamessages.app.data.IndexBucket
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.ReactionMediaHint
import org.velamessages.app.data.ReactionSource
import org.velamessages.app.data.SimInfo
import org.velamessages.app.data.SpamRule
import org.velamessages.app.data.SpamRuleKind
import org.velamessages.app.data.SpamTargetField
import org.velamessages.app.data.SwipeAction
import org.velamessages.app.data.SyncProgress
import org.velamessages.app.data.TimestampInfo
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.data.buildLanPairingUri
import org.velamessages.app.data.canonicalPhoneMatchKey
import org.velamessages.app.data.nextSimToggle
import org.velamessages.app.data.normalizeAddress
import org.velamessages.app.data.parseFallbackReaction
import org.velamessages.app.ui.components.extractAddressPreviewMeta
import org.velamessages.app.ui.components.extractLinkPreviewMeta
import org.velamessages.app.ui.components.fileExtensionBadge
import org.velamessages.app.ui.components.formatByteSize
import org.velamessages.app.ui.components.isAudioAttachment
import org.velamessages.app.ui.components.isRealLocalUri
import org.velamessages.app.ui.screens.groupConsecutiveMediaMessages

class VelaAppUnitTest {

    @Test
    fun swipeActionUpdatesConversationState() {
        val repo = VelaRepository(seedSampleData = true)
        val first = repo.filterConversations().first()

        assertFalse(first.isArchived)
        repo.applySwipeAction(first.id, SwipeAction.ARCHIVE)
        val archived = repo.conversations.value.first { it.id == first.id }
        assertTrue(archived.isArchived)

        repo.applySwipeAction(first.id, SwipeAction.ARCHIVE)
        val restored = repo.conversations.value.first { it.id == first.id }
        assertFalse(restored.isArchived)

        repo.applySwipeAction(first.id, SwipeAction.MARK_READ_UNREAD)
        val toggledUnread = repo.conversations.value.first { it.id == first.id }
        assertTrue(toggledUnread.unreadCount != first.unreadCount)
    }

    @Test
    fun dualSimToggleCyclesCleanly() {
        val sims = listOf(
            SimInfo(10, 0, "Personal", "T-Mobile", 0xFF38BDF8L),
            SimInfo(20, 1, "Work", "Verizon", 0xFFF59E0BL)
        )
        assertEquals(20, nextSimToggle(sims, 10)?.subscriptionId)
        assertEquals(10, nextSimToggle(sims, 20)?.subscriptionId)
        assertEquals(10, nextSimToggle(sims, null)?.subscriptionId)
        assertNull(nextSimToggle(emptyList(), 10))
    }

    @Test
    fun lanPairingUriFormatsCleanly() {
        assertEquals(
            "http://192.168.1.50:8765/#pair=abcdef123456",
            buildLanPairingUri("http://192.168.1.50:8765/", "abcdef123456")
        )
        assertEquals(
            "http://192.168.1.50:8765/#pair=xyz",
            buildLanPairingUri("http://192.168.1.50:8765", "xyz")
        )
    }

    @Test
    fun repositoryFilteringCategoriesAndFoldersWork() {
        val repo = VelaRepository(seedSampleData = true)
        val all = repo.filterConversations()
        assertTrue(all.isNotEmpty())

        val otpOnly = repo.filterConversations(category = InboxCategory.OTP)
        assertTrue(otpOnly.all { it.category == InboxCategory.OTP })

        val familyOnly = repo.filterConversations(folderId = "folder_family")
        assertTrue(familyOnly.all { "folder_family" in it.folderIds })
    }

    @Test
    fun incomingSmsPreservesOriginTimestampAndExtractsOtp() {
        val repo = VelaRepository(seedSampleData = false)
        val sent = 1_700_000_000_000L
        val received = sent + 180_000L

        val result = repo.onIncomingSms(
            senderAddress = "ACMEBANK",
            body = "Your verification code is 739104. Valid for 10 min.",
            sentAtMs = sent,
            receivedAtMs = received,
            simSubscriptionId = 1,
            simSlot = 0
        )

        assertNotNull(result)
        val (msg, otp) = result!!
        assertEquals(sent, msg.timestamps.sentAtMs)
        assertEquals(received, msg.timestamps.receivedAtMs)
        assertTrue(msg.timestamps.wasDelayed())
        assertEquals("739104", otp?.code)

        // Duplicate delivery is safely dropped
        val duplicate = repo.onIncomingSms(
            senderAddress = "ACMEBANK",
            body = "Your verification code is 739104. Valid for 10 min.",
            sentAtMs = sent,
            receivedAtMs = received,
            simSubscriptionId = 1,
            simSlot = 0
        )
        assertNull(duplicate)
    }

    @Test
    fun entityIndexerExtractsAndRanksBuckets() {
        val repo = VelaRepository(seedSampleData = true)
        val counts = repo.indexBucketCounts()
        assertTrue((counts[org.velamessages.app.data.IndexBucket.FOLDERS] ?: 0) >= 2)
        assertTrue((counts[org.velamessages.app.data.IndexBucket.IMAGES] ?: 0) >= 2)
        assertTrue((counts[org.velamessages.app.data.IndexBucket.FILES] ?: 0) >= 2)
        assertTrue((counts[org.velamessages.app.data.IndexBucket.ADDRESSES] ?: 0) >= 2)
        assertTrue((counts[org.velamessages.app.data.IndexBucket.LINKS] ?: 0) >= 2)
        assertTrue((counts[org.velamessages.app.data.IndexBucket.CODES] ?: 0) >= 2)
        assertTrue((counts[org.velamessages.app.data.IndexBucket.EMAILS] ?: 0) >= 1)
        assertTrue((counts[org.velamessages.app.data.IndexBucket.PHONES] ?: 0) >= 1)

        val photos = repo.searchIndexedBucket(org.velamessages.app.data.IndexBucket.IMAGES, "ramen")
        assertTrue(photos.any { it.value == "ramen_spot_photo.jpg" })

        val austin = repo.searchIndexedBucket(org.velamessages.app.data.IndexBucket.ADDRESSES, "Evergreen")
        assertTrue(austin.any { it.value.contains("742 Evergreen Terrace") })

        val pdf = repo.searchIndexedBucket(org.velamessages.app.data.IndexBucket.FILES, "lease")
        assertTrue(pdf.any { it.value == "lease_agreement_2026.pdf" })

        val email = repo.searchIndexedBucket(org.velamessages.app.data.IndexBucket.EMAILS, "ops@vela")
        assertTrue(email.any { it.value == "ops@vela.org" })

        val phone = repo.searchIndexedBucket(org.velamessages.app.data.IndexBucket.PHONES, "555-0199")
        assertTrue(phone.any { it.value.contains("555-0199") })
    }

    @Test
    fun spamRegexQuarantinesAndWhitelistOverrides() {
        val repo = VelaRepository(seedSampleData = false)
        repo.addSpamRule(
            SpamRule(
                name = "Test Bitly",
                kind = SpamRuleKind.REGEX,
                target = SpamTargetField.BODY,
                pattern = "bit\\.ly/[a-z0-9]+"
            )
        )

        val blocked = repo.onIncomingSms(
            senderAddress = "+18005551111",
            body = "Urgent! Visit bit.ly/abc123",
            sentAtMs = 1_700_000_100_000L,
            receivedAtMs = 1_700_000_100_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )
        assertNull(blocked)
        assertEquals(1, repo.quarantine.value.size)

        val item = repo.quarantine.value.first()
        repo.notSpamAndWhitelist(item)
        assertTrue(repo.quarantine.value.isEmpty())
        assertTrue(normalizeAddress("+18005551111") in repo.whitelist.value)
    }

    @Test
    fun timestampDelayCheckIsAccurate() {
        val delayed = TimestampInfo(sentAtMs = 1_000_000L, receivedAtMs = 1_120_000L)
        assertTrue(delayed.wasDelayed(60_000L))
        assertEquals(120L, delayed.delaySeconds)
    }

    @Test
    fun previewMetadataPropagatesForImagesFilesLinksAndAddresses() {
        val repo = VelaRepository(seedSampleData = true)

        val ramen = repo.searchIndexedBucket(IndexBucket.IMAGES, "ramen")
            .firstOrNull { it.value == "ramen_spot_photo.jpg" }
        assertNotNull(ramen)
        assertEquals("image/jpeg", ramen!!.mimeType)
        assertEquals(482304L, ramen.byteSize)
        assertEquals(1440, ramen.width)
        assertEquals(1080, ramen.height)
        assertEquals("content://media/vela/ramen_spot_photo.jpg", ramen.uri)

        val lease = repo.searchIndexedBucket(IndexBucket.FILES, "lease")
            .firstOrNull { it.value == "lease_agreement_2026.pdf" }
        assertNotNull(lease)
        assertEquals("application/pdf", lease!!.mimeType)
        assertEquals(245760L, lease.byteSize)
        assertEquals("content://media/vela/lease_agreement_2026.pdf", lease.uri)

        val links = repo.searchIndexedBucket(IndexBucket.LINKS, "vela.local")
        assertTrue(links.any { it.uri == "https://vela.local/docs/rev3" })

        val mapPins = repo.searchIndexedBucket(IndexBucket.ADDRESSES, "Geary")
        assertTrue(mapPins.any { it.uri?.contains("maps.google.com") == true })
    }

    @Test
    fun previewParsingAndFormattingHelpersWorkWithoutAndroidFramework() {
        val street = extractAddressPreviewMeta("742 Evergreen Terrace, Austin, TX 78701")
        assertFalse(street.isMapLink)
        assertEquals("742 Evergreen Terrace", street.headline)
        assertEquals("Austin, TX 78701", street.subtitle)

        val mapUrl = extractAddressPreviewMeta("https://maps.google.com/?q=672+Geary+St,+San+Francisco")
        assertTrue(mapUrl.isMapLink)
        assertEquals("672 Geary St", mapUrl.headline)
        assertEquals("San Francisco", mapUrl.subtitle)

        val link = extractLinkPreviewMeta("https://www.vela.local/docs/rev_3")
        assertTrue(link.isSecure)
        assertEquals("vela.local", link.host)
        assertEquals("docs / rev 3", link.pathLabel)
        assertEquals("V", link.badgeLetter)

        assertEquals("PDF", fileExtensionBadge("lease_agreement_2026.pdf", "application/pdf").extLabel)
        assertEquals("Spreadsheet", fileExtensionBadge("bom_rev3.xlsx").categoryLabel)
        assertEquals("Archive", fileExtensionBadge("bundle.zip").categoryLabel)

        assertEquals("", formatByteSize(null))
        assertEquals("512 B", formatByteSize(512L))
        assertEquals("471 KB", formatByteSize(482304L))
        assertEquals("1.5 MB", formatByteSize(1_572_864L))

        assertFalse(isRealLocalUri("content://media/vela/ramen_spot_photo.jpg"))
        assertTrue(isRealLocalUri("content://com.android.providers.media.documents/document/image%3A42"))
    }

    @Test
    fun folderPreviewsAndOutgoingAttachmentIndexingWork() {
        val repo = VelaRepository(seedSampleData = true)
        val familyPreviews = repo.folderPreviewConversations("folder_family")
        assertTrue(familyPreviews.isNotEmpty())
        assertTrue(familyPreviews.all { "folder_family" in it.folderIds })

        val attached = Attachment(
            id = "att_out_1",
            messageId = "pending",
            mimeType = "image/png",
            fileName = "receipt_scan.png",
            localUri = "content://com.android.providers.downloads.documents/document/99",
            byteSize = 98_304L,
            width = 800,
            height = 1200
        )
        val sent = repo.queueOutgoingMessage(
            conversationId = "conv_maya",
            body = "Here is the receipt",
            sim = repo.sims.value.first(),
            transport = MessageTransport.MMS,
            pendingUndo = false,
            attachments = listOf(attached)
        )
        assertEquals(1, sent.attachments.size)
        val indexed = repo.searchIndexedBucket(IndexBucket.IMAGES, "receipt_scan")
        assertTrue(indexed.any { it.value == "receipt_scan.png" && it.byteSize == 98_304L && it.width == 800 })
    }

    @Test
    fun canonicalPhoneMatchKeyAndHistoricalMmsBatchSyncWork() {
        assertEquals("4155551234", canonicalPhoneMatchKey("+1 (415) 555-1234"))
        assertEquals("4155551234", canonicalPhoneMatchKey("14155551234"))
        assertEquals("4155551234", canonicalPhoneMatchKey("415-555-1234"))
        assertEquals("GITHUB", canonicalPhoneMatchKey("github"))

        val repo = VelaRepository(seedSampleData = false)
        val batch = listOf(
            HistoricalMessageInput(
                androidMsgId = 101L,
                androidThreadId = 7L,
                participants = listOf("+14155551234"),
                displayName = "Alex Rivera",
                senderAddress = "+14155551234",
                body = "Hey are we meeting today?",
                direction = MessageDirection.INCOMING,
                transport = MessageTransport.SMS,
                sentAtMs = 1_700_000_010_000L,
                receivedAtMs = 1_700_000_010_000L,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = true
            ),
            HistoricalMessageInput(
                androidMsgId = 202L,
                androidThreadId = 7L,
                participants = listOf("(415) 555-1234"),
                displayName = "Alex Rivera",
                senderAddress = "Me",
                body = "Yes! Sending the photo now",
                direction = MessageDirection.OUTGOING,
                transport = MessageTransport.MMS,
                sentAtMs = 1_700_000_020_000L,
                receivedAtMs = 1_700_000_020_000L,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = true,
                attachments = listOf(
                    Attachment(
                        id = "mms_part_55",
                        messageId = "mms_202",
                        mimeType = "image/jpeg",
                        fileName = "dinner.jpg",
                        localUri = "content://mms/part/55",
                        byteSize = 0L
                    )
                )
            ),
            HistoricalMessageInput(
                androidMsgId = 303L,
                androidThreadId = 9L,
                participants = listOf("+14155551111", "+14155552222"),
                displayName = "Family Group",
                senderAddress = "+14155551111",
                body = "Happy holidays everyone!",
                direction = MessageDirection.INCOMING,
                transport = MessageTransport.MMS,
                sentAtMs = 1_700_000_030_000L,
                receivedAtMs = 1_700_000_030_000L,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = false
            )
        )

        val (imported, skipped) = repo.importHistoricalBatch(batch)
        assertEquals(3, imported)
        assertEquals(0, skipped)
        // 1:1 SMS + MMS merged into ONE thread; group MMS is a second thread
        assertEquals(2, repo.conversations.value.size)

        val alexConv = repo.conversations.value.first { it.displayName == "Alex Rivera" }
        val alexMsgs = repo.messagesByConversation.value[alexConv.id].orEmpty()
        assertEquals(2, alexMsgs.size)
        assertEquals(MessageDirection.INCOMING, alexMsgs[0].direction)
        assertEquals(MessageDirection.OUTGOING, alexMsgs[1].direction)

        val photos = repo.searchIndexedBucket(IndexBucket.IMAGES, "dinner")
        assertTrue(photos.any { it.value == "dinner.jpg" && it.uri == "content://mms/part/55" })

        val groupConv = repo.conversations.value.first { it.isGroup }
        assertEquals(1, groupConv.unreadCount)

        // Re-importing the same batch deduplicates cleanly
        val (reImp, reSkip) = repo.importHistoricalBatch(batch)
        assertEquals(0, reImp)
        assertEquals(3, reSkip)
    }

    @Test
    fun videoIndexingPerConversationRotaryAndThreadSortToggleWork() {
        val repo = VelaRepository(seedSampleData = true)

        // Default thread sort order is Chronological (threadNewestFirst == false)
        assertFalse(AppSettings().threadNewestFirst)
        assertFalse(repo.settings.value.threadNewestFirst)
        repo.updateSettings { it.copy(threadNewestFirst = true) }
        assertTrue(repo.settings.value.threadNewestFirst)
        repo.updateSettings { it.copy(threadNewestFirst = false) }
        assertFalse(repo.settings.value.threadNewestFirst)

        // Video attachment in SeedData (m_david_1) routes to IndexBucket.VIDEOS
        val globalVideos = repo.searchIndexedBucket(IndexBucket.VIDEOS, "")
        assertTrue(globalVideos.any { it.value == "prototype_demo.mp4" && it.conversationId == "conv_david" })

        // Inline video filename also extracts into IndexBucket.VIDEOS
        val inlineConv = repo.getOrCreateConversation("+14155550999", "Video Friend")
        repo.onIncomingSms(
            senderAddress = "+14155550999",
            body = "Check out vacation_clip.mp4 from yesterday!",
            sentAtMs = 1_700_000_500_000L,
            receivedAtMs = 1_700_000_500_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )
        val inlineVids = repo.searchConversationIndexedBucket(inlineConv.id, IndexBucket.VIDEOS)
        assertTrue(inlineVids.any { it.value == "vacation_clip.mp4" })

        // Per-conversation scoping does not leak entities from other conversations
        val davidCounts = repo.conversationIndexBucketCounts("conv_david")
        assertTrue((davidCounts[IndexBucket.VIDEOS] ?: 0) >= 1)
        assertTrue((davidCounts[IndexBucket.IMAGES] ?: 0) >= 1)
        assertTrue((davidCounts[IndexBucket.FILES] ?: 0) >= 1)
        assertTrue((davidCounts[IndexBucket.ADDRESSES] ?: 0) >= 1)
        val davidVids = repo.searchConversationIndexedBucket("conv_david", IndexBucket.VIDEOS)
        assertTrue(davidVids.all { it.conversationId == "conv_david" })
        assertFalse(davidVids.any { it.value == "vacation_clip.mp4" })

        val mayaVids = repo.searchConversationIndexedBucket("conv_maya", IndexBucket.VIDEOS)
        assertTrue(mayaVids.isEmpty())
    }

    @Test
    fun deleteQuarantinedItemRemovesItem() {
        val repo = VelaRepository(seedSampleData = true)
        assertTrue(repo.quarantine.value.isNotEmpty())
        val firstId = repo.quarantine.value.first().message.id
        repo.deleteQuarantinedItem(firstId)
        assertFalse(repo.quarantine.value.any { it.message.id == firstId })
    }

    @Test
    fun v110SwipeReplyAudioPassbookDedupAndSettingsWork() {
        val repo = VelaRepository(seedSampleData = true)

        // New persisted settings defaults & toggles
        assertFalse(repo.settings.value.compactInbox)
        assertTrue(repo.settings.value.otpCopyAutoMarkRead)
        repo.updateSettings { it.copy(compactInbox = true, otpCopyAutoMarkRead = false) }
        assertTrue(repo.settings.value.compactInbox)
        assertFalse(repo.settings.value.otpCopyAutoMarkRead)

        // Quoted reply linkage preserved on outgoing send
        val replyMsg = repo.queueOutgoingMessage(
            conversationId = "conv_maya",
            body = "Sounds great, see you there!",
            sim = repo.sims.value.first(),
            transport = MessageTransport.RCS_MLS_PEER,
            pendingUndo = false,
            replyToMessageId = "m_maya_3"
        )
        assertEquals("m_maya_3", replyMsg.replyToMessageId)

        // Audio attachment detection
        assertTrue(isAudioAttachment("voice_note.m4a", "audio/mp4"))
        assertTrue(isAudioAttachment("clip.opus", null))
        assertTrue(isAudioAttachment("voicemail.mp3", "application/octet-stream"))
        assertFalse(isAudioAttachment("ramen.jpg", "image/jpeg"))
        assertFalse(isAudioAttachment("demo.mp4", "video/mp4"))

        // Duplicate same-day Bill Due SMS entries are deduplicated in Passbook
        val freshRepo = VelaRepository(seedSampleData = false)
        val sameDayMs = 1_750_000_000_000L
        val dupBills = listOf(
            HistoricalMessageInput(
                androidMsgId = 901L,
                androidThreadId = 42L,
                participants = listOf("+18005551212"),
                displayName = "Water Co",
                senderAddress = "+18005551212",
                body = "Your bill due is \$67.65 for acct 1234",
                direction = MessageDirection.INCOMING,
                transport = MessageTransport.SMS,
                sentAtMs = sameDayMs,
                receivedAtMs = sameDayMs,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = true
            ),
            HistoricalMessageInput(
                androidMsgId = 902L,
                androidThreadId = 42L,
                participants = listOf("+18005551212"),
                displayName = "Water Co",
                senderAddress = "+18005551212",
                body = "Your bill due is \$67.65 for acct 1234",
                direction = MessageDirection.INCOMING,
                transport = MessageTransport.SMS,
                sentAtMs = sameDayMs + 60_000L,
                receivedAtMs = sameDayMs + 60_000L,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = true
            )
        )
        freshRepo.importHistoricalBatch(dupBills)
        assertEquals(1, freshRepo.passbookCards.value.size)
    }

    @Test
    fun streamingSyncProgressAndDeferredIndexRebuildWork() {
        assertNull(SyncProgress().progressFraction)
        assertEquals(0.5f, SyncProgress(scannedCount = 50, totalCount = 100).progressFraction!!, 0.001f)
        assertEquals(1.0f, SyncProgress(scannedCount = 150, totalCount = 100).progressFraction!!, 0.001f)

        val repo = VelaRepository(seedSampleData = false)
        val batch = listOf(
            HistoricalMessageInput(
                androidMsgId = 701L,
                androidThreadId = 55L,
                participants = listOf("+14155558888"),
                displayName = "Stream Contact",
                senderAddress = "+14155558888",
                body = "Check https://example.org/doc.pdf",
                direction = MessageDirection.INCOMING,
                transport = MessageTransport.SMS,
                sentAtMs = 1_750_000_100_000L,
                receivedAtMs = 1_750_000_100_000L,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = false
            )
        )
        val (imp, skp) = repo.importHistoricalBatch(batch, rebuildIndex = false)
        assertEquals(1, imp)
        assertEquals(0, skp)
        // Conversation is visible immediately even before index rebuild
        assertEquals(1, repo.conversations.value.size)
        assertTrue(repo.indexedEntities.value.isEmpty())

        // Single final index rebuild populates links immediately
        repo.rebuildEntityIndex()
        assertTrue(repo.searchIndexedBucket(IndexBucket.LINKS, "example.org").isNotEmpty())
    }

    @Test
    fun groupConsecutiveMediaMessages_mergesBurstAndKeepsAudioSeparate() {
        val base = 1_750_000_000_000L
        val m1 = org.velamessages.app.data.Message(
            id = "b1", conversationId = "c1", senderAddress = "+1555", body = "",
            direction = MessageDirection.INCOMING, status = org.velamessages.app.data.MessageStatus.DELIVERED,
            timestamps = TimestampInfo(base, base),
            attachments = listOf(Attachment(id = "a1", messageId = "b1", mimeType = "image/jpeg", fileName = "1.jpg", localUri = "content://media/vela/1.jpg"))
        )
        val m2 = m1.copy(
            id = "b2", timestamps = TimestampInfo(base + 15_000L, base + 15_000L),
            attachments = listOf(Attachment(id = "a2", messageId = "b2", mimeType = "image/jpeg", fileName = "2.jpg", localUri = "content://media/vela/2.jpg"))
        )
        val m3 = m1.copy(
            id = "b3", body = "Check these out", timestamps = TimestampInfo(base + 30_000L, base + 30_000L),
            attachments = listOf(Attachment(id = "a3", messageId = "b3", mimeType = "video/mp4", fileName = "3.mp4", localUri = "content://media/vela/3.mp4"))
        )
        val audio = m1.copy(
            id = "aud1", body = "", timestamps = TimestampInfo(base + 40_000L, base + 40_000L),
            attachments = listOf(Attachment(id = "aa", messageId = "aud1", mimeType = "audio/mp4", fileName = "note.m4a", localUri = "content://media/vela/note.m4a"))
        )
        val otherSender = m1.copy(
            id = "other", senderAddress = "+1999", timestamps = TimestampInfo(base + 45_000L, base + 45_000L),
            attachments = listOf(Attachment(id = "ao", messageId = "other", mimeType = "image/png", fileName = "4.png", localUri = "content://media/vela/4.png"))
        )

        val groups = groupConsecutiveMediaMessages(listOf(m1, m2, m3, audio, otherSender))
        assertEquals(3, groups.size)
        assertEquals(3, groups[0].mergedAttachments.size)
        assertEquals("Check these out", groups[0].captionText)
        assertEquals("aud1", groups[1].primaryMessage.id)
        assertEquals("other", groups[2].primaryMessage.id)
    }

    @Test
    fun reactionParserHandlesIosTapbacksGoogleMessagesCustomEmojisAttachmentsAndRemovals() {
        // Classic 6 iOS Tapbacks (straight quotes, smart curly quotes, multiline, truncated ellipsis)
        val liked = parseFallbackReaction("Liked \"See you at 7\"")
        assertNotNull(liked)
        assertEquals("👍", liked!!.emoji)
        assertEquals("See you at 7", liked.targetQuote)
        assertFalse(liked.isRemoval)
        assertEquals(ReactionSource.IOS_TAPBACK, liked.source)

        assertEquals("❤️", parseFallbackReaction("Loved “Dinner tonight?”")?.emoji)
        assertEquals("👎", parseFallbackReaction("Disliked \"Rain check\"")?.emoji)
        assertEquals("😂", parseFallbackReaction("Laughed at \"line 1\nline 2\"")?.emoji)
        assertEquals("‼️", parseFallbackReaction("Emphasized \"Don’t forget…\"")?.emoji)
        assertEquals("❓", parseFallbackReaction("Questioned \"Really?\"")?.emoji)

        // iOS 18+ custom emoji
        val customIos = parseFallbackReaction("Reacted 🔥 to \"Nice work!\"")
        assertNotNull(customIos)
        assertEquals("🔥", customIos!!.emoji)
        assertEquals("Nice work!", customIos.targetQuote)
        assertFalse(customIos.isRemoval)
        assertEquals(ReactionSource.IOS_TAPBACK, customIos.source)

        // Google Messages SMS reactions
        val googleAdd = parseFallbackReaction("👍 to \"Sounds good\"")
        assertNotNull(googleAdd)
        assertEquals("👍", googleAdd!!.emoji)
        assertEquals("Sounds good", googleAdd.targetQuote)
        assertFalse(googleAdd.isRemoval)
        assertEquals(ReactionSource.RCS_UP27, googleAdd.source)

        assertEquals("🎉", parseFallbackReaction("🎉 to “We shipped it!”")?.emoji)

        // Attachment forms
        val imgLike = parseFallbackReaction("Loved an image")
        assertNotNull(imgLike)
        assertEquals("❤️", imgLike!!.emoji)
        assertEquals(ReactionMediaHint.IMAGE, imgLike.targetMediaHint)
        assertNull(imgLike.targetQuote)

        val vidFire = parseFallbackReaction("🔥 to a video")
        assertNotNull(vidFire)
        assertEquals("🔥", vidFire!!.emoji)
        assertEquals(ReactionMediaHint.VIDEO, vidFire.targetMediaHint)

        val audioLike = parseFallbackReaction("Liked an audio message.")
        assertNotNull(audioLike)
        assertEquals("👍", audioLike!!.emoji)
        assertEquals(ReactionMediaHint.AUDIO, audioLike.targetMediaHint)

        // Removals
        val rmClassic = parseFallbackReaction("Removed a like from \"See you at 7\"")
        assertNotNull(rmClassic)
        assertTrue(rmClassic!!.isRemoval)
        assertEquals("👍", rmClassic.emoji)
        assertEquals("See you at 7", rmClassic.targetQuote)

        val rmEmoji = parseFallbackReaction("Removed 🔥 from \"See you at 7\"")
        assertNotNull(rmEmoji)
        assertTrue(rmEmoji!!.isRemoval)
        assertEquals("🔥", rmEmoji.emoji)
        assertEquals("See you at 7", rmEmoji.targetQuote)

        // Non-reactions must return null
        assertNull(parseFallbackReaction("Go to \"store\""))
        assertNull(parseFallbackReaction("See you at 7"))
        assertNull(parseFallbackReaction("Removed a note from \"folder\""))
        assertNull(parseFallbackReaction("abc to \"hello\""))
    }

    @Test
    fun historicalDateDescImportAndIncomingSmsAttachReactionsToOriginalMessage() {
        val repo = VelaRepository(seedSampleData = false)
        val base = 1_760_000_000_000L

        // Chunk 1 (DATE DESC — newer reaction messages arrive BEFORE their older target messages!)
        val chunk1 = listOf(
            HistoricalMessageInput(
                androidMsgId = 104L,
                androidThreadId = 42L,
                participants = listOf("+14155550199"),
                displayName = "Jordan",
                senderAddress = "+14155550199",
                body = "Loved an image",
                direction = MessageDirection.INCOMING,
                transport = MessageTransport.SMS,
                sentAtMs = base + 40_000L,
                receivedAtMs = base + 40_000L,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = true
            ),
            HistoricalMessageInput(
                androidMsgId = 103L,
                androidThreadId = 42L,
                participants = listOf("+14155550199"),
                displayName = "Jordan",
                senderAddress = "+14155550199",
                body = "🔥 to \"See you at 7\"",
                direction = MessageDirection.INCOMING,
                transport = MessageTransport.SMS,
                sentAtMs = base + 30_000L,
                receivedAtMs = base + 30_000L,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = true
            ),
            HistoricalMessageInput(
                androidMsgId = 102L,
                androidThreadId = 42L,
                participants = listOf("+14155550199"),
                displayName = "Jordan",
                senderAddress = "+14155550199",
                body = "Liked \"See you at 7\"",
                direction = MessageDirection.INCOMING,
                transport = MessageTransport.SMS,
                sentAtMs = base + 20_000L,
                receivedAtMs = base + 20_000L,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = true
            )
        )
        repo.importHistoricalBatch(chunk1, rebuildIndex = false)

        // Chunk 2 (older original messages arrive later)
        val chunk2 = listOf(
            HistoricalMessageInput(
                androidMsgId = 101L,
                androidThreadId = 42L,
                participants = listOf("+14155550199"),
                displayName = "Jordan",
                senderAddress = "Me",
                body = "See you at 7",
                direction = MessageDirection.OUTGOING,
                transport = MessageTransport.SMS,
                sentAtMs = base + 10_000L,
                receivedAtMs = base + 10_000L,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = true
            ),
            HistoricalMessageInput(
                androidMsgId = 100L,
                androidThreadId = 42L,
                participants = listOf("+14155550199"),
                displayName = "Jordan",
                senderAddress = "Me",
                body = "",
                direction = MessageDirection.OUTGOING,
                transport = MessageTransport.MMS,
                sentAtMs = base,
                receivedAtMs = base,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = true,
                attachments = listOf(
                    Attachment(
                        id = "mms_img_1",
                        messageId = "mms_100",
                        mimeType = "image/jpeg",
                        fileName = "table.jpg",
                        localUri = "content://mms/part/1"
                    )
                )
            )
        )
        repo.importHistoricalBatch(chunk2, rebuildIndex = true)

        val conv = repo.conversations.value.first { it.displayName == "Jordan" }
        val msgs = repo.messagesByConversation.value[conv.id].orEmpty()
        assertEquals("Only the 2 real messages should remain after folding reactions", 2, msgs.size)

        val photoMsg = msgs.first { it.attachments.isNotEmpty() }
        val textMsg = msgs.first { it.body == "See you at 7" }
        assertEquals(listOf("❤️"), photoMsg.reactions.map { it.emoji })
        assertTrue(textMsg.reactions.map { it.emoji }.containsAll(listOf("👍", "🔥")))

        // Live incoming reaction attaches without adding a bubble
        repo.onIncomingSms(
            senderAddress = "+14155550199",
            body = "😂 to \"See you at 7\"",
            sentAtMs = base + 50_000L,
            receivedAtMs = base + 50_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )
        val afterAdd = repo.messagesByConversation.value[conv.id].orEmpty()
        assertEquals(2, afterAdd.size)
        assertTrue(afterAdd.first { it.body == "See you at 7" }.reactions.any { it.emoji == "😂" })

        // Live incoming removal strips the reaction without adding a bubble
        repo.onIncomingSms(
            senderAddress = "+14155550199",
            body = "Removed 😂 from \"See you at 7\"",
            sentAtMs = base + 60_000L,
            receivedAtMs = base + 60_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )
        val afterRemove = repo.messagesByConversation.value[conv.id].orEmpty()
        assertEquals(2, afterRemove.size)
        assertFalse(afterRemove.first { it.body == "See you at 7" }.reactions.any { it.emoji == "😂" })

        // Unmatched reaction stays visible so zero data is ever lost
        repo.onIncomingSms(
            senderAddress = "+14155550199",
            body = "Liked \"Older message outside import window\"",
            sentAtMs = base + 70_000L,
            receivedAtMs = base + 70_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )
        val afterUnmatched = repo.messagesByConversation.value[conv.id].orEmpty()
        assertEquals(3, afterUnmatched.size)
        assertTrue(afterUnmatched.any { it.body == "Liked \"Older message outside import window\"" })
    }
}
