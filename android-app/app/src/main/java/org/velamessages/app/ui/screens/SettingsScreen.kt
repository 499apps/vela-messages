package org.velamessages.app.ui.screens

import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.velamessages.app.BuildConfig
import org.velamessages.app.data.FontChoice
import org.velamessages.app.data.LockScreenRedaction
import org.velamessages.app.data.SwipeAction
import org.velamessages.app.data.ThemeMode
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.notifications.VelaNotificationManager
import org.velamessages.app.platform.telephony.TelephonySyncWorker
import org.velamessages.app.ui.components.FEEDBACK_EMAIL_ADDRESS
import org.velamessages.app.ui.components.FeedbackFormDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    repository: VelaRepository,
    onOpenRcs: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenStarred: () -> Unit = {},
    onOpenHelp: () -> Unit = {}
) {
    val context = LocalContext.current
    val settings by repository.settings.collectAsState()
    val syncProgress by repository.syncProgress.collectAsState()
    var vaultPass by remember { mutableStateOf("") }
    var showFeedbackDialog by remember { mutableStateOf(false) }
    var showRescanConfirmDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Settings", fontWeight = FontWeight.SemiBold) })
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Appearance
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column {
                        Text("Appearance", fontWeight = FontWeight.Bold)
                        Text(
                            "${settings.themeMode.label} · ${if (settings.compactInbox) "Compact" else "Comfortable"} · ${settings.fontChoice.label} · ${"%.2fx".format(settings.fontScale)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            StackedOptionButton(
                                label = mode.label,
                                selected = settings.themeMode == mode,
                                onClick = { repository.updateSettings { it.copy(themeMode = mode) } },
                                modifier = Modifier.testTag("settings_theme_${mode.name.lowercase()}")
                            )
                        }
                    }
                    val amoledApplies = settings.themeMode != ThemeMode.LIGHT
                    ToggleRow(
                        label = "True AMOLED Pure Black (#000000)",
                        subtitle = if (amoledApplies) "Pure black background for OLED power savings"
                        else "Applies when Dark or System Dark theme is active",
                        checked = settings.amoledBlack,
                        enabled = amoledApplies,
                        onToggle = { repository.updateSettings { s -> s.copy(amoledBlack = it) } }
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        ToggleRow(
                            label = "Material You Dynamic Color",
                            subtitle = "Matches your Android wallpaper palette",
                            checked = settings.dynamicColor,
                            onToggle = { repository.updateSettings { s -> s.copy(dynamicColor = it) } }
                        )
                    }
                    ToggleRow(
                        label = "Compact Inbox Density",
                        subtitle = "Show more conversations per screen",
                        checked = settings.compactInbox,
                        onToggle = { repository.updateSettings { s -> s.copy(compactInbox = it) } }
                    )
                    Text("Font Family", style = MaterialTheme.typography.labelMedium)
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FontChoice.entries.forEach { fc ->
                            val previewFamily = when (fc) {
                                FontChoice.DEFAULT -> FontFamily.Default
                                FontChoice.SERIF -> FontFamily.Serif
                                FontChoice.MONOSPACE -> FontFamily.Monospace
                                FontChoice.ROUNDED -> FontFamily.SansSerif
                            }
                            StackedOptionButton(
                                label = fc.label,
                                selected = settings.fontChoice == fc,
                                onClick = { repository.updateSettings { it.copy(fontChoice = fc) } },
                                fontFamily = previewFamily,
                                modifier = Modifier.testTag("settings_font_${fc.name.lowercase()}")
                            )
                        }
                    }
                    Text("Font Scale: %.2fx".format(settings.fontScale), style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = settings.fontScale,
                        onValueChange = { scale -> repository.updateSettings { it.copy(fontScale = scale) } },
                        valueRange = 0.85f..1.35f
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0369A1), RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "Preview: Hey! Dinner at 7 PM?",
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White
                        )
                    }
                }
            }

            // Gestures & Composer
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column {
                        Text("Gestures & Messaging", fontWeight = FontWeight.Bold)
                        Text(
                            "Left: ${settings.swipeLeftAction.label} · Right: ${settings.swipeRightAction.label} · Undo: ${settings.undoSendSeconds}s",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text("Swipe Left Action", style = MaterialTheme.typography.labelMedium)
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SwipeAction.entries.forEach { act ->
                            StackedOptionButton(
                                label = act.label,
                                selected = settings.swipeLeftAction == act,
                                onClick = { repository.updateSettings { it.copy(swipeLeftAction = act) } },
                                modifier = Modifier.testTag("settings_swipe_left_${act.name.lowercase()}")
                            )
                        }
                    }
                    Text("Swipe Right Action", style = MaterialTheme.typography.labelMedium)
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SwipeAction.entries.forEach { act ->
                            StackedOptionButton(
                                label = act.label,
                                selected = settings.swipeRightAction == act,
                                onClick = { repository.updateSettings { it.copy(swipeRightAction = act) } },
                                modifier = Modifier.testTag("settings_swipe_right_${act.name.lowercase()}")
                            )
                        }
                    }
                    Text("Undo-Send Delay: ${settings.undoSendSeconds}s", style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = settings.undoSendSeconds.toFloat(),
                        onValueChange = { v -> repository.updateSettings { it.copy(undoSendSeconds = v.toInt()) } },
                        valueRange = 0f..10f,
                        steps = 9
                    )
                    Text("OTP Auto-Delete Timer: ${if (settings.otpAutoDeleteHours == 0) "Off" else "${settings.otpAutoDeleteHours} hours"}", style = MaterialTheme.typography.labelMedium)
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(0, 12, 24, 72).forEach { hrs ->
                            StackedOptionButton(
                                label = if (hrs == 0) "Off" else "$hrs hours",
                                selected = settings.otpAutoDeleteHours == hrs,
                                onClick = { repository.updateSettings { it.copy(otpAutoDeleteHours = hrs) } },
                                modifier = Modifier.testTag("settings_otp_$hrs")
                            )
                        }
                    }
                    ToggleRow(
                        label = "Auto-Mark Read on OTP Copy",
                        subtitle = "Marks OTP thread read when tapping Copy in notifications",
                        checked = settings.otpCopyAutoMarkRead,
                        onToggle = { repository.updateSettings { s -> s.copy(otpCopyAutoMarkRead = it) } }
                    )
                    ToggleRow(
                        label = "Send Fallback Reactions via SMS",
                        subtitle = "Sends SMS reaction text so recipients on older phones see your emoji",
                        checked = settings.sendFallbackReactions,
                        onToggle = { repository.updateSettings { s -> s.copy(sendFallbackReactions = it) } },
                        modifier = Modifier.testTag("settings_toggle_fallback_reactions")
                    )
                    ToggleRow(
                        label = "Celebration Screen Effects",
                        subtitle = "Offline confetti, hearts, and fireworks on birthday/congrats messages",
                        checked = settings.screenEffectsEnabled,
                        onToggle = { repository.updateSettings { s -> s.copy(screenEffectsEnabled = it) } },
                        modifier = Modifier.testTag("settings_toggle_screen_effects")
                    )
                    ToggleRow(
                        label = "Rich Link Previews (Opt-In)",
                        subtitle = "Fetches HTTPS title & summary inside chat bubbles when enabled",
                        checked = settings.richLinkPreviewsEnabled,
                        onToggle = { repository.updateSettings { s -> s.copy(richLinkPreviewsEnabled = it) } },
                        modifier = Modifier.testTag("settings_toggle_rich_links")
                    )
                    Text("MMS Image Compression Cap: ${settings.mmsCompressionCapKb} KB", style = MaterialTheme.typography.labelMedium)
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(300, 600, 1024, 2048).forEach { cap ->
                            StackedOptionButton(
                                label = "$cap KB",
                                selected = settings.mmsCompressionCapKb == cap,
                                onClick = { repository.updateSettings { it.copy(mmsCompressionCapKb = cap) } },
                                modifier = Modifier.testTag("settings_mms_$cap")
                            )
                        }
                    }
                }
            }

            // Notifications & No-Alert Hours (Quiet Hours)
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Notifications & Alert Hours", fontWeight = FontWeight.Bold)
                    val sysNotifsEnabled = remember(context) {
                        runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }
                            .getOrDefault(true)
                    }
                    if (!sysNotifsEnabled) {
                        Text(
                            text = "System notifications are currently blocked for Vela in Android Settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    ToggleRow(
                        label = "No-Alert Hours (Quiet Hours)",
                        subtitle = if (settings.noAlertHoursEnabled) {
                            "Silences message alerts from ${VelaNotificationManager.formatMinuteOfDay(settings.noAlertStartMinute)} to ${VelaNotificationManager.formatMinuteOfDay(settings.noAlertEndMinute)}"
                        } else {
                            "Off — alerts enabled at all hours (24/7)"
                        },
                        checked = settings.noAlertHoursEnabled,
                        onToggle = { enabled ->
                            repository.updateSettings { s -> s.copy(noAlertHoursEnabled = enabled) }
                        },
                        modifier = Modifier.testTag("settings_toggle_no_alert_hours")
                    )
                    if (settings.noAlertHoursEnabled) {
                        OutlinedButton(
                            onClick = {
                                val startH = settings.noAlertStartMinute / 60
                                val startM = settings.noAlertStartMinute % 60
                                TimePickerDialog(
                                    context,
                                    { _, h, m ->
                                        repository.updateSettings { s -> s.copy(noAlertStartMinute = h * 60 + m) }
                                    },
                                    startH,
                                    startM,
                                    false
                                ).show()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_no_alert_start_button")
                        ) {
                            Text(
                                "Start Quiet Time: ${VelaNotificationManager.formatMinuteOfDay(settings.noAlertStartMinute)}",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val endH = settings.noAlertEndMinute / 60
                                val endM = settings.noAlertEndMinute % 60
                                TimePickerDialog(
                                    context,
                                    { _, h, m ->
                                        repository.updateSettings { s -> s.copy(noAlertEndMinute = h * 60 + m) }
                                    },
                                    endH,
                                    endM,
                                    false
                                ).show()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_no_alert_end_button")
                        ) {
                            Text(
                                "End Quiet Time: ${VelaNotificationManager.formatMinuteOfDay(settings.noAlertEndMinute)}",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text("Quick Quiet Presets", style = MaterialTheme.typography.labelMedium)
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                Triple("10:00 PM – 7:00 AM", 22 * 60 to 7 * 60, "settings_no_alert_preset_22_7"),
                                Triple("11:00 PM – 6:00 AM", 23 * 60 to 6 * 60, "settings_no_alert_preset_23_6"),
                                Triple("12:00 AM – 8:00 AM", 0 to 8 * 60, "settings_no_alert_preset_0_8")
                            ).forEach { (label, range, tag) ->
                                StackedOptionButton(
                                    label = label,
                                    selected = settings.noAlertStartMinute == range.first &&
                                        settings.noAlertEndMinute == range.second,
                                    onClick = {
                                        repository.updateSettings { s ->
                                            s.copy(
                                                noAlertStartMinute = range.first,
                                                noAlertEndMinute = range.second
                                            )
                                        }
                                    },
                                    modifier = Modifier.testTag(tag)
                                )
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            }
                            runCatching { context.startActivity(intent) }.onFailure {
                                Toast.makeText(context, "Unable to open system notification settings", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_system_notifications_button")
                    ) {
                        Text(
                            "Android Notification & DND Settings",
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "Tip: Android Bedtime Mode / Do Not Disturb can still silence apps overnight unless Vela Messages is allowed in your phone's DND exceptions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Privacy & Vault
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Privacy & Encrypted Vault", fontWeight = FontWeight.Bold)
                    Text("Lock-Screen Notification Redaction", style = MaterialTheme.typography.labelMedium)
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LockScreenRedaction.entries.forEach { mode ->
                            StackedOptionButton(
                                label = mode.label,
                                selected = settings.lockScreenRedaction == mode,
                                onClick = { repository.updateSettings { it.copy(lockScreenRedaction = mode) } },
                                modifier = Modifier.testTag("settings_redaction_${mode.name.lowercase()}")
                            )
                        }
                    }
                    ToggleRow(
                        label = "Block Screenshots & Screen Recording",
                        subtitle = "Enables Android FLAG_SECURE (also auto-enabled while Vault is unlocked)",
                        checked = settings.blockScreenshots,
                        onToggle = { repository.updateSettings { s -> s.copy(blockScreenshots = it) } },
                        modifier = Modifier.testTag("settings_toggle_block_screenshots")
                    )
                    OutlinedTextField(
                        value = vaultPass,
                        onValueChange = { vaultPass = it },
                        label = {
                            Text(if (settings.vaultPassphraseConfigured) "Update Vault Passphrase (8+ chars)" else "Set Vault Passphrase (8+ chars)")
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        enabled = vaultPass.length >= 8,
                        onClick = {
                            val ok = repository.configureVaultPassphrase(vaultPass)
                            vaultPass = ""
                            Toast.makeText(
                                context,
                                if (ok) "Vault key derived (PBKDF2 600k + AES-256-GCM)" else "Passphrase must be 8+ characters",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "Save Vault Passphrase",
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Sync & Advanced Navigation
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("History & Transports", fontWeight = FontWeight.Bold)
                    Text(
                        when {
                            syncProgress.errorMessage != null -> syncProgress.errorMessage!!
                            syncProgress.isRunning -> syncProgress.statusText
                            settings.initialHistoryImportCompleted ->
                                "One-time history import completed. New SMS/MMS arrive automatically."
                            else -> "One-time import has not run yet. Tap below whenever you're ready."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (syncProgress.errorMessage != null) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (syncProgress.isRunning) {
                        val frac = syncProgress.progressFraction
                        if (frac != null) {
                            LinearProgressIndicator(
                                progress = { frac },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                    if (!settings.initialHistoryImportCompleted) {
                        Button(
                            enabled = !syncProgress.isRunning,
                            onClick = {
                                TelephonySyncWorker.startImmediate(context, userApproved = true, forceResync = false)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_import_history_button")
                        ) {
                            Text(
                                if (syncProgress.isRunning) "Importing Messages…" else "Import Android SMS History (One-Time)",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        OutlinedButton(
                            enabled = !syncProgress.isRunning,
                            onClick = { showRescanConfirmDialog = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_reimport_history_button")
                        ) {
                            Text(
                                if (syncProgress.isRunning) "Re-scanning Messages…" else "Re-scan for Missing Messages",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = onOpenStarred, modifier = Modifier.fillMaxWidth()) {
                            Text("Starred Messages", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = onOpenRcs, modifier = Modifier.fillMaxWidth()) {
                            Text("RCS Transport Setup", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = onOpenBackup, modifier = Modifier.fillMaxWidth()) {
                            Text("Backup & Open Exports", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = onOpenTrash, modifier = Modifier.fillMaxWidth()) {
                            Text("Trash Bin (30-day)", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = onOpenHelp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_open_help_button")
                        ) {
                            Text("Help & Feature Guide", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { showFeedbackDialog = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_open_feedback_button")
                        ) {
                            Text("Request a Feature / Feedback", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            // About & Privacy
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("About & Privacy", fontWeight = FontWeight.Bold)
                    Text(
                        "Vela Messages v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Package: ${BuildConfig.APPLICATION_ID}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "100% free, ad-free, zero telemetry, zero cloud sync. Licensed under the permissive MIT License (free for personal & commercial use).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Developer Contact: $FEEDBACK_EMAIL_ADDRESS",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showRescanConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showRescanConfirmDialog = false },
            title = { Text("Re-scan device SMS & MMS?") },
            text = {
                Text(
                    "Your one-time import already finished and new messages arrive automatically. Re-scanning only adds any missing older messages and skips duplicates."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRescanConfirmDialog = false
                        TelephonySyncWorker.startImmediate(context, userApproved = true, forceResync = true)
                    }
                ) {
                    Text("Confirm Re-scan")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRescanConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showFeedbackDialog) {
        FeedbackFormDialog(
            onDismiss = { showFeedbackDialog = false },
            onOpenUrl = { url ->
                showFeedbackDialog = false
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }.onFailure {
                    Toast.makeText(context, "No browser app found to open GitHub", Toast.LENGTH_SHORT).show()
                }
            },
            onSendEmail = { mailtoUri ->
                showFeedbackDialog = false
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse(mailtoUri)))
                }.onFailure {
                    Toast.makeText(context, "No email app found on this device", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

@Composable
private fun StackedOptionButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fontFamily: FontFamily? = null
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontFamily = fontFamily,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp)
            )
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onToggle,
            modifier = Modifier.semantics { contentDescription = label }
        )
    }
}
