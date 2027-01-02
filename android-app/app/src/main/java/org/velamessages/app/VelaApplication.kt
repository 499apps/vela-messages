package org.velamessages.app

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.velamessages.app.data.VelaBackupMediaPacker
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.data.inferOwnPhoneNumberFromIncomingMms
import org.velamessages.app.data.resolveIncomingMmsParticipants
import org.velamessages.app.platform.background.CloudBackupWorker
import org.velamessages.app.platform.background.OtpAutoDeleteWorker
import org.velamessages.app.platform.background.ScheduledMessageWorker
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.platform.background.UnreadReminderWorker
import org.velamessages.app.platform.contacts.ContactPhotoCache
import org.velamessages.app.platform.notifications.VelaNotificationManager
import org.velamessages.app.platform.rcs.AndroidSipDelegateBridge
import org.velamessages.app.platform.telephony.MmsDownloadedReceiver
import org.velamessages.app.platform.telephony.SimHelper

class VelaApplication : Application() {

    lateinit var repository: VelaRepository
        private set

    lateinit var undoSendController: UndoSendController
        private set

    override fun onCreate() {
        super.onCreate()
        repository = VelaRepository.create(this)
        undoSendController = UndoSendController(repository)

        VelaNotificationManager.ensureChannels(this)

        // Probe real active SIMs & RCS single-registration status honestly
        val activeSims = SimHelper.getActiveSims(this)
        if (activeSims.isNotEmpty()) {
            repository.updateSims(activeSims)
        }
        val rcsState = AndroidSipDelegateBridge.probe(
            context = this,
            directImsConnected = repository.settings.value.rcsDirectImsEnabled,
            mlsEnabled = repository.settings.value.rcsMlsE2eeEnabled
        )
        repository.updateRcsBridgeState(rcsState)
        // Push SIMs & RCS status into Rust once async bootstrap completes (never blocks cold start)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            repository.isHydrating.first { !it }
            val knownOwnNumbers = SimHelper.getOwnPhoneNumbers(this@VelaApplication)
            repository.mergeSelfNumberDuplicateConversations(knownOwnNumbers)
            if (activeSims.isNotEmpty()) {
                repository.bridge.syncSims(activeSims)
            }
            repository.bridge.syncRcsBridgeStatus(
                available = rcsState.isSipDelegateRegistered,
                reason = rcsState.detailReason
            )
        }

        // Wire real decoded MMS payloads directly into repository (photos, videos, animated GIFs, group MMS)
        MmsDownloadedReceiver.onMmsDecoded = { ctx, decoded, attachments, subId, simSlot ->
            val ownNumbers = SimHelper.getOwnPhoneNumbers(ctx) +
                repository.sims.value.mapNotNull { it.phoneNumber }
            inferOwnPhoneNumberFromIncomingMms(decoded.fromAddress, decoded.recipients)
                ?.let { repository.recordOwnPhoneNumber(it) }
            val parts = resolveIncomingMmsParticipants(
                fromAddress = decoded.fromAddress,
                recipients = decoded.recipients,
                ownPhoneNumbers = ownNumbers
            )
            val sender = decoded.fromAddress?.takeIf { it.isNotBlank() }
                ?: parts.firstOrNull()
                ?: "MMS"
            val resolvedDisplayName = if (parts.size == 1) {
                ContactPhotoCache.lookupContactNameSync(ctx, parts.first())
            } else null
            val msg = repository.onIncomingMms(
                senderAddress = sender,
                participants = parts,
                displayName = resolvedDisplayName,
                body = decoded.textBody,
                attachments = attachments,
                sentAtMs = decoded.dateEpochMs,
                receivedAtMs = System.currentTimeMillis(),
                simSubscriptionId = subId,
                simSlot = simSlot
            )
            val conv = repository.conversations.value.firstOrNull { it.id == msg.conversationId }
            val redaction = conv?.let { repository.customizationFor(it.id).redactionOverride }
                ?: repository.settings.value.lockScreenRedaction
            VelaNotificationManager.showIncomingNotification(
                context = ctx,
                conversationId = msg.conversationId,
                senderTitle = conv?.title ?: sender,
                body = decoded.textBody.ifBlank {
                    if (attachments.any { it.mimeType.equals("image/gif", ignoreCase = true) }) "GIF"
                    else "${attachments.size} attachment(s)"
                },
                otpCode = null,
                isVaultLocked = conv?.isVaultLocked == true,
                redaction = redaction,
                settings = repository.settings.value,
                isMuted = conv?.isMuted == true
            )
        }

        // Wire Cloud Backup Worker hooks to live repository snapshot (with embedded SHA-256 media)
        CloudBackupWorker.snapshotProvider = { ctx ->
            VelaBackupMediaPacker.packAttachmentsForBackup(ctx, repository.exportPersistedSnapshot()).first
        }
        CloudBackupWorker.onTargetUpdated = { _, updatedTarget ->
            repository.upsertCloudBackupTarget(updatedTarget)
        }

        // Schedule periodic background jobs
        OtpAutoDeleteWorker.schedulePeriodic(this)
        UnreadReminderWorker.schedulePeriodic(this)
        ScheduledMessageWorker.schedulePeriodic(this)
        CloudBackupWorker.schedule(this, repository.settings.value.cloudBackupSchedule)
        // NOTE: Historical SMS/MMS import is strictly one-time and user-approved (never auto-run on launch).
    }
}
