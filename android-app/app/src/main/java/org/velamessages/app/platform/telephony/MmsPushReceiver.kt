package org.velamessages.app.platform.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import org.velamessages.app.VelaApplication
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.platform.notifications.VelaNotificationManager

/**
 * Default SMS Handler receiver for incoming MMS WAP push notifications (`WAP_PUSH_DELIVER`).
 * Safely records arrival metadata & raw PDU byte size and notifies the user so no push is dropped.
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

        val app = context.applicationContext as? VelaApplication ?: return
        val body = "Incoming MMS notification ($sizeLabel). Download pending carrier MMSC retrieval."
        val result = app.repository.onIncomingSms(
            senderAddress = "MMS",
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
            VelaNotificationManager.showIncomingNotification(
                context = context,
                conversationId = msg.conversationId,
                senderTitle = "MMS Message",
                body = body,
                otpCode = null,
                isVaultLocked = false,
                redaction = app.repository.settings.value.lockScreenRedaction
            )
        }
    }

    companion object {
        private const val TAG = "MmsPushReceiver"
        private const val MMS_MIME_TYPE = "application/vnd.wap.mms-message"
    }
}
