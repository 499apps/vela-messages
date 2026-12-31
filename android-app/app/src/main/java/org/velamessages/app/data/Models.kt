package org.velamessages.app.data

import java.util.UUID

// ============================================================================
// Messaging & Transport Enums (aligned 1:1 with rust-core msg-domain)
// ============================================================================

enum class MessageDirection {
    INCOMING,
    OUTGOING
}

enum class MessageStatus {
    PENDING_DELAY,
    SCHEDULED,
    SENDING,
    SENT,
    DELIVERED,
    DISPLAYED,
    FAILED
}

enum class MessageTransport(val label: String) {
    SMS("SMS"),
    MMS("MMS"),
    RCS_IMS("RCS (IMS)"),
    RCS_MLS_PEER("RCS E2EE (MLS)")
}

enum class ReactionSource {
    RCS_UP27,
    IOS_TAPBACK,
    LOCAL
}

enum class InboxCategory(val label: String) {
    PERSONAL("Personal"),
    OTP("OTPs"),
    TRANSACTIONS("Transactions"),
    PROMOTIONS("Promotions"),
    UPDATES("Updates"),
    SPAM("Spam")
}

data class InboxFilterState(
    val category: InboxCategory? = null,
    val folderId: String? = null,
    val unreadOnly: Boolean = false
)

enum class LockScreenRedaction(val label: String) {
    SHOW_ALL("Show sender & message"),
    SENDER_ONLY("Sender only"),
    HIDE_ALL("Hide all content")
}

enum class SwipeAction(val label: String) {
    NONE("None"),
    ARCHIVE("Archive"),
    DELETE("Move to Trash"),
    MARK_READ_UNREAD("Mark Read / Unread"),
    PIN_TOGGLE("Pin / Unpin"),
    CALL("Call"),
    MUTE_TOGGLE("Mute / Unmute"),
    MOVE_TO_VAULT("Move to Vault")
}

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark")
}

enum class FontChoice(val label: String) {
    DEFAULT("Default"),
    SERIF("Serif"),
    MONOSPACE("Monospace"),
    ROUNDED("Rounded")
}

enum class PassbookKind(val label: String) {
    BANK_TRANSACTION("Transactions"),
    BILL_DUE("Bills Due"),
    PACKAGE_DELIVERY("Packages"),
    TRAVEL_BOOKING("Travel"),
    APPOINTMENT("Appointments")
}

enum class TransactionDirection {
    DEBIT,
    CREDIT
}

enum class SpamRuleKind(val label: String) {
    EXACT_SENDER("Exact Sender"),
    SENDER_PREFIX("Sender Prefix"),
    KEYWORD("Keyword"),
    WILDCARD("Wildcard"),
    REGEX("Regex")
}

enum class SpamTargetField(val label: String) {
    SENDER("Sender"),
    BODY("Body"),
    EITHER("Sender or Body")
}

enum class SpamPresetPack(val label: String, val description: String) {
    PHISHING_URLS("Phishing URLs", "Blocks shortened & deceptive bank/parcel links"),
    PROMOTIONAL_BULK("Promotional Bulk", "Filters mass marketing codes & discount blasts"),
    POLITICAL_SPAM("Political Spam", "Filters campaign solicitations & donation texts")
}

enum class Recurrence(val label: String) {
    ONCE("Once"),
    DAILY("Daily"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly"),
    YEARLY("Yearly")
}

enum class ExportFormat(val label: String, val extension: String) {
    JSON("JSON", "json"),
    XML("SMS Backup & Restore XML", "xml"),
    CSV("CSV", "csv"),
    HTML("HTML / Printable PDF", "html")
}

// ============================================================================
// Core Models
// ============================================================================

data class TimestampInfo(
    val sentAtMs: Long,
    val receivedAtMs: Long
) {
    /** True if the message arrived noticeably later than it was sent (e.g., phone offline). */
    fun wasDelayed(thresholdMs: Long = 60_000L): Boolean =
        kotlin.math.abs(receivedAtMs - sentAtMs) > thresholdMs

    val delaySeconds: Long
        get() = ((receivedAtMs - sentAtMs) / 1000L).coerceAtLeast(0L)
}

data class SimInfo(
    val subscriptionId: Int,
    val slotIndex: Int,
    val displayName: String,
    val carrierName: String,
    val colorArgb: Long,
    val phoneNumber: String? = null
) {
    val shortBadge: String
        get() = "SIM ${slotIndex + 1}"
}

data class Attachment(
    val id: String = UUID.randomUUID().toString(),
    val messageId: String,
    val mimeType: String,
    val fileName: String? = null,
    val localUri: String,
    val byteSize: Long = 0L,
    val thumbnailUri: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    val isEncrypted: Boolean = false
)

data class Reaction(
    val id: String = UUID.randomUUID().toString(),
    val messageId: String,
    val emoji: String,
    val sender: String,
    val source: ReactionSource = ReactionSource.LOCAL,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class Message(
    val id: String = UUID.randomUUID().toString(),
    val conversationId: String,
    val androidMsgId: Long? = null,
    val rcsMessageId: String? = null,
    val senderAddress: String,
    val recipientAddresses: List<String> = emptyList(),
    val body: String,
    val direction: MessageDirection,
    val status: MessageStatus,
    val transport: MessageTransport = MessageTransport.SMS,
    val timestamps: TimestampInfo,
    val simSubscriptionId: Int? = null,
    val simSlot: Int? = null,
    val isRead: Boolean = true,
    val isStarred: Boolean = false,
    val isVaultEncrypted: Boolean = false,
    val editedAtMs: Long? = null,
    val replyToMessageId: String? = null,
    val deletedAtMs: Long? = null,
    val dedupKey: String = "",
    val attachments: List<Attachment> = emptyList(),
    val reactions: List<Reaction> = emptyList(),
    val errorMessage: String? = null,
    val note: String? = null
)

data class CustomFolder(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val colorArgb: Long = 0xFF38BDF8L,
    val iconName: String? = null,
    val sortOrder: Int = 0,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class ThreadCustomization(
    val conversationId: String,
    val bubbleOutgoingArgb: Long? = null,
    val bubbleIncomingArgb: Long? = null,
    val ringtoneUri: String? = null,
    val repeatReminderMinutes: Int? = null,
    val isVip: Boolean = false,
    val defaultSimSubscriptionId: Int? = null,
    val preferredTransport: MessageTransport? = null,
    val redactionOverride: LockScreenRedaction? = null,
    val skinId: String? = null,
    val wallpaperScrimAlpha: Float? = null,
    val customWallpaperPath: String? = null
)

data class Conversation(
    val id: String,
    val androidThreadId: Long? = null,
    val participants: List<String>,
    val displayName: String? = null,
    val isGroup: Boolean = false,
    val category: InboxCategory = InboxCategory.PERSONAL,
    val categoryManualOverride: Boolean = false,
    val folderIds: List<String> = emptyList(),
    val contactTag: String? = null,
    val isPinned: Boolean = false,
    val pinOrder: Long? = null,
    val isArchived: Boolean = false,
    val isMuted: Boolean = false,
    val isVaultLocked: Boolean = false,
    val unreadCount: Int = 0,
    val lastMessageId: String? = null,
    val lastMessagePreview: String = "",
    val lastMessageAtMs: Long = 0L,
    val lastSimSlot: Int? = null,
    val lastTransport: MessageTransport = MessageTransport.SMS,
    val rcsCapable: Boolean = false,
    val draftText: String? = null,
    val deletedAtMs: Long? = null,
    val note: String? = null
) {
    val title: String
        get() = displayName?.takeIf { it.isNotBlank() }
            ?: participants.firstOrNull().orEmpty().ifBlank { "Unknown" }
}

// ============================================================================
// Intelligence: OTP & Passbook
// ============================================================================

data class OtpExtract(
    val id: String = UUID.randomUUID().toString(),
    val messageId: String,
    val conversationId: String,
    val code: String,
    val serviceName: String? = null,
    val senderAddress: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long? = null,
    val autoDeleteAtMs: Long? = null,
    val wasCopied: Boolean = false
)

sealed class PassbookPayload {
    data class BankTransaction(
        val direction: TransactionDirection,
        val currency: String,
        val amount: Double,
        val merchant: String? = null,
        val accountLast4: String? = null,
        val balanceAfter: Double? = null
    ) : PassbookPayload()

    data class BillDue(
        val provider: String,
        val currency: String? = "USD",
        val amount: Double? = null,
        val dueDateText: String,
        val isPaid: Boolean = false
    ) : PassbookPayload()

    data class PackageDelivery(
        val courier: String? = null,
        val trackingCode: String? = null,
        val status: String,
        val etaText: String? = null
    ) : PassbookPayload()

    data class TravelBooking(
        val mode: String,
        val pnrOrRef: String? = null,
        val origin: String? = null,
        val destination: String? = null,
        val departureText: String? = null
    ) : PassbookPayload()

    data class Appointment(
        val title: String,
        val venue: String? = null,
        val whenText: String
    ) : PassbookPayload()
}

data class PassbookCard(
    val id: String = UUID.randomUUID().toString(),
    val messageId: String,
    val conversationId: String,
    val kind: PassbookKind,
    val title: String,
    val subtitle: String,
    val payload: PassbookPayload,
    val occurredAtMs: Long,
    val isDismissed: Boolean = false
)

// ============================================================================
// Entity Indexing (Internal Search Algorithm for Volume-Rocker Selector)
// ============================================================================

enum class IndexBucket(val label: String, val shortLabel: String, val rustKey: String) {
    CHATS("Chats", "Chats", "chats"),
    STARRED("Starred", "Starred", "starred"),
    NOTES("Notes", "Notes", "notes"),
    FOLDERS("Folders", "Folders", "folder"),
    IMAGES("Images", "Photos", "image"),
    VIDEOS("Videos", "Videos", "video"),
    FILES("Files", "Files", "file"),
    ADDRESSES("Addresses", "Addr", "address"),
    LINKS("Links", "Links", "link"),
    CODES("Codes", "Codes", "code"),
    EMAILS("Emails", "Email", "email"),
    PHONES("Phones", "Phone", "phone"),
    SETTINGS("Settings", "Settings", "settings")
}

data class IndexedEntity(
    val id: String,
    val messageId: String,
    val conversationId: String,
    val conversationTitle: String,
    val bucket: IndexBucket,
    val value: String,
    val displayLabel: String,
    val contextSnippet: String,
    val timestampMs: Long,
    val score: Float = 1.0f,
    val uri: String? = null,
    val mimeType: String? = null,
    val byteSize: Long? = null,
    val width: Int? = null,
    val height: Int? = null
)

data class MonthlySpendSummary(
    val year: Int,
    val month: Int,
    val currency: String,
    val totalDebit: Double,
    val totalCredit: Double,
    val transactionCount: Int
)

// ============================================================================
// Spam Defense & Quarantine
// ============================================================================

data class SpamRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val kind: SpamRuleKind,
    val target: SpamTargetField,
    val pattern: String,
    val caseSensitive: Boolean = false,
    val enabled: Boolean = true,
    val scoreWeight: Int = 100,
    val presetPack: SpamPresetPack? = null,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class SpamVerdict(
    val isSpam: Boolean,
    val matchedRuleId: String? = null,
    val matchedRuleName: String? = null,
    val reason: String? = null,
    val score: Int = 0,
    val whitelisted: Boolean = false
) {
    companion object {
        val CLEAN = SpamVerdict(isSpam = false)
        val WHITELISTED = SpamVerdict(
            isSpam = false,
            reason = "Sender is whitelisted",
            whitelisted = true
        )
    }
}

data class QuarantinedItem(
    val message: Message,
    val verdict: SpamVerdict
)

// ============================================================================
// Scheduling, Search, Settings, LAN Sync, Backup & RCS Bridge States
// ============================================================================

data class ScheduledMessage(
    val id: String = UUID.randomUUID().toString(),
    val conversationId: String,
    val recipientAddresses: List<String>,
    val body: String,
    val simSubscriptionId: Int? = null,
    val transport: MessageTransport = MessageTransport.SMS,
    val scheduledForMs: Long,
    val recurrence: Recurrence = Recurrence.ONCE,
    val isActive: Boolean = true,
    val lastSentAtMs: Long? = null,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class SearchQuery(
    val text: String = "",
    val conversationId: String? = null,
    val category: InboxCategory? = null,
    val folderId: String? = null,
    val simSlot: Int? = null,
    val hasMedia: Boolean = false,
    val hasLink: Boolean = false
)

data class SearchHit(
    val messageId: String,
    val conversationId: String,
    val conversationTitle: String,
    val senderAddress: String,
    val snippet: String,
    val sentAtMs: Long,
    val simSlot: Int?,
    val transport: MessageTransport
)

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val amoledBlack: Boolean = true,
    val dynamicColor: Boolean = false,
    val fontChoice: FontChoice = FontChoice.DEFAULT,
    val fontScale: Float = 1.0f,
    val swipeLeftAction: SwipeAction = SwipeAction.ARCHIVE,
    val swipeRightAction: SwipeAction = SwipeAction.MARK_READ_UNREAD,
    val undoSendSeconds: Int = 5,
    val otpAutoDeleteHours: Int = 24,
    val mmsCompressionCapKb: Int = 600,
    val lockScreenRedaction: LockScreenRedaction = LockScreenRedaction.SENDER_ONLY,
    val vaultPassphraseConfigured: Boolean = false,
    val vaultUnlocked: Boolean = false,
    val enabledSpamPacks: Set<SpamPresetPack> = setOf(SpamPresetPack.PHISHING_URLS),
    val rcsDirectImsServer: String = "",
    val rcsDirectImsUser: String = "",
    val rcsDirectImsEnabled: Boolean = false,
    val rcsMlsE2eeEnabled: Boolean = true,
    val webDavUrl: String = "",
    val webDavUsername: String = "",
    val webDavAutoSync: Boolean = false,
    val threadNewestFirst: Boolean = false,
    val compactInbox: Boolean = false,
    val otpCopyAutoMarkRead: Boolean = true,
    val sendFallbackReactions: Boolean = true,
    val screenEffectsEnabled: Boolean = true,
    val richLinkPreviewsEnabled: Boolean = false,
    val cloudBackupSchedule: CloudBackupSchedule = CloudBackupSchedule.OFF,
    val cloudBackupRetentionCount: Int = 5,
    val initialHistoryImportCompleted: Boolean = false,
    val initialImportPromptDismissed: Boolean = false,
    val blockScreenshots: Boolean = false,
    val noAlertHoursEnabled: Boolean = false,
    val noAlertStartMinute: Int = 22 * 60,
    val noAlertEndMinute: Int = 7 * 60,
    val translateReceiveLang: String = "en",
    val translateSourceLang: String = "en",
    val translateTargetLang: String = "es",
    val customLibreTranslateUrl: String = "",
    val activeSkinId: String = "default",
    val wallpaperScrimAlpha: Float = 0.48f,
    val applySkinToInbox: Boolean = true,
    val customWallpaperPath: String = ""
)

enum class CloudBackupProvider(
    val label: String,
    val providerAuthorityHint: String,
    val packageName: String
) {
    GOOGLE_DRIVE("Google Drive", "com.google.android.apps.docs.storage", "com.google.android.apps.docs"),
    ONEDRIVE("OneDrive", "com.microsoft.skydrive.content.StorageAccessProvider", "com.microsoft.skydrive"),
    DROPBOX("Dropbox", "com.dropbox.android.provider.FileSystemProvider", "com.dropbox.android"),
    CUSTOM_FOLDER("Local / Custom Folder", "", "")
}

enum class CloudBackupSchedule(val label: String, val intervalHours: Long) {
    OFF("Manual only", 0L),
    DAILY("Daily", 24L),
    WEEKLY("Weekly", 168L)
}

data class CloudBackupTarget(
    val provider: CloudBackupProvider,
    val treeUri: String,
    val folderDisplayName: String,
    val lastBackupAtMs: Long? = null,
    val lastBackupFileName: String? = null,
    val lastBackupByteSize: Long = 0L,
    val lastError: String? = null
)

data class PinnedSnippet(
    val id: String = "snip_${UUID.randomUUID().toString().take(8)}",
    val title: String,
    val body: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val useCount: Int = 0
)

data class DeviceContact(
    val lookupKey: String,
    val displayName: String,
    val phoneNumber: String,
    val photoUri: String? = null
)

data class PendingSharePayload(
    val text: String? = null,
    val attachments: List<Attachment> = emptyList()
)

data class PendingUndoMessage(
    val messageId: String,
    val conversationId: String,
    val remainingSeconds: Int,
    val totalSeconds: Int
)

data class PairedBrowserSession(
    val id: String = UUID.randomUUID().toString(),
    val deviceLabel: String,
    val ipAddress: String,
    val pairedAtMs: Long = System.currentTimeMillis()
)

data class LanSyncState(
    val isRunning: Boolean = false,
    val serverUrl: String = "",
    val pairingToken: String = "",
    val qrPayload: String = "",
    val pairedBrowsers: List<PairedBrowserSession> = emptyList(),
    val error: String? = null
)

data class RcsBridgeState(
    val apiLevel: Int,
    val isSingleRegistrationPermissionGranted: Boolean,
    val isSipDelegateSupported: Boolean,
    val isSipDelegateRegistered: Boolean,
    val statusSummary: String,
    val detailReason: String,
    val directImsConnected: Boolean = false,
    val mlsE2eeReady: Boolean = true
)

data class SyncProgress(
    val isRunning: Boolean = false,
    val importedCount: Int = 0,
    val skippedDuplicates: Int = 0,
    val scannedCount: Int = 0,
    val totalCount: Int = 0,
    val statusText: String = "Idle",
    val errorMessage: String? = null,
    val completedAtMs: Long? = null
) {
    val progressFraction: Float?
        get() = if (totalCount > 0) (scannedCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f) else null
}

data class HistoricalMessageInput(
    val androidMsgId: Long,
    val androidThreadId: Long?,
    val participants: List<String>,
    val displayName: String?,
    val senderAddress: String,
    val body: String,
    val direction: MessageDirection,
    val transport: MessageTransport,
    val sentAtMs: Long,
    val receivedAtMs: Long,
    val simSubscriptionId: Int?,
    val simSlot: Int?,
    val isRead: Boolean,
    val attachments: List<Attachment> = emptyList()
)

data class ExportResult(
    val format: ExportFormat,
    val fileName: String,
    val byteCount: Int,
    val preview: String,
    val fullPayload: String = ""
)

// ============================================================================
// Normalization & Helper Functions
// ============================================================================

fun normalizeAddress(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val hasAlpha = trimmed.any { it.isLetter() }
    if (hasAlpha) {
        return trimmed.filterNot { it.isWhitespace() }.uppercase()
    }
    val startsPlus = trimmed.startsWith("+")
    val digits = trimmed.filter { it.isDigit() }
    if (digits.isEmpty()) return trimmed
    return if (startsPlus) "+$digits" else digits
}

/**
 * Canonical key for merging phone numbers across formatting variants:
 * `+14155551234`, `14155551234`, and `(415) 555-1234` all resolve to `4155551234`.
 * Alphanumeric shortcodes remain uppercased without whitespace.
 */
fun canonicalPhoneMatchKey(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    if (trimmed.any { it.isLetter() }) {
        return trimmed.filterNot { it.isWhitespace() }.uppercase()
    }
    val digits = trimmed.filter { it.isDigit() }
    if (digits.isEmpty()) return trimmed
    return if (digits.length == 11 && digits.startsWith("1")) digits.substring(1) else digits
}

fun buildLanPairingUri(serverUrl: String, token: String): String {
    val cleanUrl = serverUrl.trimEnd('/')
    return "$cleanUrl/#pair=$token"
}

fun nextSimToggle(sims: List<SimInfo>, currentSubId: Int?): SimInfo? {
    if (sims.isEmpty()) return null
    val idx = sims.indexOfFirst { it.subscriptionId == currentSubId }
    return if (idx == -1) sims.first() else sims[(idx + 1) % sims.size]
}
