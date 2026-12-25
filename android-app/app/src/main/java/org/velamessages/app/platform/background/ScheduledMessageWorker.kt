package org.velamessages.app.platform.background

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.velamessages.app.VelaApplication
import org.velamessages.app.platform.telephony.SmsMmsSender
import java.util.concurrent.TimeUnit

/**
 * Dispatches due one-off and recurring scheduled messages via [SmsMmsSender].
 */
class ScheduledMessageWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? VelaApplication ?: return Result.success()
        val repo = app.repository
        val now = System.currentTimeMillis()
        val due = repo.getDueScheduledMessages(now)

        for (item in due) {
            val sim = repo.sims.value.firstOrNull { it.subscriptionId == item.simSubscriptionId }
                ?: repo.sims.value.firstOrNull()
            val msg = repo.queueOutgoingMessage(
                conversationId = item.conversationId,
                body = item.body,
                sim = sim,
                transport = item.transport,
                pendingUndo = false
            )
            val destination = item.recipientAddresses.firstOrNull()
            if (!destination.isNullOrBlank()) {
                SmsMmsSender.sendSms(
                    context = applicationContext,
                    messageId = msg.id,
                    destinationAddress = destination,
                    body = item.body,
                    subscriptionId = sim?.subscriptionId
                )
            }
            repo.markScheduledDispatched(item.id, now)
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "vela_scheduled_messages"

        fun schedulePeriodic(context: Context) {
            val req = PeriodicWorkRequestBuilder<ScheduledMessageWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
