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
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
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
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .setVisibility(visibility)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        if (!isVaultLocked && redaction == LockScreenRedaction.SHOW_ALL) {
            val senderPerson = Person.Builder().setName(senderTitle).build()
            val mePerson = Person.Builder().setName("You").build()
            val messagingStyle = NotificationCompat.MessagingStyle(mePerson)
                .addMessage(body, System.currentTimeMillis(), senderPerson)
            builder.setStyle(messagingStyle)
        } else {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(displayBody))
        }

        // Dynamic conversation shortcut for Android Conversations & sharing
        if (!isVaultLocked) {
            runCatching {
                val shortcutIntent = Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    putExtra(EXTRA_CONVERSATION_ID, conversationId)
                }
                val shortcut = ShortcutInfoCompat.Builder(context, "conv_$conversationId")
                    .setShortLabel(senderTitle.take(24))
                    .setLongLived(true)
                    .setIntent(shortcutIntent)
                    .build()
                ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
                builder.setShortcutId("conv_$conversationId")
            }
        }

        // RemoteInput Direct Reply action (Reply directly from notification shade)
        if (!isVaultLocked) {
            val replyFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val remoteInput = RemoteInput.Builder(DirectReplyReceiver.KEY_TEXT_REPLY)
                .setLabel("Reply")
                .build()
            val replyIntent = PendingIntent.getBroadcast(
                context,
                notifId + 30,
                Intent(context, DirectReplyReceiver::class.java)
                    .putExtra(EXTRA_CONVERSATION_ID, conversationId)
                    .putExtra(EXTRA_NOTIFICATION_ID, notifId),
                replyFlags
            )
            val replyAction = NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_send,
                "Reply",
                replyIntent
            ).addRemoteInput(remoteInput).setAllowGeneratedReplies(true).build()
            builder.addAction(replyAction)
        }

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
