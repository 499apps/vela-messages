package org.velamessages.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.AppSettings
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.Conversation
import org.velamessages.app.data.DeviceContact
import org.velamessages.app.data.Message
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageStatus
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.TimestampInfo
import org.velamessages.app.ui.components.ForwardOrSharePickerDialog
import org.velamessages.app.ui.components.MediaAttachSheet
import org.velamessages.app.ui.components.NewChatContactDialog
import org.velamessages.app.ui.screens.StarredMessagesScreen
import org.velamessages.app.ui.theme.VelaTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class UxComponentsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val defaultSettings = AppSettings()

    @Test
    fun mediaAttachSheet_displaysActionTilesAndTriggersCallbacks() {
        var cameraClicks = 0
        var galleryClicks = 0
        var gifClicks = 0
        var filesClicks = 0

        composeRule.setContent {
            VelaTheme(settings = defaultSettings) {
                MediaAttachSheet(
                    onDismiss = {},
                    onCameraClick = { cameraClicks++ },
                    onGalleryClick = { galleryClicks++ },
                    onGifClick = { gifClicks++ },
                    onFilesClick = { filesClicks++ },
                    onRecentMediaConfirmed = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("media_attach_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("attach_camera_button").assertIsDisplayed()
        composeRule.onNodeWithTag("attach_gallery_button").assertIsDisplayed()
        composeRule.onNodeWithTag("attach_gif_button").assertIsDisplayed()
        composeRule.onNodeWithTag("attach_files_button").assertIsDisplayed()

        composeRule.onNodeWithText("Camera").assertIsDisplayed()
        composeRule.onNodeWithText("Gallery").assertIsDisplayed()
        composeRule.onNodeWithText("GIFs").assertIsDisplayed()
        composeRule.onNodeWithText("Files").assertIsDisplayed()

        composeRule.onNodeWithTag("attach_selected_media_button").assertDoesNotExist()

        composeRule.onNodeWithTag("attach_camera_button").performClick()
        composeRule.onNodeWithTag("attach_gallery_button").performClick()
        composeRule.onNodeWithTag("attach_gif_button").performClick()
        composeRule.onNodeWithTag("attach_files_button").performClick()

        assertEquals(1, cameraClicks)
        assertEquals(1, galleryClicks)
        assertEquals(1, gifClicks)
        assertEquals(1, filesClicks)
    }

    @Test
    fun newChatContactDialog_filtersAddsMultipleRecipientsShowsGroupNameAndStartsGroupChat() {
        val contacts = listOf(
            DeviceContact("k1", "Alice Rivera", "+14155550101"),
            DeviceContact("k2", "Bob Chen", "+14155550102"),
            DeviceContact("k3", "Charlie Patel", "+14155550103")
        )
        var capturedParticipants: List<String>? = null
        var capturedDisplayName: String? = null

        composeRule.setContent {
            VelaTheme(settings = defaultSettings) {
                NewChatContactDialog(
                    contacts = contacts,
                    onStartChat = { participants, displayName ->
                        capturedParticipants = participants
                        capturedDisplayName = displayName
                    },
                    onDismiss = {}
                )
            }
        }

        // Filter and add Alice
        composeRule.onNodeWithTag("new_chat_recipient_input").performTextInput("Alice")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Charlie Patel").assertDoesNotExist()
        composeRule.onNodeWithText("Alice Rivera").assertIsDisplayed().performClick()

        // Only 1 recipient -> group name input should remain hidden
        composeRule.onNodeWithTag("new_chat_group_name_input").assertDoesNotExist()

        // Filter and add Bob -> 2 recipients -> group name input appears
        composeRule.onNodeWithTag("new_chat_recipient_input").performTextInput("Bob")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Bob Chen").assertIsDisplayed().performClick()

        composeRule.onNodeWithTag("new_chat_group_name_input").assertIsDisplayed()
        composeRule.onNodeWithTag("new_chat_group_name_input").performTextInput("Weekend Crew")

        composeRule.onNodeWithTag("new_chat_start_button").performClick()

        assertEquals(listOf("+14155550101", "+14155550102"), capturedParticipants)
        assertEquals("Weekend Crew", capturedDisplayName)
    }

    @Test
    fun newChatContactDialog_supportsManualPhoneEntryAndChipRemoval() {
        val contacts = listOf(
            DeviceContact("k1", "Alice Rivera", "+14155550101")
        )
        var capturedParticipants: List<String>? = null
        var capturedDisplayName: String? = "placeholder"

        composeRule.setContent {
            VelaTheme(settings = defaultSettings) {
                NewChatContactDialog(
                    contacts = contacts,
                    onStartChat = { participants, displayName ->
                        capturedParticipants = participants
                        capturedDisplayName = displayName
                    },
                    onDismiss = {}
                )
            }
        }

        // Add Alice, then add a manual phone number
        composeRule.onNodeWithText("Alice Rivera").performClick()
        composeRule.onNodeWithTag("new_chat_recipient_input").performTextInput("+14155550199")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("new_chat_add_manual_button").performClick()
        composeRule.onNodeWithTag("new_chat_group_name_input").assertIsDisplayed()

        // Remove Alice chip -> drops to 1 recipient -> group name field hides again
        composeRule.onNodeWithTag("recipient_chip_4155550101").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("new_chat_group_name_input").assertDoesNotExist()

        composeRule.onNodeWithTag("new_chat_start_button").performClick()
        assertEquals(listOf("+14155550199"), capturedParticipants)
        assertNull(capturedDisplayName)
    }

    @Test
    fun forwardOrSharePickerDialog_filtersAndSelectsConversation() {
        val convs = listOf(
            Conversation(
                id = "conv_maya",
                participants = listOf("+14155550142"),
                displayName = "Maya Lin",
                lastMessagePreview = "See you at 7"
            ),
            Conversation(
                id = "conv_david",
                participants = listOf("+14155550177"),
                displayName = "David Morales",
                lastMessagePreview = "Sent the PDF"
            ),
            Conversation(
                id = "conv_group",
                participants = listOf("+14155550111", "+14155550122"),
                displayName = "Road Trip",
                isGroup = true,
                lastMessagePreview = "Packing snacks"
            )
        )
        var selected: Conversation? = null

        composeRule.setContent {
            VelaTheme(settings = defaultSettings) {
                ForwardOrSharePickerDialog(
                    title = "Forward message",
                    conversations = convs,
                    onSelectConversation = { selected = it },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("conversation_picker_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Forward message").assertIsDisplayed()

        composeRule.onNodeWithTag("conversation_picker_search_input").performTextInput("0177")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("David Morales").assertIsDisplayed()
        composeRule.onNodeWithText("Maya Lin").assertDoesNotExist()
        composeRule.onNodeWithText("Road Trip").assertDoesNotExist()

        composeRule.onNodeWithText("David Morales").performClick()
        assertEquals("conv_david", selected?.id)
    }

    @Test
    fun starredMessagesScreen_rendersEmptyStateAndBackCallback() {
        var backClicked = false

        composeRule.setContent {
            VelaTheme(settings = defaultSettings) {
                StarredMessagesScreen(
                    starredItems = emptyList(),
                    onOpenMessage = { _, _ -> },
                    onUnstar = { _, _ -> },
                    onBack = { backClicked = true }
                )
            }
        }

        composeRule.onNodeWithTag("starred_messages_screen").assertIsDisplayed()
        composeRule.onNodeWithText("Starred Messages").assertIsDisplayed()
        composeRule.onNodeWithText("0").assertIsDisplayed()
        composeRule.onNodeWithText("No starred messages yet").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Back").performClick()
        assertTrue(backClicked)
    }

    @Test
    fun starredMessagesScreen_rendersCardsFiltersBySearchAndFiresCallbacks() {
        val now = System.currentTimeMillis()
        val convMaya = Conversation(
            id = "conv_maya",
            participants = listOf("+14155550142"),
            displayName = "Maya Lin",
            lastMessagePreview = "Meet at 672 Geary St",
            lastMessageAtMs = now
        )
        val msgMaya = Message(
            id = "msg_maya_1",
            conversationId = "conv_maya",
            senderAddress = "+14155550142",
            body = "Meet at 672 Geary St at 7pm",
            direction = MessageDirection.INCOMING,
            status = MessageStatus.DELIVERED,
            transport = MessageTransport.RCS_IMS,
            timestamps = TimestampInfo(now - 60_000L, now - 60_000L),
            isStarred = true
        )

        val convDavid = Conversation(
            id = "conv_david",
            participants = listOf("+14155550177"),
            displayName = "David Morales",
            lastMessagePreview = "Lease PDF",
            lastMessageAtMs = now - 120_000L
        )
        val msgDavid = Message(
            id = "msg_david_1",
            conversationId = "conv_david",
            senderAddress = "me",
            body = "Attached the signed lease copy",
            direction = MessageDirection.OUTGOING,
            status = MessageStatus.SENT,
            transport = MessageTransport.MMS,
            timestamps = TimestampInfo(now - 120_000L, now - 120_000L),
            isStarred = true,
            attachments = listOf(
                Attachment(
                    id = "att_1",
                    messageId = "msg_david_1",
                    mimeType = "application/pdf",
                    fileName = "signed_lease.pdf",
                    localUri = "content://media/vela/signed_lease.pdf"
                )
            )
        )

        var openedPair: Pair<String, String>? = null
        var unstarredPair: Pair<String, String>? = null

        composeRule.setContent {
            VelaTheme(settings = defaultSettings) {
                StarredMessagesScreen(
                    starredItems = listOf(convMaya to msgMaya, convDavid to msgDavid),
                    onOpenMessage = { cId, mId -> openedPair = cId to mId },
                    onUnstar = { cId, mId -> unstarredPair = cId to mId },
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithText("2").assertIsDisplayed()
        composeRule.onNodeWithText("Meet at 672 Geary St at 7pm").assertIsDisplayed()
        composeRule.onNodeWithText("Attached the signed lease copy").assertIsDisplayed()
        composeRule.onNodeWithText("signed_lease.pdf").assertIsDisplayed()

        // Search filter narrows to David's message
        composeRule.onNodeWithTag("starred_search_input").performTextInput("lease")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Attached the signed lease copy").assertIsDisplayed()
        composeRule.onNodeWithText("Meet at 672 Geary St at 7pm").assertDoesNotExist()

        // Clicking unstar fires only onUnstar, not onOpenMessage
        composeRule.onNodeWithTag("unstar_msg_david_1").performClick()
        assertEquals("conv_david" to "msg_david_1", unstarredPair)
        assertNull(openedPair)

        // Clicking the card fires onOpenMessage
        composeRule.onNodeWithTag("starred_card_msg_david_1").performClick()
        assertEquals("conv_david" to "msg_david_1", openedPair)

        assertFalse(msgMaya.body.isBlank())
    }
}
