package org.velamessages.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.velamessages.app.data.VelaRepository

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(
    repository: VelaRepository,
    onBack: () -> Unit
) {
    val conversations by repository.conversations.collectAsState()
    val trashed = conversations.filter { it.deletedAtMs != null }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Trash Bin (30-Day)", fontWeight = FontWeight.SemiBold) },
                actions = {
                    if (trashed.isNotEmpty()) {
                        TextButton(onClick = { repository.emptyTrash() }) {
                            Text("Empty")
                        }
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(trashed, key = { it.id }) { conv ->
                val daysLeft = conv.deletedAtMs?.let { deleted ->
                    val elapsedDays = ((System.currentTimeMillis() - deleted) / 86_400_000L).toInt()
                    (30 - elapsedDays).coerceAtLeast(0)
                } ?: 30
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(conv.title, fontWeight = FontWeight.SemiBold)
                            Text(conv.lastMessagePreview, style = MaterialTheme.typography.bodySmall)
                            Text("Auto-purges in $daysLeft days", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(onClick = { repository.restoreConversation(conv.id) }) {
                            Text("Restore")
                        }
                    }
                }
            }
            if (trashed.isEmpty()) {
                item {
                    Text(
                        "Trash Bin is empty. Deleted conversations stay recoverable here for 30 days.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp)
                    )
                }
            }
        }
    }
}
