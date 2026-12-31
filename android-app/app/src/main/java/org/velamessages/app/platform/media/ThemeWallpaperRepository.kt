package org.velamessages.app.platform.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.annotation.VisibleForTesting
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.velamessages.app.data.ChatSkinPack
import org.velamessages.app.data.VelaSkinCatalog
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder

data class DiscoveredImageCandidate(
    val imageUrl: String,
    val title: String,
    val sourceHost: String
)

sealed class UrlGrabInspection {
    data class DirectImage(val imageUrl: String) : UrlGrabInspection()
    data class PageImages(
        val pageUrl: String,
        val candidates: List<DiscoveredImageCandidate>
    ) : UrlGrabInspection()
}

/**
 * Zero-bloat on-demand wallpaper downloader & compact WebP disk cache (`filesDir/vela_themes`).
 *
 * - Keeps APK size free of bundled raster images (0 KB).
 * - Downloads public-domain artworks only when the user selects one.
 * - Downscales to max `1080px` and compresses as WebP (`quality = 82`) via atomic `.tmp` rename.
 */
object ThemeWallpaperRepository {

    private const val THEMES_DIR = "vela_themes"
    private const val MAX_DIMENSION_PX = 1080
    private const val WEBP_QUALITY = 82
    private const val MAX_DOWNLOAD_BYTES = 4 * 1024 * 1024
    private const val MAX_HTML_BYTES = 512 * 1024
    private const val MAX_REDIRECTS = 3
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val USER_AGENT = "VelaMessages/1.2 (https://499apps.com/vela)"
    private const val NASA_SEARCH_ENDPOINT = "https://images-api.nasa.gov/search"

    private val memoryCache = LruCache<String, ImageBitmap>(4)
    private val _cacheRevision = MutableStateFlow(0)
    val cacheRevision: StateFlow<Int> = _cacheRevision.asStateFlow()

    @VisibleForTesting
    internal var urlResolverForTest: ((String) -> String)? = null

    @VisibleForTesting
    internal var nasaSearchBaseUrlForTest: String? = null

    fun themesDir(context: Context): File = File(context.applicationContext.filesDir, THEMES_DIR)

    fun cachedFileForSkin(context: Context, skinId: String): File {
        val safeId = skinId.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "skin" }
        return File(themesDir(context), "$safeId.webp")
    }

    fun isSkinDownloaded(context: Context, skinId: String): Boolean {
        val file = cachedFileForSkin(context, skinId)
        return file.exists() && file.isFile && file.length() > 0L
    }

    fun getCachedStats(context: Context): Pair<Int, Long> {
        val dir = themesDir(context)
        if (!dir.exists() || !dir.isDirectory) return 0 to 0L
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".webp") }.orEmpty()
        return files.size to files.sumOf { it.length() }
    }

    fun clearAllDownloadedSkins(context: Context): Int {
        val dir = themesDir(context)
        if (!dir.exists() || !dir.isDirectory) {
            memoryCache.evictAll()
            bumpRevision()
            return 0
        }
        val files = dir.listFiles { f -> f.isFile && (f.name.endsWith(".webp") || f.name.endsWith(".tmp")) }.orEmpty()
        var deleted = 0
        for (f in files) {
            if (f.delete()) deleted++
        }
        memoryCache.evictAll()
        bumpRevision()
        return deleted
    }

    fun loadCachedBitmapSync(
        context: Context,
        skinId: String,
        customPath: String = ""
    ): ImageBitmap? {
        val cacheKey = if (skinId == VelaSkinCatalog.CUSTOM_PHOTO_SKIN_ID && customPath.isNotBlank()) {
            "custom|$customPath"
        } else {
            "skin|$skinId"
        }
        memoryCache.get(cacheKey)?.let { return it }

        val targetFile = if (skinId == VelaSkinCatalog.CUSTOM_PHOTO_SKIN_ID && customPath.isNotBlank()) {
            File(customPath)
        } else {
            cachedFileForSkin(context, skinId)
        }
        if (!targetFile.exists() || !targetFile.isFile || targetFile.length() <= 0L) return null

        val bmp = runCatching {
            BitmapFactory.decodeFile(targetFile.absolutePath)?.asImageBitmap()
        }.getOrNull() ?: return null
        memoryCache.put(cacheKey, bmp)
        return bmp
    }

    suspend fun downloadAndCacheSkin(
        context: Context,
        skin: ChatSkinPack
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val rawUrl = skin.imageUrl?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("Skin '${skin.id}' has no remote image URL.")
            val resolvedUrl = urlResolverForTest?.invoke(rawUrl) ?: rawUrl
            if (urlResolverForTest == null && !resolvedUrl.startsWith("https://", ignoreCase = true)) {
                throw SecurityException("Only HTTPS artwork URLs are allowed in production.")
            }

            val bytes = fetchBytesWithRedirects(resolvedUrl)
            val destFile = cachedFileForSkin(context, skin.id)
            writeCompactWebpAtomic(bytes, destFile)
            memoryCache.remove("skin|${skin.id}")
            bumpRevision()
            destFile
        }
    }

    suspend fun importCustomWallpaper(
        context: Context,
        sourceUri: Uri
    ): Result<File> = importCustomWallpaperForKey(
        context = context,
        sourceUri = sourceUri,
        storageKey = VelaSkinCatalog.CUSTOM_PHOTO_SKIN_ID
    )

    suspend fun importCustomWallpaperForKey(
        context: Context,
        sourceUri: Uri,
        storageKey: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(sourceUri)?.use { input ->
                readCapped(input, MAX_DOWNLOAD_BYTES)
            } ?: throw IOException("Unable to read selected image.")
            val destFile = cachedFileForSkin(context, storageKey)
            writeCompactWebpAtomic(bytes, destFile)
            memoryCache.remove("custom|${destFile.absolutePath}")
            memoryCache.remove("skin|$storageKey")
            bumpRevision()
            destFile
        }
    }

    fun extractFirstHttpUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val regex = if (urlResolverForTest != null) {
            Regex("https?://[^\\s<>\"']+", RegexOption.IGNORE_CASE)
        } else {
            Regex("https://[^\\s<>\"']+", RegexOption.IGNORE_CASE)
        }
        val match = regex.find(text)?.value ?: return null
        return match.trimEnd('.', ',', ')', ';', ']', '>', '!', '?')
    }

    internal fun validateRemoteUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) throw IllegalArgumentException("Please enter an image or web page URL.")
        if (urlResolverForTest != null) {
            val parsed = URL(trimmed)
            if (parsed.protocol.lowercase() !in setOf("http", "https")) {
                throw SecurityException("Only HTTP(S) URLs are supported.")
            }
            return trimmed
        }
        if (!trimmed.startsWith("https://", ignoreCase = true)) {
            throw SecurityException("Only HTTPS image or page URLs are allowed.")
        }
        val parsed = URL(trimmed)
        if (!parsed.userInfo.isNullOrEmpty()) {
            throw SecurityException("URLs containing credentials are not allowed.")
        }
        val host = parsed.host?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("URL is missing a valid hostname.")
        if (host.equals("localhost", ignoreCase = true) || host.endsWith(".local", ignoreCase = true)) {
            throw SecurityException("Local or private network URLs are blocked.")
        }
        val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull().orEmpty()
        for (addr in addresses) {
            if (addr.isLoopbackAddress ||
                addr.isSiteLocalAddress ||
                addr.isLinkLocalAddress ||
                addr.isAnyLocalAddress ||
                addr.isMulticastAddress
            ) {
                throw SecurityException("Local or private network URLs are blocked.")
            }
        }
        return trimmed
    }

    suspend fun inspectWallpaperUrl(rawUrl: String): Result<UrlGrabInspection> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = rawUrl.trim()
            val resolvedUrl = urlResolverForTest?.invoke(trimmed) ?: validateRemoteUrl(trimmed)
            val (finalUrl, bytes) = fetchBytesWithRedirectsAndFinalUrl(
                initialUrl = resolvedUrl,
                accept = "image/webp,image/jpeg,image/png,image/*,text/html,application/xhtml+xml,*/*;q=0.8",
                maxBytes = MAX_DOWNLOAD_BYTES
            )
            if (hasSupportedImageMagicBytes(bytes)) {
                UrlGrabInspection.DirectImage(finalUrl)
            } else {
                val slice = if (bytes.size > MAX_HTML_BYTES) bytes.copyOf(MAX_HTML_BYTES) else bytes
                val html = slice.toString(Charsets.UTF_8)
                val candidates = parseCandidateImageUrlsFromHtml(html, finalUrl)
                if (candidates.isEmpty()) {
                    throw IOException("No downloadable images were found at that URL.")
                }
                UrlGrabInspection.PageImages(pageUrl = finalUrl, candidates = candidates)
            }
        }
    }

    suspend fun importWallpaperFromUrl(
        context: Context,
        imageUrl: String,
        storageKey: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = imageUrl.trim()
            val resolvedUrl = urlResolverForTest?.invoke(trimmed) ?: validateRemoteUrl(trimmed)
            val (_, bytes) = fetchBytesWithRedirectsAndFinalUrl(
                initialUrl = resolvedUrl,
                accept = "image/webp,image/jpeg,image/png,image/*",
                maxBytes = MAX_DOWNLOAD_BYTES
            )
            val destFile = cachedFileForSkin(context, storageKey)
            writeCompactWebpAtomic(bytes, destFile)
            memoryCache.remove("custom|${destFile.absolutePath}")
            memoryCache.remove("skin|$storageKey")
            bumpRevision()
            destFile
        }
    }

    suspend fun searchNasaImages(
        query: String,
        limit: Int = 12
    ): Result<List<DiscoveredImageCandidate>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim().ifBlank { "nebula" }
            val base = nasaSearchBaseUrlForTest ?: NASA_SEARCH_ENDPOINT
            val url = "$base?q=${URLEncoder.encode(cleanQuery, "UTF-8")}&media_type=image&page_size=16"
            val (_, bytes) = fetchBytesWithRedirectsAndFinalUrl(
                initialUrl = url,
                accept = "application/json",
                maxBytes = MAX_HTML_BYTES
            )
            val root = JSONObject(bytes.toString(Charsets.UTF_8))
            val items = root.optJSONObject("collection")?.optJSONArray("items")
                ?: return@runCatching emptyList()
            val results = mutableListOf<DiscoveredImageCandidate>()
            for (i in 0 until items.length()) {
                if (results.size >= limit) break
                val item = items.optJSONObject(i) ?: continue
                val dataArr = item.optJSONArray("data")
                val meta = dataArr?.optJSONObject(0)
                val title = meta?.optString("title")?.takeIf { it.isNotBlank() } ?: "NASA Image"
                val linksArr = item.optJSONArray("links") ?: continue
                var previewUrl: String? = null
                for (j in 0 until linksArr.length()) {
                    val linkObj = linksArr.optJSONObject(j) ?: continue
                    val rel = linkObj.optString("rel")
                    val href = linkObj.optString("href")
                    if (rel.equals("preview", ignoreCase = true) && href.isNotBlank()) {
                        previewUrl = href
                        break
                    }
                    if (previewUrl == null && href.isNotBlank()) {
                        previewUrl = href
                    }
                }
                val rawHref = previewUrl ?: continue
                val upgraded = if (rawHref.contains("images-assets.nasa.gov", ignoreCase = true) &&
                    rawHref.contains("~thumb.", ignoreCase = true)
                ) {
                    rawHref.replace("~thumb.", "~medium.", ignoreCase = true)
                } else {
                    rawHref
                }
                val safeHref = if (urlResolverForTest == null && !upgraded.startsWith("https://", ignoreCase = true)) {
                    continue
                } else {
                    upgraded
                }
                val host = runCatching { URL(safeHref).host }.getOrNull().orEmpty().ifBlank { "images.nasa.gov" }
                results.add(
                    DiscoveredImageCandidate(
                        imageUrl = safeHref,
                        title = title,
                        sourceHost = host
                    )
                )
            }
            results
        }
    }

    internal fun parseCandidateImageUrlsFromHtml(
        html: String,
        baseUrl: String,
        maxResults: Int = 12
    ): List<DiscoveredImageCandidate> {
        val seen = LinkedHashSet<String>()
        val results = mutableListOf<DiscoveredImageCandidate>()
        val baseParsed = runCatching { URL(baseUrl) }.getOrNull() ?: return emptyList()
        val allowHttp = urlResolverForTest != null

        fun addCandidate(rawRef: String?, titleHint: String) {
            if (rawRef.isNullOrBlank() || results.size >= maxResults) return
            val decoded = decodeHtmlEntities(rawRef.trim())
            if (decoded.startsWith("data:", ignoreCase = true) ||
                decoded.startsWith("javascript:", ignoreCase = true)
            ) return
            val resolved = runCatching { URL(baseParsed, decoded).toString() }.getOrNull() ?: return
            val lower = resolved.lowercase()
            if (allowHttp) {
                if (!lower.startsWith("https://") && !lower.startsWith("http://")) return
            } else {
                if (!lower.startsWith("https://")) return
            }
            val pathOnly = lower.substringBefore('?').substringBefore('#')
            if (pathOnly.endsWith(".svg") || pathOnly.endsWith(".ico")) return
            val blockedTokens = listOf("favicon", "sprite", "spacer", "1x1", "tracking", "pixel", "/logo", "_logo", "icon-")
            if (blockedTokens.any { lower.contains(it) }) return
            if (!seen.add(resolved)) return
            val host = runCatching { URL(resolved).host }.getOrNull().orEmpty().ifBlank { baseParsed.host }
            val fallbackName = resolved.substringAfterLast('/').substringBefore('?').ifBlank { "Web Image" }
            results.add(
                DiscoveredImageCandidate(
                    imageUrl = resolved,
                    title = titleHint.trim().ifBlank { fallbackName }.take(80),
                    sourceHost = host
                )
            )
        }

        // 1. OpenGraph & Twitter image meta tags (either attribute order)
        val metaTagRegex = Regex("<meta\\s+[^>]*>", RegexOption.IGNORE_CASE)
        val attrRegex = Regex("([a-zA-Z0-9:-]+)\\s*=\\s*[\"']([^\"']*)[\"']")
        for (match in metaTagRegex.findAll(html)) {
            val attrs = attrRegex.findAll(match.value)
                .associate { it.groupValues[1].lowercase() to it.groupValues[2] }
            val key = (attrs["property"] ?: attrs["name"]).orEmpty().lowercase()
            if (key in setOf("og:image", "og:image:secure_url", "twitter:image", "twitter:image:src")) {
                addCandidate(attrs["content"], attrs["alt"] ?: "Featured Page Image")
            }
        }

        // 2. <link rel="image_src" href="...">
        val linkRegex = Regex("<link\\s+[^>]*>", RegexOption.IGNORE_CASE)
        for (match in linkRegex.findAll(html)) {
            val attrs = attrRegex.findAll(match.value)
                .associate { it.groupValues[1].lowercase() to it.groupValues[2] }
            if (attrs["rel"].equals("image_src", ignoreCase = true)) {
                addCandidate(attrs["href"], "Page Preview Image")
            }
        }

        // 3. RSS <enclosure url="..." type="image/...">
        val enclosureRegex = Regex("<enclosure\\s+[^>]*>", RegexOption.IGNORE_CASE)
        for (match in enclosureRegex.findAll(html)) {
            val attrs = attrRegex.findAll(match.value)
                .associate { it.groupValues[1].lowercase() to it.groupValues[2] }
            val type = attrs["type"].orEmpty().lowercase()
            if (type.startsWith("image/")) {
                addCandidate(attrs["url"], "Feed Image")
            }
        }

        // 4. <img ... src="..." srcset="..." alt="...">
        val imgRegex = Regex("<img\\s+[^>]*>", RegexOption.IGNORE_CASE)
        for (match in imgRegex.findAll(html)) {
            if (results.size >= maxResults) break
            val attrs = attrRegex.findAll(match.value)
                .associate { it.groupValues[1].lowercase() to it.groupValues[2] }
            val alt = attrs["alt"].orEmpty()
            val bestFromSrcset = pickLargestSrcsetUrl(attrs["srcset"])
            addCandidate(bestFromSrcset ?: attrs["src"], alt)
        }

        // 5. Direct image links <a href="...jpg/png/webp">
        val anchorRegex = Regex("<a\\s+[^>]*href\\s*=\\s*[\"']([^\"']+\\.(?:jpe?g|png|webp)(?:\\?[^\"']*)?)[\"'][^>]*>", RegexOption.IGNORE_CASE)
        for (match in anchorRegex.findAll(html)) {
            if (results.size >= maxResults) break
            addCandidate(match.groupValues[1], "")
        }

        return results
    }

    private fun pickLargestSrcsetUrl(srcset: String?): String? {
        if (srcset.isNullOrBlank()) return null
        var bestUrl: String? = null
        var bestWidth = -1
        for (entry in srcset.split(',')) {
            val parts = entry.trim().split(Regex("\\s+"))
            if (parts.isEmpty() || parts[0].isBlank()) continue
            val descriptor = parts.getOrNull(1).orEmpty().lowercase()
            val width = when {
                descriptor.endsWith("w") -> descriptor.dropLast(1).toIntOrNull() ?: 0
                descriptor.endsWith("x") -> ((descriptor.dropLast(1).toFloatOrNull() ?: 1f) * 1000).toInt()
                else -> 1
            }
            if (width >= bestWidth) {
                bestWidth = width
                bestUrl = parts[0]
            }
        }
        return bestUrl
    }

    private fun decodeHtmlEntities(input: String): String = input
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")

    @VisibleForTesting
    internal fun resetForTest() {
        urlResolverForTest = null
        nasaSearchBaseUrlForTest = null
        memoryCache.evictAll()
        _cacheRevision.value = 0
    }

    private fun bumpRevision() {
        _cacheRevision.value += 1
    }

    private fun fetchBytesWithRedirects(initialUrl: String): ByteArray =
        fetchBytesWithRedirectsAndFinalUrl(
            initialUrl = initialUrl,
            accept = "image/webp,image/jpeg,image/png,image/*",
            maxBytes = MAX_DOWNLOAD_BYTES
        ).second

    private fun fetchBytesWithRedirectsAndFinalUrl(
        initialUrl: String,
        accept: String,
        maxBytes: Int
    ): Pair<String, ByteArray> {
        var currentUrl = initialUrl
        for (attempt in 0..MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", accept)
            }
            try {
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location")
                        ?: throw IOException("Redirect ($code) missing Location header.")
                    val nextUrl = URL(URL(currentUrl), loc).toString()
                    if (urlResolverForTest == null) {
                        validateRemoteUrl(nextUrl)
                    }
                    currentUrl = nextUrl
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw IOException("Download failed with HTTP $code.")
                }
                val contentLength = conn.contentLengthLong
                if (contentLength > maxBytes) {
                    throw IOException("Response exceeds maximum allowed size ($maxBytes bytes).")
                }
                val bytes = conn.inputStream.use { stream ->
                    readCapped(stream, maxBytes)
                }
                return currentUrl to bytes
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("Too many redirects while fetching URL.")
    }

    private fun readCapped(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw IOException("Image exceeds maximum allowed size ($maxBytes bytes).")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun hasSupportedImageMagicBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val isJpeg = (bytes[0].toInt() and 0xFF) == 0xFF &&
            (bytes[1].toInt() and 0xFF) == 0xD8 &&
            (bytes[2].toInt() and 0xFF) == 0xFF
        val isPng = (bytes[0].toInt() and 0xFF) == 0x89 &&
            bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'N'.code.toByte() &&
            bytes[3] == 'G'.code.toByte()
        val isGif = bytes[0] == 'G'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == '8'.code.toByte()
        val isWebp = bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte()
        return isJpeg || isPng || isGif || isWebp
    }

    private fun writeCompactWebpAtomic(rawBytes: ByteArray, destFile: File) {
        if (!hasSupportedImageMagicBytes(rawBytes)) {
            throw IOException("Downloaded data is not a supported image format.")
        }
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        if (srcW <= 0 || srcH <= 0) {
            throw IOException("Downloaded data is not a valid image.")
        }

        var sample = 1
        while ((srcW / sample) > MAX_DIMENSION_PX || (srcH / sample) > MAX_DIMENSION_PX) {
            sample *= 2
        }
        val decoded = BitmapFactory.decodeByteArray(
            rawBytes,
            0,
            rawBytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: throw IOException("Unable to decode downloaded image.")

        val maxSide = maxOf(decoded.width, decoded.height)
        val finalBmp = if (maxSide > MAX_DIMENSION_PX) {
            val scale = MAX_DIMENSION_PX.toFloat() / maxSide.toFloat()
            val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
            val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        val parent = destFile.parentFile ?: throw IOException("Missing cache parent directory.")
        parent.mkdirs()
        val tmpFile = File(parent, "${destFile.name}.tmp")
        try {
            tmpFile.outputStream().use { out ->
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                val ok = finalBmp.compress(format, WEBP_QUALITY, out)
                if (!ok) throw IOException("Failed to compress artwork as WebP.")
                out.flush()
            }
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        } finally {
            finalBmp.recycle()
        }
    }
}
