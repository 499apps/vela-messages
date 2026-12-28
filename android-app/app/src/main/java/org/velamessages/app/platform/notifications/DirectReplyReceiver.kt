package org.velamessages.app.platform.notifications

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import org.velamessages.app.VelaApplication
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.platform.telephony.DefaultSmsRoleManager
import org.velamessages.app.platform.telephony.SmsMmsSender

/**
 * Handles inline notification replies from Android `RemoteInput`.
 */
class DirectReplyReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val replyText = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(KEY_TEXT_REPLY)
            ?.toString()
            ?.trim()
            .orEmpty()
        if (replyText.isEmpty()) return

        val conversationId = intent.getStringExtra(VelaNotificationManager.EXTRA_CONVERSATION_ID) ?: return
        val notifId = intent.getIntExtra(
            VelaNotificationManager.EXTRA_NOTIFICATION_ID,
            conversationId.hashCode()
        )

        val app = context.applicationContext as? VelaApplication ?: return
        val repo = app.repository
        val conv = repo.conversations.value.firstOrNull { it.id == conversationId } ?: return
        val destination = conv.participants.firstOrNull()?.takeIf { it.isNotBlank() } ?: return

        val preferredSubId = repo.customizationFor(conv.id).defaultSimSubscriptionId
        val sim = repo.sims.value.firstOrNull { it.subscriptionId == preferredSubId }
            ?: conv.lastSimSlot?.let { slot -> repo.sims.value.firstOrNull { it.slotIndex == slot } }
            ?: repo.sims.value.firstOrNull()

        val msg = repo.queueOutgoingMessage(
            conversationId = conv.id,
            body = replyText,
            sim = sim,
            transport = MessageTransport.SMS,
            pendingUndo = false
        )

        SmsMmsSender.sendSms(
            context = context,
            messageId = msg.id,
            destinationAddress = destination,
            body = replyText,
            subscriptionId = sim?.subscriptionId
        )

        if (DefaultSmsRoleManager.isDefaultSmsApp(context)) {
            runCatching {
                val now = System.currentTimeMillis()
                val values = ContentValues().apply {
                    put(Telephony.Sms.ADDRESS, destination)
                    put(Telephony.Sms.BODY, replyText)
                    put(Telephony.Sms.DATE, now)
                    put(Telephony.Sms.DATE_SENT, now)
                    put(Telephony.Sms.READ, 1)
                    if (sim != null) {
                        put(Telephony.Sms.SUBSCRIPTION_ID, sim.subscriptionId)
                    }
                }
                context.contentResolver.insert(Telephony.Sms.Sent.CONTENT_URI, values)
            }.onFailure {
                Log.w(TAG, "Failed inserting direct reply into Telephony.Sms.Sent", it)
            }
        }

        repo.markConversationRead(conv.id)
        NotificationManagerCompat.from(context).cancel(
            VelaNotificationManager.reminderNotificationId(conv.id)
        )
        updateNotificationWithConfirmation(context, notifId, conv.title, replyText)
    }

    private fun updateNotificationWithConfirmation(
        context: Context,
        notifId: Int,
        senderTitle: String,
        replyText: String
    ) {
        val canPost = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        if (!canPost) return

        VelaNotificationManager.ensureChannels(context)
        val confirmation = NotificationCompat.Builder(context, VelaNotificationManager.CHANNEL_MESSAGES)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(senderTitle)
            .setContentText("Replied: $replyText")
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(context).notify(notifId, confirmation)
    }

    companion object {
        private const val TAG = "DirectReplyReceiver"
        const val KEY_TEXT_REPLY = "key_text_reply"
    }
}
