package org.velamessages.app

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.velamessages.app.data.AppSettings
import org.velamessages.app.data.LockScreenRedaction
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.notifications.VelaNotificationManager
import org.velamessages.app.ui.screens.SettingsScreen
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
class NoAlertHoursTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun defaultSettings_alertsAtAllHours() {
        val defaults = AppSettings()
        assertFalse(defaults.noAlertHoursEnabled)

        for (minute in listOf(0, 150, 419, 420, 720, 1320, 1439)) {
            assertFalse(
                "Default settings must alert at minute $minute",
                VelaNotificationManager.isWithinNoAlertHours(defaults, minute)
            )
        }
    }

    @Test
    fun noAlertHours_handlesOvernightWrapAndDaytimeRanges() {
        // Overnight: 10:00 PM (1320) -> 7:00 AM (420)
        val overnight = AppSettings(
            noAlertHoursEnabled = true,
            noAlertStartMinute = 22 * 60,
            noAlertEndMinute = 7 * 60
        )
        assertFalse(VelaNotificationManager.isWithinNoAlertHours(overnight, 21 * 60 + 59))
        assertTrue(VelaNotificationManager.isWithinNoAlertHours(overnight, 22 * 60))
        assertTrue(VelaNotificationManager.isWithinNoAlertHours(overnight, 0))
        assertTrue(VelaNotificationManager.isWithinNoAlertHours(overnight, 2 * 60 + 30))
        assertTrue(VelaNotificationManager.isWithinNoAlertHours(overnight, 6 * 60 + 59))
        assertFalse(VelaNotificationManager.isWithinNoAlertHours(overnight, 7 * 60))
        assertFalse(VelaNotificationManager.isWithinNoAlertHours(overnight, 14 * 60))

        // Same-day range: 1:00 PM (780) -> 3:00 PM (900)
        val daytime = AppSettings(
            noAlertHoursEnabled = true,
            noAlertStartMinute = 13 * 60,
            noAlertEndMinute = 15 * 60
        )
        assertFalse(VelaNotificationManager.isWithinNoAlertHours(daytime, 12 * 60 + 59))
        assertTrue(VelaNotificationManager.isWithinNoAlertHours(daytime, 13 * 60))
        assertTrue(VelaNotificationManager.isWithinNoAlertHours(daytime, 14 * 60 + 59))
        assertFalse(VelaNotificationManager.isWithinNoAlertHours(daytime, 15 * 60))

        // Equal start and end -> empty window (never suppresses)
        val empty = AppSettings(
            noAlertHoursEnabled = true,
            noAlertStartMinute = 22 * 60,
            noAlertEndMinute = 22 * 60
        )
        assertFalse(VelaNotificationManager.isWithinNoAlertHours(empty, 22 * 60))

        // Formatting checks
        assertEquals("12:00 AM", VelaNotificationManager.formatMinuteOfDay(0))
        assertEquals("7:30 AM", VelaNotificationManager.formatMinuteOfDay(7 * 60 + 30))
        assertEquals("12:00 PM", VelaNotificationManager.formatMinuteOfDay(12 * 60))
        assertEquals("10:00 PM", VelaNotificationManager.formatMinuteOfDay(22 * 60))
    }

    @Test
    fun notificationManager_postsCategoryMessageOutsideQuietHoursAndSuppressesInside() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = Shadows.shadowOf(nm)

        fun timestampAt(hour: Int, minute: Int): Long =
            Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
            }.timeInMillis

        // 1. Default OFF: 3:00 AM MUST post notification with CATEGORY_MESSAGE
        nm.cancelAll()
        VelaNotificationManager.showIncomingNotification(
            context = app,
            conversationId = "conv_night_default",
            senderTitle = "Mom",
            body = "Are you awake?",
            otpCode = null,
            isVaultLocked = false,
            redaction = LockScreenRedaction.SHOW_ALL,
            settings = AppSettings(noAlertHoursEnabled = false),
            isMuted = false,
            nowMs = timestampAt(3, 0)
        )
        assertEquals(1, shadowNm.allNotifications.size)
        assertEquals(NotificationCompat.CATEGORY_MESSAGE, shadowNm.allNotifications.first().category)

        // 2. Enabled (22:00 -> 07:00): 3:00 AM MUST be suppressed
        nm.cancelAll()
        val quietSettings = AppSettings(
            noAlertHoursEnabled = true,
            noAlertStartMinute = 22 * 60,
            noAlertEndMinute = 7 * 60
        )
        VelaNotificationManager.showIncomingNotification(
            context = app,
            conversationId = "conv_night_quiet",
            senderTitle = "Promo",
            body = "Late night offer",
            otpCode = null,
            isVaultLocked = false,
            redaction = LockScreenRedaction.SHOW_ALL,
            settings = quietSettings,
            isMuted = false,
            nowMs = timestampAt(3, 0)
        )
        assertEquals(0, shadowNm.allNotifications.size)

        // 3. Enabled (22:00 -> 07:00): 10:00 AM MUST post normally
        VelaNotificationManager.showIncomingNotification(
            context = app,
            conversationId = "conv_morning_ok",
            senderTitle = "Alex",
            body = "Good morning!",
            otpCode = null,
            isVaultLocked = false,
            redaction = LockScreenRedaction.SHOW_ALL,
            settings = quietSettings,
            isMuted = false,
            nowMs = timestampAt(10, 0)
        )
        assertEquals(1, shadowNm.allNotifications.size)

        // 4. Muted conversation MUST stay suppressed even at 10:00 AM
        nm.cancelAll()
        VelaNotificationManager.showIncomingNotification(
            context = app,
            conversationId = "conv_muted",
            senderTitle = "Group Chat",
            body = "Muted message",
            otpCode = null,
            isVaultLocked = false,
            redaction = LockScreenRedaction.SHOW_ALL,
            settings = AppSettings(noAlertHoursEnabled = false),
            isMuted = true,
            nowMs = timestampAt(10, 0)
        )
        assertEquals(0, shadowNm.allNotifications.size)
    }

    @Test
    fun settingsRepository_persistsNoAlertHoursAcrossRestart() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val prefs = context.getSharedPreferences("no_alert_hours_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val first = VelaRepository(prefs = prefs, seedSampleData = false)
            assertFalse(first.settings.value.noAlertHoursEnabled)

            first.updateSettings {
                it.copy(
                    noAlertHoursEnabled = true,
                    noAlertStartMinute = 23 * 60 + 15,
                    noAlertEndMinute = 6 * 60 + 30
                )
            }

            val reloaded = VelaRepository(prefs = prefs, seedSampleData = false)
            assertTrue(reloaded.settings.value.noAlertHoursEnabled)
            assertEquals(23 * 60 + 15, reloaded.settings.value.noAlertStartMinute)
            assertEquals(6 * 60 + 30, reloaded.settings.value.noAlertEndMinute)
        } finally {
            prefs.edit().clear().commit()
        }
    }

    @Test
    fun settingsScreen_noAlertHoursToggleAndPresetsWork() {
        val repo = VelaRepository(seedSampleData = false)
        assertFalse(repo.settings.value.noAlertHoursEnabled)

        composeRule.setContent {
            MaterialTheme {
                SettingsScreen(
                    repository = repo,
                    onOpenRcs = {},
                    onOpenBackup = {},
                    onOpenTrash = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Default OFF state shows 24/7 subtitle and hides time pickers
        composeRule.onNodeWithTag("settings_toggle_no_alert_hours")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Off — alerts enabled at all hours (24/7)").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_no_alert_start_button").assertDoesNotExist()

        // Enabling toggle reveals Start/End buttons and quick presets
        composeRule.onNodeWithContentDescription("No-Alert Hours (Quiet Hours)")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(repo.settings.value.noAlertHoursEnabled)
        composeRule.onNodeWithTag("settings_no_alert_start_button")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("settings_no_alert_end_button")
            .performScrollTo()
            .assertIsDisplayed()

        // Selecting 11:00 PM – 6:00 AM preset updates repository settings
        composeRule.onNodeWithTag("settings_no_alert_preset_23_6")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(23 * 60, repo.settings.value.noAlertStartMinute)
        assertEquals(6 * 60, repo.settings.value.noAlertEndMinute)
    }
}
