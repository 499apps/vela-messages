package org.velamessages.app.platform.notifications

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import org.velamessages.app.VelaApplication

class OtpCopyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val code = intent.getStringExtra(VelaNotificationManager.EXTRA_OTP_CODE) ?: return
        val convId = intent.getStringExtra(VelaNotificationManager.EXTRA_CONVERSATION_ID)
        val notifId = intent.getIntExtra(VelaNotificationManager.EXTRA_NOTIFICATION_ID, -1)

        val clip = ClipData.newPlainText("OTP Code", code)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(clip)

        val repo = (context.applicationContext as? VelaApplication)?.repository
        repo?.markOtpCopied(code)
        if (convId != null && repo?.settings?.value?.otpCopyAutoMarkRead != false) {
            repo?.markConversationRead(convId)
        }
        if (convId != null) {
            VelaNotificationManager.cancelConversationNotifications(context, convId)
        }
        if (notifId != -1) {
            NotificationManagerCompat.from(context).cancel(notifId)
        }
        Toast.makeText(context, "OTP code copied", Toast.LENGTH_SHORT).show()
    }
}
