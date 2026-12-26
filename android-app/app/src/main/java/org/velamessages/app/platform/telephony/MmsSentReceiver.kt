package org.velamessages.app.platform.telephony

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import android.util.Log
import org.velamessages.app.VelaApplication
import org.velamessages.app.data.MessageStatus
import java.io.File

/**
 * Handles the asynchronous result callback from `SmsManager.sendMultimediaMessage`.
 */
class MmsSentReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val messageId = intent.getStringExtra(EXTRA_MESSAGE_ID)
        val pduPath = intent.getStringExtra(EXTRA_PDU_PATH)

        try {
            if (messageId.isNullOrBlank()) return
            val repo = (context.applicationContext as? VelaApplication)?.repository ?: return

            if (resultCode == Activity.RESULT_OK) {
                repo.updateMessageStatus(messageId, MessageStatus.SENT)
            } else {
                val reason = when (resultCode) {
                    SmsManager.MMS_ERROR_UNSPECIFIED -> "Carrier MMS unspecified failure"
                    SmsManager.MMS_ERROR_INVALID_APN -> "Invalid carrier MMS APN"
                    SmsManager.MMS_ERROR_UNABLE_CONNECT_MMS -> "Unable to connect to MMSC"
                    SmsManager.MMS_ERROR_HTTP_FAILURE -> "MMSC HTTP failure"
                    SmsManager.MMS_ERROR_IO_ERROR -> "MMS I/O error"
                    SmsManager.MMS_ERROR_RETRY -> "MMS carrier retry required"
                    SmsManager.MMS_ERROR_CONFIGURATION_ERROR -> "MMS configuration error"
                    SmsManager.MMS_ERROR_NO_DATA_NETWORK -> "No mobile data network for MMS"
                    else -> "MMS send failed (code $resultCode)"
                }
                Log.w(TAG, "MMS send failed for $messageId: $reason")
                repo.updateMessageStatus(messageId, MessageStatus.FAILED, reason)
            }
        } finally {
            deleteTempPduSafely(pduPath)
        }
    }

    private fun deleteTempPduSafely(pduPath: String?) {
        if (pduPath.isNullOrBlank()) return
        runCatching {
            val file = File(pduPath)
            if (file.exists() && !file.delete()) {
                Log.w(TAG, "Could not delete temp outgoing MMS PDU: $pduPath")
            }
        }
    }

    companion object {
        private const val TAG = "MmsSentReceiver"
        const val EXTRA_MESSAGE_ID = "extra_message_id"
        const val EXTRA_PDU_PATH = "extra_pdu_path"
    }
}
