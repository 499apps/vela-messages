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
    val cardWidth = if (isSingle) 272.dp else 242.dp

    LazyRow(
        state = rowState,
        flingBehavior = rememberSnapFlingBehavior(lazyListState = rowState),
        horizontalArrangement = if (isSingle) {
            if (isOutgoing) Arrangement.End else Arrangement.Start
        } else {
            Arrangement.spacedBy(8.dp)
        },
        contentPadding = if (isSingle) PaddingValues(0.dp) else PaddingValues(end = 12.dp),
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

            LaunchedEffect(url, allowRemotePreview) {
                if (allowRemotePreview) {
                    isLoadingMeta = true
                    val fetched = LinkMetadataFetcher.fetchIfEnabled(url, true)
                    richPreview = fetched
                    isLoadingMeta = false
                    val imgUrl = fetched?.imageUrl
                    if (!imgUrl.isNullOrBlank()) {
                        heroBitmap = LinkMetadataFetcher.fetchPreviewImageBitmap(imgUrl)
                    }
                }
            }

            Surface(
                onClick = { onOpenUrl(url) },
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                tonalElevation = 2.dp,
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
                                .height(118.dp)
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
                                                Color.Black.copy(alpha = 0.25f),
                                                Color.Transparent,
                                                Color.Black.copy(alpha = 0.58f)
                                            )
                                        )
                                    )
                            )
                            Surface(
                                color = Color.Black.copy(alpha = 0.62f),
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Icon(
                                        imageVector = presentation.icon,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = richPreview?.siteName?.takeIf { it.isNotBlank() } ?: presentation.host,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (!isSingle) {
                                Surface(
                                    color = Color.Black.copy(alpha = 0.65f),
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(8.dp)
                                ) {
                                    Text(
                                        text = "${index + 1} / ${cleanUrls.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(34.dp)
                                .background(Brush.horizontalGradient(presentation.accentColors))
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = presentation.icon,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = richPreview?.siteName?.takeIf { it.isNotBlank() } ?: presentation.host,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (!isSingle) {
                                    Surface(
                                        color = Color.Black.copy(alpha = 0.32f),
                                        shape = RoundedCornerShape(999.dp)
                                    ) {
                                        Text(
                                            text = "${index + 1} / ${cleanUrls.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        val title = richPreview?.title?.takeIf { it.isNotBlank() } ?: presentation.fallbackTitle
                        val subtitle = richPreview?.description?.takeIf { it.isNotBlank() }
                            ?: presentation.fallbackSubtitle
                            ?: if (isLoadingMeta && presentation.isMaps) "Loading place details…"
                            else url.trim().removePrefix("https://").removePrefix("http://")

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("link_preview_title_${messageId}_$index")
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = "Open link",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("link_preview_subtitle_${messageId}_$index")
                        )
                    }
                }
            }
        }
    }
}
