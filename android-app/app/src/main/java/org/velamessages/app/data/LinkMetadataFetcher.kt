package org.velamessages.app.data

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.nio.charset.Charset

data class RichLinkPreview(
    val url: String,
    val title: String?,
    val description: String?,
    val siteName: String?,
    val imageUrl: String? = null
)

private val META_TAG_REGEX = Regex("<meta\\b([^>]*)>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val META_ATTR_REGEX = Regex("([a-zA-Z_:.-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>`]+))")
private val TITLE_TAG_REGEX = Regex("<title\\b[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val HTML_ENTITY_REGEX = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")
private val COLLAPSE_WS_REGEX = Regex("\\s+")
private val CHARSET_REGEX = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE)

/**
 * Parses OpenGraph (`og:title`, `og:description`, `og:site_name`) and `<title>` metadata from [html].
 * Rejects non-HTTPS URLs and returns `null` when no meaningful title or description is found.
 */
fun parseOpenGraphMeta(url: String, html: String): RichLinkPreview? {
    val cleanUrl = url.trim()
    if (!isHttpsUrl(cleanUrl)) return null
    if (html.isBlank()) return null

    var ogTitle: String? = null
    var twitterTitle: String? = null
    var ogDescription: String? = null
    var twitterDescription: String? = null
    var metaDescription: String? = null
    var ogSiteName: String? = null
    var ogImage: String? = null
    var twitterImage: String? = null

    for (match in META_TAG_REGEX.findAll(html)) {
        val attrs = HashMap<String, String>(4)
        for (attr in META_ATTR_REGEX.findAll(match.groupValues[1])) {
            val key = attr.groupValues[1].lowercase()
            val value = attr.groupValues[2].ifEmpty { attr.groupValues[3] }.ifEmpty { attr.groupValues[4] }
            attrs[key] = value
        }
        val content = attrs["content"]?.let(::cleanMetaText)?.takeIf { it.isNotEmpty() } ?: continue
        val prop = (attrs["property"] ?: attrs["name"])?.lowercase() ?: continue
        when (prop) {
            "og:title" -> if (ogTitle == null) ogTitle = content
            "twitter:title" -> if (twitterTitle == null) twitterTitle = content
            "og:description" -> if (ogDescription == null) ogDescription = content
            "twitter:description" -> if (twitterDescription == null) twitterDescription = content
            "description" -> if (metaDescription == null) metaDescription = content
            "og:site_name" -> if (ogSiteName == null) ogSiteName = content
            "og:image", "og:image:secure_url" -> if (ogImage == null) ogImage = content
            "twitter:image", "twitter:image:src" -> if (twitterImage == null) twitterImage = content
        }
    }

    val htmlTitle = TITLE_TAG_REGEX.find(html)
        ?.groupValues
        ?.getOrNull(1)
        ?.let(::cleanMetaText)
        ?.takeIf { it.isNotEmpty() }

    val resolvedTitle = (ogTitle ?: twitterTitle ?: htmlTitle)?.take(160)
    val resolvedDescription = (ogDescription ?: twitterDescription ?: metaDescription)?.take(280)
    val resolvedSiteName = ogSiteName?.take(80)
    val resolvedImageUrl = (ogImage ?: twitterImage)?.let { rawImg ->
        val abs = runCatching { URI(cleanUrl).resolve(rawImg).toString() }.getOrNull() ?: return@let null
        val pathOnly = abs.lowercase().substringBefore('?').substringBefore('#')
        if (isHttpsUrl(abs) && !pathOnly.endsWith(".svg") && !pathOnly.endsWith(".ico")) abs else null
    }

    if (resolvedTitle == null && resolvedDescription == null && resolvedImageUrl == null) return null

    return RichLinkPreview(
        url = cleanUrl,
        title = resolvedTitle,
        description = resolvedDescription,
        siteName = resolvedSiteName,
        imageUrl = resolvedImageUrl
    )
}

private fun isHttpsUrl(raw: String): Boolean {
    if (!raw.startsWith("https://", ignoreCase = true)) return false
    return runCatching {
        val uri = URI(raw)
        uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
    }.getOrDefault(false)
}

private fun cleanMetaText(raw: String): String {
    val unescaped = unescapeHtmlEntities(raw)
    return COLLAPSE_WS_REGEX.replace(unescaped, " ").trim()
}

private fun unescapeHtmlEntities(input: String): String =
    HTML_ENTITY_REGEX.replace(input) { match ->
        val token = match.groupValues[1]
        when {
            token.equals("amp", ignoreCase = true) -> "&"
            token.equals("lt", ignoreCase = true) -> "<"
            token.equals("gt", ignoreCase = true) -> ">"
            token.equals("quot", ignoreCase = true) -> "\""
            token.equals("apos", ignoreCase = true) -> "'"
            token.equals("nbsp", ignoreCase = true) -> " "
            token.startsWith("#x", ignoreCase = true) -> {
                val cp = token.substring(2).toIntOrNull(16)
                if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else match.value
            }
            token.startsWith("#") -> {
                val cp = token.substring(1).toIntOrNull(10)
                if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else match.value
            }
            else -> match.value
        }
    }

object LinkMetadataFetcher {

    private const val CONNECT_TIMEOUT_MS = 4_000
    private const val READ_TIMEOUT_MS = 4_000
    private const val MAX_HTML_BYTES = 64 * 1024
    private const val MAX_IMAGE_BYTES = 1536 * 1024
    private const val MAX_IMAGE_DIM_PX = 480
    private const val MAX_REDIRECT_HOPS = 3

    private val cacheLock = Any()
    private val cache = LruCache<String, RichLinkPreview>(64)
    private val imageCache = LruCache<String, ImageBitmap>(16)

    /** Returns true if [addr] is private, loopback, link-local, multicast, CGNAT, or IPv6 ULA (SSRF blocked). */
    fun isBlockedAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return true
        }
        val raw = addr.address
        if (addr is Inet4Address && raw.size == 4) {
            val b0 = raw[0].toInt() and 0xFF
            val b1 = raw[1].toInt() and 0xFF
            // Block 0.0.0.0/8, 100.64.0.0/10 (CGNAT), 127.0.0.0/8, 169.254.0.0/16, 172.16.0.0/12, 192.168.0.0/16
            if (b0 == 0 || b0 == 10 || b0 == 127) return true
            if (b0 == 100 && b1 in 64..127) return true
            if (b0 == 169 && b1 == 254) return true
            if (b0 == 172 && b1 in 16..31) return true
            if (b0 == 192 && b1 == 168) return true
            if (b0 >= 224) return true
        } else if (addr is Inet6Address && raw.size == 16) {
            val b0 = raw[0].toInt() and 0xFF
            // Block IPv6 Unique Local Address fc00::/7
            if ((b0 and 0xFE) == 0xFC) return true
        }
        return false
    }

    /**
     * Validates that [url] is an HTTPS URL whose DNS-resolved addresses are all public routable IPs.
     * Injectable [resolver] enables deterministic JVM unit testing.
     */
    fun isSafePublicHttpsUrl(
        url: String,
        resolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
    ): Boolean {
        val clean = url.trim()
        if (!isHttpsUrl(clean)) return false
        val host = runCatching { URI(clean).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: return false
        val addresses = runCatching { resolver(host) }.getOrNull() ?: return false
        if (addresses.isEmpty()) return false
        return addresses.none { isBlockedAddress(it) }
    }

    /**
     * Fetches OpenGraph metadata for an HTTPS [url] when [enabled] is `true`.
     * Strict privacy & SSRF guarantees: HTTPS-only, public-IP DNS check on every redirect hop,
     * manual redirect limit (max 3), zero cookies, 4s timeout, max 64 KB download.
     */
    suspend fun fetchIfEnabled(url: String, enabled: Boolean): RichLinkPreview? {
        if (!enabled) return null
        val cleanUrl = url.trim()
        if (!isHttpsUrl(cleanUrl)) return null

        synchronized(cacheLock) {
            cache.get(cleanUrl)?.let { return it }
        }

        return withContext(Dispatchers.IO) {
            var currentUrl = cleanUrl
            var connection: HttpURLConnection? = null
            try {
                for (hop in 0..MAX_REDIRECT_HOPS) {
                    if (!isSafePublicHttpsUrl(currentUrl)) return@withContext null

                    connection?.disconnect()
                    connection = (URL(currentUrl).openConnection() as? HttpURLConnection) ?: return@withContext null
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = CONNECT_TIMEOUT_MS
                    connection.readTimeout = READ_TIMEOUT_MS
                    connection.useCaches = false
                    connection.setRequestProperty("Accept", "text/html,application/xhtml+xml")
                    connection.setRequestProperty("Accept-Encoding", "identity")
                    connection.setRequestProperty("User-Agent", "VelaMessages/1.2 LinkPreview")
                    connection.connect()

                    val status = connection.responseCode
                    if (status in 300..399) {
                        val location = connection.getHeaderField("Location")?.trim().orEmpty()
                        if (location.isEmpty() || hop == MAX_REDIRECT_HOPS) return@withContext null
                        val nextUrl = runCatching { URI(currentUrl).resolve(location).toString() }.getOrNull()
                            ?: return@withContext null
                        if (!isHttpsUrl(nextUrl)) return@withContext null
                        currentUrl = nextUrl
                        continue
                    }

                    if (status !in 200..299) return@withContext null

                    val contentType = connection.contentType.orEmpty()
                    if (contentType.isNotEmpty() &&
                        !contentType.contains("text/html", ignoreCase = true) &&
                        !contentType.contains("application/xhtml+xml", ignoreCase = true)
                    ) {
                        return@withContext null
                    }

                    val charsetName = CHARSET_REGEX.find(contentType)?.groupValues?.getOrNull(1)
                    val charset = runCatching {
                        if (charsetName != null) Charset.forName(charsetName) else Charsets.UTF_8
                    }.getOrDefault(Charsets.UTF_8)

                    val bodyBytes = ByteArrayOutputStream(8192)
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(4096)
                        var remaining = MAX_HTML_BYTES
                        while (remaining > 0) {
                            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
                            if (read <= 0) break
                            bodyBytes.write(buffer, 0, read)
                            remaining -= read
                        }
                    }

                    val html = bodyBytes.toString(charset.name())
                    val preview = parseOpenGraphMeta(cleanUrl, html)
                    if (preview != null) {
                        synchronized(cacheLock) {
                            cache.put(cleanUrl, preview)
                        }
                    }
                    return@withContext preview
                }
                null
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { connection?.disconnect() }
            }
        }
    }

    /**
     * Fetches and downscales an optional HTTPS `og:image` hero thumbnail into an in-memory LRU cache.
     * Enforces HTTPS-only, public-IP SSRF checks on every redirect hop, 1.5 MB cap, and <= 480px decode.
     */
    suspend fun fetchPreviewImageBitmap(imageUrl: String): ImageBitmap? {
        val cleanUrl = imageUrl.trim()
        if (!isHttpsUrl(cleanUrl)) return null
        synchronized(cacheLock) {
            imageCache.get(cleanUrl)?.let { return it }
        }
        return withContext(Dispatchers.IO) {
            var currentUrl = cleanUrl
            var connection: HttpURLConnection? = null
            try {
                for (hop in 0..MAX_REDIRECT_HOPS) {
                    if (!isSafePublicHttpsUrl(currentUrl)) return@withContext null
                    connection?.disconnect()
                    connection = (URL(currentUrl).openConnection() as? HttpURLConnection) ?: return@withContext null
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = CONNECT_TIMEOUT_MS
                    connection.readTimeout = READ_TIMEOUT_MS
                    connection.useCaches = false
                    connection.setRequestProperty("Accept", "image/webp,image/jpeg,image/png,image/*")
                    connection.setRequestProperty("User-Agent", "VelaMessages/1.2 LinkPreview")
                    connection.connect()

                    val status = connection.responseCode
                    if (status in 300..399) {
                        val location = connection.getHeaderField("Location")?.trim().orEmpty()
                        if (location.isEmpty() || hop == MAX_REDIRECT_HOPS) return@withContext null
                        val nextUrl = runCatching { URI(currentUrl).resolve(location).toString() }.getOrNull()
                            ?: return@withContext null
                        if (!isHttpsUrl(nextUrl)) return@withContext null
                        currentUrl = nextUrl
                        continue
                    }
                    if (status !in 200..299) return@withContext null
                    val contentLength = connection.contentLengthLong
                    if (contentLength > MAX_IMAGE_BYTES) return@withContext null

                    val bytes = ByteArrayOutputStream(16_384)
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > MAX_IMAGE_BYTES) return@withContext null
                            bytes.write(buffer, 0, read)
                        }
                    }
                    val raw = bytes.toByteArray()
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
                    var sample = 1
                    while ((bounds.outWidth / sample) > MAX_IMAGE_DIM_PX || (bounds.outHeight / sample) > MAX_IMAGE_DIM_PX) {
                        sample *= 2
                    }
                    val bmp = BitmapFactory.decodeByteArray(
                        raw,
                        0,
                        raw.size,
                        BitmapFactory.Options().apply { inSampleSize = sample }
                    )?.asImageBitmap() ?: return@withContext null
                    synchronized(cacheLock) {
                        imageCache.put(cleanUrl, bmp)
                    }
                    return@withContext bmp
                }
                null
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { connection?.disconnect() }
            }
        }
    }
}

@Composable
fun BubbleLinkPreviewCard(
    url: String,
    richPreview: RichLinkPreview?,
    isOutgoing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val host = runCatching { URI(url.trim()).host?.removePrefix("www.") }.getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: url.trim()
    val containerColor = if (isOutgoing) {
        Color.Black.copy(alpha = 0.22f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val primaryText = if (isOutgoing) {
        Color.White
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val secondaryText = if (isOutgoing) {
        Color.White.copy(alpha = 0.82f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        color = containerColor,
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Language,
                    contentDescription = null,
                    tint = secondaryText,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = richPreview?.siteName?.takeIf { it.isNotBlank() } ?: host,
                    style = MaterialTheme.typography.labelSmall,
                    color = secondaryText,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            val title = richPreview?.title?.takeIf { it.isNotBlank() }
            val description = richPreview?.description?.takeIf { it.isNotBlank() }
            if (title != null) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodySmall,
                    color = primaryText,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (description != null) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.labelSmall,
                    color = secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            } else if (title == null) {
                Text(
                    text = url.trim(),
                    style = MaterialTheme.typography.bodySmall,
                    color = primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
