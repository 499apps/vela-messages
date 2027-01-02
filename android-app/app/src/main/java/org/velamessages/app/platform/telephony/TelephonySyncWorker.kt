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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.velamessages.app.VelaApplication
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.HistoricalMessageInput
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.SyncProgress
import org.velamessages.app.data.canonicalPhoneMatchKey
import org.velamessages.app.data.inferOwnPhoneNumberFromIncomingMms
import org.velamessages.app.data.resolveIncomingMmsParticipants
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap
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
        private const val SMS_CHUNK_SIZE = 250
        private const val MMS_CHUNK_SIZE = 80
        private const val MMS_PARALLELISM = 6
        private const val MMS_ADDR_TYPE_FROM = 137
        private const val MMS_ADDR_TYPE_CC = 130
        private const val MMS_ADDR_TYPE_TO = 151

        private data class MmsHeaderRow(
            val mmsId: Long,
            val threadId: Long?,
            val direction: MessageDirection,
            val sentAtMs: Long,
            val receivedAtMs: Long,
            val isRead: Boolean,
            val subId: Int?
        )

        private data class RawMmsPart(
            val partId: Long,
            val mimeType: String,
            val rawName: String,
            val inlineText: String?
        )

        private val importScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val importRunning = AtomicBoolean(false)

        /**
         * Launches an immediate streaming import on `Dispatchers.IO` ONLY when [userApproved] is true.
         * Strictly one-time: refuses to re-run after [org.velamessages.app.data.AppSettings.initialHistoryImportCompleted]
         * unless [forceResync] is explicitly requested by the user.
         *
         * @return `true` if a new import started, `false` if blocked (unapproved, already completed, or already running).
         */
        fun startImmediate(
            context: Context,
            userApproved: Boolean = false,
            forceResync: Boolean = false
        ): Boolean {
            if (!userApproved) return false
            val appContext = context.applicationContext
            val app = appContext as? VelaApplication
            if (app != null && !forceResync && app.repository.settings.value.initialHistoryImportCompleted) {
                return false
            }
            if (!importRunning.compareAndSet(false, true)) {
                return false
            }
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
            return true
        }

        /** Guarded no-op wrapper — historical import is strictly user-approved and one-time. */
        fun enqueue(context: Context) {
            startImmediate(context, userApproved = false, forceResync = false)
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

        private suspend fun runImportInternal(appContext: Context): Boolean {
            val app = appContext as? VelaApplication ?: return false
            val repo = app.repository

            // Ensure existing SQLite messages & dedup keys are hydrated before checking duplicates
            repo.isHydrating.first { !it }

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
            val ownNumbers = runCatching { SimHelper.getOwnPhoneNumbers(appContext) }.getOrDefault(emptySet()) +
                sims.mapNotNull { it.phoneNumber }
            val selfKeys = ownNumbers
                .map { canonicalPhoneMatchKey(it) }
                .filter { it.isNotEmpty() }
                .toSet()

            // Bulk preload ALL contacts in ONE single ContentResolver query (eliminates hundreds/thousands of Binder IPCs)
            val contactCache = ConcurrentHashMap<String, String?>()
            val contactsPreloaded = if (hasContacts) preloadAllContactNames(appContext, contactCache) else false
            val slotCache = ConcurrentHashMap<Int, Int>()

            fun slotFor(subId: Int?): Int? {
                if (subId == null) return null
                slotCache[subId]?.let { return if (it >= 0) it else null }
                val resolved = runCatching { SimHelper.slotIndexForSubscription(appContext, subId) }.getOrNull()
                slotCache[subId] = resolved ?: -1
                return resolved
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
                        // Early dedup short-circuit: zero contact lookup / allocation for already-imported SMS
                        if (androidId > 0L && repo.hasDedupKey("sms:$androidId")) {
                            totalSkipped++
                            continue
                        }
                        val threadId = if (threadIdx >= 0) cursor.getLong(threadIdx).takeIf { it > 0L } else null
                        val addr = (if (addrIdx >= 0) cursor.getString(addrIdx) else null).orEmpty().ifBlank { "Unknown" }
                        val body = (if (bodyIdx >= 0) cursor.getString(bodyIdx) else null).orEmpty()
                        val rawDate = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                        val rawSent = if (dateSentIdx >= 0) cursor.getLong(dateSentIdx) else 0L
                        val receivedAt = normalizeEpochMs(rawDate)
                        val sentAt = if (rawSent > 0L) normalizeEpochMs(rawSent) else receivedAt
                        val isRead = if (readIdx >= 0) cursor.getInt(readIdx) == 1 else true
                        val subId = if (subIdx >= 0) cursor.getInt(subIdx).takeIf { it >= 0 } else null
                        val displayName = if (hasContacts) {
                            resolveContactName(appContext, addr, contactCache, contactsPreloaded)
                        } else null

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
                            val (imp, skp) = repo.importHistoricalBatch(chunk, rebuildIndex = false, persist = false)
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
                        val (imp, skp) = repo.importHistoricalBatch(chunk, rebuildIndex = false, persist = false)
                        totalImported += imp
                        totalSkipped += skp
                        chunk.clear()
                    }
                    // Single incremental SQLite flush for entire SMS pass
                    repo.flushConversationsToDisk()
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
            } catch (t: Throwable) {
                firstError = "SMS read failed: ${t.localizedMessage ?: t.javaClass.simpleName}"
            }

            // ----------------------------------------------------------------
            // Pass 2: Read light MMS headers -> skip duplicates -> batched parts -> parallel worker pool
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
                val pendingHeaders = ArrayList<MmsHeaderRow>(minOf(mmsTotal.coerceAtLeast(64), MAX_MMS_ROWS))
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

                    var mmsSeen = 0
                    while (cursor.moveToNext() && mmsSeen < MAX_MMS_ROWS) {
                        mmsSeen++
                        totalScanned++
                        val msgBox = if (boxIdx >= 0) cursor.getInt(boxIdx) else Telephony.Mms.MESSAGE_BOX_INBOX
                        val direction = when (msgBox) {
                            Telephony.Mms.MESSAGE_BOX_INBOX -> MessageDirection.INCOMING
                            Telephony.Mms.MESSAGE_BOX_SENT,
                            Telephony.Mms.MESSAGE_BOX_OUTBOX -> MessageDirection.OUTGOING
                            else -> continue
                        }
                        val mmsId = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                        // Early dedup short-circuit: ZERO addr/part Binder IPC calls for already-imported MMS
                        if (repo.hasDedupKey("mms:$mmsId")) {
                            totalSkipped++
                            continue
                        }
                        val threadId = if (threadIdx >= 0) cursor.getLong(threadIdx).takeIf { it > 0L } else null
                        val rawDate = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                        val rawSent = if (dateSentIdx >= 0) cursor.getLong(dateSentIdx) else 0L
                        val receivedAt = normalizeEpochMs(rawDate)
                        val sentAt = if (rawSent > 0L) normalizeEpochMs(rawSent) else receivedAt
                        val isRead = if (readIdx >= 0) cursor.getInt(readIdx) == 1 else true
                        val subId = if (subIdx >= 0) cursor.getInt(subIdx).takeIf { it >= 0 } else null

                        pendingHeaders.add(
                            MmsHeaderRow(
                                mmsId = mmsId,
                                threadId = threadId,
                                direction = direction,
                                sentAtMs = sentAt,
                                receivedAtMs = receivedAt,
                                isRead = isRead,
                                subId = subId
                            )
                        )
                    }
                }

                if (pendingHeaders.isNotEmpty()) {
                    val semaphore = Semaphore(MMS_PARALLELISM)
                    var hydratedDone = 0
                    val totalNewMms = pendingHeaders.size

                    for (batch in pendingHeaders.chunked(MMS_CHUNK_SIZE)) {
                        // Single batched `mid IN (...)` query for all parts in this batch (OEM fallback if rejected)
                        val batchedParts = loadMmsPartsBatch(appContext, batch.map { it.mmsId })

                        val hydratedItems = coroutineScope {
                            batch.map { header ->
                                async(Dispatchers.IO) {
                                    semaphore.withPermit {
                                        val (fromAddr, participants, inferredOwn) = loadMmsAddresses(
                                            appContext,
                                            header.mmsId,
                                            selfKeys,
                                            header.direction
                                        )
                                        if (inferredOwn != null && selfKeys.isEmpty()) {
                                            repo.recordOwnPhoneNumber(inferredOwn)
                                        }
                                        val (bodyText, attachments) = if (batchedParts != null) {
                                            materializeMmsParts(appContext, header.mmsId, batchedParts[header.mmsId].orEmpty())
                                        } else {
                                            loadMmsParts(appContext, header.mmsId)
                                        }
                                        if (bodyText.isBlank() && attachments.isEmpty()) {
                                            return@withPermit null
                                        }
                                        val cleanParticipants = participants.ifEmpty {
                                            listOfNotNull(fromAddr?.takeIf { it.isNotBlank() }).ifEmpty { listOf("MMS") }
                                        }
                                        val displayName = buildGroupOrContactName(
                                            appContext,
                                            cleanParticipants,
                                            hasContacts,
                                            contactCache,
                                            contactsPreloaded
                                        )
                                        HistoricalMessageInput(
                                            androidMsgId = header.mmsId,
                                            androidThreadId = header.threadId,
                                            participants = cleanParticipants,
                                            displayName = displayName,
                                            senderAddress = if (header.direction == MessageDirection.OUTGOING) "Me"
                                            else (fromAddr ?: cleanParticipants.first()),
                                            body = bodyText,
                                            direction = header.direction,
                                            transport = MessageTransport.MMS,
                                            sentAtMs = header.sentAtMs,
                                            receivedAtMs = header.receivedAtMs,
                                            simSubscriptionId = header.subId,
                                            simSlot = slotFor(header.subId),
                                            isRead = header.isRead || header.direction == MessageDirection.OUTGOING,
                                            attachments = attachments
                                        )
                                    }
                                }
                            }.awaitAll().filterNotNull()
                        }

                        hydratedDone += batch.size
                        if (hydratedItems.isNotEmpty()) {
                            val (imp, skp) = repo.importHistoricalBatch(
                                hydratedItems,
                                rebuildIndex = false,
                                persist = false
                            )
                            totalImported += imp
                            totalSkipped += skp
                        }
                        repo.updateSyncProgress(
                            SyncProgress(
                                isRunning = true,
                                importedCount = totalImported,
                                skippedDuplicates = totalSkipped,
                                scannedCount = totalScanned,
                                totalCount = maxOf(totalExpected, totalScanned),
                                statusText = "Importing MMS & media ($hydratedDone / $totalNewMms new · ${MMS_PARALLELISM}× parallel)…"
                            )
                        )
                    }
                    // Single incremental SQLite flush for entire MMS pass
                    repo.flushConversationsToDisk()
                }
            } catch (t: Throwable) {
                val msg = "MMS read failed: ${t.localizedMessage ?: t.javaClass.simpleName}"
                firstError = if (firstError == null) msg else "$firstError · $msg"
            }

            // ----------------------------------------------------------------
            // Pass 3: Single final index rebuild off main thread for rotary search & previews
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
            runCatching { withContext(Dispatchers.Default) { repo.rebuildEntityIndex() } }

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
            val succeeded = firstError == null || totalImported > 0
            if (succeeded) {
                repo.updateSettings {
                    it.copy(
                        initialHistoryImportCompleted = true,
                        initialImportPromptDismissed = true
                    )
                }
            }
            return succeeded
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
            selfKeys: Set<String>,
            direction: MessageDirection
        ): Triple<String?, List<String>, String?> {
            var fromAddr: String? = null
            val toCcAddrs = ArrayList<String>()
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
                        if (type == MMS_ADDR_TYPE_FROM) {
                            if (fromAddr == null) fromAddr = addr
                        } else if (type == MMS_ADDR_TYPE_TO || type == MMS_ADDR_TYPE_CC) {
                            toCcAddrs.add(addr)
                        }
                    }
                }
            }
            if (direction == MessageDirection.INCOMING) {
                val inferredOwn = inferOwnPhoneNumberFromIncomingMms(fromAddr, toCcAddrs)
                val resolved = resolveIncomingMmsParticipants(fromAddr, toCcAddrs, selfKeys)
                val cleanFrom = fromAddr?.takeUnless {
                    val k = canonicalPhoneMatchKey(it)
                    k.isNotEmpty() && k in selfKeys
                }
                return Triple(cleanFrom, resolved, inferredOwn)
            }
            val seen = LinkedHashSet<String>()
            val outgoingParts = ArrayList<String>()
            for (addr in toCcAddrs) {
                val key = canonicalPhoneMatchKey(addr)
                if (key.isNotEmpty() && key in selfKeys) continue
                if (seen.add(key.ifEmpty { addr.lowercase() })) {
                    outgoingParts.add(addr)
                }
            }
            val cleanFrom = fromAddr?.takeUnless {
                val k = canonicalPhoneMatchKey(it)
                k.isNotEmpty() && k in selfKeys
            }
            return Triple(cleanFrom, outgoingParts, null)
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

        private fun loadMmsPartsBatch(
            appContext: Context,
            mmsIds: List<Long>
        ): Map<Long, List<RawMmsPart>>? {
            if (mmsIds.isEmpty()) return emptyMap()
            return runCatching {
                val grouped = HashMap<Long, MutableList<RawMmsPart>>(mmsIds.size)
                val placeholders = mmsIds.joinToString(",") { "?" }
                val args = mmsIds.map { it.toString() }.toTypedArray()
                val partUri = Uri.parse("content://mms/part")
                appContext.contentResolver.query(
                    partUri,
                    arrayOf("mid", "_id", "ct", "name", "cl", "text"),
                    "mid IN ($placeholders)",
                    args,
                    null
                )?.use { c ->
                    val midIdx = c.getColumnIndex("mid")
                    val idIdx = c.getColumnIndex("_id")
                    val ctIdx = c.getColumnIndex("ct")
                    val nameIdx = c.getColumnIndex("name")
                    val clIdx = c.getColumnIndex("cl")
                    val textIdx = c.getColumnIndex("text")
                    while (c.moveToNext()) {
                        val mid = if (midIdx >= 0) c.getLong(midIdx) else continue
                        val partId = if (idIdx >= 0) c.getLong(idIdx) else continue
                        val mime = (if (ctIdx >= 0) c.getString(ctIdx) else null).orEmpty().lowercase()
                        if (mime.isEmpty() || mime == "application/smil") continue
                        val rawName = (if (nameIdx >= 0) c.getString(nameIdx) else null)
                            ?.takeIf { it.isNotBlank() }
                            ?: (if (clIdx >= 0) c.getString(clIdx) else null)?.takeIf { it.isNotBlank() }
                            ?: "mms_${partId}.${extensionForMime(mime)}"
                        val inline = if (textIdx >= 0) c.getString(textIdx) else null
                        grouped.getOrPut(mid) { ArrayList(2) }.add(
                            RawMmsPart(
                                partId = partId,
                                mimeType = mime,
                                rawName = rawName,
                                inlineText = inline
                            )
                        )
                    }
                }
                grouped
            }.getOrNull()
        }

        private fun materializeMmsParts(
            appContext: Context,
            mmsId: Long,
            rawParts: List<RawMmsPart>
        ): Pair<String, List<Attachment>> {
            if (rawParts.isEmpty()) return "" to emptyList()
            val textParts = mutableListOf<String>()
            val attachments = mutableListOf<Attachment>()
            for (part in rawParts) {
                if (part.mimeType == "text/plain") {
                    val content = part.inlineText?.takeIf { it.isNotEmpty() }
                        ?: readPartStream(appContext, part.partId)
                    if (!content.isNullOrBlank()) textParts.add(content.trim())
                } else {
                    attachments.add(
                        Attachment(
                            id = "mms_part_${part.partId}",
                            messageId = "mms_$mmsId",
                            mimeType = part.mimeType,
                            fileName = part.rawName,
                            localUri = "content://mms/part/${part.partId}",
                            byteSize = 0L
                        )
                    )
                }
            }
            return textParts.joinToString("\n") to attachments
        }

        private fun preloadAllContactNames(
            appContext: Context,
            cache: ConcurrentHashMap<String, String?>
        ): Boolean {
            return runCatching {
                appContext.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
                    ),
                    null,
                    null,
                    null
                )?.use { c ->
                    val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    while (c.moveToNext()) {
                        val number = (if (numIdx >= 0) c.getString(numIdx) else null)?.trim().orEmpty()
                        val name = (if (nameIdx >= 0) c.getString(nameIdx) else null)?.trim()
                        if (number.isEmpty() || name.isNullOrEmpty()) continue
                        val key = canonicalPhoneMatchKey(number)
                        if (key.isNotEmpty()) {
                            cache.putIfAbsent(key, name)
                        }
                    }
                }
                true
            }.getOrDefault(false)
        }

        private fun resolveContactName(
            appContext: Context,
            address: String,
            cache: ConcurrentHashMap<String, String?>,
            preloaded: Boolean
        ): String? {
            val key = canonicalPhoneMatchKey(address)
            if (key.isEmpty() || address.any { it.isLetter() }) return null
            cache[key]?.let { return it }
            if (preloaded) return null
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
            if (name != null) cache[key] = name
            return name
        }

        private fun buildGroupOrContactName(
            appContext: Context,
            participants: List<String>,
            hasContacts: Boolean,
            cache: ConcurrentHashMap<String, String?>,
            preloaded: Boolean
        ): String? {
            val names = participants.map { p ->
                if (hasContacts) resolveContactName(appContext, p, cache, preloaded) ?: p else p
            }
            return when {
                participants.size == 1 -> if (hasContacts) {
                    resolveContactName(appContext, participants.first(), cache, preloaded)
                } else null
                names.size <= 3 -> names.joinToString(", ")
                else -> "${names.take(2).joinToString(", ")} & ${names.size - 2} more"
            }
        }
    }
}
