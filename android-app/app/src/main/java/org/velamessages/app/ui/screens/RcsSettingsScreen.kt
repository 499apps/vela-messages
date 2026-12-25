package org.velamessages.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.unit.dp
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.rcs.AndroidSipDelegateBridge

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RcsSettingsScreen(
    repository: VelaRepository,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val rcsState by repository.rcsBridgeState.collectAsState()
    val settings by repository.settings.collectAsState()

    var imsServer by remember { mutableStateOf(settings.rcsDirectImsServer) }
    var imsUser by remember { mutableStateOf(settings.rcsDirectImsUser) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("GSMA RCS Transports", fontWeight = FontWeight.SemiBold) }
            )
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
            // Transport 1: Android SipDelegateManager
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("1. Android SipDelegateManager (API 31+)", fontWeight = FontWeight.Bold)
                    Text(
                        rcsState.statusSummary,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(rcsState.detailReason, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "API ${rcsState.apiLevel} · Permission granted: ${rcsState.isSingleRegistrationPermissionGranted}",
                        style = MaterialTheme.typography.labelSmall
                    )
                    Button(
                        onClick = {
                            val refreshed = AndroidSipDelegateBridge.probe(
                                context,
                                directImsConnected = settings.rcsDirectImsEnabled,
                                mlsEnabled = settings.rcsMlsE2eeEnabled
                            )
                            repository.updateRcsBridgeState(refreshed)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Re-check Device Eligibility", maxLines = 1, softWrap = false)
                    }
                }
            }

            // Transport 2: Direct IMS / ACS
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("2. Direct IMS / ACS Stack (Rust msg-rcs)", fontWeight = FontWeight.Bold)
                    Text(
                        "Connect directly to your carrier or self-hosted GSMA RCS UP 2.7/3.0 IMS server.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = imsServer,
                        onValueChange = { imsServer = it },
                        label = { Text("IMS / ACS Server URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = imsUser,
                        onValueChange = { imsUser = it },
                        label = { Text("IMPI / Phone URI") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            repository.updateSettings {
                                it.copy(
                                    rcsDirectImsServer = imsServer.trim(),
                                    rcsDirectImsUser = imsUser.trim(),
                                    rcsDirectImsEnabled = imsServer.isNotBlank()
                                )
                            }
                            Toast.makeText(context, "Direct IMS settings saved", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Save IMS Credentials", maxLines = 1, softWrap = false)
                    }
                }
            }

            // Transport 3: Open MLS Peer E2EE
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("3. Open MLS Peer E2EE", fontWeight = FontWeight.Bold)
                        Text(
                            "End-to-end encrypted messaging between Vela peers using RFC 9420 MLS.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = settings.rcsMlsE2eeEnabled,
                        onCheckedChange = { enabled ->
                            repository.updateSettings { it.copy(rcsMlsE2eeEnabled = enabled) }
                        }
                    )
                }
            }

            // Fallback Info
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Automatic SMS / MMS Fallback", fontWeight = FontWeight.Bold)
                    Text(
                        "When RCS is unreachable or unsupported by the recipient, Vela cleanly falls back to standard carrier SMS/MMS preserving full Dual-SIM selection and origin timestamps.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}
