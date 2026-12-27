package org.velamessages.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.velamessages.app.data.PinnedSnippet

private val STARTER_TEMPLATES = listOf(
    "On my way!" to "On my way! Should be there shortly.",
    "Call you back" to "Can't talk right now — I'll call you back soon.",
    "Running late" to "Running about 10 minutes late. Thanks for waiting!"
)

@Composable
fun PinnedSnippetsSheet(
    snippets: List<PinnedSnippet>,
    initialDraftBody: String? = null,
    onInsertSnippet: (PinnedSnippet) -> Unit,
    onSaveSnippet: (title: String, body: String, existingId: String?) -> Unit,
    onDeleteSnippet: (id: String) -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var editingSnippet by remember { mutableStateOf<PinnedSnippet?>(null) }
    var showEditor by remember(initialDraftBody) { mutableStateOf(!initialDraftBody.isNullOrBlank()) }
    var draftTitle by remember(initialDraftBody) { mutableStateOf("") }
    var draftBody by remember(initialDraftBody) { mutableStateOf(initialDraftBody.orEmpty()) }

    val filtered = remember(snippets, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) snippets
        else snippets.filter {
            it.title.lowercase().contains(q) || it.body.lowercase().contains(q)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .testTag("pinned_snippets_sheet")
        ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Bookmark,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = if (showEditor) {
                            if (editingSnippet == null) "New Pinned Message" else "Edit Pinned Message"
                        } else {
                            "Pinned Messages (${snippets.size})"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close pinned messages")
                }
            }

            if (showEditor) {
                OutlinedTextField(
                    value = draftTitle,
                    onValueChange = { draftTitle = it },
                    label = { Text("Label (e.g., Home Address, ETA)") },
                    singleLine = true,
                    keyboardOptions = EnglishTextFormatting.wordsKeyboardOptions,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pinned_snippet_title_input")
                )
                OutlinedTextField(
                    value = draftBody,
                    onValueChange = { draftBody = it },
                    label = { Text("Reusable message text") },
                    minLines = 3,
                    maxLines = 6,
                    keyboardOptions = EnglishTextFormatting.sentenceKeyboardOptions,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pinned_snippet_body_input")
                )
                Button(
                    enabled = draftBody.isNotBlank(),
                    onClick = {
                        onSaveSnippet(draftTitle, draftBody, editingSnippet?.id)
                        showEditor = false
                        editingSnippet = null
                        draftTitle = ""
                        draftBody = ""
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pinned_snippet_save_button")
                ) {
                    Text("Save Pinned Message", maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = {
                        showEditor = false
                        editingSnippet = null
                        draftTitle = ""
                        draftBody = ""
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Cancel", maxLines = 1, softWrap = false)
                }
            } else {
                Button(
                    onClick = {
                        editingSnippet = null
                        draftTitle = ""
                        draftBody = ""
                        showEditor = true
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pinned_snippets_add_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("New Pinned Message", maxLines = 1, softWrap = false)
                }

                if (snippets.size >= 4) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        placeholder = { Text("Search pinned messages...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (snippets.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Save your frequently used replies for 1-tap reuse.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Quick Starter Templates",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            STARTER_TEMPLATES.forEach { (title, body) ->
                                OutlinedButton(
                                    onClick = { onSaveSnippet(title, body, null) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "+ $title",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filtered, key = { it.id }) { snippet ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("pinned_snippet_item_${snippet.id}")
                                    .clickable { onInsertSnippet(snippet) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = snippet.title,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = snippet.body,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            editingSnippet = snippet
                                            draftTitle = snippet.title
                                            draftBody = snippet.body
                                            showEditor = true
                                        },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Edit,
                                            contentDescription = "Edit pinned message",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDeleteSnippet(snippet.id) },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = "Delete pinned message",
                                            tint = Color(0xFFEF4444),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }
}
