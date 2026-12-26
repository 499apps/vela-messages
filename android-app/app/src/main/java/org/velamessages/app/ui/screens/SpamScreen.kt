package org.velamessages.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.velamessages.app.data.SpamPresetPack
import org.velamessages.app.data.SpamRule
import org.velamessages.app.data.SpamRuleKind
import org.velamessages.app.data.SpamTargetField
import org.velamessages.app.data.VelaRepository

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpamScreen(repository: VelaRepository) {
    var tabIndex by remember { mutableIntStateOf(0) }
    val quarantine by repository.quarantine.collectAsState()
    val rules by repository.spamRules.collectAsState()
    val whitelist by repository.whitelist.collectAsState()
    val settings by repository.settings.collectAsState()
    var showAddRuleDialog by remember { mutableStateOf(false) }
    var newWhitelistEntry by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Spam Defense", fontWeight = FontWeight.SemiBold) })
        },
        floatingActionButton = {
            if (tabIndex == 1) {
                FloatingActionButton(onClick = { showAddRuleDialog = true }) {
                    Icon(Icons.Default.Add, contentDescription = "Add rule")
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            TabRow(selectedTabIndex = tabIndex) {
                Tab(
                    selected = tabIndex == 0,
                    onClick = { tabIndex = 0 },
                    text = { Text("Quarantine (${quarantine.size})") }
                )
                Tab(
                    selected = tabIndex == 1,
                    onClick = { tabIndex = 1 },
                    text = { Text("Rules (${rules.size})") }
                )
            }

            if (tabIndex == 0) {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(quarantine, key = { it.message.id }) { item ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(item.message.senderAddress, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(4.dp))
                                Text(item.message.body, style = MaterialTheme.typography.bodyMedium)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "Blocked by: ${item.verdict.matchedRuleName ?: "Spam Filter"}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                                Spacer(Modifier.height(8.dp))
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { repository.notSpamAndWhitelist(item) },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Not Spam & Whitelist", maxLines = 1, softWrap = false)
                                    }
                                    OutlinedButton(
                                        onClick = { repository.deleteQuarantinedItem(item.message.id) },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            "Delete Permanently",
                                            color = MaterialTheme.colorScheme.error,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (quarantine.isEmpty()) {
                        item {
                            Text(
                                "Quarantine is clean — zero blocked messages waiting review.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(24.dp)
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Text("Preset Rule Packs", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    items(SpamPresetPack.entries) { pack ->
                        val enabled = pack in settings.enabledSpamPacks
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(pack.label, fontWeight = FontWeight.SemiBold)
                                    Text(pack.description, style = MaterialTheme.typography.bodySmall)
                                }
                                Switch(
                                    checked = enabled,
                                    onCheckedChange = { repository.toggleSpamPresetPack(pack, it) },
                                    modifier = Modifier.semantics { contentDescription = "Toggle ${pack.label} pack" }
                                )
                            }
                        }
                    }

                    item {
                        Spacer(Modifier.height(6.dp))
                        Text("Active Rules (Exact / Prefix / Keyword / Wildcard / Regex)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    items(rules, key = { it.id }) { rule ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(rule.name, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${rule.kind.label} · ${rule.target.label} · ${rule.pattern}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = rule.enabled,
                                    onCheckedChange = { repository.toggleSpamRule(rule.id) },
                                    modifier = Modifier.semantics { contentDescription = "Toggle ${rule.name}" }
                                )
                                IconButton(onClick = { repository.deleteSpamRule(rule.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete rule")
                                }
                            }
                        }
                    }

                    item {
                        Spacer(Modifier.height(6.dp))
                        Text("Whitelist (${whitelist.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = newWhitelistEntry,
                                onValueChange = { newWhitelistEntry = it },
                                label = { Text("Add trusted sender") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                enabled = newWhitelistEntry.isNotBlank(),
                                onClick = {
                                    repository.addWhitelistEntry(newWhitelistEntry)
                                    newWhitelistEntry = ""
                                }
                            ) { Text("Add") }
                        }
                    }
                    items(whitelist.toList().sorted()) { addr ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(addr)
                            TextButton(onClick = { repository.removeWhitelistEntry(addr) }) {
                                Text("Remove")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddRuleDialog) {
        var name by remember { mutableStateOf("") }
        var pattern by remember { mutableStateOf("") }
        var kind by remember { mutableStateOf(SpamRuleKind.REGEX) }
        var target by remember { mutableStateOf(SpamTargetField.BODY) }
        AlertDialog(
            onDismissRequest = { showAddRuleDialog = false },
            title = { Text("New Spam Rule") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Rule name") }, singleLine = true)
                    OutlinedTextField(value = pattern, onValueChange = { pattern = it }, label = { Text("Pattern") }, singleLine = true)
                    Text("Match type", style = MaterialTheme.typography.labelMedium)
                    Column {
                        SpamRuleKind.entries.chunked(3).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { k ->
                                    FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.label) })
                                }
                            }
                        }
                    }
                    Text("Target field", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SpamTargetField.entries.forEach { t ->
                            FilterChip(selected = target == t, onClick = { target = t }, label = { Text(t.label) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank() && pattern.isNotBlank(),
                    onClick = {
                        repository.addSpamRule(
                            SpamRule(name = name.trim(), kind = kind, target = target, pattern = pattern.trim())
                        )
                        showAddRuleDialog = false
                    }
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showAddRuleDialog = false }) { Text("Cancel") }
            }
        )
    }
}
