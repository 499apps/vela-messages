package org.velamessages.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.Conversation
import org.velamessages.app.data.Message
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.ui.components.AvatarBadge
import org.velamessages.app.ui.components.NoteChipBadge
import org.velamessages.app.ui.components.NoteEditorDialog
import org.velamessages.app.ui.components.TransportBadge
import org.velamessages.app.ui.components.formatExactDateTime
import org.velamessages.app.ui.components.formatShortTime

private val StarAmber = Color(0xFFF59E0B)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun StarredMessagesScreen(
    starredItems: List<Pair<Conversation, Message>>,
    onOpenMessage: (conversationId: String, messageId: String) -> Unit,
    onUnstar: (conversationId: String, messageId: String) -> Unit,
    onBack: () -> Unit,
    onUpdateMessageNote: ((conversationId: String, messageId: String, note: String?) -> Unit)? = null
) {
    var searchQuery by remember { mutableStateOf("") }
    var submenuTarget by remember { mutableStateOf<Pair<Conversation, Message>?>(null) }
    var noteEditorTarget by remember { mutableStateOf<Pair<Conversation, Message>?>(null) }
    val trimmedQuery = searchQuery.trim()

    val sortedAndFiltered = remember(starredItems, trimmedQuery) {
        val qLower = trimmedQuery.lowercase()
        starredItems
            .filter { (conv, msg) ->
                if (qLower.isEmpty()) return@filter true
                conv.title.lowercase().contains(qLower) ||
                    msg.senderAddress.lowercase().contains(qLower) ||
                    msg.body.lowercase().contains(qLower) ||
                    (msg.note?.lowercase()?.contains(qLower) == true) ||
                    (conv.note?.lowercase()?.contains(qLower) == true) ||
                    (msg.direction == MessageDirection.OUTGOING && "you".contains(qLower)) ||
                    msg.attachments.any { att ->
                        att.fileName?.lowercase()?.contains(qLower) == true
                    }
            }
            .sortedByDescending { (_, msg) ->
                msg.timestamps.receivedAtMs.takeIf { it > 0L } ?: msg.timestamps.sentAtMs
            }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("starred_messages_screen"),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Starred Messages",
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            color = StarAmber.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = starredItems.size.toString(),
                                color = StarAmber,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (starredItems.isNotEmpty()) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .testTag("starred_search_input"),
                    placeholder = {
                        Text(
                            text = "Search starred messages",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(Icons.Filled.Search, contentDescription = null)
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp)
                )
            }

            if (starredItems.isEmpty()) {
                StarredEmptyStateCard(
                    title = "No starred messages yet",
                    subtitle = "Long-press any message in a conversation and tap Star to keep important details, codes, or notes easy to find here.",
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp)
                )
            } else if (sortedAndFiltered.isEmpty()) {
                StarredEmptyStateCard(
                    title = "No matching starred messages",
                    subtitle = "Try searching by a different keyword, sender name, or phone number.",
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("starred_messages_list"),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(
                        items = sortedAndFiltered,
                        key = { (conv, msg) -> "${conv.id}_${msg.id}" }
                    ) { (conv, msg) ->
                        StarredMessageCard(
                            conversation = conv,
                            message = msg,
                            onClick = { onOpenMessage(conv.id, msg.id) },
                            onLongClick = {
                                if (onUpdateMessageNote != null) submenuTarget = conv to msg
                            },
                            onEditNote = if (onUpdateMessageNote != null) {
                                { noteEditorTarget = conv to msg }
                            } else null,
                            onUnstar = { onUnstar(conv.id, msg.id) }
                        )
                    }
                }
            }
        }
    }

    submenuTarget?.let { (conv, msg) ->
        Dialog(
            onDismissRequest = { submenuTarget = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp)
                        .testTag("starred_message_submenu")
                ) {
                    Text(
                        text = conv.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp)
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                    StarredSubmenuRow(
                        icon = Icons.Default.EditNote,
                        label = if (msg.note.isNullOrBlank()) "Add Note" else "Edit Note",
                        testTag = "starred_submenu_note",
                        onClick = {
                            noteEditorTarget = conv to msg
                            submenuTarget = null
                        }
                    )
                    StarredSubmenuRow(
                        icon = Icons.AutoMirrored.Filled.ArrowForward,
                        label = "Open in Chat",
                        testTag = "starred_submenu_open",
                        onClick = {
                            submenuTarget = null
                            onOpenMessage(conv.id, msg.id)
                        }
                    )
                    StarredSubmenuRow(
                        icon = Icons.Filled.Star,
                        label = "Remove Star",
                        testTag = "starred_submenu_unstar",
                        tint = StarAmber,
                        onClick = {
                            submenuTarget = null
                            onUnstar(conv.id, msg.id)
                        }
                    )
                }
            }
        }
    }

    noteEditorTarget?.let { (conv, msg) ->
        NoteEditorDialog(
            title = if (msg.note.isNullOrBlank()) "Add Message Note" else "Edit Message Note",
            subtitle = msg.body.ifBlank { conv.title },
            initialNote = msg.note,
            onSave = { newNote ->
                onUpdateMessageNote?.invoke(conv.id, msg.id, newNote)
                noteEditorTarget = null
            },
            onDismiss = { noteEditorTarget = null }
        )
    }
}

@Composable
private fun StarredSubmenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    testTag: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StarredMessageCard(
    conversation: Conversation,
    message: Message,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onEditNote: (() -> Unit)? = null,
    onUnstar: () -> Unit
) {
    val eventTimeMs = message.timestamps.receivedAtMs.takeIf { it > 0L }
        ?: message.timestamps.sentAtMs
    val senderLabel = if (message.direction == MessageDirection.OUTGOING) {
        "You"
    } else {
        message.senderAddress.ifBlank { conversation.title }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("starred_card_${message.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AvatarBadge(
                    title = conversation.title,
                    seed = conversation.id.hashCode(),
                    size = 36.dp
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = conversation.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = senderLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Text(
                            text = "·",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = formatShortTime(eventTimeMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                TransportBadge(transport = message.transport)
                if (onEditNote != null) {
                    IconButton(
                        onClick = onEditNote,
                        modifier = Modifier.testTag("starred_note_btn_${message.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.EditNote,
                            contentDescription = if (message.note.isNullOrBlank()) "Add note" else "Edit note",
                            tint = if (!message.note.isNullOrBlank()) Color(0xFFD97706)
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = onUnstar,
                    modifier = Modifier.testTag("unstar_${message.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = "Unstar message",
                        tint = StarAmber
                    )
                }
            }

            if (!conversation.note.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .testTag("starred_contact_note_${message.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.EditNote,
                        contentDescription = "Contact note",
                        tint = Color(0xFFD97706),
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Contact note: ${conversation.note}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFD97706),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            val previewText = when {
                message.body.isNotBlank() -> message.body
                message.attachments.isNotEmpty() -> attachmentSummaryText(message.attachments)
                else -> "(Empty message)"
            }
            Text(
                text = previewText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )

            if (!message.note.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                NoteChipBadge(
                    note = message.note,
                    testTag = "starred_msg_note_${message.id}",
                    onClick = onEditNote
                )
            }

            if (message.attachments.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AttachFile,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = attachmentSummaryText(message.attachments),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (eventTimeMs > 0L) formatExactDateTime(eventTimeMs) else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "Open in chat",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StarredEmptyStateCard(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(StarAmber.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.StarBorder,
                    contentDescription = null,
                    tint = StarAmber,
                    modifier = Modifier.size(30.dp)
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

private fun attachmentSummaryText(attachments: List<Attachment>): String {
    if (attachments.size == 1) {
        val att = attachments.first()
        val mime = att.mimeType.lowercase()
        return when {
            !att.fileName.isNullOrBlank() -> att.fileName
            mime.startsWith("image/") -> "1 photo"
            mime.startsWith("video/") -> "1 video"
            mime.startsWith("audio/") -> "1 audio clip"
            else -> "1 attachment"
        }
    }
    return "${attachments.size} attachments"
}
