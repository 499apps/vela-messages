package org.velamessages.app.platform.telephony

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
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
        if (!hasNumbers) return null

        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                manager.getPhoneNumber(info.subscriptionId).takeIf { it.isNotBlank() }
            } else {
                info.number?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    fun slotIndexForSubscription(context: Context, subscriptionId: Int?): Int? {
        if (subscriptionId == null || subscriptionId < 0) return null
        return getActiveSims(context).firstOrNull { it.subscriptionId == subscriptionId }?.slotIndex
    }
}
