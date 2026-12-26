package org.velamessages.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Telephony
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import org.velamessages.app.ui.components.AttachmentBubblePreview
import org.velamessages.app.ui.components.EntityQuickPreviewModal
import org.velamessages.app.ui.components.icon
import org.velamessages.app.ui.components.isRealLocalUri
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.IndexBucket
import org.velamessages.app.data.IndexedEntity
import org.velamessages.app.data.Message
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageStatus
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.Recurrence
import org.velamessages.app.data.ScheduledMessage
import org.velamessages.app.data.SimInfo
import org.velamessages.app.data.ThreadCustomization
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.data.nextSimToggle
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.platform.telephony.DefaultSmsRoleManager
import org.velamessages.app.platform.telephony.SmsMmsSender
import org.velamessages.app.ui.components.TransportBadge
import org.velamessages.app.ui.components.formatExactDateTime
import org.velamessages.app.ui.components.formatShortTime

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ThreadScreen(
    activity: FragmentActivity,
    repository: VelaRepository,
    undoSendController: UndoSendController,
    conversationId: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val conversations by repository.conversations.collectAsState()
    val messagesMap by repository.messagesByConversation.collectAsState()
    val sims by repository.sims.collectAsState()
    val folders by repository.folders.collectAsState()
    val settings by repository.settings.collectAsState()
    val pendingUndo by undoSendController.pending.collectAsState()
    val customizations by repository.customizations.collectAsState()

    val conversation = conversations.firstOrNull { it.id == conversationId }
    val allMessages = messagesMap[conversationId].orEmpty()
    val customization = customizations[conversationId] ?: ThreadCustomization(conversationId)

    var draft by remember(conversationId) { mutableStateOf(conversation?.draftText.orEmpty()) }
    var selectedSim by remember(sims, customization.defaultSimSubscriptionId) {
        mutableStateOf(
            sims.firstOrNull { it.subscriptionId == customization.defaultSimSubscriptionId }
                ?: sims.firstOrNull()
        )
    }

    var inThreadSearchOpen by remember { mutableStateOf(false) }
    var inThreadQuery by remember { mutableStateOf("") }
    var reactionTargetMessage by remember { mutableStateOf<Message?>(null) }
    var infoTargetMessage by remember { mutableStateOf<Message?>(null) }
    var showScheduleDialog by remember { mutableStateOf(false) }
    var showContactSheet by remember { mutableStateOf(false) }
    var pendingAttachment by remember { mutableStateOf<Attachment?>(null) }
    var previewTargetEntity by remember { mutableStateOf<IndexedEntity?>(null) }

    val attachLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
            var displayName = uri.lastPathSegment ?: "Attachment"
            var byteSize = 0L
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                            displayName = cursor.getString(nameIdx)
                        }
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            byteSize = cursor.getLong(sizeIdx)
                        }
                    }
                }
            }
            pendingAttachment = Attachment(
                messageId = "pending",
                mimeType = mime,
                fileName = displayName,
                localUri = uri.toString(),
                byteSize = byteSize
            )
            Toast.makeText(
                context,
                "Attached $displayName (MMS cap ${settings.mmsCompressionCapKb} KB)",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(conversationId) {
        repository.markConversationRead(conversationId)
        listState.scrollToItem(0)
    }

    // Reverse chronological order: newest messages always on top
    val visibleMessages = remember(allMessages, inThreadQuery) {
        val q = inThreadQuery.trim().lowercase()
        val filtered = if (q.isEmpty()) allMessages else allMessages.filter { it.body.lowercase().contains(q) }
        filtered.sortedByDescending { it.timestamps.receivedAtMs }
    }

    val newestMsgId = visibleMessages.firstOrNull()?.id
    LaunchedEffect(newestMsgId) {
        if (newestMsgId != null && listState.firstVisibleItemIndex <= 2) {
            listState.animateScrollToItem(0)
        }
    }

    val showScrollToTop by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 }
    }

    val activeUndo = pendingUndo.values.firstOrNull { it.conversationId == conversationId }

    BackHandler(enabled = previewTargetEntity != null || infoTargetMessage != null) {
        if (previewTargetEntity != null) {
            previewTargetEntity = null
        } else {
            infoTargetMessage = null
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    if (inThreadSearchOpen) {
                        OutlinedTextField(
                            value = inThreadQuery,
                            onValueChange = { inThreadQuery = it },
                            placeholder = { Text("Search in thread...") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Column {
                            Text(
                                text = conversation?.title ?: "Conversation",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                TransportBadge(
                                    transport = customization.preferredTransport
                                        ?: conversation?.lastTransport
                                        ?: MessageTransport.SMS
                                )
                                conversation?.contactTag?.let { tag ->
                                    Text(
                                        text = tag,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                },
                actions = {
                    IconButton(onClick = {
                        inThreadSearchOpen = !inThreadSearchOpen
                        if (!inThreadSearchOpen) inThreadQuery = ""
                    }) {
                        Icon(
                            if (inThreadSearchOpen) Icons.Default.Close else Icons.Default.Search,
                            contentDescription = "Search in thread"
                        )
                    }
                    IconButton(onClick = { showContactSheet = true }) {
                        Icon(Icons.Default.Tune, contentDescription = "Contact settings")
                    }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Undo-Send countdown chip
                    if (activeUndo != null) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Sending in ${activeUndo.remainingSeconds}s…",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { undoSendController.cancel(activeUndo.messageId) }) {
                                    Text("CANCEL")
                                }
                            }
                        }
                    }

                    pendingAttachment?.let { att ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Attached: ${att.fileName ?: "Attachment"}",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { pendingAttachment = null }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Default.Close, null, modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    // Clean, uncluttered compose bar with 1-tap Dual-SIM toggle beside Send
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        IconButton(onClick = { attachLauncher.launch("*/*") }) {
                            Icon(Icons.Default.AttachFile, contentDescription = "Attach")
                        }
                        IconButton(onClick = { showScheduleDialog = true }) {
                            Icon(Icons.Default.Schedule, contentDescription = "Schedule")
                        }
                        OutlinedTextField(
                            value = draft,
                            onValueChange = {
                                draft = it
                                repository.updateDraft(conversationId, it)
                            },
                            placeholder = { Text("Message") },
                            maxLines = 4,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(6.dp))
                        // 1-tap Dual-SIM toggle pill right beside Send
                        selectedSim?.let { sim ->
                            val simColor = Color(sim.colorArgb)
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        selectedSim = nextSimToggle(sims, selectedSim?.subscriptionId)
                                    },
                                color = simColor.copy(alpha = 0.22f)
                            ) {
                                Text(
                                    text = "S${sim.slotIndex + 1}",
                                    color = simColor,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        IconButton(
                            enabled = draft.isNotBlank() || pendingAttachment != null,
                            onClick = {
                                val text = draft.trim().ifBlank { "[Attachment]" }
                                val attachedList = listOfNotNull(pendingAttachment)
                                val transport = customization.preferredTransport
                                    ?: if (attachedList.isNotEmpty()) MessageTransport.MMS
                                    else conversation?.lastTransport ?: MessageTransport.SMS
                                val delaySecs = settings.undoSendSeconds
                                val msg = repository.queueOutgoingMessage(
                                    conversationId = conversationId,
                                    body = text,
                                    sim = selectedSim,
                                    transport = transport,
                                    pendingUndo = delaySecs > 0,
                                    attachments = attachedList
                                )
                                draft = ""
                                pendingAttachment = null

                                val destination = conversation?.participants?.firstOrNull().orEmpty()
                                undoSendController.schedule(msg.id, conversationId, delaySecs) {
                                    repository.updateMessageStatus(msg.id, MessageStatus.SENDING)
                                    val dispatched = SmsMmsSender.sendSms(
                                        context = context,
                                        messageId = msg.id,
                                        destinationAddress = destination,
                                        body = text,
                                        subscriptionId = selectedSim?.subscriptionId
                                    )
                                    if (dispatched && DefaultSmsRoleManager.isDefaultSmsApp(context)) {
                                        runCatching {
                                            val nowMs = System.currentTimeMillis()
                                            val values = ContentValues().apply {
                                                put(Telephony.Sms.ADDRESS, destination)
                                                put(Telephony.Sms.BODY, text)
                                                put(Telephony.Sms.DATE, nowMs)
                                                put(Telephony.Sms.DATE_SENT, nowMs)
                                                put(Telephony.Sms.READ, 1)
                                                selectedSim?.subscriptionId?.let { put(Telephony.Sms.SUBSCRIPTION_ID, it) }
                                            }
                                            context.contentResolver.insert(Telephony.Sms.Sent.CONTENT_URI, values)
                                        }
                                    }
                                    if (!dispatched) {
                                        // Update optimistically for offline preview/testing when no SIM radio is active
                                        repository.updateMessageStatus(msg.id, MessageStatus.SENT)
                                    }
                                }
                            },
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send",
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(visibleMessages, key = { it.id }) { msg ->
                val isOut = msg.direction == MessageDirection.OUTGOING
                val bubbleColor = when {
                    isOut && customization.bubbleOutgoingArgb != null -> Color(customization.bubbleOutgoingArgb)
                    !isOut && customization.bubbleIncomingArgb != null -> Color(customization.bubbleIncomingArgb)
                    isOut -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.surfaceVariant
                }
                val textColor = if (isOut) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurface

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = if (isOut) Alignment.End else Alignment.Start
                ) {
                    Surface(
                        color = bubbleColor,
                        shape = RoundedCornerShape(
                            topStart = 18.dp,
                            topEnd = 18.dp,
                            bottomStart = if (isOut) 18.dp else 4.dp,
                            bottomEnd = if (isOut) 4.dp else 18.dp
                        ),
                        modifier = Modifier
                            .widthIn(max = 300.dp)
                            .combinedClickable(
                                onClick = { infoTargetMessage = msg },
                                onLongClick = { reactionTargetMessage = msg }
                            )
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
                            if (msg.attachments.isNotEmpty()) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(bottom = 6.dp)
                                ) {
                                    msg.attachments.forEach { att ->
                                        val attName = att.fileName?.takeIf { it.isNotBlank() }
                                            ?: att.localUri.substringAfterLast('/').ifBlank { "attachment" }
                                        val isImg = att.mimeType.lowercase().startsWith("image/") ||
                                            attName.substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "webp", "gif", "heic", "heif")
                                        AttachmentBubblePreview(
                                            attachment = att,
                                            onClick = {
                                                previewTargetEntity = IndexedEntity(
                                                    id = "bubble_${att.id}",
                                                    messageId = msg.id,
                                                    conversationId = conversationId,
                                                    conversationTitle = conversation?.title ?: "Conversation",
                                                    bucket = if (isImg) IndexBucket.IMAGES else IndexBucket.FILES,
                                                    value = attName,
                                                    displayLabel = if (isImg) "Photo · ${att.mimeType}" else "$attName · ${att.mimeType}",
                                                    contextSnippet = msg.body,
                                                    timestampMs = msg.timestamps.sentAtMs,
                                                    uri = att.localUri,
                                                    mimeType = att.mimeType,
                                                    byteSize = att.byteSize,
                                                    width = att.width,
                                                    height = att.height
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                            // Partial text selection inside bubbles
                            SelectionContainer {
                                Text(
                                    text = msg.body,
                                    color = textColor,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = formatShortTime(msg.timestamps.sentAtMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = textColor.copy(alpha = 0.72f)
                                )
                                if (msg.timestamps.wasDelayed()) {
                                    Text(
                                        text = "· delayed",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isOut) textColor.copy(alpha = 0.8f) else Color(0xFFF59E0B)
                                    )
                                }
                                if (isOut) {
                                    val (icon, tint) = when (msg.status) {
                                        MessageStatus.DISPLAYED -> Icons.Default.DoneAll to Color(0xFF34D399)
                                        MessageStatus.DELIVERED -> Icons.Default.DoneAll to textColor.copy(alpha = 0.85f)
                                        MessageStatus.SENT -> Icons.Default.Check to textColor.copy(alpha = 0.85f)
                                        MessageStatus.PENDING_DELAY -> Icons.Default.Schedule to textColor.copy(alpha = 0.85f)
                                        else -> Icons.Default.Check to textColor.copy(alpha = 0.5f)
                                    }
                                    Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }

                    // Inline RCS UP 2.7 / iOS Tapback reaction badges
                    if (msg.reactions.isNotEmpty()) {
                        Row(
                            modifier = Modifier.padding(top = 2.dp, start = 8.dp, end = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            msg.reactions.groupBy { it.emoji }.forEach { (emoji, list) ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    tonalElevation = 2.dp,
                                    modifier = Modifier.clickable {
                                        repository.addReaction(conversationId, msg.id, emoji)
                                    }
                                ) {
                                    Text(
                                        text = if (list.size > 1) "$emoji ${list.size}" else emoji,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showScrollToTop,
            enter = fadeIn() + scaleIn(),
            exit = fadeOut() + scaleOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 16.dp)
        ) {
            SmallFloatingActionButton(
                onClick = { scope.launch { listState.animateScrollToItem(0) } }
            ) {
                Icon(
                    Icons.Default.KeyboardArrowUp,
                    contentDescription = "Scroll to newest message"
                )
            }
        }
        }
    }

    // Long-press Reaction Picker
    reactionTargetMessage?.let { target ->
        val emojis = listOf("❤️", "👍", "👎", "😂", "‼️", "❓")
        AlertDialog(
            onDismissRequest = { reactionTargetMessage = null },
            title = { Text("React (RCS / Tapback)") },
            text = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    emojis.forEach { emoji ->
                        Text(
                            text = emoji,
                            style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier
                                .clickable {
                                    repository.addReaction(conversationId, target.id, emoji)
                                    reactionTargetMessage = null
                                }
                                .padding(6.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    infoTargetMessage = target
                    reactionTargetMessage = null
                }) { Text("Message Info") }
            }
        )
    }

    // Interactive Quick Preview Modal for inline chat attachments
    EntityQuickPreviewModal(
        entity = previewTargetEntity,
        onDismiss = { previewTargetEntity = null },
        onCopy = { text ->
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Vela", text))
            Toast.makeText(context, "Copied: ${text.take(36)}", Toast.LENGTH_SHORT).show()
        },
        onOpenInChat = { previewTargetEntity = null },
        onExternalAction = { entity ->
            if (isRealLocalUri(entity.uri)) {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(entity.uri), entity.mimeType ?: "*/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runCatching { context.startActivity(intent) }
            }
        }
    )

    // Slide-out right-edge modal for Message Details (strictly left-aligned, zero centered pop-up!)
    AnimatedVisibility(
        visible = infoTargetMessage != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.48f))
                .clickable { infoTargetMessage = null }
        )
    }

    AnimatedVisibility(
        visible = infoTargetMessage != null,
        enter = slideInHorizontally(initialOffsetX = { it }),
        exit = slideOutHorizontally(targetOffsetX = { it }),
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .fillMaxWidth(0.84f)
            .widthIn(max = 340.dp)
    ) {
        val target = infoTargetMessage
        if (target != null) {
            val msgEntities = remember(target.id) { repository.indexedEntitiesForMessage(target.id) }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 8.dp,
                shadowElevation = 12.dp,
                shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Message Details",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Start
                        )
                        IconButton(onClick = { infoTargetMessage = null }) {
                            Icon(Icons.Default.Close, contentDescription = "Close details")
                        }
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SelectionContainer {
                            Text(
                                text = target.body,
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Start,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    DetailField("Sender", target.senderAddress)
                    DetailField("Direction & Status", "${target.direction.name.lowercase().replaceFirstChar { it.uppercase() }} · ${target.status.name}")
                    DetailField("Transport", target.transport.label)
                    target.simSlot?.let { DetailField("SIM Slot", "SIM ${it + 1}") }
                    DetailField("Sent (Origin / SMSC)", formatExactDateTime(target.timestamps.sentAtMs))
                    DetailField("Received (Device)", formatExactDateTime(target.timestamps.receivedAtMs))

                    if (target.timestamps.wasDelayed()) {
                        Surface(
                            color = Color(0xFFF59E0B).copy(alpha = 0.16f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Delayed by ${target.timestamps.delaySeconds}s (likely offline or out of coverage)",
                                color = Color(0xFFF59E0B),
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Start,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    if (msgEntities.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            text = "Indexed Entities (${msgEntities.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Start
                        )
                        msgEntities.forEach { ent ->
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("Vela", ent.value))
                                        Toast.makeText(context, "Copied ${ent.bucket.label}: ${ent.value.take(30)}", Toast.LENGTH_SHORT).show()
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = ent.bucket.icon(),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                                        Text(
                                            text = ent.displayLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Start
                                        )
                                        Text(
                                            text = ent.value,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                            textAlign = TextAlign.Start,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "Copy",
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    DetailField("Message ID", target.id)

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Vela", target.body))
                                Toast.makeText(context, "Message text copied", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Copy Message Text", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = {
                                reactionTargetMessage = target
                                infoTargetMessage = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Add Reaction", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = {
                                repository.softDeleteMessage(conversationId, target.id)
                                infoTargetMessage = null
                                Toast.makeText(context, "Moved message to Trash", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, tint = Color(0xFFEF4444), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Delete Message", color = Color(0xFFEF4444), maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
    } // end root Box

    // Schedule Message Dialog
    if (showScheduleDialog) {
        var delayMinutes by remember { mutableStateOf("60") }
        var recurrence by remember { mutableStateOf(Recurrence.ONCE) }
        AlertDialog(
            onDismissRequest = { showScheduleDialog = false },
            title = { Text("Schedule Message") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = delayMinutes,
                        onValueChange = { delayMinutes = it.filter(Char::isDigit) },
                        label = { Text("Send in (minutes)") },
                        singleLine = true
                    )
                    Text("Recurrence", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(Recurrence.ONCE, Recurrence.DAILY, Recurrence.WEEKLY).forEach { rec ->
                            FilterChip(
                                selected = recurrence == rec,
                                onClick = { recurrence = rec },
                                label = { Text(rec.label) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val mins = delayMinutes.toLongOrNull()?.coerceAtLeast(1L) ?: 60L
                    val body = draft.trim().ifBlank { "Scheduled check-in" }
                    repository.scheduleMessage(
                        ScheduledMessage(
                            conversationId = conversationId,
                            recipientAddresses = conversation?.participants.orEmpty(),
                            body = body,
                            simSubscriptionId = selectedSim?.subscriptionId,
                            scheduledForMs = System.currentTimeMillis() + mins * 60_000L,
                            recurrence = recurrence
                        )
                    )
                    draft = ""
                    showScheduleDialog = false
                    Toast.makeText(context, "Scheduled for $mins min (${recurrence.label})", Toast.LENGTH_SHORT).show()
                }) { Text("Schedule") }
            },
            dismissButton = {
                TextButton(onClick = { showScheduleDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Per-Contact Customization Sheet
    if (showContactSheet && conversation != null) {
        var tempTag by remember { mutableStateOf(conversation.contactTag.orEmpty()) }
        var reminderMins by remember { mutableStateOf(customization.repeatReminderMinutes?.toString().orEmpty()) }
        ModalBottomSheet(onDismissRequest = { showContactSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Customize · ${conversation.title}", style = MaterialTheme.typography.titleLarge)

                OutlinedTextField(
                    value = tempTag,
                    onValueChange = { tempTag = it },
                    label = { Text("Temporary contact tag (local only)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = reminderMins,
                    onValueChange = { reminderMins = it.filter(Char::isDigit) },
                    label = { Text("Repeat unread reminder (minutes, 0 = off)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("VIP Priority Contact")
                    Switch(
                        checked = customization.isVip,
                        onCheckedChange = {
                            repository.updateThreadCustomization(customization.copy(isVip = it))
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Lock inside Biometric Vault")
                    Switch(
                        checked = conversation.isVaultLocked,
                        onCheckedChange = {
                            repository.applySwipeAction(conversationId, org.velamessages.app.data.SwipeAction.MOVE_TO_VAULT)
                        }
                    )
                }

                Text("Bubble Color", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(0xFF0284C7L, 0xFF059669L, 0xFF7C3AEDL, 0xFFD97706L, 0xFFBE185DL).forEach { color ->
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color(color))
                                .clickable {
                                    repository.updateThreadCustomization(
                                        customization.copy(bubbleOutgoingArgb = color)
                                    )
                                }
                        )
                    }
                }

                Text("Assign to Folder", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    folders.forEach { folder ->
                        val assigned = folder.id in conversation.folderIds
                        FilterChip(
                            selected = assigned,
                            onClick = { repository.assignFolder(conversationId, folder.id, !assigned) },
                            label = { Text(folder.name) }
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            repository.updateContactTag(conversationId, tempTag)
                            repository.updateThreadCustomization(
                                customization.copy(repeatReminderMinutes = reminderMins.toIntOrNull())
                            )
                            showContactSheet = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Save Changes", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = {
                            repository.markConversationAsSpam(conversationId)
                            showContactSheet = false
                            onBack()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Block & Mark Spam", color = Color(0xFFEF4444), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailField(label: String, value: String) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Start
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Start
        )
    }
}
