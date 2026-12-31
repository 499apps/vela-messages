package org.velamessages.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.velamessages.app.data.ChatSkinPack
import org.velamessages.app.data.ProceduralBackdropKind
import org.velamessages.app.data.ThreadCustomization
import org.velamessages.app.data.VelaSkinCatalog
import org.velamessages.app.platform.media.ThemeWallpaperRepository

/**
 * Resolves harmonized outgoing/incoming bubble colors for [skin] while always respecting
 * explicit per-contact [ThreadCustomization] overrides.
 */
fun resolveSkinBubbleColors(
    skin: ChatSkinPack,
    isDark: Boolean,
    customization: ThreadCustomization,
    defaultSurfaceVariant: Color
): Pair<Color, Color> {
    val hasActiveSkin = skin.id != VelaSkinCatalog.DEFAULT_SKIN_ID
    val outgoing = when {
        customization.bubbleOutgoingArgb != null -> Color(customization.bubbleOutgoingArgb)
        hasActiveSkin -> Color(if (isDark) skin.outgoingBubbleDarkArgb else skin.outgoingBubbleLightArgb)
        else -> if (isDark) Color(0xFF0369A1) else Color(0xFF0284C7)
    }
    val incoming = when {
        customization.bubbleIncomingArgb != null -> Color(customization.bubbleIncomingArgb)
        hasActiveSkin -> Color(if (isDark) skin.incomingBubbleDarkArgb else skin.incomingBubbleLightArgb)
            .copy(alpha = 0.92f)
        else -> defaultSurfaceVariant
    }
    return outgoing to incoming
}

/**
 * Tasteful, readability-first backdrop layer for chat threads and (optionally) the inbox list.
 * Renders cached on-demand WebP artwork, a custom device photo, or a 0 KB procedural Canvas theme
 * underneath a smooth atmospheric scrim.
 */
@Composable
fun ChatSkinBackdrop(
    skin: ChatSkinPack,
    scrimAlpha: Float,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    customWallpaperPath: String = "",
    extraFrostBoost: Float = 0f
) {
    if (skin.id == VelaSkinCatalog.DEFAULT_SKIN_ID && customWallpaperPath.isBlank()) {
        return
    }

    val context = LocalContext.current
    val cacheRevision by ThemeWallpaperRepository.cacheRevision.collectAsState()

    val cachedBitmap by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = skin.id,
        key2 = customWallpaperPath,
        key3 = cacheRevision
    ) {
        value = if (skin.isDownloadable || (skin.id == VelaSkinCatalog.CUSTOM_PHOTO_SKIN_ID && customWallpaperPath.isNotBlank())) {
            withContext(Dispatchers.IO) {
                ThemeWallpaperRepository.loadCachedBitmapSync(context, skin.id, customWallpaperPath)
            }
        } else {
            null
        }
    }

    val gradientColors = remember(skin.id, isDark) {
        if (isDark) {
            skin.previewGradientColors.map { Color(it) }
        } else {
            skin.previewGradientColors.map { c ->
                val base = Color(c)
                Color(
                    red = base.red * 0.35f + 0.65f,
                    green = base.green * 0.35f + 0.65f,
                    blue = base.blue * 0.35f + 0.65f,
                    alpha = 1f
                )
            }
        }
    }

    val clampedScrim = (scrimAlpha + extraFrostBoost).coerceIn(0.15f, 0.88f)
    val scrimBase = Color(if (isDark) skin.scrimDarkArgb else skin.scrimLightArgb)

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("chat_skin_backdrop")
    ) {
        val bmp = cachedBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("chat_skin_wallpaper_image")
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.linearGradient(colors = gradientColors))
                    .testTag("chat_skin_procedural_backdrop")
            ) {
                ProceduralBackdropOverlay(kind = skin.proceduralKind, isDark = isDark)
            }
        }

        // Smooth atmospheric scrim so bubbles & text always stay effortless to read
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            scrimBase.copy(alpha = (clampedScrim + 0.08f).coerceAtMost(0.92f)),
                            scrimBase.copy(alpha = clampedScrim),
                            scrimBase.copy(alpha = (clampedScrim + 0.14f).coerceAtMost(0.94f))
                        )
                    )
                )
        )
    }
}

@Composable
private fun ProceduralBackdropOverlay(
    kind: ProceduralBackdropKind,
    isDark: Boolean
) {
    if (kind == ProceduralBackdropKind.NONE) return

    Canvas(modifier = Modifier.fillMaxSize()) {
        when (kind) {
            ProceduralBackdropKind.AURORA_GLASS -> {
                val glow1 = if (isDark) Color(0xFF2DD4BF).copy(alpha = 0.22f) else Color(0xFF14B8A6).copy(alpha = 0.18f)
                val glow2 = if (isDark) Color(0xFF818CF8).copy(alpha = 0.20f) else Color(0xFF6366F1).copy(alpha = 0.14f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glow1, Color.Transparent),
                        center = Offset(size.width * 0.2f, size.height * 0.25f),
                        radius = size.maxDimension * 0.55f
                    ),
                    center = Offset(size.width * 0.2f, size.height * 0.25f),
                    radius = size.maxDimension * 0.55f
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glow2, Color.Transparent),
                        center = Offset(size.width * 0.85f, size.height * 0.72f),
                        radius = size.maxDimension * 0.52f
                    ),
                    center = Offset(size.width * 0.85f, size.height * 0.72f),
                    radius = size.maxDimension * 0.52f
                )
            }
            ProceduralBackdropKind.STARFIELD -> {
                val starColor = if (isDark) Color.White else Color(0xFF1E3A8A)
                for (i in 0 until 42) {
                    val fx = ((i * 73 + 17) % 100) / 100f
                    val fy = ((i * 41 + 29) % 100) / 100f
                    val alpha = if (i % 5 == 0) 0.42f else if (i % 3 == 0) 0.26f else 0.14f
                    val radius = if (i % 7 == 0) 2.2f else 1.2f
                    drawCircle(
                        color = starColor.copy(alpha = if (isDark) alpha else alpha * 0.45f),
                        radius = radius,
                        center = Offset(size.width * fx, size.height * fy)
                    )
                }
            }
            ProceduralBackdropKind.WARM_LINEN -> {
                val stroke = if (isDark) Color(0xFFE7E0D0).copy(alpha = 0.055f) else Color(0xFF5C5346).copy(alpha = 0.06f)
                val step = 18f
                var y = 0f
                while (y < size.height) {
                    drawLine(stroke, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    y += step
                }
                var x = 0f
                while (x < size.width) {
                    drawLine(stroke, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                    x += step
                }
            }
            ProceduralBackdropKind.NONE -> Unit
        }
    }
}
