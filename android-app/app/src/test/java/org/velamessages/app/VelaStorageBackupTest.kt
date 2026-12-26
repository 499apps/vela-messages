package org.velamessages.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.IntentCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.CloudBackupManager
import org.velamessages.app.data.CloudBackupProvider
import org.velamessages.app.data.CloudBackupTarget
import org.velamessages.app.data.Conversation
import org.velamessages.app.data.CustomFolder
import org.velamessages.app.data.InboxCategory
import org.velamessages.app.data.LockScreenRedaction
import org.velamessages.app.data.Message
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageStatus
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.PersistedSnapshot
import org.velamessages.app.data.Reaction
import org.velamessages.app.data.ReactionSource
import org.velamessages.app.data.Recurrence
import org.velamessages.app.data.ScheduledMessage
import org.velamessages.app.data.SpamPresetPack
import org.velamessages.app.data.SpamRule
import org.velamessages.app.data.SpamRuleKind
import org.velamessages.app.data.SpamTargetField
import org.velamessages.app.data.ThreadCustomization
import org.velamessages.app.data.TimestampInfo
import org.velamessages.app.data.VelaBackupCrypto
import org.velamessages.app.data.VelaLocalDatabase
import java.security.GeneralSecurityException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VelaStorageBackupTest {

    private fun context(): Context = RuntimeEnvironment.getApplication()

    private fun buildRichSnapshot(): PersistedSnapshot {
        val conv1 = Conversation(
            id = "conv_maya",
            androidThreadId = 42L,
            participants = listOf("+14155550142"),
            displayName = "Maya Lin",
            isGroup = false,
            category = InboxCategory.PERSONAL,
            categoryManualOverride = true,
            folderIds = listOf("folder_family", "folder_vip"),
            contactTag = "Close Friend",
            isPinned = true,
            pinOrder = 1L,
            isArchived = false,
            isMuted = false,
            isVaultLocked = false,
            unreadCount = 2,
            lastMessageId = "m_maya_2",
            lastMessagePreview = "Meet at 7pm?",
            lastMessageAtMs = 1_750_000_020_000L,
            lastSimSlot = 0,
            lastTransport = MessageTransport.RCS_MLS_PEER,
            rcsCapable = true,
            draftText = "On my way",
            deletedAtMs = null
        )
        val conv2 = Conversation(
            id = "conv_group",
            androidThreadId = 99L,
            participants = listOf("+14155550101", "+14155550102"),
            displayName = "Weekend Crew",
            isGroup = true,
            category = InboxCategory.UPDATES,
            categoryManualOverride = false,
            folderIds = emptyList(),
            contactTag = null,
            isPinned = false,
            pinOrder = null,
            isArchived = true,
            isMuted = true,
            isVaultLocked = true,
            unreadCount = 0,
            lastMessageId = "m_grp_1",
            lastMessagePreview = "Tickets booked",
            lastMessageAtMs = 1_750_000_010_000L,
            lastSimSlot = 1,
            lastTransport = MessageTransport.MMS,
            rcsCapable = false,
            draftText = null,
            deletedAtMs = 1_750_000_099_000L
        )

        val msg1 = Message(
            id = "m_maya_1",
            conversationId = "conv_maya",
            androidMsgId = 1001L,
            rcsMessageId = "rcs-abc-123",
            senderAddress = "+14155550142",
            recipientAddresses = listOf("+14155550999"),
            body = "Check out this ramen photo!",
            direction = MessageDirection.INCOMING,
            status = MessageStatus.DISPLAYED,
            transport = MessageTransport.RCS_MLS_PEER,
            timestamps = TimestampInfo(sentAtMs = 1_750_000_001_000L, receivedAtMs = 1_750_000_005_000L),
            simSubscriptionId = 10,
            simSlot = 0,
            isRead = true,
            isStarred = true,
            isVaultEncrypted = false,
            editedAtMs = 1_750_000_006_000L,
            replyToMessageId = null,
            deletedAtMs = null,
            dedupKey = "dedup_m_maya_1",
            attachments = listOf(
                Attachment(
                    id = "att_1",
                    messageId = "m_maya_1",
                    mimeType = "image/jpeg",
                    fileName = "ramen.jpg",
                    localUri = "content://mms/part/10",
                    byteSize = 482_304L,
                    thumbnailUri = "content://mms/part/10_thumb",
                    width = 1440,
                    height = 1080,
                    durationMs = null,
                    isEncrypted = true
                ),
                Attachment(
                    id = "att_2",
                    messageId = "m_maya_1",
                    mimeType = "video/mp4",
                    fileName = "sizzle.mp4",
                    localUri = "content://mms/part/11",
                    byteSize = 1_240_000L,
                    thumbnailUri = null,
                    width = 1080,
                    height = 1920,
                    durationMs = 8_500L,
                    isEncrypted = false
                )
            ),
            reactions = listOf(
                Reaction(
                    id = "rx_1",
                    messageId = "m_maya_1",
                    emoji = "🔥",
                    sender = "Me",
                    source = ReactionSource.RCS_UP27,
                    createdAtMs = 1_750_000_007_000L
                ),
                Reaction(
                    id = "rx_2",
                    messageId = "m_maya_1",
                    emoji = "❤️",
                    sender = "+14155550142",
                    source = ReactionSource.IOS_TAPBACK,
                    createdAtMs = 1_750_000_008_000L
                )
            ),
            errorMessage = null
        )
        val msg2 = Message(
            id = "m_maya_2",
            conversationId = "conv_maya",
            androidMsgId = 1002L,
            rcsMessageId = null,
            senderAddress = "Me",
            recipientAddresses = listOf("+14155550142"),
            body = "Meet at 7pm?",
            direction = MessageDirection.OUTGOING,
            status = MessageStatus.FAILED,
            transport = MessageTransport.SMS,
            timestamps = TimestampInfo(sentAtMs = 1_750_000_020_000L, receivedAtMs = 1_750_000_020_000L),
            simSubscriptionId = 20,
            simSlot = 1,
            isRead = true,
            isStarred = false,
            isVaultEncrypted = true,
            editedAtMs = null,
            replyToMessageId = "m_maya_1",
            deletedAtMs = null,
            dedupKey = "dedup_m_maya_2",
            attachments = emptyList(),
            reactions = listOf(
                Reaction(
                    id = "rx_3",
                    messageId = "m_maya_2",
                    emoji = "👍",
                    sender = "+14155550142",
                    source = ReactionSource.LOCAL,
                    createdAtMs = 1_750_000_021_000L
                )
            ),
            errorMessage = "Radio off"
        )
        val msg3 = Message(
            id = "m_grp_1",
            conversationId = "conv_group",
            androidMsgId = 2001L,
            rcsMessageId = null,
            senderAddress = "+14155550101",
            recipientAddresses = listOf("+14155550102", "+14155550999"),
            body = "Tickets booked",
            direction = MessageDirection.INCOMING,
            status = MessageStatus.DELIVERED,
            transport = MessageTransport.MMS,
            timestamps = TimestampInfo(sentAtMs = 1_750_000_010_000L, receivedAtMs = 1_750_000_010_500L),
            simSubscriptionId = null,
            simSlot = null,
            isRead = false,
            isStarred = true,
            isVaultEncrypted = false,
            editedAtMs = null,
            replyToMessageId = null,
            deletedAtMs = null,
            dedupKey = "dedup_m_grp_1",
            attachments = emptyList(),
            reactions = emptyList(),
            errorMessage = null
        )

        val folders = listOf(
            CustomFolder("folder_family", "Family", 0xFF38BDF8L, "home", 0, 1_750_000_000_000L),
            CustomFolder("folder_vip", "VIP", 0xFFF59E0BL, null, 1, 1_750_000_000_100L)
        )
        val customizations = mapOf(
            "conv_maya" to ThreadCustomization(
                conversationId = "conv_maya",
                bubbleOutgoingArgb = 0xFF0EA5E9L,
                bubbleIncomingArgb = 0xFF1E293BL,
                ringtoneUri = "content://media/internal/audio/media/7",
                repeatReminderMinutes = 15,
                isVip = true,
                defaultSimSubscriptionId = 10,
                preferredTransport = MessageTransport.RCS_MLS_PEER,
                redactionOverride = LockScreenRedaction.HIDE_ALL
            )
        )
        val spamRules = listOf(
            SpamRule(
                id = "rule_phish",
                name = "Short links",
                kind = SpamRuleKind.REGEX,
                target = SpamTargetField.BODY,
                pattern = "bit\\.ly/[a-z0-9]+",
                caseSensitive = false,
                enabled = true,
                scoreWeight = 90,
                presetPack = SpamPresetPack.PHISHING_URLS,
                createdAtMs = 1_750_000_000_200L
            ),
            SpamRule(
                id = "rule_custom",
                name = "Blocked sender",
                kind = SpamRuleKind.EXACT_SENDER,
                target = SpamTargetField.SENDER,
                pattern = "+18005559999",
                caseSensitive = true,
                enabled = false,
                scoreWeight = 100,
                presetPack = null,
                createdAtMs = 1_750_000_000_300L
            )
        )
        val whitelist = linkedSetOf("+14155550142", "ACMEBANK")
        val scheduled = listOf(
            ScheduledMessage(
                id = "sched_1",
                conversationId = "conv_maya",
                recipientAddresses = listOf("+14155550142"),
                body = "Happy birthday!",
                simSubscriptionId = 10,
                transport = MessageTransport.RCS_IMS,
                scheduledForMs = 1_760_000_000_000L,
                recurrence = Recurrence.YEARLY,
                isActive = true,
                lastSentAtMs = 1_728_000_000_000L,
                createdAtMs = 1_750_000_000_400L
            )
        )
        val cloudTargets = listOf(
            CloudBackupTarget(
                provider = CloudBackupProvider.DROPBOX,
                treeUri = "content://com.dropbox.android.provider.FileSystemProvider/tree/Backups",
                folderDisplayName = "Dropbox / Backups",
                lastBackupAtMs = null,
                lastBackupFileName = null,
                lastBackupByteSize = 0L,
                lastError = "Offline"
            ),
            CloudBackupTarget(
                provider = CloudBackupProvider.GOOGLE_DRIVE,
                treeUri = "content://com.google.android.apps.docs.storage/tree/primary%3AVela",
                folderDisplayName = "Vela Backups",
                lastBackupAtMs = 1_750_000_050_000L,
                lastBackupFileName = "vela-backup-20261226-120000.velabak",
                lastBackupByteSize = 18_432L,
                lastError = null
            )
        )

        return PersistedSnapshot(
            conversations = listOf(conv1, conv2),
            messagesByConversation = mapOf(
                "conv_maya" to listOf(msg1, msg2),
                "conv_group" to listOf(msg3)
            ),
            folders = folders,
            customizations = customizations,
            spamRules = spamRules,
            whitelist = whitelist,
            scheduledMessages = scheduled,
            cloudTargets = cloudTargets
        )
    }

    @Test
    fun sqliteWal_fullSnapshotRoundTripAndHelperMethods() {
        val db = VelaLocalDatabase(context(), databaseName = "test_roundtrip.db")
        try {
            assertTrue(db.isEmpty())

            val expected = buildRichSnapshot()
            db.saveSnapshot(expected)
            assertFalse(db.isEmpty())

            val loaded = db.loadSnapshot()
            assertEquals(expected, loaded)

            // Verify starred messages preserved accurately
            val starredIds = loaded.messagesByConversation.values
                .flatten()
                .filter { it.isStarred }
                .map { it.id }
                .toSet()
            assertEquals(setOf("m_maya_1", "m_grp_1"), starredIds)

            // Verify upsertConversation, upsertMessages, and saveCloudTargets
            val updatedConv = expected.conversations.first().copy(draftText = "Updated draft", unreadCount = 5)
            db.upsertConversation(updatedConv)
            val newMessage = Message(
                id = "m_maya_3",
                conversationId = "conv_maya",
                senderAddress = "Me",
                body = "Just arrived",
                direction = MessageDirection.OUTGOING,
                status = MessageStatus.SENT,
                transport = MessageTransport.SMS,
                timestamps = TimestampInfo(1_750_000_030_000L, 1_750_000_030_000L)
            )
            db.upsertMessages("conv_maya", listOf(newMessage))

            val replacedTargets = listOf(
                CloudBackupTarget(
                    provider = CloudBackupProvider.ONEDRIVE,
                    treeUri = "content://com.microsoft.skydrive.content.StorageAccessProvider/tree/Vela",
                    folderDisplayName = "OneDrive / Vela",
                    lastBackupAtMs = 1_750_000_060_000L,
                    lastBackupFileName = "vela-backup-20261226-130000.velabak",
                    lastBackupByteSize = 24_000L,
                    lastError = null
                )
            )
            db.saveCloudTargets(replacedTargets)

            val afterUpdates = db.loadSnapshot()
            assertEquals("Updated draft", afterUpdates.conversations.first { it.id == "conv_maya" }.draftText)
            assertEquals(5, afterUpdates.conversations.first { it.id == "conv_maya" }.unreadCount)
            assertEquals(3, afterUpdates.messagesByConversation["conv_maya"]?.size)
            assertEquals(replacedTargets, afterUpdates.cloudTargets)
        } finally {
            db.close()
            context().deleteDatabase("test_roundtrip.db")
        }
    }

    @Test
    fun sqliteWal_bulk1000MessagesSaveAndLoadUnder5Seconds() {
        val db = VelaLocalDatabase(context(), databaseName = "test_bulk_1000.db")
        try {
            val baseTime = 1_750_000_000_000L
            val convs = (0 until 10).map { cIdx ->
                Conversation(
                    id = "conv_$cIdx",
                    participants = listOf("+1415555100$cIdx"),
                    displayName = "Contact $cIdx",
                    lastMessageAtMs = baseTime + cIdx * 1000L
                )
            }
            val messagesByConv = convs.associate { conv ->
                conv.id to (0 until 100).map { mIdx ->
                    val ts = baseTime + mIdx * 1_000L
                    Message(
                        id = "${conv.id}_msg_$mIdx",
                        conversationId = conv.id,
                        senderAddress = if (mIdx % 2 == 0) conv.participants.first() else "Me",
                        body = "Bulk message $mIdx in ${conv.id} for SQLite WAL performance test",
                        direction = if (mIdx % 2 == 0) MessageDirection.INCOMING else MessageDirection.OUTGOING,
                        status = MessageStatus.DELIVERED,
                        transport = if (mIdx % 10 == 0) MessageTransport.MMS else MessageTransport.SMS,
                        timestamps = TimestampInfo(ts, ts + 250L),
                        isStarred = mIdx % 25 == 0,
                        attachments = if (mIdx % 20 == 0) {
                            listOf(
                                Attachment(
                                    id = "att_${conv.id}_$mIdx",
                                    messageId = "${conv.id}_msg_$mIdx",
                                    mimeType = "image/jpeg",
                                    fileName = "photo_$mIdx.jpg",
                                    localUri = "content://mms/part/$mIdx",
                                    byteSize = 123_456L
                                )
                            )
                        } else {
                            emptyList()
                        }
                    )
                }
            }

            val snapshot = PersistedSnapshot(conversations = convs, messagesByConversation = messagesByConv)

            val startNs = System.nanoTime()
            db.saveSnapshot(snapshot)
            val loaded = db.loadSnapshot()
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

            val totalMessages = loaded.messagesByConversation.values.sumOf { it.size }
            assertEquals(1_000, totalMessages)
            assertEquals(10, loaded.conversations.size)
            assertTrue("Expected 1,000-message save+load < 5000ms, took ${elapsedMs}ms", elapsedMs < 5_000L)
        } finally {
            db.close()
            context().deleteDatabase("test_bulk_1000.db")
        }
    }

    @Test
    fun backupCrypto_encryptDecryptRoundTripAndTamperRejection() {
        val snapshot = buildRichSnapshot()
        val passphrase = "correct-horse-battery-staple"

        // Pure JSON helper round-trip
        val json = VelaBackupCrypto.snapshotToJson(snapshot)
        assertEquals(snapshot, VelaBackupCrypto.snapshotFromJson(json))

        // Short passphrase rejected
        try {
            VelaBackupCrypto.encryptSnapshot(snapshot, "short")
            fail("Expected IllegalArgumentException for passphrase shorter than 8 chars")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        // Valid encrypt/decrypt round-trip
        val archive = VelaBackupCrypto.encryptSnapshot(snapshot, passphrase)
        val headerMagic = String(archive.copyOfRange(0, 8), Charsets.US_ASCII)
        assertEquals(VelaBackupCrypto.MAGIC_HEADER, headerMagic)
        assertEquals(snapshot, VelaBackupCrypto.decryptSnapshot(archive, passphrase))

        // Wrong passphrase rejected
        try {
            VelaBackupCrypto.decryptSnapshot(archive, "wrong-passphrase-123")
            fail("Expected GeneralSecurityException for wrong passphrase")
        } catch (_: GeneralSecurityException) {
            // Expected
        }

        // Tampered ciphertext byte rejected
        val tamperedCipher = archive.copyOf().apply {
            this[lastIndex] = (this[lastIndex].toInt() xor 0xFF).toByte()
        }
        try {
            VelaBackupCrypto.decryptSnapshot(tamperedCipher, passphrase)
            fail("Expected GeneralSecurityException for tampered ciphertext")
        } catch (_: GeneralSecurityException) {
            // Expected
        }

        // Tampered header byte (salt) rejected
        val tamperedSalt = archive.copyOf().apply {
            this[10] = (this[10].toInt() xor 0x01).toByte()
        }
        try {
            VelaBackupCrypto.decryptSnapshot(tamperedSalt, passphrase)
            fail("Expected GeneralSecurityException for tampered salt")
        } catch (_: GeneralSecurityException) {
            // Expected
        }

        // Bad magic header rejected
        val badMagic = archive.copyOf().apply {
            "VELABAK1".toByteArray(Charsets.US_ASCII).copyInto(this, 0)
        }
        try {
            VelaBackupCrypto.decryptSnapshot(badMagic, passphrase)
            fail("Expected IllegalArgumentException for bad magic header")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        // Truncated archive rejected
        try {
            VelaBackupCrypto.decryptSnapshot(archive.copyOfRange(0, 12), passphrase)
            fail("Expected IllegalArgumentException for truncated archive")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }

    @Test
    fun backupCrypto_gzipCompressionReducesRepetitivePayloadSize() {
        val conv = Conversation(id = "conv_bulk", participants = listOf("+14155550100"))
        val repeatedBody = "This is a repetitive message body that compresses extremely well with GZIP. ".repeat(4)
        val messages = (0 until 200).map { i ->
            Message(
                id = "m_$i",
                conversationId = conv.id,
                senderAddress = "+14155550100",
                body = repeatedBody,
                direction = MessageDirection.INCOMING,
                status = MessageStatus.DELIVERED,
                timestamps = TimestampInfo(1_750_000_000_000L + i, 1_750_000_000_000L + i)
            )
        }
        val snapshot = PersistedSnapshot(
            conversations = listOf(conv),
            messagesByConversation = mapOf(conv.id to messages)
        )

        val rawJsonBytes = VelaBackupCrypto.snapshotToJson(snapshot).toByteArray(Charsets.UTF_8)
        val archive = VelaBackupCrypto.encryptSnapshot(snapshot, "compression-check-key")

        assertTrue(
            "Expected encrypted GZIP archive (${archive.size} B) to be much smaller than raw JSON (${rawJsonBytes.size} B)",
            archive.size < rawJsonBytes.size / 4
        )
        assertEquals(snapshot, VelaBackupCrypto.decryptSnapshot(archive, "compression-check-key"))
    }

    @Test
    fun cloudBackupManager_detectsProvidersAndBuildsIntentsAndTempFiles() {
        assertEquals(
            CloudBackupProvider.GOOGLE_DRIVE,
            CloudBackupManager.detectProviderFromUri(
                Uri.parse("content://com.google.android.apps.docs.storage/tree/primary%3AVela")
            )
        )
        assertEquals(
            CloudBackupProvider.GOOGLE_DRIVE,
            CloudBackupManager.detectProviderFromUri(
                Uri.parse("content://com.google.android.apps.docs.storage.legacy/tree/123")
            )
        )
        assertEquals(
            CloudBackupProvider.ONEDRIVE,
            CloudBackupManager.detectProviderFromUri(
                Uri.parse("content://com.microsoft.skydrive.content.StorageAccessProvider/tree/root%3AVela")
            )
        )
        assertEquals(
            CloudBackupProvider.DROPBOX,
            CloudBackupManager.detectProviderFromUri(
                Uri.parse("content://com.dropbox.android.provider.FileSystemProvider/tree/Backups")
            )
        )
        assertEquals(
            CloudBackupProvider.CUSTOM_FOLDER,
            CloudBackupManager.detectProviderFromUri(
                Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADocuments")
            )
        )
        assertEquals(
            CloudBackupProvider.CUSTOM_FOLDER,
            CloudBackupManager.detectProviderFromUri(
                Uri.parse("content://org.example.nextcloud.documents/tree/vela")
            )
        )

        val treeIntent = CloudBackupManager.buildOpenTreeIntent(CloudBackupProvider.GOOGLE_DRIVE)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, treeIntent.action)
        assertTrue(treeIntent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0)
        assertTrue(treeIntent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
        assertNotNull(
            IntentCompat.getParcelableExtra(treeIntent, DocumentsContract.EXTRA_INITIAL_URI, Uri::class.java)
        )

        val createIntent = CloudBackupManager.buildCreateDocumentIntent("vela-backup.velabak")
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, createIntent.action)
        assertEquals("vela-backup.velabak", createIntent.getStringExtra(Intent.EXTRA_TITLE))
        assertEquals("application/octet-stream", createIntent.type)

        val sampleBytes = "VELABAK2test".toByteArray(Charsets.US_ASCII)
        val tempFile = CloudBackupManager.writeTempBackupFile(context(), "sub/dir/test.velabak", sampleBytes)
        assertEquals("vela_backups", tempFile.parentFile?.name)
        assertEquals("test.velabak", tempFile.name)
        assertTrue(tempFile.readBytes().contentEquals(sampleBytes))
        assertTrue(CloudBackupManager.isCloudAppInstalled(context(), CloudBackupProvider.CUSTOM_FOLDER))
    }
}
