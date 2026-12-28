package org.velamessages.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.fragment.app.FragmentActivity
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.PendingSharePayload
import org.velamessages.app.data.ThemeMode
import org.velamessages.app.platform.notifications.VelaNotificationManager
import org.velamessages.app.platform.telephony.SimHelper
import org.velamessages.app.ui.navigation.VelaNavHost
import org.velamessages.app.ui.theme.VelaTheme

class MainActivity : FragmentActivity() {

    private val initialConversationId = mutableStateOf<String?>(null)
    private val pendingSharePayload = mutableStateOf<PendingSharePayload?>(null)

    private val runtimePermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val app = application as VelaApplication
        val sims = SimHelper.getActiveSims(this)
        if (sims.isNotEmpty()) {
            app.repository.updateSims(sims)
        }
        // NOTE: Never auto-trigger historical SMS/MMS import here; import is strictly user-approved & one-time.
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)
        requestCorePermissions()

        val app = application as VelaApplication
        setContent {
            val settings by app.repository.settings.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val useDark = when (settings.themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            LaunchedEffect(useDark) {
                val barStyle = if (useDark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle
                )
            }
            LaunchedEffect(settings.blockScreenshots, settings.vaultUnlocked) {
                if (settings.blockScreenshots || settings.vaultUnlocked) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            VelaTheme(settings = settings) {
                VelaNavHost(
                    activity = this,
                    repository = app.repository,
                    undoSendController = app.undoSendController,
                    initialConversationId = initialConversationId.value,
                    onConsumeInitialConversation = { initialConversationId.value = null },
                    pendingSharePayload = pendingSharePayload.value,
                    onConsumeSharePayload = { pendingSharePayload.value = null }
                )
            }
        }
    }

    override fun onStop() {
        super.onStop()
        VelaNotificationManager.activeConversationId = null
        // Auto-lock Vault & zeroize in-memory Vault key whenever the app moves to background
        (application as? VelaApplication)?.repository?.lockVault()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val fromNotif = intent.getStringExtra(VelaNotificationManager.EXTRA_CONVERSATION_ID)
        if (!fromNotif.isNullOrBlank()) {
            VelaNotificationManager.cancelConversationNotifications(this, fromNotif)
            initialConversationId.value = fromNotif
            return
        }

        val action = intent.action
        if (action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            val sharedUris: List<Uri> = if (action == Intent.ACTION_SEND_MULTIPLE) {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            } else {
                listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            }
            val atts = sharedUris.map { uri ->
                val mime = contentResolver.getType(uri) ?: intent.type ?: "application/octet-stream"
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "shared_item"
                Attachment(
                    messageId = "pending",
                    mimeType = mime,
                    fileName = name,
                    localUri = uri.toString()
                )
            }
            if (!sharedText.isNullOrBlank() || atts.isNotEmpty()) {
                pendingSharePayload.value = PendingSharePayload(text = sharedText, attachments = atts)
            }
            return
        }

        val data = intent.data
        val scheme = data?.scheme?.lowercase()
        if (scheme in setOf("sms", "smsto", "mms", "mmsto")) {
            val recipient = data?.schemeSpecificPart?.substringBefore("?").orEmpty()
            if (recipient.isNotBlank()) {
                val app = application as VelaApplication
                val conv = app.repository.getOrCreateConversation(recipient)
                val body = intent.getStringExtra("sms_body") ?: intent.getStringExtra(Intent.EXTRA_TEXT)
                if (!body.isNullOrBlank()) {
                    app.repository.updateDraft(conv.id, body)
                }
                initialConversationId.value = conv.id
            }
        }
    }

    private fun requestCorePermissions() {
        val perms = buildList {
            add(Manifest.permission.READ_SMS)
            add(Manifest.permission.SEND_SMS)
            add(Manifest.permission.RECEIVE_SMS)
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.READ_PHONE_STATE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                add(Manifest.permission.READ_PHONE_NUMBERS)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            runtimePermissionsLauncher.launch(missing.toTypedArray())
        }
    }
}
