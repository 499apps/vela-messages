package org.velamessages.app.platform.security

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast

/**
 * Shared clipboard helper that marks OTP / sensitive content with
 * [ClipDescription.EXTRA_IS_SENSITIVE] on Android 13+ (API 33+) and never
 * echoes raw sensitive values in Toast messages.
 */
object VelaClipboard {

    fun copyText(
        context: Context,
        text: String,
        label: String = "Vela",
        isSensitive: Boolean = false,
        toastMessage: String? = null
    ) {
        val clip = ClipData.newPlainText(label, text)
        if (isSensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(clip)
        val toast = toastMessage ?: if (isSensitive) {
            "OTP code copied"
        } else {
            "Copied: ${text.take(36)}"
        }
        Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
    }
}
