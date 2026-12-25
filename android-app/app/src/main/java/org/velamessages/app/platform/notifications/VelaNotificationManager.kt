package org.velamessages.app.platform.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.velamessages.app.MainActivity
import org.velamessages.app.R
import org.velamessages.app.data.LockScreenRedaction

object VelaNotificationManager {

    const val CHANNEL_MESSAGES = "vela_messages"
    const val CHANNEL_OTP = "vela_otp"
    const val CHANNEL_REMINDERS = "vela_reminders"
    const val CHANNEL_VAULT = "vela_vault"
    const val CHANNEL_LAN_SYNC = "vela_lan_sync"

    const val EXTRA_CONVERSATION_ID = "extra_conversation_id"
    const val EXTRA_OTP_CODE = "extra_otp_code"
    const val EXTRA_NOTIFICATION_ID = "extra_notification_id"

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val channels = listOf(
            NotificationChannel(
                CHANNEL_MESSAGES,
                context.getString(R.string.channel_messages_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.channel_messages_desc)
            },
            NotificationChannel(
                CHANNEL_OTP,
                context.getString(R.string.channel_otp_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.channel_otp_desc)
                enableVibration(true)
            },
            NotificationChannel(
                CHANNEL_REMINDERS,
                context.getString(R.string.channel_reminders_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.channel_reminders_desc)
            },
            NotificationChannel(
                CHANNEL_VAULT,
                context.getString(R.string.channel_vault_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.channel_vault_desc)
                lockscreenVisibility = NotificationCompat.VISIBILITY_SECRET
            },
            NotificationChannel(
                CHANNEL_LAN_SYNC,
                context.getString(R.string.channel_lan_sync_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.channel_lan_sync_desc)
            }
        )
        manager.createNotificationChannels(channels)
    }

    fun ensureContactChannel(context: Context, conversationId: String, title: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channelId = "vela_contact_$conversationId"
        if (manager.getNotificationChannel(channelId) != null) return
        val channel = NotificationChannel(
            channelId,
            "Chat · $title",
            NotificationManager.IMPORTANCE_HIGH
        )
        manager.createNotificationChannel(channel)
    }

    fun showIncomingNotification(
        context: Context,
        conversationId: String,
        senderTitle: String,
        body: String,
        otpCode: String?,
        isVaultLocked: Boolean,
        redaction: LockScreenRedaction
    ) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val notifId = conversationId.hashCode()
        val channelId = when {
            isVaultLocked -> CHANNEL_VAULT
            otpCode != null -> CHANNEL_OTP
            else -> CHANNEL_MESSAGES
        }

        val (displayTitle, displayBody, visibility) = when {
            isVaultLocked -> Triple("Vela Vault", "New locked message", NotificationCompat.VISIBILITY_SECRET)
            redaction == LockScreenRedaction.HIDE_ALL -> Triple("New message", "Open Vela Messages to view", NotificationCompat.VISIBILITY_PRIVATE)
            redaction == LockScreenRedaction.SENDER_ONLY -> Triple(senderTitle, "New message", NotificationCompat.VISIBILITY_PRIVATE)
            else -> Triple(senderTitle, body, NotificationCompat.VISIBILITY_PUBLIC)
        }

        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openIntent = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java).putExtra(EXTRA_CONVERSATION_ID, conversationId),
            flags
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(displayTitle)
            .setContentText(displayBody)
            .setStyle(NotificationCompat.BigTextStyle().bigText(displayBody))
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .setVisibility(visibility)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        if (otpCode != null && !isVaultLocked) {
            val copyIntent = PendingIntent.getBroadcast(
                context,
                notifId + 10,
                Intent(context, OtpCopyReceiver::class.java)
                    .putExtra(EXTRA_OTP_CODE, otpCode)
                    .putExtra(EXTRA_CONVERSATION_ID, conversationId)
                    .putExtra(EXTRA_NOTIFICATION_ID, notifId),
                flags
            )
            builder.addAction(
                android.R.drawable.ic_menu_save,
                "${context.getString(R.string.action_copy_code)} $otpCode",
                copyIntent
            )
        }

        val markReadIntent = PendingIntent.getBroadcast(
            context,
            notifId + 20,
            Intent(context, MarkReadReceiver::class.java)
                .putExtra(EXTRA_CONVERSATION_ID, conversationId)
                .putExtra(EXTRA_NOTIFICATION_ID, notifId),
            flags
        )
        builder.addAction(
            android.R.drawable.ic_menu_view,
            context.getString(R.string.action_mark_read),
            markReadIntent
        )

        NotificationManagerCompat.from(context).notify(notifId, builder.build())
    }

    fun showUnreadReminder(
        context: Context,
        conversationId: String,
        title: String,
        preview: String,
        isVaultLocked: Boolean
    ) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)
        val notifId = ("rem_$conversationId").hashCode()
        val builder = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle("Unread: ${if (isVaultLocked) "Locked chat" else title}")
            .setContentText(if (isVaultLocked) "Open Vault to view" else preview)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        NotificationManagerCompat.from(context).notify(notifId, builder.build())
    }

    private fun canPostNotifications(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else true
    }
}
