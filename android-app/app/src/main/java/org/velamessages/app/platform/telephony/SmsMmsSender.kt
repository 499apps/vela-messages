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
import java.io.ByteArrayOutputStream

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

    private const val TAG = "SmsMmsSender"
}
