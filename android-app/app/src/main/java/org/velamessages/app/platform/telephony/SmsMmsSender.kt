package org.velamessages.app.platform.telephony

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import android.util.Log
import androidx.core.content.FileProvider
import org.velamessages.app.data.Attachment
import java.io.ByteArrayOutputStream
import java.io.File

object SmsMmsSender {

    const val EXTRA_MESSAGE_ID = "extra_message_id"

    @Suppress("DEPRECATION")
    fun resolveSmsManager(context: Context, subscriptionId: Int?): SmsManager {
        return if (subscriptionId != null && subscriptionId >= 0) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java).createForSubscriptionId(subscriptionId)
            } else {
                SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                SmsManager.getDefault()
            }
        }
    }

    fun sendSms(
        context: Context,
        messageId: String,
        destinationAddress: String,
        body: String,
        subscriptionId: Int?
    ): Boolean {
        return runCatching {
            val smsManager = resolveSmsManager(context, subscriptionId)
            val parts = smsManager.divideMessage(body)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

            if (parts.size <= 1) {
                val sentIntent = PendingIntent.getBroadcast(
                    context,
                    messageId.hashCode(),
                    Intent(context, SmsSentReceiver::class.java).putExtra(EXTRA_MESSAGE_ID, messageId),
                    flags
                )
                val deliveredIntent = PendingIntent.getBroadcast(
                    context,
                    messageId.hashCode() + 1,
                    Intent(context, SmsDeliveredReceiver::class.java).putExtra(EXTRA_MESSAGE_ID, messageId),
                    flags
                )
                smsManager.sendTextMessage(destinationAddress, null, body, sentIntent, deliveredIntent)
            } else {
                val sentIntents = ArrayList<PendingIntent>(parts.size)
                val deliveredIntents = ArrayList<PendingIntent>(parts.size)
                parts.forEachIndexed { index, _ ->
                    sentIntents.add(
                        PendingIntent.getBroadcast(
                            context,
                            messageId.hashCode() + index * 2,
                            Intent(context, SmsSentReceiver::class.java).putExtra(EXTRA_MESSAGE_ID, messageId),
                            flags
                        )
                    )
                    deliveredIntents.add(
                        PendingIntent.getBroadcast(
                            context,
                            messageId.hashCode() + index * 2 + 1,
                            Intent(context, SmsDeliveredReceiver::class.java).putExtra(EXTRA_MESSAGE_ID, messageId),
                            flags
                        )
                    )
                }
                smsManager.sendMultipartTextMessage(
                    destinationAddress,
                    null,
                    parts,
                    sentIntents,
                    deliveredIntents
                )
            }
            true
        }.onFailure {
            Log.w(TAG, "SMS dispatch failed for $messageId", it)
        }.getOrDefault(false)
    }

    /**
     * Compresses an image URI to fit within the configured carrier MMS size cap (in KB).
     */
    fun compressImageForMms(
        context: Context,
        imageUri: Uri,
        maxCapKb: Int = 600
    ): ByteArray? {
        val targetBytes = maxCapKb.coerceAtLeast(100) * 1024
        return runCatching {
            val rawBitmap = context.contentResolver.openInputStream(imageUri)?.use { input ->
                BitmapFactory.decodeStream(input)
            } ?: return null

            var working = rawBitmap
            val maxDim = 1280
            if (working.width > maxDim || working.height > maxDim) {
                val scale = maxDim.toFloat() / maxOf(working.width, working.height)
                working = Bitmap.createScaledBitmap(
                    working,
                    (working.width * scale).toInt().coerceAtLeast(1),
                    (working.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            }

            var quality = 88
            val out = ByteArrayOutputStream()
            do {
                out.reset()
                working.compress(Bitmap.CompressFormat.JPEG, quality, out)
                quality -= 10
            } while (out.size() > targetBytes && quality >= 25)

            out.toByteArray()
        }.onFailure {
            Log.w(TAG, "Failed compressing MMS image $imageUri", it)
        }.getOrNull()
    }

    /**
     * Encodes an OMA MMS 1.2 `m-send-req` PDU (preserving animated GIF bytes untouched and
     * compressing oversized static images to [maxCapKb]) and hands it to Android's
     * [SmsManager.sendMultimediaMessage] via `FileProvider`.
     */
    fun sendMms(
        context: Context,
        messageId: String,
        recipients: List<String>,
        body: String?,
        attachments: List<Attachment>,
        subscriptionId: Int?,
        maxCapKb: Int = 600
    ): Boolean {
        val cleanRecipients = recipients.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanRecipients.isEmpty()) return false
        return runCatching {
            val smsManager = resolveSmsManager(context, subscriptionId)
            val mmsParts = mutableListOf<MmsSendPart>()
            for (att in attachments) {
                val uri = Uri.parse(att.localUri)
                val mime = att.mimeType.ifBlank { "application/octet-stream" }
                val fileName = att.fileName?.takeIf { it.isNotBlank() }
                    ?: uri.lastPathSegment
                    ?: "attachment"
                val bytes = if (mime.equals("image/gif", ignoreCase = true) ||
                    fileName.lowercase().endsWith(".gif")
                ) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                } else if (mime.startsWith("image/")) {
                    compressImageForMms(context, uri, maxCapKb)
                        ?: context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                } else {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }
                if (bytes != null && bytes.isNotEmpty()) {
                    mmsParts.add(
                        MmsSendPart(
                            contentType = mime,
                            fileName = fileName,
                            bytes = bytes
                        )
                    )
                }
            }

            val pduBytes = MmsPduCodec.encodeSendReq(
                recipients = cleanRecipients,
                subject = null,
                textBody = body?.takeIf { it.isNotBlank() },
                parts = mmsParts,
                transactionId = "vela_${messageId.take(16)}"
            )
            val mmsDir = File(context.cacheDir, "vela_mms").apply { mkdirs() }
            val pduFile = File(mmsDir, "send_${messageId.replace(Regex("[^A-Za-z0-9_-]"), "_")}.pdu")
            pduFile.writeBytes(pduBytes)

            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                pduFile
            )
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val sentIntent = PendingIntent.getBroadcast(
                context,
                messageId.hashCode() + 100,
                Intent(context, MmsSentReceiver::class.java)
                    .putExtra(MmsSentReceiver.EXTRA_MESSAGE_ID, messageId)
                    .putExtra(MmsSentReceiver.EXTRA_PDU_PATH, pduFile.absolutePath),
                flags
            )
            smsManager.sendMultimediaMessage(context, contentUri, null, null, sentIntent)
            true
        }.onFailure {
            Log.w(TAG, "MMS dispatch failed for $messageId", it)
        }.getOrDefault(false)
    }

    private const val TAG = "SmsMmsSender"
}
