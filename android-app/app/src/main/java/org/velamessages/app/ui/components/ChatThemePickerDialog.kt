package org.velamessages.app.ui.components

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.velamessages.app.data.AppSettings
import org.velamessages.app.data.ChatSkinPack
import org.velamessages.app.data.SkinPackCategory
import org.velamessages.app.data.ThreadCustomization
import org.velamessages.app.data.VelaSkinCatalog
import org.velamessages.app.platform.media.ThemeWallpaperRepository

/**
 * Per-chat / per-contact theme picker dialog featuring a live mini-chat preview,
 * category filters, horizontal swipeable artwork carousel, contrast scrim slider,
 * per-chat custom photo import, explicit Apply button, and reset-to-global button.
 */
@Composable
fun ChatThemePickerDialog(
    contactTitle: String,
    conversationId: String,
    settings: AppSettings,
    customization: ThreadCustomization,
    isDark: Boolean,
    onApplyChatTheme: (skinId: String, scrimAlpha: Float, customWallpaperPath: String?) -> Unit,
    onResetToGlobalTheme: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cacheRevision by ThemeWallpaperRepository.cacheRevision.collectAsState()

    val hasOverride = customization.skinId != null
    val effectiveInitialSkinId = customization.skinId ?: settings.activeSkinId
    val effectiveInitialScrim = customization.wallpaperScrimAlpha ?: settings.wallpaperScrimAlpha

    var selectedCategory by remember { mutableStateOf(SkinPackCategory.ALL) }
    var selectedPreviewSkinId by remember(conversationId, effectiveInitialSkinId) {
        mutableStateOf(effectiveInitialSkinId)
    }
    var draftScrimAlpha by remember(conversationId, effectiveInitialScrim) {
        mutableFloatStateOf(effectiveInitialScrim.coerceIn(0.15f, 0.80f))
    }
    var downloadingSkinId by remember { mutableStateOf<String?>(null) }
    var prefetchingSkinId by remember { mutableStateOf<String?>(null) }
    var showUrlGrabberDialog by remember { mutableStateOf(false) }
    val carouselState = rememberLazyListState()

    val previewSkin = remember(selectedPreviewSkinId) {
        VelaSkinCatalog.resolveSkinById(selectedPreviewSkinId)
    }
    val visibleSkins = remember(selectedCategory) {
        VelaSkinCatalog.skinsForCategory(selectedCategory)
    }
    val previewCustomPath = remember(previewSkin.id, customization.customWallpaperPath, settings.customWallpaperPath) {
        when {
            previewSkin.id != VelaSkinCatalog.CUSTOM_PHOTO_SKIN_ID -> ""
            !customization.customWallpaperPath.isNullOrBlank() -> customization.customWallpaperPath
            else -> settings.customWallpaperPath
        }
    }
    val isPreviewCurrentForChat = effectiveInitialSkinId == previewSkin.id

    val customPhotoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            downloadingSkinId = VelaSkinCatalog.CUSTOM_PHOTO_SKIN_ID
            val storageKey = "custom_chat_$conversationId"
            val result = ThemeWallpaperRepository.importCustomWallpaperForKey(context, uri, storageKey)
            downloadingSkinId = null
            result.onSuccess { file ->
                onApplyChatTheme(
                    VelaSkinCatalog.CUSTOM_PHOTO_SKIN_ID,
                    VelaSkinCatalog.customPhotoSkin.defaultScrimAlpha,
                    file.absolutePath
                )
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    "Could not load image: ${err.localizedMessage ?: "Unsupported file"}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val selectSkinForPreview: (ChatSkinPack) -> Unit = { skin ->
        selectedPreviewSkinId = skin.id
        draftScrimAlpha = skin.defaultScrimAlpha.coerceIn(0.15f, 0.80f)
        if (skin.isDownloadable &&
            !ThemeWallpaperRepository.isSkinDownloaded(context, skin.id) &&
            prefetchingSkinId != skin.id
        ) {
            scope.launch {
                prefetchingSkinId = skin.id
                ThemeWallpaperRepository.downloadAndCacheSkin(context, skin)
                if (prefetchingSkinId == skin.id) prefetchingSkinId = null
            }
        }
    }

    val applyPreviewSkin: () -> Unit = {
        val skin = previewSkin
        val resolvedCustomPath = if (skin.id == VelaSkinCatalog.CUSTOM_PHOTO_SKIN_ID) {
            previewCustomPath.takeIf { it.isNotBlank() }
        } else null
        if (!skin.isDownloadable || ThemeWallpaperRepository.isSkinDownloaded(context, skin.id)) {
            onApplyChatTheme(skin.id, draftScrimAlpha, resolvedCustomPath)
        } else {
            scope.launch {
                downloadingSkinId = skin.id
                val result = ThemeWallpaperRepository.downloadAndCacheSkin(context, skin)
                downloadingSkinId = null
                result.onFailure { err ->
                    Toast.makeText(
                        context,
                        "Applied with gradient fallback (${err.localizedMessage ?: "offline"})",
                        Toast.LENGTH_LONG
                    ).show()
                }
                onApplyChatTheme(skin.id, draftScrimAlpha, resolvedCustomPath)
            }
        }
    }

    val (previewOutColor, previewInColor) = resolveSkinBubbleColors(
        skin = previewSkin,
        isDark = isDark,
        customization = customization.copy(
            bubbleOutgoingArgb = customization.bubbleOutgoingArgb,
            bubbleIncomingArgb = customization.bubbleIncomingArgb
        ),
        defaultSurfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    )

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
                .widthIn(max = 440.dp)
                .heightIn(max = 680.dp)
                .testTag("thread_theme_picker_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Palette,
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
                            text = "Chat Theme",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "For $contactTitle",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close chat theme picker")
                    }
                }

                Surface(
                    color = if (hasOverride) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = if (hasOverride) "Custom for this chat" else "Inheriting global theme",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (hasOverride) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                // 2. Live Mini-Chat Preview
                Card(
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_theme_preview_card")
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(136.dp)
                                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                                .background(MaterialTheme.colorScheme.background)
                        ) {
                            if (previewSkin.id != VelaSkinCatalog.DEFAULT_SKIN_ID) {
                                ChatSkinBackdrop(
                                    skin = previewSkin,
                                    scrimAlpha = draftScrimAlpha,
                                    isDark = isDark,
                                    customWallpaperPath = previewCustomPath,
                                    modifier = Modifier.matchParentSize()
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Surface(
                                    color = if (isPreviewCurrentForChat) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f)
                                    },
                                    shape = RoundedCornerShape(999.dp)
                                ) {
                                    Text(
                                        text = if (isPreviewCurrentForChat) "Active for this chat" else "Previewing",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isPreviewCurrentForChat) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp)
                                    )
                                }

                                Surface(
                                    color = previewInColor,
                                    shape = RoundedCornerShape(14.dp, 14.dp, 14.dp, 4.dp),
                                    modifier = Modifier.widthIn(max = 220.dp)
                                ) {
                                    Text(
                                        text = "Hey! Love how this chat looks.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }

                                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                    Surface(
                                        color = previewOutColor,
                                        shape = RoundedCornerShape(14.dp, 14.dp, 4.dp, 14.dp),
                                        modifier = Modifier.widthIn(max = 220.dp)
                                    ) {
                                        Text(
                                            text = "Just for our thread!",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = previewSkin.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = previewSkin.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(999.dp)
                            ) {
                                Text(
                                    text = previewSkin.licenseLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }

                // 3. Category Filter Chips
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(SkinPackCategory.entries) { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.label, maxLines = 1, softWrap = false) },
                            modifier = Modifier.testTag("chat_theme_filter_${cat.name.lowercase()}")
                        )
                    }
                }

                // 4. Horizontal Swipeable Artwork Carousel
                LazyRow(
                    state = carouselState,
                    flingBehavior = rememberSnapFlingBehavior(lazyListState = carouselState),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_theme_carousel")
                ) {
                    items(items = visibleSkins, key = { it.id }) { skin ->
                        val isPreviewed = selectedPreviewSkinId == skin.id
                        val isActiveForChat = effectiveInitialSkinId == skin.id
                        val isDownloading = downloadingSkinId == skin.id || prefetchingSkinId == skin.id
                        val isCached = remember(skin.id, cacheRevision, context) {
                            skin.isDownloadable && ThemeWallpaperRepository.isSkinDownloaded(context, skin.id)
                        }
                        val thumbBitmap by produceState<ImageBitmap?>(
                            initialValue = null,
                            key1 = skin.id,
                            key2 = isCached,
                            key3 = cacheRevision
                        ) {
                            value = if (isCached) {
                                withContext(Dispatchers.IO) {
                                    ThemeWallpaperRepository.loadCachedBitmapSync(context, skin.id)
                                }
                            } else null
                        }

                        Surface(
                            onClick = { selectSkinForPreview(skin) },
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(
                                width = if (isPreviewed) 2.5.dp else if (isActiveForChat) 1.5.dp else 1.dp,
                                color = when {
                                    isPreviewed -> MaterialTheme.colorScheme.primary
                                    isActiveForChat -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                                    else -> MaterialTheme.colorScheme.outlineVariant
                                }
                            ),
                            tonalElevation = if (isPreviewed) 4.dp else 1.dp,
                            modifier = Modifier
                                .size(width = 136.dp, height = 174.dp)
                                .testTag("chat_skin_card_${skin.id}")
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.linearGradient(skin.previewGradientColors.map { Color(it) })
                                    )
                            ) {
                                thumbBitmap?.let { bmp ->
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(
                                                    Color.Transparent,
                                                    Color.Black.copy(alpha = 0.18f),
                                                    Color.Black.copy(alpha = 0.80f)
                                                )
                                            )
                                        )
                                )

                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(7.dp)
                                ) {
                                    when {
                                        isDownloading -> Surface(
                                            color = Color.Black.copy(alpha = 0.60f),
                                            shape = CircleShape
                                        ) {
                                            CircularProgressIndicator(
                                                color = Color.White,
                                                strokeWidth = 2.dp,
                                                modifier = Modifier
                                                    .padding(4.dp)
                                                    .size(13.dp)
                                            )
                                        }
                                        isActiveForChat -> Surface(
                                            color = MaterialTheme.colorScheme.primary,
                                            shape = CircleShape
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = "Active chat theme",
                                                tint = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier
                                                    .padding(3.dp)
                                                    .size(13.dp)
                                            )
                                        }
                                        skin.isDownloadable && !isCached -> Surface(
                                            color = Color.Black.copy(alpha = 0.58f),
                                            shape = CircleShape
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.CloudDownload,
                                                contentDescription = "Downloads on demand",
                                                tint = Color.White,
                                                modifier = Modifier
                                                    .padding(3.dp)
                                                    .size(13.dp)
                                            )
                                        }
                                    }
                                }

                                Column(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .fillMaxWidth()
                                        .padding(9.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    Color(if (isDark) skin.incomingBubbleDarkArgb else skin.incomingBubbleLightArgb)
                                                )
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    Color(if (isDark) skin.outgoingBubbleDarkArgb else skin.outgoingBubbleLightArgb)
                                                )
                                        )
                                    }
                                    Text(
                                        text = skin.name,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = skin.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White.copy(alpha = 0.82f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Surface(
                                        color = Color.White.copy(alpha = 0.18f),
                                        shape = RoundedCornerShape(999.dp)
                                    ) {
                                        Text(
                                            text = if (isActiveForChat) "Active" else if (isCached) "Cached" else skin.licenseLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 5. Dim / Contrast Scrim Slider
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Dim / Contrast Scrim: ${(draftScrimAlpha * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Slider(
                        value = draftScrimAlpha,
                        onValueChange = { draftScrimAlpha = it.coerceIn(0.15f, 0.80f) },
                        valueRange = 0.15f..0.80f,
                        modifier = Modifier.testTag("chat_theme_scrim_slider")
                    )
                }

                // 6. Choose Photo or Import from URL for This Chat
                OutlinedButton(
                    onClick = { customPhotoLauncher.launch("image/*") },
                    enabled = downloadingSkinId == null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_theme_custom_photo_button")
                ) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Choose Photo for This Chat", maxLines = 1, softWrap = false)
                }

                OutlinedButton(
                    onClick = { showUrlGrabberDialog = true },
                    enabled = downloadingSkinId == null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_theme_url_grabber_button")
                ) {
                    Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Import from Image / Page URL", maxLines = 1, softWrap = false)
                }

                // 7. Primary Apply Button
                val isApplying = downloadingSkinId == previewSkin.id
                Button(
                    onClick = applyPreviewSkin,
                    enabled = !isApplying,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 46.dp)
                        .testTag("chat_theme_apply_button")
                ) {
                    if (isApplying) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Downloading & Applying…",
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Text(
                            text = "Apply to This Chat",
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // 8. Reset to Global Theme (visible only when a per-chat override is active)
                if (hasOverride) {
                    OutlinedButton(
                        onClick = onResetToGlobalTheme,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_theme_reset_global_button")
                    ) {
                        Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Use Global Theme", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }

    if (showUrlGrabberDialog) {
        WallpaperUrlGrabberDialog(
            targetLabel = "For $contactTitle",
            storageKey = "custom_chat_$conversationId",
            onWallpaperImported = { file, _ ->
                showUrlGrabberDialog = false
                onApplyChatTheme(
                    VelaSkinCatalog.CUSTOM_PHOTO_SKIN_ID,
                    VelaSkinCatalog.customPhotoSkin.defaultScrimAlpha,
                    file.absolutePath
                )
            },
            onDismiss = { showUrlGrabberDialog = false }
        )
    }
}
