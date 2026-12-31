package org.velamessages.app.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import org.velamessages.app.data.InboxFilterState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.fragment.app.FragmentActivity
import org.velamessages.app.ui.components.NoteEditorDialog
import org.velamessages.app.platform.notifications.VelaNotificationManager
import org.velamessages.app.data.Conversation
import org.velamessages.app.data.DeviceContact
import org.velamessages.app.data.InboxCategory
import org.velamessages.app.data.IndexBucket
import org.velamessages.app.data.IndexedEntity
import org.velamessages.app.data.SearchQuery
import org.velamessages.app.data.SimInfo
import org.velamessages.app.data.SwipeAction
import androidx.compose.foundation.isSystemInDarkTheme
import org.velamessages.app.data.ThemeMode
import org.velamessages.app.data.VelaBackupMediaPacker
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.data.VelaSkinCatalog
import org.velamessages.app.ui.components.ChatSkinBackdrop
import org.velamessages.app.platform.contacts.ContactPhotoCache
import org.velamessages.app.platform.contacts.queryDeviceContacts
import org.velamessages.app.platform.contacts.resolveContactNamesForNumbers
import org.velamessages.app.platform.security.VaultBiometricManager
import org.velamessages.app.platform.telephony.DefaultSmsRoleManager
import org.velamessages.app.platform.telephony.TelephonySyncWorker
import org.velamessages.app.ui.components.AvatarBadge
import org.velamessages.app.ui.components.EntityMediaCarouselRow
import org.velamessages.app.ui.components.EntityPreviewBanner
import org.velamessages.app.ui.components.EnglishTextFormatting
import org.velamessages.app.ui.components.EntityQuickPreviewModal
import org.velamessages.app.ui.components.NewChatContactDialog
import org.velamessages.app.ui.components.RotarySelectorOverlay
import org.velamessages.app.ui.components.SimPillBadge
import org.velamessages.app.ui.components.SmallRotaryFab
import org.velamessages.app.ui.components.TransportBadge
import org.velamessages.app.ui.components.formatShortTime
import org.velamessages.app.ui.components.icon
import org.velamessages.app.ui.components.isRealLocalUri
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.OutlinedButton
import android.content.Context
import org.velamessages.app.platform.security.VelaClipboard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    activity: FragmentActivity?,
    repository: VelaRepository,
    onOpenThread: (String) -> Unit,
    onOpenTrash: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenRcs: () -> Unit,
    onOpenStarred: () -> Unit = {},
    onOpenHelp: () -> Unit = {},
    onOpenSettings: () -> Unit = {}
) {
    val context = LocalContext.current
    val allConversations by repository.conversations.collectAsState()
    val messagesByConv by repository.messagesByConversation.collectAsState()
    val folders by repository.folders.collectAsState()
    val sims by repository.sims.collectAsState()
    val settings by repository.settings.collectAsState()
    val indexedEntities by repository.indexedEntities.collectAsState()
    val syncProgress by repository.syncProgress.collectAsState()
    val isHydrating by repository.isHydrating.collectAsState()
    val inboxListState = rememberLazyListState()
    val bucketListState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val inboxFilter by repository.inboxFilter.collectAsState()
    val selectedCategory = inboxFilter.category
    val selectedFolderId = inboxFilter.folderId
    val filterUnreadOnly = inboxFilter.unreadOnly
    var activeBucket by rememberSaveable { mutableStateOf(IndexBucket.CHATS) }
    var rotaryOpen by remember { mutableStateOf(false) }
    var bucketSearchText by remember { mutableStateOf("") }
    var searchExpanded by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    var filterMedia by remember { mutableStateOf(false) }
    var filterLinks by remember { mutableStateOf(false) }
    var filterSimSlot by remember { mutableStateOf<Int?>(null) }
    var showMenu by remember { mutableStateOf(false) }
    var showNewChatDialog by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var deviceContacts by remember { mutableStateOf<List<DeviceContact>>(emptyList()) }
    var selectedConvIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var previewTargetEntity by remember { mutableStateOf<IndexedEntity?>(null) }
    var isDefaultSms by remember { mutableStateOf(DefaultSmsRoleManager.isDefaultSmsApp(context)) }
    var dismissedSyncCompletedAt by remember { mutableStateOf<Long?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current

    val importPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.READ_SMS] == true) {
            dismissedSyncCompletedAt = null
            TelephonySyncWorker.startImmediate(context, userApproved = true, forceResync = false)
        } else {
            repository.updateSyncProgress(
                org.velamessages.app.data.SyncProgress(
                    isRunning = false,
                    statusText = "SMS permission required",
                    errorMessage = "Allow SMS access to import your message history.",
                    completedAtMs = System.currentTimeMillis()
                )
            )
            dismissedSyncCompletedAt = null
        }
    }

    val startHistoryImport: () -> Unit = {
        dismissedSyncCompletedAt = null
        val hasReadSms = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED
        if (hasReadSms) {
            TelephonySyncWorker.startImmediate(context, userApproved = true, forceResync = false)
        } else {
            importPermLauncher.launch(
                arrayOf(Manifest.permission.READ_SMS, Manifest.permission.READ_CONTACTS)
            )
        }
    }

    val syncContactsIntoInbox: () -> Unit = {
        val numbersToResolve = repository.conversations.value
            .filter { !it.isGroup && it.deletedAtMs == null }
            .mapNotNull { it.participants.firstOrNull()?.takeIf(String::isNotBlank) }
        if (numbersToResolve.isNotEmpty()) {
            scope.launch {
                val resolved = resolveContactNamesForNumbers(context, numbersToResolve)
                val updatedCount = repository.syncContactNamesFromMap(resolved)
                if (updatedCount > 0) {
                    ContactPhotoCache.clear()
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isDefaultSms = DefaultSmsRoleManager.isDefaultSmsApp(context)
                syncContactsIntoInbox()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val copyToClipboard: (String) -> Unit = { text ->
        VelaClipboard.copyText(context, text)
    }
    val copySensitiveToClipboard: (String) -> Unit = { text ->
        VelaClipboard.copyText(context, text, label = "OTP Code", isSensitive = true)
    }

    val launchExternalEntityAction: (IndexedEntity) -> Unit = { entity ->
        when (entity.bucket) {
            IndexBucket.ADDRESSES -> {
                val uri = if (entity.value.startsWith("http")) {
                    Uri.parse(entity.value)
                } else {
                    Uri.parse("geo:0,0?q=${Uri.encode(entity.value)}")
                }
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            }
            IndexBucket.LINKS -> {
                val url = if (entity.value.startsWith("http")) entity.value else "https://${entity.value}"
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }
            IndexBucket.EMAILS -> {
                runCatching { context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${entity.value}"))) }
            }
            IndexBucket.PHONES -> {
                runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${entity.value}"))) }
            }
            IndexBucket.IMAGES, IndexBucket.VIDEOS, IndexBucket.FILES -> {
                if (isRealLocalUri(entity.uri)) {
                    val shareUri = VelaBackupMediaPacker.resolveShareableUri(context, entity.uri!!)
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(shareUri, entity.mimeType ?: "*/*")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { context.startActivity(intent) }
                }
            }
            else -> Unit
        }
    }

    val bucketCounts = remember(allConversations, messagesByConv, folders, indexedEntities) {
        repository.indexBucketCounts()
    }
    val bucketResults = remember(activeBucket, bucketSearchText, indexedEntities, folders, allConversations, messagesByConv) {
        repository.searchIndexedBucket(activeBucket, bucketSearchText)
    }

    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        isDefaultSms = DefaultSmsRoleManager.isDefaultSmsApp(context)
    }

    val filteredConversations = remember(allConversations, selectedCategory, selectedFolderId, filterUnreadOnly) {
        repository.filterConversations(
            category = selectedCategory,
            folderId = selectedFolderId,
            unreadOnly = filterUnreadOnly
        )
    }

    val topConversationId = filteredConversations.firstOrNull()?.id
    LaunchedEffect(selectedCategory, selectedFolderId, filterUnreadOnly) {
        inboxListState.scrollToItem(0)
    }
    LaunchedEffect(topConversationId, syncProgress.isRunning) {
        if (!syncProgress.isRunning && topConversationId != null && inboxListState.firstVisibleItemIndex <= 2) {
            inboxListState.scrollToItem(0)
        }
    }

    val isScrollingInbox by remember(activeBucket) {
        derivedStateOf {
            if (activeBucket == IndexBucket.CHATS) inboxListState.isScrollInProgress
            else bucketListState.isScrollInProgress
        }
    }
    val showScrollToTop by remember(activeBucket) {
        derivedStateOf {
            if (activeBucket == IndexBucket.CHATS) {
                inboxListState.firstVisibleItemIndex > 0
            } else {
                bucketListState.firstVisibleItemIndex > 0
            }
        }
    }
    var submenuConversation by remember { mutableStateOf<Conversation?>(null) }
    var noteTargetConversation by remember { mutableStateOf<Conversation?>(null) }

    val searchHits by produceState(
        initialValue = emptyList<org.velamessages.app.data.SearchHit>(),
        searchText,
        filterMedia,
        filterLinks,
        filterSimSlot,
        allConversations,
        messagesByConv
    ) {
        if (searchText.isBlank() && !filterMedia && !filterLinks && filterSimSlot == null) {
            value = emptyList()
            return@produceState
        }
        if (searchText.isNotBlank()) {
            delay(120L)
        }
        value = withContext(Dispatchers.Default) {
            repository.search(
                SearchQuery(
                    text = searchText,
                    hasMedia = filterMedia,
                    hasLink = filterLinks,
                    simSlot = filterSimSlot
                )
            )
        }
    }

    val unreadThreadsCount = remember(allConversations) {
        allConversations.count {
            it.deletedAtMs == null && !it.isArchived && it.category != InboxCategory.SPAM && it.unreadCount > 0
        }
    }

    LaunchedEffect(allConversations.size) {
        if (allConversations.isNotEmpty()) {
            syncContactsIntoInbox()
        }
    }

    LaunchedEffect(showNewChatDialog) {
        if (showNewChatDialog) {
            deviceContacts = queryDeviceContacts(context)
        }
    }

    BackHandler(
        enabled = selectedConvIds.isNotEmpty() ||
            previewTargetEntity != null ||
            rotaryOpen ||
            searchExpanded ||
            activeBucket != IndexBucket.CHATS
    ) {
        when {
            selectedConvIds.isNotEmpty() -> selectedConvIds = emptySet()
            previewTargetEntity != null -> previewTargetEntity = null
            rotaryOpen -> rotaryOpen = false
            searchExpanded -> {
                searchExpanded = false
                searchText = ""
            }
            activeBucket != IndexBucket.CHATS -> {
                activeBucket = IndexBucket.CHATS
                bucketSearchText = ""
            }
        }
    }

    val handleSwipeWithUndo: (Conversation, SwipeAction) -> Unit = { conv, action ->
        if (action == SwipeAction.CALL) {
            val phone = conv.participants.firstOrNull().orEmpty()
            context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
        } else {
            repository.applySwipeAction(conv.id, action)
            if ((action == SwipeAction.ARCHIVE && !conv.isArchived) ||
                action == SwipeAction.DELETE ||
                (action == SwipeAction.MARK_READ_UNREAD && conv.unreadCount > 0)
            ) {
                VelaNotificationManager.cancelConversationNotifications(context, conv.id)
            }
            if (action == SwipeAction.ARCHIVE || action == SwipeAction.DELETE) {
                scope.launch {
                    val res = snackbarHostState.showSnackbar(
                        message = if (action == SwipeAction.ARCHIVE) "Conversation archived" else "Moved to Trash",
                        actionLabel = "Undo",
                        duration = SnackbarDuration.Short
                    )
                    if (res == SnackbarResult.ActionPerformed) {
                        if (action == SwipeAction.ARCHIVE) {
                            repository.applySwipeAction(conv.id, SwipeAction.ARCHIVE)
                        } else {
                            repository.restoreConversation(conv.id)
                        }
                    }
                }
            }
        }
    }

    val inboxDark = when (settings.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val activeInboxSkin = remember(settings.activeSkinId) {
        VelaSkinCatalog.resolveSkinById(settings.activeSkinId)
    }
    val showInboxBackdrop = settings.applySkinToInbox &&
        activeInboxSkin.id != VelaSkinCatalog.DEFAULT_SKIN_ID

    Box(modifier = Modifier.fillMaxSize()) {
        if (showInboxBackdrop) {
            ChatSkinBackdrop(
                skin = activeInboxSkin,
                scrimAlpha = settings.wallpaperScrimAlpha,
                isDark = inboxDark,
                customWallpaperPath = settings.customWallpaperPath,
                extraFrostBoost = 0.10f,
                modifier = Modifier.matchParentSize()
            )
        }
    Scaffold(
        containerColor = if (showInboxBackdrop) Color.Transparent else MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (selectedConvIds.isNotEmpty()) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { selectedConvIds = emptySet() }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear selection")
                        }
                    },
                    title = { Text("${selectedConvIds.size} selected", fontWeight = FontWeight.SemiBold) },
                    actions = {
                        IconButton(
                            onClick = {
                                val targets = selectedConvIds.toList()
                                targets.forEach {
                                    repository.markConversationAsSpam(it)
                                    VelaNotificationManager.cancelConversationNotifications(context, it)
                                }
                                selectedConvIds = emptySet()
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        message = "Blocked & marked ${targets.size} as spam",
                                        duration = SnackbarDuration.Short
                                    )
                                }
                            },
                            modifier = Modifier.testTag("inbox_bulk_block_spam_button")
                        ) {
                            Icon(
                                Icons.Default.Block,
                                contentDescription = "Block & mark spam selected",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                        IconButton(onClick = {
                            repository.bulkApplyConversations(selectedConvIds, SwipeAction.PIN_TOGGLE)
                            selectedConvIds = emptySet()
                        }) { Icon(Icons.Default.PushPin, contentDescription = "Pin selected") }
                        IconButton(onClick = {
                            val targets = selectedConvIds.toList()
                            repository.bulkApplyConversations(selectedConvIds, SwipeAction.MARK_READ_UNREAD)
                            targets.forEach { convId ->
                                if (allConversations.firstOrNull { it.id == convId }?.let { it.unreadCount > 0 } == true) {
                                    VelaNotificationManager.cancelConversationNotifications(context, convId)
                                }
                            }
                            selectedConvIds = emptySet()
                        }) { Icon(Icons.Default.MarkEmailRead, contentDescription = "Mark selected read") }
                        IconButton(onClick = {
                            val targets = selectedConvIds.toList()
                            repository.bulkApplyConversations(selectedConvIds, SwipeAction.ARCHIVE)
                            targets.forEach { convId ->
                                if (allConversations.firstOrNull { it.id == convId }?.isArchived == false) {
                                    VelaNotificationManager.cancelConversationNotifications(context, convId)
                                }
                            }
                            selectedConvIds = emptySet()
                        }) { Icon(Icons.Default.Archive, contentDescription = "Archive selected") }
                        IconButton(onClick = {
                            val targets = selectedConvIds.toList()
                            repository.bulkApplyConversations(selectedConvIds, SwipeAction.DELETE)
                            targets.forEach { VelaNotificationManager.cancelConversationNotifications(context, it) }
                            selectedConvIds = emptySet()
                        }) { Icon(Icons.Default.Delete, contentDescription = "Delete selected") }
                    }
                )
            } else {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = if (showInboxBackdrop) {
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.62f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    }
                ),
                title = {
                    if (!searchExpanded) {
                        Column {
                            Text("Vela Messages", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (unreadThreadsCount > 0) "$unreadThreadsCount unread · 100% private & offline"
                                else "100% private & offline",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        OutlinedTextField(
                            value = searchText,
                            onValueChange = { searchText = it },
                            placeholder = { Text("Search messages, senders...") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {
                        searchExpanded = !searchExpanded
                        if (!searchExpanded) {
                            searchText = ""
                            filterMedia = false
                            filterLinks = false
                            filterSimSlot = null
                        }
                    }) {
                        Icon(
                            if (searchExpanded) Icons.Default.Close else Icons.Default.Search,
                            contentDescription = "Search"
                        )
                    }
                    IconButton(onClick = {
                        VaultBiometricManager.authenticate(
                            activity = activity ?: return@IconButton,
                            onSuccess = {
                                repository.updateSettings { it.copy(vaultUnlocked = true) }
                                Toast.makeText(context, "Vault unlocked", Toast.LENGTH_SHORT).show()
                            },
                            onError = { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
                        )
                    }) {
                        Icon(Icons.Default.Lock, contentDescription = "Unlock Vault")
                    }
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More")
                        }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Starred Messages") },
                                leadingIcon = { Icon(Icons.Default.Star, null) },
                                onClick = { showMenu = false; onOpenStarred() }
                            )
                            DropdownMenuItem(
                                text = { Text("New Folder") },
                                leadingIcon = { Icon(Icons.Default.Add, null) },
                                onClick = { showMenu = false; showNewFolderDialog = true }
                            )
                            DropdownMenuItem(
                                text = { Text("RCS Transport Status") },
                                leadingIcon = { Icon(Icons.Default.WifiTethering, null) },
                                onClick = { showMenu = false; onOpenRcs() }
                            )
                            DropdownMenuItem(
                                text = { Text("Backup & Export") },
                                leadingIcon = { Icon(Icons.Default.CloudUpload, null) },
                                onClick = { showMenu = false; onOpenBackup() }
                            )
                            DropdownMenuItem(
                                text = { Text("Trash Bin (30-day)") },
                                leadingIcon = { Icon(Icons.Default.DeleteSweep, null) },
                                onClick = { showMenu = false; onOpenTrash() }
                            )
                            DropdownMenuItem(
                                text = { Text("Help & Guide") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.HelpOutline, null) },
                                onClick = { showMenu = false; onOpenHelp() }
                            )
                        }
                    }
                }
            )
            }
        },
        floatingActionButton = {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AnimatedVisibility(
                    visible = !rotaryOpen && !searchExpanded && showScrollToTop,
                    enter = fadeIn() + scaleIn(),
                    exit = fadeOut() + scaleOut()
                ) {
                    SmallFloatingActionButton(
                        onClick = {
                            scope.launch {
                                if (activeBucket == IndexBucket.CHATS) {
                                    inboxListState.animateScrollToItem(0)
                                } else {
                                    bucketListState.animateScrollToItem(0)
                                }
                            }
                        }
                    ) {
                        Icon(
                            Icons.Default.KeyboardArrowUp,
                            contentDescription = "Scroll to top"
                        )
                    }
                }
                if (!rotaryOpen) {
                    SmallRotaryFab(
                        activeBucket = activeBucket,
                        bucketCounts = bucketCounts,
                        onClick = { rotaryOpen = true },
                        showActivePill = false,
                        isScrolling = isScrollingInbox
                    )
                }
                AnimatedVisibility(
                    visible = !rotaryOpen && activeBucket == IndexBucket.CHATS && !isScrollingInbox,
                    enter = fadeIn() + scaleIn(),
                    exit = fadeOut() + scaleOut()
                ) {
                    FloatingActionButton(onClick = { showNewChatDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "New message")
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (!isDefaultSms && !searchExpanded) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Set Vela as default SMS app",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                "Needed to receive, send & categorize SMS/MMS offline.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = {
                            DefaultSmsRoleManager.createRequestDefaultSmsIntent(context)?.let {
                                roleLauncher.launch(it)
                            }
                        }) {
                            Text("Enable")
                        }
                    }
                }
            }

            // One-time user-approved historical import prompt (never auto-runs)
            val showImportApprovalCard = !searchExpanded &&
                !isHydrating &&
                !settings.initialHistoryImportCompleted &&
                !settings.initialImportPromptDismissed &&
                !syncProgress.isRunning &&
                syncProgress.completedAtMs == null
            if (showImportApprovalCard) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("inbox_import_approval_card"),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Import Existing SMS & MMS?",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "One-time offline import of your device's existing messages. After this, new messages arrive automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = startHistoryImport,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("inbox_approve_import_button")
                            ) {
                                Text("Import History (One-Time)", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = {
                                    repository.updateSettings { it.copy(initialImportPromptDismissed = true) }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("inbox_dismiss_import_button")
                            ) {
                                Text("Not Now", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            // Live Import Progress / Completion / Error Banner (always visible until dismissed)
            val showSyncCard = syncProgress.isRunning ||
                (syncProgress.completedAtMs != null && syncProgress.completedAtMs != dismissedSyncCompletedAt)
            if (showSyncCard && !searchExpanded) {
                val hasError = !syncProgress.isRunning && syncProgress.errorMessage != null
                val cardBg = when {
                    hasError -> MaterialTheme.colorScheme.errorContainer
                    syncProgress.isRunning -> MaterialTheme.colorScheme.primaryContainer
                    else -> MaterialTheme.colorScheme.surfaceContainerHigh
                }
                val contentTint = when {
                    hasError -> MaterialTheme.colorScheme.onErrorContainer
                    syncProgress.isRunning -> MaterialTheme.colorScheme.onPrimaryContainer
                    else -> MaterialTheme.colorScheme.onSurface
                }
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    colors = CardDefaults.cardColors(containerColor = cardBg)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            when {
                                syncProgress.isRunning -> CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = contentTint
                                )
                                hasError -> Icon(
                                    Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = contentTint,
                                    modifier = Modifier.size(18.dp)
                                )
                                else -> Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = Color(0xFF10B981),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        syncProgress.isRunning -> "Importing Messages"
                                        hasError -> "Import Needs Attention"
                                        syncProgress.importedCount == 0 && syncProgress.skippedDuplicates == 0 -> "No Messages Found"
                                        else -> "Import Complete"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = contentTint,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = syncProgress.errorMessage ?: syncProgress.statusText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentTint.copy(alpha = 0.85f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (syncProgress.isRunning) {
                                syncProgress.progressFraction?.let { frac ->
                                    Text(
                                        text = "${(frac * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = contentTint,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = { dismissedSyncCompletedAt = syncProgress.completedAtMs },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Dismiss import status",
                                        tint = contentTint,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        if (syncProgress.isRunning) {
                            val frac = syncProgress.progressFraction
                            if (frac != null) {
                                LinearProgressIndicator(
                                    progress = { frac },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .testTag("sync_progress_bar")
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .testTag("sync_progress_bar")
                                )
                            }
                        } else if (hasError) {
                            Button(
                                onClick = startHistoryImport,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Retry Import", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }

            if (searchExpanded) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = filterMedia,
                        onClick = { filterMedia = !filterMedia },
                        label = { Text("Has Media") }
                    )
                    FilterChip(
                        selected = filterLinks,
                        onClick = { filterLinks = !filterLinks },
                        label = { Text("Has Links") }
                    )
                    sims.forEach { sim ->
                        FilterChip(
                            selected = filterSimSlot == sim.slotIndex,
                            onClick = {
                                filterSimSlot = if (filterSimSlot == sim.slotIndex) null else sim.slotIndex
                            },
                            label = { Text("${sim.shortBadge} · ${sim.displayName}") }
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(searchHits, key = { it.messageId }) { hit ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenThread(hit.conversationId) }
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(hit.conversationTitle, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        formatShortTime(hit.sentAtMs),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    hit.snippet,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    if (searchHits.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "Type a keyword or toggle a filter to search FTS index.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            } else if (activeBucket != IndexBucket.CHATS) {
                // Indexed View populated by internal search & ranking algorithm
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                activeBucket.icon(),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Indexed ${activeBucket.label} (${bucketResults.size})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        TextButton(onClick = {
                            activeBucket = IndexBucket.CHATS
                            bucketSearchText = ""
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Chats", maxLines = 1, softWrap = false)
                        }
                    }

                    OutlinedTextField(
                        value = bucketSearchText,
                        onValueChange = { bucketSearchText = it },
                        placeholder = { Text("Filter indexed ${activeBucket.label.lowercase()}...") },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("inbox_bucket_search_input")
                    )

                    LazyColumn(
                        state = bucketListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 120.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (activeBucket in setOf(IndexBucket.IMAGES, IndexBucket.VIDEOS, IndexBucket.FILES) &&
                            bucketResults.isNotEmpty()
                        ) {
                            item(key = "inbox_hero_horizontal_gallery") {
                                var activeGalleryIndex by remember(activeBucket, bucketSearchText, bucketResults.size) {
                                    mutableIntStateOf(0)
                                }
                                val safeIndex = activeGalleryIndex.coerceIn(0, bucketResults.lastIndex)
                                val focusedItem = bucketResults[safeIndex]

                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    EntityMediaCarouselRow(
                                        entities = bucketResults,
                                        onEntityClick = { previewTargetEntity = it },
                                        cardWidthDp = 268.dp,
                                        cardHeightDp = 208.dp,
                                        carouselTestTag = "inbox_horizontal_gallery",
                                        itemTagPrefix = "inbox_gallery_item",
                                        onActiveIndexChanged = { activeGalleryIndex = it }
                                    )

                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { previewTargetEntity = focusedItem }
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = focusedItem.value,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Text(
                                                    text = formatShortTime(focusedItem.timestampMs),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                            Text(
                                                text = "${focusedItem.conversationTitle} · ${focusedItem.contextSnippet}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Column(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Button(
                                                    onClick = { previewTargetEntity = focusedItem },
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Text("Quick Preview", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                                }
                                                OutlinedButton(
                                                    onClick = { onOpenThread(focusedItem.conversationId) },
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Text("Open in Chat", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            val byConversation = bucketResults.groupBy { it.conversationId }
                            if (byConversation.size >= 2) {
                                item(key = "hdr_by_conv") {
                                    Text(
                                        text = "BY CONVERSATION",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                }
                                byConversation.forEach { (convId, groupItems) ->
                                    val convTitle = groupItems.first().conversationTitle
                                    item(key = "conv_rail_$convId") {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "$convTitle (${groupItems.size})",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                TextButton(onClick = { onOpenThread(convId) }) {
                                                    Text("Open", maxLines = 1, softWrap = false)
                                                }
                                            }
                                            EntityMediaCarouselRow(
                                                entities = groupItems,
                                                onEntityClick = { previewTargetEntity = it },
                                                cardWidthDp = 228.dp,
                                                cardHeightDp = 164.dp,
                                                carouselTestTag = "inbox_conv_gallery_$convId",
                                                itemTagPrefix = "inbox_conv_item_$convId"
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            items(bucketResults, key = { it.id }) { entity ->
                                val folderPreviews = remember(entity.id, allConversations) {
                                    if (entity.bucket == IndexBucket.FOLDERS) {
                                        repository.folderPreviewConversations(entity.conversationId)
                                    } else emptyList()
                                }
                                IndexedEntityCard(
                                    entity = entity,
                                    folderPreviews = folderPreviews,
                                    onCopy = { value ->
                                        if (entity.bucket == IndexBucket.CODES) copySensitiveToClipboard(value)
                                        else copyToClipboard(value)
                                    },
                                    onQuickPreview = { previewTargetEntity = entity },
                                    onOpenEntity = {
                                        when (entity.bucket) {
                                            IndexBucket.FOLDERS -> {
                                                repository.updateInboxFilter {
                                                    it.copy(folderId = entity.conversationId, category = null)
                                                }
                                                activeBucket = IndexBucket.CHATS
                                            }
                                            else -> onOpenThread(entity.conversationId)
                                        }
                                    },
                                    onExternalAction = { launchExternalEntityAction(entity) }
                                )
                            }
                        }
                        if (bucketResults.isEmpty()) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(32.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "No indexed ${activeBucket.label.lowercase()} matched.",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                // Auto-category + custom user folder filter chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedCategory == null && selectedFolderId == null && !filterUnreadOnly,
                        onClick = {
                            repository.updateInboxFilter { InboxFilterState() }
                        },
                        label = { Text("All") }
                    )
                    FilterChip(
                        selected = filterUnreadOnly,
                        onClick = {
                            repository.updateInboxFilter { it.copy(unreadOnly = !it.unreadOnly) }
                        },
                        modifier = Modifier.testTag("inbox_filter_unread_chip"),
                        leadingIcon = if (unreadThreadsCount > 0 || filterUnreadOnly) {
                            {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (filterUnreadOnly) MaterialTheme.colorScheme.onSecondaryContainer
                                            else Color(0xFFA855F7)
                                        )
                                )
                            }
                        } else null,
                        label = {
                            Text(if (unreadThreadsCount > 0) "Unread ($unreadThreadsCount)" else "Unread")
                        }
                    )
                    InboxCategory.entries.filter { it != InboxCategory.SPAM }.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat && selectedFolderId == null,
                            onClick = {
                                repository.updateInboxFilter { it.copy(category = cat, folderId = null) }
                            },
                            label = { Text(cat.label) }
                        )
                    }
                    folders.forEach { folder ->
                        FilterChip(
                            selected = selectedFolderId == folder.id,
                            onClick = {
                                repository.updateInboxFilter { it.copy(folderId = folder.id, category = null) }
                            },
                            label = { Text(folder.name) }
                        )
                    }
                }

                val pinned = filteredConversations.filter { it.isPinned }
                val regular = filteredConversations.filter { !it.isPinned }

                LazyColumn(
                    state = inboxListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 176.dp)
                ) {
                    if (filteredConversations.isEmpty()) {
                        item(key = "empty_inbox") {
                            if (filterUnreadOnly) {
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 24.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                                    )
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(20.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = "All caught up!",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "No unread messages match this filter.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Button(
                                            onClick = {
                                                repository.updateInboxFilter { it.copy(unreadOnly = false) }
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("inbox_clear_unread_filter_button")
                                        ) {
                                            Text("Show All Messages", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            } else {
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 24.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                                    )
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(20.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = "Your inbox is 100% local & private",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "No cloud servers, no ads, no tracking. Import your existing SMS history or start a new conversation.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Button(
                                            enabled = !syncProgress.isRunning,
                                            onClick = startHistoryImport,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            if (syncProgress.isRunning) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(16.dp),
                                                    strokeWidth = 2.dp
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Text("Importing…", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                            } else {
                                                Text("Import SMS History", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { showNewChatDialog = true },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Start New Message", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (pinned.isNotEmpty()) {
                        item(key = "hdr_pinned") {
                            SectionLabel("PINNED (${pinned.size})")
                        }
                        items(pinned, key = { "pin_${it.id}" }) { conv ->
                            val isSelected = conv.id in selectedConvIds
                            SwipeableConversationRow(
                                conversation = conv,
                                sims = sims,
                                compact = settings.compactInbox,
                                isSelected = isSelected,
                                hasWallpaperBackdrop = showInboxBackdrop,
                                swipeLeftAction = settings.swipeLeftAction,
                                swipeRightAction = settings.swipeRightAction,
                                onSwipe = { action -> handleSwipeWithUndo(conv, action) },
                                onLongClick = {
                                    if (selectedConvIds.isNotEmpty()) {
                                        selectedConvIds = if (isSelected) selectedConvIds - conv.id else selectedConvIds + conv.id
                                    } else {
                                        submenuConversation = conv
                                    }
                                },
                                onClick = {
                                    if (selectedConvIds.isNotEmpty()) {
                                        selectedConvIds = if (isSelected) selectedConvIds - conv.id else selectedConvIds + conv.id
                                    } else if (conv.isVaultLocked && !settings.vaultUnlocked && activity != null) {
                                        VaultBiometricManager.authenticate(
                                            activity = activity,
                                            onSuccess = {
                                                repository.updateSettings { it.copy(vaultUnlocked = true) }
                                                onOpenThread(conv.id)
                                            },
                                            onError = { err ->
                                                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                            }
                                        )
                                    } else {
                                        onOpenThread(conv.id)
                                    }
                                }
                            )
                        }
                    }

                    if (regular.isNotEmpty()) {
                        if (pinned.isNotEmpty()) {
                            item(key = "hdr_recent") {
                                SectionLabel("CONVERSATIONS")
                            }
                        }
                        items(regular, key = { it.id }) { conv ->
                            val isSelected = conv.id in selectedConvIds
                            SwipeableConversationRow(
                                conversation = conv,
                                sims = sims,
                                compact = settings.compactInbox,
                                isSelected = isSelected,
                                hasWallpaperBackdrop = showInboxBackdrop,
                                swipeLeftAction = settings.swipeLeftAction,
                                swipeRightAction = settings.swipeRightAction,
                                onSwipe = { action -> handleSwipeWithUndo(conv, action) },
                                onLongClick = {
                                    if (selectedConvIds.isNotEmpty()) {
                                        selectedConvIds = if (isSelected) selectedConvIds - conv.id else selectedConvIds + conv.id
                                    } else {
                                        submenuConversation = conv
                                    }
                                },
                                onClick = {
                                    if (selectedConvIds.isNotEmpty()) {
                                        selectedConvIds = if (isSelected) selectedConvIds - conv.id else selectedConvIds + conv.id
                                    } else if (conv.isVaultLocked && !settings.vaultUnlocked && activity != null) {
                                        VaultBiometricManager.authenticate(
                                            activity = activity,
                                            onSuccess = {
                                                repository.updateSettings { it.copy(vaultUnlocked = true) }
                                                onOpenThread(conv.id)
                                            },
                                            onError = { err ->
                                                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                            }
                                        )
                                    } else {
                                        onOpenThread(conv.id)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showNewChatDialog) {
        NewChatContactDialog(
            contacts = deviceContacts,
            onStartChat = { participants, displayName ->
                val primary = participants.firstOrNull().orEmpty()
                val conv = repository.getOrCreateConversation(
                    address = primary,
                    displayName = displayName,
                    participants = participants
                )
                showNewChatDialog = false
                onOpenThread(conv.id)
            },
            onDismiss = { showNewChatDialog = false }
        )
    }

    if (showNewFolderDialog) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("Create Custom Folder") },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    keyboardOptions = EnglishTextFormatting.wordsKeyboardOptions
                )
            },
            confirmButton = {
                Button(
                    enabled = folderName.isNotBlank(),
                    onClick = {
                        repository.createFolder(folderName)
                        showNewFolderDialog = false
                    }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") }
            }
        )
    }

    submenuConversation?.let { target ->
        val conv = allConversations.firstOrNull { it.id == target.id } ?: target
        val phoneSubtitle = conv.participants.firstOrNull()
            ?.takeIf { !conv.isGroup && it.isNotBlank() && !it.equals(conv.title, ignoreCase = true) }
        Dialog(
            onDismissRequest = { submenuConversation = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp)
                        .testTag("inbox_conversation_submenu")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = conv.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (phoneSubtitle != null) {
                            Text(
                                text = phoneSubtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                    InboxSubmenuRow(
                        icon = Icons.Default.Block,
                        label = "Flag as Spam / Block",
                        tint = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                        testTag = "inbox_submenu_flag_spam_block",
                        onClick = {
                            val prevCategory = conv.category
                            repository.markConversationAsSpam(conv.id)
                            VelaNotificationManager.cancelConversationNotifications(context, conv.id)
                            submenuConversation = null
                            scope.launch {
                                val res = snackbarHostState.showSnackbar(
                                    message = "Blocked & marked as spam",
                                    actionLabel = "Undo",
                                    duration = SnackbarDuration.Short
                                )
                                if (res == SnackbarResult.ActionPerformed) {
                                    repository.restoreConversationFromSpam(conv.id, prevCategory)
                                }
                            }
                        }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    InboxSubmenuRow(
                        icon = Icons.Default.EditNote,
                        label = if (conv.note.isNullOrBlank()) "Add Note" else "Edit Note",
                        testTag = "inbox_submenu_note",
                        onClick = {
                            noteTargetConversation = conv
                            submenuConversation = null
                        }
                    )
                    InboxSubmenuRow(
                        icon = Icons.Default.PushPin,
                        label = if (conv.isPinned) "Unpin Conversation" else "Pin Conversation",
                        testTag = "inbox_submenu_pin",
                        onClick = {
                            repository.applySwipeAction(conv.id, SwipeAction.PIN_TOGGLE)
                            submenuConversation = null
                        }
                    )
                    InboxSubmenuRow(
                        icon = if (conv.unreadCount > 0) Icons.Default.MarkEmailRead else Icons.Default.MarkEmailUnread,
                        label = if (conv.unreadCount > 0) "Mark as Read" else "Mark as Unread",
                        testTag = "inbox_submenu_read_unread",
                        onClick = {
                            val wasUnread = conv.unreadCount > 0
                            repository.applySwipeAction(conv.id, SwipeAction.MARK_READ_UNREAD)
                            if (wasUnread) {
                                VelaNotificationManager.cancelConversationNotifications(context, conv.id)
                            }
                            submenuConversation = null
                        }
                    )
                    InboxSubmenuRow(
                        icon = if (conv.isMuted) Icons.Default.Notifications else Icons.Default.NotificationsOff,
                        label = if (conv.isMuted) "Unmute Notifications" else "Mute Notifications",
                        testTag = "inbox_submenu_mute",
                        onClick = {
                            repository.applySwipeAction(conv.id, SwipeAction.MUTE_TOGGLE)
                            submenuConversation = null
                        }
                    )
                    InboxSubmenuRow(
                        icon = Icons.Default.Archive,
                        label = if (conv.isArchived) "Unarchive" else "Archive",
                        testTag = "inbox_submenu_archive",
                        onClick = {
                            submenuConversation = null
                            handleSwipeWithUndo(conv, SwipeAction.ARCHIVE)
                        }
                    )
                    InboxSubmenuRow(
                        icon = Icons.Default.Checklist,
                        label = "Select Multiple",
                        testTag = "inbox_submenu_select_multiple",
                        onClick = {
                            selectedConvIds = setOf(conv.id)
                            submenuConversation = null
                        }
                    )
                    InboxSubmenuRow(
                        icon = Icons.Default.Delete,
                        label = "Delete",
                        tint = MaterialTheme.colorScheme.error,
                        testTag = "inbox_submenu_delete",
                        onClick = {
                            submenuConversation = null
                            handleSwipeWithUndo(conv, SwipeAction.DELETE)
                        }
                    )
                }
            }
        }
    }

    noteTargetConversation?.let { target ->
        val live = allConversations.firstOrNull { it.id == target.id } ?: target
        NoteEditorDialog(
            title = if (live.note.isNullOrBlank()) "Add Contact Note" else "Edit Contact Note",
            subtitle = live.title,
            initialNote = live.note,
            onSave = { newNote ->
                repository.setConversationNote(live.id, newNote)
                noteTargetConversation = null
            },
            onDismiss = { noteTargetConversation = null }
        )
    }

    // Interactive Quick Preview modal for photos, files, maps, links, etc.
    val modalFolderPreviews = remember(previewTargetEntity?.id, allConversations) {
        val target = previewTargetEntity
        if (target != null && target.bucket == IndexBucket.FOLDERS) {
            repository.folderPreviewConversations(target.conversationId)
        } else emptyList()
    }
    EntityQuickPreviewModal(
        entity = previewTargetEntity,
        folderPreviews = modalFolderPreviews,
        onDismiss = { previewTargetEntity = null },
        onCopy = { value ->
            if (previewTargetEntity?.bucket == IndexBucket.CODES) copySensitiveToClipboard(value)
            else copyToClipboard(value)
        },
        onOpenInChat = { targetId ->
            val current = previewTargetEntity
            if (current?.bucket == IndexBucket.FOLDERS) {
                repository.updateInboxFilter { it.copy(folderId = targetId, category = null) }
                activeBucket = IndexBucket.CHATS
            } else {
                onOpenThread(targetId)
            }
        },
        onExternalAction = launchExternalEntityAction
    )

    // Large circular Watch-style Rotary Dial Selector Overlay
    RotarySelectorOverlay(
        visible = rotaryOpen,
        activeBucket = activeBucket,
        bucketCounts = bucketCounts,
        onSelectBucket = { bucket ->
            when (bucket) {
                IndexBucket.STARRED -> onOpenStarred()
                IndexBucket.SETTINGS -> onOpenSettings()
                else -> {
                    activeBucket = bucket
                    bucketSearchText = ""
                    searchExpanded = false
                }
            }
        },
        onDismiss = { rotaryOpen = false }
    )
    } // end root Box
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
    )
}

@Composable
private fun IndexedEntityCard(
    entity: IndexedEntity,
    folderPreviews: List<Conversation>,
    onCopy: (String) -> Unit,
    onQuickPreview: () -> Unit,
    onOpenEntity: () -> Unit,
    onExternalAction: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onQuickPreview)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = entity.bucket.icon(),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = entity.displayLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = formatShortTime(entity.timestampMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            EntityPreviewBanner(
                entity = entity,
                folderPreviews = folderPreviews,
                onQuickPreview = onQuickPreview,
                onCopy = onCopy
            )

            Text(
                text = "${entity.conversationTitle} · ${entity.contextSnippet}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                when (entity.bucket) {
                    IndexBucket.ADDRESSES -> {
                        Button(onClick = onExternalAction, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Open in Maps", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = { onCopy(entity.value) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Copy Address", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IndexBucket.LINKS -> {
                        Button(onClick = onExternalAction, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Open Link", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = { onCopy(entity.value) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Copy Link", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IndexBucket.EMAILS -> {
                        Button(onClick = onExternalAction, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Compose Email", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = { onCopy(entity.value) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Copy Email", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IndexBucket.PHONES -> {
                        Button(onClick = onExternalAction, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Call Number", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = { onCopy(entity.value) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Copy Number", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IndexBucket.CODES -> {
                        Button(onClick = { onCopy(entity.value) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Copy Code", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IndexBucket.IMAGES -> {
                        Button(onClick = onQuickPreview, modifier = Modifier.fillMaxWidth()) {
                            Text("Quick Preview", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = onOpenEntity, modifier = Modifier.fillMaxWidth()) {
                            Text("Open Photo in Chat", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IndexBucket.VIDEOS -> {
                        Button(onClick = onQuickPreview, modifier = Modifier.fillMaxWidth()) {
                            Text("Quick Preview", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = onOpenEntity, modifier = Modifier.fillMaxWidth()) {
                            Text("Open Video in Chat", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IndexBucket.FILES -> {
                        Button(onClick = onQuickPreview, modifier = Modifier.fillMaxWidth()) {
                            Text("Quick Preview", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = onOpenEntity, modifier = Modifier.fillMaxWidth()) {
                            Text("View in Conversation", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IndexBucket.FOLDERS -> {
                        OutlinedButton(onClick = onOpenEntity, modifier = Modifier.fillMaxWidth()) {
                            Text("Open Folder", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IndexBucket.STARRED -> {
                        OutlinedButton(onClick = onOpenEntity, modifier = Modifier.fillMaxWidth()) {
                            Text("Open Starred Message", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IndexBucket.NOTES -> {
                        Button(onClick = { onCopy(entity.value) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Copy Note", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = onOpenEntity, modifier = Modifier.fillMaxWidth()) {
                            Text("Open in Conversation", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IndexBucket.CHATS, IndexBucket.SETTINGS -> Unit
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun SwipeableConversationRow(
    conversation: Conversation,
    sims: List<SimInfo>,
    compact: Boolean = false,
    isSelected: Boolean = false,
    hasWallpaperBackdrop: Boolean = false,
    swipeLeftAction: SwipeAction,
    swipeRightAction: SwipeAction,
    onSwipe: (SwipeAction) -> Unit,
    onLongClick: () -> Unit = {},
    onClick: () -> Unit
) {
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            when (value) {
                SwipeToDismissBoxValue.EndToStart -> {
                    if (swipeLeftAction != SwipeAction.NONE) onSwipe(swipeLeftAction)
                    false
                }
                SwipeToDismissBoxValue.StartToEnd -> {
                    if (swipeRightAction != SwipeAction.NONE) onSwipe(swipeRightAction)
                    false
                }
                SwipeToDismissBoxValue.Settled -> false
            }
        }
    )

    SwipeToDismissBox(
        state = dismissState,
        backgroundContent = {
            if (dismissState.dismissDirection != SwipeToDismissBoxValue.Settled) {
                val isStart = dismissState.dismissDirection == SwipeToDismissBoxValue.StartToEnd
                val action = if (isStart) swipeRightAction else swipeLeftAction
                val bgColor = when (action) {
                    SwipeAction.DELETE -> Color(0xFFB91C1C)
                    SwipeAction.ARCHIVE -> Color(0xFF0369A1)
                    SwipeAction.MARK_READ_UNREAD -> Color(0xFF047857)
                    else -> MaterialTheme.colorScheme.surfaceVariant
                }
                val icon = when (action) {
                    SwipeAction.DELETE -> Icons.Default.Delete
                    SwipeAction.ARCHIVE -> Icons.Default.Archive
                    else -> Icons.Default.MarkEmailRead
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(bgColor)
                        .padding(horizontal = 24.dp),
                    contentAlignment = if (isStart) Alignment.CenterStart else Alignment.CenterEnd
                ) {
                    Icon(icon, contentDescription = action.label, tint = Color.White)
                }
            }
        }
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("inbox_conv_row_${conversation.id}")
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick
                ),
            color = when {
                hasWallpaperBackdrop && isSelected -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.60f)
                hasWallpaperBackdrop && conversation.unreadCount > 0 -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.52f)
                hasWallpaperBackdrop -> MaterialTheme.colorScheme.surface.copy(alpha = 0.34f)
                isSelected -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                conversation.unreadCount > 0 -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
                else -> MaterialTheme.colorScheme.surface
            }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = if (compact) 7.dp else 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AvatarBadge(
                    title = conversation.title,
                    seed = conversation.id.hashCode(),
                    size = if (compact) 46.dp else 52.dp,
                    phoneNumber = if (!conversation.isGroup) conversation.participants.firstOrNull() else null,
                    isUnread = conversation.unreadCount > 0
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = conversation.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = if (conversation.unreadCount > 0) FontWeight.ExtraBold else FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (conversation.isPinned) {
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.Default.PushPin,
                                    contentDescription = "Pinned",
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (conversation.isVaultLocked) {
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.Default.Lock,
                                    contentDescription = "Vault Locked",
                                    modifier = Modifier.size(14.dp),
                                    tint = Color(0xFFF59E0B)
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = formatShortTime(conversation.lastMessageAtMs),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (conversation.unreadCount > 0) FontWeight.Bold else FontWeight.Normal,
                            color = if (conversation.unreadCount > 0) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    val secondaryPhoneLine = remember(conversation) {
                        if (!conversation.isGroup) {
                            val primaryNumber = conversation.participants.firstOrNull().orEmpty()
                            if (!conversation.displayName.isNullOrBlank() &&
                                primaryNumber.isNotBlank() &&
                                !primaryNumber.equals(conversation.displayName, ignoreCase = true)
                            ) {
                                primaryNumber
                            } else null
                        } else if (conversation.participants.size > 1) {
                            val joined = conversation.participants.joinToString(", ")
                            if (joined != conversation.title) {
                                "${conversation.participants.size} participants · $joined"
                            } else null
                        } else null
                    }
                    if (!secondaryPhoneLine.isNullOrBlank()) {
                        Text(
                            text = secondaryPhoneLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(Modifier.height(3.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (conversation.isVaultLocked) "Locked — authenticate to read"
                            else conversation.draftText?.let { "Draft: $it" } ?: conversation.lastMessagePreview,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (conversation.unreadCount > 0) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (conversation.unreadCount > 0) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (conversation.unreadCount > 0) {
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = conversation.unreadCount.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    if (!conversation.note.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .padding(top = 3.dp)
                                .testTag("inbox_conv_note_${conversation.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.EditNote,
                                contentDescription = "Contact note",
                                tint = Color(0xFFD97706),
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = conversation.note,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFD97706),
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        conversation.lastSimSlot?.let { slot ->
                            SimPillBadge(slotIndex = slot, sims = sims)
                        }
                        TransportBadge(transport = conversation.lastTransport)
                        conversation.contactTag?.let { tag ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InboxSubmenuRow(
    icon: ImageVector,
    label: String,
    testTag: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    fontWeight: FontWeight = FontWeight.Medium,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = fontWeight,
            color = tint,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
