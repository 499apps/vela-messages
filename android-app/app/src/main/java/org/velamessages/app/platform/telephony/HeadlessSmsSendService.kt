package org.velamessages.app.platform.telephony

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.telephony.TelephonyManager
import android.util.Log
import org.velamessages.app.VelaApplication
import org.velamessages.app.data.MessageTransport

/**
 * Required Default SMS Handler service supporting quick-reply responses from incoming call screens.
 */
class HeadlessSmsSendService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
            val recipientUri = intent.data
            val message = intent.getStringExtra(Intent.EXTRA_TEXT)
            val address = recipientUri?.schemeSpecificPart?.substringBefore("?").orEmpty()

            if (address.isNotBlank() && !message.isNullOrBlank()) {
                val app = applicationContext as? VelaApplication
                val repo = app?.repository
                if (repo != null) {
                    val conv = repo.getOrCreateConversation(address)
                    val sim = repo.sims.value.firstOrNull()
                    val msg = repo.queueOutgoingMessage(
                        conversationId = conv.id,
                        body = message,
                        sim = sim,
                        transport = MessageTransport.SMS,
                        pendingUndo = false
                    )
                    SmsMmsSender.sendSms(
                        context = this,
                        messageId = msg.id,
                        destinationAddress = address,
                        body = message,
                        subscriptionId = sim?.subscriptionId
                    )
                    Log.i(TAG, "Dispatched headless quick reply (len=${message.length})")
                }
            }
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }

    companion object {
        private const val TAG = "HeadlessSmsSendService"
    }
}
