package org.velamessages.app.data

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale

/**
 * Content-addressed attachment packer/restorer for portable `.velabak` archives.
 *
 * - Blobs are deduplicated by SHA-256 hex digest inside `mediaBlobs`.
 * - Each attachment binds by unique `attachment.id` (NEVER by filename), so two distinct
 *   photos both named `IMG_0001.jpg` in separate chats restore to distinct local files under
 *   their exact original messages while preserving the display `fileName`.
 */
object VelaBackupMediaPacker {

    const val RESTORED_MEDIA_DIR = "vela_restored_media"
    const val DEFAULT_MAX_ATTACHMENT_BYTES = 12 * 1024 * 1024
    const val DEFAULT_MAX_TOTAL_MEDIA_BYTES = 80 * 1024 * 1024

    data class MediaPackStats(
        val embeddedAttachmentCount: Int = 0,
        val uniqueBlobCount: Int = 0,
        val totalMediaBytes: Long = 0L,
        val skippedMissingCount: Int = 0,
        val skippedTooLargeCount: Int = 0
    )

    data class MediaRestoreStats(
        val restoredAttachmentCount: Int = 0,
        val missingBlobCount: Int = 0,
        val corruptHashCount: Int = 0
    )

    /**
     * Reads accessible local attachment payloads referenced by [snapshot] and embeds them
     * as content-addressed SHA-256 blobs keyed by `attachment.id`.
     */
    fun packAttachmentsForBackup(
        context: Context,
        snapshot: PersistedSnapshot,
        maxAttachmentBytes: Int = DEFAULT_MAX_ATTACHMENT_BYTES,
        maxTotalMediaBytes: Int = DEFAULT_MAX_TOTAL_MEDIA_BYTES
    ): Pair<PersistedSnapshot, MediaPackStats> {
        val mediaBlobs = LinkedHashMap<String, String>()
        val attachmentMediaMap = LinkedHashMap<String, String>()
        var embeddedCount = 0
        var totalMediaBytes = 0L
        var skippedMissing = 0
        var skippedTooLarge = 0

        for (messages in snapshot.messagesByConversation.values) {
            for (msg in messages) {
                for (att in msg.attachments) {
                    val uriStr = att.localUri.trim()
                    if (uriStr.isEmpty()) {
                        skippedMissing++
                        continue
                    }
                    val bytes = readAttachmentBytes(context, uriStr, maxAttachmentBytes)
                    if (bytes == READ_TOO_LARGE) {
                        skippedTooLarge++
                        continue
                    }
                    if (bytes == null || bytes.isEmpty()) {
                        skippedMissing++
                        continue
                    }

                    val hash = sha256Hex(bytes)
                    if (hash !in mediaBlobs) {
                        if (totalMediaBytes + bytes.size > maxTotalMediaBytes) {
                            skippedTooLarge++
                            continue
                        }
                        mediaBlobs[hash] = Base64.getEncoder().encodeToString(bytes)
                        totalMediaBytes += bytes.size.toLong()
                    }
                    attachmentMediaMap[att.id] = hash
                    embeddedCount++
                }
            }
        }

        val updatedSnapshot = snapshot.copy(
            mediaBlobs = mediaBlobs,
            attachmentMediaMap = attachmentMediaMap
        )
        val stats = MediaPackStats(
            embeddedAttachmentCount = embeddedCount,
            uniqueBlobCount = mediaBlobs.size,
            totalMediaBytes = totalMediaBytes,
            skippedMissingCount = skippedMissing,
            skippedTooLargeCount = skippedTooLarge
        )
        return updatedSnapshot to stats
    }

    /**
     * Materializes embedded backup media blobs onto disk under [outputRootDir] using
     * collision-free, path-traversal-proof filenames (`<safeAttId>_<sha8>_<safeName>`).
     *
     * Verifies each decoded blob against its expected SHA-256 digest and rewrites each
     * attachment's `uri` while preserving its original `fileName`. Clears `mediaBlobs` and
     * `attachmentMediaMap` from the returned snapshot so base64 data isn't retained in RAM.
     */
    fun materializeRestoredAttachments(
        context: Context,
        snapshot: PersistedSnapshot,
        outputRootDir: File = File(context.filesDir, RESTORED_MEDIA_DIR)
    ): Pair<PersistedSnapshot, MediaRestoreStats> {
        if (snapshot.attachmentMediaMap.isEmpty() || snapshot.mediaBlobs.isEmpty()) {
            return snapshot.copy(
                mediaBlobs = emptyMap(),
                attachmentMediaMap = emptyMap()
            ) to MediaRestoreStats()
        }

        outputRootDir.mkdirs()
        val canonicalRoot = outputRootDir.canonicalFile
        var restoredCount = 0
        var missingCount = 0
        var corruptCount = 0

        val rewrittenMessages = snapshot.messagesByConversation.mapValues { (_, messages) ->
            messages.map { msg ->
                if (msg.attachments.isEmpty()) return@map msg
                val newAtts = msg.attachments.map { att ->
                    val expectedHash = snapshot.attachmentMediaMap[att.id]
                    if (expectedHash.isNullOrBlank()) {
                        return@map att
                    }
                    val b64 = snapshot.mediaBlobs[expectedHash]
                    if (b64.isNullOrEmpty()) {
                        missingCount++
                        return@map att
                    }
                    val bytes = runCatching { Base64.getDecoder().decode(b64) }.getOrNull()
                    if (bytes == null) {
                        corruptCount++
                        return@map att
                    }
                    val actualHash = sha256Hex(bytes)
                    if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                        corruptCount++
                        return@map att
                    }

                    val safeAttId = sanitizeId(att.id)
                    val sha8 = actualHash.take(8).lowercase(Locale.ROOT)
                    val safeName = sanitizeFileName(att.fileName, att.mimeType)
                    val destFile = File(canonicalRoot, "${safeAttId}_${sha8}_${safeName}")
                    // Defense in depth: verify target stays strictly inside canonicalRoot.
                    val canonicalDest = destFile.canonicalFile
                    if (canonicalDest.parentFile != canonicalRoot) {
                        corruptCount++
                        return@map att
                    }

                    val wrote = runCatching {
                        canonicalDest.writeBytes(bytes)
                        true
                    }.getOrDefault(false)
                    if (!wrote) {
                        missingCount++
                        return@map att
                    }

                    restoredCount++
                    att.copy(
                        localUri = Uri.fromFile(canonicalDest).toString(),
                        byteSize = bytes.size.toLong()
                    )
                }
                msg.copy(attachments = newAtts)
            }
        }

        val cleanedSnapshot = snapshot.copy(
            messagesByConversation = rewrittenMessages,
            mediaBlobs = emptyMap(),
            attachmentMediaMap = emptyMap()
        )
        return cleanedSnapshot to MediaRestoreStats(
            restoredAttachmentCount = restoredCount,
            missingBlobCount = missingCount,
            corruptHashCount = corruptCount
        )
    }

    /**
     * Converts a restored `file://` URI into a shareable `FileProvider` `content://` URI
     * so external viewer apps never hit `FileUriExposedException` on Android 7+.
     */
    fun resolveShareableUri(context: Context, uriString: String): Uri {
        val parsed = Uri.parse(uriString)
        if (parsed.scheme.equals("file", ignoreCase = true)) {
            val path = parsed.path
            if (!path.isNullOrBlank()) {
                val file = File(path)
                val contentUri = runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }.getOrNull()
                if (contentUri != null) return contentUri
            }
        }
        return parsed
    }

    private val READ_TOO_LARGE = ByteArray(0)

    private fun readAttachmentBytes(
        context: Context,
        uriString: String,
        maxBytes: Int
    ): ByteArray? {
        val parsed = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase(Locale.ROOT)
        return when (scheme) {
            "file" -> {
                val path = parsed.path ?: return null
                val file = File(path)
                if (!file.exists() || !file.isFile) return null
                if (file.length() > maxBytes.toLong()) return READ_TOO_LARGE
                runCatching { file.readBytes() }.getOrNull()
            }
            "content" -> {
                runCatching {
                    context.contentResolver.openInputStream(parsed)?.use { stream ->
                        readStreamCapped(stream, maxBytes)
                    }
                }.getOrNull()
            }
            null, "" -> {
                val file = File(uriString)
                if (!file.exists() || !file.isFile) return null
                if (file.length() > maxBytes.toLong()) return READ_TOO_LARGE
                runCatching { file.readBytes() }.getOrNull()
            }
            else -> null
        }
    }

    private fun readStreamCapped(stream: java.io.InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return READ_TOO_LARGE
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun sanitizeId(rawId: String): String {
        val cleaned = rawId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40)
        return cleaned.ifBlank { "att" }
    }

    private fun sanitizeFileName(rawName: String?, mimeType: String?): String {
        val normalized = rawName.orEmpty().replace('\\', '/')
        val base = normalized.substringAfterLast('/')
            .replace("..", "")
            .replace(Regex("[\\u0000-\\u001F\\u007F]"), "")
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('.', '_', ' ')
        if (base.isNotEmpty()) return base.take(80)
        val ext = mimeType?.lowercase(Locale.ROOT)?.let {
            MimeTypeMap.getSingleton().getExtensionFromMimeType(it)
        }?.takeIf { it.isNotBlank() } ?: "bin"
        return "attachment.$ext"
    }

    internal fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val chars = CharArray(digest.size * 2)
        val hex = "0123456789abcdef"
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            chars[i * 2] = hex[v ushr 4]
            chars[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(chars)
    }
}
