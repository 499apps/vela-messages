package org.velamessages.app.platform.telephony

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.velamessages.app.VelaApplication
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.platform.contacts.ContactPhotoCache
import org.velamessages.app.platform.notifications.VelaNotificationManager

/**
 * Default SMS Handler receiver for `SMS_DELIVER`.
 *
 * CRITICAL: Preserves the **true SMSC origin timestamp** (`smsMessage.timestampMillis` -> `sentAtMs`)
 * separately from local device arrival time (`System.currentTimeMillis()` -> `receivedAtMs`) so
 * messages received after being offline or in airplane mode accurately show when they were sent.
 */
class SmsDeliverReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val receivedAtMs = System.currentTimeMillis()
        val subId = intent.getIntExtra("subscription", -1)
            .takeIf { it >= 0 }
            ?: intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1).takeIf { it >= 0 }
        val simSlot = SimHelper.slotIndexForSubscription(context, subId)

        // Group multipart PDUs by originating address while preserving earliest SMSC timestamp
        val grouped = linkedMapOf<String, Pair<Long, StringBuilder>>()
        for (sms in messages) {
            val sender = sms.displayOriginatingAddress ?: sms.originatingAddress ?: continue
            val smscSentMs = sms.timestampMillis.takeIf { it > 0L } ?: receivedAtMs
            val bodyPart = sms.displayMessageBody ?: sms.messageBody.orEmpty()
            val entry = grouped[sender]
            if (entry == null) {
                grouped[sender] = Pair(smscSentMs, StringBuilder(bodyPart))
            } else {
                val earliest = minOf(entry.first, smscSentMs)
                entry.second.append(bodyPart)
                grouped[sender] = Pair(earliest, entry.second)
            }
        }

        val app = context.applicationContext as? VelaApplication ?: return
        if (app.repository.isHydrating.value) {
            val pendingResult = goAsync()
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    withTimeoutOrNull(3_000L) {
                        app.repository.isHydrating.first { !it }
                    }
                    ingestAndNotify(context, app, grouped, receivedAtMs, subId, simSlot)
                } finally {
                    pendingResult.finish()
                }
            }
        } else {
            ingestAndNotify(context, app, grouped, receivedAtMs, subId, simSlot)
        }
    }

    private fun ingestAndNotify(
        context: Context,
        app: VelaApplication,
        grouped: Map<String, Pair<Long, StringBuilder>>,
        receivedAtMs: Long,
        subId: Int?,
        simSlot: Int?
    ) {
        val repo = app.repository
        val isDefault = DefaultSmsRoleManager.isDefaultSmsApp(context)

        for ((sender, pair) in grouped) {
            val (sentAtMs, bodyBuilder) = pair
            val body = bodyBuilder.toString()

            var insertedId: Long? = null
            if (isDefault) {
                insertedId = runCatching {
                    val values = ContentValues().apply {
                        put(Telephony.Sms.ADDRESS, sender)
                        put(Telephony.Sms.BODY, body)
                        put(Telephony.Sms.DATE, receivedAtMs)
                        put(Telephony.Sms.DATE_SENT, sentAtMs)
                        put(Telephony.Sms.READ, 0)
                        if (subId != null) {
                            put(Telephony.Sms.SUBSCRIPTION_ID, subId)
                        }
                    }
                    val uri = context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
                    uri?.lastPathSegment?.toLongOrNull()
                }.onFailure {
                    Log.w(TAG, "Failed inserting incoming SMS into provider", it)
                }.getOrNull()
            }

            val resolvedDisplayName = ContactPhotoCache.lookupContactNameSync(context, sender)
            val result = repo.onIncomingSms(
                senderAddress = sender,
                body = body,
                sentAtMs = sentAtMs,
                receivedAtMs = receivedAtMs,
                simSubscriptionId = subId,
                simSlot = simSlot,
                androidMsgId = insertedId,
                transport = MessageTransport.SMS,
                isRead = false,
                displayName = resolvedDisplayName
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
                    body = body,
                    otpCode = otp?.code,
                    isVaultLocked = conv?.isVaultLocked == true,
                    redaction = redaction,
                    settings = repo.settings.value,
                    isMuted = conv?.isMuted == true
                )
            }
        }
    }

    companion object {
        private const val TAG = "SmsDeliverReceiver"
    }
}
