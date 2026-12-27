package org.velamessages.app.platform.telephony

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import org.velamessages.app.VelaApplication
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.platform.notifications.VelaNotificationManager
import java.io.File
import java.util.UUID

/**
 * Handles the asynchronous result callback from `SmsManager.downloadMultimediaMessage`.
 * Decodes retrieved OMA MMS 1.2 PDUs, persists binary media parts into `cacheDir/vela_mms`,
 * and dispatches either through [onMmsDecoded] or fallback repository ingestion.
 */
class MmsDownloadedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pduPath = intent.getStringExtra(EXTRA_PDU_PATH)
        val subId = intent.getIntExtra("subscription", -1)
            .takeIf { it >= 0 }
            ?: intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1).takeIf { it >= 0 }
        val simSlot = SimHelper.slotIndexForSubscription(context, subId)

        try {
            if (resultCode != Activity.RESULT_OK) {
                Log.w(TAG, "MMS download failed with resultCode=$resultCode")
                return
            }
            if (pduPath.isNullOrBlank()) {
                Log.w(TAG, "MMS download callback missing $EXTRA_PDU_PATH")
                return
            }

            val pduFile = File(pduPath)
            if (!pduFile.exists() || pduFile.length() <= 0L) {
                Log.w(TAG, "Downloaded MMS PDU missing or empty")
                return
            }

            val pduBytes = runCatching { pduFile.readBytes() }
                .onFailure { Log.w(TAG, "Failed reading downloaded MMS PDU", it) }
                .getOrNull() ?: return

            val decoded = MmsPduCodec.decodeRetrieveConf(pduBytes)
            if (decoded == null) {
                Log.w(TAG, "Failed decoding MMS retrieve-conf PDU (${pduBytes.size} bytes)")
                return
            }

            val attachments = persistMediaParts(context, decoded.parts)
            val callback = onMmsDecoded
            if (callback != null) {
                callback(context, decoded, attachments, subId, simSlot)
                return
            }

            val app = context.applicationContext as? VelaApplication ?: return
            val repo = app.repository
            val sender = decoded.fromAddress?.takeIf { it.isNotBlank() } ?: "MMS"
            val summaryBody = buildFallbackBody(decoded, attachments)
            val receivedAtMs = System.currentTimeMillis()
            val sentAtMs = decoded.dateEpochMs.takeIf { it > 0L } ?: receivedAtMs

            val result = repo.onIncomingSms(
                senderAddress = sender,
                body = summaryBody,
                sentAtMs = sentAtMs,
                receivedAtMs = receivedAtMs,
                simSubscriptionId = subId,
                simSlot = simSlot,
                transport = MessageTransport.MMS,
                isRead = false
            )
            if (result != null) {
                val (msg, otp) = result
                val conv = repo.conversations.value.firstOrNull { it.id == msg.conversationId }
                val redaction = conv?.let { repo.customizationFor(it.id).redactionOverride }
                    ?: repo.settings.value.lockScreenRedaction
                VelaNotificationManager.showIncomingNotification(
                    context = context,
                    conversationId = msg.conversationId,
                    senderTitle = conv?.title ?: sender,
                    body = summaryBody,
                    otpCode = otp?.code,
                    isVaultLocked = conv?.isVaultLocked == true,
                    redaction = redaction,
                    settings = repo.settings.value,
                    isMuted = conv?.isMuted == true
                )
            }
        } finally {
            deleteTempPduSafely(pduPath)
        }
    }

    private fun persistMediaParts(context: Context, parts: List<MmsSendPart>): List<Attachment> {
        if (parts.isEmpty()) return emptyList()
        val cacheDir = File(context.cacheDir, "vela_mms").apply { mkdirs() }
        val ts = System.currentTimeMillis()
        val out = ArrayList<Attachment>(parts.size)

        parts.forEachIndexed { idx, part ->
            val mime = part.contentType.lowercase()
            if (mime == "application/smil" || mime == "text/smil") return@forEachIndexed
            val sanitizedName = sanitizeFileName(part.fileName, idx, mime)
            val target = File(cacheDir, "mms_${ts}_${idx}_$sanitizedName")
            val wrote = runCatching {
                target.writeBytes(part.bytes)
                true
            }.onFailure {
                Log.w(TAG, "Failed writing MMS media part")
            }.getOrDefault(false)
            if (wrote) {
                out.add(
                    Attachment(
                        id = "mms_${UUID.randomUUID().toString().take(8)}",
                        messageId = "",
                        mimeType = mime,
                        fileName = sanitizedName,
                        localUri = Uri.fromFile(target).toString(),
                        byteSize = target.length()
                    )
                )
            }
        }
        return out
    }

    private fun buildFallbackBody(decoded: DecodedMmsMessage, attachments: List<Attachment>): String {
        val text = decoded.textBody.trim()
        if (text.isNotEmpty()) {
            return if (attachments.isEmpty()) {
                text
            } else {
                "$text (${attachments.size} attachment${if (attachments.size == 1) "" else "s"})"
            }
        }
        if (attachments.isEmpty()) return "MMS message"
        val first = attachments.first()
        val label = when {
            first.mimeType.startsWith("image/gif") -> "GIF"
            first.mimeType.startsWith("image/") -> "Photo"
            first.mimeType.startsWith("video/") -> "Video"
            first.mimeType.startsWith("audio/") -> "Audio"
            else -> first.fileName ?: "Attachment"
        }
        return if (attachments.size == 1) label else "$label (+${attachments.size - 1} more)"
    }

    private fun sanitizeFileName(raw: String, index: Int, mime: String): String {
        val cleaned = raw.substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_', '.')
        if (cleaned.isNotEmpty()) return cleaned.take(64)
        val ext = when {
            mime.contains("gif") -> "gif"
            mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
            mime.contains("png") -> "png"
            mime.contains("webp") -> "webp"
            mime.startsWith("video/") -> "mp4"
            mime.startsWith("audio/") -> "m4a"
            mime.contains("pdf") -> "pdf"
            else -> "bin"
        }
        return "part_${index}.$ext"
    }

    private fun deleteTempPduSafely(pduPath: String?) {
        if (pduPath.isNullOrBlank()) return
        runCatching {
            val file = File(pduPath)
            if (file.exists() && !file.delete()) {
                Log.w(TAG, "Could not delete temp downloaded MMS PDU")
            }
        }
    }

    companion object {
        private const val TAG = "MmsDownloadedReceiver"
        const val EXTRA_PDU_PATH = "extra_pdu_path"

        /**
         * Injectable hook for custom MMS persistence and notification handling.
         * When `null`, falls back to [org.velamessages.app.data.VelaRepository.onIncomingSms].
         */
        var onMmsDecoded: ((Context, DecodedMmsMessage, List<Attachment>, Int?, Int?) -> Unit)? = null
    }
}
