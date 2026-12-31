package org.velamessages.app.platform.background

import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.velamessages.app.data.CloudBackupManager
import org.velamessages.app.data.CloudBackupSchedule
import org.velamessages.app.data.CloudBackupTarget
import org.velamessages.app.data.PersistedSnapshot
import org.velamessages.app.data.VelaBackupCrypto
import org.velamessages.app.data.VelaBackupMediaPacker
import org.velamessages.app.data.VelaLocalDatabase
import org.velamessages.app.platform.security.VelaKeystoreHelper
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * WorkManager worker that serializes (and optionally AES-256-GCM encrypts) a
 * [PersistedSnapshot] and writes it to every connected SAF [CloudBackupTarget].
 */
class CloudBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ctx = applicationContext
        val provider = snapshotProvider
        val snapshot = provider?.invoke(ctx)
            ?: VelaBackupMediaPacker.packAttachmentsForBackup(
                ctx,
                VelaLocalDatabase(ctx).use { it.loadSnapshot() }
            ).first
        val targets = snapshot.cloudTargets
        if (targets.isEmpty()) {
            return@withContext Result.success()
        }

        // NEVER read plaintext passphrases from WorkManager Data.
        // Prefer ephemeral in-memory passphrase for one-shot runs, then Android Keystore-wrapped secret.
        val ephemeralChars = pendingPassphraseRef.getAndSet(null)
        val passphrase = try {
            ephemeralChars?.let { String(it) }?.takeIf { it.isNotBlank() }
                ?: VelaKeystoreHelper.loadBackupPassphrase(ctx)
        } finally {
            ephemeralChars?.fill('\u0000')
        }
        val retentionCount = inputData.getInt(KEY_RETENTION_COUNT, DEFAULT_RETENTION_COUNT)
        val nowMs = System.currentTimeMillis()

        // Refuse silently writing unencrypted plaintext JSON to cloud-synced folders
        if (passphrase.isNullOrBlank() || passphrase.length < VelaBackupCrypto.MIN_PASSPHRASE_LENGTH) {
            val errorText = "Encrypted backup passphrase (${VelaBackupCrypto.MIN_PASSPHRASE_LENGTH}+ chars) required before uploading to cloud folders."
            val failedTargets = targets.map { it.copy(lastError = errorText) }
            persistTargetUpdates(ctx, failedTargets, hasExternalProvider = provider != null)
            return@withContext Result.failure()
        }

        val payloadBytes = try {
            VelaBackupCrypto.encryptSnapshot(snapshot, passphrase)
        } catch (ex: IllegalArgumentException) {
            val errorText = ex.message ?: "Invalid backup configuration"
            val failedTargets = targets.map { it.copy(lastError = errorText) }
            persistTargetUpdates(ctx, failedTargets, hasExternalProvider = provider != null)
            return@withContext Result.failure()
        }

        val fileName = CloudBackupManager.buildBackupFileName(encrypted = true, nowMs = nowMs)
        var successCount = 0
        val updatedTargets = ArrayList<CloudBackupTarget>(targets.size)

        for (target in targets) {
            val writeResult = CloudBackupManager.writeBackupToTreeUri(
                context = ctx,
                treeUri = Uri.parse(target.treeUri),
                fileName = fileName,
                bytes = payloadBytes,
                retentionCount = retentionCount
            )
            val updated = writeResult.fold(
                onSuccess = { byteCount ->
                    successCount++
                    target.copy(
                        lastBackupAtMs = nowMs,
                        lastBackupFileName = fileName,
                        lastBackupByteSize = byteCount,
                        lastError = null
                    )
                },
                onFailure = { error ->
                    target.copy(
                        lastError = error.message ?: error.javaClass.simpleName
                    )
                }
            )
            updatedTargets.add(updated)
        }

        persistTargetUpdates(ctx, updatedTargets, hasExternalProvider = provider != null)

        if (successCount > 0) Result.success() else Result.retry()
    }

    private fun persistTargetUpdates(
        context: Context,
        targets: List<CloudBackupTarget>,
        hasExternalProvider: Boolean
    ) {
        val listener = onTargetUpdated
        if (listener != null) {
            for (target in targets) {
                listener(context, target)
            }
        }
        if (!hasExternalProvider) {
            VelaLocalDatabase(context).use { it.saveCloudTargets(targets) }
        }
    }

    companion object {
        const val WORK_NAME_PERIODIC = "vela_cloud_backup_periodic"
        const val WORK_NAME_ONE_TIME = "vela_cloud_backup_now"
        const val KEY_RETENTION_COUNT = "retention_count"
        const val DEFAULT_RETENTION_COUNT = 5

        /** Ephemeral in-memory passphrase slot for one-shot runs (never written to WorkManager DB). */
        private val pendingPassphraseRef = AtomicReference<CharArray?>(null)

        /** Optional injectable provider returning the current [PersistedSnapshot]. */
        var snapshotProvider: ((Context) -> PersistedSnapshot)? = null

        /** Optional injectable callback notified whenever a [CloudBackupTarget]'s status updates. */
        var onTargetUpdated: ((Context, CloudBackupTarget) -> Unit)? = null

        /** Schedules or cancels recurring cloud folder backups based on [schedule]. */
        fun schedule(context: Context, schedule: CloudBackupSchedule) {
            val workManager = WorkManager.getInstance(context)
            if (schedule == CloudBackupSchedule.OFF || schedule.intervalHours <= 0L) {
                workManager.cancelUniqueWork(WORK_NAME_PERIODIC)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            val request = PeriodicWorkRequestBuilder<CloudBackupWorker>(
                schedule.intervalHours,
                TimeUnit.HOURS
            )
                .setConstraints(constraints)
                .build()
            workManager.enqueueUniquePeriodicWork(
                WORK_NAME_PERIODIC,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        /**
         * Enqueues an immediate one-shot encrypted cloud backup without storing [passphrase]
         * in WorkManager's plaintext database. Saves to Android Keystore when provided.
         */
        fun runNow(context: Context, passphrase: String? = null) {
            if (!passphrase.isNullOrBlank()) {
                VelaKeystoreHelper.saveBackupPassphrase(context, passphrase)
                pendingPassphraseRef.getAndSet(passphrase.toCharArray())?.fill('\u0000')
            }
            val data = Data.Builder()
                .putInt(KEY_RETENTION_COUNT, DEFAULT_RETENTION_COUNT)
                .build()
            val request = OneTimeWorkRequestBuilder<CloudBackupWorker>()
                .setInputData(data)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME_ONE_TIME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
