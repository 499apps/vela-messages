package org.velamessages.app.platform.background

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.velamessages.app.VelaApplication
import java.util.concurrent.TimeUnit

/**
 * Periodic cleanup of expired OTP messages and 30-day soft-deleted Trash Bin entries.
 */
class OtpAutoDeleteWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? VelaApplication ?: return Result.success()
        app.repository.purgeExpiredTrashAndOtps()
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "vela_otp_trash_cleanup"

        fun schedulePeriodic(context: Context) {
            val req = PeriodicWorkRequestBuilder<OtpAutoDeleteWorker>(6, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
