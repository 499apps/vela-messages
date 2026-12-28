package org.velamessages.app.platform.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import org.velamessages.app.VelaApplication

class MarkReadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val convId = intent.getStringExtra(VelaNotificationManager.EXTRA_CONVERSATION_ID) ?: return
        val notifId = intent.getIntExtra(VelaNotificationManager.EXTRA_NOTIFICATION_ID, -1)

        (context.applicationContext as? VelaApplication)?.repository?.markConversationRead(convId)
        VelaNotificationManager.cancelConversationNotifications(context, convId)
        if (notifId != -1 && notifId != VelaNotificationManager.incomingNotificationId(convId)) {
            NotificationManagerCompat.from(context).cancel(notifId)
        }
    }
}
