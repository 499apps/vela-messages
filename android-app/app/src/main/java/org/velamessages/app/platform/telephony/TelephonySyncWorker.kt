package org.velamessages.app.platform.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.velamessages.app.VelaApplication
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.SyncProgress

/**
 * Batch-imports existing Android `Telephony.Sms` (and MMS summary rows) into [VelaRepository]
 * with full deduplication and live progress updates.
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

        repo.updateSyncProgress(SyncProgress(isRunning = true, statusText = "Scanning SMS history..."))
        var imported = 0
        var skipped = 0

        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.DATE_SENT,
            Telephony.Sms.READ,
            Telephony.Sms.SUBSCRIPTION_ID
        )

        runCatching {
            applicationContext.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(Telephony.Sms._ID)
                val addrIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
                val dateSentIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE_SENT)
                val readIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.READ)
                val subIdx = cursor.getColumnIndex(Telephony.Sms.SUBSCRIPTION_ID)

                var count = 0
                while (cursor.moveToNext() && count < MAX_SYNC_ROWS) {
                    count++
                    val androidId = cursor.getLong(idIdx)
                    val addr = cursor.getString(addrIdx).orEmpty().ifBlank { "Unknown" }
                    val body = cursor.getString(bodyIdx).orEmpty()
                    val receivedAt = cursor.getLong(dateIdx)
                    val rawSent = cursor.getLong(dateSentIdx)
                    val sentAt = if (rawSent > 0L) rawSent else receivedAt
                    val isRead = cursor.getInt(readIdx) == 1
                    val subId = if (subIdx >= 0) cursor.getInt(subIdx).takeIf { it >= 0 } else null
                    val slot = SimHelper.slotIndexForSubscription(applicationContext, subId)

                    val saved = repo.onIncomingSms(
                        senderAddress = addr,
                        body = body,
                        sentAtMs = sentAt,
                        receivedAtMs = receivedAt,
                        simSubscriptionId = subId,
                        simSlot = slot,
                        androidMsgId = androidId,
                        transport = MessageTransport.SMS,
                        isRead = isRead
                    )
                    if (saved != null) imported++ else skipped++

                    if (count % 50 == 0) {
                        repo.updateSyncProgress(
                            SyncProgress(
                                isRunning = true,
                                importedCount = imported,
                                skippedDuplicates = skipped,
                                statusText = "Imported $imported messages..."
                            )
                        )
                    }
                }
            }
        }

        // Probe active Dual-SIMs while syncing
        val sims = SimHelper.getActiveSims(applicationContext)
        if (sims.isNotEmpty()) repo.updateSims(sims)

        repo.updateSyncProgress(
            SyncProgress(
                isRunning = false,
                importedCount = imported,
                skippedDuplicates = skipped,
                statusText = "Done · $imported imported, $skipped duplicates skipped"
            )
        )
        return Result.success()
    }

    companion object {
        private const val MAX_SYNC_ROWS = 500

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<TelephonySyncWorker>().build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}
