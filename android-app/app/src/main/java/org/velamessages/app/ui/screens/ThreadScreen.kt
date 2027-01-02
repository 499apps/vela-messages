package org.velamessages.app.ui.screens

import android.Manifest
import android.content.ContentValues
import android.content.Context
import org.velamessages.app.platform.security.VelaClipboard
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Telephony
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.velamessages.app.ui.components.AvatarBadge
import org.velamessages.app.ui.components.BubbleLinkPreviewCarousel
import org.velamessages.app.ui.components.ChatThemePickerDialog
import org.velamessages.app.ui.components.ClickableMessageText
import org.velamessages.app.ui.components.NoteChipBadge
import org.velamessages.app.ui.components.NoteEditorDialog
import org.velamessages.app.ui.components.buildLinkifiedMessageText
import org.velamessages.app.ui.components.extractMessageLinks
import org.velamessages.app.platform.notifications.VelaNotificationManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.velamessages.app.data.VelaBackupMediaPacker
import org.velamessages.app.data.VelaSkinCatalog
import org.velamessages.app.data.canonicalPhoneMatchKey
import org.velamessages.app.platform.contacts.ContactPhotoCache
import org.velamessages.app.platform.contacts.buildSaveToPhoneContactsIntent
import kotlin.math.roundToInt
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import androidx.fragment.app.FragmentActivity
import org.velamessages.app.ui.components.AnimatedGifView
import org.velamessages.app.ui.components.ChatSkinBackdrop
import org.velamessages.app.ui.components.EmojiGifPickerSheet
import org.velamessages.app.ui.components.resolveSkinBubbleColors
import org.velamessages.app.ui.components.EmojiGifTab
import org.velamessages.app.ui.components.EntityMediaCarouselRow
import org.velamessages.app.ui.components.EntityPreviewBanner
import org.velamessages.app.ui.components.EntityQuickPreviewModal
import org.velamessages.app.platform.media.VelaVoicePlayerController
import org.velamessages.app.ui.components.FloatingVoicePlayerBar
import org.velamessages.app.ui.components.ForwardOrSharePickerDialog
import org.velamessages.app.ui.components.MediaAttachSheet
import org.velamessages.app.ui.components.MediaCarouselRow
import org.velamessages.app.ui.components.ReactionPickerSheet
import org.velamessages.app.ui.components.EnglishSentenceInputTransformation
import org.velamessages.app.ui.components.EnglishTextFormatting
import org.velamessages.app.ui.components.RotarySelectorOverlay
import org.velamessages.app.ui.components.ScreenEffectKind
import org.velamessages.app.ui.components.ScreenEffectsOverlay
import org.velamessages.app.ui.components.SmallRotaryFab
import org.velamessages.app.ui.components.detectScreenEffect
import org.velamessages.app.ui.components.formatDurationMs
import org.velamessages.app.ui.components.icon
import org.velamessages.app.ui.components.isAudioAttachment
import org.velamessages.app.ui.components.isGifAttachment
import org.velamessages.app.ui.components.isImageAttachment
import org.velamessages.app.ui.components.isRealLocalUri
import org.velamessages.app.ui.components.isVideoAttachment
import org.velamessages.app.ui.components.rememberLocalImageBitmap
import org.velamessages.app.data.Attachment
import org.velamessages.app.data.BubbleLinkPreviewCard
import org.velamessages.app.data.IndexBucket
import org.velamessages.app.data.IndexedEntity
import org.velamessages.app.data.LinkMetadataFetcher
import org.velamessages.app.data.Message
import org.velamessages.app.data.MessageDirection
import org.velamessages.app.data.MessageStatus
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.ReactionSource
import org.velamessages.app.data.Recurrence
import org.velamessages.app.data.RichLinkPreview
import org.velamessages.app.data.ScheduledMessage
import org.velamessages.app.data.SimInfo
import org.velamessages.app.data.ThemeMode
import org.velamessages.app.data.ThreadCustomization
import org.velamessages.app.data.VelaGifStudio
import org.velamessages.app.data.VelaRepository
import org.velamessages.app.data.nextSimToggle
import org.velamessages.app.data.normalizeEmojiForCompare
import org.velamessages.app.platform.background.UndoSendController
import org.velamessages.app.platform.media.VoiceRecorder
import org.velamessages.app.platform.telephony.DefaultSmsRoleManager
import org.velamessages.app.platform.telephony.SmsMmsSender
import org.velamessages.app.platform.translation.TranslationResult
import org.velamessages.app.platform.translation.VelaTranslationService
import org.velamessages.app.ui.components.PinnedSnippetsSheet
import org.velamessages.app.ui.components.ThreadTranslatePanel
import org.velamessages.app.ui.components.TransportBadge
import org.velamessages.app.ui.components.formatExactDateTime
import org.velamessages.app.ui.components.formatShortTime

private val THREAD_ROTARY_BUCKETS = listOf(
    IndexBucket.CHATS,
    IndexBucket.STARRED,
    IndexBucket.NOTES,
    IndexBucket.IMAGES,
    IndexBucket.VIDEOS,
    IndexBucket.FILES,
    IndexBucket.ADDRESSES,
    IndexBucket.LINKS,
    IndexBucket.CODES,
    IndexBucket.EMAILS,
    IndexBucket.PHONES,
    IndexBucket.SETTINGS
)

private val THREAD_ROTARY_LABELS = mapOf(
    IndexBucket.CHATS to "All"
)

data class ThreadDisplayGroup(
    val primaryMessage: Message,
    val messages: List<Message>,
    val mergedAttachments: List<Attachment>,
    val captionText: String
)

/**
 * Merges consecutive single/multi-attachment photo, video, or file messages from the same sender
 * within 5 minutes on the same day into ONE horizontal X.com-style carousel bubble.
 * Audio voice notes remain individual playable bubbles.
 */
fun groupConsecutiveMediaMessages(messages: List<Message>): List<ThreadDisplayGroup> {
    if (messages.isEmpty()) return emptyList()
    val groups = mutableListOf<ThreadDisplayGroup>()
    fun hasNonAudioMedia(m: Message): Boolean =
        m.attachments.isNotEmpty() && m.attachments.none { att ->
            val n = att.fileName?.takeIf { it.isNotBlank() } ?: att.localUri.substringAfterLast('/')
            isAudioAttachment(n, att.mimeType)
        }
    fun cleanCaption(body: String): String =
        body.trim().let { if (it.equals("[Attachment]", ignoreCase = true)) "" else it }

    var i = 0
    while (i < messages.size) {
        val first = messages[i]
        if (!hasNonAudioMedia(first)) {
            groups.add(
                ThreadDisplayGroup(
                    primaryMessage = first,
                    messages = listOf(first),
                    mergedAttachments = first.attachments,
                    captionText = first.body
                )
            )
            i++
            continue
        }

        val cluster = mutableListOf(first)
        val mergedAtts = first.attachments.toMutableList()
        var caption = cleanCaption(first.body)
        var j = i + 1
        while (j < messages.size) {
            val cand = messages[j]
            val prev = cluster.last()
            val candCap = cleanCaption(cand.body)
            val canMerge = hasNonAudioMedia(cand) &&
                cand.direction == prev.direction &&
                cand.senderAddress == prev.senderAddress &&
                isSameDay(prev.timestamps.sentAtMs, cand.timestamps.sentAtMs) &&
                kotlin.math.abs(cand.timestamps.sentAtMs - prev.timestamps.sentAtMs) < 5 * 60_000L &&
                !(caption.isNotEmpty() && candCap.isNotEmpty())
            if (!canMerge) break
            cluster.add(cand)
            mergedAtts.addAll(cand.attachments)
            if (caption.isEmpty() && candCap.isNotEmpty()) caption = candCap
            j++
        }
        groups.add(
            ThreadDisplayGroup(
                primaryMessage = cluster.last(),
                messages = cluster,
                mergedAttachments = mergedAtts,
                captionText = caption.ifEmpty { if (cluster.size == 1) first.body else "" }
            )
        )
        i = j
    }
    return groups
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ThreadScreen(
    activity: FragmentActivity?,
    repository: VelaRepository,
    undoSendController: UndoSendController,
    conversationId: String,
    initialAttachments: List<Attachment> = emptyList(),
    onConsumeInitialAttachments: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenStarred: () -> Unit = {},
    showFloatingVoicePlayer: Boolean = true,
    imeVisibleOverrideForTest: Boolean? = null,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val conversationFlow = remember(repository, conversationId) {
        repository.conversations
            .map { list -> list.firstOrNull { it.id == conversationId } }
            .distinctUntilChanged()
    }
    val allMessagesFlow = remember(repository, conversationId) {
        repository.messagesByConversation
            .map { map -> map[conversationId].orEmpty() }
            .distinctUntilChanged()
    }
    val customizationFlow = remember(repository, conversationId) {
        repository.customizations
            .map { map -> map[conversationId] ?: ThreadCustomization(conversationId) }
            .distinctUntilChanged()
    }
    val threadEntitiesFlow = remember(repository, conversationId) {
        repository.entitiesByConversationId
            .map { map -> map[conversationId].orEmpty() }
            .distinctUntilChanged()
    }

    val conversationState by conversationFlow.collectAsState(
        initial = repository.conversations.value.firstOrNull { it.id == conversationId }
    )
    val conversation = conversationState
    val allMessages by allMessagesFlow.collectAsState(
        initial = repository.messagesByConversation.value[conversationId].orEmpty()
    )
    val sims by repository.sims.collectAsState()
    val folders by repository.folders.collectAsState()
    val settings by repository.settings.collectAsState()
    val pendingUndo by undoSendController.pending.collectAsState()
    val customizationState by customizationFlow.collectAsState(
        initial = repository.customizations.value[conversationId] ?: ThreadCustomization(conversationId)
    )
    val customization = customizationState
    val entitiesByMessageId by repository.entitiesByMessageId.collectAsState()
    val threadEntities by threadEntitiesFlow.collectAsState(
        initial = repository.entitiesByConversationId.value[conversationId].orEmpty()
    )
    val recentEmojis by repository.recentEmojis.collectAsState()
    val pinnedSnippets by repository.pinnedSnippets.collectAsState()
    val activeVoicePlayback by VelaVoicePlayerController.state.collectAsState()
    val effectiveSkinId = customization.skinId ?: settings.activeSkinId
    val activeSkin = remember(effectiveSkinId) { VelaSkinCatalog.resolveSkinById(effectiveSkinId) }
    val effectiveScrimAlpha = customization.wallpaperScrimAlpha ?: settings.wallpaperScrimAlpha
    val effectiveCustomWallpaperPath = when {
        effectiveSkinId != VelaSkinCatalog.CUSTOM_PHOTO_SKIN_ID -> ""
        customization.skinId != null -> customization.customWallpaperPath.orEmpty()
        else -> settings.customWallpaperPath
    }
    val hasActiveSkin = activeSkin.id != VelaSkinCatalog.DEFAULT_SKIN_ID
    val systemDark = isSystemInDarkTheme()
    val isDarkUi = when (settings.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }

    val draftState = rememberTextFieldState(initialText = conversation?.draftText.orEmpty())
    LaunchedEffect(conversationId, draftState.text.toString()) {
        delay(350L)
        repository.updateDraft(conversationId, draftState.text.toString())
    }
    DisposableEffect(conversationId) {
        onDispose {
            repository.updateDraft(conversationId, draftState.text.toString())
        }
    }
    var selectedSim by remember(sims, customization.defaultSimSubscriptionId) {
        mutableStateOf(
            sims.firstOrNull { it.subscriptionId == customization.defaultSimSubscriptionId }
                ?: sims.firstOrNull()
        )
    }

    var inThreadSearchOpen by remember { mutableStateOf(false) }
    var inThreadQuery by remember { mutableStateOf("") }
    var activeThreadBucket by remember { mutableStateOf(IndexBucket.CHATS) }
    var threadRotaryOpen by remember { mutableStateOf(false) }
    var threadBucketQuery by remember { mutableStateOf("") }
    var reactionTargetMessage by remember { mutableStateOf<Message?>(null) }
    var textSelectionMessageId by remember(conversationId) { mutableStateOf<String?>(null) }
    val focusManager = LocalFocusManager.current
    val viewForHaptics = LocalView.current
    var replyTargetMessage by remember(conversationId) { mutableStateOf<Message?>(null) }
    var infoTargetMessage by remember { mutableStateOf<Message?>(null) }
    var forwardTargetMessage by remember { mutableStateOf<Message?>(null) }
    var selectedMessageIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showScheduleDialog by remember { mutableStateOf(false) }
    var showContactSheet by remember { mutableStateOf(false) }
    var showChatThemeDialog by remember(conversationId) { mutableStateOf(false) }
    var showBlockConfirmDialog by remember { mutableStateOf(false) }
    var showThreadMoreMenu by remember { mutableStateOf(false) }
    var noteTargetMessage by remember { mutableStateOf<Message?>(null) }
    var showContactNoteDialog by remember { mutableStateOf(false) }
    var showEmojiGifSheet by remember { mutableStateOf(false) }
    var emojiGifInitialTab by remember { mutableStateOf(EmojiGifTab.EMOJI) }
    var showPinnedSnippetsSheet by remember { mutableStateOf(false) }
    var snippetPrefillBody by remember { mutableStateOf<String?>(null) }
    var translateModeEnabled by remember(conversationId) { mutableStateOf(false) }
    var translateTwoColExpanded by remember(conversationId) { mutableStateOf(true) }
    var translatedByMsgId by remember(conversationId, settings.translateReceiveLang) {
        mutableStateOf<Map<String, TranslationResult>>(emptyMap())
    }
    var translatingMsgIds by remember(conversationId) { mutableStateOf<Set<String>>(emptySet()) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var pendingAttachments by remember { mutableStateOf<List<Attachment>>(emptyList()) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var activeScreenEffect by remember { mutableStateOf<ScreenEffectKind?>(null) }
    var previewTargetEntity by remember { mutableStateOf<IndexedEntity?>(null) }
    val voiceRecorder = remember { VoiceRecorder(context) }
    var isRecordingVoice by remember { mutableStateOf(false) }
    var voiceElapsedMs by remember { mutableStateOf(0L) }
    var voiceAmplitude by remember { mutableStateOf(0f) }

    LaunchedEffect(initialAttachments) {
        if (initialAttachments.isNotEmpty()) {
            pendingAttachments = pendingAttachments + initialAttachments
            onConsumeInitialAttachments()
        }
    }

    LaunchedEffect(isRecordingVoice) {
        if (isRecordingVoice) {
            while (isRecordingVoice) {
                voiceElapsedMs = voiceRecorder.elapsedMs()
                voiceAmplitude = voiceRecorder.currentAmplitude()
                delay(120L)
            }
        } else {
            voiceElapsedMs = 0L
            voiceAmplitude = 0f
        }
    }

    androidx.compose.runtime.DisposableEffect(voiceRecorder) {
        onDispose { voiceRecorder.cancel() }
    }

    val threadBucketCounts = remember(conversationId, threadEntities, allMessages, conversation?.note) {
        repository.conversationIndexBucketCounts(conversationId)
    }
    val threadBucketResults = remember(
        conversationId,
        activeThreadBucket,
        threadBucketQuery,
        threadEntities,
        allMessages,
        conversation?.note
    ) {
        repository.searchConversationIndexedBucket(conversationId, activeThreadBucket, threadBucketQuery)
    }

    val copyToClipboard: (String) -> Unit = { text ->
        VelaClipboard.copyText(context, text)
    }
    val openMessageUrl: (String) -> Unit = { rawUrl ->
        val trimmed = rawUrl.trim()
        val safeUrl = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) trimmed else "https://$trimmed"
        val parsed = runCatching { Uri.parse(safeUrl) }.getOrNull()
        val scheme = parsed?.scheme?.lowercase()
        if (parsed != null && (scheme == "http" || scheme == "https")) {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, parsed))
            }.onFailure {
                Toast.makeText(context, "No app found to open link", Toast.LENGTH_SHORT).show()
            }
        }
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

    val attachLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
            var displayName = uri.lastPathSegment ?: "Attachment"
            var byteSize = 0L
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                            displayName = cursor.getString(nameIdx)
                        }
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            byteSize = cursor.getLong(sizeIdx)
                        }
                    }
                }
            }
            pendingAttachments = pendingAttachments + Attachment(
                messageId = "pending",
                mimeType = mime,
                fileName = displayName,
                localUri = uri.toString(),
                byteSize = byteSize
            )
            Toast.makeText(
                context,
                "Attached $displayName (MMS cap ${settings.mmsCompressionCapKb} KB)",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val listState = rememberLazyListState()
    val filterListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val multiGalleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (uris.isNotEmpty()) {
            val added = uris.map { uri ->
                val mime = context.contentResolver.getType(uri) ?: "image/*"
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "media"
                Attachment(messageId = "pending", mimeType = mime, fileName = name, localUri = uri.toString())
            }
            pendingAttachments = pendingAttachments + added
            Toast.makeText(context, "Added ${added.size} item(s)", Toast.LENGTH_SHORT).show()
        }
    }

    val gifPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val att = withContext(Dispatchers.IO) {
                    VelaGifStudio.copyIncomingMediaUriToGifCache(context, uri, "image/gif")
                }
                if (att != null) {
                    pendingAttachments = pendingAttachments + att
                    Toast.makeText(context, "GIF ready to send", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (ok && uri != null) {
            pendingAttachments = pendingAttachments + Attachment(
                messageId = "pending",
                mimeType = "image/jpeg",
                fileName = "camera_${System.currentTimeMillis()}.jpg",
                localUri = uri.toString()
            )
        }
    }

    val audioPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            if (voiceRecorder.start()) isRecordingVoice = true
            else Toast.makeText(context, "Unable to start microphone", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "Microphone permission required for voice notes", Toast.LENGTH_SHORT).show()
        }
    }

    val sendReactionWithOptionalSmsFallback: (Message, String) -> Unit = { target, emoji ->
        val hadBefore = target.reactions.any {
            it.sender.equals("Me", ignoreCase = true) && normalizeEmojiForCompare(it.emoji) == normalizeEmojiForCompare(emoji)
        }
        repository.addReaction(conversationId, target.id, emoji)
        if (settings.sendFallbackReactions) {
            val dest = conversation?.participants?.firstOrNull().orEmpty()
            if (dest.isNotBlank()) {
                val fbText = repository.buildFallbackReactionText(emoji, target, isRemoval = hadBefore)
                scope.launch(Dispatchers.IO) {
                    SmsMmsSender.sendSms(
                        context = context,
                        messageId = "rx_${System.currentTimeMillis()}",
                        destinationAddress = dest,
                        body = fbText,
                        subscriptionId = selectedSim?.subscriptionId
                    )
                }
            }
        }
    }

    val launchCamera: () -> Unit = {
        runCatching {
            val camDir = File(context.cacheDir, "vela_camera").apply { mkdirs() }
            val photoFile = File(camDir, "cam_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photoFile)
            pendingCameraUri = uri
            cameraLauncher.launch(uri)
        }.onFailure {
            Toast.makeText(context, "Camera unavailable", Toast.LENGTH_SHORT).show()
        }
    }

    val receiveRichContentListener = remember(context) {
        ReceiveContentListener { transferableContent: TransferableContent ->
            if (!transferableContent.hasMediaType(MediaType.Image)) {
                return@ReceiveContentListener transferableContent
            }
            val uris = mutableListOf<Uri>()
            val remaining = transferableContent.consume { item ->
                val u = item.uri
                if (u != null) {
                    uris.add(u)
                    true
                } else false
            }
            if (uris.isNotEmpty()) {
                scope.launch {
                    val copied = withContext(Dispatchers.IO) {
                        uris.mapNotNull { u ->
                            val mime = context.contentResolver.getType(u)
                            VelaGifStudio.copyIncomingMediaUriToGifCache(context, u, mime)
                        }
                    }
                    if (copied.isNotEmpty()) {
                        pendingAttachments = pendingAttachments + copied
                        val hasGif = copied.any { it.mimeType.equals("image/gif", ignoreCase = true) }
                        Toast.makeText(
                            context,
                            if (hasGif) "GIF ready to send" else "Image ready to send",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            remaining
        }
    }

    val newestFirst = settings.threadNewestFirst
    var visibleWindowSize by remember(conversationId) { mutableIntStateOf(80) }
    val remainingEarlierCount = if (inThreadQuery.isBlank()) {
        (allMessages.size - visibleWindowSize).coerceAtLeast(0)
    } else 0

    // Chronological by default (oldest top → newest bottom); user-toggleable to Newest-on-Top
    val visibleMessages = remember(allMessages, inThreadQuery, newestFirst, visibleWindowSize) {
        val q = inThreadQuery.trim().lowercase()
        if (q.isNotEmpty()) {
            val filtered = allMessages.filter {
                it.body.lowercase().contains(q) || (it.note?.lowercase()?.contains(q) == true)
            }
            if (newestFirst) filtered.sortedByDescending { it.timestamps.receivedAtMs }
            else filtered.sortedBy { it.timestamps.receivedAtMs }
        } else {
            val windowed = allMessages.sortedBy { it.timestamps.receivedAtMs }.takeLast(visibleWindowSize)
            if (newestFirst) windowed.asReversed() else windowed
        }
    }
    val displayGroups = remember(visibleMessages) {
        groupConsecutiveMediaMessages(visibleMessages)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val refreshThreadContactName: () -> Unit = {
        val currentConv = repository.conversations.value.firstOrNull { it.id == conversationId }
        val primary = if (currentConv != null && !currentConv.isGroup) {
            currentConv.participants.firstOrNull()?.takeIf(String::isNotBlank)
        } else null
        if (primary != null) {
            scope.launch {
                val resolvedName = withContext(Dispatchers.IO) {
                    ContactPhotoCache.lookupContactNameSync(context, primary)
                }
                if (!resolvedName.isNullOrBlank()) {
                    val updated = repository.syncContactNamesFromMap(
                        mapOf(canonicalPhoneMatchKey(primary) to resolvedName)
                    )
                    if (updated > 0) {
                        ContactPhotoCache.clear()
                    }
                }
            }
        }
    }
    DisposableEffect(lifecycleOwner, conversationId) {
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            VelaNotificationManager.activeConversationId = conversationId
            repository.markConversationRead(conversationId)
            VelaNotificationManager.cancelConversationNotifications(context, conversationId)
            refreshThreadContactName()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    VelaNotificationManager.activeConversationId = conversationId
                    repository.markConversationRead(conversationId)
                    VelaNotificationManager.cancelConversationNotifications(context, conversationId)
                    refreshThreadContactName()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    if (VelaNotificationManager.activeConversationId == conversationId) {
                        VelaNotificationManager.activeConversationId = null
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (VelaNotificationManager.activeConversationId == conversationId) {
                VelaNotificationManager.activeConversationId = null
            }
        }
    }

    LaunchedEffect(conversationId, allMessages.size) {
        repository.markConversationRead(conversationId)
        VelaNotificationManager.cancelConversationNotifications(context, conversationId)
    }

    val loadEarlierHeaderOffset = if (remainingEarlierCount > 0 && !newestFirst) 1 else 0
    val latestMessageListIndex = if (displayGroups.isEmpty()) 0
        else if (newestFirst) 0
        else displayGroups.lastIndex + loadEarlierHeaderOffset
    var composerFocused by remember(conversationId) { mutableStateOf(false) }

    suspend fun scrollToLatestMessage(animated: Boolean) {
        if (displayGroups.isEmpty() || activeThreadBucket != IndexBucket.CHATS) return
        val targetIdx = latestMessageListIndex
        if (animated) {
            listState.animateScrollToItem(targetIdx)
            if (!newestFirst && listState.canScrollForward) {
                val extra = listState.layoutInfo.viewportSize.height.toFloat().coerceAtLeast(1000f)
                listState.animateScrollBy(extra)
            }
        } else {
            listState.scrollToItem(targetIdx)
            if (!newestFirst && listState.canScrollForward) {
                val extra = listState.layoutInfo.viewportSize.height.toFloat().coerceAtLeast(1000f)
                listState.scrollBy(extra)
            }
        }
    }

    LaunchedEffect(conversationId, newestFirst, displayGroups.isEmpty()) {
        if (displayGroups.isNotEmpty()) {
            scrollToLatestMessage(animated = false)
        }
    }

    val newestMsgId = if (newestFirst) {
        displayGroups.firstOrNull()?.primaryMessage?.id
    } else {
        displayGroups.lastOrNull()?.messages?.lastOrNull()?.id
    }
    LaunchedEffect(newestMsgId, newestFirst) {
        if (newestMsgId != null && displayGroups.isNotEmpty()) {
            val latestMsgIsOutgoing = (if (newestFirst) displayGroups.firstOrNull() else displayGroups.lastOrNull())
                ?.primaryMessage?.direction == MessageDirection.OUTGOING
            if (newestFirst) {
                if (latestMsgIsOutgoing || listState.firstVisibleItemIndex <= 2) {
                    scrollToLatestMessage(animated = true)
                }
            } else {
                val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                if (latestMsgIsOutgoing || lastVisible >= latestMessageListIndex - 3) {
                    scrollToLatestMessage(animated = true)
                }
            }
        }
    }

    LaunchedEffect(composerFocused) {
        if (composerFocused) {
            scrollToLatestMessage(animated = true)
        }
    }

    val densityForIme = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(densityForIme)
    val isKeyboardVisible = imeVisibleOverrideForTest ?: (imeBottomPx > 0)
    var composerActionsExpandedWhileTyping by remember(conversationId) { mutableStateOf(false) }
    var lastImeBottomPx by remember(conversationId) { mutableIntStateOf(0) }
    LaunchedEffect(imeBottomPx) {
        val grew = imeBottomPx > lastImeBottomPx
        lastImeBottomPx = imeBottomPx
        if (grew && composerFocused) {
            scrollToLatestMessage(animated = false)
        }
    }
    LaunchedEffect(isKeyboardVisible) {
        if (isKeyboardVisible) {
            scrollToLatestMessage(animated = false)
        } else {
            composerActionsExpandedWhileTyping = false
        }
    }

    val currentDraftText = draftState.text.toString()
    var lastObservedDraft by remember(conversationId) {
        mutableStateOf(conversation?.draftText.orEmpty())
    }
    LaunchedEffect(currentDraftText) {
        val changed = currentDraftText != lastObservedDraft
        lastObservedDraft = currentDraftText
        if (changed && currentDraftText.isNotEmpty()) {
            val isLatestVisible = if (newestFirst) {
                listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
            } else {
                val lastVis = listState.layoutInfo.visibleItemsInfo.lastOrNull()
                lastVis != null && lastVis.index >= latestMessageListIndex && !listState.canScrollForward
            }
            if (!isLatestVisible) {
                scrollToLatestMessage(animated = true)
            }
        }
    }

    val showScrollToTop by remember(displayGroups.size) {
        derivedStateOf { displayGroups.size > 4 && listState.firstVisibleItemIndex >= 2 }
    }
    val showScrollToBottom by remember(newestFirst, displayGroups.size, latestMessageListIndex) {
        derivedStateOf {
            if (newestFirst || displayGroups.isEmpty()) false
            else {
                val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible < latestMessageListIndex - 1
            }
        }
    }
    val isScrollingThread by remember(activeThreadBucket) {
        derivedStateOf {
            if (activeThreadBucket == IndexBucket.CHATS) listState.isScrollInProgress
            else filterListState.isScrollInProgress
        }
    }

    val activeUndo = pendingUndo.values.firstOrNull { it.conversationId == conversationId }

    BackHandler(
        enabled = textSelectionMessageId != null ||
            previewTargetEntity != null ||
            threadRotaryOpen ||
            infoTargetMessage != null ||
            activeThreadBucket != IndexBucket.CHATS
    ) {
        when {
            textSelectionMessageId != null -> {
                textSelectionMessageId = null
                focusManager.clearFocus()
            }
            previewTargetEntity != null -> previewTargetEntity = null
            threadRotaryOpen -> threadRotaryOpen = false
            infoTargetMessage != null -> infoTargetMessage = null
            activeThreadBucket != IndexBucket.CHATS -> {
                activeThreadBucket = IndexBucket.CHATS
                threadBucketQuery = ""
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            if (selectedMessageIds.isNotEmpty()) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { selectedMessageIds = emptySet() }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear message selection")
                        }
                    },
                    title = { Text("${selectedMessageIds.size} selected", fontWeight = FontWeight.SemiBold) },
                    actions = {
                        IconButton(onClick = {
                            val selectedText = allMessages
                                .filter { it.id in selectedMessageIds }
                                .joinToString("\n") { it.body }
                            if (selectedText.isNotBlank()) copyToClipboard(selectedText)
                            selectedMessageIds = emptySet()
                        }) { Icon(Icons.Default.ContentCopy, contentDescription = "Copy selected") }
                        IconButton(onClick = {
                            repository.bulkStarMessages(conversationId, selectedMessageIds, true)
                            Toast.makeText(context, "Starred ${selectedMessageIds.size} message(s)", Toast.LENGTH_SHORT).show()
                            selectedMessageIds = emptySet()
                        }) { Icon(Icons.Default.Star, contentDescription = "Star selected") }
                        IconButton(onClick = {
                            val firstSelected = allMessages.firstOrNull { it.id in selectedMessageIds }
                            if (firstSelected != null) forwardTargetMessage = firstSelected
                            selectedMessageIds = emptySet()
                        }) { Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = "Forward message") }
                        IconButton(onClick = {
                            repository.bulkDeleteMessages(conversationId, selectedMessageIds)
                            selectedMessageIds = emptySet()
                        }) { Icon(Icons.Default.Delete, contentDescription = "Delete selected") }
                    }
                )
            } else {
                val primaryPhone = remember(conversation, allMessages) {
                    conversation?.participants?.firstOrNull()?.takeIf { it.isNotBlank() }
                        ?: allMessages.firstOrNull {
                            it.direction == MessageDirection.INCOMING && it.senderAddress.isNotBlank()
                        }?.senderAddress
                }
                val headerTitle = remember(conversation, allMessages) {
                    conversation?.title?.takeIf { it.isNotBlank() && it != "Unknown" }
                        ?: allMessages.firstOrNull {
                            it.direction == MessageDirection.INCOMING && it.senderAddress.isNotBlank()
                        }?.senderAddress
                        ?: conversation?.participants?.firstOrNull()?.takeIf { it.isNotBlank() }
                        ?: "Conversation"
                }
                val numberLine = remember(conversation, headerTitle) {
                    if (conversation == null) null
                    else if (conversation.isGroup) {
                        conversation.participants.joinToString(", ")
                            .takeIf { it.isNotBlank() && it != headerTitle }
                    } else {
                        conversation.participants.firstOrNull()
                            ?.takeIf { it.isNotBlank() && !it.equals(headerTitle, ignoreCase = true) }
                    }
                }
                val dialPhone = if (conversation != null && !conversation.isGroup) {
                    primaryPhone.orEmpty().takeIf { p -> p.any { it.isDigit() } }
                } else null

                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Row 1: Dedicated full-width contact identity header (name + number never squeezed)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                            AvatarBadge(
                                title = headerTitle,
                                seed = conversationId.hashCode(),
                                size = 38.dp,
                                phoneNumber = if (conversation?.isGroup != true) primaryPhone else null
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { showContactSheet = true }
                                    .padding(start = 10.dp, end = 6.dp)
                            ) {
                                Text(
                                    text = headerTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("thread_header_contact_title")
                                )
                                if (!numberLine.isNullOrBlank()) {
                                    Text(
                                        text = numberLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("thread_header_contact_number")
                                    )
                                }
                            }
                            if (dialPhone != null) {
                                IconButton(onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$dialPhone")))
                                    }
                                }) {
                                    Icon(Icons.Default.Call, contentDescription = "Call contact")
                                }
                            }
                        }

                        // Row 2: In-thread search bar OR transport badge + compact action buttons
                        if (inThreadSearchOpen) {
                            OutlinedTextField(
                                value = inThreadQuery,
                                onValueChange = { inThreadQuery = it },
                                placeholder = { Text("Search in thread...") },
                                trailingIcon = {
                                    IconButton(onClick = {
                                        inThreadSearchOpen = false
                                        inThreadQuery = ""
                                    }) {
                                        Icon(Icons.Default.Close, contentDescription = "Close search")
                                    }
                                },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        } else {
                            AnimatedVisibility(
                                visible = !isKeyboardVisible,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut()
                            ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 4.dp, bottom = 4.dp)
                                    .testTag("thread_top_actions_row"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    TransportBadge(
                                        transport = customization.preferredTransport
                                            ?: conversation?.lastTransport
                                            ?: MessageTransport.SMS
                                    )
                                    conversation?.contactTag?.let { tag ->
                                        Text(
                                            text = tag,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                    }
                                    if (newestFirst) {
                                        Text(
                                            text = "· Newest ↑",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { showChatThemeDialog = true },
                                    modifier = Modifier
                                        .size(40.dp)
                                        .testTag("thread_top_theme_button")
                                ) {
                                    Icon(
                                        Icons.Default.Palette,
                                        contentDescription = "Chat theme",
                                        tint = if (customization.skinId != null) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = { translateModeEnabled = !translateModeEnabled },
                                    modifier = Modifier
                                        .size(40.dp)
                                        .testTag("thread_translate_toggle_button")
                                ) {
                                    Icon(
                                        Icons.Default.Translate,
                                        contentDescription = "Toggle translate mode",
                                        tint = if (translateModeEnabled) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val next = !settings.threadNewestFirst
                                        repository.updateSettings { it.copy(threadNewestFirst = next) }
                                        Toast.makeText(
                                            context,
                                            if (next) "Sorted: Newest on top" else "Sorted: Chronological",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        Icons.Default.SwapVert,
                                        contentDescription = "Toggle message sort order",
                                        tint = if (newestFirst) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = { showBlockConfirmDialog = true },
                                    modifier = Modifier
                                        .size(40.dp)
                                        .testTag("thread_top_block_button")
                                ) {
                                    Icon(
                                        Icons.Default.Block,
                                        contentDescription = "Block & mark spam",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                                Box {
                                    IconButton(
                                        onClick = { showThreadMoreMenu = true },
                                        modifier = Modifier
                                            .size(40.dp)
                                            .testTag("thread_top_more_button")
                                    ) {
                                        Icon(Icons.Default.MoreVert, contentDescription = "More thread options")
                                    }
                                    DropdownMenu(
                                        expanded = showThreadMoreMenu,
                                        onDismissRequest = { showThreadMoreMenu = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Search in thread") },
                                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                            onClick = {
                                                showThreadMoreMenu = false
                                                inThreadSearchOpen = !inThreadSearchOpen
                                                if (!inThreadSearchOpen) inThreadQuery = ""
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Contact settings") },
                                            leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null) },
                                            onClick = {
                                                showThreadMoreMenu = false
                                                showContactSheet = true
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Chat theme & skin") },
                                            leadingIcon = { Icon(Icons.Default.Palette, contentDescription = null) },
                                            onClick = {
                                                showThreadMoreMenu = false
                                                showChatThemeDialog = true
                                            }
                                        )
                                        val savePhoneNumber = if (conversation != null && !conversation.isGroup) {
                                            conversation.participants.firstOrNull()?.takeIf(String::isNotBlank)
                                        } else null
                                        if (savePhoneNumber != null) {
                                            DropdownMenuItem(
                                                text = { Text("Save to Phone Contacts") },
                                                leadingIcon = { Icon(Icons.Default.PersonAdd, contentDescription = null) },
                                                onClick = {
                                                    showThreadMoreMenu = false
                                                    val intent = buildSaveToPhoneContactsIntent(
                                                        phoneNumber = savePhoneNumber,
                                                        displayName = conversation?.displayName
                                                    )
                                                    val launched = runCatching { context.startActivity(intent) }.isSuccess
                                                    if (!launched) {
                                                        Toast.makeText(context, "No Contacts app found", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    if (conversation?.note.isNullOrBlank()) "Add Contact Note"
                                                    else "Edit Contact Note"
                                                )
                                            },
                                            leadingIcon = { Icon(Icons.Default.EditNote, contentDescription = null) },
                                            onClick = {
                                                showThreadMoreMenu = false
                                                showContactNoteDialog = true
                                            }
                                        )
                                    }
                                }
                            }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        if (showFloatingVoicePlayer) {
                            activeVoicePlayback?.let { playback ->
                                FloatingVoicePlayerBar(
                                    playback = playback,
                                    onTogglePlayPause = { VelaVoicePlayerController.toggleActivePlayPause(context) },
                                    onSeekFraction = { frac -> VelaVoicePlayerController.seekToFraction(frac) },
                                    onCycleSpeed = { VelaVoicePlayerController.cycleSpeed() },
                                    onClose = { VelaVoicePlayerController.stopAndDismiss() },
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            Surface(
                tonalElevation = 3.dp,
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (translateModeEnabled) {
                        ThreadTranslatePanel(
                            receiveLangCode = settings.translateReceiveLang,
                            sourceLangCode = settings.translateSourceLang,
                            targetLangCode = settings.translateTargetLang,
                            customLibreTranslateUrl = settings.customLibreTranslateUrl,
                            expanded = translateTwoColExpanded,
                            onToggleExpanded = { translateTwoColExpanded = !translateTwoColExpanded },
                            onChangeReceiveLang = { code ->
                                repository.updateSettings { it.copy(translateReceiveLang = code) }
                            },
                            onChangeSourceLang = { code ->
                                repository.updateSettings { it.copy(translateSourceLang = code) }
                            },
                            onChangeTargetLang = { code ->
                                repository.updateSettings { it.copy(translateTargetLang = code) }
                            },
                            onSwapLanguages = {
                                repository.updateSettings {
                                    it.copy(
                                        translateSourceLang = it.translateTargetLang,
                                        translateTargetLang = it.translateSourceLang
                                    )
                                }
                            },
                            onCopyTranslation = copyToClipboard,
                            onInsertIntoComposer = { translated ->
                                draftState.edit {
                                    if (length > 0 && !toString().endsWith(" ")) append(" ")
                                    append(translated)
                                }
                            },
                            onClose = { translateModeEnabled = false }
                        )
                    }
                    // Undo-Send countdown chip
                    if (activeUndo != null) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Sending in ${activeUndo.remainingSeconds}s…",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { undoSendController.cancel(activeUndo.messageId) }) {
                                    Text("CANCEL")
                                }
                            }
                        }
                    }

                    if (pendingAttachments.isNotEmpty()) {
                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(pendingAttachments, key = { idx, att -> "${att.id}_$idx" }) { idx, att ->
                                val fName = att.fileName ?: "attachment"
                                val isGif = isGifAttachment(fName, att.mimeType, att.localUri)
                                val isImg = isImageAttachment(fName, att.mimeType)
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                ) {
                                    when {
                                        isGif && isRealLocalUri(att.localUri) -> AnimatedGifView(
                                            uriString = att.localUri,
                                            contentDescription = fName,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        isImg && isRealLocalUri(att.localUri) -> {
                                            val bmp = rememberLocalImageBitmap(att.localUri, maxDimensionPx = 200)
                                            if (bmp != null) {
                                                Image(bmp, fName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                            }
                                        }
                                        else -> Text(
                                            text = fName.take(6),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.align(Alignment.Center).padding(4.dp)
                                        )
                                    }
                                    if (isGif) {
                                        Surface(
                                            color = Color.Black.copy(alpha = 0.72f),
                                            shape = RoundedCornerShape(4.dp),
                                            modifier = Modifier.align(Alignment.BottomStart).padding(2.dp)
                                        ) {
                                            Text(
                                                "GIF",
                                                color = Color.White,
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.padding(horizontal = 3.dp)
                                            )
                                        }
                                    }
                                    Surface(
                                        shape = CircleShape,
                                        color = Color.Black.copy(alpha = 0.65f),
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(2.dp)
                                            .size(18.dp)
                                            .clickable {
                                                pendingAttachments = pendingAttachments.toMutableList().apply { removeAt(idx) }
                                            }
                                    ) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Remove attachment",
                                            tint = Color.White,
                                            modifier = Modifier.padding(2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    replyTargetMessage?.let { rTarget ->
                        val rSender = if (rTarget.direction == MessageDirection.OUTGOING) "You"
                        else conversation?.title ?: rTarget.senderAddress
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(
                                alpha = if (hasActiveSkin) 0.86f else 1f
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .height(30.dp)
                                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp))
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Replying to $rSender",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = rTarget.body.ifBlank { "[Attachment]" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = { replyTargetMessage = null },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Cancel reply", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }

                    // Expressive compose bar with Emoji/GIFs, Multi-Attach, Voice Notes, Keyboard GIF receiver & Dual-SIM toggle
                    if (isRecordingVoice) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = Color(0xFFEF4444),
                                modifier = Modifier.size(10.dp)
                            ) {}
                            Text(
                                text = "Recording ${formatDurationMs(voiceElapsedMs).ifEmpty { "0:00" }}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFEF4444)
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(voiceAmplitude.coerceIn(0.08f, 1f))
                                        .background(Color(0xFFEF4444), RoundedCornerShape(4.dp))
                                )
                            }
                            TextButton(onClick = {
                                voiceRecorder.cancel()
                                isRecordingVoice = false
                            }) { Text("Cancel") }
                            IconButton(
                                onClick = {
                                    val att = voiceRecorder.stop()
                                    isRecordingVoice = false
                                    if (att != null) {
                                        val msg = repository.queueOutgoingMessage(
                                            conversationId = conversationId,
                                            body = "",
                                            sim = selectedSim,
                                            transport = MessageTransport.MMS,
                                            pendingUndo = false,
                                            attachments = listOf(att)
                                        )
                                        repository.updateMessageStatus(msg.id, MessageStatus.SENT)
                                    }
                                },
                                modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primary)
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = "Send voice note", tint = MaterialTheme.colorScheme.onPrimary)
                            }
                        }
                    } else {
                    val showComposerActionsRow = !isKeyboardVisible || composerActionsExpandedWhileTyping
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                        if (isKeyboardVisible) {
                            IconButton(
                                onClick = {
                                    composerActionsExpandedWhileTyping = !composerActionsExpandedWhileTyping
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (composerActionsExpandedWhileTyping) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceContainerHigh
                                    )
                                    .testTag("composer_expand_actions_button")
                            ) {
                                Icon(
                                    imageVector = if (composerActionsExpandedWhileTyping) Icons.Default.Close else Icons.Default.Add,
                                    contentDescription = if (composerActionsExpandedWhileTyping) "Hide message tools" else "Show message tools",
                                    tint = if (composerActionsExpandedWhileTyping) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                        }
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.CenterStart,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                if (draftState.text.isEmpty()) {
                                    Text(
                                        text = "Message",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                BasicTextField(
                                    state = draftState,
                                    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
                                    keyboardOptions = EnglishTextFormatting.sentenceKeyboardOptions,
                                    inputTransformation = EnglishSentenceInputTransformation,
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("composer_text_field")
                                        .onFocusChanged { composerFocused = it.isFocused }
                                        .contentReceiver(receiveRichContentListener)
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        val hasContent = draftState.text.isNotBlank() || pendingAttachments.isNotEmpty()
                        if (!hasContent) {
                            IconButton(
                                onClick = {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (granted) {
                                        if (voiceRecorder.start()) isRecordingVoice = true
                                        else Toast.makeText(context, "Unable to start microphone", Toast.LENGTH_SHORT).show()
                                    } else {
                                        audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                },
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.secondaryContainer)
                                    .testTag("composer_mic_button")
                            ) {
                                Icon(
                                    Icons.Default.Mic,
                                    contentDescription = "Record voice note",
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    val trimmed = draftState.text.toString().trim()
                                    val attachedList = pendingAttachments.toList()
                                    val transport = customization.preferredTransport
                                        ?: if (attachedList.isNotEmpty()) MessageTransport.MMS
                                        else conversation?.lastTransport ?: MessageTransport.SMS
                                    val delaySecs = settings.undoSendSeconds
                                    val replyId = replyTargetMessage?.id
                                    val msg = repository.queueOutgoingMessage(
                                        conversationId = conversationId,
                                        body = trimmed,
                                        sim = selectedSim,
                                        transport = transport,
                                        pendingUndo = delaySecs > 0,
                                        attachments = attachedList,
                                        replyToMessageId = replyId
                                    )
                                    if (settings.screenEffectsEnabled) {
                                        detectScreenEffect(trimmed)?.let { activeScreenEffect = it }
                                    }
                                    draftState.clearText()
                                    pendingAttachments = emptyList()
                                    replyTargetMessage = null
                                    composerActionsExpandedWhileTyping = false

                                    val recipients = conversation?.participants.orEmpty()
                                    val destination = recipients.firstOrNull().orEmpty()
                                    undoSendController.schedule(msg.id, conversationId, delaySecs) {
                                        repository.updateMessageStatus(msg.id, MessageStatus.SENDING)
                                        val dispatched = if (attachedList.isNotEmpty()) {
                                            SmsMmsSender.sendMms(
                                                context = context,
                                                messageId = msg.id,
                                                recipients = recipients,
                                                body = trimmed.ifBlank { null },
                                                attachments = attachedList,
                                                subscriptionId = selectedSim?.subscriptionId,
                                                maxCapKb = settings.mmsCompressionCapKb
                                            )
                                        } else {
                                            SmsMmsSender.sendSms(
                                                context = context,
                                                messageId = msg.id,
                                                destinationAddress = destination,
                                                body = trimmed,
                                                subscriptionId = selectedSim?.subscriptionId
                                            )
                                        }
                                        if (dispatched && attachedList.isEmpty() && DefaultSmsRoleManager.isDefaultSmsApp(context)) {
                                            runCatching {
                                                val nowMs = System.currentTimeMillis()
                                                val values = ContentValues().apply {
                                                    put(Telephony.Sms.ADDRESS, destination)
                                                    put(Telephony.Sms.BODY, trimmed)
                                                    put(Telephony.Sms.DATE, nowMs)
                                                    put(Telephony.Sms.DATE_SENT, nowMs)
                                                    put(Telephony.Sms.READ, 1)
                                                    selectedSim?.subscriptionId?.let { put(Telephony.Sms.SUBSCRIPTION_ID, it) }
                                                }
                                                context.contentResolver.insert(Telephony.Sms.Sent.CONTENT_URI, values)
                                            }
                                        }
                                        if (!dispatched) {
                                            repository.updateMessageStatus(msg.id, MessageStatus.SENT)
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "Send",
                                    tint = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                        }
                        // Dedicated action toolbar row below message field (collapses behind + while keyboard is open)
                        AnimatedVisibility(
                            visible = showComposerActionsRow,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("composer_actions_row"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            IconButton(
                                onClick = { showAttachSheet = true },
                                modifier = Modifier
                                    .size(38.dp)
                                    .testTag("composer_attach_button")
                            ) {
                                Icon(Icons.Default.AttachFile, contentDescription = "Attach", modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                onClick = {
                                    emojiGifInitialTab = EmojiGifTab.EMOJI
                                    showEmojiGifSheet = true
                                },
                                modifier = Modifier
                                    .size(38.dp)
                                    .testTag("composer_emoji_gif_button")
                            ) {
                                Icon(Icons.Default.EmojiEmotions, contentDescription = "Emoji and GIFs", modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                onClick = {
                                    snippetPrefillBody = null
                                    showPinnedSnippetsSheet = true
                                },
                                modifier = Modifier
                                    .size(38.dp)
                                    .testTag("composer_pinned_snippets_button")
                            ) {
                                Icon(Icons.Default.Bookmark, contentDescription = "Pinned messages", modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                onClick = { showScheduleDialog = true },
                                modifier = Modifier
                                    .size(38.dp)
                                    .testTag("composer_schedule_button")
                            ) {
                                Icon(Icons.Default.Schedule, contentDescription = "Schedule", modifier = Modifier.size(20.dp))
                            }
                            Spacer(Modifier.weight(1f))
                            // 1-tap Dual-SIM toggle pill aligned on the right edge
                            selectedSim?.let { sim ->
                                val simColor = Color(sim.colorArgb)
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .semantics { contentDescription = "Switch SIM (currently SIM ${sim.slotIndex + 1})" }
                                        .clickable {
                                            selectedSim = nextSimToggle(sims, selectedSim?.subscriptionId)
                                        },
                                    color = simColor.copy(alpha = 0.22f)
                                ) {
                                    Text(
                                        text = "S${sim.slotIndex + 1}",
                                        color = simColor,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                        }
                    }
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
        val activeContactNote = conversation?.note
        if (!activeContactNote.isNullOrBlank()) {
            Surface(
                color = Color(0xFFD97706).copy(alpha = 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showContactNoteDialog = true }
                    .testTag("thread_contact_note_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.EditNote,
                        contentDescription = "Contact note",
                        tint = Color(0xFFD97706),
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Note: $activeContactNote",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Edit",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFD97706)
                    )
                }
            }
            HorizontalDivider(color = Color(0xFFD97706).copy(alpha = 0.25f))
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (hasActiveSkin) {
                ChatSkinBackdrop(
                    skin = activeSkin,
                    scrimAlpha = effectiveScrimAlpha,
                    isDark = isDarkUi,
                    customWallpaperPath = effectiveCustomWallpaperPath,
                    modifier = Modifier.matchParentSize()
                )
            }
        if (activeThreadBucket != IndexBucket.CHATS) {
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            activeThreadBucket.icon(),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "${activeThreadBucket.label} in chat (${threadBucketResults.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (activeThreadBucket == IndexBucket.STARRED) {
                            TextButton(onClick = onOpenStarred) {
                                Text("All Starred", maxLines = 1, softWrap = false)
                            }
                        }
                        TextButton(onClick = {
                            activeThreadBucket = IndexBucket.CHATS
                            threadBucketQuery = ""
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("All", maxLines = 1, softWrap = false)
                        }
                    }
                }

                OutlinedTextField(
                    value = threadBucketQuery,
                    onValueChange = { threadBucketQuery = it },
                    placeholder = { Text("Filter ${activeThreadBucket.label.lowercase()} in this chat...") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth()
                )

                LazyColumn(
                    state = filterListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = if (isKeyboardVisible) 12.dp else 120.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (activeThreadBucket in setOf(IndexBucket.IMAGES, IndexBucket.VIDEOS, IndexBucket.FILES) &&
                        threadBucketResults.isNotEmpty()
                    ) {
                        item(key = "thread_media_carousel") {
                            var activeThreadMediaIdx by remember(activeThreadBucket, threadBucketQuery, threadBucketResults.size) {
                                mutableIntStateOf(0)
                            }
                            val safeIdx = activeThreadMediaIdx.coerceIn(0, threadBucketResults.lastIndex)
                            val focusedEntity = threadBucketResults[safeIdx]

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                EntityMediaCarouselRow(
                                    entities = threadBucketResults,
                                    onEntityClick = { previewTargetEntity = it },
                                    cardWidthDp = 276.dp,
                                    cardHeightDp = 224.dp,
                                    carouselTestTag = "thread_horizontal_gallery",
                                    itemTagPrefix = "thread_gallery_item",
                                    onActiveIndexChanged = { activeThreadMediaIdx = it }
                                )

                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { previewTargetEntity = focusedEntity }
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
                                                text = focusedEntity.value,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = formatShortTime(focusedEntity.timestampMs),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                        if (focusedEntity.contextSnippet.isNotBlank()) {
                                            Text(
                                                text = focusedEntity.contextSnippet,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Button(
                                                onClick = { previewTargetEntity = focusedEntity },
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text("Quick Preview", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                            }
                                            if (focusedEntity.bucket == IndexBucket.FILES && isRealLocalUri(focusedEntity.uri)) {
                                                OutlinedButton(
                                                    onClick = { launchExternalEntityAction(focusedEntity) },
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(8.dp))
                                                    Text(
                                                        text = "Open External App",
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    val targetMsgId = focusedEntity.messageId
                                                    activeThreadBucket = IndexBucket.CHATS
                                                    threadBucketQuery = ""
                                                    inThreadQuery = ""
                                                    val targetIdx = allMessages
                                                        .let { list ->
                                                            if (newestFirst) list.sortedByDescending { it.timestamps.receivedAtMs }
                                                            else list.sortedBy { it.timestamps.receivedAtMs }
                                                        }
                                                        .let { groupConsecutiveMediaMessages(it) }
                                                        .indexOfFirst { g -> g.messages.any { it.id == targetMsgId } }
                                                    if (targetIdx >= 0) {
                                                        scope.launch { listState.animateScrollToItem(targetIdx) }
                                                    }
                                                },
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text("Jump to Message", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                    items(threadBucketResults, key = { it.id }) { entity ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { previewTargetEntity = entity }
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
                                        text = entity.displayLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = formatShortTime(entity.timestampMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }

                                EntityPreviewBanner(
                                    entity = entity,
                                    onQuickPreview = { previewTargetEntity = entity },
                                    onCopy = { value ->
                                        if (entity.bucket == IndexBucket.CODES) copySensitiveToClipboard(value)
                                        else copyToClipboard(value)
                                    }
                                )

                                if (entity.contextSnippet.isNotBlank()) {
                                    Text(
                                        text = entity.contextSnippet,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Button(
                                        onClick = { previewTargetEntity = entity },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Quick Preview", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (entity.bucket in setOf(IndexBucket.ADDRESSES, IndexBucket.LINKS, IndexBucket.EMAILS, IndexBucket.PHONES) ||
                                        (entity.bucket == IndexBucket.FILES && isRealLocalUri(entity.uri))
                                    ) {
                                        OutlinedButton(
                                            onClick = { launchExternalEntityAction(entity) },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = when (entity.bucket) {
                                                    IndexBucket.ADDRESSES -> "Open in Maps"
                                                    IndexBucket.LINKS -> "Open Link"
                                                    IndexBucket.EMAILS -> "Compose Email"
                                                    IndexBucket.PHONES -> "Call Number"
                                                    else -> "Open External App"
                                                },
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val targetMsgId = entity.messageId
                                            activeThreadBucket = IndexBucket.CHATS
                                            threadBucketQuery = ""
                                            inThreadQuery = ""
                                            val targetIdx = allMessages
                                                .let { list ->
                                                    if (newestFirst) list.sortedByDescending { it.timestamps.receivedAtMs }
                                                    else list.sortedBy { it.timestamps.receivedAtMs }
                                                }
                                                .let { groupConsecutiveMediaMessages(it) }
                                                .indexOfFirst { g -> g.messages.any { it.id == targetMsgId } }
                                            if (targetIdx >= 0) {
                                                scope.launch { listState.animateScrollToItem(targetIdx) }
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Jump to Message", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    }

                    if (threadBucketResults.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "No ${activeThreadBucket.label.lowercase()} found in this conversation.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("thread_blank_space")
                .clickable(
                    enabled = textSelectionMessageId != null,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        textSelectionMessageId = null
                        focusManager.clearFocus()
                    }
                )
        ) {
        val listBottomPadding = if (isKeyboardVisible) 8.dp else 116.dp
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag("thread_messages_list"),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = listBottomPadding)
        ) {
            if (remainingEarlierCount > 0 && !newestFirst) {
                item(key = "load_earlier_header") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        OutlinedButton(
                            onClick = { visibleWindowSize += 80 },
                            modifier = Modifier.testTag("thread_load_earlier_button")
                        ) {
                            Text(
                                text = "Load earlier messages (+${remainingEarlierCount.coerceAtMost(80)} of $remainingEarlierCount)",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            itemsIndexed(displayGroups, key = { _, g -> g.primaryMessage.id }) { index, group ->
                val msg = group.primaryMessage
                val isOut = msg.direction == MessageDirection.OUTGOING
                val prev = displayGroups.getOrNull(index - 1)?.primaryMessage
                val next = displayGroups.getOrNull(index + 1)?.primaryMessage
                val showDateDivider = prev == null || !isSameDay(prev.timestamps.sentAtMs, msg.timestamps.sentAtMs)
                val sameSenderPrev = !showDateDivider &&
                    prev.direction == msg.direction &&
                    prev.senderAddress == msg.senderAddress &&
                    kotlin.math.abs(msg.timestamps.sentAtMs - prev.timestamps.sentAtMs) < 5 * 60_000L
                val sameSenderNext = next != null &&
                    isSameDay(next.timestamps.sentAtMs, msg.timestamps.sentAtMs) &&
                    next.direction == msg.direction &&
                    next.senderAddress == msg.senderAddress &&
                    kotlin.math.abs(next.timestamps.sentAtMs - msg.timestamps.sentAtMs) < 5 * 60_000L

                val (outgoingBubbleColor, incomingBubbleColor) = resolveSkinBubbleColors(
                    skin = activeSkin,
                    isDark = isDarkUi,
                    customization = customization,
                    defaultSurfaceVariant = MaterialTheme.colorScheme.surfaceVariant
                )
                val bubbleColor = if (isOut) outgoingBubbleColor else incomingBubbleColor
                val textColor = if (isOut) Color.White else MaterialTheme.colorScheme.onSurface
                val linkColor = if (isOut) Color(0xFFE0F2FE) else MaterialTheme.colorScheme.primary

                val messageLinkUrls = remember(group.captionText) {
                    extractMessageLinks(group.captionText).map { it.normalizedUrl }.distinct()
                }
                val bubbleEntities = remember(msg.id, entitiesByMessageId, messageLinkUrls) {
                    val raw = entitiesByMessageId[msg.id].orEmpty().filter {
                        it.bucket in setOf(
                            IndexBucket.CODES,
                            IndexBucket.ADDRESSES,
                            IndexBucket.LINKS,
                            IndexBucket.PHONES
                        )
                    }
                    val hasStreetAddr = raw.any { it.bucket == IndexBucket.ADDRESSES && !it.value.startsWith("http") }
                    raw.filterNot { ent ->
                        (messageLinkUrls.isNotEmpty() && ent.bucket == IndexBucket.LINKS) ||
                            (messageLinkUrls.isNotEmpty() && ent.bucket == IndexBucket.ADDRESSES && ent.value.startsWith("http")) ||
                            (hasStreetAddr && (
                                (ent.bucket == IndexBucket.ADDRESSES && ent.value.startsWith("http")) ||
                                (ent.bucket == IndexBucket.LINKS && (ent.value.contains("maps.google.") || ent.value.contains("maps.apple.") || ent.value.contains("waze.com")))
                            ))
                    }.take(3)
                }

                if (showDateDivider) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(
                                alpha = if (hasActiveSkin) 0.86f else 1f
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = formatDateDivider(msg.timestamps.sentAtMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                val view = LocalView.current
                val density = LocalDensity.current
                val edgeGuardPx = with(density) { 28.dp.toPx() }
                val triggerPx = with(density) { 48.dp.toPx() }
                val maxDragPx = with(density) { 72.dp.toPx() }
                val swipeOffset = remember(msg.id) { Animatable(0f) }
                val quotedMessage = remember(msg.replyToMessageId, allMessages) {
                    msg.replyToMessageId?.let { rid -> allMessages.firstOrNull { it.id == rid } }
                }

                var swipeAllowed by remember(msg.id) { mutableStateOf(false) }
                var swipeTriggered by remember(msg.id) { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = if (showDateDivider) 0.dp else if (sameSenderPrev) 2.dp else 8.dp)
                        .draggable(
                            orientation = Orientation.Horizontal,
                            state = rememberDraggableState { dragAmount ->
                                if (!swipeAllowed) return@rememberDraggableState
                                if (dragAmount > 0f || swipeOffset.value > 0f) {
                                    val next = (swipeOffset.value + dragAmount).coerceIn(0f, maxDragPx)
                                    if (next >= triggerPx && !swipeTriggered) {
                                        swipeTriggered = true
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                    scope.launch { swipeOffset.snapTo(next) }
                                }
                            },
                            onDragStarted = { start ->
                                swipeAllowed = start.x > edgeGuardPx
                                swipeTriggered = false
                            },
                            onDragStopped = {
                                if (swipeAllowed && swipeTriggered) {
                                    replyTargetMessage = msg
                                }
                                swipeAllowed = false
                                swipeTriggered = false
                                scope.launch { swipeOffset.animateTo(0f, spring(dampingRatio = 0.72f)) }
                            }
                        )
                ) {
                    if (swipeOffset.value > 4f) {
                        val frac = (swipeOffset.value / triggerPx).coerceIn(0f, 1f)
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 6.dp)
                                .size(34.dp)
                                .alpha(frac)
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Reply,
                                    contentDescription = "Swipe to reply",
                                    tint = if (frac >= 1f) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset { IntOffset(swipeOffset.value.roundToInt(), 0) }
                        .clickable(
                            enabled = textSelectionMessageId != null,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                textSelectionMessageId = null
                                focusManager.clearFocus()
                            }
                        ),
                    horizontalAlignment = if (isOut) Alignment.End else Alignment.Start
                ) {
                    val isTextSelectionActive = textSelectionMessageId == msg.id
                    val bubbleShape = RoundedCornerShape(
                        topStart = if (!isOut && sameSenderPrev) 6.dp else 18.dp,
                        topEnd = if (isOut && sameSenderPrev) 6.dp else 18.dp,
                        bottomStart = if (!isOut && !sameSenderNext) 4.dp else if (!isOut) 6.dp else 18.dp,
                        bottomEnd = if (isOut && !sameSenderNext) 4.dp else if (isOut) 6.dp else 18.dp
                    )
                    val groupReactions = group.messages.flatMap { it.reactions }
                    val msgTranslation = translatedByMsgId[msg.id]
                    val isMsgTranslating = msg.id in translatingMsgIds
                    val showInlineTButton = translateModeEnabled && !isOut && group.captionText.isNotBlank()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                    Box(contentAlignment = if (isOut) Alignment.TopEnd else Alignment.TopStart) {
                    Box(
                        modifier = Modifier
                            .padding(bottom = if (groupReactions.isNotEmpty()) 14.dp else 0.dp)
                            .widthIn(max = if (showInlineTButton) 252.dp else if (group.mergedAttachments.isNotEmpty()) 316.dp else 284.dp)
                            .background(bubbleColor, bubbleShape)
                            .then(
                                if (isTextSelectionActive) {
                                    Modifier.border(1.5.dp, Color(0xFF38BDF8), bubbleShape)
                                } else Modifier
                            )
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
                            if (quotedMessage != null) {
                                val qSender = if (quotedMessage.direction == MessageDirection.OUTGOING) "You"
                                else conversation?.title ?: quotedMessage.senderAddress
                                Surface(
                                    color = Color.Black.copy(alpha = if (isOut) 0.22f else 0.14f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 6.dp)
                                        .clickable {
                                            val qIdx = displayGroups.indexOfFirst { g -> g.messages.any { it.id == quotedMessage.id } }
                                            if (qIdx >= 0) {
                                                scope.launch { listState.animateScrollToItem(qIdx) }
                                            }
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(3.dp)
                                                .height(26.dp)
                                                .background(
                                                    if (isOut) Color.White.copy(alpha = 0.85f)
                                                    else MaterialTheme.colorScheme.primary,
                                                    RoundedCornerShape(2.dp)
                                                )
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = qSender,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isOut) Color.White else MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = quotedMessage.body.ifBlank { "[Attachment]" },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = textColor.copy(alpha = 0.82f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                            if (group.mergedAttachments.isNotEmpty()) {
                                MediaCarouselRow(
                                    attachments = group.mergedAttachments,
                                    senderLabel = conversation?.title,
                                    conversationId = conversationId,
                                    onAttachmentClick = { att ->
                                        val attName = att.fileName?.takeIf { it.isNotBlank() }
                                            ?: att.localUri.substringAfterLast('/').ifBlank { "attachment" }
                                        val isImg = isImageAttachment(attName, att.mimeType)
                                        val isVid = isVideoAttachment(attName, att.mimeType)
                                        val bucket = when {
                                            isImg -> IndexBucket.IMAGES
                                            isVid -> IndexBucket.VIDEOS
                                            else -> IndexBucket.FILES
                                        }
                                        val label = when {
                                            isImg -> "Photo · ${att.mimeType}"
                                            isVid -> "Video · ${att.mimeType}"
                                            else -> "$attName · ${att.mimeType}"
                                        }
                                        previewTargetEntity = IndexedEntity(
                                            id = "bubble_${att.id}",
                                            messageId = msg.id,
                                            conversationId = conversationId,
                                            conversationTitle = conversation?.title ?: "Conversation",
                                            bucket = bucket,
                                            value = attName,
                                            displayLabel = label,
                                            contextSnippet = group.captionText,
                                            timestampMs = msg.timestamps.sentAtMs,
                                            uri = att.localUri,
                                            mimeType = att.mimeType,
                                            byteSize = att.byteSize,
                                            width = att.width,
                                            height = att.height
                                        )
                                    },
                                    modifier = Modifier.padding(bottom = if (group.captionText.isNotEmpty()) 6.dp else 0.dp)
                                )
                            }
                            if (isTextSelectionActive && group.captionText.isNotEmpty()) {
                                // Text-selection mode (entered via double-tap): SelectionContainer owns long-press & drag cleanly.
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("text_selection_active_hint"),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Long-press words to select",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = textColor.copy(alpha = 0.78f),
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = "Done",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isOut) Color.White else MaterialTheme.colorScheme.primary,
                                            modifier = Modifier
                                                .clickable {
                                                    textSelectionMessageId = null
                                                    focusManager.clearFocus()
                                                }
                                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                                .testTag("text_selection_done_button")
                                        )
                                    }
                                    SelectionContainer {
                                        val linkified = remember(group.captionText, linkColor) {
                                            buildLinkifiedMessageText(group.captionText, linkColor)
                                        }
                                        Text(
                                            text = linkified,
                                            color = textColor,
                                            style = MaterialTheme.typography.bodyLarge,
                                            modifier = Modifier.testTag("selectable_message_text_${msg.id}")
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = formatShortTime(msg.timestamps.sentAtMs),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = textColor.copy(alpha = 0.72f)
                                        )
                                        if (msg.timestamps.wasDelayed()) {
                                            Text(
                                                text = "· delayed",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (isOut) textColor.copy(alpha = 0.8f) else Color(0xFFF59E0B)
                                            )
                                        }
                                        if (msg.isStarred) {
                                            Icon(
                                                Icons.Default.Star,
                                                contentDescription = "Starred",
                                                tint = Color(0xFFF59E0B),
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                        if (isOut) {
                                            val (icon, tint) = when (msg.status) {
                                                MessageStatus.DISPLAYED -> Icons.Default.DoneAll to Color(0xFF6EE7B7)
                                                MessageStatus.DELIVERED -> Icons.Default.DoneAll to textColor.copy(alpha = 0.88f)
                                                MessageStatus.SENT -> Icons.Default.Check to textColor.copy(alpha = 0.88f)
                                                MessageStatus.PENDING_DELAY -> Icons.Default.Schedule to textColor.copy(alpha = 0.88f)
                                                else -> Icons.Default.Check to textColor.copy(alpha = 0.55f)
                                            }
                                            Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
                                        }
                                    }
                                }
                            } else {
                            Column(
                                modifier = Modifier
                                    .testTag("message_bubble_${msg.id}")
                                    .combinedClickable(
                                        onClick = {
                                            if (textSelectionMessageId != null) {
                                                textSelectionMessageId = null
                                                focusManager.clearFocus()
                                            } else if (selectedMessageIds.isNotEmpty()) {
                                                selectedMessageIds = if (msg.id in selectedMessageIds) {
                                                    selectedMessageIds - msg.id
                                                } else {
                                                    selectedMessageIds + msg.id
                                                }
                                            } else {
                                                infoTargetMessage = msg
                                            }
                                        },
                                        onDoubleClick = {
                                            if (group.captionText.isNotEmpty()) {
                                                viewForHaptics.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                reactionTargetMessage = null
                                                textSelectionMessageId = msg.id
                                            }
                                        },
                                        onLongClick = {
                                            textSelectionMessageId = null
                                            focusManager.clearFocus()
                                            reactionTargetMessage = msg
                                        }
                                    )
                            ) {
                                if (group.captionText.isNotEmpty()) {
                                    // Individually clickable underlined links while preserving bubble tap/double-tap/long-press.
                                    ClickableMessageText(
                                        text = group.captionText,
                                        textColor = textColor,
                                        linkColor = linkColor,
                                        style = MaterialTheme.typography.bodyLarge,
                                        onOpenUrl = openMessageUrl,
                                        onNonLinkTap = {
                                            if (textSelectionMessageId != null) {
                                                textSelectionMessageId = null
                                                focusManager.clearFocus()
                                            } else if (selectedMessageIds.isNotEmpty()) {
                                                selectedMessageIds = if (msg.id in selectedMessageIds) {
                                                    selectedMessageIds - msg.id
                                                } else {
                                                    selectedMessageIds + msg.id
                                                }
                                            } else {
                                                infoTargetMessage = msg
                                            }
                                        },
                                        onDoubleTap = {
                                            viewForHaptics.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            reactionTargetMessage = null
                                            textSelectionMessageId = msg.id
                                        },
                                        onLongPress = {
                                            textSelectionMessageId = null
                                            focusManager.clearFocus()
                                            reactionTargetMessage = msg
                                        },
                                        modifier = Modifier.testTag("message_text_${msg.id}")
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = formatShortTime(msg.timestamps.sentAtMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = textColor.copy(alpha = 0.72f)
                                    )
                                    if (msg.timestamps.wasDelayed()) {
                                        Text(
                                            text = "· delayed",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isOut) textColor.copy(alpha = 0.8f) else Color(0xFFF59E0B)
                                        )
                                    }
                                    if (msg.isStarred) {
                                        Icon(
                                            Icons.Default.Star,
                                            contentDescription = "Starred",
                                            tint = Color(0xFFF59E0B),
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                    if (isOut) {
                                        val (icon, tint) = when (msg.status) {
                                            MessageStatus.DISPLAYED -> Icons.Default.DoneAll to Color(0xFF6EE7B7)
                                            MessageStatus.DELIVERED -> Icons.Default.DoneAll to textColor.copy(alpha = 0.88f)
                                            MessageStatus.SENT -> Icons.Default.Check to textColor.copy(alpha = 0.88f)
                                            MessageStatus.PENDING_DELAY -> Icons.Default.Schedule to textColor.copy(alpha = 0.88f)
                                            else -> Icons.Default.Check to textColor.copy(alpha = 0.55f)
                                        }
                                        Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                            }
                        }
                    }

                    // Inline RCS UP 2.7 / iOS Tapback reaction badges overlapping bubble corner (Google Messages style)
                    if (groupReactions.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .align(if (isOut) Alignment.BottomEnd else Alignment.BottomStart)
                                .padding(horizontal = 8.dp)
                                .testTag("bubble_reactions_${msg.id}"),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            groupReactions.groupBy { normalizeEmojiForCompare(it.emoji) }.forEach { (_, list) ->
                                val displayEmoji = list.first().emoji
                                val targetMsgId = list.firstOrNull { it.sender.equals("Me", ignoreCase = true) }?.messageId
                                    ?: list.first().messageId
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.background),
                                    shadowElevation = 2.dp,
                                    tonalElevation = 2.dp,
                                    modifier = Modifier.clickable {
                                        repository.addReaction(conversationId, targetMsgId, displayEmoji)
                                    }
                                ) {
                                    Text(
                                        text = if (list.size > 1) "$displayEmoji ${list.size}" else displayEmoji,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                    }
                        if (showInlineTButton) {
                            val isTranslated = msgTranslation != null && msgTranslation.errorMessage == null
                            Surface(
                                shape = CircleShape,
                                color = if (isTranslated) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    if (isTranslated) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                                ),
                                modifier = Modifier
                                    .size(28.dp)
                                    .testTag("translate_msg_btn_${msg.id}")
                                    .clickable {
                                        if (isTranslated) {
                                            translatedByMsgId = translatedByMsgId - msg.id
                                        } else if (!isMsgTranslating) {
                                            translatedByMsgId = translatedByMsgId - msg.id
                                            translatingMsgIds = translatingMsgIds + msg.id
                                            val targetCode = settings.translateReceiveLang
                                            val customUrl = settings.customLibreTranslateUrl
                                            val srcText = group.captionText
                                            scope.launch {
                                                val res = VelaTranslationService.translate(
                                                    text = srcText,
                                                    sourceLang = "auto",
                                                    targetLang = targetCode,
                                                    customEndpoint = customUrl
                                                )
                                                translatingMsgIds = translatingMsgIds - msg.id
                                                translatedByMsgId = translatedByMsgId + (msg.id to res)
                                            }
                                        }
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (isMsgTranslating) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    } else {
                                        Text(
                                            text = "T",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = if (isTranslated) MaterialTheme.colorScheme.onPrimary
                                            else MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Horizontal swipeable link preview carousel under message bubble (like images/videos)
                    if (messageLinkUrls.isNotEmpty()) {
                        val allowRemoteRichPreview = settings.richLinkPreviewsEnabled &&
                            (isOut || conversation?.category != org.velamessages.app.data.InboxCategory.SPAM)
                        BubbleLinkPreviewCarousel(
                            messageId = msg.id,
                            urls = messageLinkUrls,
                            isOutgoing = isOut,
                            allowRemotePreview = allowRemoteRichPreview,
                            onOpenUrl = openMessageUrl,
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .fillMaxWidth()
                        )
                    }

                    // Inline private message note badge (tappable to edit/remove)
                    if (!msg.note.isNullOrBlank()) {
                        NoteChipBadge(
                            note = msg.note,
                            testTag = "message_note_badge_${msg.id}",
                            onClick = { noteTargetMessage = msg },
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .widthIn(max = 278.dp)
                        )
                    }

                    // Inline translated text card under the received bubble
                    if (translateModeEnabled && !isOut && (isMsgTranslating || msgTranslation != null)) {
                        val receiveLang = remember(settings.translateReceiveLang) {
                            VelaTranslationService.languageByCode(settings.translateReceiveLang)
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .widthIn(max = 278.dp)
                                .testTag("translated_msg_text_${msg.id}")
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Translated → ${receiveLang.name}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    val tText = msgTranslation?.translatedText.orEmpty()
                                    if (tText.isNotBlank() && msgTranslation?.errorMessage == null) {
                                        Icon(
                                            Icons.Default.ContentCopy,
                                            contentDescription = "Copy translation",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier
                                                .size(14.dp)
                                                .clickable { copyToClipboard(tText) }
                                        )
                                    }
                                }
                                Text(
                                    text = when {
                                        isMsgTranslating -> "Translating…"
                                        msgTranslation?.errorMessage != null -> msgTranslation.errorMessage
                                        else -> msgTranslation?.translatedText.orEmpty()
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (msgTranslation?.errorMessage != null) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    // Inline smart on-device entity chips (1-tap Copy code / Maps / Link / Dial)
                    if (bubbleEntities.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            bubbleEntities.forEach { ent ->
                                val chipText = when (ent.bucket) {
                                    IndexBucket.CODES -> "Copy ${ent.value}"
                                    IndexBucket.ADDRESSES -> if (ent.value.startsWith("http")) "Open Map" else ent.value.substringBefore(",").take(22)
                                    IndexBucket.LINKS -> ent.displayLabel.take(22)
                                    IndexBucket.PHONES -> ent.value
                                    else -> ent.value.take(20)
                                }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.clickable {
                                        if (ent.bucket == IndexBucket.CODES) copySensitiveToClipboard(ent.value)
                                        else launchExternalEntityAction(ent)
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = ent.bucket.icon(),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Text(
                                            text = chipText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }
            if (remainingEarlierCount > 0 && newestFirst) {
                item(key = "load_earlier_footer") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        OutlinedButton(
                            onClick = { visibleWindowSize += 80 },
                            modifier = Modifier.testTag("thread_load_earlier_button")
                        ) {
                            Text(
                                text = "Load earlier messages (+${remainingEarlierCount.coerceAtMost(80)} of $remainingEarlierCount)",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
        }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = if (isKeyboardVisible) 8.dp else 16.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AnimatedVisibility(
                visible = !isKeyboardVisible && activeThreadBucket == IndexBucket.CHATS && showScrollToTop,
                enter = fadeIn() + scaleIn(),
                exit = fadeOut() + scaleOut()
            ) {
                SmallFloatingActionButton(
                    onClick = { scope.launch { listState.animateScrollToItem(0) } }
                ) {
                    Icon(
                        Icons.Default.KeyboardArrowUp,
                        contentDescription = "Scroll to top"
                    )
                }
            }
            AnimatedVisibility(
                visible = activeThreadBucket == IndexBucket.CHATS && showScrollToBottom,
                enter = fadeIn() + scaleIn(),
                exit = fadeOut() + scaleOut()
            ) {
                SmallFloatingActionButton(
                    onClick = {
                        if (displayGroups.isNotEmpty()) {
                            scope.launch { scrollToLatestMessage(animated = true) }
                        }
                    }
                ) {
                    Icon(
                        Icons.Default.KeyboardArrowDown,
                        contentDescription = "Scroll to newest message"
                    )
                }
            }
            if (!threadRotaryOpen && !isKeyboardVisible) {
                Box(modifier = Modifier.testTag("thread_rotary_fab")) {
                    SmallRotaryFab(
                        activeBucket = activeThreadBucket,
                        bucketCounts = threadBucketCounts,
                        onClick = { threadRotaryOpen = true },
                        buckets = THREAD_ROTARY_BUCKETS,
                        labelOverrides = THREAD_ROTARY_LABELS,
                        showActivePill = false,
                        isScrolling = isScrollingThread
                    )
                }
            }
        }
        }
        }
    }

    // Expandable full-range Reaction Picker (quick bar + "+" catalog + Star / Forward / Reply / Info)
    reactionTargetMessage?.let { target ->
        val liveTarget = allMessages.firstOrNull { it.id == target.id } ?: target
        ReactionPickerSheet(
            recentEmojis = recentEmojis,
            isStarred = liveTarget.isStarred,
            onSelectEmoji = { emoji ->
                sendReactionWithOptionalSmsFallback(liveTarget, emoji)
                reactionTargetMessage = null
            },
            onReply = {
                replyTargetMessage = liveTarget
                reactionTargetMessage = null
            },
            onMessageInfo = {
                infoTargetMessage = liveTarget
                reactionTargetMessage = null
            },
            onStar = {
                val nowStarred = repository.toggleStarMessage(conversationId, liveTarget.id)
                Toast.makeText(
                    context,
                    if (nowStarred) "Message starred" else "Removed star",
                    Toast.LENGTH_SHORT
                ).show()
                reactionTargetMessage = null
            },
            onForward = {
                forwardTargetMessage = liveTarget
                reactionTargetMessage = null
            },
            onFlagSpamOrBlock = {
                reactionTargetMessage = null
                showBlockConfirmDialog = true
            },
            onCopy = liveTarget.body.takeIf { it.isNotBlank() }?.let { text ->
                {
                    copyToClipboard(text)
                    reactionTargetMessage = null
                }
            },
            onSavePinned = liveTarget.body.takeIf { it.isNotBlank() }?.let { text ->
                {
                    repository.savePinnedSnippet(title = text.take(28), body = text)
                    Toast.makeText(context, "Saved to Pinned Messages", Toast.LENGTH_SHORT).show()
                    reactionTargetMessage = null
                }
            },
            onDelete = {
                repository.softDeleteMessage(conversationId, liveTarget.id)
                Toast.makeText(context, "Message deleted", Toast.LENGTH_SHORT).show()
                reactionTargetMessage = null
            },
            hasNote = !liveTarget.note.isNullOrBlank(),
            onAddEditNote = {
                noteTargetMessage = liveTarget
                reactionTargetMessage = null
            },
            onDismiss = { reactionTargetMessage = null }
        )
    }

    // Composer Emoji & Animated GIF Picker Sheet
    if (showEmojiGifSheet) {
        EmojiGifPickerSheet(
            recentEmojis = recentEmojis,
            initialTab = emojiGifInitialTab,
            onEmojiSelected = { emoji ->
                draftState.edit { append(emoji) }
                repository.recordRecentEmoji(emoji)
            },
            onGifPresetSelected = { preset ->
                showEmojiGifSheet = false
                scope.launch {
                    val file = withContext(Dispatchers.IO) {
                        VelaGifStudio.renderPresetGifToCache(context, preset)
                    }
                    pendingAttachments = pendingAttachments + Attachment(
                        messageId = "pending",
                        mimeType = "image/gif",
                        fileName = "${preset.id}.gif",
                        localUri = Uri.fromFile(file).toString(),
                        byteSize = file.length(),
                        width = 240,
                        height = 160
                    )
                    Toast.makeText(context, "GIF \"${preset.title}\" ready to send", Toast.LENGTH_SHORT).show()
                }
            },
            onCreateCustomGif = { text ->
                showEmojiGifSheet = false
                scope.launch {
                    val file = withContext(Dispatchers.IO) {
                        VelaGifStudio.renderCustomTextGifToCache(context, text)
                    }
                    pendingAttachments = pendingAttachments + Attachment(
                        messageId = "pending",
                        mimeType = "image/gif",
                        fileName = file.name,
                        localUri = Uri.fromFile(file).toString(),
                        byteSize = file.length(),
                        width = 240,
                        height = 160
                    )
                    Toast.makeText(context, "Custom GIF ready to send", Toast.LENGTH_SHORT).show()
                }
            },
            onBrowseDeviceGif = {
                showEmojiGifSheet = false
                gifPickerLauncher.launch("image/gif")
            },
            onDismiss = { showEmojiGifSheet = false }
        )
    }

    // Multi-attachment media picker (Recent Photos/Videos strip + Camera + Gallery + GIFs + Files)
    if (showAttachSheet) {
        MediaAttachSheet(
            onDismiss = { showAttachSheet = false },
            onCameraClick = {
                showAttachSheet = false
                launchCamera()
            },
            onGalleryClick = {
                showAttachSheet = false
                multiGalleryLauncher.launch("*/*")
            },
            onGifClick = {
                showAttachSheet = false
                emojiGifInitialTab = EmojiGifTab.GIF
                showEmojiGifSheet = true
            },
            onFilesClick = {
                showAttachSheet = false
                attachLauncher.launch("*/*")
            },
            onRecentMediaConfirmed = { items ->
                showAttachSheet = false
                if (items.isNotEmpty()) {
                    pendingAttachments = pendingAttachments + items
                    Toast.makeText(context, "Attached ${items.size} item(s)", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    // Per-chat / per-contact theme & skin picker dialog
    if (showChatThemeDialog) {
        val dialogTitle = conversation?.title?.takeIf { it.isNotBlank() && it != "Unknown" }
            ?: allMessages.firstOrNull {
                it.direction == MessageDirection.INCOMING && it.senderAddress.isNotBlank()
            }?.senderAddress
            ?: conversation?.participants?.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: "Conversation"
        ChatThemePickerDialog(
            contactTitle = dialogTitle,
            conversationId = conversationId,
            settings = settings,
            customization = customization,
            isDark = isDarkUi,
            onApplyChatTheme = { skinId, scrimAlpha, customPath ->
                repository.updateThreadCustomization(
                    customization.copy(
                        skinId = skinId,
                        wallpaperScrimAlpha = scrimAlpha,
                        customWallpaperPath = customPath ?: customization.customWallpaperPath
                    )
                )
                showChatThemeDialog = false
                Toast.makeText(context, "Applied theme for $dialogTitle", Toast.LENGTH_SHORT).show()
            },
            onResetToGlobalTheme = {
                repository.updateThreadCustomization(
                    customization.copy(
                        skinId = null,
                        wallpaperScrimAlpha = null,
                        customWallpaperPath = null
                    )
                )
                showChatThemeDialog = false
                Toast.makeText(context, "Using global theme for $dialogTitle", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showChatThemeDialog = false }
        )
    }

    // Forward message target conversation picker
    forwardTargetMessage?.let { srcMsg ->
        ForwardOrSharePickerDialog(
            title = "Forward Message",
            conversations = repository.conversations.value.filter { it.deletedAtMs == null },
            onSelectConversation = { dest ->
                repository.forwardMessage(srcMsg, dest.id, selectedSim)
                forwardTargetMessage = null
                Toast.makeText(context, "Forwarded to ${dest.title}", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { forwardTargetMessage = null }
        )
    }

    // Offline celebration screen effects overlay (confetti, hearts, fireworks)
    ScreenEffectsOverlay(
        effect = activeScreenEffect,
        onFinished = { activeScreenEffect = null },
        modifier = Modifier.fillMaxSize()
    )

    // Interactive Quick Preview Modal for inline chat attachments & filtered entities
    EntityQuickPreviewModal(
        entity = previewTargetEntity,
        onDismiss = { previewTargetEntity = null },
        onCopy = { value ->
            if (previewTargetEntity?.bucket == IndexBucket.CODES) copySensitiveToClipboard(value)
            else copyToClipboard(value)
        },
        onOpenInChat = {
            val targetMsgId = previewTargetEntity?.messageId
            previewTargetEntity = null
            if (!targetMsgId.isNullOrBlank() && activeThreadBucket != IndexBucket.CHATS) {
                activeThreadBucket = IndexBucket.CHATS
                threadBucketQuery = ""
                inThreadQuery = ""
                val targetIdx = allMessages
                    .let { list ->
                        if (newestFirst) list.sortedByDescending { it.timestamps.receivedAtMs }
                        else list.sortedBy { it.timestamps.receivedAtMs }
                    }
                    .let { groupConsecutiveMediaMessages(it) }
                    .indexOfFirst { g -> g.messages.any { it.id == targetMsgId } }
                if (targetIdx >= 0) {
                    scope.launch { listState.animateScrollToItem(targetIdx) }
                }
            }
        },
        onExternalAction = launchExternalEntityAction
    )

    // Slide-out right-edge modal for Message Details (strictly left-aligned, zero centered pop-up!)
    AnimatedVisibility(
        visible = infoTargetMessage != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.48f))
                .semantics { contentDescription = "Close message details" }
                .clickable { infoTargetMessage = null }
        )
    }

    AnimatedVisibility(
        visible = infoTargetMessage != null,
        enter = slideInHorizontally(initialOffsetX = { it }),
        exit = slideOutHorizontally(targetOffsetX = { it }),
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .fillMaxWidth(0.84f)
            .widthIn(max = 340.dp)
    ) {
        val target = infoTargetMessage
        if (target != null) {
            val liveTarget = allMessages.firstOrNull { it.id == target.id } ?: target
            val msgEntities = remember(liveTarget.id) { repository.indexedEntitiesForMessage(liveTarget.id) }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 8.dp,
                shadowElevation = 12.dp,
                shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Message Details",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Start
                        )
                        IconButton(onClick = { infoTargetMessage = null }) {
                            Icon(Icons.Default.Close, contentDescription = "Close details")
                        }
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SelectionContainer {
                            Text(
                                text = target.body,
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Start,
                                maxLines = 6,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    DetailField("Sender", target.senderAddress)
                    DetailField("Direction & Status", "${target.direction.name.lowercase().replaceFirstChar { it.uppercase() }} · ${target.status.name}")
                    DetailField("Transport", target.transport.label)
                    target.simSlot?.let { DetailField("SIM Slot", "SIM ${it + 1}") }
                    DetailField("Sent (Origin / SMSC)", formatExactDateTime(target.timestamps.sentAtMs))
                    DetailField("Received (Device)", formatExactDateTime(target.timestamps.receivedAtMs))

                    if (target.timestamps.wasDelayed()) {
                        Surface(
                            color = Color(0xFFF59E0B).copy(alpha = 0.16f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Delayed by ${target.timestamps.delaySeconds}s (likely offline or out of coverage)",
                                color = Color(0xFFF59E0B),
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Start,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    if (msgEntities.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            text = "Indexed Entities (${msgEntities.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Start
                        )
                        msgEntities.forEach { ent ->
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val isCode = ent.bucket == IndexBucket.CODES
                                        VelaClipboard.copyText(
                                            context = context,
                                            text = ent.value,
                                            label = if (isCode) "OTP Code" else "Vela",
                                            isSensitive = isCode,
                                            toastMessage = if (isCode) "OTP code copied" else "Copied ${ent.bucket.label}: ${ent.value.take(30)}"
                                        )
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = ent.bucket.icon(),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                                        Text(
                                            text = ent.displayLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Start
                                        )
                                        Text(
                                            text = ent.value,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                            textAlign = TextAlign.Start,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "Copy",
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    if (liveTarget.reactions.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            text = "Reactions (${liveTarget.reactions.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Start
                        )
                        liveTarget.reactions.forEach { rx ->
                            val rxSender = when {
                                rx.sender.equals("Me", ignoreCase = true) -> "You"
                                conversation != null && conversation.participants.any { it == rx.sender } -> conversation.title
                                else -> rx.sender
                            }
                            val rxSource = when (rx.source) {
                                ReactionSource.IOS_TAPBACK -> "iOS Tapback"
                                ReactionSource.RCS_UP27 -> "RCS / SMS"
                                ReactionSource.LOCAL -> "Local"
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = rx.emoji,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                                    Text(
                                        text = rxSender,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        textAlign = TextAlign.Start
                                    )
                                    Text(
                                        text = rxSource,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Start
                                    )
                                }
                            }
                        }
                    }

                    if (!liveTarget.note.isNullOrBlank()) {
                        DetailField("Note", liveTarget.note)
                    }

                    DetailField("Message ID", liveTarget.id)

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                VelaClipboard.copyText(
                                    context = context,
                                    text = target.body,
                                    toastMessage = "Message text copied"
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Copy Message Text", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = {
                                replyTargetMessage = target
                                infoTargetMessage = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Reply to Message", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = {
                                reactionTargetMessage = target
                                infoTargetMessage = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Add Reaction", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = {
                                noteTargetMessage = liveTarget
                                infoTargetMessage = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.EditNote, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (liveTarget.note.isNullOrBlank()) "Add Note" else "Edit Note",
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        if (target.body.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    snippetPrefillBody = target.body
                                    infoTargetMessage = null
                                    showPinnedSnippetsSheet = true
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Bookmark, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Save as Pinned Snippet", maxLines = 1, softWrap = false)
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                repository.softDeleteMessage(conversationId, target.id)
                                infoTargetMessage = null
                                Toast.makeText(context, "Moved message to Trash", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, tint = Color(0xFFEF4444), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Delete Message", color = Color(0xFFEF4444), maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
    if (showPinnedSnippetsSheet) {
        PinnedSnippetsSheet(
            snippets = pinnedSnippets,
            initialDraftBody = snippetPrefillBody,
            onInsertSnippet = { snippet ->
                draftState.edit {
                    if (length > 0 && !toString().endsWith(" ")) append(" ")
                    append(snippet.body)
                }
                repository.markPinnedSnippetUsed(snippet.id)
                showPinnedSnippetsSheet = false
                snippetPrefillBody = null
            },
            onSaveSnippet = { title, body, existingId ->
                repository.savePinnedSnippet(title, body, existingId)
                snippetPrefillBody = null
            },
            onDeleteSnippet = { id ->
                repository.deletePinnedSnippet(id)
            },
            onDismiss = {
                showPinnedSnippetsSheet = false
                snippetPrefillBody = null
            }
        )
    }

    // In-thread mechanical half-rotary dial for fast per-conversation filtering
    RotarySelectorOverlay(
        visible = threadRotaryOpen,
        activeBucket = activeThreadBucket,
        bucketCounts = threadBucketCounts,
        onSelectBucket = { bucket ->
            when (bucket) {
                IndexBucket.SETTINGS -> onOpenSettings()
                else -> {
                    activeThreadBucket = bucket
                    threadBucketQuery = ""
                    inThreadSearchOpen = false
                    inThreadQuery = ""
                }
            }
        },
        onDismiss = { threadRotaryOpen = false },
        buckets = THREAD_ROTARY_BUCKETS,
        labelOverrides = THREAD_ROTARY_LABELS
    )
    } // end root Box

    // Schedule Message Dialog
    if (showScheduleDialog) {
        var delayMinutes by remember { mutableStateOf("60") }
        var recurrence by remember { mutableStateOf(Recurrence.ONCE) }
        AlertDialog(
            onDismissRequest = { showScheduleDialog = false },
            title = { Text("Schedule Message") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = delayMinutes,
                        onValueChange = { delayMinutes = it.filter(Char::isDigit) },
                        label = { Text("Send in (minutes)") },
                        singleLine = true
                    )
                    Text("Recurrence", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(Recurrence.ONCE, Recurrence.DAILY, Recurrence.WEEKLY).forEach { rec ->
                            FilterChip(
                                selected = recurrence == rec,
                                onClick = { recurrence = rec },
                                label = { Text(rec.label) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val mins = delayMinutes.toLongOrNull()?.coerceAtLeast(1L) ?: 60L
                    val body = draftState.text.toString().trim().ifBlank { "Scheduled check-in" }
                    repository.scheduleMessage(
                        ScheduledMessage(
                            conversationId = conversationId,
                            recipientAddresses = conversation?.participants.orEmpty(),
                            body = body,
                            simSubscriptionId = selectedSim?.subscriptionId,
                            scheduledForMs = System.currentTimeMillis() + mins * 60_000L,
                            recurrence = recurrence
                        )
                    )
                    draftState.clearText()
                    showScheduleDialog = false
                    Toast.makeText(context, "Scheduled for $mins min (${recurrence.label})", Toast.LENGTH_SHORT).show()
                }) { Text("Schedule") }
            },
            dismissButton = {
                TextButton(onClick = { showScheduleDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Per-Contact Customization Dialog (symmetric shape for reliable touch handling across devices & tests)
    if (showContactSheet && conversation != null) {
        val primaryNumber = conversation.participants.firstOrNull().orEmpty().trim()
        var tempDisplayName by remember(conversation.id, conversation.displayName) {
            mutableStateOf(conversation.displayName.orEmpty())
        }
        var tempTag by remember(conversation.id, conversation.contactTag) {
            mutableStateOf(conversation.contactTag.orEmpty())
        }
        var reminderMins by remember(conversation.id, customization.repeatReminderMinutes) {
            mutableStateOf(customization.repeatReminderMinutes?.toString().orEmpty())
        }
        Dialog(
            onDismissRequest = { showContactSheet = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .heightIn(max = 680.dp)
                    .testTag("contact_settings_dialog"),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 6.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Customize · ${conversation.title}", style = MaterialTheme.typography.titleLarge)

                    OutlinedTextField(
                        value = tempDisplayName,
                        onValueChange = { tempDisplayName = it },
                        label = { Text("Contact name") },
                        singleLine = true,
                        keyboardOptions = EnglishTextFormatting.wordsKeyboardOptions,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("contact_sheet_name_input")
                    )

                    if (!conversation.isGroup && primaryNumber.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                repository.updateConversationDisplayName(conversationId, tempDisplayName)
                                val intent = buildSaveToPhoneContactsIntent(
                                    phoneNumber = primaryNumber,
                                    displayName = tempDisplayName.ifBlank { conversation.displayName }
                                )
                                val launched = runCatching { context.startActivity(intent) }.isSuccess
                                Toast.makeText(
                                    context,
                                    if (launched) "Opening Contacts app..." else "No Contacts app found",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("contact_sheet_save_to_phone_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.PersonAdd,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Save to Phone Contacts", maxLines = 1, softWrap = false)
                        }
                    }

                    OutlinedTextField(
                        value = tempTag,
                        onValueChange = { tempTag = it },
                        label = { Text("Temporary contact tag (local only)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = reminderMins,
                        onValueChange = { reminderMins = it.filter(Char::isDigit) },
                        label = { Text("Repeat unread reminder (minutes, 0 = off)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("VIP Priority Contact")
                        Switch(
                            checked = customization.isVip,
                            onCheckedChange = {
                                repository.updateThreadCustomization(customization.copy(isVip = it))
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Lock inside Biometric Vault")
                        Switch(
                            checked = conversation.isVaultLocked,
                            onCheckedChange = {
                                repository.applySwipeAction(conversationId, org.velamessages.app.data.SwipeAction.MOVE_TO_VAULT)
                            }
                        )
                    }

                    Text("Bubble Color", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(0xFF0284C7L, 0xFF059669L, 0xFF7C3AEDL, 0xFFD97706L, 0xFFBE185DL).forEach { color ->
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(Color(color))
                                    .clickable {
                                        repository.updateThreadCustomization(
                                            customization.copy(bubbleOutgoingArgb = color)
                                        )
                                    }
                            )
                        }
                    }

                    Text("Assign to Folder", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        folders.forEach { folder ->
                            val assigned = folder.id in conversation.folderIds
                            FilterChip(
                                selected = assigned,
                                onClick = { repository.assignFolder(conversationId, folder.id, !assigned) },
                                label = { Text(folder.name) }
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                repository.updateConversationDisplayName(conversationId, tempDisplayName)
                                repository.updateContactTag(conversationId, tempTag)
                                repository.updateThreadCustomization(
                                    customization.copy(repeatReminderMinutes = reminderMins.toIntOrNull())
                                )
                                showContactSheet = false
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("contact_sheet_save_button")
                        ) {
                            Text("Save Changes", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = {
                                repository.markConversationAsSpam(conversationId)
                                showContactSheet = false
                                onBack()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Block & Mark Spam", color = Color(0xFFEF4444), maxLines = 1, softWrap = false)
                        }
                        TextButton(
                            onClick = { showContactSheet = false },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Close", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }

    if (showBlockConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showBlockConfirmDialog = false },
            title = { Text("Block & flag as spam?") },
            text = {
                Text(
                    "Block ${conversation?.title ?: "this sender"} and move this conversation to Spam? " +
                        "Future messages from this sender will be filtered out."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        repository.markConversationAsSpam(conversationId)
                        Toast.makeText(context, "Blocked & moved to Spam", Toast.LENGTH_SHORT).show()
                        showBlockConfirmDialog = false
                        onBack()
                    },
                    modifier = Modifier.testTag("thread_confirm_block_button")
                ) {
                    Text(
                        "Block & Flag Spam",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showBlockConfirmDialog = false },
                    modifier = Modifier.testTag("thread_cancel_block_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    noteTargetMessage?.let { target ->
        val live = allMessages.firstOrNull { it.id == target.id } ?: target
        NoteEditorDialog(
            title = if (live.note.isNullOrBlank()) "Add Message Note" else "Edit Message Note",
            subtitle = live.body.ifBlank { conversation?.title },
            initialNote = live.note,
            onSave = { newNote ->
                repository.setMessageNote(conversationId, live.id, newNote)
                noteTargetMessage = null
            },
            onDismiss = { noteTargetMessage = null }
        )
    }

    if (showContactNoteDialog) {
        val currentNote = conversation?.note
        NoteEditorDialog(
            title = if (currentNote.isNullOrBlank()) "Add Contact Note" else "Edit Contact Note",
            subtitle = conversation?.title,
            initialNote = currentNote,
            onSave = { newNote ->
                repository.setConversationNote(conversationId, newNote)
                showContactNoteDialog = false
            },
            onDismiss = { showContactNoteDialog = false }
        )
    }
}

@Composable
private fun DetailField(label: String, value: String) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Start
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Start
        )
    }
}

private fun isSameDay(aMs: Long, bMs: Long): Boolean {
    val c1 = Calendar.getInstance().apply { timeInMillis = aMs }
    val c2 = Calendar.getInstance().apply { timeInMillis = bMs }
    return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) &&
        c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
}

private fun formatDateDivider(epochMs: Long): String {
    val now = Calendar.getInstance()
    val target = Calendar.getInstance().apply { timeInMillis = epochMs }
    if (now.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    ) return "Today"
    now.add(Calendar.DAY_OF_YEAR, -1)
    if (now.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    ) return "Yesterday"
    return SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(epochMs))
}
