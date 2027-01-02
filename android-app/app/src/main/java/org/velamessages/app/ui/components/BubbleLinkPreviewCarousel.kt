package org.velamessages.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.velamessages.app.data.LinkMetadataFetcher
import org.velamessages.app.data.RichLinkPreview
import org.velamessages.app.data.extractGoogleMapsUrlDetails
import org.velamessages.app.data.isGoogleMapsUrl
import java.net.URI

private data class LinkCardPresentation(
    val host: String,
    val fallbackTitle: String,
    val fallbackSubtitle: String?,
    val isMaps: Boolean,
    val icon: ImageVector,
    val accentColors: List<Color>
)

private fun linkPresentationFor(url: String): LinkCardPresentation {
    val trimmed = url.trim()
    val host = runCatching { URI(trimmed).host?.removePrefix("www.")?.lowercase() }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: trimmed
    val isMaps = isGoogleMapsUrl(trimmed) || host.contains("maps.apple.") || host.contains("waze.com")
    return when {
        isMaps -> {
            val details = extractGoogleMapsUrlDetails(trimmed)
            LinkCardPresentation(
                host = if (isGoogleMapsUrl(trimmed)) "Google Maps" else host,
                fallbackTitle = details.placeName ?: details.address ?: "Google Maps Location",
                fallbackSubtitle = if (details.placeName != null) details.address else null,
                isMaps = true,
                icon = Icons.Default.Place,
                accentColors = listOf(Color(0xFF0F766E), Color(0xFF0369A1))
            )
        }
        host.contains("youtube.com") || host.contains("youtu.be") || host.contains("vimeo.com") ->
            LinkCardPresentation(
                host = host,
                fallbackTitle = "YouTube Video",
                fallbackSubtitle = null,
                isMaps = false,
                icon = Icons.Default.PlayCircle,
                accentColors = listOf(Color(0xFF991B1B), Color(0xFF7F1D1D))
            )
        else -> LinkCardPresentation(
            host = host,
            fallbackTitle = host.substringBefore('.').replaceFirstChar { it.uppercase() }.ifBlank { host },
            fallbackSubtitle = null,
            isMaps = false,
            icon = Icons.Default.Language,
            accentColors = listOf(Color(0xFF1E3A5F), Color(0xFF0C4A6E))
        )
    }
}

/**
 * Horizontal swipeable link preview carousel rendered cleanly underneath message bubbles
 * (matching the X.com-style horizontal media carousel for images & videos).
 *
 * - Single URL: renders one crisp card aligned with the sender's side.
 * - Multiple URLs: renders a snap-fling horizontal `LazyRow` with peek framing & `1 / N` pills.
 */
@Composable
fun BubbleLinkPreviewCarousel(
    messageId: String,
    urls: List<String>,
    isOutgoing: Boolean,
    allowRemotePreview: Boolean,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val cleanUrls = remember(urls) { urls.map { it.trim() }.filter { it.isNotBlank() }.distinct() }
    if (cleanUrls.isEmpty()) return

    val rowState = rememberLazyListState()
    val isSingle = cleanUrls.size == 1
    val cardWidth = if (isSingle) 304.dp else 276.dp

    LazyRow(
        state = rowState,
        flingBehavior = rememberSnapFlingBehavior(lazyListState = rowState),
        horizontalArrangement = if (isSingle) {
            if (isOutgoing) Arrangement.End else Arrangement.Start
        } else {
            Arrangement.spacedBy(10.dp)
        },
        contentPadding = if (isSingle) PaddingValues(0.dp) else PaddingValues(end = 16.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("link_preview_carousel_$messageId")
    ) {
        itemsIndexed(
            items = cleanUrls,
            key = { idx, url -> "${messageId}_link_${idx}_$url" }
        ) { index, url ->
            val presentation = remember(url) { linkPresentationFor(url) }
            var richPreview by remember(url, allowRemotePreview) {
                mutableStateOf<RichLinkPreview?>(null)
            }
            var heroBitmap by remember(url, allowRemotePreview) {
                mutableStateOf<ImageBitmap?>(null)
            }
            var isLoadingMeta by remember(url, allowRemotePreview) { mutableStateOf(false) }
            var isLoadingImage by remember(url, allowRemotePreview) { mutableStateOf(false) }

            LaunchedEffect(url, allowRemotePreview) {
                if (allowRemotePreview) {
                    isLoadingMeta = true
                    val fetched = LinkMetadataFetcher.fetchIfEnabled(url, true)
                    richPreview = fetched
                    isLoadingMeta = false
                    val imgUrl = fetched?.imageUrl
                    if (!imgUrl.isNullOrBlank()) {
                        isLoadingImage = true
                        heroBitmap = LinkMetadataFetcher.fetchPreviewImageBitmap(imgUrl)
                        isLoadingImage = false
                    }
                }
            }

            Surface(
                onClick = { onOpenUrl(url) },
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                tonalElevation = 3.dp,
                modifier = Modifier
                    .width(cardWidth)
                    .testTag("link_preview_card_${messageId}_$index")
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val bmp = heroBitmap
                    if (bmp != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(168.dp)
                        ) {
                            Image(
                                bitmap = bmp,
                                contentDescription = richPreview?.title ?: presentation.fallbackTitle,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("link_preview_hero_image_${messageId}_$index")
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                Color.Black.copy(alpha = 0.20f),
                                                Color.Transparent,
                                                Color.Black.copy(alpha = 0.62f)
                                            )
                                        )
                                    )
                            )
                            Surface(
                                color = Color.Black.copy(alpha = 0.68f),
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                ) {
                                    Icon(
                                        imageVector = presentation.icon,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = richPreview?.siteName?.takeIf { it.isNotBlank() } ?: presentation.host,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (!isSingle) {
                                Surface(
                                    color = Color.Black.copy(alpha = 0.68f),
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(10.dp)
                                ) {
                                    Text(
                                        text = "${index + 1} / ${cleanUrls.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(72.dp)
                                .background(Brush.horizontalGradient(presentation.accentColors))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    color = Color.White.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.size(42.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = presentation.icon,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = richPreview?.siteName?.takeIf { it.isNotBlank() } ?: presentation.host,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (isLoadingMeta || isLoadingImage) {
                                        Text(
                                            text = if (presentation.isMaps) "Loading place & photo…" else "Loading preview…",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White.copy(alpha = 0.82f),
                                            maxLines = 1
                                        )
                                    }
                                }
                                if (!isSingle) {
                                    Surface(
                                        color = Color.Black.copy(alpha = 0.34f),
                                        shape = RoundedCornerShape(999.dp)
                                    ) {
                                        Text(
                                            text = "${index + 1} / ${cleanUrls.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                            if (isLoadingMeta || isLoadingImage) {
                                LinearProgressIndicator(
                                    color = Color.White,
                                    trackColor = Color.White.copy(alpha = 0.25f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(2.dp)
                                        .align(Alignment.BottomCenter)
                                )
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        val title = richPreview?.title?.takeIf { it.isNotBlank() } ?: presentation.fallbackTitle
                        val subtitle = richPreview?.description?.takeIf { it.isNotBlank() }
                            ?: presentation.fallbackSubtitle
                            ?: if (isLoadingMeta && presentation.isMaps) "Loading place details…"
                            else url.trim().removePrefix("https://").removePrefix("http://")

                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("link_preview_title_${messageId}_$index")
                        )
                        if (presentation.isMaps) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Place,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .padding(top = 1.dp)
                                        .size(14.dp)
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("link_preview_subtitle_${messageId}_$index")
                                )
                            }
                        } else {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("link_preview_subtitle_${messageId}_$index")
                            )
                        }

                        Spacer(modifier = Modifier.height(1.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = runCatching { URI(url.trim()).host?.removePrefix("www.") }.getOrNull()
                                    ?.takeIf { it.isNotBlank() }
                                    ?: presentation.host,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.testTag("link_preview_action_${messageId}_$index")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = if (presentation.isMaps) "Open in Maps" else "Open link",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(12.dp)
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
