package org.velamessages.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.ui.components.FEEDBACK_EMAIL_ADDRESS
import org.velamessages.app.ui.components.FeedbackCategory
import org.velamessages.app.ui.components.FeedbackDraft
import org.velamessages.app.ui.components.FeedbackFormDialog
import org.velamessages.app.ui.components.buildFeedbackBody
import org.velamessages.app.ui.components.buildFeedbackMailtoUri
import org.velamessages.app.ui.components.buildGitHubIssueUrl
import org.velamessages.app.ui.screens.SettingsScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class FeedbackFormTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun buildFeedbackBody_respectsIncludeAppInfoToggle() {
        val draftWithInfo = FeedbackDraft(
            category = FeedbackCategory.PERFORMANCE,
            title = "Faster thread scroll",
            details = "Cache local photo thumbnails.",
            includeAppInfo = true
        )
        val bodyWithInfo = buildFeedbackBody(draftWithInfo, "1.2.2", 16, 36)
        assertTrue(bodyWithInfo.contains("### Performance Improvement"))
        assertTrue(bodyWithInfo.contains("Faster thread scroll"))
        assertTrue(bodyWithInfo.contains("Cache local photo thumbnails."))
        assertTrue(bodyWithInfo.contains("Vela Messages v1.2.2 (Build 16)"))
        assertTrue(bodyWithInfo.contains("Android API 36"))

        val draftWithoutInfo = draftWithInfo.copy(includeAppInfo = false)
        val bodyWithoutInfo = buildFeedbackBody(draftWithoutInfo, "1.2.2", 16, 36)
        assertFalse(bodyWithoutInfo.contains("Vela Messages v1.2.2"))
        assertFalse(bodyWithoutInfo.contains("Android API 36"))
    }

    @Test
    fun buildGitHubIssueUrl_usesExpectedRepoLabelAndRfc3986Encoding() {
        val draft = FeedbackDraft(
            category = FeedbackCategory.PERFORMANCE,
            title = "Incremental SQLite writes",
            details = "Avoid full table wipe on reactions.",
            includeAppInfo = true
        )
        val url = buildGitHubIssueUrl(draft, "1.2.2", 16, 36)
        assertTrue(url.startsWith("https://github.com/499apps/vela-messages/issues/new?"))
        assertTrue(url.contains("labels=performance"))
        assertTrue(url.contains("title=%5BPerformance%5D%20Incremental%20SQLite%20writes"))
        assertTrue(url.contains("Avoid%20full%20table%20wipe%20on%20reactions."))
        assertFalse(url.contains("+"))
    }

    @Test
    fun buildFeedbackMailtoUri_targetsDeveloperAddressWithEncodedSubject() {
        val draft = FeedbackDraft(
            category = FeedbackCategory.FEATURE,
            title = "Custom swipe actions",
            details = "Allow mute on swipe right.",
            includeAppInfo = false
        )
        val mailto = buildFeedbackMailtoUri(draft, "1.2.2", 16, 36)
        assertEquals("support@499apps.com", FEEDBACK_EMAIL_ADDRESS)
        assertTrue(mailto.startsWith("mailto:support@499apps.com?subject="))
        assertTrue(mailto.contains("subject=%5BFeature%5D%20Custom%20swipe%20actions"))
        assertTrue(mailto.contains("Allow%20mute%20on%20swipe%20right."))
        assertFalse(mailto.contains("Android%20API"))
    }

    @Test
    fun feedbackDialog_validatesAndSubmitsGitHubAndEmail() {
        var openedUrl: String? = null
        var sentMailto: String? = null

        composeTestRule.setContent {
            MaterialTheme {
                FeedbackFormDialog(
                    onDismiss = {},
                    onOpenUrl = { openedUrl = it },
                    onSendEmail = { sentMailto = it },
                    appVersion = "1.2.2",
                    versionCode = 16,
                    androidApi = 36
                )
            }
        }

        composeTestRule.onNodeWithTag("feedback_submit_github").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("feedback_submit_email").assertIsNotEnabled()

        composeTestRule.onNodeWithTag("feedback_category_performance").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("feedback_title_input").performScrollTo()
            .performTextInput("Speed up cold start")
        composeTestRule.onNodeWithTag("feedback_details_input").performScrollTo()
            .performTextInput("Load DB asynchronously off the main thread.")

        composeTestRule.onNodeWithTag("feedback_submit_github").performScrollTo().assertIsEnabled().performClick()
        assertTrue(openedUrl != null && openedUrl!!.contains("labels=performance"))
        assertTrue(openedUrl!!.contains("Speed%20up%20cold%20start"))

        composeTestRule.onNodeWithTag("feedback_submit_email").performScrollTo().assertIsEnabled().performClick()
        assertTrue(sentMailto != null && sentMailto!!.startsWith("mailto:$FEEDBACK_EMAIL_ADDRESS"))
        assertEquals(true, sentMailto!!.contains("%5BPerformance%5D%20Speed%20up%20cold%20start"))
    }

    @Test
    fun settingsScreen_opensFeedbackDialog() {
        val repo = VelaRepository(seedSampleData = false)
        composeTestRule.setContent {
            MaterialTheme {
                SettingsScreen(
                    repository = repo,
                    onOpenRcs = {},
                    onOpenBackup = {},
                    onOpenTrash = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Developer Contact: support@499apps.com")
            .performScrollTo()
            .assertIsDisplayed()

        composeTestRule.onNodeWithTag("settings_open_feedback_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeTestRule.onNodeWithTag("feedback_dialog").assertIsDisplayed()
    }
}
