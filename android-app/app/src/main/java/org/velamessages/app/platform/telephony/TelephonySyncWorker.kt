package org.velamessages.app.platform.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Telephony
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.velamessages.app.VelaApplication
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.HistoricalMessageInput
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.SyncProgress
import org.velamessages.app.data.canonicalPhoneMatchKey
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Streaming offline history importer reading BOTH:
 * 1. `Telephony.Sms` (INBOX + SENT + OUTBOX + QUEUED)
 * 2. `Telephony.Mms` (including Google Messages RCS-mirrored threads, group MMS, and real
 *    `content://mms/part/<id>` photo/video/PDF/file attachments)
 *
 * Streams newest chunks directly into [org.velamessages.app.data.VelaRepository] with live
 * determinate progress updates, fallback projections for OEM ROMs, explicit error reporting,
 * and a single entity-index rebuild at the end to avoid O(N²) lag.
 */
class TelephonySyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return if (runImport(applicationContext)) Result.success() else Result.failure()
    }

    companion object {
        private const val MAX_SMS_ROWS = 4000
        private const val MAX_MMS_ROWS = 2000
        private const val SMS_CHUNK_SIZE = 100
        private const val MMS_CHUNK_SIZE = 40
        private const val MMS_ADDR_TYPE_FROM = 137
        private const val MMS_ADDR_TYPE_CC = 130
        private const val MMS_ADDR_TYPE_TO = 151

        private val importScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val importRunning = AtomicBoolean(false)

        /**
         * Launches an immediate streaming import on `Dispatchers.IO` (zero WorkManager delay).
         * Safe to call repeatedly — concurrent calls coalesce onto the active run.
         */
        fun startImmediate(context: Context) {
            val appContext = context.applicationContext
            if (!importRunning.compareAndSet(false, true)) {
                return
            }
            val app = appContext as? VelaApplication
            app?.repository?.updateSyncProgress(
                SyncProgress(
                    isRunning = true,
                    statusText = "Checking SMS permissions…"
                )
            )
            importScope.launch {
                try {
                    runImportInternal(appContext)
                } finally {
                    importRunning.set(false)
                }
            }
        }

        /** Kept for backwards compatibility with existing callers; runs immediately. */
        fun enqueue(context: Context) {
            startImmediate(context)
        }

        suspend fun runImport(appContext: Context): Boolean {
            if (!importRunning.compareAndSet(false, true)) {
                return true
            }
            return try {
                runImportInternal(appContext)
            } finally {
                importRunning.set(false)
            }
        }

        private fun runImportInternal(appContext: Context): Boolean {
            val app = appContext as? VelaApplication ?: return false
            val repo = app.repository

            val hasReadSms = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.READ_SMS
            ) == PackageManager.PERMISSION_GRANTED

            if (!hasReadSms) {
                repo.updateSyncProgress(
                    SyncProgress(
                        isRunning = false,
                        statusText = "SMS permission required",
                        errorMessage = "Grant SMS permission to import your message history.",
                        completedAtMs = System.currentTimeMillis()
                    )
                )
                return false
            }

            val hasContacts = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.READ_CONTACTS
            ) == PackageManager.PERMISSION_GRANTED

            val sims = runCatching { SimHelper.getActiveSims(appContext) }.getOrDefault(emptyList())
            if (sims.isNotEmpty()) repo.updateSims(sims)
            val selfKeys = sims.mapNotNull { it.phoneNumber }
                .map { canonicalPhoneMatchKey(it) }
                .filter { it.isNotEmpty() }
                .toSet()

            val contactCache = HashMap<String, String?>()
            val slotCache = HashMap<Int, Int?>()

            fun slotFor(subId: Int?): Int? {
                if (subId == null) return null
                return slotCache.getOrPut(subId) {
                    runCatching { SimHelper.slotIndexForSubscription(appContext, subId) }.getOrNull()
                }
            }

            var smsTotal = 0
            var mmsTotal = 0
            var totalImported = 0
            var totalSkipped = 0
            var totalScanned = 0
            var firstError: String? = null

            // Quick upfront counts so the LinearProgressIndicator is determinate immediately
            smsTotal = queryCount(appContext, Telephony.Sms.CONTENT_URI, MAX_SMS_ROWS)
            mmsTotal = queryCount(appContext, Telephony.Mms.CONTENT_URI, MAX_MMS_ROWS)
            var totalExpected = smsTotal + mmsTotal

            repo.updateSyncProgress(
                SyncProgress(
                    isRunning = true,
                    scannedCount = 0,
                    totalCount = totalExpected,
                    statusText = if (totalExpected > 0) {
                        "Preparing $totalExpected messages ($smsTotal SMS · $mmsTotal MMS)…"
                    } else {
                        "Scanning SMS & MMS storage…"
                    }
                )
            )

            // ----------------------------------------------------------------
            // Pass 1: Stream SMS (newest first, flush every 100 rows)
            // ----------------------------------------------------------------
            val smsFullProjection = arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.THREAD_ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.DATE_SENT,
                Telephony.Sms.READ,
                Telephony.Sms.TYPE,
                Telephony.Sms.SUBSCRIPTION_ID
            )
            val smsMinimalProjection = arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.THREAD_ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.READ,
                Telephony.Sms.TYPE
            )

            try {
                val smsCursor = queryWithFallback(
                    appContext,
                    Telephony.Sms.CONTENT_URI,
                    smsFullProjection,
                    smsMinimalProjection,
                    "${Telephony.Sms.DATE} DESC"
                )
                smsCursor?.use { cursor ->
                    if (smsTotal == 0 && cursor.count > 0) {
                        smsTotal = minOf(cursor.count, MAX_SMS_ROWS)
                        totalExpected = smsTotal + mmsTotal
                    }
                    val idIdx = cursor.getColumnIndex(Telephony.Sms._ID)
                    val threadIdx = cursor.getColumnIndex(Telephony.Sms.THREAD_ID)
                    val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                    val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                    val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                    val dateSentIdx = cursor.getColumnIndex(Telephony.Sms.DATE_SENT)
                    val readIdx = cursor.getColumnIndex(Telephony.Sms.READ)
                    val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
                    val subIdx = cursor.getColumnIndex(Telephony.Sms.SUBSCRIPTION_ID)

                    val chunk = ArrayList<HistoricalMessageInput>(SMS_CHUNK_SIZE)
                    var smsDone = 0

                    while (cursor.moveToNext() && smsDone < MAX_SMS_ROWS) {
                        smsDone++
                        totalScanned++
                        val msgType = if (typeIdx >= 0) cursor.getInt(typeIdx) else Telephony.Sms.MESSAGE_TYPE_INBOX
                        val direction = when (msgType) {
                            Telephony.Sms.MESSAGE_TYPE_INBOX -> MessageDirection.INCOMING
                            Telephony.Sms.MESSAGE_TYPE_SENT,
                            Telephony.Sms.MESSAGE_TYPE_OUTBOX,
                            Telephony.Sms.MESSAGE_TYPE_QUEUED -> MessageDirection.OUTGOING
                            else -> continue
                        }
                        val androidId = if (idIdx >= 0) cursor.getLong(idIdx) else 0L
                        val threadId = if (threadIdx >= 0) cursor.getLong(threadIdx).takeIf { it > 0L } else null
                        val addr = (if (addrIdx >= 0) cursor.getString(addrIdx) else null).orEmpty().ifBlank { "Unknown" }
                        val body = (if (bodyIdx >= 0) cursor.getString(bodyIdx) else null).orEmpty()
                        val rawDate = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                        val rawSent = if (dateSentIdx >= 0) cursor.getLong(dateSentIdx) else 0L
                        val receivedAt = normalizeEpochMs(rawDate)
                        val sentAt = if (rawSent > 0L) normalizeEpochMs(rawSent) else receivedAt
                        val isRead = if (readIdx >= 0) cursor.getInt(readIdx) == 1 else true
                        val subId = if (subIdx >= 0) cursor.getInt(subIdx).takeIf { it >= 0 } else null
                        val displayName = if (hasContacts) resolveContactName(appContext, addr, contactCache) else null

                        chunk.add(
                            HistoricalMessageInput(
                                androidMsgId = androidId,
                                androidThreadId = threadId,
                                participants = listOf(addr),
                                displayName = displayName,
                                senderAddress = if (direction == MessageDirection.OUTGOING) "Me" else addr,
                                body = body,
                                direction = direction,
                                transport = MessageTransport.SMS,
                                sentAtMs = sentAt,
                                receivedAtMs = receivedAt,
                                simSubscriptionId = subId,
                                simSlot = slotFor(subId),
                                isRead = isRead || direction == MessageDirection.OUTGOING
                            )
                        )

                        if (chunk.size >= SMS_CHUNK_SIZE) {
                            val (imp, skp) = repo.importHistoricalBatch(chunk, rebuildIndex = false)
                            totalImported += imp
                            totalSkipped += skp
                            chunk.clear()
                            repo.updateSyncProgress(
                                SyncProgress(
                                    isRunning = true,
                                    importedCount = totalImported,
                                    skippedDuplicates = totalSkipped,
                                    scannedCount = totalScanned,
                                    totalCount = maxOf(totalExpected, totalScanned),
                                    statusText = "Importing SMS ($smsDone / ${maxOf(smsTotal, smsDone)}) · $totalImported added…"
                                )
                            )
                        }
                    }

                    if (chunk.isNotEmpty()) {
                        val (imp, skp) = repo.importHistoricalBatch(chunk, rebuildIndex = false)
                        totalImported += imp
                        totalSkipped += skp
                        chunk.clear()
                        repo.updateSyncProgress(
                            SyncProgress(
                                isRunning = true,
                                importedCount = totalImported,
                                skippedDuplicates = totalSkipped,
                                scannedCount = totalScanned,
                                totalCount = maxOf(totalExpected, totalScanned),
                                statusText = "SMS done ($smsDone) · scanning MMS…"
                            )
                        )
                    }
                }
            } catch (t: Throwable) {
                firstError = "SMS read failed: ${t.localizedMessage ?: t.javaClass.simpleName}"
            }

            // ----------------------------------------------------------------
            // Pass 2: Stream MMS & Google Messages RCS-mirrored threads
            // ----------------------------------------------------------------
            val mmsFullProjection = arrayOf(
                Telephony.Mms._ID,
                Telephony.Mms.THREAD_ID,
                Telephony.Mms.DATE,
                Telephony.Mms.DATE_SENT,
                Telephony.Mms.READ,
                Telephony.Mms.MESSAGE_BOX,
                Telephony.Mms.SUBSCRIPTION_ID
            )
            val mmsMinimalProjection = arrayOf(
                Telephony.Mms._ID,
                Telephony.Mms.THREAD_ID,
                Telephony.Mms.DATE,
                Telephony.Mms.READ,
                Telephony.Mms.MESSAGE_BOX
            )

            try {
                val mmsCursor = queryWithFallback(
                    appContext,
                    Telephony.Mms.CONTENT_URI,
                    mmsFullProjection,
                    mmsMinimalProjection,
                    "${Telephony.Mms.DATE} DESC"
                )
                mmsCursor?.use { cursor ->
                    if (mmsTotal == 0 && cursor.count > 0) {
                        mmsTotal = minOf(cursor.count, MAX_MMS_ROWS)
                        totalExpected = smsTotal + mmsTotal
                    }
                    val idIdx = cursor.getColumnIndex(Telephony.Mms._ID)
                    val threadIdx = cursor.getColumnIndex(Telephony.Mms.THREAD_ID)
                    val dateIdx = cursor.getColumnIndex(Telephony.Mms.DATE)
                    val dateSentIdx = cursor.getColumnIndex(Telephony.Mms.DATE_SENT)
                    val readIdx = cursor.getColumnIndex(Telephony.Mms.READ)
                    val boxIdx = cursor.getColumnIndex(Telephony.Mms.MESSAGE_BOX)
                    val subIdx = cursor.getColumnIndex(Telephony.Mms.SUBSCRIPTION_ID)

                    val chunk = ArrayList<HistoricalMessageInput>(MMS_CHUNK_SIZE)
                    var mmsDone = 0

                    while (cursor.moveToNext() && mmsDone < MAX_MMS_ROWS) {
                        mmsDone++
                        totalScanned++
                        val msgBox = if (boxIdx >= 0) cursor.getInt(boxIdx) else Telephony.Mms.MESSAGE_BOX_INBOX
                        val direction = when (msgBox) {
                            Telephony.Mms.MESSAGE_BOX_INBOX -> MessageDirection.INCOMING
                            Telephony.Mms.MESSAGE_BOX_SENT,
                            Telephony.Mms.MESSAGE_BOX_OUTBOX -> MessageDirection.OUTGOING
                            else -> continue
                        }
                        val mmsId = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                        val threadId = if (threadIdx >= 0) cursor.getLong(threadIdx).takeIf { it > 0L } else null
                        val rawDate = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                        val rawSent = if (dateSentIdx >= 0) cursor.getLong(dateSentIdx) else 0L
                        val receivedAt = normalizeEpochMs(rawDate)
                        val sentAt = if (rawSent > 0L) normalizeEpochMs(rawSent) else receivedAt
                        val isRead = if (readIdx >= 0) cursor.getInt(readIdx) == 1 else true
                        val subId = if (subIdx >= 0) cursor.getInt(subIdx).takeIf { it >= 0 } else null

                        val (fromAddr, participants) = loadMmsAddresses(appContext, mmsId, selfKeys)
                        val (bodyText, attachments) = loadMmsParts(appContext, mmsId)
                        if (bodyText.isNotBlank() || attachments.isNotEmpty()) {
                            val cleanParticipants = participants.ifEmpty {
                                listOfNotNull(fromAddr?.takeIf { it.isNotBlank() }).ifEmpty { listOf("MMS") }
                            }
                            val displayName = buildGroupOrContactName(
                                appContext,
                                cleanParticipants,
                                hasContacts,
                                contactCache
                            )

                            chunk.add(
                                HistoricalMessageInput(
                                    androidMsgId = mmsId,
                                    androidThreadId = threadId,
                                    participants = cleanParticipants,
                                    displayName = displayName,
                                    senderAddress = if (direction == MessageDirection.OUTGOING) "Me" else (fromAddr ?: cleanParticipants.first()),
                                    body = bodyText,
                                    direction = direction,
                                    transport = MessageTransport.MMS,
                                    sentAtMs = sentAt,
                                    receivedAtMs = receivedAt,
                                    simSubscriptionId = subId,
                                    simSlot = slotFor(subId),
                                    isRead = isRead || direction == MessageDirection.OUTGOING,
                                    attachments = attachments
                                )
                            )
                        }

                        if (chunk.size >= MMS_CHUNK_SIZE) {
                            val (imp, skp) = repo.importHistoricalBatch(chunk, rebuildIndex = false)
                            totalImported += imp
                            totalSkipped += skp
                            chunk.clear()
                            repo.updateSyncProgress(
                                SyncProgress(
                                    isRunning = true,
                                    importedCount = totalImported,
                                    skippedDuplicates = totalSkipped,
                                    scannedCount = totalScanned,
                                    totalCount = maxOf(totalExpected, totalScanned),
                                    statusText = "Scanning MMS & media ($mmsDone / ${maxOf(mmsTotal, mmsDone)}) · $totalImported added…"
                                )
                            )
                        } else if (mmsDone % 20 == 0) {
                            repo.updateSyncProgress(
                                SyncProgress(
                                    isRunning = true,
                                    importedCount = totalImported,
                                    skippedDuplicates = totalSkipped,
                                    scannedCount = totalScanned,
                                    totalCount = maxOf(totalExpected, totalScanned),
                                    statusText = "Scanning MMS & media ($mmsDone / ${maxOf(mmsTotal, mmsDone)}) · $totalImported added…"
                                )
                            )
                        }
                    }

                    if (chunk.isNotEmpty()) {
                        val (imp, skp) = repo.importHistoricalBatch(chunk, rebuildIndex = false)
                        totalImported += imp
                        totalSkipped += skp
                        chunk.clear()
                    }
                }
            } catch (t: Throwable) {
                val msg = "MMS read failed: ${t.localizedMessage ?: t.javaClass.simpleName}"
                firstError = if (firstError == null) msg else "$firstError · $msg"
            }

            // ----------------------------------------------------------------
            // Pass 3: Single final index rebuild for rotary search & previews
            // ----------------------------------------------------------------
            repo.updateSyncProgress(
                SyncProgress(
                    isRunning = true,
                    importedCount = totalImported,
                    skippedDuplicates = totalSkipped,
                    scannedCount = totalScanned,
                    totalCount = maxOf(totalExpected, totalScanned),
                    statusText = "Indexing photos, videos, files & addresses…"
                )
            )
            runCatching { repo.rebuildEntityIndex() }

            val finalStatus = when {
                firstError != null && totalImported == 0 -> firstError
                totalImported == 0 && totalSkipped == 0 -> "No SMS or MMS messages found on this device"
                else -> "Done · $totalImported imported, $totalSkipped duplicates skipped"
            }
            repo.updateSyncProgress(
                SyncProgress(
                    isRunning = false,
                    importedCount = totalImported,
                    skippedDuplicates = totalSkipped,
                    scannedCount = totalScanned,
                    totalCount = maxOf(totalExpected, totalScanned),
                    statusText = finalStatus,
                    errorMessage = if (totalImported == 0) firstError else null,
                    completedAtMs = System.currentTimeMillis()
                )
            )
            return firstError == null || totalImported > 0
        }

        private fun queryCount(appContext: Context, uri: Uri, cap: Int): Int {
            return runCatching {
                appContext.contentResolver.query(uri, arrayOf("_id"), null, null, null)?.use { c ->
                    minOf(c.count.coerceAtLeast(0), cap)
                } ?: 0
            }.getOrDefault(0)
        }

        private fun queryWithFallback(
            appContext: Context,
            uri: Uri,
            fullProjection: Array<String>,
            minimalProjection: Array<String>,
            sortOrder: String
        ): Cursor? {
            return try {
                appContext.contentResolver.query(uri, fullProjection, null, null, sortOrder)
            } catch (_: IllegalArgumentException) {
                appContext.contentResolver.query(uri, minimalProjection, null, null, sortOrder)
            }
        }

        private fun normalizeEpochMs(raw: Long): Long {
            if (raw <= 0L) return System.currentTimeMillis()
            // Telephony.Mms.DATE is stored in seconds on Android
            return if (raw < 10_000_000_000L) raw * 1000L else raw
        }

        private fun loadMmsAddresses(
            appContext: Context,
            mmsId: Long,
            selfKeys: Set<String>
        ): Pair<String?, List<String>> {
            var fromAddr: String? = null
            val participants = LinkedHashSet<String>()
            val uri = Uri.parse("content://mms/$mmsId/addr")
            runCatching {
                appContext.contentResolver.query(
                    uri,
                    arrayOf("address", "type"),
                    null,
                    null,
                    null
                )?.use { c ->
                    val addrIdx = c.getColumnIndex("address")
                    val typeIdx = c.getColumnIndex("type")
                    while (c.moveToNext()) {
                        val addr = (if (addrIdx >= 0) c.getString(addrIdx) else null)?.trim().orEmpty()
                        if (addr.isEmpty() || addr.equals("insert-address-token", ignoreCase = true)) continue
                        val type = if (typeIdx >= 0) c.getInt(typeIdx) else 0
                        val key = canonicalPhoneMatchKey(addr)
                        if (type == MMS_ADDR_TYPE_FROM) {
                            if (key !in selfKeys) {
                                fromAddr = addr
                                participants.add(addr)
                            }
                        } else if (type == MMS_ADDR_TYPE_TO || type == MMS_ADDR_TYPE_CC) {
                            if (key !in selfKeys) {
                                participants.add(addr)
                            }
                        }
                    }
                }
            }
            return fromAddr to participants.toList()
        }

        private fun loadMmsParts(appContext: Context, mmsId: Long): Pair<String, List<Attachment>> {
            val textParts = mutableListOf<String>()
            val attachments = mutableListOf<Attachment>()
            val partUri = Uri.parse("content://mms/part")
            runCatching {
                appContext.contentResolver.query(
                    partUri,
                    arrayOf("_id", "ct", "name", "cl", "text"),
                    "mid = ?",
                    arrayOf(mmsId.toString()),
                    null
                )?.use { c ->
                    val idIdx = c.getColumnIndex("_id")
                    val ctIdx = c.getColumnIndex("ct")
                    val nameIdx = c.getColumnIndex("name")
                    val clIdx = c.getColumnIndex("cl")
                    val textIdx = c.getColumnIndex("text")
                    while (c.moveToNext()) {
                        val partId = if (idIdx >= 0) c.getLong(idIdx) else continue
                        val mime = (if (ctIdx >= 0) c.getString(ctIdx) else null).orEmpty().lowercase()
                        if (mime.isEmpty() || mime == "application/smil") continue

                        if (mime == "text/plain") {
                            val inline = if (textIdx >= 0) c.getString(textIdx) else null
                            val content = inline?.takeIf { it.isNotEmpty() } ?: readPartStream(appContext, partId)
                            if (!content.isNullOrBlank()) textParts.add(content.trim())
                        } else {
                            val rawName = (if (nameIdx >= 0) c.getString(nameIdx) else null)
                                ?.takeIf { it.isNotBlank() }
                                ?: (if (clIdx >= 0) c.getString(clIdx) else null)?.takeIf { it.isNotBlank() }
                                ?: "mms_${partId}.${extensionForMime(mime)}"
                            attachments.add(
                                Attachment(
                                    id = "mms_part_$partId",
                                    messageId = "mms_$mmsId",
                                    mimeType = mime,
                                    fileName = rawName,
                                    localUri = "content://mms/part/$partId",
                                    byteSize = 0L
                                )
                            )
                        }
                    }
                }
            }
            return textParts.joinToString("\n") to attachments
        }

        private fun readPartStream(appContext: Context, partId: Long): String? = runCatching {
            val uri = Uri.parse("content://mms/part/$partId")
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            }
        }.getOrNull()

        private fun extensionForMime(mime: String): String = when {
            mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
            mime.contains("png") -> "png"
            mime.contains("gif") -> "gif"
            mime.contains("webp") -> "webp"
            mime.contains("pdf") -> "pdf"
            mime.contains("3gpp") -> "3gp"
            mime.contains("quicktime") -> "mov"
            mime.contains("webm") -> "webm"
            mime.startsWith("video/") -> "mp4"
            mime.contains("vcard") -> "vcf"
            else -> "bin"
        }

        private fun resolveContactName(
            appContext: Context,
            address: String,
            cache: MutableMap<String, String?>
        ): String? {
            val key = canonicalPhoneMatchKey(address)
            if (key.isEmpty() || address.any { it.isLetter() }) return null
            if (cache.containsKey(key)) return cache[key]
            val name = runCatching {
                val lookupUri = Uri.withAppendedPath(
                    ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(address)
                )
                appContext.contentResolver.query(
                    lookupUri,
                    arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { c ->
                    if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
                }
            }.getOrNull()
            cache[key] = name
            return name
        }

        private fun buildGroupOrContactName(
            appContext: Context,
            participants: List<String>,
            hasContacts: Boolean,
            cache: MutableMap<String, String?>
        ): String? {
            val names = participants.map { p ->
                if (hasContacts) resolveContactName(appContext, p, cache) ?: p else p
            }
            return when {
                participants.size == 1 -> if (hasContacts) resolveContactName(appContext, participants.first(), cache) else null
                names.size <= 3 -> names.joinToString(", ")
                else -> "${names.take(2).joinToString(", ")} & ${names.size - 2} more"
            }
        }
    }
}
