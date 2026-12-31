package org.velamessages.app

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.work.Configuration
import androidx.work.WorkManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.CloudBackupSchedule
import org.velamessages.app.data.HistoricalMessageInput
import org.velamessages.app.data.IndexBucket
import org.velamessages.app.data.IndexedEntity
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.SyncProgress
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.ui.components.AudioWaveformBubbleCard
import org.velamessages.app.ui.components.EntityMediaCarouselRow
import org.velamessages.app.ui.components.EntityQuickPreviewModal
import org.velamessages.app.ui.components.MediaCarouselRow
import org.velamessages.app.ui.components.SmallRotaryFab
import org.velamessages.app.ui.screens.BackupScreen
import org.velamessages.app.ui.screens.InboxScreen
import org.velamessages.app.ui.screens.LanSyncScreen
import org.velamessages.app.ui.screens.PassbookScreen
import org.velamessages.app.ui.screens.SettingsScreen
import org.velamessages.app.ui.screens.SpamScreen
import org.velamessages.app.ui.screens.ThreadScreen
import org.velamessages.app.ui.theme.VelaTheme
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class VelaComposeUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testRepo(seed: Boolean = true) = VelaRepository(seedSampleData = seed)

    @Test
    fun mediaCarouselRow_rendersHorizontallyAndSwipesLikeXCom() {
        val repo = testRepo()
        val atts = listOf(
            Attachment(id = "a1", messageId = "m1", mimeType = "application/pdf", fileName = "lease.pdf", localUri = "content://media/vela/lease.pdf", byteSize = 120_000L),
            Attachment(id = "a2", messageId = "m1", mimeType = "image/png", fileName = "pcb.png", localUri = "content://media/vela/pcb.png", byteSize = 240_000L, width = 1080, height = 720),
            Attachment(id = "a3", messageId = "m1", mimeType = "video/mp4", fileName = "demo.mp4", localUri = "content://media/vela/demo.mp4", byteSize = 800_000L, durationMs = 12_000L)
        )

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                MediaCarouselRow(
                    attachments = atts,
                    onAttachmentClick = {},
                    modifier = Modifier.width(320.dp)
                )
            }
        }

        val b0 = composeRule.onNodeWithTag("carousel_item_0").getUnclippedBoundsInRoot()
        val b1 = composeRule.onNodeWithTag("carousel_item_1").getUnclippedBoundsInRoot()
        assertTrue("Expected horizontal layout: b1.left (${b1.left}) >= b0.right (${b0.right})", b1.left >= b0.right)
        assertTrue("Expected same top Y: b0.top=${b0.top}, b1.top=${b1.top}", abs(b0.top.value - b1.top.value) < 4f)
        composeRule.onNodeWithText("1 / 3").assertIsDisplayed()

        composeRule.onNodeWithTag("media_carousel_row").performTouchInput { swipeLeft() }
        composeRule.onNodeWithTag("media_carousel_row").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("3 / 3").assertIsDisplayed()
    }

    @Test
    fun entityMediaCarouselRow_rendersHorizontallyNotVertically() {
        val repo = testRepo()
        val now = System.currentTimeMillis()
        val entities = listOf(
            IndexedEntity("e1", "m1", "c1", "Maya", IndexBucket.IMAGES, "photo_1.jpg", "Photo", "", now, uri = "content://media/vela/photo_1.jpg"),
            IndexedEntity("e2", "m2", "c1", "Maya", IndexBucket.IMAGES, "photo_2.jpg", "Photo", "", now, uri = "content://media/vela/photo_2.jpg"),
            IndexedEntity("e3", "m3", "c1", "Maya", IndexBucket.IMAGES, "photo_3.jpg", "Photo", "", now, uri = "content://media/vela/photo_3.jpg")
        )
        var lastActive = -1

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                EntityMediaCarouselRow(
                    entities = entities,
                    onEntityClick = {},
                    onActiveIndexChanged = { lastActive = it }
                )
            }
        }

        val b0 = composeRule.onNodeWithTag("gallery_item_0").getUnclippedBoundsInRoot()
        val b1 = composeRule.onNodeWithTag("gallery_item_1").getUnclippedBoundsInRoot()
        assertTrue("Gallery must be horizontal: b1.left (${b1.left}) >= b0.right (${b0.right})", b1.left >= b0.right)
        assertTrue("Gallery items must share top Y: b0=${b0.top}, b1=${b1.top}", abs(b0.top.value - b1.top.value) < 4f)
        assertEquals(0, lastActive)

        composeRule.onNodeWithTag("entity_horizontal_gallery").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertTrue("Expected swipe to advance active index, got $lastActive", lastActive >= 1)
    }

    @Test
    fun inboxGalleryBucket_imagesRendersHorizontalCarouselNotVerticalStack() {
        val repo = testRepo(seed = true)

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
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

        composeRule.onNodeWithTag("small_rotary_fab").performClick()
        composeRule.waitForIdle()
        // Advance dial from Chats(0°) -> Folders -> Images so Images enters the visible 108° arc
        composeRule.onNodeWithTag("rotary_orb_folder").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rotary_orb_image").performClick()
        composeRule.waitForIdle()
        // If orb wasn't already focused, tapping it centers it; tap again (or center hub) to open
        if (composeRule.onAllNodesWithText("Indexed Images", substring = true).fetchSemanticsNodes().isEmpty()) {
            composeRule.onNodeWithTag("rotary_center_hub").performClick()
            composeRule.waitForIdle()
        }

        composeRule.onNodeWithTag("inbox_horizontal_gallery").assertIsDisplayed()
        val b0 = composeRule.onNodeWithTag("inbox_gallery_item_0").getUnclippedBoundsInRoot()
        val b1 = composeRule.onNodeWithTag("inbox_gallery_item_1").getUnclippedBoundsInRoot()
        assertTrue("Inbox Images gallery MUST be horizontal: b1.left (${b1.left}) >= b0.right (${b0.right})", b1.left >= b0.right)
        assertTrue("Inbox Images gallery items MUST align horizontally: b0=${b0.top}, b1=${b1.top}", abs(b0.top.value - b1.top.value) < 4f)

        composeRule.onNodeWithTag("inbox_gallery_item_0").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Full Screen Viewer").assertIsDisplayed()
        composeRule.onNodeWithText("Copy File Name").assertIsDisplayed()
    }

    @Test
    fun threadConsecutivePhotoMessages_mergeIntoSingleHorizontalCarousel() {
        val repo = testRepo(seed = false)
        val base = 1_750_000_000_000L
        val batch = (1..3).map { idx ->
            HistoricalMessageInput(
                androidMsgId = 500L + idx,
                androidThreadId = 88L,
                participants = listOf("+14155550111"),
                displayName = "Photo Friend",
                senderAddress = "+14155550111",
                body = "",
                direction = MessageDirection.INCOMING,
                transport = MessageTransport.MMS,
                sentAtMs = base + idx * 10_000L,
                receivedAtMs = base + idx * 10_000L,
                simSubscriptionId = 1,
                simSlot = 0,
                isRead = true,
                attachments = listOf(
                    Attachment(
                        id = "burst_$idx",
                        messageId = "mms_${500 + idx}",
                        mimeType = "image/jpeg",
                        fileName = "burst_$idx.jpg",
                        localUri = "content://media/vela/burst_$idx.jpg",
                        byteSize = 100_000L * idx
                    )
                )
            )
        }
        repo.importHistoricalBatch(batch)
        val convId = repo.conversations.value.first().id
        val undo = UndoSendController(repo)

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = undo,
                    conversationId = convId,
                    onBack = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("media_carousel_row", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("1 / 3", useUnmergedTree = true).assertIsDisplayed()
        val b0 = composeRule.onNodeWithTag("carousel_item_0", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val b1 = composeRule.onNodeWithTag("carousel_item_1", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("Consecutive MMS photos MUST merge horizontally: b1.left (${b1.left}) >= b0.right (${b0.right})", b1.left >= b0.right)
        assertTrue("Merged burst photos MUST share top Y: b0=${b0.top}, b1=${b1.top}", abs(b0.top.value - b1.top.value) < 4f)
    }

    @Test
    fun threadGalleryBucket_filesRendersHorizontalCarouselWithJumpAction() {
        val repo = testRepo(seed = true)
        val undo = UndoSendController(repo)

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = undo,
                    conversationId = "conv_david",
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("small_rotary_fab").performClick()
        composeRule.waitForIdle()
        // Advance dial from All(0°) -> Images -> Videos -> Files so Files enters the visible 108° arc
        composeRule.onNodeWithTag("rotary_orb_image").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rotary_orb_video").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rotary_orb_file").performClick()
        composeRule.waitForIdle()
        if (composeRule.onAllNodesWithText("Files in chat", substring = true).fetchSemanticsNodes().isEmpty()) {
            composeRule.onNodeWithTag("rotary_center_hub").performClick()
            composeRule.waitForIdle()
        }

        composeRule.onNodeWithTag("thread_horizontal_gallery").assertIsDisplayed()
        composeRule.onNodeWithText("Quick Preview").assertIsDisplayed()
        composeRule.onNodeWithText("Jump to Message").assertIsDisplayed()
    }

    @Test
    fun inboxScreen_showsFullNamesNumbersAndLiveSyncProgressBar() {
        val repo = testRepo(seed = true)

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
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

        composeRule.onNodeWithText("Maya Lin").assertIsDisplayed()
        composeRule.onNodeWithText("+14155550142").assertIsDisplayed()
        composeRule.onNodeWithText("David Morales").assertIsDisplayed()
        composeRule.onNodeWithText("+14155550177").assertIsDisplayed()

        repo.updateSyncProgress(
            SyncProgress(
                isRunning = true,
                importedCount = 42,
                scannedCount = 50,
                totalCount = 100,
                statusText = "Importing SMS (50 / 100) · 42 added…"
            )
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Importing Messages").assertIsDisplayed()
        composeRule.onNodeWithText("50%").assertIsDisplayed()
        composeRule.onNodeWithTag("sync_progress_bar").assertIsDisplayed()

        repo.updateSyncProgress(
            SyncProgress(
                isRunning = false,
                importedCount = 95,
                skippedDuplicates = 5,
                scannedCount = 100,
                totalCount = 100,
                statusText = "Done · 95 imported, 5 duplicates skipped",
                completedAtMs = System.currentTimeMillis()
            )
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Import Complete").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Dismiss import status").performClick()
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("Import Complete").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun threadScreen_defaultsChronologicalAndTogglesSortOrder() {
        val repo = testRepo(seed = true)
        val undo = UndoSendController(repo)

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = undo,
                    conversationId = "conv_maya",
                    onBack = {}
                )
            }
        }

        val midBounds = composeRule.onNodeWithTag("message_bubble_m_maya_2", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val newBounds = composeRule.onNodeWithTag("message_bubble_m_maya_3", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("Default chronological should place older above newer", midBounds.top < newBounds.top)

        composeRule.onNodeWithContentDescription("Toggle message sort order").performClick()
        composeRule.waitForIdle()

        val midAfter = composeRule.onNodeWithTag("message_bubble_m_maya_2", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val newAfter = composeRule.onNodeWithTag("message_bubble_m_maya_3", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("Newest-first should place newer above older", newAfter.top < midAfter.top)
    }

    @Test
    fun threadScreen_rendersQuotedReplyAudioWaveformAndSpeedToggle() {
        val repo = testRepo(seed = true)
        val undo = UndoSendController(repo)

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = undo,
                    conversationId = "conv_maya",
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("thread_messages_list", useUnmergedTree = true).performScrollToIndex(0)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Today").assertIsDisplayed()
        composeRule.onNodeWithTag("thread_messages_list", useUnmergedTree = true).performScrollToIndex(2)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("672 Geary St").assertIsDisplayed()
        composeRule.onNodeWithTag("audio_speed_button").assertIsDisplayed()
        composeRule.onNodeWithTag("audio_speed_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1.5×").assertIsDisplayed()
        composeRule.onNodeWithTag("audio_speed_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2×").assertIsDisplayed()
    }

    @Test
    fun audioWaveformBubbleCard_togglesPlaybackSpeedOnTap() {
        val repo = testRepo(seed = false)
        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                AudioWaveformBubbleCard(
                    fileName = "voice_note.m4a",
                    uri = "content://media/vela/voice_note.m4a",
                    durationMs = 18_000L
                )
            }
        }
        composeRule.onNodeWithText("1×").assertIsDisplayed()
        composeRule.onNodeWithTag("audio_speed_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1.5×").assertIsDisplayed()
        composeRule.onNodeWithTag("audio_speed_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2×").assertIsDisplayed()
    }

    @Test
    fun passbookScreen_formatsCommasNoOverlapAndDeduplicatesBills() {
        val repo = testRepo(seed = false)
        val day = 1_750_000_000_000L
        repo.importHistoricalBatch(
            listOf(
                HistoricalMessageInput(1L, 1L, listOf("BANK"), "Bank", "BANK", "USD 40606.47 debited from acct XX1111", MessageDirection.INCOMING, MessageTransport.SMS, day, day, 1, 0, true),
                HistoricalMessageInput(2L, 1L, listOf("BANK"), "Bank", "BANK", "USD 52212.64 credited to acct XX1111", MessageDirection.INCOMING, MessageTransport.SMS, day + 1000, day + 1000, 1, 0, true),
                HistoricalMessageInput(3L, 2L, listOf("WATER"), "Water", "WATER", "Your bill due is \$67.65 for acct 1234", MessageDirection.INCOMING, MessageTransport.SMS, day + 2000, day + 2000, 1, 0, true),
                HistoricalMessageInput(4L, 2L, listOf("WATER"), "Water", "WATER", "Your bill due is \$67.65 for acct 1234", MessageDirection.INCOMING, MessageTransport.SMS, day + 3000, day + 3000, 1, 0, true)
            )
        )

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                PassbookScreen(repository = repo, onOpenThread = {})
            }
        }

        val debits = composeRule.onNodeWithText("USD 40,606.47").getUnclippedBoundsInRoot()
        val credits = composeRule.onNodeWithText("USD 52,212.64").getUnclippedBoundsInRoot()
        assertTrue("Debits (${debits.right}) must not overlap Credits (${credits.left})", debits.right <= credits.left)
        assertEquals(1, composeRule.onAllNodesWithText("Bill Due · WATER").fetchSemanticsNodes().size)
    }

    @Test
    fun settingsScreen_rendersAllFourFontChoicesAndNoSwitchOverlap() {
        val repo = testRepo(seed = true)

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                SettingsScreen(
                    repository = repo,
                    onOpenRcs = {},
                    onOpenBackup = {},
                    onOpenTrash = {}
                )
            }
        }

        listOf("Default", "Serif", "Monospace", "Rounded").forEach { font ->
            composeRule.onNodeWithText(font).assertIsDisplayed()
        }
        composeRule.onNodeWithText("Compact Inbox Density").assertIsDisplayed()
        composeRule.onNodeWithText("Auto-Mark Read on OTP Copy").assertExists()

        val labelBounds = composeRule.onNodeWithText("True AMOLED Pure Black (#000000)").getUnclippedBoundsInRoot()
        val switchBounds = composeRule.onNodeWithContentDescription("True AMOLED Pure Black (#000000)").getUnclippedBoundsInRoot()
        assertTrue("Label (${labelBounds.right}) must not overlap Switch (${switchBounds.left})", labelBounds.right <= switchBounds.left)
    }

    @Test
    fun settingsScreen_stacksAllOptionButtonsVerticallyWithoutWrap() {
        val repo = testRepo(seed = true)

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                SettingsScreen(
                    repository = repo,
                    onOpenRcs = {},
                    onOpenBackup = {},
                    onOpenTrash = {}
                )
            }
        }

        fun assertStackedVertically(tags: List<String>, groupName: String) {
            for (i in 1 until tags.size) {
                val prevTag = tags[i - 1]
                val curTag = tags[i]
                val curNode = composeRule.onNodeWithTag(curTag)
                curNode.performScrollTo()
                curNode.assertIsDisplayed()
                // Read both nodes in the SAME scroll frame after scrolling cur into view
                val prev = composeRule.onNodeWithTag(prevTag).getUnclippedBoundsInRoot()
                val cur = curNode.getUnclippedBoundsInRoot()
                assertTrue(
                    "$groupName: $curTag (top=${cur.top}) must stack below $prevTag (bottom=${prev.bottom})",
                    cur.top >= prev.bottom
                )
                assertTrue(
                    "$groupName: $curTag (left=${cur.left}) must share left edge with $prevTag (left=${prev.left})",
                    abs(cur.left.value - prev.left.value) < 2f
                )
            }
        }

        assertStackedVertically(
            listOf("settings_theme_system", "settings_theme_light", "settings_theme_dark"),
            "Theme Mode"
        )
        assertStackedVertically(
            listOf("settings_font_default", "settings_font_serif", "settings_font_monospace", "settings_font_rounded"),
            "Font Family"
        )
        assertStackedVertically(
            listOf("settings_swipe_left_none", "settings_swipe_left_archive", "settings_swipe_left_delete"),
            "Swipe Left Action"
        )
        assertStackedVertically(
            listOf("settings_swipe_right_none", "settings_swipe_right_archive", "settings_swipe_right_delete"),
            "Swipe Right Action"
        )
        assertStackedVertically(
            listOf("settings_otp_0", "settings_otp_12", "settings_otp_24", "settings_otp_72"),
            "OTP Auto-Delete"
        )
        assertStackedVertically(
            listOf("settings_mms_300", "settings_mms_600", "settings_mms_1024", "settings_mms_2048"),
            "MMS Compression Cap"
        )
        assertStackedVertically(
            listOf("settings_redaction_show_all", "settings_redaction_sender_only", "settings_redaction_hide_all"),
            "Lock-Screen Redaction"
        )

        // Verify tapping stacked buttons updates repository settings cleanly
        composeRule.onNodeWithTag("settings_font_serif").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(org.velamessages.app.data.FontChoice.SERIF, repo.settings.value.fontChoice)

        composeRule.onNodeWithTag("settings_otp_72").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(72, repo.settings.value.otpAutoDeleteHours)

        composeRule.onNodeWithTag("settings_redaction_hide_all").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(org.velamessages.app.data.LockScreenRedaction.HIDE_ALL, repo.settings.value.lockScreenRedaction)
    }

    @Test
    fun spamAndLanSyncScreens_actionsWorkCleanly() {
        val repo = testRepo(seed = true)

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                SpamScreen(repository = repo)
            }
        }

        composeRule.onNodeWithText("Not Spam & Whitelist").assertIsDisplayed()
        composeRule.onNodeWithText("Delete Permanently").assertIsDisplayed()
        composeRule.onNodeWithText("Delete Permanently").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Quarantine is clean", substring = true).assertIsDisplayed()
    }

    @Test
    fun inlineVideoPlayerCard_playsMutesAndOpensFullscreenInHorizontalCarousel() {
        val repo = testRepo(seed = false)
        val now = System.currentTimeMillis()
        val videos = listOf(
            IndexedEntity("v1", "m1", "c1", "David", IndexBucket.VIDEOS, "clip_1.mp4", "Video", "", now, uri = "content://media/vela/clip_1.mp4", mimeType = "video/mp4", byteSize = 1_200_000L),
            IndexedEntity("v2", "m2", "c1", "David", IndexBucket.VIDEOS, "clip_2.mp4", "Video", "", now - 5_000L, uri = "content://media/vela/clip_2.mp4", mimeType = "video/mp4", byteSize = 2_400_000L)
        )
        var openedEntity: IndexedEntity? = null

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                EntityMediaCarouselRow(
                    entities = videos,
                    onEntityClick = { openedEntity = it },
                    carouselTestTag = "video_carousel",
                    itemTagPrefix = "video_item"
                )
            }
        }

        val b0 = composeRule.onNodeWithTag("video_item_0").getUnclippedBoundsInRoot()
        val b1 = composeRule.onNodeWithTag("video_item_1").getUnclippedBoundsInRoot()
        assertTrue("Video carousel must lay out horizontally: b1.left (${b1.left}) >= b0.right (${b0.right})", b1.left >= b0.right)
        assertTrue("Video carousel cards must share top Y", abs(b0.top.value - b1.top.value) < 4f)

        // Focused video card starts auto-playing muted with inline controls
        composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("video_play_pause_button"))[0].assertIsDisplayed()
        composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("video_mute_button"))[0].assertIsDisplayed()
        composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("video_fullscreen_button"))[0].assertIsDisplayed()

        // Verify clicking controls on the first visible card
        val muteBtn = composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("video_mute_button"))[0]
        muteBtn.performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Mute video"))[0].assertIsDisplayed()

        val playPauseBtn = composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("video_play_pause_button"))[0]
        playPauseBtn.performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Play video"))[0].assertIsDisplayed()

        val fsBtn = composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("video_fullscreen_button"))[0]
        fsBtn.performClick()
        composeRule.waitForIdle()
        assertEquals("v1", openedEntity?.id)
    }

    @Test
    fun entityQuickPreviewModal_usesInAppImageAndVideoPlayersWithoutExternalApp() {
        val repo = testRepo(seed = false)
        val now = System.currentTimeMillis()
        var externalCalled = false
        val videoEntity = IndexedEntity("v99", "m99", "c1", "Maya", IndexBucket.VIDEOS, "ramen.mp4", "Video", "Dinner clip", now, uri = "content://mms/part/99", mimeType = "video/mp4")
        val imageEntity = IndexedEntity("i100", "m100", "c1", "Maya", IndexBucket.IMAGES, "ramen.jpg", "Photo", "Table shot", now, uri = "content://mms/part/100", mimeType = "image/jpeg")
        val activeEntity = androidx.compose.runtime.mutableStateOf<IndexedEntity?>(videoEntity)

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                EntityQuickPreviewModal(
                    entity = activeEntity.value,
                    onDismiss = { activeEntity.value = null },
                    onCopy = {},
                    onOpenInChat = {},
                    onExternalAction = { externalCalled = true }
                )
            }
        }

        // Video modal must use in-app player, never "Open External App"
        assertTrue(composeRule.onAllNodesWithText("Open External App").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("Full Screen Player").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("fullscreen_video_player").assertIsDisplayed()
        composeRule.onNodeWithTag("fullscreen_video_speed_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1.5×").assertIsDisplayed()
        composeRule.onNodeWithTag("fullscreen_video_speed_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("2×").assertIsDisplayed()
        assertEquals(false, externalCalled)

        // Switch to image modal — must use in-app zoom & rotate viewer, never "Open External App"
        composeRule.runOnUiThread { activeEntity.value = imageEntity }
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("Open External App").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("Full Screen Viewer").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("fullscreen_image_rotate_button").assertIsDisplayed()
        assertEquals(false, externalCalled)
    }

    @Test
    fun smallRotaryFab_shrinksToSmallerCircleWhileScrolling() {
        val repo = testRepo(seed = true)
        val scrolling = androidx.compose.runtime.mutableStateOf(false)
        var clicked = false

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                SmallRotaryFab(
                    activeBucket = IndexBucket.CHATS,
                    bucketCounts = emptyMap(),
                    onClick = { clicked = true },
                    showActivePill = false,
                    isScrolling = scrolling.value
                )
            }
        }

        val idleBounds = composeRule.onNodeWithTag("small_rotary_fab").getUnclippedBoundsInRoot()
        val idleW = idleBounds.right.value - idleBounds.left.value
        val idleH = idleBounds.bottom.value - idleBounds.top.value
        assertTrue("Idle rotary FAB should be ~54dp, got $idleW", idleW >= 52f)
        assertTrue("Idle rotary FAB should be circular: ${idleW}x$idleH", abs(idleW - idleH) < 1f)

        composeRule.runOnUiThread { scrolling.value = true }
        composeRule.waitForIdle()

        val scrollBounds = composeRule.onNodeWithTag("small_rotary_fab").getUnclippedBoundsInRoot()
        val scrollW = scrollBounds.right.value - scrollBounds.left.value
        val scrollH = scrollBounds.bottom.value - scrollBounds.top.value
        assertTrue("Scrolling rotary FAB should shrink to ~36dp, got $scrollW", scrollW <= 38f)
        assertTrue("Scrolling rotary FAB ($scrollW) must be smaller than idle ($idleW)", scrollW < idleW)
        assertTrue("Scrolling rotary FAB should remain circular: ${scrollW}x$scrollH", abs(scrollW - scrollH) < 1f)

        composeRule.onNodeWithTag("small_rotary_fab").performClick()
        assertTrue("Shrunk rotary FAB must remain tappable", clicked)
    }

    @Test
    fun threadScreen_attachesFallbackReactionsDirectlyToOriginalBubble() {
        val repo = testRepo(seed = false)
        val base = 1_760_000_000_000L
        val origText = "Are we still on for dinner?"
        val (origMsg, _) = repo.onIncomingSms(
            senderAddress = "+14155550123",
            body = origText,
            sentAtMs = base,
            receivedAtMs = base,
            simSubscriptionId = 1,
            simSlot = 0
        )!!
        repo.onIncomingSms(
            senderAddress = "+14155550123",
            body = "Liked \"$origText\"",
            sentAtMs = base + 5_000L,
            receivedAtMs = base + 5_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )
        repo.onIncomingSms(
            senderAddress = "+14155550123",
            body = "🔥 to \"$origText\"",
            sentAtMs = base + 10_000L,
            receivedAtMs = base + 10_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = origMsg.conversationId,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(origText).assertIsDisplayed()
        composeRule.onNodeWithText("Liked \"$origText\"").assertDoesNotExist()
        composeRule.onNodeWithText("🔥 to \"$origText\"").assertDoesNotExist()
        composeRule.onNodeWithTag("bubble_reactions_${origMsg.id}", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("👍", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("🔥", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun lanSyncScreen_showsOnboardingCardWhenOffline() {
        val repo = testRepo(seed = true)
        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                LanSyncScreen(repository = repo)
            }
        }
        composeRule.onNodeWithText("How Local Wi-Fi Sync Works").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Toggle Local Companion Server").assertIsDisplayed()
    }

    @Test
    fun threadScreen_emojiGifPickerInsertsEmojiAndSwitchesToGifTab() {
        val repo = testRepo(seed = true)
        val convId = repo.conversations.value.first().id

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = convId,
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("composer_emoji_gif_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("emoji_gif_picker_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("emoji_grid").assertIsDisplayed()

        composeRule.onNodeWithTag("emoji_search_field").performTextInput("rocket")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("🚀").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("picker_tab_gif").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gif_grid").assertIsDisplayed()

        composeRule.onNodeWithTag("gif_search_field").performTextInput("party")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("create_custom_gif_button").assertIsDisplayed()
        composeRule.onNodeWithTag("gif_preset_party_time").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Close picker").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("composer_text_field").assertTextContains("🚀", substring = true)
        assertTrue(repo.conversations.value.first { it.id == convId }.draftText?.contains("🚀") == true)
    }

    @Test
    fun mediaCarouselRow_displaysGifBadgeForGifAttachments() {
        val repo = testRepo(seed = false)
        val atts = listOf(
            Attachment(
                id = "gif_1",
                messageId = "m1",
                mimeType = "image/gif",
                fileName = "party_time.gif",
                localUri = "content://media/vela/party_time.gif",
                byteSize = 240_000L,
                width = 240,
                height = 160
            ),
            Attachment(
                id = "jpg_1",
                messageId = "m1",
                mimeType = "image/jpeg",
                fileName = "photo.jpg",
                localUri = "content://media/vela/photo.jpg",
                byteSize = 180_000L,
                width = 1080,
                height = 720
            )
        )

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                MediaCarouselRow(
                    attachments = atts,
                    onAttachmentClick = {},
                    modifier = Modifier.width(320.dp)
                )
            }
        }

        composeRule.onNodeWithTag("gif_badge", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun backupScreen_rendersGoogleDriveOneDriveDropboxCloudCardsAndSchedule() {
        val app = RuntimeEnvironment.getApplication()
        if (!WorkManager.isInitialized()) {
            WorkManager.initialize(app, Configuration.Builder().build())
        }
        val repo = testRepo(seed = true)

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                BackupScreen(
                    repository = repo,
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("cloud_provider_card_google_drive").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("cloud_provider_card_onedrive").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("cloud_provider_card_dropbox").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("cloud_schedule_daily").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(CloudBackupSchedule.DAILY, repo.settings.value.cloudBackupSchedule)
    }

    @Test
    fun settingsScreen_v120TogglesPersistToRepository() {
        val repo = testRepo(seed = true)

        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                SettingsScreen(
                    repository = repo,
                    onOpenRcs = {},
                    onOpenBackup = {},
                    onOpenTrash = {}
                )
            }
        }

        composeRule.onNodeWithTag("settings_toggle_fallback_reactions").performScrollTo()
        composeRule.onNodeWithContentDescription("Send Fallback Reactions via SMS").performClick()

        composeRule.onNodeWithTag("settings_toggle_screen_effects").performScrollTo()
        composeRule.onNodeWithContentDescription("Celebration Screen Effects").performClick()

        composeRule.onNodeWithTag("settings_toggle_rich_links").performScrollTo()
        composeRule.onNodeWithContentDescription("Rich Link Previews (Opt-In)").performClick()

        composeRule.waitForIdle()
        assertFalse(repo.settings.value.sendFallbackReactions)
        assertFalse(repo.settings.value.screenEffectsEnabled)
        assertTrue(repo.settings.value.richLinkPreviewsEnabled)
    }

    @Test
    fun helpScreen_explainsSimCodesBadgesAndFiltersBySearch() {
        var backed = false
        composeRule.setContent {
            VelaTheme(settings = org.velamessages.app.data.AppSettings()) {
                org.velamessages.app.ui.screens.HelpScreen(onBack = { backed = true })
            }
        }

        composeRule.onNodeWithTag("help_screen").assertIsDisplayed()
        composeRule.onNodeWithText("Badges & Codes Explained").assertIsDisplayed()
        composeRule.onNodeWithText("S1 / S2").assertIsDisplayed()
        composeRule.onNodeWithText("SIM Card Slot 1 / SIM Card Slot 2").assertIsDisplayed()

        composeRule.onNodeWithTag("help_search_input").performTextInput("Dropbox")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Backups, Cloud Folders & Wi-Fi Sync").assertIsDisplayed()
        composeRule.onNodeWithText("Badges & Codes Explained").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("Back").performClick()
        assertTrue(backed)
    }

    @Test
    fun rotaryMenus_includeStarredAndSettingsInBothInboxAndThread() {
        val repo = testRepo(seed = true)
        val mayaMsgId = repo.messagesByConversation.value["conv_maya"].orEmpty().first().id
        repo.toggleStarMessage("conv_maya", mayaMsgId)

        assertEquals(1, repo.indexBucketCounts()[IndexBucket.STARRED])
        assertEquals(0, repo.indexBucketCounts()[IndexBucket.SETTINGS])
        assertEquals(1, repo.conversationIndexBucketCounts("conv_maya")[IndexBucket.STARRED])
        assertEquals(1, repo.searchConversationIndexedBucket("conv_maya", IndexBucket.STARRED).size)

        val showThread = androidx.compose.runtime.mutableStateOf(false)
        composeRule.setContent {
            VelaTheme(settings = repo.settings.value) {
                if (!showThread.value) {
                    InboxScreen(
                        activity = null,
                        repository = repo,
                        onOpenThread = {},
                        onOpenTrash = {},
                        onOpenBackup = {},
                        onOpenRcs = {}
                    )
                } else {
                    ThreadScreen(
                        activity = null,
                        repository = repo,
                        undoSendController = UndoSendController(repo),
                        conversationId = "conv_maya",
                        onBack = {}
                    )
                }
            }
        }

        // Inbox rotary menu contains both Starred and Settings orbs
        composeRule.onNodeWithTag("small_rotary_fab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rotary_orb_starred", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("rotary_orb_settings", useUnmergedTree = true).assertExists()

        // Switch to ThreadScreen and verify its rotary menu also contains both Starred and Settings orbs
        composeRule.runOnUiThread { showThread.value = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("small_rotary_fab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rotary_orb_starred", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("rotary_orb_settings", useUnmergedTree = true).assertExists()
    }
}
