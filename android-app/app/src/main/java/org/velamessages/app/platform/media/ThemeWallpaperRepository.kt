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
import org.velamessages.app.data.ChatSkinPack
import org.velamessages.app.data.VelaSkinCatalog
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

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
    private const val MAX_REDIRECTS = 3
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val USER_AGENT = "VelaMessages/1.2 (https://499apps.com/vela)"

    private val memoryCache = LruCache<String, ImageBitmap>(4)
    private val _cacheRevision = MutableStateFlow(0)
    val cacheRevision: StateFlow<Int> = _cacheRevision.asStateFlow()

    @VisibleForTesting
    internal var urlResolverForTest: ((String) -> String)? = null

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

    @VisibleForTesting
    internal fun resetForTest() {
        urlResolverForTest = null
        memoryCache.evictAll()
        _cacheRevision.value = 0
    }

    private fun bumpRevision() {
        _cacheRevision.value += 1
    }

    private fun fetchBytesWithRedirects(initialUrl: String): ByteArray {
        var currentUrl = initialUrl
        for (attempt in 0..MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "image/webp,image/jpeg,image/png,image/*")
            }
            try {
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location")
                        ?: throw IOException("Redirect ($code) missing Location header.")
                    val nextUrl = URL(URL(currentUrl), loc).toString()
                    if (urlResolverForTest == null && !nextUrl.startsWith("https://", ignoreCase = true)) {
                        throw SecurityException("Blocked redirect to non-HTTPS URL.")
                    }
                    currentUrl = nextUrl
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw IOException("Artwork download failed with HTTP $code.")
                }
                val contentLength = conn.contentLengthLong
                if (contentLength > MAX_DOWNLOAD_BYTES) {
                    throw IOException("Artwork exceeds maximum allowed size ($MAX_DOWNLOAD_BYTES bytes).")
                }
                return conn.inputStream.use { stream ->
                    readCapped(stream, MAX_DOWNLOAD_BYTES)
                }
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("Too many redirects while downloading artwork.")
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
