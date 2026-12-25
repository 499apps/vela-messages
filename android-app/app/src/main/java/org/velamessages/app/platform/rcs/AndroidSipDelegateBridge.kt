package org.velamessages.app.platform.rcs

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.ims.ImsManager
import androidx.core.content.ContextCompat
import org.velamessages.app.data.RcsBridgeState

/**
 * Honest capability probe & bridge for Android 12+ (`API 31+`) GSMA Single-Registration RCS
 * via `ImsManager` / `SipDelegateManager`.
 *
 * NEVER assumes `PERFORM_IMS_SINGLE_REGISTRATION` is granted — on stock non-privileged devices
 * this reports the exact restriction cleanly so the UI can guide users toward Direct IMS/ACS
 * or Open MLS Peer E2EE instead.
 */
object AndroidSipDelegateBridge {

    private const val PERM_SINGLE_REG = "android.permission.PERFORM_IMS_SINGLE_REGISTRATION"

    fun probe(context: Context, directImsConnected: Boolean = false, mlsEnabled: Boolean = true): RcsBridgeState {
        val api = Build.VERSION.SDK_INT
        val hasPerm = ContextCompat.checkSelfPermission(context, PERM_SINGLE_REG) ==
            PackageManager.PERMISSION_GRANTED

        if (api < Build.VERSION_CODES.S) {
            return RcsBridgeState(
                apiLevel = api,
                isSingleRegistrationPermissionGranted = false,
                isSipDelegateSupported = false,
                isSipDelegateRegistered = false,
                statusSummary = "Requires Android 12 (API 31+)",
                detailReason = "This device runs API $api. OS SipDelegateManager is unavailable; use Direct IMS/ACS or SMS fallback.",
                directImsConnected = directImsConnected,
                mlsE2eeReady = mlsEnabled
            )
        }

        val supported = runCatching {
            val imsManager = context.getSystemService(ImsManager::class.java)
            imsManager != null && hasPerm
        }.getOrDefault(false)

        val (summary, reason) = when {
            !hasPerm -> Pair(
                "Restricted on stock Android",
                "PERFORM_IMS_SINGLE_REGISTRATION is a privileged system permission not granted to sideloaded/Play Store apps on this ROM. Use Direct IMS/ACS credentials or Open MLS Peer E2EE below."
            )
            supported -> Pair(
                "Eligible — ready to register SipDelegate",
                "Privileged single-registration permission is granted. Tap Register to bind carrier IMS features."
            )
            else -> Pair(
                "Carrier / IMS manager unavailable",
                "Device reported ImsManager unavailable for this subscription."
            )
        }

        return RcsBridgeState(
            apiLevel = api,
            isSingleRegistrationPermissionGranted = hasPerm,
            isSipDelegateSupported = supported,
            isSipDelegateRegistered = false,
            statusSummary = summary,
            detailReason = reason,
            directImsConnected = directImsConnected,
            mlsE2eeReady = mlsEnabled
        )
    }
}
