package org.velamessages.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import org.velamessages.app.platform.contacts.buildSaveToPhoneContactsIntent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.velamessages.app.data.Conversation
import org.velamessages.app.data.DeviceContact
import org.velamessages.app.data.canonicalPhoneMatchKey
import org.velamessages.app.data.normalizeAddress

private data class SelectedRecipient(
    val address: String,
    val matchKey: String,
    val displayName: String?
) {
    val chipLabel: String
        get() = displayName?.takeIf { it.isNotBlank() } ?: address
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewChatContactDialog(
    contacts: List<DeviceContact>,
    onStartChat: (participants: List<String>, displayName: String?) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var groupName by remember { mutableStateOf("") }
    var singleContactName by remember { mutableStateOf("") }
    val selectedRecipients = remember { mutableStateListOf<SelectedRecipient>() }

    val selectedKeys = selectedRecipients.map { it.matchKey }.toSet()
    val trimmedQuery = query.trim()
    val normalizedManual = remember(trimmedQuery) {
        if (isValidManualRecipient(trimmedQuery)) normalizeAddress(trimmedQuery) else null
    }
    val manualKey = remember(normalizedManual) {
        normalizedManual?.let { canonicalPhoneMatchKey(it) }
    }

    val filteredContacts = remember(contacts, trimmedQuery, selectedKeys) {
        val qLower = trimmedQuery.lowercase()
        val qDigits = trimmedQuery.filter { it.isDigit() }
        contacts.filter { contact ->
            val key = canonicalPhoneMatchKey(contact.phoneNumber)
            if (key in selectedKeys) return@filter false
            if (qLower.isEmpty()) return@filter true
            contact.displayName.lowercase().contains(qLower) ||
                contact.phoneNumber.lowercase().contains(qLower) ||
                (qDigits.length >= 2 && contact.phoneNumber.filter { it.isDigit() }.contains(qDigits))
        }
    }

    val showManualAddRow = normalizedManual != null &&
        manualKey != null &&
        manualKey !in selectedKeys &&
        filteredContacts.none { canonicalPhoneMatchKey(it.phoneNumber) == manualKey }

    fun addRecipient(address: String, displayName: String?) {
        val normalized = normalizeAddress(address)
        if (normalized.isEmpty()) return
        val key = canonicalPhoneMatchKey(normalized)
        if (selectedRecipients.any { it.matchKey == key }) return
        selectedRecipients.add(SelectedRecipient(normalized, key, displayName))
        query = ""
    }

    fun addManualIfValid() {
        if (normalizedManual != null && manualKey != null && manualKey !in selectedKeys) {
            addRecipient(normalizedManual, null)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = 600.dp)
                .testTag("new_chat_contact_dialog"),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (selectedRecipients.size >= 2) "New Group Chat" else "New Chat",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Close")
                    }
                }

                if (selectedRecipients.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_chat_recipient_chips"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        selectedRecipients.forEach { recipient ->
                            InputChip(
                                selected = true,
                                onClick = {
                                    selectedRecipients.remove(recipient)
                                    if (selectedRecipients.size != 1) singleContactName = ""
                                },
                                label = {
                                    Text(
                                        text = recipient.chipLabel,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                trailingIcon = {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Remove ${recipient.chipLabel}",
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.testTag("recipient_chip_${recipient.matchKey}")
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_chat_recipient_input"),
                    placeholder = {
                        Text(
                            text = "Search contact or phone number",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(Icons.Filled.Search, contentDescription = null)
                    },
                    trailingIcon = {
                        if (normalizedManual != null && manualKey != null && manualKey !in selectedKeys) {
                            IconButton(
                                onClick = { addManualIfValid() },
                                modifier = Modifier.testTag("new_chat_add_manual_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AddCircle,
                                    contentDescription = "Add recipient",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        } else if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addManualIfValid() })
                )

                if (selectedRecipients.size == 1 && selectedRecipients.first().displayName.isNullOrBlank()) {
                    val manualRecipient = selectedRecipients.first()
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = singleContactName,
                        onValueChange = { singleContactName = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_chat_contact_name_input"),
                        label = {
                            Text(
                                text = "Contact name (optional)",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Filled.PersonAdd, contentDescription = null)
                        },
                        singleLine = true,
                        keyboardOptions = EnglishTextFormatting.wordsKeyboardOptions,
                        shape = RoundedCornerShape(14.dp)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                val intent = buildSaveToPhoneContactsIntent(
                                    phoneNumber = manualRecipient.address,
                                    displayName = singleContactName
                                )
                                val launched = runCatching { context.startActivity(intent) }.isSuccess
                                if (!launched) {
                                    Toast.makeText(context, "No Contacts app found", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.testTag("new_chat_save_to_phone_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PersonAdd,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Save to Phone Contacts",
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                if (selectedRecipients.size >= 2) {
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = groupName,
                        onValueChange = { groupName = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_chat_group_name_input"),
                        label = {
                            Text(
                                text = "Group name (optional)",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Filled.Group, contentDescription = null)
                        },
                        singleLine = true,
                        keyboardOptions = EnglishTextFormatting.wordsKeyboardOptions,
                        shape = RoundedCornerShape(14.dp)
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 260.dp)
                        .testTag("new_chat_contact_list")
                ) {
                    if (showManualAddRow) {
                        item(key = "manual_add_$manualKey") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { addManualIfValid() }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.PersonAdd,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(9.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Add $normalizedManual",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Use manual phone number",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = "Add",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                        }
                    }

                    items(
                        items = filteredContacts,
                        key = { "${it.lookupKey}_${it.phoneNumber}" }
                    ) { contact ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { addRecipient(contact.phoneNumber, contact.displayName) }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AvatarBadge(
                                title = contact.displayName.ifBlank { contact.phoneNumber },
                                seed = contact.phoneNumber.hashCode(),
                                size = 38.dp
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = contact.displayName.ifBlank { contact.phoneNumber },
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = contact.phoneNumber,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = "Select ${contact.displayName}",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                    }

                    if (filteredContacts.isEmpty() && !showManualAddRow) {
                        item(key = "empty_contacts_hint") {
                            Text(
                                text = "No matching contacts. Type a phone number to add it.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 20.dp, horizontal = 8.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(
                            text = "Cancel",
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    val canStart = selectedRecipients.isNotEmpty() || normalizedManual != null
                    Button(
                        onClick = {
                            val finalRecipients = selectedRecipients.toMutableList()
                            if (normalizedManual != null && manualKey != null && finalRecipients.none { it.matchKey == manualKey }) {
                                finalRecipients.add(SelectedRecipient(normalizedManual, manualKey, null))
                            }
                            if (finalRecipients.isEmpty()) return@Button
                            val participants = finalRecipients.map { it.address }
                            val resolvedName = if (participants.size >= 2) {
                                groupName.trim().ifBlank { null }
                            } else {
                                finalRecipients.first().displayName?.takeIf { it.isNotBlank() }
                                    ?: singleContactName.trim().takeIf { it.isNotEmpty() }
                            }
                            onStartChat(participants, resolvedName)
                        },
                        enabled = canStart,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("new_chat_start_button")
                    ) {
                        Text(
                            text = "Start Chat",
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ForwardOrSharePickerDialog(
    title: String,
    conversations: List<Conversation>,
    onSelectConversation: (Conversation) -> Unit,
    onDismiss: () -> Unit,
    actionBannerLabel: String? = null,
    actionBannerTag: String? = null,
    onActionBannerClick: (() -> Unit)? = null
) {
    var query by remember { mutableStateOf("") }
    val trimmedQuery = query.trim()

    val filteredConversations = remember(conversations, trimmedQuery) {
        val qLower = trimmedQuery.lowercase()
        val qDigits = trimmedQuery.filter { it.isDigit() }
        if (qLower.isEmpty()) {
            conversations
        } else {
            conversations.filter { conv ->
                conv.title.lowercase().contains(qLower) ||
                    (conv.displayName?.lowercase()?.contains(qLower) == true) ||
                    conv.participants.any { part ->
                        part.lowercase().contains(qLower) ||
                            (qDigits.length >= 2 && part.filter { it.isDigit() }.contains(qDigits))
                    }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = 560.dp)
                .testTag("conversation_picker_dialog"),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Close")
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (!actionBannerLabel.isNullOrBlank() && onActionBannerClick != null) {
                    OutlinedButton(
                        onClick = onActionBannerClick,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (!actionBannerTag.isNullOrBlank()) Modifier.testTag(actionBannerTag)
                                else Modifier
                            )
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Palette,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = actionBannerLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("conversation_picker_search_input"),
                    placeholder = {
                        Text(
                            text = "Search conversations",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(Icons.Filled.Search, contentDescription = null)
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp)
                )

                Spacer(modifier = Modifier.height(12.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 360.dp)
                        .testTag("conversation_picker_list")
                ) {
                    items(items = filteredConversations, key = { it.id }) { conv ->
                        val subtitle = when {
                            conv.isGroup && conv.participants.isNotEmpty() ->
                                conv.participants.joinToString(", ")
                            conv.participants.size == 1 && conv.participants.first() != conv.title ->
                                conv.participants.first()
                            conv.lastMessagePreview.isNotBlank() ->
                                conv.lastMessagePreview
                            else -> "Tap to select"
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectConversation(conv) }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AvatarBadge(
                                title = conv.title,
                                seed = conv.id.hashCode(),
                                size = 42.dp
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = conv.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (conv.isGroup) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Icons.Filled.Group,
                                    contentDescription = "Group",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                    }

                    if (filteredConversations.isEmpty()) {
                        item(key = "empty_conversations") {
                            Text(
                                text = "No matching conversations",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 24.dp, horizontal = 8.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun isValidManualRecipient(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return false
    val digitCount = trimmed.count { it.isDigit() }
    val allowedChars = trimmed.all { it.isDigit() || it in "+-() " }
    return allowedChars && digitCount >= 3
}
