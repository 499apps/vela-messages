package org.velamessages.app.ui.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.velamessages.app.platform.media.VelaVoicePlayerController
import org.velamessages.app.ui.components.FloatingVoicePlayerBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import org.velamessages.app.data.PendingSharePayload
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.data.VelaSkinCatalog
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.platform.media.ThemeWallpaperRepository
import org.velamessages.app.ui.components.ForwardOrSharePickerDialog
import org.velamessages.app.ui.components.WallpaperUrlGrabberDialog
import org.velamessages.app.ui.screens.BackupScreen
import org.velamessages.app.ui.screens.HelpScreen
import org.velamessages.app.ui.screens.InboxScreen
import org.velamessages.app.ui.screens.LanSyncScreen
import org.velamessages.app.ui.screens.PassbookScreen
import org.velamessages.app.ui.screens.RcsSettingsScreen
import org.velamessages.app.ui.screens.SettingsScreen
import org.velamessages.app.ui.screens.SpamScreen
import org.velamessages.app.ui.screens.StarredMessagesScreen
import org.velamessages.app.ui.screens.ThreadScreen
import org.velamessages.app.ui.screens.TrashScreen

object Routes {
    const val INBOX = "inbox"
    const val PASSBOOK = "passbook"
    const val SPAM = "spam"
    const val LAN_SYNC = "lan_sync"
    const val SETTINGS = "settings"
    const val THREAD = "thread/{conversationId}"
    const val TRASH = "trash"
    const val RCS = "rcs"
    const val BACKUP = "backup"
    const val STARRED = "starred"
    const val HELP = "help"

    fun thread(conversationId: String) = "thread/$conversationId"
}

private data class BottomTab(
    val route: String,
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
)

private val bottomTabs = listOf(
    BottomTab(Routes.INBOX, "Inbox", Icons.AutoMirrored.Filled.Chat),
    BottomTab(Routes.PASSBOOK, "Passbook", Icons.Default.AccountBalanceWallet),
    BottomTab(Routes.SPAM, "Spam", Icons.Default.Shield),
    BottomTab(Routes.LAN_SYNC, "Sync", Icons.Default.Devices),
    BottomTab(Routes.SETTINGS, "Settings", Icons.Default.Settings)
)

@Composable
fun VelaNavHost(
    activity: FragmentActivity,
    repository: VelaRepository,
    undoSendController: UndoSendController,
    initialConversationId: String?,
    onConsumeInitialConversation: () -> Unit,
    pendingSharePayload: PendingSharePayload? = null,
    onConsumeSharePayload: () -> Unit = {}
) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    val showBottomBar = bottomTabs.any { it.route == currentRoute }
    val allConversations by repository.conversations.collectAsState()
    val messagesByConv by repository.messagesByConversation.collectAsState()
    val activeVoicePlayback by VelaVoicePlayerController.state.collectAsState()
    val context = LocalContext.current
    var prefilledShareAttachments by remember { mutableStateOf<PendingSharePayload?>(null) }
    var sharedWallpaperUrl by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(initialConversationId) {
        if (!initialConversationId.isNullOrBlank()) {
            navController.navigate(Routes.thread(initialConversationId))
            onConsumeInitialConversation()
        }
    }

    if (pendingSharePayload != null) {
        val sharedUrl = remember(pendingSharePayload.text) {
            ThemeWallpaperRepository.extractFirstHttpUrl(pendingSharePayload.text)
        }
        ForwardOrSharePickerDialog(
            title = "Share to Conversation",
            conversations = allConversations.filter { it.deletedAtMs == null },
            onSelectConversation = { targetConv ->
                if (!pendingSharePayload.text.isNullOrBlank()) {
                    repository.updateDraft(targetConv.id, pendingSharePayload.text)
                }
                if (pendingSharePayload.attachments.isNotEmpty()) {
                    prefilledShareAttachments = pendingSharePayload
                }
                onConsumeSharePayload()
                navController.navigate(Routes.thread(targetConv.id))
            },
            actionBannerLabel = if (sharedUrl != null) "Grab Image from Link as Theme" else null,
            actionBannerTag = "share_use_url_as_theme_button",
            onActionBannerClick = if (sharedUrl != null) {
                {
                    sharedWallpaperUrl = sharedUrl
                    onConsumeSharePayload()
                }
            } else null,
            onDismiss = onConsumeSharePayload
        )
    }

    sharedWallpaperUrl?.let { incomingUrl ->
        val activeConvs = allConversations.filter { it.deletedAtMs == null }
        WallpaperUrlGrabberDialog(
            initialUrl = incomingUrl,
            targetLabel = "Shared Link Wallpaper",
            storageKey = VelaSkinCatalog.CUSTOM_PHOTO_SKIN_ID,
            conversations = activeConvs,
            allowTargetSelection = true,
            onWallpaperImported = { file, targetConvId ->
                sharedWallpaperUrl = null
                if (targetConvId == null) {
                    repository.updateSettings {
                        it.copy(
                            activeSkinId = VelaSkinCatalog.CUSTOM_PHOTO_SKIN_ID,
                            customWallpaperPath = file.absolutePath,
                            wallpaperScrimAlpha = VelaSkinCatalog.customPhotoSkin.defaultScrimAlpha
                        )
                    }
                    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                        android.widget.Toast.makeText(context, "Wallpaper applied globally", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            android.widget.Toast.makeText(context, "Wallpaper applied globally", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    val existing = repository.customizationFor(targetConvId)
                    repository.updateThreadCustomization(
                        existing.copy(
                            skinId = VelaSkinCatalog.CUSTOM_PHOTO_SKIN_ID,
                            customWallpaperPath = file.absolutePath,
                            wallpaperScrimAlpha = VelaSkinCatalog.customPhotoSkin.defaultScrimAlpha
                        )
                    )
                    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                        android.widget.Toast.makeText(context, "Wallpaper applied to selected chat", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            android.widget.Toast.makeText(context, "Wallpaper applied to selected chat", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    navController.navigate(Routes.thread(targetConvId))
                }
            },
            onDismiss = { sharedWallpaperUrl = null }
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    bottomTabs.forEach { tab ->
                        val selected = currentRoute == tab.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(tab.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = {
                                val currentDensity = LocalDensity.current
                                CompositionLocalProvider(
                                    LocalDensity provides Density(
                                        density = currentDensity.density,
                                        fontScale = currentDensity.fontScale.coerceAtMost(1.05f)
                                    )
                                ) {
                                    Text(
                                        text = tab.label,
                                        maxLines = 1,
                                        softWrap = false,
                                        fontSize = 10.sp,
                                        letterSpacing = (-0.25).sp
                                    )
                                }
                            }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            activeVoicePlayback?.let { playback ->
                FloatingVoicePlayerBar(
                    playback = playback,
                    onTogglePlayPause = { VelaVoicePlayerController.toggleActivePlayPause(context) },
                    onSeekFraction = { frac -> VelaVoicePlayerController.seekToFraction(frac) },
                    onCycleSpeed = { VelaVoicePlayerController.cycleSpeed() },
                    onClose = { VelaVoicePlayerController.stopAndDismiss() },
                    onOpenConversation = { targetConvId ->
                        if (targetConvId != backStack?.arguments?.getString("conversationId")) {
                            navController.navigate(Routes.thread(targetConvId)) {
                                launchSingleTop = true
                            }
                        }
                    },
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            NavHost(
                navController = navController,
                startDestination = Routes.INBOX,
                modifier = Modifier
                    .weight(1f)
                    .then(
                        if (activeVoicePlayback != null) {
                            Modifier.consumeWindowInsets(WindowInsets.statusBars)
                        } else {
                            Modifier
                        }
                    )
            ) {
            composable(Routes.INBOX) {
                val openSettingsTab: () -> Unit = {
                    navController.navigate(Routes.SETTINGS) {
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
                InboxScreen(
                    activity = activity,
                    repository = repository,
                    onOpenThread = { id -> navController.navigate(Routes.thread(id)) },
                    onOpenTrash = { navController.navigate(Routes.TRASH) },
                    onOpenBackup = { navController.navigate(Routes.BACKUP) },
                    onOpenRcs = { navController.navigate(Routes.RCS) },
                    onOpenStarred = { navController.navigate(Routes.STARRED) },
                    onOpenHelp = { navController.navigate(Routes.HELP) },
                    onOpenSettings = openSettingsTab
                )
            }
            composable(
                route = Routes.THREAD,
                arguments = listOf(navArgument("conversationId") { type = NavType.StringType })
            ) { entry ->
                val convId = entry.arguments?.getString("conversationId").orEmpty()
                val openSettingsTab: () -> Unit = {
                    navController.navigate(Routes.SETTINGS) {
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
                ThreadScreen(
                    activity = activity,
                    repository = repository,
                    undoSendController = undoSendController,
                    conversationId = convId,
                    initialAttachments = prefilledShareAttachments?.attachments.orEmpty(),
                    onConsumeInitialAttachments = { prefilledShareAttachments = null },
                    onOpenSettings = openSettingsTab,
                    onOpenStarred = { navController.navigate(Routes.STARRED) },
                    showFloatingVoicePlayer = false,
                    onBack = { navController.popBackStack() }
                )
            }
            composable(Routes.STARRED) {
                val starred = remember(allConversations, messagesByConv) {
                    repository.starredMessages()
                }
                StarredMessagesScreen(
                    starredItems = starred,
                    onOpenMessage = { convId, _ -> navController.navigate(Routes.thread(convId)) },
                    onUnstar = { convId, msgId -> repository.toggleStarMessage(convId, msgId) },
                    onUpdateMessageNote = { convId, msgId, note -> repository.setMessageNote(convId, msgId, note) },
                    onBack = { navController.popBackStack() }
                )
            }
            composable(Routes.PASSBOOK) {
                PassbookScreen(
                    repository = repository,
                    onOpenThread = { id -> navController.navigate(Routes.thread(id)) }
                )
            }
            composable(Routes.SPAM) {
                SpamScreen(repository = repository)
            }
            composable(Routes.TRASH) {
                TrashScreen(
                    repository = repository,
                    onBack = { navController.popBackStack() }
                )
            }
            composable(Routes.RCS) {
                RcsSettingsScreen(
                    repository = repository,
                    onBack = { navController.popBackStack() }
                )
            }
            composable(Routes.LAN_SYNC) {
                LanSyncScreen(repository = repository)
            }
            composable(Routes.BACKUP) {
                BackupScreen(
                    repository = repository,
                    onBack = { navController.popBackStack() }
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    repository = repository,
                    onOpenRcs = { navController.navigate(Routes.RCS) },
                    onOpenBackup = { navController.navigate(Routes.BACKUP) },
                    onOpenTrash = { navController.navigate(Routes.TRASH) },
                    onOpenStarred = { navController.navigate(Routes.STARRED) },
                    onOpenHelp = { navController.navigate(Routes.HELP) }
                )
            }
            composable(Routes.HELP) {
                HelpScreen(onBack = { navController.popBackStack() })
            }
        }
        }
    }
}
