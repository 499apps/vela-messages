package org.velamessages.app.platform.lansync

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.velamessages.app.R
import org.velamessages.app.VelaApplication
import org.velamessages.app.data.PairedBrowserSession
import org.velamessages.app.data.buildLanPairingUri
import org.velamessages.app.platform.notifications.VelaNotificationManager
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

/**
 * Foreground service managing the local Wi-Fi companion server lifecycle.
 *
 * In Phase 3, `startLanServer()` / `stopLanServer()` bind directly to `msg-lan-sync` via UniFFI
 * (`uniffi.vela_core.VelaEngine`). No messages ever leave the local Wi-Fi subnet.
 */
class LanSyncService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = applicationContext as? VelaApplication ?: return START_NOT_STICKY
        val repo = app.repository

        if (intent?.action == ACTION_STOP) {
            repo.bridge.stopLanSyncServer()
            repo.updateLanSyncState {
                it.copy(isRunning = false, serverUrl = "", qrPayload = "", pairingToken = "")
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        VelaNotificationManager.ensureChannels(this)
        val ip = findLocalIpv4Address() ?: "127.0.0.1"
        val port = 8765
        val rustServer = repo.bridge.startLanSyncServer(ip, port)
        val token = generatePairingToken()
        val url = rustServer?.first ?: "http://$ip:$port"
        val qrPayload = rustServer?.second ?: buildLanPairingUri(url, token)

        repo.updateLanSyncState {
            it.copy(
                isRunning = true,
                serverUrl = url,
                pairingToken = token,
                qrPayload = qrPayload,
                error = null
            )
        }

        val stopIntent = PendingIntent.getService(
            this,
            901,
            Intent(this, LanSyncService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, VelaNotificationManager.CHANNEL_LAN_SYNC)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Vela LAN Sync Active")
            .setContentText("Listening on $url (Wi-Fi only)")
            .setOngoing(true)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.action_stop_lan_sync),
                stopIntent
            )
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notification)
        }

        return START_STICKY
    }

    private fun generatePairingToken(): String {
        val bytes = ByteArray(12)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val ACTION_START = "org.velamessages.app.action.LAN_SYNC_START"
        private const val ACTION_STOP = "org.velamessages.app.action.LAN_SYNC_STOP"
        private const val NOTIF_ID = 4041

        fun start(context: Context) {
            val intent = Intent(context, LanSyncService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, LanSyncService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }

        fun findLocalIpv4Address(): String? {
            return runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
                for (intf in interfaces) {
                    if (intf.isLoopback || !intf.isUp) continue
                    for (addr in intf.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            return addr.hostAddress
                        }
                    }
                }
                null
            }.getOrNull()
        }

        fun demoPairedSession(): PairedBrowserSession = PairedBrowserSession(
            deviceLabel = "Chrome · Desktop",
            ipAddress = "192.168.1.42"
        )
    }
}
