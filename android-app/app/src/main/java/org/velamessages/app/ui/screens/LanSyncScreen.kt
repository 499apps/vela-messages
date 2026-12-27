package org.velamessages.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.lansync.LanSyncService
import org.velamessages.app.platform.lansync.QrCodeGenerator

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanSyncScreen(repository: VelaRepository) {
    val context = LocalContext.current
    val state by repository.lanSyncState.collectAsState()

    val qrBitmap = remember(state.qrPayload) {
        if (state.isRunning && state.qrPayload.isNotBlank()) {
            QrCodeGenerator.generateBitmap(state.qrPayload, 512)
        } else null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("LAN Wi-Fi Sync", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Zero-cloud local browser pairing",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Local Companion Server", fontWeight = FontWeight.Bold)
                        Text(
                            if (state.isRunning) "Running on ${state.serverUrl}" else "Offline",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.isRunning,
                        onCheckedChange = { enable ->
                            if (enable) LanSyncService.start(context)
                            else LanSyncService.stop(context)
                        },
                        modifier = Modifier.semantics { contentDescription = "Toggle Local Companion Server" }
                    )
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = androidx.compose.material3.CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            ) {
                Text(
                    text = "Security notice: LAN Sync serves over local HTTP on your Wi-Fi network. Use only on trusted private home or office Wi-Fi — avoid public/hotel Wi-Fi.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            }

            if (state.isRunning && qrBitmap != null) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "Pairing QR Code",
                            modifier = Modifier.size(220.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            state.serverUrl,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Open this URL or scan on any computer on the same Wi-Fi network.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Paired Browsers (${state.pairedBrowsers.size})",
                        fontWeight = FontWeight.Bold
                    )
                    if (state.pairedBrowsers.isEmpty()) {
                        Text(
                            "No browsers paired yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        state.pairedBrowsers.forEach { session ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(session.deviceLabel)
                                Text(session.ipAddress, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (state.pairedBrowsers.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        OutlinedButton(
                            onClick = { repository.updateLanSyncState { it.copy(pairedBrowsers = emptyList()) } },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Revoke All Paired Browsers", maxLines = 1, softWrap = false)
                        }
                    }
                    if (state.isRunning && state.pairedBrowsers.isEmpty()) {
                        Button(
                            onClick = {
                                repository.updateLanSyncState {
                                    it.copy(pairedBrowsers = it.pairedBrowsers + LanSyncService.demoPairedSession())
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Simulate Browser Pairing", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            if (!state.isRunning) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("How Local Wi-Fi Sync Works", fontWeight = FontWeight.Bold)
                        Text(
                            "1. Turn on Local Companion Server above (stays 100% on your home Wi-Fi).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "2. Scan the QR code or open the local address in any desktop browser.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "3. Read and reply to SMS/RCS messages with zero cloud relay or account login.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
