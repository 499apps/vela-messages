package org.velamessages.app

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.CloudBackupProvider
import org.velamessages.app.data.CloudBackupTarget
import org.velamessages.app.data.ExportFormat
import org.velamessages.app.data.InboxCategory
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.ScheduledMessage
import org.velamessages.app.data.SpamRule
import org.velamessages.app.data.SpamRuleKind
import org.velamessages.app.data.SpamTargetField
import org.velamessages.app.data.ThreadCustomization
import org.velamessages.app.data.VelaBackupCrypto
import org.velamessages.app.data.VelaLocalDatabase
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.ui.screens.BackupScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class CompleteBackupTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun encryptedVelabakBackupAndRestore_preservesEverythingIncludingNotesSettingsSnippetsAndPreferences() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val srcDbName = "complete_backup_src.db"
        val dstDbName = "complete_backup_dst.db"
        ctx.deleteDatabase(srcDbName)
        ctx.deleteDatabase(dstDbName)
        val srcPrefs = ctx.getSharedPreferences("complete_backup_src_prefs", Context.MODE_PRIVATE)
        val dstPrefs = ctx.getSharedPreferences("complete_backup_dst_prefs", Context.MODE_PRIVATE)
        srcPrefs.edit().clear().commit()
        dstPrefs.edit().clear().commit()

        val srcDb = VelaLocalDatabase(ctx, databaseName = srcDbName)
        val dstDb = VelaLocalDatabase(ctx, databaseName = dstDbName)
        try {
            val src = VelaRepository(prefs = srcPrefs, seedSampleData = false, localDb = srcDb, asyncInit = false)
            val savedMsg = src.onIncomingSms(
                senderAddress = "+14155550801",
                body = "Contract signed, wire #4491",
                sentAtMs = 10_000L,
                receivedAtMs = 10_500L,
                simSubscriptionId = 2,
                simSlot = 1
            )!!.first
            val convId = savedMsg.conversationId

            val folder = src.createFolder("Legal Docs")
            src.assignFolder(convId, folder.id, true)
            src.setConversationNote(convId, "Attorney office — call mornings")
            src.setMessageNote(convId, savedMsg.id, "Forward copy to CPA")
            src.toggleStarMessage(convId, savedMsg.id)
            src.addReaction(convId, savedMsg.id, "👍")
            src.updateThreadCustomization(
                ThreadCustomization(
                    conversationId = convId,
                    isVip = true,
                    bubbleOutgoingArgb = 0xFF0EA5E9L
                )
            )
            src.addSpamRule(
                SpamRule(
                    name = "Scam Keyword",
                    kind = SpamRuleKind.KEYWORD,
                    target = SpamTargetField.BODY,
                    pattern = "crypto_double"
                )
            )
            src.addWhitelistEntry("BANKALERT")
            src.scheduleMessage(
                ScheduledMessage(
                    conversationId = convId,
                    recipientAddresses = listOf("+14155550801"),
                    body = "Follow-up Monday",
                    transport = MessageTransport.SMS,
                    scheduledForMs = 9_999_999_000L
                )
            )
            src.upsertCloudBackupTarget(
                CloudBackupTarget(
                    provider = CloudBackupProvider.GOOGLE_DRIVE,
                    treeUri = "content://com.google.android.apps.docs.storage/tree/test",
                    folderDisplayName = "VelaBackups"
                )
            )
            src.savePinnedSnippet("Wire Info", "Routing 021000021")
            src.updateSettings {
                it.copy(
                    noAlertHoursEnabled = true,
                    noAlertStartMinute = 23 * 60 + 15,
                    noAlertEndMinute = 6 * 60 + 30,
                    translateReceiveLang = "hi",
                    translateSourceLang = "en",
                    translateTargetLang = "te",
                    customLibreTranslateUrl = "https://translate.example.org",
                    compactInbox = true,
                    blockScreenshots = true,
                    vaultUnlocked = true // Must NEVER restore as unlocked!
                )
            }
            src.recordRecentEmoji("🎉")
            src.recordRecentEmoji("🚀")
            src.updateInboxFilter {
                it.copy(category = InboxCategory.PERSONAL, folderId = folder.id, unreadOnly = true)
            }

            // Export -> AES-256-GCM .velabak encrypt -> decrypt
            val snapshot = src.exportPersistedSnapshot()
            assertFalse(snapshot.settings!!.vaultUnlocked)
            val archiveBytes = VelaBackupCrypto.encryptSnapshot(snapshot, "StrongPass#2026")
            val decrypted = VelaBackupCrypto.decryptSnapshot(archiveBytes, "StrongPass#2026")

            // Restore onto a brand-new repository (separate DB + SharedPreferences)
            val dst = VelaRepository(prefs = dstPrefs, seedSampleData = false, localDb = dstDb, asyncInit = false)
            dst.restorePersistedSnapshot(decrypted)

            val rConv = dst.conversations.value.first { it.id == convId }
            val rMsg = dst.messagesByConversation.value[convId]!!.first { it.id == savedMsg.id }
            assertEquals("Attorney office — call mornings", rConv.note)
            assertTrue(folder.id in rConv.folderIds)
            assertEquals("Forward copy to CPA", rMsg.note)
            assertTrue(rMsg.isStarred)
            assertTrue(rMsg.reactions.any { it.emoji == "👍" })
            assertTrue(dst.customizations.value[convId]?.isVip == true)
            assertTrue(dst.spamRules.value.any { it.pattern == "crypto_double" })
            assertTrue("BANKALERT" in dst.whitelist.value)
            assertEquals(1, dst.scheduledMessages.value.size)
            assertEquals(1, dst.cloudBackupTargets.value.size)
            assertTrue(dst.pinnedSnippets.value.any { it.title == "Wire Info" && it.body == "Routing 021000021" })
            assertTrue(dst.settings.value.noAlertHoursEnabled)
            assertEquals(23 * 60 + 15, dst.settings.value.noAlertStartMinute)
            assertEquals(6 * 60 + 30, dst.settings.value.noAlertEndMinute)
            assertEquals("hi", dst.settings.value.translateReceiveLang)
            assertEquals("te", dst.settings.value.translateTargetLang)
            assertEquals("https://translate.example.org", dst.settings.value.customLibreTranslateUrl)
            assertTrue(dst.settings.value.compactInbox)
            assertTrue(dst.settings.value.blockScreenshots)
            assertFalse("Vault MUST always stay locked after restore", dst.settings.value.vaultUnlocked)
            assertEquals("🚀", dst.recentEmojis.value.first())
            assertEquals(InboxCategory.PERSONAL, dst.inboxFilter.value.category)
            assertEquals(folder.id, dst.inboxFilter.value.folderId)
            assertTrue(dst.inboxFilter.value.unreadOnly)

            // Wait briefly for async DB write and reload a third repo simulating app restart
            val deadline = System.currentTimeMillis() + 2_500L
            while (System.currentTimeMillis() < deadline) {
                if (dstDb.loadSnapshot().conversations.firstOrNull()?.note == "Attorney office — call mornings") break
                Thread.sleep(25L)
            }
            val restarted = VelaRepository(prefs = dstPrefs, seedSampleData = false, localDb = dstDb, asyncInit = false)
            assertEquals("Attorney office — call mornings", restarted.conversations.value.first { it.id == convId }.note)
            assertEquals("Forward copy to CPA", restarted.messagesByConversation.value[convId]!!.first { it.id == savedMsg.id }.note)
            assertEquals("hi", restarted.settings.value.translateReceiveLang)
            assertTrue(restarted.inboxFilter.value.unreadOnly)
            assertEquals("🚀", restarted.recentEmojis.value.first())
        } finally {
            srcDb.close()
            dstDb.close()
            ctx.deleteDatabase(srcDbName)
            ctx.deleteDatabase(dstDbName)
            srcPrefs.edit().clear().commit()
            dstPrefs.edit().clear().commit()
        }
    }

    @Test
    fun legacyBackupJsonWithoutNewFields_restoresCleanlyWithBackwardCompatibility() {
        val legacyJson = """
            {
              "format": "VELA_SNAPSHOT",
              "version": 3,
              "conversations": [
                {
                  "id": "c_old",
                  "participants": ["+14155550900"],
                  "category": "PERSONAL",
                  "folderIds": [],
                  "lastMessagePreview": "Old msg",
                  "lastMessageAtMs": 5000,
                  "lastTransport": "SMS"
                }
              ],
              "messagesByConversation": {
                "c_old": [
                  {
                    "id": "m_old",
                    "senderAddress": "+14155550900",
                    "body": "Old msg",
                    "direction": "INCOMING",
                    "status": "DELIVERED",
                    "transport": "SMS",
                    "sentAtMs": 5000,
                    "receivedAtMs": 5000
                  }
                ]
              }
            }
        """.trimIndent()

        val snap = VelaBackupCrypto.snapshotFromJson(legacyJson)
        assertNull(snap.settings)
        assertTrue(snap.recentEmojis.isEmpty())
        assertNull(snap.inboxFilter)
        assertNull(snap.conversations.first().note)
        assertNull(snap.messagesByConversation["c_old"]!!.first().note)

        val repo = VelaRepository(seedSampleData = false)
        repo.restorePersistedSnapshot(snap)
        assertEquals(1, repo.conversations.value.size)
        assertEquals("Old msg", repo.messagesByConversation.value["c_old"]!!.first().body)
    }

    @Test
    fun openFormatExports_jsonXmlCsvHtml_allIncludeContactNotesMessageNotesAndStars() {
        val repo = VelaRepository(seedSampleData = false)
        val msg = repo.onIncomingSms(
            senderAddress = "+14155550888",
            body = "Invoice ready for review",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first
        repo.setConversationNote(msg.conversationId, "VIP client & partner")
        repo.setMessageNote(msg.conversationId, msg.id, "Quote <$500>, \"urgent\"")
        repo.toggleStarMessage(msg.conversationId, msg.id)

        // JSON
        val jsonExp = repo.runExport(ExportFormat.JSON)
        val jsonRoot = JSONObject(jsonExp.fullPayload)
        assertEquals("VIP client & partner", jsonRoot.getJSONArray("conversations").getJSONObject(0).getString("note"))
        val jsonMsg = jsonRoot.getJSONArray("messages").getJSONObject(0)
        assertEquals("Quote <$500>, \"urgent\"", jsonMsg.getString("note"))
        assertEquals("VIP client & partner", jsonMsg.getString("contactNote"))
        assertTrue(jsonMsg.getBoolean("isStarred"))

        // XML (properly escaped)
        val xmlExp = repo.runExport(ExportFormat.XML)
        assertTrue(xmlExp.fullPayload.contains("starred=\"1\""))
        assertTrue(xmlExp.fullPayload.contains("note=\"Quote &lt;$500&gt;, &quot;urgent&quot;\""))
        assertTrue(xmlExp.fullPayload.contains("contact_note=\"VIP client &amp; partner\""))

        // CSV
        val csvExp = repo.runExport(ExportFormat.CSV)
        assertTrue(csvExp.fullPayload.contains("message_note,contact_note"))
        assertTrue(csvExp.fullPayload.contains("VIP client & partner"))
        assertTrue(csvExp.fullPayload.contains("Quote <$500>, \"\"urgent\"\""))
        assertTrue(csvExp.fullPayload.contains(",true,"))

        // HTML
        val htmlExp = repo.runExport(ExportFormat.HTML)
        assertTrue(htmlExp.fullPayload.contains("Contact Notes"))
        assertTrue(htmlExp.fullPayload.contains("VIP client &amp; partner"))
        assertTrue(htmlExp.fullPayload.contains("Quote &lt;$500&gt;, &quot;urgent&quot;"))
        assertTrue(htmlExp.fullPayload.contains("&#9733;"))
    }

    @Test
    fun backupScreen_displaysLiveIncludedSummaryWithNotesCount() {
        val repo = VelaRepository(seedSampleData = false)
        val msg = repo.onIncomingSms(
            senderAddress = "+14155550899",
            body = "Important receipt",
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )!!.first
        repo.setConversationNote(msg.conversationId, "Tax advisor")
        repo.setMessageNote(msg.conversationId, msg.id, "2026 deduction")
        repo.toggleStarMessage(msg.conversationId, msg.id)
        repo.savePinnedSnippet("Address", "123 Main St")

        composeRule.setContent {
            MaterialTheme {
                BackupScreen(repository = repo, onBack = {})
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("backup_included_summary")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("2 notes", substring = true)
            .assertTextContains("1 starred", substring = true)
            .assertTextContains("1 pinned", substring = true)
            .assertTextContains("all settings", substring = true)
    }
}
