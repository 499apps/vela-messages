package org.velamessages.app

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.platform.background.OtpAutoDeleteWorker
import org.velamessages.app.platform.background.ScheduledMessageWorker
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.platform.background.UnreadReminderWorker
import org.velamessages.app.platform.notifications.VelaNotificationManager
import org.velamessages.app.platform.rcs.AndroidSipDelegateBridge
import org.velamessages.app.platform.telephony.SimHelper
import org.velamessages.app.platform.telephony.TelephonySyncWorker

class VelaApplication : Application() {

    lateinit var repository: VelaRepository
        private set

    lateinit var undoSendController: UndoSendController
        private set

    override fun onCreate() {
        super.onCreate()
        repository = VelaRepository.create(this)
        undoSendController = UndoSendController(repository)

        VelaNotificationManager.ensureChannels(this)

        // Probe real active SIMs & RCS single-registration status honestly
        val activeSims = SimHelper.getActiveSims(this)
        if (activeSims.isNotEmpty()) {
            repository.updateSims(activeSims)
            repository.bridge.syncSims(activeSims)
        }
        val rcsState = AndroidSipDelegateBridge.probe(
            context = this,
            directImsConnected = repository.settings.value.rcsDirectImsEnabled,
            mlsEnabled = repository.settings.value.rcsMlsE2eeEnabled
        )
        repository.updateRcsBridgeState(rcsState)
        repository.bridge.syncRcsBridgeStatus(
            available = rcsState.isSipDelegateRegistered,
            reason = rcsState.detailReason
        )

        // Schedule periodic background jobs
        OtpAutoDeleteWorker.schedulePeriodic(this)
        UnreadReminderWorker.schedulePeriodic(this)
        ScheduledMessageWorker.schedulePeriodic(this)

        // Automatically import real SMS history on release builds when permission is already granted
        if (!BuildConfig.DEBUG &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
        ) {
            TelephonySyncWorker.startImmediate(this)
        }
    }
}
