package org.velamessages.app.ui.components

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import org.velamessages.app.data.Conversation
import org.velamessages.app.data.VelaSkinCatalog
import org.velamessages.app.platform.media.DiscoveredImageCandidate
import org.velamessages.app.platform.media.ThemeWallpaperRepository
import org.velamessages.app.platform.media.UrlGrabInspection
import java.io.File

private val NASA_QUICK_TOPICS = listOf("Nebula", "Earth", "Mars", "Galaxy", "Aurora", "Moon")

/**
 * Reusable dialog that lets users:
 * - Paste any direct HTTPS image URL or web page URL (auto-extracts page images),
 * - Search NASA's public-domain Image Library live with zero API key,
 * - Open curated free NASA / Museum galleries online,
 * - Download & compress the chosen artwork locally as a compact WebP wallpaper.
 */
@Composable
fun WallpaperUrlGrabberDialog(
    initialUrl: String = "",
    targetLabel: String,
    storageKey: String,
    conversations: List<Conversation> = emptyList(),
    allowTargetSelection: Boolean = false,
    onWallpaperImported: (file: File, targetConversationId: String?) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var urlInput by remember(initialUrl) { mutableStateOf(initialUrl) }
    var nasaQuery by remember { mutableStateOf("") }
    var activeNasaTopic by remember { mutableStateOf<String?>(null) }
    var isInspecting by remember { mutableStateOf(false) }
    var applyingUrl by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var candidates by remember { mutableStateOf<List<DiscoveredImageCandidate>>(emptyList()) }

    var applyGlobally by remember { mutableStateOf(true) }
    var selectedConvId by remember(conversations) {
        mutableStateOf(conversations.firstOrNull()?.id)
    }

    val effectiveTargetConvId: String? = if (allowTargetSelection && !applyGlobally) selectedConvId else null
    val effectiveStorageKey = if (effectiveTargetConvId != null) "custom_chat_$effectiveTargetConvId" else storageKey

    val importAndApply: (String) -> Unit = { imageUrl ->
        scope.launch {
            applyingUrl = imageUrl
            errorMessage = null
            statusMessage = "Downloading & optimizing image…"
            val res = ThemeWallpaperRepository.importWallpaperFromUrl(
                context = context,
                imageUrl = imageUrl,
                storageKey = effectiveStorageKey
            )
            applyingUrl = null
            res.onSuccess { file ->
                onWallpaperImported(file, effectiveTargetConvId)
            }.onFailure { err ->
                statusMessage = null
                errorMessage = err.localizedMessage ?: "Could not download image."
            }
        }
    }

    val inspectInputUrl: () -> Unit = {
        val trimmed = urlInput.trim()
        if (trimmed.isBlank()) {
            errorMessage = "Paste an HTTPS image URL or web page link first."
        } else {
            scope.launch {
                isInspecting = true
                errorMessage = null
                statusMessage = "Checking URL for images…"
                activeNasaTopic = null
                val res = ThemeWallpaperRepository.inspectWallpaperUrl(trimmed)
                isInspecting = false
                res.onSuccess { inspection ->
                    when (inspection) {
                        is UrlGrabInspection.DirectImage -> {
                            candidates = emptyList()
                            importAndApply(inspection.imageUrl)
                        }
                        is UrlGrabInspection.PageImages -> {
                            candidates = inspection.candidates
                            statusMessage = "Found ${inspection.candidates.size} image(s) — tap Apply to use one."
                        }
                    }
                }.onFailure { err ->
                    candidates = emptyList()
                    statusMessage = null
                    errorMessage = err.localizedMessage ?: "Could not grab images from that URL."
                }
            }
        }
    }

    val runNasaSearch: (String) -> Unit = { query ->
        val q = query.trim().ifBlank { "nebula" }
        activeNasaTopic = q
        scope.launch {
            isInspecting = true
            errorMessage = null
            statusMessage = "Searching NASA Image Library for \"$q\"…"
            val res = ThemeWallpaperRepository.searchNasaImages(q, limit = 12)
            isInspecting = false
            res.onSuccess { items ->
                candidates = items
                statusMessage = if (items.isEmpty()) {
                    "No NASA images found for \"$q\"."
                } else {
                    "Found ${items.size} NASA image(s) for \"$q\"."
                }
            }.onFailure { err ->
                candidates = emptyList()
                statusMessage = null
                errorMessage = err.localizedMessage ?: "NASA search failed. Check your connection."
            }
        }
    }

    LaunchedEffect(initialUrl) {
        if (initialUrl.isNotBlank()) {
            inspectInputUrl()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 460.dp)
                .heightIn(max = 700.dp)
                .testTag("wallpaper_url_grabber_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Link,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 10.dp, end = 6.dp)
                    ) {
                        Text(
                            text = "Import Wallpaper from URL",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = targetLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close URL importer")
                    }
                }

                // Optional Target Selector (used when sharing a link from browser)
                if (allowTargetSelection && conversations.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Apply wallpaper to:",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = applyGlobally,
                                onClick = { applyGlobally = true },
                                label = { Text("All Chats & Inbox", maxLines = 1, softWrap = false) }
                            )
                            FilterChip(
                                selected = !applyGlobally,
                                onClick = { applyGlobally = false },
                                label = { Text("Specific Chat", maxLines = 1, softWrap = false) }
                            )
                        }
                        if (!applyGlobally) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(conversations.take(20), key = { it.id }) { conv ->
                                    FilterChip(
                                        selected = selectedConvId == conv.id,
                                        onClick = { selectedConvId = conv.id },
                                        label = { Text(conv.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                    )
                                }
                            }
                        }
                    }
                }

                // 1. Direct URL / Web Page Grabber
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("Image or Web Page URL") },
                    placeholder = { Text("https://www.nasa.gov/... or direct .jpg/.png") },
                    singleLine = true,
                    trailingIcon = {
                        if (urlInput.isNotEmpty()) {
                            IconButton(onClick = { urlInput = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear URL")
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("url_grabber_input")
                )

                Button(
                    onClick = inspectInputUrl,
                    enabled = !isInspecting && applyingUrl == null,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 46.dp)
                        .testTag("url_grabber_fetch_button")
                ) {
                    if (isInspecting && activeNasaTopic == null) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Grabbing Images…", maxLines = 1, softWrap = false)
                    } else {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Grab Images from URL", maxLines = 1, softWrap = false)
                    }
                }

                statusMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                errorMessage?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                // 2. Discovered Images Results List
                if (candidates.isNotEmpty()) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("url_grabber_results_list")
                    ) {
                        candidates.forEachIndexed { idx, candidate ->
                            val isApplyingThis = applyingUrl == candidate.imageUrl
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("url_grabber_candidate_$idx")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = candidate.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = candidate.sourceHost,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Button(
                                        onClick = { importAndApply(candidate.imageUrl) },
                                        enabled = applyingUrl == null && !isInspecting,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.testTag("url_grabber_apply_$idx")
                                    ) {
                                        if (isApplyingThis) {
                                            CircularProgressIndicator(
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                strokeWidth = 2.dp,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        } else {
                                            Text("Apply", maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()

                // 3. Live NASA Image Library Search (zero API key)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Search NASA Image Library",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = nasaQuery,
                            onValueChange = { nasaQuery = it },
                            placeholder = { Text("Search space, Saturn, JWST…") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("url_grabber_nasa_search_input")
                        )
                        IconButton(
                            onClick = { runNasaSearch(nasaQuery) },
                            enabled = !isInspecting && applyingUrl == null,
                            modifier = Modifier.testTag("url_grabber_nasa_search_button")
                        ) {
                            Icon(Icons.Default.Search, contentDescription = "Search NASA")
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(NASA_QUICK_TOPICS) { topic ->
                            FilterChip(
                                selected = activeNasaTopic.equals(topic, ignoreCase = true),
                                onClick = {
                                    nasaQuery = topic
                                    runNasaSearch(topic)
                                },
                                label = { Text(topic, maxLines = 1, softWrap = false) },
                                modifier = Modifier.testTag("url_grabber_nasa_chip_${topic.lowercase()}")
                            )
                        }
                    }
                }

                HorizontalDivider()

                // 4. Browse Free Artwork Online
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Browse Free Artwork Online",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Open any public-domain gallery below, then Share → Vela Messages or paste the link above.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    VelaSkinCatalog.onlineGalleries.forEach { gallery ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(gallery.url)))
                                    }.onFailure {
                                        Toast.makeText(context, "No browser app found", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .testTag("online_gallery_link_${gallery.id}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Public,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = gallery.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = gallery.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = "Open ${gallery.title}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(2.dp))
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("Close")
                }
            }
        }
    }
}
