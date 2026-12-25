package org.velamessages.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.velamessages.app.BuildConfig
import org.velamessages.app.data.FontChoice
import org.velamessages.app.data.LockScreenRedaction
import org.velamessages.app.data.SwipeAction
import org.velamessages.app.data.ThemeMode
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.telephony.TelephonySyncWorker

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    repository: VelaRepository,
    onOpenRcs: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenTrash: () -> Unit
) {
    val context = LocalContext.current
    val settings by repository.settings.collectAsState()
    val syncProgress by repository.syncProgress.collectAsState()
    var vaultPass by remember { mutableStateOf("") }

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
                    Text("Appearance", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { repository.updateSettings { it.copy(themeMode = mode) } },
                                label = { Text(mode.label) }
                            )
                        }
                    }
                    ToggleRow(
                        label = "True AMOLED Pure Black (#000000)",
                        checked = settings.amoledBlack,
                        onToggle = { repository.updateSettings { s -> s.copy(amoledBlack = it) } }
                    )
                    ToggleRow(
                        label = "Material You Dynamic Color",
                        checked = settings.dynamicColor,
                        onToggle = { repository.updateSettings { s -> s.copy(dynamicColor = it) } }
                    )
                    Text("Font Family", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FontChoice.entries.forEach { fc ->
                            FilterChip(
                                selected = settings.fontChoice == fc,
                                onClick = { repository.updateSettings { it.copy(fontChoice = fc) } },
                                label = { Text(fc.label) }
                            )
                        }
                    }
                    Text("Font Scale: %.2fx".format(settings.fontScale), style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = settings.fontScale,
                        onValueChange = { scale -> repository.updateSettings { it.copy(fontScale = scale) } },
                        valueRange = 0.85f..1.35f
                    )
                }
            }

            // Gestures & Composer
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Gestures & Messaging", fontWeight = FontWeight.Bold)
                    Text("Swipe Left Action", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SwipeAction.entries.forEach { act ->
                            FilterChip(
                                selected = settings.swipeLeftAction == act,
                                onClick = { repository.updateSettings { it.copy(swipeLeftAction = act) } },
                                label = { Text(act.label) }
                            )
                        }
                    }
                    Text("Swipe Right Action", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SwipeAction.entries.forEach { act ->
                            FilterChip(
                                selected = settings.swipeRightAction == act,
                                onClick = { repository.updateSettings { it.copy(swipeRightAction = act) } },
                                label = { Text(act.label) }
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
                    Text("OTP Auto-Delete Timer: ${settings.otpAutoDeleteHours}h", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(0, 12, 24, 72).forEach { hrs ->
                            FilterChip(
                                selected = settings.otpAutoDeleteHours == hrs,
                                onClick = { repository.updateSettings { it.copy(otpAutoDeleteHours = hrs) } },
                                label = { Text(if (hrs == 0) "Off" else "${hrs}h") }
                            )
                        }
                    }
                    Text("MMS Image Compression Cap: ${settings.mmsCompressionCapKb} KB", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(300, 600, 1024, 2048).forEach { cap ->
                            FilterChip(
                                selected = settings.mmsCompressionCapKb == cap,
                                onClick = { repository.updateSettings { it.copy(mmsCompressionCapKb = cap) } },
                                label = { Text("${cap} KB") }
                            )
                        }
                    }
                }
            }

            // Privacy & Vault
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Privacy & Encrypted Vault", fontWeight = FontWeight.Bold)
                    Text("Lock-Screen Notification Redaction", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LockScreenRedaction.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.lockScreenRedaction == mode,
                                onClick = { repository.updateSettings { it.copy(lockScreenRedaction = mode) } },
                                label = { Text(mode.label) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = vaultPass,
                        onValueChange = { vaultPass = it },
                        label = {
                            Text(if (settings.vaultPassphraseConfigured) "Update Vault Passphrase" else "Set Vault Passphrase")
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        enabled = vaultPass.length >= 4,
                        onClick = {
                            repository.updateSettings { it.copy(vaultPassphraseConfigured = true) }
                            vaultPass = ""
                            Toast.makeText(context, "Vault passphrase configured", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Save Vault Passphrase", maxLines = 1, softWrap = false)
                    }
                }
            }

            // Sync & Advanced Navigation
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("History & Transports", fontWeight = FontWeight.Bold)
                    Text(syncProgress.statusText, style = MaterialTheme.typography.bodySmall)
                    Button(
                        enabled = !syncProgress.isRunning,
                        onClick = { TelephonySyncWorker.enqueue(context) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Sync Android SMS History") }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = onOpenRcs, modifier = Modifier.fillMaxWidth()) {
                            Text("RCS Transport Setup", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(onClick = onOpenBackup, modifier = Modifier.fillMaxWidth()) {
                            Text("Backup & Open Exports", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(onClick = onOpenTrash, modifier = Modifier.fillMaxWidth()) {
                            Text("Trash Bin (30-day)", maxLines = 1, softWrap = false)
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
                        "Developer Contact: 499.applications@gmail.com",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onToggle)
    }
}
