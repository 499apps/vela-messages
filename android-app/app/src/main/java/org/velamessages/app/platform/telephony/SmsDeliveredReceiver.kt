package org.velamessages.app.platform.telephony

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.velamessages.app.VelaApplication
import org.velamessages.app.data.MessageStatus

class SmsDeliveredReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val messageId = intent.getStringExtra(SmsMmsSender.EXTRA_MESSAGE_ID) ?: return
        val repo = (context.applicationContext as? VelaApplication)?.repository ?: return

        if (resultCode == Activity.RESULT_OK) {
            repo.updateMessageStatus(messageId, MessageStatus.DELIVERED)
        }
    }
}
