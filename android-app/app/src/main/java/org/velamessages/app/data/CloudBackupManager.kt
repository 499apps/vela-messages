package org.velamessages.app.data

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Storage Access Framework (SAF) cloud folder backup manager for Google Drive,
 * OneDrive, Dropbox, and Local/Custom Folders.
 *
 * Uses zero OAuth keys, zero cloud SDKs, and zero telemetry — users pick any synced
 * folder via the Android system document picker.
 */
object CloudBackupManager {

    private const val BACKUP_CACHE_DIR = "vela_backups"
    private const val BACKUP_FILE_PREFIX = "vela-backup-"
    private const val ENCRYPTED_EXTENSION = ".velabak"
    private const val JSON_EXTENSION = ".json"

    /** Infers the [CloudBackupProvider] from a SAF tree or document URI authority. */
    fun detectProviderFromUri(uri: Uri): CloudBackupProvider {
        val authority = uri.authority?.lowercase(Locale.ROOT).orEmpty()
        return when {
            authority.contains("com.google.android.apps.docs") ||
                authority.contains("docs.storage") -> CloudBackupProvider.GOOGLE_DRIVE
            authority.contains("com.microsoft.skydrive") ||
                authority.contains("skydrive") ||
                authority.contains("onedrive") -> CloudBackupProvider.ONEDRIVE
            authority.contains("com.dropbox.android") ||
                authority.contains("dropbox") -> CloudBackupProvider.DROPBOX
            else -> CloudBackupProvider.CUSTOM_FOLDER
        }
    }

    /** Builds an `ACTION_OPEN_DOCUMENT_TREE` intent pre-hinted at [provider]'s document root. */
    fun buildOpenTreeIntent(provider: CloudBackupProvider): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
            if (provider.providerAuthorityHint.isNotBlank()) {
                val rootsUri = DocumentsContract.buildRootsUri(provider.providerAuthorityHint)
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, rootsUri)
            }
        }
    }

    /** Builds an `ACTION_CREATE_DOCUMENT` intent for exporting a single backup file. */
    fun buildCreateDocumentIntent(
        fileName: String,
        mimeType: String = "application/octet-stream"
    ): Intent {
        return Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType
            putExtra(Intent.EXTRA_TITLE, fileName)
            addFlags(
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    /** Builds an `ACTION_SEND` intent sharing [backupFile] via `${context.packageName}.fileprovider`. */
    fun buildShareBackupIntent(
        context: Context,
        backupFile: File,
        targetPackage: String? = null
    ): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            backupFile
        )
        val mimeType = if (backupFile.name.endsWith(JSON_EXTENSION, ignoreCase = true)) {
            "application/json"
        } else {
            "application/octet-stream"
        }
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, backupFile.name)
            clipData = ClipData.newRawUri(backupFile.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (!targetPackage.isNullOrBlank()) {
                `package` = targetPackage
            }
        }
    }

    /**
     * Writes [bytes] into [treeUri] as [fileName] via [DocumentsContract.createDocument],
     * then prunes the oldest `vela-backup-*.velabak` archives beyond [retentionCount].
     *
     * Returns the number of bytes written on success.
     */
    fun writeBackupToTreeUri(
        context: Context,
        treeUri: Uri,
        fileName: String,
        bytes: ByteArray,
        retentionCount: Int = 5
    ): Result<Long> = runCatching {
        val resolver = context.contentResolver
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val mimeType = if (fileName.endsWith(JSON_EXTENSION, ignoreCase = true)) {
            "application/json"
        } else {
            "application/octet-stream"
        }

        val createdUri = DocumentsContract.createDocument(resolver, parentDocUri, mimeType, fileName)
            ?: throw IOException("Failed to create backup file '$fileName' in selected folder.")

        val output = resolver.openOutputStream(createdUri, "w")
            ?: throw IOException("Unable to open output stream for '$fileName'.")
        output.use { stream ->
            stream.write(bytes)
            stream.flush()
        }

        if (retentionCount > 0) {
            pruneOldBackups(resolver, treeUri, treeDocId, retentionCount)
        }

        bytes.size.toLong()
    }

    /** Reads bytes from a SAF document URI with a strict safety cap (default 128 MB) to prevent OOM DoS. */
    fun readBytesFromDocumentUri(
        context: Context,
        uri: Uri,
        maxBytes: Int = 128 * 1024 * 1024
    ): Result<ByteArray> = runCatching {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Unable to open backup document for reading.")
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        input.use { stream ->
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IOException("Backup file exceeds maximum safe size ($maxBytes bytes).")
                }
                output.write(buffer, 0, read)
            }
        }
        output.toByteArray()
    }

    /**
     * Returns true when this device holds a persisted read/write SAF URI grant for [treeUriString].
     */
    fun hasPersistedTreePermission(context: Context, treeUriString: String): Boolean {
        val targetUri = runCatching { Uri.parse(treeUriString) }.getOrNull() ?: return false
        return runCatching {
            context.contentResolver.persistedUriPermissions.any { perm ->
                perm.uri == targetUri && perm.isWritePermission
            }
        }.getOrDefault(false)
    }

    /**
     * Flags cloud backup targets restored from another device where SAF write permissions
     * do not yet exist so users know to reconnect the folder locally.
     */
    fun sanitizeRestoredCloudTargets(
        context: Context,
        targets: List<CloudBackupTarget>
    ): List<CloudBackupTarget> {
        return targets.map { target ->
            if (hasPersistedTreePermission(context, target.treeUri)) {
                target
            } else {
                target.copy(lastError = "Reconnect folder on this device to resume automatic cloud backups")
            }
        }
    }

    /** Returns true if [provider]'s Android app is installed, or always true for custom/local folders. */
    fun isCloudAppInstalled(context: Context, provider: CloudBackupProvider): Boolean {
        if (provider.packageName.isBlank()) return true
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    provider.packageName,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(provider.packageName, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    /** Writes [bytes] into a staging file under `cacheDir/vela_backups/` for share intents. */
    fun writeTempBackupFile(context: Context, fileName: String, bytes: ByteArray): File {
        val cacheFolder = File(context.cacheDir, BACKUP_CACHE_DIR).apply { mkdirs() }
        val safeName = File(fileName).name.ifBlank { buildBackupFileName(encrypted = true) }
        val target = File(cacheFolder, safeName)
        target.writeBytes(bytes)
        return target
    }

    /** Builds a UTC timestamped backup filename (`vela-backup-yyyyMMdd-HHmmss.velabak` or `.json`). */
    fun buildBackupFileName(
        encrypted: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val formatter = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val ext = if (encrypted) ENCRYPTED_EXTENSION else JSON_EXTENSION
        return "$BACKUP_FILE_PREFIX${formatter.format(Date(nowMs))}$ext"
    }

    private fun pruneOldBackups(
        resolver: ContentResolver,
        treeUri: Uri,
        treeDocId: String,
        retentionCount: Int
    ) {
        // Best-effort pruning: never fail an already-written backup if a provider forbids listing/delete.
        runCatching {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )
            val matches = ArrayList<Triple<String, String, Long>>()
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val iId = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val iName = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val iModified = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                if (iId < 0 || iName < 0) return@use

                while (cursor.moveToNext()) {
                    val name = cursor.getString(iName).orEmpty()
                    if (name.startsWith(BACKUP_FILE_PREFIX) && name.endsWith(ENCRYPTED_EXTENSION)) {
                        val docId = cursor.getString(iId) ?: continue
                        val modified = if (iModified >= 0 && !cursor.isNull(iModified)) {
                            cursor.getLong(iModified)
                        } else {
                            0L
                        }
                        matches.add(Triple(docId, name, modified))
                    }
                }
            }

            if (matches.size <= retentionCount) return@runCatching
            val stale = matches
                .sortedWith(
                    compareByDescending<Triple<String, String, Long>> { it.third }
                        .thenByDescending { it.second }
                )
                .drop(retentionCount)

            for ((docId, _, _) in stale) {
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                DocumentsContract.deleteDocument(resolver, docUri)
            }
        }
    }
}
