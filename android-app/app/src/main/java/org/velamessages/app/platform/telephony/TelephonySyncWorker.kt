package org.velamessages.app.platform.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Telephony
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.velamessages.app.VelaApplication
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.HistoricalMessageInput
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.SyncProgress
import org.velamessages.app.data.canonicalPhoneMatchKey
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Full offline history importer reading BOTH:
 * 1. `Telephony.Sms` (INBOX + SENT + OUTBOX + QUEUED)
 * 2. `Telephony.Mms` (including Google Messages RCS-mirrored threads, group MMS, and real
 *    `content://mms/part/<id>` photo/PDF/file attachments)
 *
 * Resolves real contact names via `ContactsContract.PhoneLookup` when `READ_CONTACTS` is granted.
 */
class TelephonySyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? VelaApplication ?: return Result.failure()
        val repo = app.repository

        val hasReadSms = ContextCompat.checkSelfPermission(
            applicationContext,
            Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasReadSms) {
            repo.updateSyncProgress(
                SyncProgress(isRunning = false, statusText = "READ_SMS permission required")
            )
            return Result.failure()
        }

        val hasContacts = ContextCompat.checkSelfPermission(
            applicationContext,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED

        val sims = SimHelper.getActiveSims(applicationContext)
        if (sims.isNotEmpty()) repo.updateSims(sims)
        val selfKeys = sims.mapNotNull { it.phoneNumber }
            .map { canonicalPhoneMatchKey(it) }
            .filter { it.isNotEmpty() }
            .toSet()

        val contactCache = HashMap<String, String?>()
        val slotCache = HashMap<Int, Int?>()
        val collected = ArrayList<HistoricalMessageInput>(512)

        fun slotFor(subId: Int?): Int? {
            if (subId == null) return null
            return slotCache.getOrPut(subId) {
                SimHelper.slotIndexForSubscription(applicationContext, subId)
            }
        }

        // --------------------------------------------------------------------
        // Pass 1: SMS (INBOX + SENT + OUTBOX + QUEUED)
        // --------------------------------------------------------------------
        repo.updateSyncProgress(SyncProgress(isRunning = true, statusText = "Scanning SMS messages..."))
        runCatching {
            val smsProjection = arrayOf(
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
            applicationContext.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                smsProjection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(Telephony.Sms._ID)
                val threadIdx = cursor.getColumnIndex(Telephony.Sms.THREAD_ID)
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val dateSentIdx = cursor.getColumnIndex(Telephony.Sms.DATE_SENT)
                val readIdx = cursor.getColumnIndex(Telephony.Sms.READ)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
                val subIdx = cursor.getColumnIndex(Telephony.Sms.SUBSCRIPTION_ID)

                var count = 0
                while (cursor.moveToNext() && count < MAX_SMS_ROWS) {
                    val msgType = if (typeIdx >= 0) cursor.getInt(typeIdx) else Telephony.Sms.MESSAGE_TYPE_INBOX
                    val direction = when (msgType) {
                        Telephony.Sms.MESSAGE_TYPE_INBOX -> MessageDirection.INCOMING
                        Telephony.Sms.MESSAGE_TYPE_SENT,
                        Telephony.Sms.MESSAGE_TYPE_OUTBOX,
                        Telephony.Sms.MESSAGE_TYPE_QUEUED -> MessageDirection.OUTGOING
                        else -> continue // skip drafts / unknown
                    }
                    count++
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
                    val displayName = if (hasContacts) resolveContactName(addr, contactCache) else null

                    collected.add(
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
                }
            }
        }

        // --------------------------------------------------------------------
        // Pass 2: MMS & Google Messages RCS-mirrored threads + Attachments
        // --------------------------------------------------------------------
        repo.updateSyncProgress(SyncProgress(isRunning = true, statusText = "Scanning MMS & group threads..."))
        runCatching {
            val mmsProjection = arrayOf(
                Telephony.Mms._ID,
                Telephony.Mms.THREAD_ID,
                Telephony.Mms.DATE,
                Telephony.Mms.DATE_SENT,
                Telephony.Mms.READ,
                Telephony.Mms.MESSAGE_BOX,
                Telephony.Mms.SUBSCRIPTION_ID
            )
            applicationContext.contentResolver.query(
                Telephony.Mms.CONTENT_URI,
                mmsProjection,
                null,
                null,
                "${Telephony.Mms.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(Telephony.Mms._ID)
                val threadIdx = cursor.getColumnIndex(Telephony.Mms.THREAD_ID)
                val dateIdx = cursor.getColumnIndex(Telephony.Mms.DATE)
                val dateSentIdx = cursor.getColumnIndex(Telephony.Mms.DATE_SENT)
                val readIdx = cursor.getColumnIndex(Telephony.Mms.READ)
                val boxIdx = cursor.getColumnIndex(Telephony.Mms.MESSAGE_BOX)
                val subIdx = cursor.getColumnIndex(Telephony.Mms.SUBSCRIPTION_ID)

                var count = 0
                while (cursor.moveToNext() && count < MAX_MMS_ROWS) {
                    val msgBox = if (boxIdx >= 0) cursor.getInt(boxIdx) else Telephony.Mms.MESSAGE_BOX_INBOX
                    val direction = when (msgBox) {
                        Telephony.Mms.MESSAGE_BOX_INBOX -> MessageDirection.INCOMING
                        Telephony.Mms.MESSAGE_BOX_SENT,
                        Telephony.Mms.MESSAGE_BOX_OUTBOX -> MessageDirection.OUTGOING
                        else -> continue
                    }
                    count++
                    val mmsId = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                    val threadId = if (threadIdx >= 0) cursor.getLong(threadIdx).takeIf { it > 0L } else null
                    val rawDate = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                    val rawSent = if (dateSentIdx >= 0) cursor.getLong(dateSentIdx) else 0L
                    val receivedAt = normalizeEpochMs(rawDate)
                    val sentAt = if (rawSent > 0L) normalizeEpochMs(rawSent) else receivedAt
                    val isRead = if (readIdx >= 0) cursor.getInt(readIdx) == 1 else true
                    val subId = if (subIdx >= 0) cursor.getInt(subIdx).takeIf { it >= 0 } else null

                    val (fromAddr, participants) = loadMmsAddresses(mmsId, selfKeys)
                    val (bodyText, attachments) = loadMmsParts(mmsId)
                    if (bodyText.isBlank() && attachments.isEmpty()) continue

                    val cleanParticipants = participants.ifEmpty {
                        listOfNotNull(fromAddr?.takeIf { it.isNotBlank() }).ifEmpty { listOf("MMS") }
                    }
                    val displayName = buildGroupOrContactName(cleanParticipants, hasContacts, contactCache)

                    collected.add(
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
            }
        }

        // --------------------------------------------------------------------
        // Pass 3: Chunked batch import newest-first (single index rebuild per chunk)
        // --------------------------------------------------------------------
        collected.sortByDescending { it.receivedAtMs }
        var totalImported = 0
        var totalSkipped = 0
        collected.chunked(BATCH_SIZE).forEachIndexed { idx, chunk ->
            val (imp, skp) = repo.importHistoricalBatch(chunk)
            totalImported += imp
            totalSkipped += skp
            if (idx % 2 == 0) {
                repo.updateSyncProgress(
                    SyncProgress(
                        isRunning = true,
                        importedCount = totalImported,
                        skippedDuplicates = totalSkipped,
                        statusText = "Imported $totalImported messages..."
                    )
                )
            }
        }

        repo.updateSyncProgress(
            SyncProgress(
                isRunning = false,
                importedCount = totalImported,
                skippedDuplicates = totalSkipped,
                statusText = "Done · $totalImported imported, $totalSkipped duplicates skipped"
            )
        )
        return Result.success()
    }

    private fun normalizeEpochMs(raw: Long): Long {
        if (raw <= 0L) return System.currentTimeMillis()
        // Telephony.Mms.DATE is stored in seconds on Android
        return if (raw < 10_000_000_000L) raw * 1000L else raw
    }

    private fun loadMmsAddresses(mmsId: Long, selfKeys: Set<String>): Pair<String?, List<String>> {
        var fromAddr: String? = null
        val participants = LinkedHashSet<String>()
        val uri = Uri.parse("content://mms/$mmsId/addr")
        runCatching {
            applicationContext.contentResolver.query(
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

    private fun loadMmsParts(mmsId: Long): Pair<String, List<Attachment>> {
        val textParts = mutableListOf<String>()
        val attachments = mutableListOf<Attachment>()
        val partUri = Uri.parse("content://mms/part")
        runCatching {
            applicationContext.contentResolver.query(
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
                        val content = inline?.takeIf { it.isNotEmpty() } ?: readPartStream(partId)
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

    private fun readPartStream(partId: Long): String? = runCatching {
        val uri = Uri.parse("content://mms/part/$partId")
        applicationContext.contentResolver.openInputStream(uri)?.use { stream ->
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

    private fun resolveContactName(address: String, cache: MutableMap<String, String?>): String? {
        val key = canonicalPhoneMatchKey(address)
        if (key.isEmpty() || address.any { it.isLetter() }) return null
        if (cache.containsKey(key)) return cache[key]
        val name = runCatching {
            val lookupUri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(address)
            )
            applicationContext.contentResolver.query(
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
        participants: List<String>,
        hasContacts: Boolean,
        cache: MutableMap<String, String?>
    ): String? {
        val names = participants.map { p ->
            if (hasContacts) resolveContactName(p, cache) ?: p else p
        }
        return when {
            participants.size == 1 -> if (hasContacts) resolveContactName(participants.first(), cache) else null
            names.size <= 3 -> names.joinToString(", ")
            else -> "${names.take(2).joinToString(", ")} & ${names.size - 2} more"
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "vela_telephony_sync"
        private const val MAX_SMS_ROWS = 4000
        private const val MAX_MMS_ROWS = 2000
        private const val BATCH_SIZE = 200
        private const val MMS_ADDR_TYPE_FROM = 137
        private const val MMS_ADDR_TYPE_CC = 130
        private const val MMS_ADDR_TYPE_TO = 151

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<TelephonySyncWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}
