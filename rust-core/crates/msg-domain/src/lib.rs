use serde::{Deserialize, Serialize};
use thiserror::Error;
use uuid::Uuid;

// ============================================================================
// Core Error Type
// ============================================================================

#[derive(Debug, Error)]
pub enum DomainError {
    #[error("validation error: {0}")]
    Validation(String),
    #[error("not found: {0}")]
    NotFound(String),
    #[error("crypto error: {0}")]
    Crypto(String),
    #[error("storage error: {0}")]
    Storage(String),
    #[error("protocol error: {0}")]
    Protocol(String),
    #[error("serialization error: {0}")]
    Serialization(String),
    #[error("unauthorized: {0}")]
    Unauthorized(String),
    #[error("io error: {0}")]
    Io(String),
}

// ============================================================================
// Messaging & Transport Types
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MessageDirection {
    Incoming,
    Outgoing,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MessageStatus {
    PendingDelay,
    Scheduled,
    Sending,
    Sent,
    Delivered,
    Displayed,
    Failed,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MessageTransport {
    Sms,
    Mms,
    RcsIms,
    RcsMlsPeer,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ReactionSource {
    RcsUp27,
    IosTapback,
    Local,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct TimestampInfo {
    /// True origin / SMSC sent timestamp in Unix epoch milliseconds.
    pub sent_at_ms: i64,
    /// Local device arrival timestamp in Unix epoch milliseconds.
    pub received_at_ms: i64,
}

impl TimestampInfo {
    pub fn new(sent_at_ms: i64, received_at_ms: i64) -> Self {
        Self {
            sent_at_ms,
            received_at_ms,
        }
    }

    pub fn now(ts_ms: i64) -> Self {
        Self {
            sent_at_ms: ts_ms,
            received_at_ms: ts_ms,
        }
    }

    /// True if the message arrived significantly later than it was sent (e.g., phone was offline).
    pub fn was_delayed(&self, threshold_ms: i64) -> bool {
        (self.received_at_ms - self.sent_at_ms).abs() > threshold_ms
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SimInfo {
    pub subscription_id: i32,
    pub slot_index: i32,
    pub display_name: String,
    pub carrier_name: String,
    pub color_argb: i64,
    pub phone_number: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Attachment {
    pub id: String,
    pub message_id: String,
    pub mime_type: String,
    pub file_name: Option<String>,
    pub local_uri: String,
    pub byte_size: u64,
    pub thumbnail_uri: Option<String>,
    pub width: Option<u32>,
    pub height: Option<u32>,
    pub duration_ms: Option<u64>,
    /// True if stored encrypted inside a per-chat vault.
    pub is_encrypted: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Reaction {
    pub id: String,
    pub message_id: String,
    pub emoji: String,
    pub sender: String,
    pub source: ReactionSource,
    pub created_at_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Message {
    pub id: String,
    pub conversation_id: String,
    pub android_msg_id: Option<i64>,
    pub rcs_message_id: Option<String>,
    pub sender_address: String,
    pub recipient_addresses: Vec<String>,
    pub body: String,
    pub direction: MessageDirection,
    pub status: MessageStatus,
    pub transport: MessageTransport,
    pub timestamps: TimestampInfo,
    pub sim_subscription_id: Option<i32>,
    pub sim_slot: Option<i32>,
    pub is_read: bool,
    pub is_starred: bool,
    pub is_vault_encrypted: bool,
    pub edited_at_ms: Option<i64>,
    pub reply_to_message_id: Option<String>,
    pub deleted_at_ms: Option<i64>,
    pub dedup_key: String,
    pub attachments: Vec<Attachment>,
    pub reactions: Vec<Reaction>,
    pub error_message: Option<String>,
}

impl Message {
    pub fn new_id() -> String {
        Uuid::new_v4().to_string()
    }
}

// ============================================================================
// Inbox Organization, Folders, Contact Tags & Customization
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum InboxCategory {
    Personal,
    Otp,
    Transactions,
    Promotions,
    Updates,
    Spam,
}

impl InboxCategory {
    pub fn as_str(&self) -> &'static str {
        match self {
            InboxCategory::Personal => "personal",
            InboxCategory::Otp => "otp",
            InboxCategory::Transactions => "transactions",
            InboxCategory::Promotions => "promotions",
            InboxCategory::Updates => "updates",
            InboxCategory::Spam => "spam",
        }
    }

    pub fn from_str_lossy(s: &str) -> Self {
        match s.to_ascii_lowercase().as_str() {
            "otp" => InboxCategory::Otp,
            "transactions" | "banking" => InboxCategory::Transactions,
            "promotions" | "promo" => InboxCategory::Promotions,
            "updates" => InboxCategory::Updates,
            "spam" => InboxCategory::Spam,
            _ => InboxCategory::Personal,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CustomFolder {
    pub id: String,
    pub name: String,
    pub color_argb: i64,
    pub icon_name: Option<String>,
    pub sort_order: i32,
    pub created_at_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ContactTag {
    pub normalized_address: String,
    pub label: String,
    pub note: Option<String>,
    pub color_argb: Option<i64>,
    pub updated_at_ms: i64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum LockScreenRedaction {
    ShowAll,
    SenderOnly,
    HideAll,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SwipeAction {
    None,
    Archive,
    Delete,
    MarkReadUnread,
    PinToggle,
    Call,
    MuteToggle,
    MoveToVault,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct VaultPolicy {
    pub is_locked: bool,
    pub require_biometric: bool,
    pub auto_lock_after_secs: u64,
    pub redaction: LockScreenRedaction,
}

impl Default for VaultPolicy {
    fn default() -> Self {
        Self {
            is_locked: false,
            require_biometric: true,
            auto_lock_after_secs: 60,
            redaction: LockScreenRedaction::HideAll,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ThreadCustomization {
    pub conversation_id: String,
    pub bubble_outgoing_argb: Option<i64>,
    pub bubble_incoming_argb: Option<i64>,
    pub wallpaper_uri: Option<String>,
    pub ringtone_uri: Option<String>,
    pub vibration_pattern: Option<Vec<i64>>,
    /// Textra-style repeat unread reminder interval in minutes (0 or None = off).
    pub repeat_reminder_minutes: Option<u32>,
    pub repeat_reminder_max_count: Option<u32>,
    pub is_vip: bool,
    pub default_sim_subscription_id: Option<i32>,
    pub preferred_transport: Option<MessageTransport>,
    pub redaction_override: Option<LockScreenRedaction>,
}

impl ThreadCustomization {
    pub fn default_for(conversation_id: impl Into<String>) -> Self {
        Self {
            conversation_id: conversation_id.into(),
            bubble_outgoing_argb: None,
            bubble_incoming_argb: None,
            wallpaper_uri: None,
            ringtone_uri: None,
            vibration_pattern: None,
            repeat_reminder_minutes: None,
            repeat_reminder_max_count: None,
            is_vip: false,
            default_sim_subscription_id: None,
            preferred_transport: None,
            redaction_override: None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Conversation {
    pub id: String,
    pub android_thread_id: Option<i64>,
    pub participants: Vec<String>,
    pub display_name: Option<String>,
    pub is_group: bool,
    pub category: InboxCategory,
    /// True when the user manually reassigned the category (prevents auto-override).
    pub category_manual_override: bool,
    pub folder_ids: Vec<String>,
    pub contact_tag: Option<String>,
    pub is_pinned: bool,
    pub pin_order: Option<i64>,
    pub is_archived: bool,
    pub is_muted: bool,
    pub mute_until_ms: Option<i64>,
    pub is_vault_locked: bool,
    pub unread_count: u32,
    pub last_message_id: Option<String>,
    pub last_message_preview: String,
    pub last_message_at_ms: i64,
    pub last_sim_slot: Option<i32>,
    pub last_transport: MessageTransport,
    pub rcs_capable: bool,
    pub rcs_group_id: Option<String>,
    pub draft_text: Option<String>,
    pub deleted_at_ms: Option<i64>,
}

// ============================================================================
// Intelligence: OTP & Local Passbook
// ============================================================================

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct OtpExtract {
    pub id: String,
    pub message_id: String,
    pub conversation_id: String,
    pub code: String,
    pub service_name: Option<String>,
    pub sender_address: String,
    pub created_at_ms: i64,
    pub expires_at_ms: Option<i64>,
    pub auto_delete_at_ms: Option<i64>,
    pub was_copied: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PassbookKind {
    BankTransaction,
    BillDue,
    PackageDelivery,
    TravelBooking,
    Appointment,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TransactionDirection {
    Debit,
    Credit,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum PassbookPayload {
    BankTransaction {
        direction: TransactionDirection,
        currency: String,
        amount: f64,
        merchant: Option<String>,
        account_last4: Option<String>,
        balance_after: Option<f64>,
    },
    BillDue {
        provider: String,
        currency: Option<String>,
        amount: Option<f64>,
        due_date_text: String,
        due_at_ms: Option<i64>,
        is_paid: bool,
    },
    PackageDelivery {
        courier: Option<String>,
        tracking_code: Option<String>,
        status: String,
        eta_text: Option<String>,
    },
    TravelBooking {
        mode: String,
        pnr_or_ref: Option<String>,
        origin: Option<String>,
        destination: Option<String>,
        departure_text: Option<String>,
        departure_at_ms: Option<i64>,
    },
    Appointment {
        title: String,
        venue: Option<String>,
        when_text: String,
        when_at_ms: Option<i64>,
    },
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct PassbookCard {
    pub id: String,
    pub message_id: String,
    pub conversation_id: String,
    pub kind: PassbookKind,
    pub title: String,
    pub subtitle: String,
    pub payload: PassbookPayload,
    pub occurred_at_ms: i64,
    pub is_dismissed: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct MonthlySpendSummary {
    pub year: i32,
    pub month: u32,
    pub currency: String,
    pub total_debit: f64,
    pub total_credit: f64,
    pub transaction_count: u32,
}

// ============================================================================
// Spam Defense & Quarantine
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SpamRuleKind {
    ExactSender,
    SenderPrefix,
    Keyword,
    Wildcard,
    Regex,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SpamTargetField {
    Sender,
    Body,
    Either,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SpamPresetPack {
    PhishingUrls,
    PromotionalBulk,
    PoliticalSpam,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SpamRule {
    pub id: String,
    pub name: String,
    pub kind: SpamRuleKind,
    pub target: SpamTargetField,
    pub pattern: String,
    pub case_sensitive: bool,
    pub enabled: bool,
    pub score_weight: u32,
    pub preset_pack: Option<SpamPresetPack>,
    pub created_at_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SpamVerdict {
    pub is_spam: bool,
    pub matched_rule_id: Option<String>,
    pub matched_rule_name: Option<String>,
    pub reason: Option<String>,
    pub score: u32,
    pub whitelisted: bool,
}

impl SpamVerdict {
    pub fn clean() -> Self {
        Self {
            is_spam: false,
            matched_rule_id: None,
            matched_rule_name: None,
            reason: None,
            score: 0,
            whitelisted: false,
        }
    }

    pub fn whitelisted() -> Self {
        Self {
            is_spam: false,
            matched_rule_id: None,
            matched_rule_name: None,
            reason: Some("sender is whitelisted".to_string()),
            score: 0,
            whitelisted: true,
        }
    }
}

// ============================================================================
// Scheduling & Search
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Recurrence {
    Once,
    Daily,
    Weekly,
    Monthly,
    Yearly,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ScheduledMessage {
    pub id: String,
    pub conversation_id: String,
    pub recipient_addresses: Vec<String>,
    pub body: String,
    pub sim_subscription_id: Option<i32>,
    pub transport: MessageTransport,
    pub scheduled_for_ms: i64,
    pub recurrence: Recurrence,
    pub is_active: bool,
    pub last_sent_at_ms: Option<i64>,
    pub created_at_ms: i64,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct SearchQuery {
    pub text: String,
    /// If set, restricts search to a single conversation thread (in-thread search).
    pub conversation_id: Option<String>,
    pub category: Option<InboxCategory>,
    pub folder_id: Option<String>,
    pub sim_slot: Option<i32>,
    pub has_media: Option<bool>,
    pub has_link: Option<bool>,
    pub date_from_ms: Option<i64>,
    pub date_to_ms: Option<i64>,
    pub include_spam: bool,
    pub include_trash: bool,
    pub limit: u32,
    pub offset: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SearchHit {
    pub message_id: String,
    pub conversation_id: String,
    pub conversation_title: String,
    pub sender_address: String,
    pub snippet: String,
    pub sent_at_ms: i64,
    pub sim_slot: Option<i32>,
    pub transport: MessageTransport,
}

// ============================================================================
// Entity Indexing (Internal Search Algorithm for Volume-Rocker Selector)
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum IndexedEntityKind {
    Folder,
    Image,
    File,
    Address,
    Link,
    Code,
    Email,
    Phone,
}

impl IndexedEntityKind {
    pub fn as_str(&self) -> &'static str {
        match self {
            IndexedEntityKind::Folder => "folder",
            IndexedEntityKind::Image => "image",
            IndexedEntityKind::File => "file",
            IndexedEntityKind::Address => "address",
            IndexedEntityKind::Link => "link",
            IndexedEntityKind::Code => "code",
            IndexedEntityKind::Email => "email",
            IndexedEntityKind::Phone => "phone",
        }
    }

    pub fn from_str_lossy(s: &str) -> Option<Self> {
        match s.trim().to_ascii_lowercase().as_str() {
            "folder" | "folders" => Some(IndexedEntityKind::Folder),
            "image" | "images" | "photo" | "photos" => Some(IndexedEntityKind::Image),
            "file" | "files" => Some(IndexedEntityKind::File),
            "address" | "addresses" => Some(IndexedEntityKind::Address),
            "link" | "links" => Some(IndexedEntityKind::Link),
            "code" | "codes" | "otp" => Some(IndexedEntityKind::Code),
            "email" | "emails" => Some(IndexedEntityKind::Email),
            "phone" | "phones" => Some(IndexedEntityKind::Phone),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct IndexedEntity {
    pub id: String,
    pub message_id: String,
    pub conversation_id: String,
    pub conversation_title: String,
    pub kind: IndexedEntityKind,
    pub value: String,
    pub display_label: String,
    pub context_snippet: String,
    pub timestamp_ms: i64,
    pub score: f32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct IndexBucketSummary {
    pub kind: IndexedEntityKind,
    pub count: u32,
}

// ============================================================================
// Address Normalization Helpers
// ============================================================================

/// Normalizes a phone number or sender ID for reliable deduplication & matching.
/// Keeps alphanumeric shortcodes / sender IDs uppercased; keeps trailing digits and '+'
/// conventions consistent for numeric phone numbers.
pub fn normalize_address(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let has_alpha = trimmed.chars().any(|c| c.is_ascii_alphabetic());
    if has_alpha {
        return trimmed
            .chars()
            .filter(|c| !c.is_whitespace())
            .collect::<String>()
            .to_ascii_uppercase();
    }
    let starts_plus = trimmed.starts_with('+');
    let digits: String = trimmed.chars().filter(|c| c.is_ascii_digit()).collect();
    if digits.is_empty() {
        return trimmed.to_string();
    }
    if starts_plus {
        format!("+{digits}")
    } else {
        digits
    }
}

/// Computes a deterministic 64-bit FNV-1a hash of text for lightweight dedup keys.
pub fn fnv1a_64(bytes: &[u8]) -> u64 {
    let mut hash: u64 = 0xcbf2_9ce4_8422_2325;
    for b in bytes {
        hash ^= *b as u64;
        hash = hash.wrapping_mul(0x0100_0000_01b3);
    }
    hash
}

/// Computes a deterministic dedup key for SMS/MMS import and sync.
pub fn compute_dedup_key(
    android_msg_id: Option<i64>,
    normalized_address: &str,
    sent_at_ms: i64,
    direction: MessageDirection,
    body: &str,
) -> String {
    if let Some(id) = android_msg_id {
        if id > 0 {
            return format!("android:{id}");
        }
    }
    let dir = match direction {
        MessageDirection::Incoming => "in",
        MessageDirection::Outgoing => "out",
    };
    // Bucket timestamp to 1-second granularity to catch duplicate delivery/sync records.
    let ts_sec = sent_at_ms / 1000;
    let body_hash = fnv1a_64(body.trim().as_bytes());
    format!("sig:{dir}:{normalized_address}:{ts_sec}:{body_hash:016x}")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalize_phone_and_alpha_sender() {
        assert_eq!(normalize_address(" +1 (415) 555-0199 "), "+14155550199");
        assert_eq!(normalize_address("415-555-0199"), "4155550199");
        assert_eq!(normalize_address("vk-hdfcbk"), "VK-HDFCBK");
    }

    #[test]
    fn dedup_key_prefers_android_id_and_is_deterministic() {
        let k1 = compute_dedup_key(Some(42), "+14155550199", 1000, MessageDirection::Incoming, "hi");
        assert_eq!(k1, "android:42");

        let k2 = compute_dedup_key(None, "+14155550199", 1500, MessageDirection::Incoming, "hi");
        let k3 = compute_dedup_key(None, "+14155550199", 1900, MessageDirection::Incoming, "hi");
        assert_eq!(k2, k3);
    }

    #[test]
    fn timestamp_delay_detection() {
        let ts = TimestampInfo::new(1_000_000, 1_120_000);
        assert!(ts.was_delayed(60_000));
        assert!(!ts.was_delayed(180_000));
    }
}
