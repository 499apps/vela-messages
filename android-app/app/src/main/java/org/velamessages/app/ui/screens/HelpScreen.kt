package org.velamessages.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.velamessages.app.ui.components.FeedbackFormDialog

data class HelpItem(
    val badge: String?,
    val title: String,
    val description: String,
    val badgeColorArgb: Long? = null
)

data class HelpSection(
    val id: String,
    val title: String,
    val summary: String,
    val items: List<HelpItem>
)

private val HELP_SECTIONS = listOf(
    HelpSection(
        id = "badges",
        title = "Badges & Codes Explained",
        summary = "Quick legend for every pill, symbol, and status mark across Vela Messages.",
        items = listOf(
            HelpItem(
                badge = "S1 / S2",
                title = "SIM Card Slot 1 / SIM Card Slot 2",
                description = "Shows which SIM or eSIM line sent or received the conversation. Inside any chat, tap the S1/S2 pill beside the Send button to switch outgoing SIMs in one tap.",
                badgeColorArgb = 0xFF38BDF8L
            ),
            HelpItem(
                badge = "SMS",
                title = "Standard Text Message",
                description = "Classic cellular text messaging that works on every carrier without mobile data.",
                badgeColorArgb = 0xFF94A3B8L
            ),
            HelpItem(
                badge = "MMS",
                title = "Multimedia & Group Chat",
                description = "Used for photos, videos, animated GIFs, voice notes, file attachments, and group conversations (2+ recipients).",
                badgeColorArgb = 0xFFA78BFAL
            ),
            HelpItem(
                badge = "RCS",
                title = "Rich Communication Services",
                description = "Enhanced carrier chat over mobile data or Wi-Fi when IMS Single Registration is available.",
                badgeColorArgb = 0xFF38BDF8L
            ),
            HelpItem(
                badge = "E2EE",
                title = "End-to-End Encrypted",
                description = "Peer MLS-encrypted RCS messaging where only you and the recipient can read message contents.",
                badgeColorArgb = 0xFF34D399L
            ),
            HelpItem(
                badge = "GIF",
                title = "Animated GIF Attachment",
                description = "Loops automatically inside chat bubbles, horizontal carousels, and the full-screen viewer.",
                badgeColorArgb = 0xFFEC4899L
            ),
            HelpItem(
                badge = "· delayed",
                title = "Delayed Arrival Notice",
                description = "Appears when a message arrived noticeably later than its SMSC origin send time (for example, while your phone was offline or in airplane mode).",
                badgeColorArgb = 0xFFF59E0BL
            ),
            HelpItem(
                badge = "✓ / ✓✓ / 🕒",
                title = "Delivery & Undo-Send Status",
                description = "Single check = Sent, double check = Delivered, green double check = Read/Displayed, clock = Undo-Send countdown active (tap CANCEL to stop sending).",
                badgeColorArgb = 0xFF10B981L
            ),
            HelpItem(
                badge = "★ / 📌 / 🔒",
                title = "Starred, Pinned & Vault Locked",
                description = "Starred messages are bookmarked in Starred Messages; pinned chats stay at the top of your inbox; locked chats require fingerprint or face unlock.",
                badgeColorArgb = 0xFFF59E0BL
            )
        )
    ),
    HelpSection(
        id = "rotary",
        title = "Rotary Dial Indexer",
        summary = "Jump straight to anything across your entire inbox or inside a single conversation.",
        items = listOf(
            HelpItem(
                badge = "DIAL",
                title = "Thumb-Spin Smart Filter",
                description = "Tap the floating circular dial in the bottom-right corner of the Inbox or any chat. Spin it like a wheel with haptic ticks, then tap the center hub to browse Chats, Folders, Images, Videos, Files, Addresses, Links, Codes (OTPs), Emails, and Phones.",
                badgeColorArgb = 0xFF38BDF8L
            ),
            HelpItem(
                badge = "AUTO",
                title = "Scroll-Aware Compact Size",
                description = "The rotary dial smoothly shrinks while you scroll so messages stay unobstructed, and springs back once scrolling stops."
            )
        )
    ),
    HelpSection(
        id = "gestures",
        title = "Gestures, Reactions & Shortcuts",
        summary = "Fast one-handed controls inside conversations and the inbox list.",
        items = listOf(
            HelpItem(
                badge = "SWIPE",
                title = "Swipe Bubbles & Inbox Rows",
                description = "Swipe right on any message bubble to quote-reply. Swipe left or right on Inbox rows to archive, delete, pin, mute, or mark read (customize actions in Settings)."
            ),
            HelpItem(
                badge = "HOLD",
                title = "Reactions, Star, Forward & Multi-Select",
                description = "Long-press a message bubble for quick reactions plus the + full 440+ emoji catalog, Star, Forward, Reply, and Message Info. Long-press an Inbox row to turn on bulk multi-select actions."
            ),
            HelpItem(
                badge = "TAP",
                title = "Slide-Out Message Details",
                description = "Tap any message bubble to inspect exact origin (SMSC) vs device arrival times, SIM slot, transport, attached reactions, and indexed entities."
            ),
            HelpItem(
                badge = "⇅",
                title = "Sort Order & 1-Tap Call",
                description = "Tap the ⇅ button in a chat's top bar to flip between Chronological and Newest-on-top. Tap the Phone icon to dial the contact immediately."
            )
        )
    ),
    HelpSection(
        id = "media",
        title = "Emojis, GIFs, Voice Notes & Media",
        summary = "Full expressive messaging built right into Vela with no external app prompts.",
        items = listOf(
            HelpItem(
                badge = "😀",
                title = "440+ Emojis & Keyboard GIFs",
                description = "Tap the Emoji/GIF icon in the composer for 9 searchable emoji categories, custom Unicode emojis, 24 built-in animated GIFs, a custom text-to-GIF maker, or Device GIFs. GIFs from Gboard and Samsung Keyboard also insert directly into the text box."
            ),
            HelpItem(
                badge = "＋",
                title = "Multi-Attach Strip & Camera",
                description = "Tap the paperclip icon to pick multiple recent photos or videos, snap a photo with Camera, open Multi-Gallery, pick a GIF, or attach any file."
            ),
            HelpItem(
                badge = "MIC",
                title = "Voice Notes & Speed Toggle",
                description = "When the message box is empty, tap the Mic button to record a voice note. Play back audio messages inline at 1×, 1.5×, or 2× speed."
            ),
            HelpItem(
                badge = "REEL",
                title = "Horizontal Carousels & Inline Video",
                description = "Consecutive photos and videos merge into swipeable horizontal carousels. Videos play muted inline and expand into a full-screen in-app viewer with scrub controls and speed selection."
            )
        )
    ),
    HelpSection(
        id = "privacy",
        title = "Privacy, Vault, Spam & Passbook",
        summary = "Built offline-first with zero ads, zero telemetry, and full local control.",
        items = listOf(
            HelpItem(
                badge = "100%",
                title = "Zero Telemetry & MIT Open Source",
                description = "All indexing, spam filtering, OTP extraction, and Passbook parsing happen locally on your device. Licensed free for personal and commercial use.",
                badgeColorArgb = 0xFF34D399L
            ),
            HelpItem(
                badge = "VAULT",
                title = "Biometric Vault & Redaction",
                description = "Protect private threads behind fingerprint/face unlock, hide sensitive previews on your lock screen, and auto-delete expired OTP codes."
            ),
            HelpItem(
                badge = "SPAM",
                title = "Custom Regex Spam Rules & Passbook",
                description = "Block phishing links, bulk promos, or political blasts with preset or custom regex rules. View bank spend summaries, bills due, and package tracking offline in Passbook."
            )
        )
    ),
    HelpSection(
        id = "backup",
        title = "Backups, Cloud Folders & Wi-Fi Sync",
        summary = "Keep your messages safe in folders you own — zero third-party Vela cloud.",
        items = listOf(
            HelpItem(
                badge = "CLOUD",
                title = "Google Drive, OneDrive & Dropbox Folders",
                description = "Open Backup & Cloud Folders to connect your own Google Drive, OneDrive, Dropbox, or local folder via Android's folder picker. Backups use AES-256-GCM encryption (.velabak) when you set an 8+ character passphrase, with optional Daily or Weekly scheduling.",
                badgeColorArgb = 0xFF38BDF8L
            ),
            HelpItem(
                badge = "EXPORT",
                title = "Open Non-Proprietary Exports",
                description = "Export conversations anytime as JSON, SMS Backup & Restore XML, CSV, or printable HTML."
            ),
            HelpItem(
                badge = "LAN",
                title = "Local Wi-Fi Companion Sync",
                description = "Pair a desktop browser on the same home Wi-Fi network via QR code to read and send texts directly from your computer with zero cloud relay."
            )
        )
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var showFeedbackDialog by remember { mutableStateOf(false) }

    val filteredSections = remember(query) {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) {
            HELP_SECTIONS
        } else {
            HELP_SECTIONS.mapNotNull { section ->
                val sectionMatches = section.title.lowercase().contains(needle) ||
                    section.summary.lowercase().contains(needle)
                val matchingItems = if (sectionMatches) {
                    section.items
                } else {
                    section.items.filter { item ->
                        item.title.lowercase().contains(needle) ||
                            item.description.lowercase().contains(needle) ||
                            item.badge?.lowercase()?.contains(needle) == true
                    }
                }
                if (matchingItems.isNotEmpty()) section.copy(items = matchingItems) else null
            }
        }
    }

    Scaffold(
        modifier = Modifier.testTag("help_screen"),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Help & Guide", fontWeight = FontWeight.SemiBold) }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search badges (S1, RCS), gestures, backup…") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("help_search_input")
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (filteredSections.isEmpty()) {
                    item(key = "empty_help") {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("No help topics matched", fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Try searching for S1, MMS, GIF, rotary, vault, or Dropbox.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    items(filteredSections, key = { it.id }) { section ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = section.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = section.summary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                section.items.forEachIndexed { idx, item ->
                                    if (idx > 0) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    }
                                    HelpItemRow(item)
                                }
                            }
                        }
                    }
                }
                item(key = "feedback_cta_card") {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Have a feature idea or improvement?",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "100% zero telemetry: submits only via your GitHub browser or email app — never automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = { showFeedbackDialog = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("help_open_feedback_button")
                            ) {
                                Text(
                                    text = "Request Feature / Send Feedback",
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
    }

    if (showFeedbackDialog) {
        FeedbackFormDialog(
            onDismiss = { showFeedbackDialog = false },
            onOpenUrl = { url ->
                showFeedbackDialog = false
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }.onFailure {
                    Toast.makeText(context, "No browser app found to open GitHub", Toast.LENGTH_SHORT).show()
                }
            },
            onSendEmail = { mailtoUri ->
                showFeedbackDialog = false
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse(mailtoUri)))
                }.onFailure {
                    Toast.makeText(context, "No email app found on this device", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

@Composable
private fun HelpItemRow(item: HelpItem) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!item.badge.isNullOrBlank()) {
                val badgeColor = item.badgeColorArgb?.let { Color(it) } ?: MaterialTheme.colorScheme.primary
                Surface(
                    color = badgeColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.35f)),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = item.badge,
                        color = badgeColor,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
        }
        Text(
            text = item.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
