package org.velamessages.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.velamessages.app.data.CloudBackupManager
import org.velamessages.app.data.CloudBackupProvider
import org.velamessages.app.data.CloudBackupSchedule
import org.velamessages.app.data.CloudBackupTarget
import org.velamessages.app.data.ExportFormat
import org.velamessages.app.data.ExportResult
import org.velamessages.app.data.PersistedSnapshot
import org.velamessages.app.data.VelaBackupCrypto
import org.velamessages.app.data.VelaBackupMediaPacker
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.CloudBackupWorker
import org.velamessages.app.platform.security.VelaKeystoreHelper
import org.velamessages.app.ui.components.formatByteSize
import org.velamessages.app.ui.components.formatExactDateTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(
    repository: VelaRepository,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by repository.settings.collectAsState()
    val cloudTargets by repository.cloudBackupTargets.collectAsState()
    val conversations by repository.conversations.collectAsState()
    val messagesByConversation by repository.messagesByConversation.collectAsState()
    val folders by repository.folders.collectAsState()
    val spamRules by repository.spamRules.collectAsState()
    val pinnedSnippets by repository.pinnedSnippets.collectAsState()

    val backupSummaryText = remember(conversations, messagesByConversation, folders, spamRules, pinnedSnippets) {
        val activeConvs = conversations.count { it.deletedAtMs == null }
        val totalMsgs = messagesByConversation.values.sumOf { it.size }
        val convNotes = conversations.count { it.deletedAtMs == null && !it.note.isNullOrBlank() }
        val msgNotes = messagesByConversation.values.sumOf { list -> list.count { !it.note.isNullOrBlank() } }
        val notesCount = convNotes + msgNotes
        val starredCount = messagesByConversation.values.sumOf { list -> list.count { it.isStarred } }
        val mediaCount = messagesByConversation.values.sumOf { list -> list.sumOf { it.attachments.size } }
        "Includes $activeConvs chats · $totalMsgs msgs · $mediaCount media · $notesCount notes · $starredCount starred · " +
            "${pinnedSnippets.size} pinned · ${folders.size} folders · ${spamRules.size} spam rules · all settings"
    }

    var passphrase by remember { mutableStateOf("") }
    var webDavUrl by remember { mutableStateOf(settings.webDavUrl) }
    var webDavUser by remember { mutableStateOf(settings.webDavUsername) }
    var lastExport by remember { mutableStateOf<ExportResult?>(null) }
    var pendingTreeProvider by remember { mutableStateOf<CloudBackupProvider?>(null) }
    var isWorking by remember { mutableStateOf(false) }
    var pendingPlaintextCloudTarget by remember { mutableStateOf<CloudBackupTarget?>(null) }
    var pendingEncryptedRestoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    var restorePassphrasePrompt by remember { mutableStateOf("") }
    var restorePassphraseError by remember { mutableStateOf<String?>(null) }

    val buildBackupBytes: (String?) -> Pair<String, ByteArray> = { explicitPass ->
        val rawSnapshot = repository.exportPersistedSnapshot()
        val snapshot = VelaBackupMediaPacker.packAttachmentsForBackup(context, rawSnapshot).first
        val effectivePass = explicitPass?.takeIf { it.length >= 8 }
            ?: passphrase.takeIf { it.length >= 8 }
            ?: VelaKeystoreHelper.loadBackupPassphrase(context)?.takeIf { it.length >= 8 }
        if (effectivePass != null) {
            CloudBackupManager.buildBackupFileName(encrypted = true) to
                VelaBackupCrypto.encryptSnapshot(snapshot, effectivePass)
        } else {
            CloudBackupManager.buildBackupFileName(encrypted = false) to
                VelaBackupCrypto.snapshotToJson(snapshot).toByteArray(Charsets.UTF_8)
        }
    }

    val applyRestoredSnapshot: suspend (PersistedSnapshot) -> Unit = { snap ->
        val (materialized, mediaStats) = withContext(Dispatchers.IO) {
            val (withFiles, stats) = VelaBackupMediaPacker.materializeRestoredAttachments(context, snap)
            val sanitizedTargets = CloudBackupManager.sanitizeRestoredCloudTargets(context, withFiles.cloudTargets)
            withFiles.copy(cloudTargets = sanitizedTargets) to stats
        }
        repository.restorePersistedSnapshot(materialized)
        val restoredNotes = materialized.conversations.count { !it.note.isNullOrBlank() } +
            materialized.messagesByConversation.values.sumOf { list -> list.count { !it.note.isNullOrBlank() } }
        Toast.makeText(
            context,
            "Restored ${materialized.conversations.size} chats, ${mediaStats.restoredAttachmentCount} media files & $restoredNotes notes!",
            Toast.LENGTH_LONG
        ).show()
    }

    val connectTreeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri: Uri? = result.data?.data
        val requested = pendingTreeProvider
        pendingTreeProvider = null
        if (uri != null) {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(uri, flags)
            }
            val detected = CloudBackupManager.detectProviderFromUri(uri)
            val provider = if (detected == CloudBackupProvider.CUSTOM_FOLDER && requested != null) {
                requested
            } else {
                detected
            }
            val folderLabel = uri.lastPathSegment
                ?.substringAfter(':')
                ?.takeIf { it.isNotBlank() }
                ?: "${provider.label} Backup Folder"
            repository.upsertCloudBackupTarget(
                CloudBackupTarget(
                    provider = provider,
                    treeUri = uri.toString(),
                    folderDisplayName = folderLabel
                )
            )
            Toast.makeText(context, "Connected ${provider.label}: $folderLabel", Toast.LENGTH_SHORT).show()
        }
    }

    val createBackupDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val targetUri: Uri = result.data?.data ?: return@rememberLauncherForActivityResult
        scope.launch {
            isWorking = true
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val (fileName, bytes) = buildBackupBytes(passphrase.takeIf { it.length >= 8 })
                    context.contentResolver.openOutputStream(targetUri)?.use { out ->
                        out.write(bytes)
                        out.flush()
                    } ?: error("Unable to open destination file")
                    fileName to bytes.size
                }
            }
            isWorking = false
            outcome.onSuccess { (name, sz) ->
                Toast.makeText(context, "Saved $name (${formatByteSize(sz.toLong())})", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, "Backup failed: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val restoreDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isWorking = true
            val readOutcome = withContext(Dispatchers.IO) {
                CloudBackupManager.readBytesFromDocumentUri(context, uri)
            }
            val bytes = readOutcome.getOrElse { err ->
                isWorking = false
                Toast.makeText(context, "Restore failed: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
                return@launch
            }

            if (VelaBackupCrypto.isEncryptedArchive(bytes)) {
                if (passphrase.length < 8) {
                    isWorking = false
                    pendingEncryptedRestoreBytes = bytes
                    restorePassphrasePrompt = passphrase
                    restorePassphraseError = null
                    return@launch
                }
                val decryptOutcome = withContext(Dispatchers.IO) {
                    runCatching { VelaBackupCrypto.decryptSnapshot(bytes, passphrase) }
                }
                isWorking = false
                decryptOutcome.onSuccess { snap ->
                    pendingEncryptedRestoreBytes = null
                    restorePassphraseError = null
                    applyRestoredSnapshot(snap)
                }.onFailure { err ->
                    pendingEncryptedRestoreBytes = bytes
                    restorePassphrasePrompt = passphrase
                    restorePassphraseError = err.localizedMessage ?: "Wrong passphrase or corrupted archive."
                }
            } else {
                val parseOutcome = withContext(Dispatchers.IO) {
                    runCatching { VelaBackupCrypto.snapshotFromJson(String(bytes, Charsets.UTF_8)) }
                }
                isWorking = false
                parseOutcome.onSuccess { snap ->
                    applyRestoredSnapshot(snap)
                }.onFailure { err ->
                    Toast.makeText(context, "Restore failed: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val runCloudUploadConfirmed: (CloudBackupTarget, Boolean) -> Unit = { target, allowPlaintext ->
        scope.launch {
            isWorking = true
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val savedPass = passphrase.takeIf { it.length >= 8 }?.also {
                        VelaKeystoreHelper.saveBackupPassphrase(context, it)
                    } ?: VelaKeystoreHelper.loadBackupPassphrase(context)?.takeIf { it.length >= 8 }
                    if (savedPass == null && !allowPlaintext) {
                        error("ENCRYPTION_REQUIRED")
                    }
                    val (fileName, bytes) = buildBackupBytes(savedPass)
                    val written = CloudBackupManager.writeBackupToTreeUri(
                        context = context,
                        treeUri = Uri.parse(target.treeUri),
                        fileName = fileName,
                        bytes = bytes,
                        retentionCount = settings.cloudBackupRetentionCount
                    ).getOrThrow()
                    Triple(fileName, written, System.currentTimeMillis())
                }
            }
            isWorking = false
            outcome.onSuccess { (fileName, size, ts) ->
                repository.upsertCloudBackupTarget(
                    target.copy(
                        lastBackupAtMs = ts,
                        lastBackupFileName = fileName,
                        lastBackupByteSize = size,
                        lastError = null
                    )
                )
                Toast.makeText(
                    context,
                    "Backed up to ${target.provider.label} (${formatByteSize(size)})",
                    Toast.LENGTH_SHORT
                ).show()
            }.onFailure { err ->
                if (err.message == "ENCRYPTION_REQUIRED") {
                    pendingPlaintextCloudTarget = target
                } else {
                    repository.upsertCloudBackupTarget(
                        target.copy(lastError = err.localizedMessage ?: "Write failed")
                    )
                    Toast.makeText(context, "Cloud backup failed: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val backUpToTarget: (CloudBackupTarget) -> Unit = { target ->
        runCloudUploadConfirmed(target, false)
    }

    val shareBackupToCloudApp: (CloudBackupProvider) -> Unit = { provider ->
        scope.launch {
            isWorking = true
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val (fileName, bytes) = buildBackupBytes(passphrase.takeIf { it.length >= 8 })
                    val file = CloudBackupManager.writeTempBackupFile(context, fileName, bytes)
                    val targetPkg = if (CloudBackupManager.isCloudAppInstalled(context, provider)) {
                        provider.packageName.takeIf { it.isNotBlank() }
                    } else null
                    CloudBackupManager.buildShareBackupIntent(context, file, targetPkg)
                }
            }
            isWorking = false
            outcome.onSuccess { intent ->
                runCatching { context.startActivity(Intent.createChooser(intent, "Upload backup to ${provider.label}")) }
                    .onFailure { Toast.makeText(context, "No app available to handle upload", Toast.LENGTH_SHORT).show() }
            }.onFailure { err ->
                Toast.makeText(context, "Share failed: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Backup & Cloud Folders", fontWeight = FontWeight.SemiBold) }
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
            // Encrypted .velabak Backup / Restore
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Encrypted Backup (.velabak)", fontWeight = FontWeight.Bold)
                    Text(
                        "Real AES-256-GCM authenticated encryption (PBKDF2-SHA256 600k rounds + GZIP; VELABAK2 backwards compatible). Stored via Android Keystore for scheduled backups.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = backupSummaryText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("backup_included_summary")
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("fresh_phone_restore_info")
                    ) {
                        Text(
                            text = "Fresh-phone restore (old phone gone): all you need is the .velabak file and your backup passphrase (plus your Vault passphrase if you locked any chats). Photos and attachments are embedded inside .velabak (up to 12 MB/file, 80 MB total) with collision-free SHA-256 IDs.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("Backup passphrase (8+ characters)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backup_passphrase_input")
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            enabled = passphrase.length >= 8 && !isWorking,
                            onClick = {
                                val fileName = CloudBackupManager.buildBackupFileName(encrypted = true)
                                createBackupDocLauncher.launch(CloudBackupManager.buildCreateDocumentIntent(fileName))
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("create_encrypted_backup_button")
                        ) {
                            Text(
                                "Create Encrypted Backup",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            enabled = !isWorking,
                            onClick = { restoreDocLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("restore_backup_button")
                        ) {
                            Text(
                                "Restore from .velabak / JSON",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Cloud Folder Backup: Google Drive, OneDrive, Dropbox & Custom Folder
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Cloud Folder Backup (Zero-OAuth SAF)", fontWeight = FontWeight.Bold)
                    Text(
                        "Connect your own Google Drive, OneDrive, Dropbox, or local folder via Android's system folder picker. If a passphrase is entered above, snapshots are encrypted before leaving your phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    CloudBackupProvider.entries.forEach { provider ->
                        val connected = cloudTargets.firstOrNull { it.provider == provider }
                        val appInstalled = remember(provider) {
                            CloudBackupManager.isCloudAppInstalled(context, provider)
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                if (connected != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                                else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cloud_provider_card_${provider.name.lowercase()}")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = if (connected != null) Icons.Default.CloudDone else Icons.Default.CloudUpload,
                                            contentDescription = null,
                                            tint = if (connected != null) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Column {
                                            Text(
                                                text = provider.label,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = when {
                                                    connected != null -> "Connected: ${connected.folderDisplayName}"
                                                    provider == CloudBackupProvider.CUSTOM_FOLDER -> "Device or SD card folder"
                                                    appInstalled -> "App installed · ready to connect"
                                                    else -> "Pick via Android Files or Share"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (connected != null) {
                                        TextButton(onClick = { repository.removeCloudBackupTarget(provider) }) {
                                            Text("Disconnect", maxLines = 1, softWrap = false)
                                        }
                                    }
                                }

                                connected?.lastBackupAtMs?.let { ts ->
                                    Text(
                                        text = "Last backup: ${formatExactDateTime(ts)} · ${formatByteSize(connected.lastBackupByteSize)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                connected?.lastError?.let { err ->
                                    Text(
                                        text = "Last error: $err",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }

                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedButton(
                                        enabled = !isWorking,
                                        onClick = {
                                            pendingTreeProvider = provider
                                            runCatching {
                                                connectTreeLauncher.launch(CloudBackupManager.buildOpenTreeIntent(provider))
                                            }.onFailure {
                                                Toast.makeText(context, "Folder picker unavailable", Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("cloud_connect_${provider.name.lowercase()}")
                                    ) {
                                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = if (connected != null) "Change ${provider.label} Folder"
                                            else "Connect ${provider.label} Folder",
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (connected != null) {
                                        Button(
                                            enabled = !isWorking,
                                            onClick = { backUpToTarget(connected) },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "Back Up to ${provider.label} Now",
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (provider != CloudBackupProvider.CUSTOM_FOLDER) {
                                        OutlinedButton(
                                            enabled = !isWorking,
                                            onClick = { shareBackupToCloudApp(provider) },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = "Save / Share Snapshot to ${provider.label}",
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        "Automatic Backup Schedule (keeps last ${settings.cloudBackupRetentionCount} snapshots)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CloudBackupSchedule.entries.forEach { sched ->
                            val selected = settings.cloudBackupSchedule == sched
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant
                                ),
                                onClick = {
                                    repository.updateSettings { it.copy(cloudBackupSchedule = sched) }
                                    CloudBackupWorker.schedule(context, sched)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("cloud_schedule_${sched.name.lowercase()}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = sched.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    if (selected) {
                                        Icon(
                                            Icons.Default.Check,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Open Exports
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Open Non-Proprietary Exports", fontWeight = FontWeight.Bold)
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ExportFormat.entries.forEach { format ->
                            OutlinedButton(
                                onClick = { lastExport = repository.runExport(format) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Export ${format.label}",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    lastExport?.let { exp ->
                        Text(
                            "Generated ${exp.fileName} (${exp.byteCount} bytes)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            exp.preview,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // WebDAV Sync
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Self-Hosted WebDAV Sync", fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = webDavUrl,
                        onValueChange = { webDavUrl = it },
                        label = { Text("WebDAV Server URL (Nextcloud / OwnCloud)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = webDavUser,
                        onValueChange = { webDavUser = it },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "Auto-upload daily encrypted snapshot",
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp)
                        )
                        Switch(
                            checked = settings.webDavAutoSync,
                            onCheckedChange = { enabled ->
                                repository.updateSettings {
                                    it.copy(
                                        webDavUrl = webDavUrl.trim(),
                                        webDavUsername = webDavUser.trim(),
                                        webDavAutoSync = enabled
                                    )
                                }
                            }
                        )
                    }
                    Button(
                        onClick = {
                            repository.updateSettings {
                                it.copy(webDavUrl = webDavUrl.trim(), webDavUsername = webDavUser.trim())
                            }
                            Toast.makeText(context, "WebDAV configuration saved", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "Save WebDAV Config",
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    pendingEncryptedRestoreBytes?.let { archiveBytes ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {
                pendingEncryptedRestoreBytes = null
                restorePassphraseError = null
            },
            title = { Text("Enter Backup Passphrase") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Enter the 8+ character passphrase used to encrypt this .velabak archive.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = restorePassphrasePrompt,
                        onValueChange = {
                            restorePassphrasePrompt = it
                            restorePassphraseError = null
                        },
                        label = { Text("Backup passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        isError = restorePassphraseError != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("restore_passphrase_input")
                    )
                    restorePassphraseError?.let { errText ->
                        Text(
                            text = errText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = restorePassphrasePrompt.length >= 8 && !isWorking,
                    onClick = {
                        val attempt = restorePassphrasePrompt
                        scope.launch {
                            isWorking = true
                            val outcome = withContext(Dispatchers.IO) {
                                runCatching { VelaBackupCrypto.decryptSnapshot(archiveBytes, attempt) }
                            }
                            isWorking = false
                            outcome.onSuccess { snap ->
                                passphrase = attempt
                                pendingEncryptedRestoreBytes = null
                                restorePassphraseError = null
                                applyRestoredSnapshot(snap)
                            }.onFailure { err ->
                                restorePassphraseError = err.localizedMessage
                                    ?: "Wrong passphrase or corrupted archive."
                            }
                        }
                    },
                    modifier = Modifier.testTag("restore_passphrase_confirm_button")
                ) { Text("Decrypt & Restore") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingEncryptedRestoreBytes = null
                        restorePassphraseError = null
                    }
                ) { Text("Cancel") }
            },
            modifier = Modifier.testTag("restore_passphrase_dialog")
        )
    }

    pendingPlaintextCloudTarget?.let { target ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingPlaintextCloudTarget = null },
            title = { Text("Upload Unencrypted Backup?") },
            text = {
                Text(
                    "No 8+ character passphrase is set. Uploading an unencrypted .json backup exposes all messages inside ${target.provider.label}. Cancel to set a passphrase first, or continue only if you accept plaintext storage."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingPlaintextCloudTarget = null
                        runCloudUploadConfirmed(target, true)
                    }
                ) { Text("Upload Plaintext") }
            },
            dismissButton = {
                TextButton(onClick = { pendingPlaintextCloudTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}
