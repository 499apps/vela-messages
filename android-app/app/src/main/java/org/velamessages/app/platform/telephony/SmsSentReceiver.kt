package org.velamessages.app.platform.telephony

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import org.velamessages.app.VelaApplication
import org.velamessages.app.data.MessageStatus

class SmsSentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val messageId = intent.getStringExtra(SmsMmsSender.EXTRA_MESSAGE_ID) ?: return
        val repo = (context.applicationContext as? VelaApplication)?.repository ?: return

        when (resultCode) {
            Activity.RESULT_OK -> repo.updateMessageStatus(messageId, MessageStatus.SENT)
            SmsManager.RESULT_ERROR_GENERIC_FAILURE ->
                repo.updateMessageStatus(messageId, MessageStatus.FAILED, "Carrier generic failure")
            SmsManager.RESULT_ERROR_NO_SERVICE ->
                repo.updateMessageStatus(messageId, MessageStatus.FAILED, "No cellular service")
            SmsManager.RESULT_ERROR_RADIO_OFF ->
                repo.updateMessageStatus(messageId, MessageStatus.FAILED, "Airplane mode / radio off")
            else ->
                repo.updateMessageStatus(messageId, MessageStatus.FAILED, "Send failed (code $resultCode)")
        }
    }
}
