package org.velamessages.app

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.CloudBackupManager
import org.velamessages.app.data.CloudBackupProvider
import org.velamessages.app.data.CloudBackupTarget
import org.velamessages.app.data.IndexBucket
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageStatus
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.SwipeAction
import org.velamessages.app.data.VelaBackupCrypto
import org.velamessages.app.data.VelaBackupMediaPacker
import org.velamessages.app.data.VelaLocalDatabase
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.security.VelaVaultCrypto
import org.velamessages.app.ui.screens.BackupScreen
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class FreshPhoneBackupRestoreTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun solidPngBytes(color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun freshPhoneRestore_twoDifferentPhotosBothNamedImg0001_openUnderRightMessagesAfterOldFilesDeleted() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val srcDir = File(ctx.cacheDir, "old_phone_media_collision").apply { deleteRecursively(); mkdirs() }
        val dstDir = File(ctx.filesDir, "fresh_phone_media_collision").apply { deleteRecursively(); mkdirs() }
        val srcChatA = File(srcDir, "chat_a").apply { mkdirs() }
        val srcChatB = File(srcDir, "chat_b").apply { mkdirs() }

        val redBytes = solidPngBytes(Color.RED)
        val blueBytes = solidPngBytes(Color.BLUE)
        val fileA = File(srcChatA, "IMG_0001.jpg").apply { writeBytes(redBytes) }
        val fileB = File(srcChatB, "IMG_0001.jpg").apply { writeBytes(blueBytes) }

        val srcDbName = "fresh_collision_src.db"
        val dstDbName = "fresh_collision_dst.db"
        ctx.deleteDatabase(srcDbName)
        ctx.deleteDatabase(dstDbName)
        val srcDb = VelaLocalDatabase(ctx, srcDbName)
        val dstDb = VelaLocalDatabase(ctx, dstDbName)

        try {
            val srcRepo = VelaRepository(seedSampleData = false, localDb = srcDb, asyncInit = false)
            val convA = srcRepo.getOrCreateConversation("+14155550101", displayName = "Alice")
            val convB = srcRepo.getOrCreateConversation("+14155550102", displayName = "Bob")

            val attA = Attachment(
                id = "att_alice_001",
                messageId = "pending",
                mimeType = "image/png",
                fileName = "IMG_0001.jpg",
                byteSize = redBytes.size.toLong(),
                localUri = Uri.fromFile(fileA).toString()
            )
            val attB = Attachment(
                id = "att_bob_001",
                messageId = "pending",
                mimeType = "image/png",
                fileName = "IMG_0001.jpg",
                byteSize = blueBytes.size.toLong(),
                localUri = Uri.fromFile(fileB).toString()
            )

            val msgA = srcRepo.onIncomingMms(
                senderAddress = "+14155550101",
                participants = listOf("+14155550101"),
                displayName = "Alice",
                body = "Sunset photo from Alice",
                attachments = listOf(attA),
                sentAtMs = 1_000L,
                receivedAtMs = 1_000L,
                simSubscriptionId = 1,
                simSlot = 0
            )
            val msgB = srcRepo.onIncomingMms(
                senderAddress = "+14155550102",
                participants = listOf("+14155550102"),
                displayName = "Bob",
                body = "Ocean photo from Bob",
                attachments = listOf(attB),
                sentAtMs = 2_000L,
                receivedAtMs = 2_000L,
                simSubscriptionId = 1,
                simSlot = 0
            )

            val (packed, packStats) = VelaBackupMediaPacker.packAttachmentsForBackup(
                ctx,
                srcRepo.exportPersistedSnapshot()
            )
            assertEquals(2, packStats.embeddedAttachmentCount)
            assertEquals(2, packStats.uniqueBlobCount)

            val archive = VelaBackupCrypto.encryptSnapshot(packed, "FreshPhone#2026")

            // Simulate old phone completely gone: delete original files and source database
            srcDir.deleteRecursively()
            assertFalse(fileA.exists())
            assertFalse(fileB.exists())
            srcDb.close()
            ctx.deleteDatabase(srcDbName)

            // Restore onto a brand-new repository and fresh media directory
            val decrypted = VelaBackupCrypto.decryptSnapshot(archive, "FreshPhone#2026")
            val (materialized, restoreStats) = VelaBackupMediaPacker.materializeRestoredAttachments(
                ctx,
                decrypted,
                outputRootDir = dstDir
            )
            assertEquals(2, restoreStats.restoredAttachmentCount)
            assertEquals(0, restoreStats.missingBlobCount)
            assertEquals(0, restoreStats.corruptHashCount)
            assertTrue(materialized.mediaBlobs.isEmpty())
            assertTrue(materialized.attachmentMediaMap.isEmpty())

            val dstRepo = VelaRepository(seedSampleData = false, localDb = dstDb, asyncInit = false)
            dstRepo.restorePersistedSnapshot(materialized)

            val restoredAttA = dstRepo.messagesByConversation.value[convA.id]!!
                .first { it.id == msgA.id }.attachments.single()
            val restoredAttB = dstRepo.messagesByConversation.value[convB.id]!!
                .first { it.id == msgB.id }.attachments.single()

            assertEquals("IMG_0001.jpg", restoredAttA.fileName)
            assertEquals("IMG_0001.jpg", restoredAttB.fileName)
            assertNotEquals(restoredAttA.localUri, restoredAttB.localUri)

            val restoredFileA = File(Uri.parse(restoredAttA.localUri).path!!)
            val restoredFileB = File(Uri.parse(restoredAttB.localUri).path!!)
            assertTrue(restoredFileA.exists())
            assertTrue(restoredFileB.exists())
            assertArrayEquals(redBytes, restoredFileA.readBytes())
            assertArrayEquals(blueBytes, restoredFileB.readBytes())

            val imageEntities = dstRepo.searchIndexedBucket(IndexBucket.IMAGES, "")
            assertEquals(2, imageEntities.size)
            assertTrue(imageEntities.any { it.uri == restoredAttA.localUri })
            assertTrue(imageEntities.any { it.uri == restoredAttB.localUri })
        } finally {
            srcDir.deleteRecursively()
            dstDir.deleteRecursively()
            dstDb.close()
            ctx.deleteDatabase(srcDbName)
            ctx.deleteDatabase(dstDbName)
        }
    }

    @Test
    fun freshPhoneRestore_identicalForwardedPhotoDeduplicatedInArchive_restoresBothMessagesCleanly() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val srcDir = File(ctx.cacheDir, "old_phone_dedup").apply { deleteRecursively(); mkdirs() }
        val dstDir = File(ctx.filesDir, "fresh_phone_dedup").apply { deleteRecursively(); mkdirs() }
        val sharedBytes = solidPngBytes(Color.GREEN)
        val file1 = File(srcDir, "IMG_0001.jpg").apply { writeBytes(sharedBytes) }

        try {
            val repo = VelaRepository(seedSampleData = false)
            val conv1 = repo.getOrCreateConversation("+14155550201", displayName = "Chat 1")
            val conv2 = repo.getOrCreateConversation("+14155550202", displayName = "Chat 2")

            val m1 = repo.onIncomingMms(
                senderAddress = "+14155550201",
                participants = listOf("+14155550201"),
                displayName = "Chat 1",
                body = "Original",
                attachments = listOf(
                    Attachment(
                        id = "att_dup_1",
                        messageId = "pending",
                        mimeType = "image/png",
                        fileName = "IMG_0001.jpg",
                        byteSize = sharedBytes.size.toLong(),
                        localUri = Uri.fromFile(file1).toString()
                    )
                ),
                sentAtMs = 1_000L,
                receivedAtMs = 1_000L,
                simSubscriptionId = 1,
                simSlot = 0
            )
            val m2 = repo.onIncomingMms(
                senderAddress = "+14155550202",
                participants = listOf("+14155550202"),
                displayName = "Chat 2",
                body = "Forwarded copy",
                attachments = listOf(
                    Attachment(
                        id = "att_dup_2",
                        messageId = "pending",
                        mimeType = "image/png",
                        fileName = "IMG_0001.jpg",
                        byteSize = sharedBytes.size.toLong(),
                        localUri = Uri.fromFile(file1).toString()
                    )
                ),
                sentAtMs = 2_000L,
                receivedAtMs = 2_000L,
                simSubscriptionId = 1,
                simSlot = 0
            )

            val (packed, packStats) = VelaBackupMediaPacker.packAttachmentsForBackup(
                ctx,
                repo.exportPersistedSnapshot()
            )
            assertEquals(2, packStats.embeddedAttachmentCount)
            assertEquals(1, packStats.uniqueBlobCount)

            val archive = VelaBackupCrypto.encryptSnapshot(packed, "DedupPass#2026")
            srcDir.deleteRecursively()

            val decrypted = VelaBackupCrypto.decryptSnapshot(archive, "DedupPass#2026")
            val (materialized, restoreStats) = VelaBackupMediaPacker.materializeRestoredAttachments(
                ctx,
                decrypted,
                outputRootDir = dstDir
            )
            assertEquals(2, restoreStats.restoredAttachmentCount)

            val restored1 = materialized.messagesByConversation[conv1.id]!!.first { it.id == m1.id }.attachments.single()
            val restored2 = materialized.messagesByConversation[conv2.id]!!.first { it.id == m2.id }.attachments.single()
            assertArrayEquals(sharedBytes, File(Uri.parse(restored1.localUri).path!!).readBytes())
            assertArrayEquals(sharedBytes, File(Uri.parse(restored2.localUri).path!!).readBytes())
        } finally {
            srcDir.deleteRecursively()
            dstDir.deleteRecursively()
        }
    }

    @Test
    fun freshPhoneRestore_vaultLockedConversation_unlocksWithSamePassphraseOnBrandNewPhone() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val srcDbName = "fresh_vault_src.db"
        val dstDbName = "fresh_vault_dst.db"
        ctx.deleteDatabase(srcDbName)
        ctx.deleteDatabase(dstDbName)
        val srcVaultPrefs = ctx.getSharedPreferences("fresh_vault_src_prefs", Context.MODE_PRIVATE)
        val dstVaultPrefs = ctx.getSharedPreferences("fresh_vault_dst_prefs", Context.MODE_PRIVATE)
        srcVaultPrefs.edit().clear().commit()
        dstVaultPrefs.edit().clear().commit()

        val srcDb = VelaLocalDatabase(ctx, srcDbName)
        val dstDb = VelaLocalDatabase(ctx, dstDbName)

        try {
            val src = VelaRepository(seedSampleData = false, localDb = srcDb, asyncInit = false)
            src.attachVaultPrefs(srcVaultPrefs)
            assertTrue(src.configureVaultPassphrase("VaultSecret#99"))

            val saved = src.onIncomingSms(
                senderAddress = "+14155550300",
                body = "Recovery seed alpha beta gamma",
                sentAtMs = 5_000L,
                receivedAtMs = 5_000L,
                simSubscriptionId = 1,
                simSlot = 0
            )!!.first
            src.applySwipeAction(saved.conversationId, SwipeAction.MOVE_TO_VAULT)

            val snapshot = src.exportPersistedSnapshot()
            assertNotNull(snapshot.vaultSaltB64)
            assertNotNull(snapshot.vaultVerifierB64)
            val exportedMsg = snapshot.messagesByConversation[saved.conversationId]!!.first { it.id == saved.id }
            assertTrue(
                "Vault message must be encrypted inside backup snapshot",
                exportedMsg.body.startsWith(VelaVaultCrypto.ENVELOPE_PREFIX)
            )
            assertFalse(exportedMsg.body.contains("Recovery seed"))

            val archive = VelaBackupCrypto.encryptSnapshot(snapshot, "BackupPass#88")

            // Wipe source phone completely
            srcVaultPrefs.edit().clear().commit()
            srcDb.close()
            ctx.deleteDatabase(srcDbName)

            // Restore on fresh phone with empty vault prefs
            val dst = VelaRepository(seedSampleData = false, localDb = dstDb, asyncInit = false)
            dst.attachVaultPrefs(dstVaultPrefs)
            val decrypted = VelaBackupCrypto.decryptSnapshot(archive, "BackupPass#88")
            dst.restorePersistedSnapshot(decrypted)

            assertFalse(dst.settings.value.vaultUnlocked)
            assertFalse(dst.isVaultKeyLoaded())
            assertFalse(dst.unlockVaultWithPassphrase("WrongVaultPass"))
            assertTrue(dst.unlockVaultWithPassphrase("VaultSecret#99"))
            val recovered = dst.messagesByConversation.value[saved.conversationId]!!.first { it.id == saved.id }
            assertEquals("Recovery seed alpha beta gamma", recovered.body)
        } finally {
            srcDb.close()
            dstDb.close()
            ctx.deleteDatabase(srcDbName)
            ctx.deleteDatabase(dstDbName)
            srcVaultPrefs.edit().clear().commit()
            dstVaultPrefs.edit().clear().commit()
        }
    }

    @Test
    fun freshPhoneRestore_unsafeFilenamePathTraversal_sanitizedInsideRestoredMediaDir() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val srcDir = File(ctx.cacheDir, "old_phone_traversal").apply { deleteRecursively(); mkdirs() }
        val dstDir = File(ctx.filesDir, "fresh_phone_traversal").apply { deleteRecursively(); mkdirs() }
        val payload = solidPngBytes(Color.MAGENTA)
        val sourceFile = File(srcDir, "safe.png").apply { writeBytes(payload) }

        try {
            val repo = VelaRepository(seedSampleData = false)
            val conv = repo.getOrCreateConversation("+14155550400", displayName = "Mallory")
            val msg = repo.onIncomingMms(
                senderAddress = "+14155550400",
                participants = listOf("+14155550400"),
                displayName = "Mallory",
                body = "Traversal attempt",
                attachments = listOf(
                    Attachment(
                        id = "../att/evil:01",
                        messageId = "pending",
                        mimeType = "image/png",
                        fileName = "../../evil/IMG_0001.jpg",
                        byteSize = payload.size.toLong(),
                        localUri = Uri.fromFile(sourceFile).toString()
                    )
                ),
                sentAtMs = 1_000L,
                receivedAtMs = 1_000L,
                simSubscriptionId = 1,
                simSlot = 0
            )

            val (packed, _) = VelaBackupMediaPacker.packAttachmentsForBackup(ctx, repo.exportPersistedSnapshot())
            val (materialized, stats) = VelaBackupMediaPacker.materializeRestoredAttachments(
                ctx,
                packed,
                outputRootDir = dstDir
            )
            assertEquals(1, stats.restoredAttachmentCount)
            val restoredAtt = materialized.messagesByConversation[conv.id]!!.first { it.id == msg.id }.attachments.single()
            val restoredFile = File(Uri.parse(restoredAtt.localUri).path!!).canonicalFile
            assertEquals(dstDir.canonicalFile, restoredFile.parentFile)
            assertTrue(restoredFile.exists())
            assertArrayEquals(payload, restoredFile.readBytes())
        } finally {
            srcDir.deleteRecursively()
            dstDir.deleteRecursively()
        }
    }

    @Test
    fun freshPhoneRestore_staleCloudTargets_markedNeedsReconnectOnNewDevice() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val targets = listOf(
            CloudBackupTarget(
                provider = CloudBackupProvider.GOOGLE_DRIVE,
                treeUri = "content://com.google.android.apps.docs.storage/tree/old-phone-folder",
                folderDisplayName = "VelaBackups"
            )
        )

        val sanitized = CloudBackupManager.sanitizeRestoredCloudTargets(ctx, targets)
        assertEquals(1, sanitized.size)
        assertEquals(
            "Reconnect folder on this device to resume automatic cloud backups",
            sanitized.first().lastError
        )
    }

    @Test
    fun backupScreen_displaysFreshPhoneRestoreChecklistAndMediaCount() {
        val repo = VelaRepository(seedSampleData = false)
        repo.onIncomingMms(
            senderAddress = "+14155550500",
            participants = listOf("+14155550500"),
            displayName = "Media Tester",
            body = "Two pics",
            attachments = listOf(
                Attachment(id = "a1", messageId = "pending", mimeType = "image/jpeg", fileName = "IMG_0001.jpg", localUri = "file:///tmp/a.jpg"),
                Attachment(id = "a2", messageId = "pending", mimeType = "image/jpeg", fileName = "IMG_0001.jpg", localUri = "file:///tmp/b.jpg")
            ),
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )

        composeRule.setContent {
            MaterialTheme {
                BackupScreen(repository = repo, onBack = {})
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("backup_included_summary")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("2 media", substring = true)

        composeRule.onNodeWithTag("fresh_phone_restore_info")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
