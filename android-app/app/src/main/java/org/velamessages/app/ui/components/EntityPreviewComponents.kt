package org.velamessages.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.view.Surface as AndroidSurface
import android.view.TextureView
import android.widget.ImageView
import java.io.File
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.Conversation
import org.velamessages.app.data.IndexBucket
import org.velamessages.app.data.IndexedEntity
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Locale
import kotlin.math.abs

// ============================================================================
// Pure Kotlin Parsing & Formatting Helpers (JVM unit-test safe)
// ============================================================================

data class AddressPreviewMeta(
    val headline: String,
    val subtitle: String,
    val isMapLink: Boolean
)

data class LinkPreviewMeta(
    val host: String,
    val pathLabel: String,
    val isSecure: Boolean,
    val badgeLetter: String,
    val accentColorArgb: Long
)

data class FileBadgeMeta(
    val extLabel: String,
    val categoryLabel: String,
    val accentColorArgb: Long
)

private val URL_QUERY_Q_REGEX = Regex("[?&](?:q|query|daddr|destination)=([^&#]+)", RegexOption.IGNORE_CASE)

private fun simpleUrlDecode(raw: String): String {
    val sb = StringBuilder(raw.length)
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        when {
            c == '+' -> sb.append(' ')
            c == '%' && i + 2 < raw.length -> {
                val hex = raw.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) {
                    sb.append(hex.toChar())
                    i += 2
                } else {
                    sb.append(c)
                }
            }
            else -> sb.append(c)
        }
        i++
    }
    return sb.toString()
}

fun extractAddressPreviewMeta(rawValue: String): AddressPreviewMeta {
    val trimmed = rawValue.trim()
    val lower = trimmed.lowercase(Locale.ROOT)
    val isMapUrl = lower.startsWith("http://") || lower.startsWith("https://") ||
        lower.startsWith("www.") || lower.contains("maps.google.") || lower.contains("maps.apple.") ||
        lower.contains("waze.com")

    if (isMapUrl) {
        val query = URL_QUERY_Q_REGEX.find(trimmed)?.groupValues?.get(1)
        val decoded = query?.let { simpleUrlDecode(it).trim() }.orEmpty()
        if (decoded.isNotEmpty()) {
            val parts = decoded.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val host = trimmed.removePrefix("https://").removePrefix("http://")
                .substringBefore('/').removePrefix("www.")
            return AddressPreviewMeta(
                headline = parts.firstOrNull() ?: decoded,
                subtitle = if (parts.size > 1) parts.drop(1).joinToString(", ") else "Map Pin · $host",
                isMapLink = true
            )
        }
        val host = trimmed.removePrefix("https://").removePrefix("http://")
            .substringBefore('/').removePrefix("www.")
        return AddressPreviewMeta(
            headline = "Pinned Location",
            subtitle = host.ifBlank { trimmed },
            isMapLink = true
        )
    }

    val parts = trimmed.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    return if (parts.size >= 2) {
        AddressPreviewMeta(
            headline = parts.first(),
            subtitle = parts.drop(1).joinToString(", "),
            isMapLink = false
        )
    } else {
        AddressPreviewMeta(
            headline = trimmed.ifBlank { "Address" },
            subtitle = "Street Address",
            isMapLink = false
        )
    }
}

fun extractLinkPreviewMeta(url: String): LinkPreviewMeta {
    val trimmed = url.trim()
    val isSecure = trimmed.lowercase(Locale.ROOT).startsWith("https://")
    val withoutScheme = trimmed
        .removePrefix("https://")
        .removePrefix("http://")
        .removePrefix("HTTPS://")
        .removePrefix("HTTP://")
    val host = withoutScheme.substringBefore('/').substringBefore('?').removePrefix("www.")
        .ifBlank { trimmed }
    val rawPath = withoutScheme.substringAfter('/', "").substringBefore('#')
    val cleanPath = when {
        rawPath.isBlank() -> host
        rawPath.startsWith("?q=") -> simpleUrlDecode(rawPath.removePrefix("?q=")).ifBlank { host }
        else -> {
            val pathOnly = rawPath.substringBefore('?')
            val queryOnly = rawPath.substringAfter('?', "")
            if (pathOnly.isBlank() && queryOnly.isNotBlank()) {
                simpleUrlDecode(queryOnly.substringAfter('=', queryOnly)).ifBlank { host }
            } else {
                pathOnly.split('/').filter { it.isNotBlank() }.joinToString(" / ") {
                    simpleUrlDecode(it).replace('-', ' ').replace('_', ' ')
                }.ifBlank { host }
            }
        }
    }
    val palette = listOf(
        0xFF8B5CF6L,
        0xFF0EA5E9L,
        0xFF10B981L,
        0xFFF59E0BL,
        0xFFEC4899L,
        0xFF3B82F6L
    )
    val accent = palette[abs(host.hashCode()) % palette.size]
    val letter = host.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "L"
    return LinkPreviewMeta(
        host = host,
        pathLabel = cleanPath,
        isSecure = isSecure,
        badgeLetter = letter,
        accentColorArgb = accent
    )
}

fun fileExtensionBadge(fileName: String, mimeType: String? = null): FileBadgeMeta {
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val mime = mimeType?.lowercase(Locale.ROOT).orEmpty()
    return when {
        ext == "pdf" || mime == "application/pdf" ->
            FileBadgeMeta("PDF", "PDF Document", 0xFFEF4444L)
        ext in setOf("xlsx", "xls", "csv") || mime.contains("spreadsheet") || mime == "text/csv" ->
            FileBadgeMeta(ext.ifBlank { "XLS" }.uppercase(Locale.ROOT), "Spreadsheet", 0xFF10B981L)
        ext in setOf("doc", "docx") || mime.contains("wordprocessing") || mime == "application/msword" ->
            FileBadgeMeta(ext.ifBlank { "DOC" }.uppercase(Locale.ROOT), "Document", 0xFF3B82F6L)
        ext in setOf("ppt", "pptx") || mime.contains("presentation") ->
            FileBadgeMeta(ext.ifBlank { "PPT" }.uppercase(Locale.ROOT), "Presentation", 0xFFF97316L)
        ext in setOf("zip", "rar", "7z", "tar", "gz") || mime.contains("zip") ->
            FileBadgeMeta(ext.ifBlank { "ZIP" }.uppercase(Locale.ROOT), "Archive", 0xFFF59E0BL)
        ext in setOf("txt", "md", "json", "ics", "log", "xml") || mime.startsWith("text/") ->
            FileBadgeMeta(ext.ifBlank { "TXT" }.uppercase(Locale.ROOT), "Text File", 0xFF6366F1L)
        else ->
            FileBadgeMeta(
                extLabel = ext.take(4).uppercase(Locale.ROOT).ifBlank { "FILE" },
                categoryLabel = "Attachment",
                accentColorArgb = 0xFF64748BL
            )
    }
}

fun formatByteSize(bytes: Long?): String {
    if (bytes == null || bytes <= 0L) return ""
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        else -> String.format(Locale.US, "%.1f MB", bytes.toDouble() / (1024.0 * 1024.0))
    }
}

fun isRealLocalUri(uriString: String?): Boolean {
    if (uriString.isNullOrBlank()) return false
    if (uriString.startsWith("content://media/vela/")) return false
    return uriString.startsWith("content://") || uriString.startsWith("file://")
}

private val PREVIEW_IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "gif", "heic", "heif")
private val PREVIEW_VIDEO_EXTS = setOf("mp4", "mov", "webm", "mkv", "3gp", "m4v", "avi")
private val PREVIEW_AUDIO_EXTS = setOf("mp3", "m4a", "ogg", "opus", "wav", "amr", "aac")

fun isGifAttachment(fileName: String, mimeType: String? = null, uri: String? = null): Boolean {
    val mime = mimeType?.lowercase(Locale.ROOT).orEmpty()
    if (mime == "image/gif") return true
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    if (ext == "gif") return true
    val uriPath = uri?.substringBefore('?')?.lowercase(Locale.ROOT).orEmpty()
    return uriPath.endsWith(".gif")
}

@Composable
fun AnimatedGifView(
    uriString: String?,
    contentDescription: String,
    contentScale: ContentScale = ContentScale.Crop,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val drawable by produceState<Drawable?>(initialValue = null, uriString) {
        if (!isRealLocalUri(uriString)) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching {
                    val uri = Uri.parse(uriString)
                    val source = if (uri.scheme.equals("file", ignoreCase = true) && !uri.path.isNullOrBlank()) {
                        ImageDecoder.createSource(File(uri.path!!))
                    } else {
                        ImageDecoder.createSource(context.contentResolver, uri)
                    }
                    ImageDecoder.decodeDrawable(source)
                }.getOrNull()
            } else {
                null
            }
        }
    }

    if (drawable != null) {
        DisposableEffect(drawable) {
            val anim = drawable as? Animatable
            anim?.start()
            onDispose {
                anim?.stop()
                drawable?.callback = null
            }
        }
        AndroidView(
            factory = { ctx ->
                ImageView(ctx).apply { adjustViewBounds = false }
            },
            update = { iv ->
                iv.scaleType = if (contentScale == ContentScale.Crop) {
                    ImageView.ScaleType.CENTER_CROP
                } else {
                    ImageView.ScaleType.FIT_CENTER
                }
                iv.contentDescription = contentDescription
                if (iv.drawable !== drawable) {
                    iv.setImageDrawable(drawable)
                }
                val anim = drawable as? Animatable
                if (anim != null && !anim.isRunning) {
                    anim.start()
                }
            },
            onRelease = { iv ->
                (iv.drawable as? Animatable)?.stop()
                iv.drawable?.callback = null
                iv.setImageDrawable(null)
            },
            modifier = modifier
        )
    } else {
        val fallbackBmp = rememberLocalImageBitmap(uriString, maxDimensionPx = 720)
        if (fallbackBmp != null) {
            Image(
                bitmap = fallbackBmp,
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = modifier
            )
        }
    }
}

fun isImageAttachment(fileName: String, mimeType: String?): Boolean {
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return mimeType?.lowercase(Locale.ROOT)?.startsWith("image/") == true || ext in PREVIEW_IMAGE_EXTS
}

fun isVideoAttachment(fileName: String, mimeType: String?): Boolean {
    if (isImageAttachment(fileName, mimeType)) return false
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return mimeType?.lowercase(Locale.ROOT)?.startsWith("video/") == true || ext in PREVIEW_VIDEO_EXTS
}

fun isAudioAttachment(fileName: String, mimeType: String?): Boolean {
    if (isImageAttachment(fileName, mimeType) || isVideoAttachment(fileName, mimeType)) return false
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return mimeType?.lowercase(Locale.ROOT)?.startsWith("audio/") == true || ext in PREVIEW_AUDIO_EXTS
}

fun formatDurationMs(durationMs: Long?): String {
    if (durationMs == null || durationMs <= 0L) return ""
    val totalSec = durationMs / 1000L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", mins, secs)
}

private class CachedMediaBitmap(val bitmap: ImageBitmap, val sizeKb: Int)

/**
 * Shared bounded LRU cache for decoded local images, video thumbnails, and PDF page-0 renders.
 * Sized dynamically to 1/8 of JVM maxMemory (clamped to 8 MB .. 32 MB).
 */
object MediaThumbnailCache {
    private val maxCacheKb: Int = (Runtime.getRuntime().maxMemory() / 1024L / 8L)
        .toInt()
        .coerceIn(8 * 1024, 32 * 1024)

    private val cache = object : LruCache<String, CachedMediaBitmap>(maxCacheKb) {
        override fun sizeOf(key: String, value: CachedMediaBitmap): Int = value.sizeKb.coerceAtLeast(1)
    }

    fun get(key: String): ImageBitmap? = cache.get(key)?.bitmap

    fun put(key: String, bitmap: ImageBitmap, byteCount: Int) {
        val kb = (byteCount / 1024).coerceAtLeast(1)
        if (kb > maxCacheKb / 4) return
        cache.put(key, CachedMediaBitmap(bitmap, kb))
    }

    fun sizeKb(): Int = cache.size()

    fun clear() {
        cache.evictAll()
    }
}

@Composable
fun rememberLocalVideoThumbnail(uriString: String?, maxDimensionPx: Int = 720): ImageBitmap? {
    val context = LocalContext.current
    val cacheKey = if (isRealLocalUri(uriString)) "vid|$uriString|$maxDimensionPx" else null
    val initial = remember(cacheKey) { cacheKey?.let { MediaThumbnailCache.get(it) } }
    val bitmap by produceState<ImageBitmap?>(initialValue = initial, uriString, maxDimensionPx) {
        if (!isRealLocalUri(uriString) || cacheKey == null) {
            value = null
            return@produceState
        }
        MediaThumbnailCache.get(cacheKey)?.let {
            value = it
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, Uri.parse(uriString))
                val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: return@withContext null
                val maxSide = maxOf(frame.width, frame.height)
                val scaled = if (maxSide > maxDimensionPx && maxSide > 0) {
                    val ratio = maxDimensionPx.toFloat() / maxSide.toFloat()
                    Bitmap.createScaledBitmap(
                        frame,
                        (frame.width * ratio).toInt().coerceAtLeast(1),
                        (frame.height * ratio).toInt().coerceAtLeast(1),
                        true
                    ).also {
                        if (it !== frame) frame.recycle()
                    }
                } else {
                    frame
                }
                val img = scaled.asImageBitmap()
                MediaThumbnailCache.put(cacheKey, img, scaled.byteCount)
                img
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
    }
    return bitmap
}

// ============================================================================
// Offline Local Media / PDF / Text Loaders (Pure Android SDK, zero network)
// ============================================================================

@Composable
fun rememberLocalImageBitmap(uriString: String?, maxDimensionPx: Int = 720): ImageBitmap? {
    val context = LocalContext.current
    val cacheKey = if (isRealLocalUri(uriString)) "img|$uriString|$maxDimensionPx" else null
    val initial = remember(cacheKey) { cacheKey?.let { MediaThumbnailCache.get(it) } }
    val bitmap by produceState<ImageBitmap?>(initialValue = initial, uriString, maxDimensionPx) {
        if (!isRealLocalUri(uriString) || cacheKey == null) {
            value = null
            return@produceState
        }
        MediaThumbnailCache.get(cacheKey)?.let {
            value = it
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(uriString)
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, boundsOpts)
                }
                val srcW = boundsOpts.outWidth
                val srcH = boundsOpts.outHeight
                if (srcW <= 0 || srcH <= 0) return@runCatching null

                var sample = 1
                while ((srcW / sample) > maxDimensionPx || (srcH / sample) > maxDimensionPx) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                } ?: return@runCatching null
                val img = decoded.asImageBitmap()
                MediaThumbnailCache.put(cacheKey, img, decoded.byteCount)
                img
            }.getOrNull()
        }
    }
    return bitmap
}

@Composable
fun rememberLocalPdfThumbnail(uriString: String?, maxWidthPx: Int = 640): ImageBitmap? {
    val context = LocalContext.current
    val cacheKey = if (isRealLocalUri(uriString)) "pdf|$uriString|$maxWidthPx" else null
    val initial = remember(cacheKey) { cacheKey?.let { MediaThumbnailCache.get(it) } }
    val bitmap by produceState<ImageBitmap?>(initialValue = initial, uriString, maxWidthPx) {
        if (!isRealLocalUri(uriString) || cacheKey == null) {
            value = null
            return@produceState
        }
        MediaThumbnailCache.get(cacheKey)?.let {
            value = it
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(uriString)
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        if (renderer.pageCount <= 0) return@runCatching null
                        renderer.openPage(0).use { page ->
                            val scale = maxWidthPx.toFloat() / page.width.coerceAtLeast(1).toFloat()
                            val w = maxWidthPx.coerceAtLeast(1)
                            val h = (page.height * scale).toInt().coerceAtLeast(1)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            AndroidCanvas(bmp).drawColor(AndroidColor.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val img = bmp.asImageBitmap()
                            MediaThumbnailCache.put(cacheKey, img, bmp.byteCount)
                            img
                        }
                    }
                }
            }.getOrNull()
        }
    }
    return bitmap
}

@Composable
fun rememberLocalTextSnippet(uriString: String?, mimeType: String?): String? {
    val context = LocalContext.current
    val isText = mimeType?.lowercase(Locale.ROOT)?.let {
        it.startsWith("text/") || it == "application/json" || it == "application/xml"
    } == true
    val snippet by produceState<String?>(initialValue = null, uriString, isText) {
        if (!isRealLocalUri(uriString) || !isText) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(uriString)
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8))
                    val lines = mutableListOf<String>()
                    var total = 0
                    while (lines.size < 6 && total < 320) {
                        val line = reader.readLine() ?: break
                        lines.add(line)
                        total += line.length
                    }
                    lines.joinToString("\n").take(320).ifBlank { null }
                }
            }.getOrNull()
        }
    }
    return snippet
}

// ============================================================================
// Rich Inline Card Preview Dispatcher
// ============================================================================

@Composable
fun EntityPreviewBanner(
    entity: IndexedEntity,
    folderPreviews: List<Conversation> = emptyList(),
    onQuickPreview: () -> Unit,
    onCopy: (String) -> Unit,
    modifier: Modifier = Modifier,
    compactTile: Boolean = false
) {
    when (entity.bucket) {
        IndexBucket.IMAGES -> PhotoPreviewBanner(
            fileName = entity.value,
            uri = entity.uri,
            byteSize = if (compactTile) null else entity.byteSize,
            width = if (compactTile) null else entity.width,
            height = if (compactTile) null else entity.height,
            heightDp = 168.dp,
            showPreviewPill = !compactTile,
            onClick = onQuickPreview,
            modifier = modifier,
            mimeType = entity.mimeType
        )
        IndexBucket.VIDEOS -> InlineVideoPlayerCard(
            fileName = entity.value,
            uri = entity.uri,
            byteSize = if (compactTile) null else entity.byteSize,
            durationMs = null,
            heightDp = 168.dp,
            showPreviewPill = !compactTile,
            onOpenFullscreen = onQuickPreview,
            autoPlay = false,
            initialMuted = true,
            modifier = modifier
        )
        IndexBucket.FILES -> FilePreviewBanner(
            fileName = entity.value,
            uri = entity.uri,
            mimeType = entity.mimeType,
            byteSize = entity.byteSize,
            snippet = entity.contextSnippet,
            onClick = onQuickPreview,
            modifier = modifier
        )
        IndexBucket.ADDRESSES -> AddressMapPreviewBanner(
            rawValue = entity.value,
            heightDp = 148.dp,
            onClick = onQuickPreview,
            modifier = modifier
        )
        IndexBucket.LINKS -> LinkPreviewBanner(
            url = entity.value,
            contextSnippet = entity.contextSnippet,
            onClick = onQuickPreview,
            modifier = modifier
        )
        IndexBucket.CODES -> CodePreviewBanner(
            code = entity.value,
            label = entity.displayLabel,
            sender = entity.conversationTitle,
            onCopy = { onCopy(entity.value) },
            modifier = modifier
        )
        IndexBucket.EMAILS -> EmailPreviewBanner(
            email = entity.value,
            sender = entity.conversationTitle,
            onClick = onQuickPreview,
            modifier = modifier
        )
        IndexBucket.PHONES -> PhonePreviewBanner(
            phone = entity.value,
            sender = entity.conversationTitle,
            onClick = onQuickPreview,
            modifier = modifier
        )
        IndexBucket.FOLDERS -> FolderPreviewBanner(
            folderName = entity.value,
            countLabel = entity.displayLabel,
            conversations = folderPreviews,
            onClick = onQuickPreview,
            modifier = modifier
        )
        IndexBucket.STARRED -> Surface(
            onClick = onQuickPreview,
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFFF59E0B).copy(alpha = 0.14f),
            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.35f)),
            modifier = modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Default.Star, contentDescription = null, tint = Color(0xFFF59E0B), modifier = Modifier.size(20.dp))
                Text(
                    text = entity.value,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        IndexBucket.NOTES -> Surface(
            onClick = onQuickPreview,
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFFD97706).copy(alpha = 0.14f),
            border = BorderStroke(1.dp, Color(0xFFD97706).copy(alpha = 0.35f)),
            modifier = modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Default.EditNote, contentDescription = null, tint = Color(0xFFD97706), modifier = Modifier.size(20.dp))
                Text(
                    text = entity.value,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        IndexBucket.CHATS, IndexBucket.SETTINGS -> Unit
    }
}

// ============================================================================
// 1. Photo Preview Banner (real local bitmap OR tailored Canvas artwork)
// ============================================================================

@Composable
private fun PhotoPreviewBanner(
    fileName: String,
    uri: String?,
    byteSize: Long?,
    width: Int?,
    height: Int?,
    heightDp: Dp,
    showPreviewPill: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    mimeType: String? = null
) {
    val isGif = remember(fileName, mimeType, uri) { isGifAttachment(fileName, mimeType, uri) }
    val realBitmap = if (isGif) null else rememberLocalImageBitmap(uri, maxDimensionPx = if (heightDp > 220.dp) 1280 else 720)
    val metaText = remember(width, height, byteSize) {
        buildList {
            if (width != null && height != null && width > 0 && height > 0) add("${width}×${height}")
            val sz = formatByteSize(byteSize)
            if (sz.isNotEmpty()) add(sz)
        }.joinToString(" · ")
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heightDp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF0F172A))
            .clickable(onClick = onClick)
    ) {
        if (isGif && isRealLocalUri(uri)) {
            AnimatedGifView(
                uriString = uri,
                contentDescription = fileName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else if (realBitmap != null) {
            Image(
                bitmap = realBitmap,
                contentDescription = fileName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            ProceduralPhotoArtwork(
                fileName = fileName,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (isGif) {
            Surface(
                color = Color.Black.copy(alpha = 0.72f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .testTag("gif_badge")
            ) {
                Text(
                    text = "GIF",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }

        if (showPreviewPill) {
            Surface(
                color = Color.Black.copy(alpha = 0.56f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Visibility,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = if (realBitmap != null) "Preview" else "Sample",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomStart)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
                    )
                )
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (metaText.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = metaText,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.85f),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun ProceduralPhotoArtwork(fileName: String, modifier: Modifier = Modifier) {
    val lower = fileName.lowercase(Locale.ROOT)
    when {
        lower.contains("ramen") || lower.contains("food") || lower.contains("noodle") -> {
            Canvas(modifier = modifier) {
                val w = size.width
                val h = size.height
                // Warm twilight ramen-shop backdrop
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color(0xFF2B1320), Color(0xFF5A251B), Color(0xFF1F1412))
                    )
                )
                // Soft glowing lantern bokeh orbs
                val bokeh = listOf(
                    Triple(0.16f, 0.24f, 0.14f) to Color(0xFFFFB74D),
                    Triple(0.32f, 0.18f, 0.09f) to Color(0xFFFF8A65),
                    Triple(0.76f, 0.22f, 0.16f) to Color(0xFFFF7043),
                    Triple(0.88f, 0.36f, 0.10f) to Color(0xFFFFD54F),
                    Triple(0.60f, 0.14f, 0.08f) to Color(0xFFFFAB91)
                )
                bokeh.forEach { (geom, col) ->
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(col.copy(alpha = 0.50f), Color.Transparent),
                            center = Offset(w * geom.first, h * geom.second),
                            radius = h * geom.third * 1.4f
                        ),
                        center = Offset(w * geom.first, h * geom.second),
                        radius = h * geom.third * 1.4f
                    )
                }
                // Wooden counter table
                drawRect(
                    color = Color(0xFF3E2723),
                    topLeft = Offset(0f, h * 0.60f),
                    size = Size(w, h * 0.40f)
                )
                // Ceramic ramen bowl
                val cx = w * 0.50f
                val cy = h * 0.66f
                drawOval(
                    color = Color(0xFF111111).copy(alpha = 0.45f),
                    topLeft = Offset(cx - h * 0.44f, cy - h * 0.06f),
                    size = Size(h * 0.88f, h * 0.38f)
                )
                drawOval(
                    color = Color(0xFF263238),
                    topLeft = Offset(cx - h * 0.42f, cy - h * 0.22f),
                    size = Size(h * 0.84f, h * 0.46f)
                )
                drawOval(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFFFB74D), Color(0xFFD86C24), Color(0xFF7B341E)),
                        center = Offset(cx, cy - h * 0.02f),
                        radius = h * 0.36f
                    ),
                    topLeft = Offset(cx - h * 0.36f, cy - h * 0.19f),
                    size = Size(h * 0.72f, h * 0.34f)
                )
                // Egg half + yolk
                drawOval(
                    color = Color(0xFFFFF8E1),
                    topLeft = Offset(cx + h * 0.08f, cy - h * 0.13f),
                    size = Size(h * 0.15f, h * 0.13f)
                )
                drawCircle(
                    color = Color(0xFFF57C00),
                    radius = h * 0.045f,
                    center = Offset(cx + h * 0.155f, cy - h * 0.065f)
                )
                // Nori sheet
                drawRect(
                    color = Color(0xFF1B3A26),
                    topLeft = Offset(cx - h * 0.26f, cy - h * 0.18f),
                    size = Size(h * 0.14f, h * 0.12f)
                )
                // Narutomaki garnish
                drawCircle(
                    color = Color(0xFFFFF3E0),
                    radius = h * 0.055f,
                    center = Offset(cx - h * 0.04f, cy - h * 0.02f)
                )
                drawCircle(
                    color = Color(0xFFEC407A),
                    radius = h * 0.028f,
                    center = Offset(cx - h * 0.04f, cy - h * 0.02f),
                    style = Stroke(width = 2.dp.toPx())
                )
                // Steam curls
                for (i in -1..1) {
                    val sx = cx + i * h * 0.14f
                    val path = Path().apply {
                        moveTo(sx, cy - h * 0.20f)
                        cubicTo(
                            sx - 10f, cy - h * 0.32f,
                            sx + 10f, cy - h * 0.40f,
                            sx - 4f, cy - h * 0.52f
                        )
                    }
                    drawPath(
                        path = path,
                        color = Color.White.copy(alpha = 0.30f),
                        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
        }
        lower.contains("pcb") || lower.contains("circuit") || lower.contains("board") -> {
            Canvas(modifier = modifier) {
                val w = size.width
                val h = size.height
                // Rich emerald solder-mask background
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFF064E3B), Color(0xFF065F46), Color(0xFF022C22))
                    )
                )
                // Copper/gold PCB traces
                val traceColor = Color(0xFFFCD34D).copy(alpha = 0.48f)
                for (i in 1..6) {
                    val y = h * (i / 7f)
                    drawLine(
                        color = traceColor,
                        start = Offset(0f, y),
                        end = Offset(w * 0.32f, y),
                        strokeWidth = 2.dp.toPx()
                    )
                    drawLine(
                        color = traceColor,
                        start = Offset(w * 0.32f, y),
                        end = Offset(w * 0.38f, y + if (i % 2 == 0) 14f else -14f),
                        strokeWidth = 2.dp.toPx()
                    )
                    drawLine(
                        color = traceColor,
                        start = Offset(w * 0.68f, y),
                        end = Offset(w, y),
                        strokeWidth = 2.dp.toPx()
                    )
                    // Vias
                    drawCircle(
                        color = Color(0xFFFBBF24),
                        radius = 3.5.dp.toPx(),
                        center = Offset(w * 0.24f, y)
                    )
                    drawCircle(
                        color = Color(0xFF022C22),
                        radius = 1.6.dp.toPx(),
                        center = Offset(w * 0.24f, y)
                    )
                }
                // Center QFN IC package
                val chipSize = minOf(w, h) * 0.48f
                val chipLeft = (w - chipSize) / 2f
                val chipTop = (h - chipSize) / 2f
                // Gold pins
                for (p in 0 until 7) {
                    val py = chipTop + 10f + p * ((chipSize - 20f) / 6f)
                    drawLine(
                        color = Color(0xFFFDE68A),
                        start = Offset(chipLeft - 14f, py),
                        end = Offset(chipLeft + 2f, py),
                        strokeWidth = 2.5.dp.toPx()
                    )
                    drawLine(
                        color = Color(0xFFFDE68A),
                        start = Offset(chipLeft + chipSize - 2f, py),
                        end = Offset(chipLeft + chipSize + 14f, py),
                        strokeWidth = 2.5.dp.toPx()
                    )
                }
                drawRoundRect(
                    color = Color(0xFF111827),
                    topLeft = Offset(chipLeft, chipTop),
                    size = Size(chipSize, chipSize),
                    cornerRadius = CornerRadius(8f, 8f)
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.28f),
                    topLeft = Offset(chipLeft, chipTop),
                    size = Size(chipSize, chipSize),
                    cornerRadius = CornerRadius(8f, 8f),
                    style = Stroke(width = 1.2.dp.toPx())
                )
                // Pin-1 dot
                drawCircle(
                    color = Color.White.copy(alpha = 0.7f),
                    radius = 3.dp.toPx(),
                    center = Offset(chipLeft + 10.dp.toPx(), chipTop + 10.dp.toPx())
                )
                // Silkscreen border ticks
                drawLine(
                    color = Color.White.copy(alpha = 0.45f),
                    start = Offset(w * 0.08f, h * 0.14f),
                    end = Offset(w * 0.18f, h * 0.14f),
                    strokeWidth = 1.5.dp.toPx()
                )
                drawCircle(
                    color = Color(0xFFFBBF24),
                    radius = 5.dp.toPx(),
                    center = Offset(w * 0.88f, h * 0.22f)
                )
                drawCircle(
                    color = Color(0xFF022C22),
                    radius = 2.2.dp.toPx(),
                    center = Offset(w * 0.88f, h * 0.22f)
                )
            }
        }
        else -> {
            Box(
                modifier = modifier.background(
                    Brush.linearGradient(
                        colors = listOf(Color(0xFF1E293B), Color(0xFF0F172A), Color(0xFF1E1B4B))
                    )
                ),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val m = 18.dp.toPx()
                    val stroke = Stroke(width = 1.5.dp.toPx())
                    val col = Color.White.copy(alpha = 0.18f)
                    // Subtle viewfinder corner brackets
                    val len = 18.dp.toPx()
                    drawLine(col, Offset(m, m), Offset(m + len, m), strokeWidth = stroke.width)
                    drawLine(col, Offset(m, m), Offset(m, m + len), strokeWidth = stroke.width)
                    drawLine(col, Offset(size.width - m, m), Offset(size.width - m - len, m), strokeWidth = stroke.width)
                    drawLine(col, Offset(size.width - m, m), Offset(size.width - m, m + len), strokeWidth = stroke.width)
                    drawLine(col, Offset(m, size.height - m), Offset(m + len, size.height - m), strokeWidth = stroke.width)
                    drawLine(col, Offset(m, size.height - m), Offset(m, size.height - m - len), strokeWidth = stroke.width)
                    drawLine(col, Offset(size.width - m, size.height - m), Offset(size.width - m - len, size.height - m), strokeWidth = stroke.width)
                    drawLine(col, Offset(size.width - m, size.height - m), Offset(size.width - m, size.height - m - len), strokeWidth = stroke.width)
                }
                Icon(
                    imageVector = Icons.Default.Image,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.45f),
                    modifier = Modifier.size(44.dp)
                )
            }
        }
    }
}

// ============================================================================
// 2. File / Document Preview Banner (real PdfRenderer / text OR sheet mock)
// ============================================================================

@Composable
private fun FilePreviewBanner(
    fileName: String,
    uri: String?,
    mimeType: String?,
    byteSize: Long?,
    snippet: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    thumbWidthDp: Dp = 86.dp,
    thumbHeightDp: Dp = 104.dp
) {
    val badge = remember(fileName, mimeType) { fileExtensionBadge(fileName, mimeType) }
    val badgeColor = Color(badge.accentColorArgb)
    val isPdf = badge.extLabel == "PDF"
    val pdfThumb = if (isPdf) rememberLocalPdfThumbnail(uri, maxWidthPx = 420) else null
    val textSnippet = rememberLocalTextSnippet(uri, mimeType)
    val sizeText = formatByteSize(byteSize)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left miniature page thumbnail
            Box(
                modifier = Modifier
                    .size(width = thumbWidthDp, height = thumbHeightDp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White),
                contentAlignment = Alignment.Center
            ) {
                when {
                    pdfThumb != null -> Image(
                        bitmap = pdfThumb,
                        contentDescription = "$fileName page 1",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    textSnippet != null -> Text(
                        text = textSnippet,
                        fontSize = 6.5.sp,
                        lineHeight = 8.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFF1F2937),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(6.dp)
                    )
                    else -> ProceduralDocumentSheet(
                        fileName = fileName,
                        badge = badge,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            // Right metadata column
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Surface(
                    color = badgeColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = "${badge.extLabel} · ${badge.categoryLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val metaLine = buildList {
                    if (sizeText.isNotEmpty()) add(sizeText)
                    if (!mimeType.isNullOrBlank()) add(mimeType.substringAfter('/'))
                }.joinToString(" · ")
                if (metaLine.isNotEmpty()) {
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                if (snippet.isNotBlank()) {
                    Text(
                        text = snippet,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun ProceduralDocumentSheet(
    fileName: String,
    badge: FileBadgeMeta,
    modifier: Modifier = Modifier
) {
    val lower = fileName.lowercase(Locale.ROOT)
    val accent = Color(badge.accentColorArgb)

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        when {
            lower.contains("schematic") -> {
                // Engineering blueprint sheet
                drawRect(color = Color(0xFF0F2B46))
                val grid = Color.White.copy(alpha = 0.14f)
                for (i in 1..6) {
                    drawLine(grid, Offset(w * i / 7f, 0f), Offset(w * i / 7f, h), strokeWidth = 0.8.dp.toPx())
                    drawLine(grid, Offset(0f, h * i / 7f), Offset(w, h * i / 7f), strokeWidth = 0.8.dp.toPx())
                }
                val ink = Color(0xFF7DD3FC)
                drawRect(ink, Offset(w * 0.22f, h * 0.26f), Size(w * 0.36f, h * 0.26f), style = Stroke(1.3.dp.toPx()))
                drawLine(ink, Offset(w * 0.08f, h * 0.34f), Offset(w * 0.22f, h * 0.34f), strokeWidth = 1.2.dp.toPx())
                drawLine(ink, Offset(w * 0.58f, h * 0.39f), Offset(w * 0.84f, h * 0.39f), strokeWidth = 1.2.dp.toPx())
                drawLine(ink, Offset(w * 0.84f, h * 0.39f), Offset(w * 0.84f, h * 0.68f), strokeWidth = 1.2.dp.toPx())
                drawCircle(ink, radius = 3.dp.toPx(), center = Offset(w * 0.58f, h * 0.39f))
                drawRect(
                    color = ink.copy(alpha = 0.65f),
                    topLeft = Offset(w * 0.52f, h * 0.74f),
                    size = Size(w * 0.40f, h * 0.18f),
                    style = Stroke(1.dp.toPx())
                )
            }
            badge.extLabel in setOf("XLSX", "XLS", "CSV") -> {
                drawRect(color = Color.White)
                // Emerald spreadsheet header
                drawRect(color = accent, topLeft = Offset.Zero, size = Size(w, h * 0.22f))
                val cellBorder = Color(0xFFD1D5DB)
                for (r in 1..5) {
                    val y = h * (0.22f + r * 0.13f)
                    if (r % 2 == 0) {
                        drawRect(color = Color(0xFFF0FDF4), topLeft = Offset(0f, y), size = Size(w, h * 0.13f))
                    }
                    drawLine(cellBorder, Offset(0f, y), Offset(w, y), strokeWidth = 0.8.dp.toPx())
                }
                for (c in 1..2) {
                    val x = w * (c / 3f)
                    drawLine(cellBorder, Offset(x, h * 0.22f), Offset(x, h), strokeWidth = 0.8.dp.toPx())
                }
            }
            badge.extLabel == "PDF" -> {
                drawRect(color = Color.White)
                // Top accent banner
                drawRect(color = accent, topLeft = Offset.Zero, size = Size(w, h * 0.16f))
                // Faux paragraph lines
                val lineCol = Color(0xFFCBD5E1)
                for (i in 0..5) {
                    val y = h * (0.26f + i * 0.085f)
                    val endX = if (i == 2 || i == 5) w * 0.64f else w * 0.86f
                    drawLine(
                        color = if (i == 0) Color(0xFF64748B) else lineCol,
                        start = Offset(w * 0.12f, y),
                        end = Offset(endX, y),
                        strokeWidth = if (i == 0) 3.dp.toPx() else 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
                // Signature block
                drawLine(
                    color = accent.copy(alpha = 0.65f),
                    start = Offset(w * 0.12f, h * 0.84f),
                    end = Offset(w * 0.56f, h * 0.84f),
                    strokeWidth = 1.6.dp.toPx()
                )
            }
            else -> {
                drawRect(color = Color(0xFFF8FAFC))
                val fold = 16.dp.toPx()
                val foldPath = Path().apply {
                    moveTo(w - fold, 0f)
                    lineTo(w, fold)
                    lineTo(w - fold, fold)
                    close()
                }
                drawPath(foldPath, color = accent.copy(alpha = 0.35f))
                for (i in 0..4) {
                    val y = h * (0.28f + i * 0.11f)
                    drawLine(
                        color = Color(0xFFCBD5E1),
                        start = Offset(w * 0.14f, y),
                        end = Offset(if (i == 4) w * 0.60f else w * 0.84f, y),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    }
}

// ============================================================================
// 3. Address / Offline Vector Mini-Map Preview Banner
// ============================================================================

@Composable
private fun AddressMapPreviewBanner(
    rawValue: String,
    heightDp: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val meta = remember(rawValue) { extractAddressPreviewMeta(rawValue) }
    val seed = remember(rawValue) { abs(rawValue.hashCode()) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heightDp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFFE9E6DF))
            .clickable(onClick = onClick)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Cartographic warm parchment land base
            drawRect(color = Color(0xFFECEAE3))

            // Deterministic park block
            val parkX = ((seed % 3) * 0.28f + 0.08f) * w
            val parkY = (((seed / 3) % 2) * 0.26f + 0.08f) * h
            drawRoundRect(
                color = Color(0xFFC8E6C9),
                topLeft = Offset(parkX, parkY),
                size = Size(w * 0.26f, h * 0.34f),
                cornerRadius = CornerRadius(10f, 10f)
            )

            // City blocks
            val blockCol = Color(0xFFDDD9CE)
            drawRect(blockCol, Offset(w * 0.04f, h * 0.10f), Size(w * 0.16f, h * 0.22f))
            drawRect(blockCol, Offset(w * 0.62f, h * 0.12f), Size(w * 0.28f, h * 0.24f))
            drawRect(blockCol, Offset(w * 0.42f, h * 0.48f), Size(w * 0.22f, h * 0.24f))
            drawRect(blockCol, Offset(w * 0.72f, h * 0.50f), Size(w * 0.20f, h * 0.22f))

            // Canal / river ribbon
            val riverPath = Path().apply {
                moveTo(0f, h * (0.72f - (seed % 5) * 0.03f))
                quadraticTo(w * 0.42f, h * 0.58f, w, h * (0.28f + (seed % 4) * 0.04f))
            }
            drawPath(
                path = riverPath,
                color = Color(0xFF93C5FD).copy(alpha = 0.75f),
                style = Stroke(width = 14.dp.toPx(), cap = StrokeCap.Round)
            )

            // Secondary grid streets
            val minorStreet = Color.White.copy(alpha = 0.85f)
            for (i in 1..4) {
                val x = w * (i / 5f) + ((seed % 7) - 3) * 4f
                drawLine(minorStreet, Offset(x, 0f), Offset(x + 12f, h), strokeWidth = 3.dp.toPx())
            }
            for (j in 1..3) {
                val y = h * (j / 4f) + ((seed % 5) - 2) * 3f
                drawLine(minorStreet, Offset(0f, y), Offset(w, y - 6f), strokeWidth = 3.dp.toPx())
            }

            // Arterial main avenues
            val majorStreet = Color(0xFFFEF08A)
            val centerOffset = ((seed % 11) - 5) * 2f
            drawLine(
                color = Color(0xFFD6D3C9),
                start = Offset(0f, h * 0.46f + centerOffset),
                end = Offset(w, h * 0.40f + centerOffset),
                strokeWidth = 9.dp.toPx()
            )
            drawLine(
                color = majorStreet,
                start = Offset(0f, h * 0.46f + centerOffset),
                end = Offset(w, h * 0.40f + centerOffset),
                strokeWidth = 6.dp.toPx()
            )
            drawLine(
                color = Color(0xFFD6D3C9),
                start = Offset(w * 0.50f + centerOffset, 0f),
                end = Offset(w * 0.46f + centerOffset, h),
                strokeWidth = 8.dp.toPx()
            )
            drawLine(
                color = Color.White,
                start = Offset(w * 0.50f + centerOffset, 0f),
                end = Offset(w * 0.46f + centerOffset, h),
                strokeWidth = 5.dp.toPx()
            )

            // Center coral-red location pin halo
            val pinCenter = Offset(w * 0.50f, h * 0.42f)
            drawCircle(
                color = Color(0xFFEF4444).copy(alpha = 0.22f),
                radius = 22.dp.toPx(),
                center = pinCenter
            )
            drawCircle(
                color = Color(0xFFEF4444).copy(alpha = 0.35f),
                radius = 12.dp.toPx(),
                center = pinCenter
            )
            drawCircle(
                color = Color(0xFFDC2626),
                radius = 7.dp.toPx(),
                center = pinCenter
            )
            drawCircle(
                color = Color.White,
                radius = 2.8.dp.toPx(),
                center = pinCenter
            )
        }

        // Top-right compass / map badge
        Surface(
            color = Color(0xFF0F172A).copy(alpha = 0.72f),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
        ) {
            Text(
                text = if (meta.isMapLink) "PIN" else "MAP",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }

        // Bottom frosted address pill
        Surface(
            color = Color(0xFF0E1117).copy(alpha = 0.88f),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFEF4444)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.LocationOn,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = meta.headline,
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = meta.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// ============================================================================
// 4. Link Rich Preview Banner
// ============================================================================

@Composable
private fun LinkPreviewBanner(
    url: String,
    contextSnippet: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val meta = remember(url) { extractLinkPreviewMeta(url) }
    val accent = Color(meta.accentColorArgb)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .height(92.dp)
                    .background(accent)
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(accent),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = meta.badgeLetter,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = if (meta.isSecure) Icons.Default.Lock else Icons.Default.Public,
                            contentDescription = null,
                            tint = if (meta.isSecure) Color(0xFF10B981) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = meta.host,
                            style = MaterialTheme.typography.labelMedium,
                            color = accent,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Text(
                    text = meta.pathLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (contextSnippet.isNotBlank()) {
                    Text(
                        text = contextSnippet,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// ============================================================================
// 5. Code / OTP & Barcode Preview Banner
// ============================================================================

@Composable
private fun CodePreviewBanner(
    code: String,
    label: String,
    sender: String,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isOtp = code.length in 4..8 && code.all(Char::isDigit)
    val accent = Color(0xFFEC4899)

    Surface(
        color = accent.copy(alpha = 0.12f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onCopy)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$sender · $label",
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    color = accent.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "Tap to copy",
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }

            if (isOtp) {
                val spaced = if (code.length == 6) {
                    "${code.substring(0, 3).toCharArray().joinToString(" ")}   ${code.substring(3).toCharArray().joinToString(" ")}"
                } else {
                    code.toCharArray().joinToString(" ")
                }
                Text(
                    text = spaced,
                    style = MaterialTheme.typography.headlineMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                // Deterministic clean barcode strip + bold tracking number
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.White)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    val bars = 36
                    val slotW = size.width / bars
                    val seed = abs(code.hashCode())
                    for (i in 0 until bars) {
                        val charByte = code[i % code.length].code
                        val thick = ((charByte + i * 7 + seed) % 3) != 0
                        if (thick) {
                            drawRect(
                                color = Color(0xFF111827),
                                topLeft = Offset(i * slotW, 0f),
                                size = Size((slotW * 0.65f).coerceAtLeast(1.5f), size.height)
                            )
                        }
                    }
                }
                Text(
                    text = code,
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

// ============================================================================
// 6. Email, Phone & Folder Preview Banners
// ============================================================================

@Composable
private fun EmailPreviewBanner(
    email: String,
    sender: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val domain = email.substringAfter('@', "")
    val accent = Color(0xFF3B82F6)
    Surface(
        color = accent.copy(alpha = 0.12f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(accent),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Email, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = email,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (domain.isNotEmpty()) "$sender · @$domain" else sender,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun PhonePreviewBanner(
    phone: String,
    sender: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(0xFF14B8A6)
    Surface(
        color = accent.copy(alpha = 0.12f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(accent),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Phone, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = phone,
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Shared by $sender",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun FolderPreviewBanner(
    folderName: String,
    countLabel: String,
    conversations: List<Conversation>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(0xFFF97316)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(accent.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Folder, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                }
                Text(
                    text = folderName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    color = accent.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = countLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }

            if (conversations.isEmpty()) {
                Text(
                    text = "No conversations in this folder yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                conversations.forEach { conv ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AvatarBadge(title = conv.title, seed = conv.id.hashCode(), size = 28.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = conv.title,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = conv.lastMessagePreview,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// 1b. In-App Miniaturized Inline Video Player (TextureView + MediaPlayer)
// ============================================================================

private fun computeVideoMatrix(
    viewWidth: Int,
    viewHeight: Int,
    videoWidth: Int,
    videoHeight: Int,
    centerCrop: Boolean
): Matrix {
    val matrix = Matrix()
    if (viewWidth <= 0 || viewHeight <= 0 || videoWidth <= 0 || videoHeight <= 0) return matrix
    val sx = viewWidth.toFloat() / videoWidth.toFloat()
    val sy = viewHeight.toFloat() / videoHeight.toFloat()
    val scale = if (centerCrop) maxOf(sx, sy) else minOf(sx, sy)
    val dx = (viewWidth - videoWidth * scale) / 2f
    val dy = (viewHeight - videoHeight * scale) / 2f
    matrix.setScale(scale, scale)
    matrix.postTranslate(dx, dy)
    return matrix
}

@Composable
private fun VideoTextureSurface(
    uri: String,
    isPlaying: Boolean,
    isMuted: Boolean,
    playbackSpeed: Float = 1f,
    centerCrop: Boolean = true,
    seekRequestMs: Long? = null,
    onSeekConsumed: (() -> Unit)? = null,
    onDurationReady: (Long) -> Unit = {},
    onPositionUpdate: (Long) -> Unit = {},
    onFirstFrameReady: () -> Unit = {},
    onError: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val playerRef = remember(uri) { mutableStateOf<MediaPlayer?>(null) }
    val surfaceRef = remember(uri) { mutableStateOf<AndroidSurface?>(null) }
    val latestIsPlaying = remember { mutableStateOf(isPlaying) }.apply { value = isPlaying }
    val latestIsMuted = remember { mutableStateOf(isMuted) }.apply { value = isMuted }
    val latestSpeed = remember { mutableFloatStateOf(playbackSpeed) }.apply { floatValue = playbackSpeed }
    val latestCenterCrop = remember { mutableStateOf(centerCrop) }.apply { value = centerCrop }

    DisposableEffect(uri) {
        onDispose {
            runCatching {
                playerRef.value?.let { mp ->
                    if (mp.isPlaying) mp.stop()
                    mp.release()
                }
            }
            playerRef.value = null
            runCatching { surfaceRef.value?.release() }
            surfaceRef.value = null
        }
    }

    LaunchedEffect(isPlaying, playerRef.value) {
        val mp = playerRef.value ?: return@LaunchedEffect
        runCatching {
            if (isPlaying && !mp.isPlaying) {
                mp.playbackParams = mp.playbackParams.setSpeed(latestSpeed.floatValue)
                mp.start()
            } else if (!isPlaying && mp.isPlaying) {
                mp.pause()
            }
        }
    }

    LaunchedEffect(isMuted, playerRef.value) {
        val mp = playerRef.value ?: return@LaunchedEffect
        val vol = if (isMuted) 0f else 1f
        runCatching { mp.setVolume(vol, vol) }
    }

    LaunchedEffect(playbackSpeed, isPlaying, playerRef.value) {
        val mp = playerRef.value ?: return@LaunchedEffect
        runCatching {
            if (isPlaying) {
                mp.playbackParams = mp.playbackParams.setSpeed(playbackSpeed)
            }
        }
    }

    LaunchedEffect(seekRequestMs, playerRef.value) {
        val target = seekRequestMs ?: return@LaunchedEffect
        val mp = playerRef.value
        if (mp != null) {
            runCatching { mp.seekTo(target.toInt().coerceIn(0, mp.duration.coerceAtLeast(0))) }
            onSeekConsumed?.invoke()
        }
    }

    LaunchedEffect(isPlaying, playerRef.value) {
        val mp = playerRef.value ?: return@LaunchedEffect
        while (isPlaying) {
            runCatching {
                if (mp.isPlaying) onPositionUpdate(mp.currentPosition.toLong().coerceAtLeast(0L))
            }
            delay(100L)
        }
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                isOpaque = false
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                        runCatching {
                            val androidSurface = AndroidSurface(st)
                            surfaceRef.value = androidSurface
                            val mp = MediaPlayer().apply {
                                setDataSource(ctx, Uri.parse(uri))
                                setSurface(androidSurface)
                                isLooping = true
                                val vol = if (latestIsMuted.value) 0f else 1f
                                setVolume(vol, vol)
                                setOnPreparedListener { readyMp ->
                                    onDurationReady(readyMp.duration.toLong().coerceAtLeast(1_000L))
                                    setTransform(
                                        computeVideoMatrix(
                                            width,
                                            height,
                                            readyMp.videoWidth,
                                            readyMp.videoHeight,
                                            latestCenterCrop.value
                                        )
                                    )
                                    if (latestIsPlaying.value) {
                                        runCatching {
                                            readyMp.playbackParams = readyMp.playbackParams.setSpeed(latestSpeed.floatValue)
                                            readyMp.start()
                                        }
                                    }
                                }
                                setOnInfoListener { _, what, _ ->
                                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                                        onFirstFrameReady()
                                    }
                                    false
                                }
                                setOnErrorListener { _, _, _ ->
                                    onError()
                                    true
                                }
                                prepareAsync()
                            }
                            playerRef.value = mp
                        }.onFailure {
                            onError()
                        }
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                        val mp = playerRef.value ?: return
                        runCatching {
                            setTransform(
                                computeVideoMatrix(
                                    width,
                                    height,
                                    mp.videoWidth,
                                    mp.videoHeight,
                                    latestCenterCrop.value
                                )
                            )
                        }
                    }

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        runCatching {
                            playerRef.value?.let { mp ->
                                if (mp.isPlaying) mp.stop()
                                mp.release()
                            }
                        }
                        playerRef.value = null
                        runCatching { surfaceRef.value?.release() }
                        surfaceRef.value = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                        onFirstFrameReady()
                    }
                }
            }
        },
        modifier = modifier
    )
}

@Composable
fun InlineVideoPlayerCard(
    fileName: String,
    uri: String?,
    byteSize: Long?,
    durationMs: Long?,
    heightDp: Dp,
    showPreviewPill: Boolean,
    onOpenFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
    autoPlay: Boolean = false,
    initialMuted: Boolean = true,
    isFocused: Boolean = true
) {
    val thumb = rememberLocalVideoThumbnail(uri, maxDimensionPx = if (heightDp > 220.dp) 1080 else 720)
    val isReal = remember(uri) { isRealLocalUri(uri) }
    var totalDurationMs by remember(uri, durationMs) {
        mutableLongStateOf((durationMs ?: 12_000L).coerceAtLeast(1_000L))
    }
    var positionMs by remember(uri) { mutableLongStateOf(0L) }
    var isPlaying by remember(uri) { mutableStateOf(autoPlay && isFocused) }
    var userPaused by remember(uri) { mutableStateOf(false) }
    var isMuted by remember(uri) { mutableStateOf(initialMuted) }
    var hasEverPlayed by remember(uri) { mutableStateOf(autoPlay && isFocused) }
    var hasRealFrame by remember(uri) { mutableStateOf(false) }
    var mediaError by remember(uri) { mutableStateOf(false) }

    LaunchedEffect(isFocused, autoPlay) {
        if (!isFocused) {
            isPlaying = false
        } else if (autoPlay && !userPaused) {
            isPlaying = true
            hasEverPlayed = true
        }
    }

    // Simulated smooth playback timer for demo/offline URIs or if MediaPlayer reports an error
    LaunchedEffect(isPlaying, isReal, mediaError, totalDurationMs) {
        if (isPlaying && (!isReal || mediaError)) {
            while (isPlaying) {
                delay(100L)
                val next = positionMs + 100L
                positionMs = if (next >= totalDurationMs) 0L else next
            }
        }
    }

    val progress = (positionMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
    val timeText = remember(positionMs, totalDurationMs, isPlaying, hasEverPlayed, byteSize) {
        if (hasEverPlayed || isPlaying) {
            val cur = formatDurationMs(positionMs).ifEmpty { "0:00" }
            val tot = formatDurationMs(totalDurationMs).ifEmpty { "0:12" }
            "$cur / $tot"
        } else {
            buildList {
                val dur = formatDurationMs(durationMs ?: totalDurationMs)
                if (dur.isNotEmpty()) add(dur)
                val sz = formatByteSize(byteSize)
                if (sz.isNotEmpty()) add(sz)
            }.joinToString(" · ")
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heightDp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF0A1422))
            .clickable {
                val next = !isPlaying
                isPlaying = next
                userPaused = !next
                if (next) hasEverPlayed = true
            }
    ) {
        // Base thumbnail or cinema artwork underneath TextureView (prevents black flash)
        if (!hasRealFrame) {
            if (thumb != null) {
                Image(
                    bitmap = thumb,
                    contentDescription = fileName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(Color(0xFF0F172A), Color(0xFF083344), Color(0xFF1E1B4B))
                        )
                    )
                    val barCol = Color.White.copy(alpha = 0.08f)
                    val sprocketW = 14.dp.toPx()
                    val sprocketH = 8.dp.toPx()
                    val gap = 24.dp.toPx()
                    var x = 10.dp.toPx()
                    while (x < w - 10.dp.toPx()) {
                        drawRoundRect(
                            color = barCol,
                            topLeft = Offset(x, 8.dp.toPx()),
                            size = Size(sprocketW, sprocketH),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                        )
                        drawRoundRect(
                            color = barCol,
                            topLeft = Offset(x, h - 16.dp.toPx()),
                            size = Size(sprocketW, sprocketH),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                        )
                        x += gap
                    }
                    // Animated subtle shimmer while playing demo video
                    val pulseShift = if (isPlaying) (progress - 0.5f) * w * 0.6f else 0f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0xFF06B6D4).copy(alpha = if (isPlaying) 0.36f else 0.24f), Color.Transparent),
                            center = Offset(w * 0.5f + pulseShift, h * 0.5f),
                            radius = minOf(w, h) * 0.72f
                        ),
                        radius = minOf(w, h) * 0.72f
                    )
                }
            }
        }

        // Real hardware TextureView inline player (only allocated when URI is real & active)
        if (isReal && !uri.isNullOrBlank() && !mediaError && (hasEverPlayed || isPlaying)) {
            VideoTextureSurface(
                uri = uri,
                isPlaying = isPlaying,
                isMuted = isMuted,
                centerCrop = true,
                onDurationReady = { totalDurationMs = it },
                onPositionUpdate = { positionMs = it },
                onFirstFrameReady = { hasRealFrame = true },
                onError = { mediaError = true },
                modifier = Modifier.fillMaxSize()
            )
        }

        // Top-left status pill
        if (showPreviewPill || isPlaying) {
            Surface(
                color = if (isPlaying) Color(0xFF0284C7).copy(alpha = 0.88f)
                else Color(0xFF06B6D4).copy(alpha = 0.85f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.Videocam,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = if (isPlaying) "PLAYING" else formatDurationMs(durationMs).ifEmpty { "VIDEO" },
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Center Play/Pause button (subtle translucent while playing, crisp when paused)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.Center)
                .size(46.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = if (isPlaying) 0.34f else 0.64f))
                .testTag("video_play_pause_button")
                .semantics {
                    contentDescription = if (isPlaying) "Pause video" else "Play video"
                }
                .clickable(role = Role.Button) {
                    val next = !isPlaying
                    isPlaying = next
                    userPaused = !next
                    if (next) hasEverPlayed = true
                }
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = null,
                tint = Color.White.copy(alpha = if (isPlaying) 0.85f else 1f),
                modifier = Modifier.size(26.dp)
            )
        }

        // Compact bottom metadata + inline Mute/Unmute + Expand Full-Screen controls + slim progress bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomStart)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f))
                    )
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = fileName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (timeText.isNotEmpty()) {
                        Text(
                            text = timeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.82f),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.56f))
                        .testTag("video_mute_button")
                        .semantics {
                            contentDescription = if (isMuted) "Unmute video" else "Mute video"
                        }
                        .clickable(role = Role.Button) { isMuted = !isMuted }
                ) {
                    Icon(
                        imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.56f))
                        .testTag("video_fullscreen_button")
                        .semantics {
                            contentDescription = "Open full-screen video player"
                        }
                        .clickable(role = Role.Button) { onOpenFullscreen() }
                ) {
                    Icon(
                        imageVector = Icons.Default.Fullscreen,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            // Slim 3dp live playback progress track across bottom edge
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(Color.White.copy(alpha = 0.20f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .height(3.dp)
                        .background(Color(0xFF38BDF8))
                )
            }
        }
    }
}

// ============================================================================
// Compact Inline Bubble Attachment Preview & X.com-Style Media Carousels
// ============================================================================

@Composable
private fun CarouselFileCard(
    fileName: String,
    mimeType: String?,
    byteSize: Long?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val badge = remember(fileName, mimeType) { fileExtensionBadge(fileName, mimeType) }
    val badgeColor = Color(badge.accentColorArgb)
    val sizeText = formatByteSize(byteSize)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 48.dp, height = 60.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White)
                ) {
                    ProceduralDocumentSheet(
                        fileName = fileName,
                        badge = badge,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Surface(
                    color = badgeColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = badge.extLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = listOf(badge.categoryLabel, sizeText).filter { it.isNotEmpty() }.joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun CarouselCounterPill(index: Int, total: Int, modifier: Modifier = Modifier) {
    Surface(
        color = Color.Black.copy(alpha = 0.62f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
        modifier = modifier
    ) {
        Text(
            text = "${index + 1} / $total",
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

/**
 * X.com-style horizontal swipeable carousel for message bubble attachments.
 * - Single attachment fills the bubble cleanly.
 * - 2+ attachments render side-by-side (`224.dp × 164.dp` cards) with a `"1 / N"` badge so the next
 *   item peeks on the right edge to invite horizontal swiping.
 */
@Composable
fun MediaCarouselRow(
    attachments: List<Attachment>,
    onAttachmentClick: (Attachment) -> Unit,
    modifier: Modifier = Modifier
) {
    if (attachments.isEmpty()) return
    if (attachments.size == 1) {
        AttachmentBubblePreview(
            attachment = attachments.first(),
            onClick = { onAttachmentClick(attachments.first()) },
            modifier = modifier
        )
        return
    }
    val rowState = rememberLazyListState()
    LazyRow(
        state = rowState,
        flingBehavior = rememberSnapFlingBehavior(lazyListState = rowState),
        modifier = modifier
            .fillMaxWidth()
            .testTag("media_carousel_row"),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        itemsIndexed(attachments, key = { idx, att -> "${att.id}_$idx" }) { idx, att ->
            val fileName = att.fileName?.takeIf { it.isNotBlank() }
                ?: att.localUri.substringAfterLast('/').ifBlank { "attachment" }
            val isImg = isImageAttachment(fileName, att.mimeType)
            val isVid = isVideoAttachment(fileName, att.mimeType)
            val isAud = isAudioAttachment(fileName, att.mimeType)

            Box(
                modifier = Modifier
                    .size(width = 232.dp, height = 176.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .testTag("carousel_item_$idx")
            ) {
                when {
                    isImg -> PhotoPreviewBanner(
                        fileName = fileName,
                        uri = att.localUri,
                        byteSize = att.byteSize,
                        width = att.width,
                        height = att.height,
                        heightDp = 176.dp,
                        showPreviewPill = false,
                        onClick = { onAttachmentClick(att) },
                        modifier = Modifier.fillMaxSize(),
                        mimeType = att.mimeType
                    )
                    isVid -> InlineVideoPlayerCard(
                        fileName = fileName,
                        uri = att.localUri,
                        byteSize = att.byteSize,
                        durationMs = att.durationMs,
                        heightDp = 176.dp,
                        showPreviewPill = false,
                        autoPlay = false,
                        initialMuted = true,
                        isFocused = (idx == rowState.firstVisibleItemIndex),
                        onOpenFullscreen = { onAttachmentClick(att) },
                        modifier = Modifier.fillMaxSize()
                    )
                    isAud -> AudioWaveformBubbleCard(
                        fileName = fileName,
                        uri = att.localUri,
                        durationMs = att.durationMs,
                        modifier = Modifier.fillMaxSize()
                    )
                    else -> CarouselFileCard(
                        fileName = fileName,
                        mimeType = att.mimeType,
                        byteSize = att.byteSize,
                        onClick = { onAttachmentClick(att) },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                CarouselCounterPill(
                    index = idx,
                    total = attachments.size,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                )
            }
        }
    }
}

/**
 * X.com-style horizontal swipeable carousel for filtered in-thread media views (`IMAGES`, `VIDEOS`, `FILES`).
 */
@Composable
fun EntityMediaCarouselRow(
    entities: List<IndexedEntity>,
    onEntityClick: (IndexedEntity) -> Unit,
    modifier: Modifier = Modifier,
    cardWidthDp: Dp = 264.dp,
    cardHeightDp: Dp = 200.dp,
    carouselTestTag: String = "entity_horizontal_gallery",
    itemTagPrefix: String = "gallery_item",
    onActiveIndexChanged: ((Int) -> Unit)? = null
) {
    if (entities.isEmpty()) return
    if (entities.size == 1) {
        LaunchedEffect(entities.first().id) {
            onActiveIndexChanged?.invoke(0)
        }
        val ent = entities.first()
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(cardHeightDp)
                .clip(RoundedCornerShape(14.dp))
                .testTag(carouselTestTag)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("${itemTagPrefix}_0")
            ) {
                when (ent.bucket) {
                    IndexBucket.IMAGES -> PhotoPreviewBanner(
                        fileName = ent.value,
                        uri = ent.uri,
                        byteSize = ent.byteSize,
                        width = ent.width,
                        height = ent.height,
                        heightDp = cardHeightDp,
                        showPreviewPill = false,
                        onClick = { onEntityClick(ent) },
                        modifier = Modifier.fillMaxSize(),
                        mimeType = ent.mimeType
                    )
                    IndexBucket.VIDEOS -> InlineVideoPlayerCard(
                        fileName = ent.value,
                        uri = ent.uri,
                        byteSize = ent.byteSize,
                        durationMs = null,
                        heightDp = cardHeightDp,
                        showPreviewPill = true,
                        autoPlay = true,
                        initialMuted = true,
                        isFocused = true,
                        onOpenFullscreen = { onEntityClick(ent) },
                        modifier = Modifier.fillMaxSize()
                    )
                    else -> CarouselFileCard(
                        fileName = ent.value,
                        mimeType = ent.mimeType,
                        byteSize = ent.byteSize,
                        onClick = { onEntityClick(ent) },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
        return
    }
    val rowState = rememberLazyListState()
    LaunchedEffect(rowState.firstVisibleItemIndex) {
        onActiveIndexChanged?.invoke(rowState.firstVisibleItemIndex)
    }
    LazyRow(
        state = rowState,
        flingBehavior = rememberSnapFlingBehavior(lazyListState = rowState),
        modifier = modifier
            .fillMaxWidth()
            .testTag(carouselTestTag),
        contentPadding = PaddingValues(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        itemsIndexed(entities, key = { idx, ent -> "${ent.id}_$idx" }) { idx, ent ->
            Box(
                modifier = Modifier
                    .size(width = cardWidthDp, height = cardHeightDp)
                    .clip(RoundedCornerShape(14.dp))
                    .testTag("${itemTagPrefix}_$idx")
            ) {
                when (ent.bucket) {
                    IndexBucket.IMAGES -> PhotoPreviewBanner(
                        fileName = ent.value,
                        uri = ent.uri,
                        byteSize = ent.byteSize,
                        width = ent.width,
                        height = ent.height,
                        heightDp = cardHeightDp,
                        showPreviewPill = false,
                        onClick = { onEntityClick(ent) },
                        modifier = Modifier.fillMaxSize(),
                        mimeType = ent.mimeType
                    )
                    IndexBucket.VIDEOS -> InlineVideoPlayerCard(
                        fileName = ent.value,
                        uri = ent.uri,
                        byteSize = ent.byteSize,
                        durationMs = null,
                        heightDp = cardHeightDp,
                        showPreviewPill = false,
                        autoPlay = true,
                        initialMuted = true,
                        isFocused = (idx == rowState.firstVisibleItemIndex),
                        onOpenFullscreen = { onEntityClick(ent) },
                        modifier = Modifier.fillMaxSize()
                    )
                    else -> CarouselFileCard(
                        fileName = ent.value,
                        mimeType = ent.mimeType,
                        byteSize = ent.byteSize,
                        onClick = { onEntityClick(ent) },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                CarouselCounterPill(
                    index = idx,
                    total = entities.size,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                )
            }
        }
    }
}

/**
 * Scrubbable voice-note / audio waveform bubble card with `1x / 1.5x / 2x` speed toggle.
 * Uses Android `MediaPlayer` for real local URIs and a deterministic local playback timer for demo URIs.
 */
@Composable
fun AudioWaveformBubbleCard(
    fileName: String,
    uri: String?,
    durationMs: Long?,
    modifier: Modifier = Modifier,
    accentColor: Color = Color(0xFF38BDF8),
    contentColor: Color = Color.White
) {
    val context = LocalContext.current
    val isReal = remember(uri) { isRealLocalUri(uri) }
    val totalMs = remember(durationMs) { (durationMs ?: 18_000L).coerceAtLeast(1_000L) }
    val barCount = 28
    val bars = remember(fileName) {
        val seed = abs(fileName.hashCode())
        List(barCount) { idx ->
            val v = ((seed + idx * 37 + (idx * idx) * 11) % 100) / 100f
            (0.24f + 0.72f * v).coerceIn(0.22f, 0.96f)
        }
    }

    var isPlaying by remember(uri) { mutableStateOf(false) }
    var progress by remember(uri) { mutableFloatStateOf(0f) }
    var speed by remember(uri) { mutableFloatStateOf(1f) }
    var actualDurationMs by remember(uri, totalMs) { mutableStateOf(totalMs) }

    val mediaPlayer = remember(uri, isReal) {
        if (!isReal || uri.isNullOrBlank()) null
        else runCatching {
            MediaPlayer().apply {
                setDataSource(context, Uri.parse(uri))
                prepare()
                actualDurationMs = duration.toLong().coerceAtLeast(1_000L)
                setOnCompletionListener {
                    isPlaying = false
                    progress = 0f
                }
            }
        }.getOrNull()
    }

    DisposableEffect(mediaPlayer) {
        onDispose {
            runCatching {
                if (mediaPlayer?.isPlaying == true) mediaPlayer.stop()
                mediaPlayer?.release()
            }
        }
    }

    LaunchedEffect(isPlaying, speed, mediaPlayer) {
        if (mediaPlayer != null) {
            runCatching {
                if (isPlaying) {
                    mediaPlayer.playbackParams = mediaPlayer.playbackParams.setSpeed(speed)
                    mediaPlayer.start()
                    while (isPlaying && mediaPlayer.isPlaying) {
                        val dur = mediaPlayer.duration.coerceAtLeast(1)
                        progress = (mediaPlayer.currentPosition.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                        delay(80L)
                    }
                } else if (mediaPlayer.isPlaying) {
                    mediaPlayer.pause()
                }
            }
        } else if (isPlaying) {
            while (isPlaying) {
                delay(80L)
                val next = progress + (80f * speed) / actualDurationMs.toFloat()
                if (next >= 1f) {
                    progress = 0f
                    isPlaying = false
                } else {
                    progress = next
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.24f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(accentColor)
                    .clickable(role = Role.Button) { isPlaying = !isPlaying }
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "Pause voice message" else "Play voice message",
                    tint = Color(0xFF06283D),
                    modifier = Modifier.size(22.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .pointerInput(actualDurationMs, mediaPlayer) {
                            detectTapGestures { offset ->
                                val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                progress = frac
                                if (mediaPlayer != null) {
                                    runCatching {
                                        mediaPlayer.seekTo((frac * mediaPlayer.duration).toInt())
                                    }
                                }
                            }
                        }
                ) {
                    val slotW = size.width / barCount.toFloat()
                    val barW = (slotW * 0.56f).coerceAtLeast(2.dp.toPx())
                    bars.forEachIndexed { idx, amp ->
                        val frac = idx.toFloat() / barCount.toFloat()
                        val barH = size.height * amp
                        val yTop = (size.height - barH) / 2f
                        val active = frac <= progress
                        drawRoundRect(
                            color = if (active) accentColor else contentColor.copy(alpha = 0.35f),
                            topLeft = Offset(idx * slotW + (slotW - barW) / 2f, yTop),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val curMs = (progress * actualDurationMs).toLong()
                    Text(
                        text = "${formatDurationMs(curMs).ifEmpty { "0:00" }} / ${formatDurationMs(actualDurationMs).ifEmpty { "0:01" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor.copy(alpha = 0.80f),
                        maxLines = 1,
                        softWrap = false
                    )
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .testTag("audio_speed_button")
                            .sizeIn(minWidth = 44.dp, minHeight = 30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(contentColor.copy(alpha = 0.16f))
                            .clickable(role = Role.Button) {
                                speed = when (speed) {
                                    1f -> 1.5f
                                    1.5f -> 2f
                                    else -> 1f
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        val speedLabel = when (speed) {
                            1.5f -> "1.5×"
                            2f -> "2×"
                            else -> "1×"
                        }
                        Text(
                            text = speedLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = contentColor,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AttachmentBubblePreview(
    attachment: Attachment,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fileName = attachment.fileName?.takeIf { it.isNotBlank() }
        ?: attachment.localUri.substringAfterLast('/').ifBlank { "attachment" }
    val isImage = isImageAttachment(fileName, attachment.mimeType)
    val isVideo = isVideoAttachment(fileName, attachment.mimeType)
    val isAudio = isAudioAttachment(fileName, attachment.mimeType)

    if (isImage) {
        PhotoPreviewBanner(
            fileName = fileName,
            uri = attachment.localUri,
            byteSize = attachment.byteSize,
            width = attachment.width,
            height = attachment.height,
            heightDp = 150.dp,
            showPreviewPill = false,
            onClick = onClick,
            modifier = modifier,
            mimeType = attachment.mimeType
        )
    } else if (isVideo) {
        InlineVideoPlayerCard(
            fileName = fileName,
            uri = attachment.localUri,
            byteSize = attachment.byteSize,
            durationMs = attachment.durationMs,
            heightDp = 176.dp,
            showPreviewPill = true,
            autoPlay = false,
            initialMuted = true,
            onOpenFullscreen = onClick,
            modifier = modifier
        )
    } else if (isAudio) {
        AudioWaveformBubbleCard(
            fileName = fileName,
            uri = attachment.localUri,
            durationMs = attachment.durationMs,
            modifier = modifier
        )
    } else {
        val badge = remember(fileName, attachment.mimeType) { fileExtensionBadge(fileName, attachment.mimeType) }
        val badgeColor = Color(badge.accentColorArgb)
        val sizeStr = formatByteSize(attachment.byteSize)
        Surface(
            color = Color.Black.copy(alpha = 0.22f),
            shape = RoundedCornerShape(10.dp),
            modifier = modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(badgeColor.copy(alpha = 0.25f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.InsertDriveFile,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = fileName,
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = listOf(badge.extLabel, sizeStr).filter { it.isNotEmpty() }.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

// ============================================================================
// Interactive Full-View Quick Preview Modal
// ============================================================================

@Composable
fun EntityQuickPreviewModal(
    entity: IndexedEntity?,
    folderPreviews: List<Conversation> = emptyList(),
    onDismiss: () -> Unit,
    onCopy: (String) -> Unit,
    onOpenInChat: (String) -> Unit,
    onExternalAction: (IndexedEntity) -> Unit
) {
    var fullScreenZoomOpen by remember(entity?.id) { mutableStateOf(false) }
    var fullScreenVideoOpen by remember(entity?.id) { mutableStateOf(false) }

    BackHandler(enabled = entity != null || fullScreenZoomOpen || fullScreenVideoOpen) {
        when {
            fullScreenVideoOpen -> fullScreenVideoOpen = false
            fullScreenZoomOpen -> fullScreenZoomOpen = false
            else -> onDismiss()
        }
    }

    AnimatedVisibility(
        visible = entity != null && !fullScreenZoomOpen && !fullScreenVideoOpen,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.74f))
                .semantics { contentDescription = "Close preview" }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        )
    }

    AnimatedVisibility(
        visible = entity != null && !fullScreenZoomOpen && !fullScreenVideoOpen,
        enter = fadeIn() + scaleIn(initialScale = 0.92f),
        exit = fadeOut() + scaleOut(targetScale = 0.92f),
        modifier = Modifier.fillMaxSize()
    ) {
        if (entity != null) {
            val copyLabel = when (entity.bucket) {
                IndexBucket.IMAGES, IndexBucket.VIDEOS, IndexBucket.FILES -> "Copy File Name"
                IndexBucket.ADDRESSES -> "Copy Address"
                IndexBucket.LINKS -> "Copy Link"
                IndexBucket.CODES -> "Copy Code"
                IndexBucket.EMAILS -> "Copy Email"
                IndexBucket.PHONES -> "Copy Number"
                IndexBucket.FOLDERS -> "Copy Folder Name"
                IndexBucket.STARRED -> "Copy Message"
                IndexBucket.NOTES -> "Copy Note"
                IndexBucket.CHATS, IndexBucket.SETTINGS -> "Copy Value"
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 10.dp,
                    shadowElevation = 16.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 640.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // 1. Fixed Header
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = entity.bucket.icon(),
                                    contentDescription = null,
                                    tint = entity.bucket.orbColor(),
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "${entity.bucket.label} Preview",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Default.Close, contentDescription = "Close preview")
                            }
                        }

                        // 2. Scrollable Body (keeps action buttons permanently visible below!)
                        Column(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            when (entity.bucket) {
                                IndexBucket.IMAGES -> PhotoPreviewBanner(
                                    fileName = entity.value,
                                    uri = entity.uri,
                                    byteSize = entity.byteSize,
                                    width = entity.width,
                                    height = entity.height,
                                    heightDp = 210.dp,
                                    showPreviewPill = true,
                                    onClick = { fullScreenZoomOpen = true },
                                    mimeType = entity.mimeType
                                )
                                IndexBucket.VIDEOS -> InlineVideoPlayerCard(
                                    fileName = entity.value,
                                    uri = entity.uri,
                                    byteSize = entity.byteSize,
                                    durationMs = null,
                                    heightDp = 224.dp,
                                    showPreviewPill = true,
                                    autoPlay = true,
                                    initialMuted = false,
                                    onOpenFullscreen = { fullScreenVideoOpen = true }
                                )
                                IndexBucket.FILES -> FilePreviewBanner(
                                    fileName = entity.value,
                                    uri = entity.uri,
                                    mimeType = entity.mimeType,
                                    byteSize = entity.byteSize,
                                    snippet = "",
                                    onClick = {},
                                    thumbWidthDp = 104.dp,
                                    thumbHeightDp = 136.dp
                                )
                                IndexBucket.ADDRESSES -> AddressMapPreviewBanner(
                                    rawValue = entity.value,
                                    heightDp = 190.dp,
                                    onClick = { onExternalAction(entity) }
                                )
                                IndexBucket.LINKS -> LinkPreviewBanner(
                                    url = entity.value,
                                    contextSnippet = entity.contextSnippet,
                                    onClick = { onExternalAction(entity) }
                                )
                                IndexBucket.CODES -> CodePreviewBanner(
                                    code = entity.value,
                                    label = entity.displayLabel,
                                    sender = entity.conversationTitle,
                                    onCopy = { onCopy(entity.value) }
                                )
                                IndexBucket.EMAILS -> EmailPreviewBanner(
                                    email = entity.value,
                                    sender = entity.conversationTitle,
                                    onClick = { onExternalAction(entity) }
                                )
                                IndexBucket.PHONES -> PhonePreviewBanner(
                                    phone = entity.value,
                                    sender = entity.conversationTitle,
                                    onClick = { onExternalAction(entity) }
                                )
                                IndexBucket.FOLDERS -> FolderPreviewBanner(
                                    folderName = entity.value,
                                    countLabel = entity.displayLabel,
                                    conversations = folderPreviews,
                                    onClick = { onOpenInChat(entity.conversationId) }
                                )
                                IndexBucket.STARRED -> Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFFF59E0B).copy(alpha = 0.14f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = entity.value,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                                IndexBucket.NOTES -> Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFFD97706).copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, Color(0xFFD97706).copy(alpha = 0.35f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.EditNote,
                                            contentDescription = null,
                                            tint = Color(0xFFD97706),
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = entity.value,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                IndexBucket.CHATS, IndexBucket.SETTINGS -> Unit
                            }

                            if (entity.bucket == IndexBucket.IMAGES) {
                                Text(
                                    text = "Tap photo to zoom & rotate full screen",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else if (entity.bucket == IndexBucket.VIDEOS) {
                                Text(
                                    text = "Tap video to play/pause · Tap expand for full-screen controls",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = entity.value,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val detailParts = buildList {
                                    add(entity.conversationTitle)
                                    add(formatExactDateTime(entity.timestampMs))
                                    val sz = formatByteSize(entity.byteSize)
                                    if (sz.isNotEmpty()) add(sz)
                                    if (entity.width != null && entity.height != null) {
                                        add("${entity.width}×${entity.height}")
                                    }
                                }
                                Text(
                                    text = detailParts.joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (entity.contextSnippet.isNotBlank()) {
                                    Text(
                                        text = entity.contextSnippet,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        // 3. Fixed Bottom Action Bar (never clipped off-screen!)
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            when (entity.bucket) {
                                IndexBucket.IMAGES -> {
                                    Button(onClick = { fullScreenZoomOpen = true }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.Default.Visibility, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Full Screen Viewer", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                IndexBucket.ADDRESSES -> {
                                    Button(onClick = { onExternalAction(entity) }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Open in Maps", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                IndexBucket.LINKS -> {
                                    Button(onClick = { onExternalAction(entity) }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Open Link", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                IndexBucket.EMAILS -> {
                                    Button(onClick = { onExternalAction(entity) }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Compose Email", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                IndexBucket.PHONES -> {
                                    Button(onClick = { onExternalAction(entity) }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Call Number", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                IndexBucket.VIDEOS -> {
                                    Button(onClick = { fullScreenVideoOpen = true }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Full Screen Player", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                IndexBucket.FILES -> {
                                    if (isRealLocalUri(entity.uri)) {
                                        Button(onClick = { onExternalAction(entity) }, modifier = Modifier.fillMaxWidth()) {
                                            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text("Open External App", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                                else -> Unit
                            }

                            OutlinedButton(
                                onClick = { onCopy(entity.value) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(copyLabel, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }

                            if (entity.conversationId.isNotBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        onDismiss()
                                        onOpenInChat(entity.conversationId)
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = if (entity.bucket == IndexBucket.FOLDERS) "Open Folder" else "Open in Conversation",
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
    }

    // True-black 1-tap full-screen pinch-zoom lightbox (double-tap toggles 1x <-> 2.5x)
    AnimatedVisibility(
        visible = entity != null && fullScreenZoomOpen && entity.bucket == IndexBucket.IMAGES,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.fillMaxSize()
    ) {
        if (entity != null) {
            var scale by remember { mutableFloatStateOf(1f) }
            var rotationDeg by remember { mutableFloatStateOf(0f) }
            var offsetX by remember { mutableFloatStateOf(0f) }
            var offsetY by remember { mutableFloatStateOf(0f) }
            val realBmp = rememberLocalImageBitmap(entity.uri, maxDimensionPx = 1600)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (scale > 1.2f) {
                                    scale = 1f
                                    offsetX = 0f
                                    offsetY = 0f
                                } else {
                                    scale = 2.5f
                                }
                            }
                        )
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (scale * zoom).coerceIn(1f, 4f)
                            scale = nextScale
                            if (nextScale > 1f) {
                                val maxX = (size.width * (nextScale - 1f)) / 2f
                                val maxY = (size.height * (nextScale - 1f)) / 2f
                                offsetX = (offsetX + pan.x).coerceIn(-maxX, maxX)
                                offsetY = (offsetY + pan.y).coerceIn(-maxY, maxY)
                            } else {
                                offsetX = 0f
                                offsetY = 0f
                            }
                        }
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            rotationZ = rotationDeg
                            translationX = offsetX
                            translationY = offsetY
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (isGifAttachment(entity.value, entity.mimeType, entity.uri) && isRealLocalUri(entity.uri)) {
                        AnimatedGifView(
                            uriString = entity.uri,
                            contentDescription = entity.value,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else if (realBmp != null) {
                        Image(
                            bitmap = realBmp,
                            contentDescription = entity.value,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        ProceduralPhotoArtwork(
                            fileName = entity.value,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(360.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 40.dp, end = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (scale > 1.05f) {
                        Surface(
                            onClick = {
                                scale = 1f
                                offsetX = 0f
                                offsetY = 0f
                            },
                            color = Color.Black.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Text(
                                text = "Reset",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = { rotationDeg = (rotationDeg + 90f) % 360f },
                        modifier = Modifier
                            .testTag("fullscreen_image_rotate_button")
                            .background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = "Rotate photo", tint = Color.White)
                    }
                    IconButton(
                        onClick = { fullScreenZoomOpen = false },
                        modifier = Modifier.background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close full-screen photo", tint = Color.White)
                    }
                }

                Surface(
                    color = Color.Black.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 36.dp)
                ) {
                    Text(
                        text = if (scale > 1.05f) "${String.format(Locale.US, "%.1f", scale)}× · Double-tap to reset"
                        else "${entity.value} · Pinch, double-tap or rotate",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }

    // True-black full-screen in-app video player (no external app prompts!)
    AnimatedVisibility(
        visible = entity != null && fullScreenVideoOpen && entity.bucket == IndexBucket.VIDEOS,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.fillMaxSize()
    ) {
        if (entity != null) {
            val isReal = remember(entity.uri) { isRealLocalUri(entity.uri) }
            val thumb = rememberLocalVideoThumbnail(entity.uri, maxDimensionPx = 1280)
            var isPlaying by remember(entity.id) { mutableStateOf(true) }
            var isMuted by remember(entity.id) { mutableStateOf(false) }
            var speed by remember(entity.id) { mutableFloatStateOf(1f) }
            var totalDurationMs by remember(entity.id) { mutableLongStateOf(12_000L) }
            var positionMs by remember(entity.id) { mutableLongStateOf(0L) }
            var seekRequestMs by remember(entity.id) { mutableStateOf<Long?>(null) }
            var hasRealFrame by remember(entity.id) { mutableStateOf(false) }
            var mediaError by remember(entity.id) { mutableStateOf(false) }

            LaunchedEffect(isPlaying, isReal, mediaError, speed, totalDurationMs) {
                if (isPlaying && (!isReal || mediaError)) {
                    while (isPlaying) {
                        delay(100L)
                        val next = positionMs + (100f * speed).toLong()
                        positionMs = if (next >= totalDurationMs) 0L else next
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .testTag("fullscreen_video_player")
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { isPlaying = !isPlaying }
            ) {
                if (!hasRealFrame && thumb != null) {
                    Image(
                        bitmap = thumb,
                        contentDescription = entity.value,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                if (isReal && !entity.uri.isNullOrBlank() && !mediaError) {
                    VideoTextureSurface(
                        uri = entity.uri,
                        isPlaying = isPlaying,
                        isMuted = isMuted,
                        playbackSpeed = speed,
                        centerCrop = false,
                        seekRequestMs = seekRequestMs,
                        onSeekConsumed = { seekRequestMs = null },
                        onDurationReady = { totalDurationMs = it },
                        onPositionUpdate = { positionMs = it },
                        onFirstFrameReady = { hasRealFrame = true },
                        onError = { mediaError = true },
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (!hasRealFrame && thumb == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(Color(0xFF0F172A), Color(0xFF083344), Color(0xFF1E1B4B))
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.25f),
                            modifier = Modifier.size(96.dp)
                        )
                    }
                }

                // Top Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)))
                        .padding(start = 16.dp, end = 12.dp, top = 40.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = entity.value,
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { fullScreenVideoOpen = false }) {
                        Icon(Icons.Default.Close, contentDescription = "Close full-screen video", tint = Color.White)
                    }
                }

                // Bottom Playback HUD
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f))))
                        .padding(horizontal = 16.dp, vertical = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val progress = (positionMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
                    Slider(
                        value = progress,
                        onValueChange = { frac ->
                            val target = (frac * totalDurationMs).toLong().coerceIn(0L, totalDurationMs)
                            positionMs = target
                            seekRequestMs = target
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF38BDF8),
                            activeTrackColor = Color(0xFF38BDF8),
                            inactiveTrackColor = Color.White.copy(alpha = 0.30f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${formatDurationMs(positionMs).ifEmpty { "0:00" }} / ${formatDurationMs(totalDurationMs).ifEmpty { "0:12" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 1,
                            softWrap = false
                        )
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .testTag("fullscreen_video_speed_button")
                                .sizeIn(minWidth = 44.dp, minHeight = 30.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White.copy(alpha = 0.16f))
                                .clickable(role = Role.Button) {
                                    speed = when (speed) {
                                        1f -> 1.5f
                                        1.5f -> 2f
                                        else -> 1f
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = when (speed) {
                                    1.5f -> "1.5×"
                                    2f -> "2×"
                                    else -> "1×"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = {
                            val target = (positionMs - 10_000L).coerceAtLeast(0L)
                            positionMs = target
                            seekRequestMs = target
                        }) {
                            Icon(Icons.Default.Replay10, contentDescription = "Back 10 seconds", tint = Color.White)
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF38BDF8))
                                .testTag("fullscreen_video_play_pause")
                                .clickable(role = Role.Button) { isPlaying = !isPlaying }
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying) "Pause video" else "Play video",
                                tint = Color(0xFF06283D),
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        IconButton(onClick = {
                            val target = (positionMs + 10_000L).coerceAtMost(totalDurationMs)
                            positionMs = target
                            seekRequestMs = target
                        }) {
                            Icon(Icons.Default.Forward10, contentDescription = "Forward 10 seconds", tint = Color.White)
                        }
                        IconButton(
                            onClick = { isMuted = !isMuted },
                            modifier = Modifier.testTag("fullscreen_video_mute")
                        ) {
                            Icon(
                                imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = if (isMuted) "Unmute video" else "Mute video",
                                tint = Color.White
                            )
                        }
                    }
                }
            }
        }
    }
}
