package org.velamessages.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.velamessages.app.data.EmojiCatalog
import org.velamessages.app.data.EmojiCategory
import org.velamessages.app.data.GifAnimStyle
import org.velamessages.app.data.GifPreset
import org.velamessages.app.data.VELA_GIF_CATEGORIES
import org.velamessages.app.data.searchGifPresets

enum class EmojiGifTab {
    EMOJI,
    GIF
}

/**
 * Full Emoji & GIF Studio picker sheet rendered inside a bottom-aligned Dialog for crisp,
 * reliable presentation across real devices and Robolectric Compose tests.
 *
 * Preset cards deliberately avoid `rememberInfiniteTransition` so UI test harnesses settle
 * immediately while keeping vivid animated-style static gradients and vector motifs.
 */
@Composable
fun EmojiGifPickerSheet(
    recentEmojis: List<String>,
    initialTab: EmojiGifTab = EmojiGifTab.EMOJI,
    onEmojiSelected: (String) -> Unit,
    onGifPresetSelected: (GifPreset) -> Unit,
    onCreateCustomGif: (String) -> Unit,
    onBrowseDeviceGif: () -> Unit,
    onDismiss: () -> Unit
) {
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var emojiQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(EmojiCategory.RECENT) }
    var gifQuery by remember { mutableStateOf("") }
    var selectedGifCategory by remember { mutableStateOf("All") }

    val customEmojiToken = remember(emojiQuery) {
        EmojiCatalog.extractCustomEmojiFromInput(emojiQuery)
    }
    val emojiResults = remember(emojiQuery, selectedCategory, recentEmojis) {
        if (emojiQuery.isBlank()) {
            EmojiCatalog.search(query = "", category = selectedCategory, recentEmojis = recentEmojis)
        } else {
            EmojiCatalog.search(query = emojiQuery, category = null, recentEmojis = recentEmojis)
        }
    }
    val gifResults = remember(gifQuery, selectedGifCategory) {
        searchGifPresets(query = gifQuery, category = selectedGifCategory)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(500.dp)
                .padding(horizontal = 8.dp)
                .testTag("emoji_gif_picker_sheet"),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 6.dp
        ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Drag handle
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp, bottom = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.outlineVariant)
                        )
                    }

                    // Top tab bar + close
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier
                                .background(
                                    MaterialTheme.colorScheme.surfaceContainerHigh,
                                    RoundedCornerShape(20.dp)
                                )
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            PickerTabPill(
                                label = "Emoji",
                                selected = activeTab == EmojiGifTab.EMOJI,
                                testTag = "picker_tab_emoji",
                                onClick = { activeTab = EmojiGifTab.EMOJI }
                            )
                            PickerTabPill(
                                label = "GIF",
                                selected = activeTab == EmojiGifTab.GIF,
                                testTag = "picker_tab_gif",
                                onClick = { activeTab = EmojiGifTab.GIF }
                            )
                        }

                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close picker"
                            )
                        }
                    }

                    when (activeTab) {
                        EmojiGifTab.EMOJI -> {
                            OutlinedTextField(
                                value = emojiQuery,
                                onValueChange = { emojiQuery = it },
                                placeholder = { Text("Search emojis or paste Unicode…", maxLines = 1) },
                                leadingIcon = {
                                    Icon(Icons.Default.Search, contentDescription = null)
                                },
                                trailingIcon = {
                                    if (emojiQuery.isNotEmpty()) {
                                        IconButton(onClick = { emojiQuery = "" }) {
                                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                                    .testTag("emoji_search_field")
                            )

                            if (customEmojiToken != null) {
                                Surface(
                                    onClick = { onEmojiSelected(customEmojiToken) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 2.dp)
                                        .testTag("custom_emoji_use_button"),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(text = customEmojiToken, fontSize = 22.sp)
                                        Text(
                                            text = "Use custom emoji",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }

                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(EmojiCategory.entries) { cat ->
                                    FilterChip(
                                        selected = selectedCategory == cat && emojiQuery.isBlank(),
                                        onClick = {
                                            emojiQuery = ""
                                            selectedCategory = cat
                                        },
                                        label = {
                                            Text(
                                                text = "${cat.iconEmoji} ${cat.label}",
                                                maxLines = 1,
                                                softWrap = false,
                                                style = MaterialTheme.typography.labelMedium
                                            )
                                        }
                                    )
                                }
                            }

                            if (emojiResults.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "No matching emojis",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(7),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .padding(horizontal = 8.dp)
                                        .testTag("emoji_grid"),
                                    contentPadding = PaddingValues(bottom = 14.dp, top = 4.dp)
                                ) {
                                    items(
                                        items = emojiResults,
                                        key = { "${it.category.name}_${it.emoji}_${it.name}" }
                                    ) { entry ->
                                        Box(
                                            modifier = Modifier
                                                .height(46.dp)
                                                .clickable { onEmojiSelected(entry.emoji) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(text = entry.emoji, fontSize = 24.sp)
                                        }
                                    }
                                }
                            }
                        }

                        EmojiGifTab.GIF -> {
                            OutlinedTextField(
                                value = gifQuery,
                                onValueChange = { gifQuery = it },
                                placeholder = { Text("Search GIFs or type custom text…", maxLines = 1) },
                                leadingIcon = {
                                    Icon(Icons.Default.Search, contentDescription = null)
                                },
                                trailingIcon = {
                                    if (gifQuery.isNotEmpty()) {
                                        IconButton(onClick = { gifQuery = "" }) {
                                            Icon(Icons.Default.Close, contentDescription = "Clear GIF search")
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                                    .testTag("gif_search_field")
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onBrowseDeviceGif,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("browse_device_gifs_button"),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.FolderOpen,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Device GIFs",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Button(
                                    onClick = {
                                        onCreateCustomGif(gifQuery.trim().ifBlank { "LET'S GO!" })
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("create_custom_gif_button"),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary
                                    )
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = if (gifQuery.isBlank()) "Create GIF" else "Make GIF",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(VELA_GIF_CATEGORIES) { cat ->
                                    FilterChip(
                                        selected = selectedGifCategory == cat,
                                        onClick = { selectedGifCategory = cat },
                                        label = {
                                            Text(
                                                text = cat,
                                                maxLines = 1,
                                                softWrap = false,
                                                style = MaterialTheme.typography.labelMedium
                                            )
                                        }
                                    )
                                }
                            }

                            if (gifResults.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "No matching presets — tap Make GIF above",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(horizontal = 24.dp)
                                    )
                                }
                            } else {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(2),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .padding(horizontal = 12.dp)
                                        .testTag("gif_grid"),
                                    contentPadding = PaddingValues(top = 4.dp, bottom = 14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(items = gifResults, key = { it.id }) { preset ->
                                        GifPresetCard(
                                            preset = preset,
                                            onClick = { onGifPresetSelected(preset) }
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

@Composable
private fun PickerTabPill(
    label: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.testTag(testTag),
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        shape = RoundedCornerShape(16.dp)
    ) {
        Text(
            text = label,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun GifPresetCard(
    preset: GifPreset,
    onClick: () -> Unit
) {
    val startColor = Color(preset.bgStartArgb)
    val endColor = Color(preset.bgEndArgb)
    val accentColor = Color(preset.accentArgb)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(98.dp)
            .background(
                Brush.linearGradient(
                    colors = listOf(startColor, endColor),
                    start = Offset.Zero,
                    end = Offset(280f, 180f)
                ),
                RoundedCornerShape(14.dp)
            )
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.14f),
                shape = RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick)
            .testTag("gif_preset_${preset.id}")
    ) {
        // Static decorative vector motif (no infinite transition for crisp Robolectric idling)
        Canvas(modifier = Modifier.fillMaxSize()) {
            when (preset.animationStyle) {
                GifAnimStyle.SPARKLE -> {
                    listOf(
                        Offset(size.width * 0.15f, size.height * 0.25f) to 8f,
                        Offset(size.width * 0.80f, size.height * 0.72f) to 10f,
                        Offset(size.width * 0.22f, size.height * 0.78f) to 6f
                    ).forEach { (center, r) ->
                        val p = Path().apply {
                            moveTo(center.x, center.y - r)
                            lineTo(center.x + r * 0.7f, center.y)
                            lineTo(center.x, center.y + r)
                            lineTo(center.x - r * 0.7f, center.y)
                            close()
                        }
                        drawPath(p, color = accentColor.copy(alpha = 0.65f))
                    }
                }
                GifAnimStyle.CONFETTI -> {
                    val palette = listOf(accentColor, Color(0xFFF472B6), Color(0xFF38BDF8), Color.White)
                    for (i in 0 until 8) {
                        val cx = size.width * ((i * 19 + 9) % 100) / 100f
                        val cy = size.height * ((i * 29 + 15) % 90) / 100f
                        drawCircle(
                            color = palette[i % palette.size].copy(alpha = 0.6f),
                            radius = 3.5f + (i % 2) * 1.5f,
                            center = Offset(cx, cy)
                        )
                    }
                }
                GifAnimStyle.HEARTS -> {
                    drawCircle(
                        color = accentColor.copy(alpha = 0.22f),
                        radius = size.height * 0.42f,
                        center = Offset(size.width * 0.16f, size.height * 0.24f)
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.18f),
                        radius = size.height * 0.28f,
                        center = Offset(size.width * 0.84f, size.height * 0.80f)
                    )
                }
                GifAnimStyle.PULSE -> {
                    drawCircle(
                        color = accentColor.copy(alpha = 0.30f),
                        radius = size.height * 0.46f,
                        style = Stroke(width = 3f)
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.20f),
                        radius = size.height * 0.30f,
                        style = Stroke(width = 2f)
                    )
                }
                GifAnimStyle.WAVE -> {
                    val wavePath = Path().apply {
                        moveTo(0f, size.height * 0.78f)
                        cubicTo(
                            size.width * 0.3f, size.height * 0.62f,
                            size.width * 0.65f, size.height * 0.94f,
                            size.width, size.height * 0.70f
                        )
                    }
                    drawPath(
                        path = wavePath,
                        color = accentColor.copy(alpha = 0.45f),
                        style = Stroke(width = 4f)
                    )
                }
                GifAnimStyle.FIRE -> {
                    drawCircle(
                        color = accentColor.copy(alpha = 0.35f),
                        radius = size.height * 0.48f,
                        center = Offset(size.width * 0.5f, size.height * 0.98f)
                    )
                    drawCircle(
                        color = Color(0xFFFB923C).copy(alpha = 0.30f),
                        radius = size.height * 0.32f,
                        center = Offset(size.width * 0.25f, size.height * 0.90f)
                    )
                }
            }
        }

        // Crisp corner GIF pill
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp),
            color = Color.Black.copy(alpha = 0.45f),
            shape = RoundedCornerShape(6.dp)
        ) {
            Text(
                text = "GIF",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(text = preset.emoji, fontSize = 24.sp)
            Text(
                text = preset.title,
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = preset.subtitle,
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Quick reaction popup dialog with an expandable full emoji catalog & message actions row.
 */
@Composable
fun ReactionPickerSheet(
    recentEmojis: List<String>,
    onSelectEmoji: (String) -> Unit,
    onReply: () -> Unit,
    onMessageInfo: () -> Unit,
    onDismiss: () -> Unit,
    onStar: (() -> Unit)? = null,
    onForward: (() -> Unit)? = null,
    isStarred: Boolean = false,
    onFlagSpamOrBlock: (() -> Unit)? = null,
    onCopy: (() -> Unit)? = null,
    onSavePinned: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    hasNote: Boolean = false,
    onAddEditNote: (() -> Unit)? = null
) {
    val quickEmojis = remember { listOf("❤️", "👍", "👎", "😂", "😮", "😢") }
    val quickEmojiSet = remember(quickEmojis) { quickEmojis.toSet() }
    val recentRowEmojis = remember(recentEmojis, quickEmojiSet) {
        recentEmojis
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it !in quickEmojiSet }
            .distinct()
            .take(12)
            .toList()
    }
    var expanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(EmojiCategory.RECENT) }

    val customEmojiToken = remember(searchQuery) {
        EmojiCatalog.extractCustomEmojiFromInput(searchQuery)
    }
    val gridEntries = remember(searchQuery, selectedCategory, recentEmojis) {
        if (searchQuery.isBlank()) {
            EmojiCatalog.search(query = "", category = selectedCategory, recentEmojis = recentEmojis)
        } else {
            EmojiCatalog.search(query = searchQuery, category = null, recentEmojis = recentEmojis)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Row 1: Top common reactions + expand button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("reaction_common_emojis_row"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    quickEmojis.forEach { emoji ->
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable { onSelectEmoji(emoji) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = emoji, fontSize = 24.sp)
                        }
                    }

                    IconButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .testTag("reaction_more_emojis_button")
                    ) {
                        Icon(
                            imageVector = if (expanded) Icons.Default.Close else Icons.Default.Add,
                            contentDescription = "More emojis",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Row 2: Recently used emojis ordered most-recently-used first (hidden when full catalog is expanded)
                if (!expanded && recentRowEmojis.isNotEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Recently used",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("reaction_recent_emojis_row"),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            itemsIndexed(
                                items = recentRowEmojis,
                                key = { _, emoji -> emoji }
                            ) { index, emoji ->
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f))
                                        .clickable { onSelectEmoji(emoji) }
                                        .testTag("reaction_recent_emoji_$index"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(text = emoji, fontSize = 22.sp)
                                }
                            }
                        }
                    }
                }

                // Expandable full emoji picker
                if (expanded) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("reaction_full_emoji_picker"),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search emojis…", maxLines = 1) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(Icons.Default.Close, contentDescription = "Clear")
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("reaction_emoji_search_field")
                        )

                        if (customEmojiToken != null) {
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onSelectEmoji(customEmojiToken) },
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(text = customEmojiToken, fontSize = 18.sp)
                                    Text(
                                        text = "Use emoji",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(EmojiCategory.entries) { cat ->
                                FilterChip(
                                    selected = selectedCategory == cat && searchQuery.isBlank(),
                                    onClick = {
                                        searchQuery = ""
                                        selectedCategory = cat
                                    },
                                    label = {
                                        Text(
                                            text = "${cat.iconEmoji} ${cat.label}",
                                            maxLines = 1,
                                            softWrap = false,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                )
                            }
                        }

                        LazyVerticalGrid(
                            columns = GridCells.Fixed(7),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp),
                            contentPadding = PaddingValues(vertical = 2.dp)
                        ) {
                            items(
                                items = gridEntries,
                                key = { "${it.category.name}_${it.emoji}_${it.name}" }
                            ) { entry ->
                                Box(
                                    modifier = Modifier
                                        .height(42.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onSelectEmoji(entry.emoji) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(text = entry.emoji, fontSize = 22.sp)
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Stacked vertical submenu — "Flag as Spam / Block" is always first
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState())
                        .testTag("message_long_press_submenu"),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (onFlagSpamOrBlock != null) {
                        SubmenuActionRow(
                            icon = Icons.Default.Block,
                            label = "Flag as Spam / Block",
                            tint = MaterialTheme.colorScheme.error,
                            testTag = "message_action_flag_spam_block",
                            fontWeight = FontWeight.SemiBold,
                            onClick = onFlagSpamOrBlock
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }

                    SubmenuActionRow(
                        icon = Icons.AutoMirrored.Filled.Reply,
                        label = "Reply",
                        testTag = "message_action_reply",
                        onClick = onReply
                    )

                    if (onCopy != null) {
                        SubmenuActionRow(
                            icon = Icons.Default.ContentCopy,
                            label = "Copy Text",
                            testTag = "message_action_copy",
                            onClick = onCopy
                        )
                    }

                    if (onStar != null) {
                        SubmenuActionRow(
                            icon = if (isStarred) Icons.Default.Star else Icons.Default.StarBorder,
                            label = if (isStarred) "Remove Star" else "Star Message",
                            testTag = "message_action_star",
                            onClick = onStar
                        )
                    }

                    if (onAddEditNote != null) {
                        SubmenuActionRow(
                            icon = Icons.Default.EditNote,
                            label = if (hasNote) "Edit Note" else "Add Note",
                            testTag = "message_action_note",
                            onClick = onAddEditNote
                        )
                    }

                    if (onForward != null) {
                        SubmenuActionRow(
                            icon = Icons.AutoMirrored.Filled.Forward,
                            label = "Forward",
                            testTag = "message_action_forward",
                            onClick = onForward
                        )
                    }

                    if (onSavePinned != null) {
                        SubmenuActionRow(
                            icon = Icons.Default.BookmarkAdd,
                            label = "Save to Pinned Messages",
                            testTag = "message_action_save_pinned",
                            onClick = onSavePinned
                        )
                    }

                    SubmenuActionRow(
                        icon = Icons.Default.Info,
                        label = "Message Info",
                        testTag = "message_action_info",
                        onClick = onMessageInfo
                    )

                    if (onDelete != null) {
                        SubmenuActionRow(
                            icon = Icons.Default.Delete,
                            label = "Delete Message",
                            tint = MaterialTheme.colorScheme.error,
                            testTag = "message_action_delete",
                            onClick = onDelete
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SubmenuActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    testTag: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    fontWeight: FontWeight = FontWeight.Medium,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = fontWeight,
            color = tint,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
