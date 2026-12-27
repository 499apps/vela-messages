package org.velamessages.app.platform.telephony

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import androidx.core.content.FileProvider
import org.velamessages.app.VelaApplication
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.platform.notifications.VelaNotificationManager
import java.io.File

/**
 * Default SMS Handler receiver for incoming MMS WAP push notifications (`WAP_PUSH_DELIVER`).
 * Parses `m-notification-ind` and triggers real carrier `downloadMultimediaMessage(...)` via
 * [MmsDownloadedReceiver], falling back cleanly to a pending notification record if unavailable.
 */
class MmsPushReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        if (intent.type != MMS_MIME_TYPE) return

        val pduData = intent.getByteArrayExtra("data")
        val subId = intent.getIntExtra("subscription", -1)
            .takeIf { it >= 0 }
            ?: intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1).takeIf { it >= 0 }
        val simSlot = SimHelper.slotIndexForSubscription(context, subId)
        val receivedAtMs = System.currentTimeMillis()
        val sizeLabel = pduData?.size?.let { "$it bytes" } ?: "unknown size"

        Log.i(TAG, "Received MMS WAP push ($sizeLabel) on subId=$subId")

        val notificationInd = pduData?.let { MmsPduCodec.parseNotificationInd(it) }
        if (notificationInd != null && notificationInd.contentLocation.isNotBlank()) {
            val started = runCatching {
                val mmsDir = File(context.cacheDir, "vela_mms").apply { mkdirs() }
                val destFile = File(mmsDir, "dl_${System.currentTimeMillis()}.pdu")
                destFile.createNewFile()
                val contentUri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    destFile
                )
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                val dlIntent = PendingIntent.getBroadcast(
                    context,
                    notificationInd.transactionId.hashCode(),
                    Intent(context, MmsDownloadedReceiver::class.java)
                        .putExtra(MmsDownloadedReceiver.EXTRA_PDU_PATH, destFile.absolutePath)
                        .putExtra("subscription", subId ?: -1),
                    flags
                )
                val smsManager = SmsMmsSender.resolveSmsManager(context, subId)
                smsManager.downloadMultimediaMessage(
                    context,
                    notificationInd.contentLocation,
                    contentUri,
                    null,
                    dlIntent
                )
                true
            }.onFailure {
                Log.w(TAG, "Automatic MMS download launch failed", it)
            }.getOrDefault(false)
            if (started) return
        }

        val app = context.applicationContext as? VelaApplication ?: return
        val sender = notificationInd?.fromAddress?.takeIf { it.isNotBlank() } ?: "MMS"
        val body = "Incoming MMS notification ($sizeLabel). Download pending carrier MMSC retrieval."
        val result = app.repository.onIncomingSms(
            senderAddress = sender,
            body = body,
            sentAtMs = receivedAtMs,
            receivedAtMs = receivedAtMs,
            simSubscriptionId = subId,
            simSlot = simSlot,
            transport = MessageTransport.MMS,
            isRead = false
        )
        if (result != null) {
            val (msg, _) = result
            val conv = app.repository.conversations.value.firstOrNull { it.id == msg.conversationId }
            VelaNotificationManager.showIncomingNotification(
                context = context,
                conversationId = msg.conversationId,
                senderTitle = conv?.title ?: sender,
                body = body,
                otpCode = null,
                isVaultLocked = conv?.isVaultLocked == true,
                redaction = app.repository.settings.value.lockScreenRedaction,
                settings = app.repository.settings.value,
                isMuted = conv?.isMuted == true
            )
        }
    }

    companion object {
        private const val TAG = "MmsPushReceiver"
        private const val MMS_MIME_TYPE = "application/vnd.wap.mms-message"
    }
}
