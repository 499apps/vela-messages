package org.velamessages.app

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.AppSettings
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.platform.media.VelaVoicePlayerController
import org.velamessages.app.ui.components.AudioWaveformBubbleCard
import org.velamessages.app.ui.components.FloatingVoicePlayerBar
import org.velamessages.app.ui.screens.ThreadScreen
import org.velamessages.app.ui.theme.VelaTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class PersistentVoicePlayerTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        VelaVoicePlayerController.resetForTest()
    }

    @After
    fun tearDown() {
        VelaVoicePlayerController.resetForTest()
    }

    @Test
    fun voicePlayer_continuesPlayingAfterBubbleIsDisposedByKeyboardOrScroll() {
        var showBubble by mutableStateOf(true)

        composeRule.setContent {
            VelaTheme(settings = AppSettings()) {
                if (showBubble) {
                    AudioWaveformBubbleCard(
                        fileName = "memo_1.m4a",
                        uri = "demo://voice/memo_1.m4a",
                        durationMs = 20_000L,
                        senderLabel = "Maya",
                        conversationId = "conv_1"
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("audio_play_pause_button").performClick()
        composeRule.waitForIdle()
        assertTrue(VelaVoicePlayerController.state.value?.isPlaying == true)

        // Simulate message bubble scrolling off-screen / disappearing behind keyboard
        composeRule.runOnUiThread { showBubble = false }
        composeRule.waitForIdle()

        val active = VelaVoicePlayerController.state.value
        assertNotNull("Voice memo should stay active after bubble disposal", active)
        assertTrue("Voice memo should keep playing after bubble disposal", active!!.isPlaying)
        assertEquals("Maya", active.senderLabel)
        assertEquals("conv_1", active.conversationId)
    }

    @Test
    fun threadScreen_playingVoiceMemo_snapsFloatingPlayerAtTop_andSurvivesTyping() {
        val repo = VelaRepository(seedSampleData = false)
        val conv = repo.getOrCreateConversation("+14155550170", displayName = "Elena")
        repo.onIncomingMms(
            senderAddress = "+14155550170",
            participants = listOf("+14155550170"),
            displayName = "Elena",
            body = "",
            attachments = listOf(
                Attachment(
                    id = "att_voice_1",
                    messageId = "pending",
                    mimeType = "audio/mp4",
                    fileName = "elena_note.m4a",
                    localUri = "demo://voice/elena_note.m4a",
                    durationMs = 24_000L
                )
            ),
            sentAtMs = 1_000L,
            receivedAtMs = 1_000L,
            simSubscriptionId = 1,
            simSlot = 0
        )

        composeRule.setContent {
            VelaTheme(settings = AppSettings()) {
                ThreadScreen(
                    activity = null,
                    repository = repo,
                    undoSendController = UndoSendController(repo),
                    conversationId = conv.id,
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("floating_voice_player_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("audio_play_pause_button").performClick()
        composeRule.waitForIdle()

        val playerBounds = composeRule.onNodeWithTag("floating_voice_player_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val composerBounds = composeRule.onNodeWithTag("composer_text_field")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected floating player (bottom=${playerBounds.bottom}) snapped above composer (top=${composerBounds.top})",
            playerBounds.bottom < composerBounds.top
        )
        assertTrue(playerBounds.top >= 0.dp)

        // Typing a reply while voice memo is playing must NOT pause or dismiss it
        composeRule.onNodeWithTag("composer_text_field").performTextInput("Sounds good, on my way!")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("floating_voice_player_bar").assertIsDisplayed()
        assertTrue(VelaVoicePlayerController.state.value?.isPlaying == true)
    }

    @Test
    fun floatingVoicePlayer_supportsPlayPause_speedCycle_seek_andDismiss() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        VelaVoicePlayerController.togglePlayPause(
            context = ctx,
            trackKey = "conv_a|demo://voice/a.m4a|a.m4a",
            fileName = "a.m4a",
            uri = "demo://voice/a.m4a",
            durationMs = 20_000L,
            senderLabel = "Sam",
            conversationId = "conv_a"
        )

        composeRule.setContent {
            val active by VelaVoicePlayerController.state.collectAsState()
            VelaTheme(settings = AppSettings()) {
                active?.let { playback ->
                    FloatingVoicePlayerBar(
                        playback = playback,
                        onTogglePlayPause = { VelaVoicePlayerController.toggleActivePlayPause(ctx) },
                        onSeekFraction = { VelaVoicePlayerController.seekToFraction(it) },
                        onCycleSpeed = { VelaVoicePlayerController.cycleSpeed() },
                        onClose = { VelaVoicePlayerController.stopAndDismiss() }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Pause then resume
        assertTrue(VelaVoicePlayerController.state.value!!.isPlaying)
        composeRule.onNodeWithTag("floating_voice_play_pause_button").performClick()
        composeRule.waitForIdle()
        assertFalse(VelaVoicePlayerController.state.value!!.isPlaying)
        composeRule.onNodeWithTag("floating_voice_play_pause_button").performClick()
        composeRule.waitForIdle()
        assertTrue(VelaVoicePlayerController.state.value!!.isPlaying)

        // Speed cycle 1x -> 1.5x -> 2x -> 1x
        composeRule.onNodeWithTag("floating_voice_speed_button").assertTextEquals("1×").performClick()
        composeRule.waitForIdle()
        assertEquals(1.5f, VelaVoicePlayerController.state.value!!.speed, 0.01f)
        composeRule.onNodeWithTag("floating_voice_speed_button").assertTextEquals("1.5×").performClick()
        composeRule.waitForIdle()
        assertEquals(2f, VelaVoicePlayerController.state.value!!.speed, 0.01f)
        composeRule.onNodeWithTag("floating_voice_speed_button").assertTextEquals("2×").performClick()
        composeRule.waitForIdle()
        assertEquals(1f, VelaVoicePlayerController.state.value!!.speed, 0.01f)

        // Seek to ~50%
        composeRule.onNodeWithTag("floating_voice_seekbar").performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width * 0.5f, height * 0.5f))
        }
        composeRule.waitForIdle()
        val pos = VelaVoicePlayerController.state.value!!.positionMs
        assertTrue("Expected seek near 10_000ms, got $pos", pos in 8_000L..12_000L)

        // Dismiss closes bar and clears state
        composeRule.onNodeWithTag("floating_voice_close_button").performClick()
        composeRule.waitForIdle()
        assertNull(VelaVoicePlayerController.state.value)
        composeRule.onNodeWithTag("floating_voice_player_bar").assertDoesNotExist()
    }

    @Test
    fun voicePlayer_switchingToSecondVoiceNote_stopsFirstAndPlaysSecond() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        VelaVoicePlayerController.togglePlayPause(
            context = ctx,
            trackKey = "track_1",
            fileName = "first.m4a",
            uri = "demo://voice/first.m4a",
            durationMs = 15_000L,
            senderLabel = "Alice",
            conversationId = "conv_1"
        )
        assertEquals("track_1", VelaVoicePlayerController.state.value?.trackKey)

        VelaVoicePlayerController.togglePlayPause(
            context = ctx,
            trackKey = "track_2",
            fileName = "second.m4a",
            uri = "demo://voice/second.m4a",
            durationMs = 30_000L,
            senderLabel = "Bob",
            conversationId = "conv_2"
        )
        val active = VelaVoicePlayerController.state.value
        assertNotNull(active)
        assertEquals("track_2", active!!.trackKey)
        assertEquals("Bob", active.senderLabel)
        assertEquals("conv_2", active.conversationId)
        assertEquals(30_000L, active.durationMs)
        assertTrue(active.isPlaying)
    }

    @Test
    fun floatingVoicePlayer_tappingTitleNavigatesToSourceConversation() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        VelaVoicePlayerController.togglePlayPause(
            context = ctx,
            trackKey = "track_nav",
            fileName = "note.m4a",
            uri = "demo://voice/note.m4a",
            durationMs = 12_000L,
            senderLabel = "Jordan",
            conversationId = "conv_jordan"
        )
        var navigatedConvId: String? = null

        composeRule.setContent {
            val active by VelaVoicePlayerController.state.collectAsState()
            VelaTheme(settings = AppSettings()) {
                active?.let { playback ->
                    FloatingVoicePlayerBar(
                        playback = playback,
                        onTogglePlayPause = {},
                        onSeekFraction = {},
                        onCycleSpeed = {},
                        onClose = {},
                        onOpenConversation = { navigatedConvId = it }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("floating_voice_title_area").performClick()
        assertEquals("conv_jordan", navigatedConvId)
    }
}
