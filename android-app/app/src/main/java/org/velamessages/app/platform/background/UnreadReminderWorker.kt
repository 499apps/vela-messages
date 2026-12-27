package org.velamessages.app.platform.background

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.velamessages.app.VelaApplication
import org.velamessages.app.platform.notifications.VelaNotificationManager
import java.util.concurrent.TimeUnit

/**
 * Textra-style repeat reminder worker for unread VIP or customized conversations.
 */
class UnreadReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? VelaApplication ?: return Result.success()
        val repo = app.repository
        val unreadConvs = repo.conversations.value.filter { it.unreadCount > 0 && it.deletedAtMs == null && !it.isMuted }

        for (conv in unreadConvs) {
            val custom = repo.customizationFor(conv.id)
            val interval = custom.repeatReminderMinutes ?: 0
            if (custom.isVip || interval > 0) {
                VelaNotificationManager.showUnreadReminder(
                    context = applicationContext,
                    conversationId = conv.id,
                    title = conv.title,
                    preview = conv.lastMessagePreview,
                    isVaultLocked = conv.isVaultLocked,
                    settings = repo.settings.value
                )
            }
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "vela_unread_reminders"

        fun schedulePeriodic(context: Context) {
            val req = PeriodicWorkRequestBuilder<UnreadReminderWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
