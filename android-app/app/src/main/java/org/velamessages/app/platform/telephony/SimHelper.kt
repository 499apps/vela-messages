package org.velamessages.app.platform.telephony

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import org.velamessages.app.data.SimInfo

object SimHelper {

    @SuppressLint("MissingPermission")
    fun getActiveSims(context: Context): List<SimInfo> {
        val hasPhoneState = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPhoneState) return emptyList()

        val manager = context.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
        val list: List<SubscriptionInfo> = runCatching {
            manager.activeSubscriptionInfoList
        }.getOrNull().orEmpty()

        return list.map { info ->
            val phoneNumber = readPhoneNumberSafe(context, manager, info)
            val tint = if (info.iconTint != 0) {
                info.iconTint.toLong() and 0xFFFFFFFFL
            } else if (info.simSlotIndex == 0) {
                0xFF38BDF8L
            } else {
                0xFFF59E0BL
            }
            SimInfo(
                subscriptionId = info.subscriptionId,
                slotIndex = info.simSlotIndex,
                displayName = info.displayName?.toString().orEmpty().ifBlank { "SIM ${info.simSlotIndex + 1}" },
                carrierName = info.carrierName?.toString().orEmpty().ifBlank { "Carrier" },
                colorArgb = tint,
                phoneNumber = phoneNumber
            )
        }.sortedBy { it.slotIndex }
    }

    /**
     * Collects all known local SIM / device phone numbers using SubscriptionManager and
     * TelephonyManager fallbacks (safe under READ_PHONE_NUMBERS, READ_SMS, or READ_PHONE_STATE).
     */
    @SuppressLint("MissingPermission", "HardwareIds")
    @Suppress("DEPRECATION")
    fun getOwnPhoneNumbers(context: Context): Set<String> {
        val numbers = LinkedHashSet<String>()
        for (sim in getActiveSims(context)) {
            sim.phoneNumber?.trim()?.takeIf { it.isNotEmpty() }?.let { numbers.add(it) }
        }
        val canReadNumber = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_NUMBERS
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_SMS
            ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_PHONE_STATE
            ) == PackageManager.PERMISSION_GRANTED
        if (canReadNumber) {
            runCatching {
                context.getSystemService(TelephonyManager::class.java)?.line1Number
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { numbers.add(it) }
            }
        }
        return numbers
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    @Suppress("DEPRECATION")
    private fun readPhoneNumberSafe(
        context: Context,
        manager: SubscriptionManager,
        info: SubscriptionInfo
    ): String? {
        val hasNumbers = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_NUMBERS
        ) == PackageManager.PERMISSION_GRANTED
        val hasReadSms = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED
        val hasPhoneState = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasNumbers && !hasReadSms && !hasPhoneState) return null

        val fromSubApi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { manager.getPhoneNumber(info.subscriptionId)?.trim()?.takeIf { it.isNotEmpty() } }.getOrNull()
        } else null
        if (fromSubApi != null) return fromSubApi

        val fromInfo = runCatching { info.number?.trim()?.takeIf { it.isNotEmpty() } }.getOrNull()
        if (fromInfo != null) return fromInfo

        val tm = context.getSystemService(TelephonyManager::class.java)
        val fromSubTm = runCatching {
            tm?.createForSubscriptionId(info.subscriptionId)?.line1Number?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull()
        if (fromSubTm != null) return fromSubTm

        if (info.simSlotIndex == 0) {
            return runCatching { tm?.line1Number?.trim()?.takeIf { it.isNotEmpty() } }.getOrNull()
        }
        return null
    }

    fun slotIndexForSubscription(context: Context, subscriptionId: Int?): Int? {
        if (subscriptionId == null || subscriptionId < 0) return null
        return getActiveSims(context).firstOrNull { it.subscriptionId == subscriptionId }?.slotIndex
    }
}
