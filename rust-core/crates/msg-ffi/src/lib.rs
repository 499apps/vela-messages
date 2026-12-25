//! UniFFI bindings (`vela_core`) exposing the complete Improved Messages App Rust engine
//! to Android Kotlin via proc-macro scaffolding (no `.udl` file required).

use std::collections::HashSet;
use std::path::Path;
use std::sync::{Arc, Mutex, RwLock};

use base64::engine::general_purpose::STANDARD as B64;
use base64::Engine;
use chrono::Utc;
use msg_backup::{
    create_encrypted_backup, export_csv, export_html_transcript, export_json,
    export_sms_backup_restore_xml, restore_encrypted_backup,
};
use msg_domain::{
    compute_dedup_key, normalize_address, Attachment, ContactTag, Conversation, CustomFolder,
    DomainError, InboxCategory, IndexBucketSummary, IndexedEntity, IndexedEntityKind, Message,
    MessageDirection, MessageStatus, MessageTransport, OtpExtract, PassbookCard, PassbookKind,
    Reaction, ReactionSource, ScheduledMessage, SearchHit, SearchQuery, SimInfo, SpamPresetPack,
    SpamRule, ThreadCustomization, TimestampInfo,
};
use msg_intelligence::{
    analyze_incoming_message, extract_indexed_entities, match_tapback_target, TapbackAction,
};
use msg_lan_sync::{LanEvent, LanSyncBackend, LanSyncConfig, LanSyncPairingInfo, LanSyncServer};
use msg_rcs::{
    parse_wap_provisioning_doc, CpimMessage, MlsCiphertextEnvelope, MlsParticipant,
    RcsCapabilityStatus, RcsError, RcsTransport, SipDelegateBridgeTransport,
};
use msg_spam::{export_rules_json as spam_export_rules_json, SpamEngine};
use msg_storage::{ConversationFilter, MessageStore, StorageError, DEFAULT_TRASH_RETENTION_MS};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

uniffi::setup_scaffolding!();

const SETTING_SPAM_THRESHOLD: &str = "spam.threshold";
const SETTING_SPAM_PRESET_PHISHING: &str = "spam.preset.phishing_urls";
const SETTING_SPAM_PRESET_PROMO: &str = "spam.preset.promotional_bulk";
const SETTING_SPAM_PRESET_POLITICAL: &str = "spam.preset.political_spam";
const DEFAULT_SPAM_THRESHOLD: u32 = 100;
const DEFAULT_OTP_RETENTION_HOURS: u64 = 24;
const MS_PER_DAY: i64 = 24 * 60 * 60 * 1000;

// ============================================================================
// UniFFI Error Type
// ============================================================================

#[derive(Debug, thiserror::Error, uniffi::Error)]
#[uniffi(flat_error)]
pub enum VelaError {
    #[error("{0}")]
    Message(String),
}

impl VelaError {
    fn msg(s: impl Into<String>) -> Self {
        Self::Message(s.into())
    }
}

impl From<DomainError> for VelaError {
    fn from(err: DomainError) -> Self {
        Self::Message(err.to_string())
    }
}

impl From<StorageError> for VelaError {
    fn from(err: StorageError) -> Self {
        Self::Message(err.to_string())
    }
}

impl From<msg_backup::BackupError> for VelaError {
    fn from(err: msg_backup::BackupError) -> Self {
        Self::Message(err.to_string())
    }
}

impl From<RcsError> for VelaError {
    fn from(err: RcsError) -> Self {
        Self::Message(err.to_string())
    }
}

impl From<serde_json::Error> for VelaError {
    fn from(err: serde_json::Error) -> Self {
        Self::Message(err.to_string())
    }
}

impl From<std::io::Error> for VelaError {
    fn from(err: std::io::Error) -> Self {
        Self::Message(err.to_string())
    }
}

// ============================================================================
// Host Callback Interfaces (Android 12+ SipDelegateManager & SmsManager)
// ============================================================================

#[uniffi::export(with_foreign)]
pub trait SipDelegateHost: Send + Sync {
    fn send_outbound_sip(&self, raw_sip: String, transport_hint: String) -> Result<(), VelaError>;
}

#[uniffi::export(with_foreign)]
pub trait OutboundSmsHost: Send + Sync {
    fn dispatch_sms(
        &self,
        conversation_id: String,
        recipients: Vec<String>,
        body: String,
        sim_subscription_id: Option<i32>,
    ) -> Result<String, VelaError>;
}

// ============================================================================
// UniFFI Record Types
// ============================================================================

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct AttachmentFfi {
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
    pub is_encrypted: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
pub struct ReactionFfi {
    pub id: String,
    pub message_id: String,
    pub emoji: String,
    pub sender: String,
    pub source: String,
    pub created_at_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct IncomingMessageInput {
    pub conversation_id: Option<String>,
    pub android_thread_id: Option<i64>,
    pub android_msg_id: Option<i64>,
    pub rcs_message_id: Option<String>,
    pub sender_address: String,
    pub recipient_addresses: Vec<String>,
    pub body: String,
    pub transport: String,
    pub sent_at_ms: i64,
    pub received_at_ms: i64,
    pub sim_subscription_id: Option<i32>,
    pub sim_slot: Option<i32>,
    pub is_known_contact: bool,
    pub display_name: Option<String>,
    pub otp_retention_hours: Option<u64>,
    pub reply_to_message_id: Option<String>,
    pub attachments: Vec<AttachmentFfi>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct IngestResult {
    pub message_id: String,
    pub conversation_id: String,
    pub was_new: bool,
    pub category: String,
    pub is_spam: bool,
    pub spam_reason: Option<String>,
    pub matched_rule_name: Option<String>,
    pub otp_code: Option<String>,
    pub otp_service: Option<String>,
    pub otp_auto_delete_at_ms: Option<i64>,
    pub passbook_cards_count: u32,
    pub tapback_applied_to_message_id: Option<String>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct IndexedEntityFfi {
    pub id: String,
    pub message_id: String,
    pub conversation_id: String,
    pub conversation_title: String,
    pub kind: String,
    pub value: String,
    pub display_label: String,
    pub context_snippet: String,
    pub timestamp_ms: i64,
    pub score: f32,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct IndexBucketFfi {
    pub kind: String,
    pub count: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ImportStatsFfi {
    pub total: u64,
    pub inserted: u64,
    pub deduplicated: u64,
    pub conversations_touched: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct OutgoingMessageInput {
    pub conversation_id: String,
    pub recipient_addresses: Vec<String>,
    pub body: String,
    pub transport: String,
    pub sim_subscription_id: Option<i32>,
    pub sim_slot: Option<i32>,
    pub undo_delay_secs: u32,
    pub reply_to_message_id: Option<String>,
    pub sender_address: Option<String>,
    pub now_ms: Option<i64>,
    pub attachments: Vec<AttachmentFfi>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct MessageFfi {
    pub id: String,
    pub conversation_id: String,
    pub android_msg_id: Option<i64>,
    pub rcs_message_id: Option<String>,
    pub sender_address: String,
    pub recipient_addresses: Vec<String>,
    pub body: String,
    pub direction: String,
    pub status: String,
    pub transport: String,
    pub sent_at_ms: i64,
    pub received_at_ms: i64,
    pub sim_subscription_id: Option<i32>,
    pub sim_slot: Option<i32>,
    pub is_read: bool,
    pub is_starred: bool,
    pub is_vault_encrypted: bool,
    pub edited_at_ms: Option<i64>,
    pub reply_to_message_id: Option<String>,
    pub deleted_at_ms: Option<i64>,
    pub dedup_key: String,
    pub attachments: Vec<AttachmentFfi>,
    pub reactions: Vec<ReactionFfi>,
    pub error_message: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ConversationFfi {
    pub id: String,
    pub android_thread_id: Option<i64>,
    pub participants: Vec<String>,
    pub display_name: Option<String>,
    pub is_group: bool,
    pub category: String,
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
    pub last_transport: String,
    pub rcs_capable: bool,
    pub rcs_group_id: Option<String>,
    pub draft_text: Option<String>,
    pub deleted_at_ms: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FolderFfi {
    pub id: String,
    pub name: String,
    pub color_argb: i64,
    pub icon_name: Option<String>,
    pub sort_order: i32,
    pub created_at_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ContactTagFfi {
    pub normalized_address: String,
    pub label: String,
    pub note: Option<String>,
    pub color_argb: Option<i64>,
    pub updated_at_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct SearchHitFfi {
    pub message_id: String,
    pub conversation_id: String,
    pub conversation_title: String,
    pub sender_address: String,
    pub snippet: String,
    pub sent_at_ms: i64,
    pub sim_slot: Option<i32>,
    pub transport: String,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct OtpFfi {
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

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct PassbookCardFfi {
    pub id: String,
    pub message_id: String,
    pub conversation_id: String,
    pub kind: String,
    pub title: String,
    pub subtitle: String,
    pub payload_json: String,
    pub occurred_at_ms: i64,
    pub is_dismissed: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ReminderTargetFfi {
    pub conversation_id: String,
    pub display_name: Option<String>,
    pub unread_count: u32,
    pub repeat_reminder_minutes: u32,
    pub repeat_reminder_max_count: Option<u32>,
    pub last_message_at_ms: i64,
    pub last_message_preview: String,
    pub is_vip: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct SimInfoFfi {
    pub subscription_id: i32,
    pub slot_index: i32,
    pub display_name: String,
    pub carrier_name: String,
    pub color_argb: i64,
    pub phone_number: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct LanSyncInfoFfi {
    pub host_ip: String,
    pub port: u16,
    pub url: String,
    pub qr_uri: String,
    pub pairing_token: String,
    pub fingerprint: String,
    pub active_sessions: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct RcsStatusFfi {
    pub status: String,
    pub detail: String,
    pub is_available: bool,
}

// ============================================================================
// Batch Import JSON DTO
// ============================================================================

#[derive(Debug, Default, Deserialize)]
struct SearchQueryInput {
    #[serde(default)]
    text: String,
    #[serde(default)]
    conversation_id: Option<String>,
    #[serde(default)]
    category: Option<InboxCategory>,
    #[serde(default)]
    folder_id: Option<String>,
    #[serde(default)]
    sim_slot: Option<i32>,
    #[serde(default)]
    has_media: Option<bool>,
    #[serde(default)]
    has_link: Option<bool>,
    #[serde(default)]
    date_from_ms: Option<i64>,
    #[serde(default)]
    date_to_ms: Option<i64>,
    #[serde(default)]
    include_spam: bool,
    #[serde(default)]
    include_trash: bool,
    #[serde(default)]
    limit: u32,
    #[serde(default)]
    offset: u32,
}

impl SearchQueryInput {
    fn into_domain(self) -> SearchQuery {
        SearchQuery {
            text: self.text,
            conversation_id: self.conversation_id,
            category: self.category,
            folder_id: self.folder_id,
            sim_slot: self.sim_slot,
            has_media: self.has_media,
            has_link: self.has_link,
            date_from_ms: self.date_from_ms,
            date_to_ms: self.date_to_ms,
            include_spam: self.include_spam,
            include_trash: self.include_trash,
            limit: self.limit,
            offset: self.offset,
        }
    }
}

#[derive(Debug, Deserialize)]
struct BatchImportItem {
    #[serde(default)]
    conversation_id: Option<String>,
    #[serde(default)]
    android_thread_id: Option<i64>,
    #[serde(default)]
    android_msg_id: Option<i64>,
    #[serde(default)]
    rcs_message_id: Option<String>,
    sender_address: String,
    #[serde(default)]
    recipient_addresses: Vec<String>,
    body: String,
    #[serde(default)]
    direction: Option<String>,
    #[serde(default)]
    status: Option<String>,
    #[serde(default)]
    transport: Option<String>,
    sent_at_ms: i64,
    #[serde(default)]
    received_at_ms: Option<i64>,
    #[serde(default)]
    sim_subscription_id: Option<i32>,
    #[serde(default)]
    sim_slot: Option<i32>,
    #[serde(default)]
    is_read: Option<bool>,
    #[serde(default)]
    is_starred: Option<bool>,
    #[serde(default)]
    display_name: Option<String>,
    #[serde(default)]
    reply_to_message_id: Option<String>,
    #[serde(default)]
    attachments: Vec<AttachmentFfi>,
}

// ============================================================================
// LAN Sync Bridge Implementation
// ============================================================================

struct EngineLanBackend {
    store: Arc<MessageStore>,
    sims: Arc<RwLock<Vec<SimInfo>>>,
    sms_host: Arc<RwLock<Option<Arc<dyn OutboundSmsHost>>>>,
}

impl LanSyncBackend for EngineLanBackend {
    fn list_conversations(
        &self,
        category: Option<InboxCategory>,
        limit: u32,
    ) -> Result<Vec<Conversation>, DomainError> {
        self.store
            .list_conversations(&ConversationFilter {
                category,
                include_spam: category == Some(InboxCategory::Spam),
                include_trash: false,
                only_trash: false,
                limit,
                ..Default::default()
            })
            .map_err(Into::into)
    }

    fn get_messages(&self, conversation_id: &str, limit: u32) -> Result<Vec<Message>, DomainError> {
        self.store
            .list_messages(conversation_id, limit, 0, false)
            .map_err(Into::into)
    }

    fn search_messages(&self, query: &SearchQuery) -> Result<Vec<SearchHit>, DomainError> {
        self.store.search_messages(query).map_err(Into::into)
    }

    fn list_sims(&self) -> Result<Vec<SimInfo>, DomainError> {
        let guard = self
            .sims
            .read()
            .map_err(|_| DomainError::Storage("sims lock poisoned".into()))?;
        Ok(guard.clone())
    }

    fn list_otps(&self) -> Result<Vec<OtpExtract>, DomainError> {
        self.store.list_active_otps(now_ms()).map_err(Into::into)
    }

    fn send_message(
        &self,
        conversation_id: &str,
        body: &str,
        sim_subscription_id: Option<i32>,
    ) -> Result<Message, DomainError> {
        let conv = self
            .store
            .get_conversation(conversation_id)?
            .ok_or_else(|| DomainError::NotFound(format!("conversation {conversation_id}")))?;
        let recipients = conv.participants.clone();
        let sim_slot = sim_subscription_id.and_then(|sub_id| {
            self.sims
                .read()
                .ok()
                .and_then(|sims| sims.iter().find(|s| s.subscription_id == sub_id).map(|s| s.slot_index))
        });

        let host_opt = self.sms_host.read().ok().and_then(|g| g.clone());
        let mut status = MessageStatus::Sending;
        let mut error_message = None;
        let mut msg_id = Uuid::new_v4().to_string();

        if let Some(host) = host_opt {
            match host.dispatch_sms(
                conversation_id.to_string(),
                recipients.clone(),
                body.to_string(),
                sim_subscription_id,
            ) {
                Ok(returned_id) => {
                    if !returned_id.trim().is_empty() {
                        msg_id = returned_id;
                    }
                    status = MessageStatus::Sending;
                }
                Err(e) => {
                    status = MessageStatus::Failed;
                    error_message = Some(e.to_string());
                }
            }
        }

        let ts = now_ms();
        let msg = Message {
            id: msg_id.clone(),
            conversation_id: conversation_id.to_string(),
            android_msg_id: None,
            rcs_message_id: None,
            sender_address: "me".to_string(),
            recipient_addresses: recipients,
            body: body.to_string(),
            direction: MessageDirection::Outgoing,
            status,
            transport: MessageTransport::Sms,
            timestamps: TimestampInfo::now(ts),
            sim_subscription_id,
            sim_slot,
            is_read: true,
            is_starred: false,
            is_vault_encrypted: false,
            edited_at_ms: None,
            reply_to_message_id: None,
            deleted_at_ms: None,
            dedup_key: format!("lan-out:{msg_id}"),
            attachments: Vec::new(),
            reactions: Vec::new(),
            error_message,
        };
        let (saved, _) = self.store.insert_message(&msg)?;
        Ok(saved)
    }

    fn mark_conversation_read(&self, conversation_id: &str) -> Result<(), DomainError> {
        self.store
            .mark_conversation_read(conversation_id)
            .map_err(Into::into)
    }
}

// ============================================================================
// VelaEngine — Main UniFFI Object
// ============================================================================

#[derive(uniffi::Object)]
pub struct VelaEngine {
    store: Arc<MessageStore>,
    spam_engine: Mutex<SpamEngine>,
    spam_threshold: Mutex<u32>,
    sims: Arc<RwLock<Vec<SimInfo>>>,
    sms_host: Arc<RwLock<Option<Arc<dyn OutboundSmsHost>>>>,
    lan_server: Mutex<Option<LanSyncServer>>,
    sip_delegate: Arc<SipDelegateBridgeTransport>,
    sip_host: Mutex<Option<Arc<dyn SipDelegateHost>>>,
    sip_status_override: Mutex<Option<(bool, Option<String>)>>,
    runtime: tokio::runtime::Runtime,
}

#[uniffi::export]
impl VelaEngine {
    #[uniffi::constructor]
    pub fn open(db_path: String) -> Result<Arc<Self>, VelaError> {
        let store = MessageStore::open(Path::new(&db_path))?;
        Self::from_store(Arc::new(store))
    }

    #[uniffi::constructor]
    pub fn open_in_memory() -> Result<Arc<Self>, VelaError> {
        let store = MessageStore::open_in_memory()?;
        Self::from_store(Arc::new(store))
    }

    // ========================================================================
    // Inbound SMS/MMS/RCS Pipeline
    // ========================================================================

    pub fn ingest_incoming_message(
        &self,
        input: IncomingMessageInput,
    ) -> Result<IngestResult, VelaError> {
        let norm_sender = normalize_address(&input.sender_address);
        if norm_sender.is_empty() {
            return Err(VelaError::msg("sender_address must not be empty"));
        }

        let conv_id = resolve_conversation_id(
            input.conversation_id.as_deref(),
            input.android_thread_id,
            &norm_sender,
        );
        let transport = parse_transport(&input.transport);
        let message_id = Uuid::new_v4().to_string();

        // Check existing conversation for manual category override.
        let existing_conv = self.store.get_conversation(&conv_id)?;
        let manual_override = existing_conv
            .as_ref()
            .filter(|c| c.category_manual_override)
            .map(|c| c.category);

        // 1. Spam evaluation (whitelist always overrides).
        let verdict = {
            let engine = self
                .spam_engine
                .lock()
                .map_err(|_| VelaError::msg("spam engine mutex poisoned"))?;
            let threshold = *self
                .spam_threshold
                .lock()
                .map_err(|_| VelaError::msg("spam threshold mutex poisoned"))?;
            engine.evaluate(&norm_sender, &input.body, threshold)
        };

        // 2. On-device intelligence analysis (tapback, OTP, Passbook, categorization).
        let otp_hours = input
            .otp_retention_hours
            .unwrap_or(DEFAULT_OTP_RETENTION_HOURS);
        let analysis = analyze_incoming_message(
            &message_id,
            &conv_id,
            &norm_sender,
            &input.body,
            input.received_at_ms,
            input.is_known_contact,
            manual_override,
            otp_hours,
        );

        let effective_category = if let Some(cat) = manual_override {
            cat
        } else if verdict.is_spam {
            InboxCategory::Spam
        } else {
            analysis.category
        };

        // 3. Ensure conversation exists before message insert (FK constraint).
        let is_rcs = matches!(
            transport,
            MessageTransport::RcsIms | MessageTransport::RcsMlsPeer
        );
        match existing_conv {
            None => {
                let conv = Conversation {
                    id: conv_id.clone(),
                    android_thread_id: input.android_thread_id,
                    participants: vec![norm_sender.clone()],
                    display_name: input.display_name.clone(),
                    is_group: input.recipient_addresses.len() > 1,
                    category: effective_category,
                    category_manual_override: false,
                    folder_ids: Vec::new(),
                    contact_tag: None,
                    is_pinned: false,
                    pin_order: None,
                    is_archived: false,
                    is_muted: false,
                    mute_until_ms: None,
                    is_vault_locked: false,
                    unread_count: 0,
                    last_message_id: None,
                    last_message_preview: String::new(),
                    last_message_at_ms: input.sent_at_ms,
                    last_sim_slot: input.sim_slot,
                    last_transport: transport,
                    rcs_capable: is_rcs,
                    rcs_group_id: None,
                    draft_text: None,
                    deleted_at_ms: None,
                };
                self.store.upsert_conversation(&conv)?;
            }
            Some(mut conv) => {
                let mut changed = false;
                if !conv.category_manual_override && conv.category != effective_category {
                    conv.category = effective_category;
                    changed = true;
                }
                if conv.display_name.is_none() && input.display_name.is_some() {
                    conv.display_name = input.display_name.clone();
                    changed = true;
                }
                if conv.android_thread_id.is_none() && input.android_thread_id.is_some() {
                    conv.android_thread_id = input.android_thread_id;
                    changed = true;
                }
                if is_rcs && !conv.rcs_capable {
                    conv.rcs_capable = true;
                    changed = true;
                }
                if changed {
                    self.store.upsert_conversation(&conv)?;
                }
            }
        }

        // 4. If iOS SMS tapback matches a prior message in this thread, apply reaction.
        let mut tapback_applied_to_message_id: Option<String> = None;
        if let Some(ref tb) = analysis.tapback {
            let recent = self.store.list_messages_paged(&conv_id, 100, 0, true, false)?;
            let candidates: Vec<(String, String)> =
                recent.into_iter().map(|m| (m.id, m.body)).collect();
            if let Some(target_id) = match_tapback_target(&tb.quoted_text, &candidates) {
                match tb.action {
                    TapbackAction::Add => {
                        self.store.add_reaction(&Reaction {
                            id: Uuid::new_v4().to_string(),
                            message_id: target_id.clone(),
                            emoji: tb.emoji.clone(),
                            sender: norm_sender.clone(),
                            source: tb.source,
                            created_at_ms: input.sent_at_ms,
                        })?;
                    }
                    TapbackAction::Remove => {
                        self.store.remove_reaction_by_key(
                            &target_id,
                            &norm_sender,
                            &tb.emoji,
                        )?;
                    }
                }
                tapback_applied_to_message_id = Some(target_id);
            }
        }

        // 5. Insert message idempotently preserving BOTH sent_at_ms and received_at_ms.
        let dedup_key = compute_dedup_key(
            input.android_msg_id,
            &norm_sender,
            input.sent_at_ms,
            MessageDirection::Incoming,
            &input.body,
        );
        let attachments = input
            .attachments
            .into_iter()
            .map(|a| attachment_from_ffi(a, &message_id))
            .collect();

        let msg = Message {
            id: message_id.clone(),
            conversation_id: conv_id.clone(),
            android_msg_id: input.android_msg_id,
            rcs_message_id: input.rcs_message_id,
            sender_address: norm_sender,
            recipient_addresses: input.recipient_addresses,
            body: input.body,
            direction: MessageDirection::Incoming,
            status: MessageStatus::Delivered,
            transport,
            timestamps: TimestampInfo::new(input.sent_at_ms, input.received_at_ms),
            sim_subscription_id: input.sim_subscription_id,
            sim_slot: input.sim_slot,
            is_read: false,
            is_starred: false,
            is_vault_encrypted: false,
            edited_at_ms: None,
            reply_to_message_id: input.reply_to_message_id,
            deleted_at_ms: None,
            dedup_key,
            attachments,
            reactions: Vec::new(),
            error_message: None,
        };

        let (saved_msg, was_new) = self.store.insert_message(&msg)?;

        // 6. Persist OTP, Passbook cards, and indexed entities (only if new and NOT spam).
        let mut otp_code = None;
        let mut otp_service = None;
        let mut otp_auto_delete_at_ms = None;
        let mut passbook_cards_count = 0u32;

        if was_new && !verdict.is_spam {
            let conv_title = self
                .store
                .get_conversation(&conv_id)?
                .and_then(|c| c.display_name.or_else(|| c.contact_tag).or_else(|| c.participants.first().cloned()))
                .unwrap_or_else(|| saved_msg.sender_address.clone());
            let entities = extract_indexed_entities(
                &saved_msg.id,
                &conv_id,
                &conv_title,
                &saved_msg.body,
                &saved_msg.attachments,
                saved_msg.timestamps.sent_at_ms,
            );
            if !entities.is_empty() {
                self.store.upsert_indexed_entities(&saved_msg.id, &entities)?;
            }
            if let Some(ref otp) = analysis.otp {
                self.store.upsert_otp_record(otp)?;
                otp_code = Some(otp.code.clone());
                otp_service = otp.service_name.clone();
                otp_auto_delete_at_ms = otp.auto_delete_at_ms;
            }
            for card in &analysis.passbook_cards {
                self.store.upsert_passbook_card(card)?;
            }
            passbook_cards_count = analysis.passbook_cards.len() as u32;
        }

        // 7. Broadcast live event to LAN Sync Web Companion if running.
        if was_new {
            self.broadcast_lan_event(LanEvent::NewMessage {
                message: saved_msg.clone(),
            });
        }

        Ok(IngestResult {
            message_id: saved_msg.id,
            conversation_id: conv_id,
            was_new,
            category: effective_category.as_str().to_string(),
            is_spam: verdict.is_spam,
            spam_reason: verdict.reason,
            matched_rule_name: verdict.matched_rule_name,
            otp_code,
            otp_service,
            otp_auto_delete_at_ms,
            passbook_cards_count,
            tapback_applied_to_message_id,
        })
    }

    pub fn batch_import_messages(&self, inputs_json: String) -> Result<ImportStatsFfi, VelaError> {
        let items: Vec<BatchImportItem> = serde_json::from_str(&inputs_json)?;
        if items.is_empty() {
            return Ok(ImportStatsFfi {
                total: 0,
                inserted: 0,
                deduplicated: 0,
                conversations_touched: 0,
            });
        }

        let mut known_convs: HashSet<String> = self
            .store
            .list_all_conversations()?
            .into_iter()
            .map(|c| c.id)
            .collect();

        let mut messages = Vec::with_capacity(items.len());
        for item in items {
            let norm_sender = normalize_address(&item.sender_address);
            let direction = parse_direction(item.direction.as_deref().unwrap_or("incoming"));
            let peer_for_thread = if direction == MessageDirection::Outgoing {
                item.recipient_addresses
                    .first()
                    .map(|r| normalize_address(r))
                    .filter(|r| !r.is_empty())
                    .unwrap_or_else(|| norm_sender.clone())
            } else {
                norm_sender.clone()
            };
            let conv_id = resolve_conversation_id(
                item.conversation_id.as_deref(),
                item.android_thread_id,
                &peer_for_thread,
            );
            let transport = parse_transport(item.transport.as_deref().unwrap_or("sms"));
            let received_at_ms = item.received_at_ms.unwrap_or(item.sent_at_ms);

            if known_convs.insert(conv_id.clone()) {
                let conv = Conversation {
                    id: conv_id.clone(),
                    android_thread_id: item.android_thread_id,
                    participants: if direction == MessageDirection::Outgoing
                        && !item.recipient_addresses.is_empty()
                    {
                        item.recipient_addresses
                            .iter()
                            .map(|r| normalize_address(r))
                            .collect()
                    } else {
                        vec![norm_sender.clone()]
                    },
                    display_name: item.display_name,
                    is_group: item.recipient_addresses.len() > 1,
                    category: InboxCategory::Personal,
                    category_manual_override: false,
                    folder_ids: Vec::new(),
                    contact_tag: None,
                    is_pinned: false,
                    pin_order: None,
                    is_archived: false,
                    is_muted: false,
                    mute_until_ms: None,
                    is_vault_locked: false,
                    unread_count: 0,
                    last_message_id: None,
                    last_message_preview: String::new(),
                    last_message_at_ms: item.sent_at_ms,
                    last_sim_slot: item.sim_slot,
                    last_transport: transport,
                    rcs_capable: matches!(
                        transport,
                        MessageTransport::RcsIms | MessageTransport::RcsMlsPeer
                    ),
                    rcs_group_id: None,
                    draft_text: None,
                    deleted_at_ms: None,
                };
                self.store.upsert_conversation(&conv)?;
            }

            let message_id = Uuid::new_v4().to_string();
            let dedup_key = compute_dedup_key(
                item.android_msg_id,
                &norm_sender,
                item.sent_at_ms,
                direction,
                &item.body,
            );
            let default_status = if direction == MessageDirection::Outgoing {
                MessageStatus::Sent
            } else {
                MessageStatus::Delivered
            };
            let status = item
                .status
                .as_deref()
                .map(parse_status)
                .unwrap_or(default_status);
            let is_read = item
                .is_read
                .unwrap_or(direction == MessageDirection::Outgoing);
            let attachments = item
                .attachments
                .into_iter()
                .map(|a| attachment_from_ffi(a, &message_id))
                .collect();

            messages.push(Message {
                id: message_id,
                conversation_id: conv_id,
                android_msg_id: item.android_msg_id,
                rcs_message_id: item.rcs_message_id,
                sender_address: norm_sender,
                recipient_addresses: item.recipient_addresses,
                body: item.body,
                direction,
                status,
                transport,
                timestamps: TimestampInfo::new(item.sent_at_ms, received_at_ms),
                sim_subscription_id: item.sim_subscription_id,
                sim_slot: item.sim_slot,
                is_read,
                is_starred: item.is_starred.unwrap_or(false),
                is_vault_encrypted: false,
                edited_at_ms: None,
                reply_to_message_id: item.reply_to_message_id,
                deleted_at_ms: None,
                dedup_key,
                attachments,
                reactions: Vec::new(),
                error_message: None,
            });
        }

        let stats = self.store.batch_import_messages(&messages)?;
        Ok(ImportStatsFfi {
            total: stats.total as u64,
            inserted: stats.inserted as u64,
            deduplicated: stats.deduplicated as u64,
            conversations_touched: stats.conversations_touched as u64,
        })
    }

    // ========================================================================
    // Outbound Pipeline
    // ========================================================================

    pub fn prepare_outgoing_message(
        &self,
        input: OutgoingMessageInput,
    ) -> Result<MessageFfi, VelaError> {
        let transport = parse_transport(&input.transport);
        let ts = input.now_ms.unwrap_or_else(now_ms);
        let status = if input.undo_delay_secs > 0 {
            MessageStatus::PendingDelay
        } else {
            MessageStatus::Sending
        };

        if self.store.get_conversation(&input.conversation_id)?.is_none() {
            let participants: Vec<String> = input
                .recipient_addresses
                .iter()
                .map(|r| normalize_address(r))
                .filter(|r| !r.is_empty())
                .collect();
            let conv = Conversation {
                id: input.conversation_id.clone(),
                android_thread_id: None,
                participants,
                display_name: None,
                is_group: input.recipient_addresses.len() > 1,
                category: InboxCategory::Personal,
                category_manual_override: false,
                folder_ids: Vec::new(),
                contact_tag: None,
                is_pinned: false,
                pin_order: None,
                is_archived: false,
                is_muted: false,
                mute_until_ms: None,
                is_vault_locked: false,
                unread_count: 0,
                last_message_id: None,
                last_message_preview: String::new(),
                last_message_at_ms: ts,
                last_sim_slot: input.sim_slot,
                last_transport: transport,
                rcs_capable: matches!(
                    transport,
                    MessageTransport::RcsIms | MessageTransport::RcsMlsPeer
                ),
                rcs_group_id: None,
                draft_text: None,
                deleted_at_ms: None,
            };
            self.store.upsert_conversation(&conv)?;
        }

        let message_id = Uuid::new_v4().to_string();
        let attachments = input
            .attachments
            .into_iter()
            .map(|a| attachment_from_ffi(a, &message_id))
            .collect();
        let sender = input
            .sender_address
            .filter(|s| !s.trim().is_empty())
            .unwrap_or_else(|| "me".to_string());

        let msg = Message {
            id: message_id.clone(),
            conversation_id: input.conversation_id,
            android_msg_id: None,
            rcs_message_id: None,
            sender_address: sender,
            recipient_addresses: input.recipient_addresses,
            body: input.body,
            direction: MessageDirection::Outgoing,
            status,
            transport,
            timestamps: TimestampInfo::now(ts),
            sim_subscription_id: input.sim_subscription_id,
            sim_slot: input.sim_slot,
            is_read: true,
            is_starred: false,
            is_vault_encrypted: false,
            edited_at_ms: None,
            reply_to_message_id: input.reply_to_message_id,
            deleted_at_ms: None,
            dedup_key: format!("out:{message_id}"),
            attachments,
            reactions: Vec::new(),
            error_message: None,
        };

        let (saved, _) = self.store.insert_message(&msg)?;
        let conv_title = self
            .store
            .get_conversation(&saved.conversation_id)?
            .and_then(|c| {
                c.display_name
                    .or(c.contact_tag)
                    .or_else(|| c.participants.first().cloned())
            })
            .unwrap_or_else(|| saved.sender_address.clone());
        let entities = extract_indexed_entities(
            &saved.id,
            &saved.conversation_id,
            &conv_title,
            &saved.body,
            &saved.attachments,
            saved.timestamps.sent_at_ms,
        );
        if !entities.is_empty() {
            self.store.upsert_indexed_entities(&saved.id, &entities)?;
        }
        self.broadcast_lan_event(LanEvent::NewMessage {
            message: saved.clone(),
        });
        Ok(message_to_ffi(saved))
    }

    pub fn cancel_pending_message(&self, message_id: String) -> Result<(), VelaError> {
        let msg = self
            .store
            .get_message(&message_id)?
            .ok_or_else(|| VelaError::msg(format!("message not found: {message_id}")))?;
        if msg.status != MessageStatus::PendingDelay {
            return Err(VelaError::msg(format!(
                "message {message_id} cannot be cancelled (status is {})",
                status_to_str(msg.status)
            )));
        }
        self.store.update_message_status(
            &message_id,
            MessageStatus::Failed,
            Some("Cancelled during undo-send window"),
        )?;
        self.store.soft_delete_message(&message_id, now_ms())?;
        self.broadcast_lan_event(LanEvent::MessageStatusChanged {
            conversation_id: msg.conversation_id,
            message_id,
            status: MessageStatus::Failed,
        });
        Ok(())
    }

    pub fn update_message_status(
        &self,
        message_id: String,
        status: String,
        error_message: Option<String>,
    ) -> Result<(), VelaError> {
        let parsed = parse_status(&status);
        let msg = self.store.get_message(&message_id)?;
        self.store
            .update_message_status(&message_id, parsed, error_message.as_deref())?;
        if let Some(m) = msg {
            self.broadcast_lan_event(LanEvent::MessageStatusChanged {
                conversation_id: m.conversation_id,
                message_id,
                status: parsed,
            });
        }
        Ok(())
    }

    pub fn edit_message(
        &self,
        message_id: String,
        new_body: String,
        edited_at_ms: i64,
    ) -> Result<(), VelaError> {
        self.store
            .edit_message_body(&message_id, &new_body, edited_at_ms)?;
        Ok(())
    }

    pub fn toggle_message_star(&self, message_id: String, starred: bool) -> Result<(), VelaError> {
        self.store.set_message_starred(&message_id, starred)?;
        Ok(())
    }

    pub fn add_reaction(
        &self,
        message_id: String,
        emoji: String,
        sender: String,
        source: String,
    ) -> Result<(), VelaError> {
        let rx = Reaction {
            id: Uuid::new_v4().to_string(),
            message_id,
            emoji,
            sender: normalize_address(&sender),
            source: parse_reaction_source(&source),
            created_at_ms: now_ms(),
        };
        self.store.add_reaction(&rx)?;
        Ok(())
    }

    // ========================================================================
    // Conversations, Folders, Pins, Tags, Trash
    // ========================================================================

    #[allow(clippy::too_many_arguments)]
    pub fn list_conversations(
        &self,
        category: Option<String>,
        folder_id: Option<String>,
        include_archived: bool,
        include_spam: bool,
        include_trash: bool,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<ConversationFfi>, VelaError> {
        let cat = category.as_deref().map(InboxCategory::from_str_lossy);
        let filter = ConversationFilter {
            category: cat,
            folder_id,
            is_archived: if include_archived { None } else { Some(false) },
            is_vault_locked: None,
            include_spam: include_spam || cat == Some(InboxCategory::Spam),
            include_trash,
            only_trash: false,
            limit,
            offset,
        };
        Ok(self
            .store
            .list_conversations(&filter)?
            .into_iter()
            .map(conversation_to_ffi)
            .collect())
    }

    pub fn get_messages(
        &self,
        conversation_id: String,
        limit: u32,
        offset: u32,
    ) -> Result<Vec<MessageFfi>, VelaError> {
        Ok(self
            .store
            .list_messages(&conversation_id, limit, offset, false)?
            .into_iter()
            .map(message_to_ffi)
            .collect())
    }

    pub fn set_conversation_pinned(
        &self,
        conversation_id: String,
        pinned: bool,
    ) -> Result<(), VelaError> {
        self.store.set_pinned(&conversation_id, pinned)?;
        self.emit_conversation_updated(&conversation_id);
        Ok(())
    }

    pub fn set_conversation_category(
        &self,
        conversation_id: String,
        category: String,
    ) -> Result<(), VelaError> {
        let cat = InboxCategory::from_str_lossy(&category);
        self.store.set_category(&conversation_id, cat, true)?;
        self.emit_conversation_updated(&conversation_id);
        Ok(())
    }

    pub fn set_conversation_archived(
        &self,
        conversation_id: String,
        archived: bool,
    ) -> Result<(), VelaError> {
        self.store.set_archived(&conversation_id, archived)?;
        self.emit_conversation_updated(&conversation_id);
        Ok(())
    }

    pub fn set_conversation_muted(
        &self,
        conversation_id: String,
        muted: bool,
        mute_until_ms: Option<i64>,
    ) -> Result<(), VelaError> {
        self.store
            .set_muted(&conversation_id, muted, mute_until_ms)?;
        self.emit_conversation_updated(&conversation_id);
        Ok(())
    }

    pub fn set_draft(&self, conversation_id: String, draft: Option<String>) -> Result<(), VelaError> {
        self.store.set_draft(&conversation_id, draft.as_deref())?;
        Ok(())
    }

    pub fn mark_conversation_read(&self, conversation_id: String) -> Result<(), VelaError> {
        self.store.mark_conversation_read(&conversation_id)?;
        self.emit_conversation_updated(&conversation_id);
        Ok(())
    }

    pub fn mark_conversation_unread(&self, conversation_id: String) -> Result<(), VelaError> {
        self.store.mark_conversation_unread(&conversation_id)?;
        self.emit_conversation_updated(&conversation_id);
        Ok(())
    }

    pub fn create_folder(
        &self,
        name: String,
        color_argb: i64,
        icon_name: Option<String>,
    ) -> Result<FolderFfi, VelaError> {
        let existing = self.store.list_folders()?;
        let sort_order = existing.iter().map(|f| f.sort_order).max().unwrap_or(-1) + 1;
        let folder = CustomFolder {
            id: Uuid::new_v4().to_string(),
            name,
            color_argb,
            icon_name,
            sort_order,
            created_at_ms: now_ms(),
        };
        self.store.upsert_folder(&folder)?;
        Ok(folder_to_ffi(folder))
    }

    pub fn list_folders(&self) -> Result<Vec<FolderFfi>, VelaError> {
        Ok(self
            .store
            .list_folders()?
            .into_iter()
            .map(folder_to_ffi)
            .collect())
    }

    pub fn delete_folder(&self, folder_id: String) -> Result<(), VelaError> {
        self.store.delete_folder(&folder_id)?;
        Ok(())
    }

    pub fn assign_folder(
        &self,
        conversation_id: String,
        folder_id: String,
    ) -> Result<(), VelaError> {
        self.store
            .assign_conversation_folder(&conversation_id, &folder_id)?;
        self.emit_conversation_updated(&conversation_id);
        Ok(())
    }

    pub fn unassign_folder(
        &self,
        conversation_id: String,
        folder_id: String,
    ) -> Result<(), VelaError> {
        self.store
            .unassign_conversation_folder(&conversation_id, &folder_id)?;
        self.emit_conversation_updated(&conversation_id);
        Ok(())
    }

    pub fn set_contact_tag(
        &self,
        address: String,
        label: String,
        note: Option<String>,
        color_argb: Option<i64>,
    ) -> Result<(), VelaError> {
        let tag = ContactTag {
            normalized_address: normalize_address(&address),
            label,
            note,
            color_argb,
            updated_at_ms: now_ms(),
        };
        self.store.upsert_contact_tag(&tag)?;
        Ok(())
    }

    pub fn list_contact_tags(&self) -> Result<Vec<ContactTagFfi>, VelaError> {
        Ok(self
            .store
            .list_contact_tags()?
            .into_iter()
            .map(contact_tag_to_ffi)
            .collect())
    }

    pub fn remove_contact_tag(&self, address: String) -> Result<(), VelaError> {
        self.store.delete_contact_tag(&address)?;
        Ok(())
    }

    pub fn soft_delete_conversation(
        &self,
        conversation_id: String,
        now_ms: i64,
    ) -> Result<(), VelaError> {
        self.store
            .soft_delete_conversation(&conversation_id, now_ms)?;
        Ok(())
    }

    pub fn soft_delete_message(&self, message_id: String, now_ms: i64) -> Result<(), VelaError> {
        self.store.soft_delete_message(&message_id, now_ms)?;
        Ok(())
    }

    pub fn restore_conversation(&self, conversation_id: String) -> Result<(), VelaError> {
        self.store.restore_conversation(&conversation_id)?;
        self.emit_conversation_updated(&conversation_id);
        Ok(())
    }

    pub fn restore_message(&self, message_id: String) -> Result<(), VelaError> {
        self.store.restore_message(&message_id)?;
        Ok(())
    }

    pub fn purge_expired_trash(
        &self,
        now_ms: i64,
        retention_days: u32,
    ) -> Result<u32, VelaError> {
        let retention_ms = if retention_days == 0 {
            DEFAULT_TRASH_RETENTION_MS
        } else {
            (retention_days as i64).saturating_mul(MS_PER_DAY)
        };
        let stats = self.store.purge_expired_trash(now_ms, retention_ms)?;
        Ok((stats.conversations_deleted + stats.messages_deleted) as u32)
    }

    pub fn empty_trash(&self) -> Result<u32, VelaError> {
        let stats = self.store.empty_trash()?;
        Ok((stats.conversations_deleted + stats.messages_deleted) as u32)
    }

    // ========================================================================
    // Search (FTS5 Global & In-Thread)
    // ========================================================================

    pub fn search_messages(&self, query_json: String) -> Result<Vec<SearchHitFfi>, VelaError> {
        let input: SearchQueryInput = serde_json::from_str(&query_json)?;
        let query = input.into_domain();
        Ok(self
            .store
            .search_messages(&query)?
            .into_iter()
            .map(search_hit_to_ffi)
            .collect())
    }

    // ========================================================================
    // OTPs & Passbook
    // ========================================================================

    pub fn list_active_otps(&self, limit: u32) -> Result<Vec<OtpFfi>, VelaError> {
        let mut items = self.store.list_active_otps(now_ms())?;
        if limit > 0 {
            items.truncate(limit as usize);
        }
        Ok(items.into_iter().map(otp_to_ffi).collect())
    }

    pub fn mark_otp_copied(&self, otp_id: String) -> Result<(), VelaError> {
        self.store.mark_otp_copied(&otp_id)?;
        Ok(())
    }

    pub fn delete_expired_otps(&self, now_ms: i64) -> Result<u32, VelaError> {
        Ok(self.store.delete_expired_otps(now_ms)?)
    }

    pub fn list_passbook_cards(
        &self,
        kind: Option<String>,
        limit: u32,
    ) -> Result<Vec<PassbookCardFfi>, VelaError> {
        let parsed_kind = kind.as_deref().map(parse_passbook_kind).transpose()?;
        let mut items = self.store.list_passbook_cards(parsed_kind, false)?;
        if limit > 0 {
            items.truncate(limit as usize);
        }
        items
            .into_iter()
            .map(passbook_card_to_ffi)
            .collect::<Result<Vec<_>, _>>()
    }

    pub fn dismiss_passbook_card(&self, card_id: String) -> Result<(), VelaError> {
        self.store.dismiss_passbook_card(&card_id, true)?;
        Ok(())
    }

    pub fn get_monthly_spend_json(&self, year: i32, month: u32) -> Result<String, VelaError> {
        let summary = self.store.monthly_spend_summary(year, month)?;
        Ok(serde_json::to_string_pretty(&summary)?)
    }

    // ========================================================================
    // Spam Quarantine & Rules
    // ========================================================================

    pub fn list_spam_rules_json(&self) -> Result<String, VelaError> {
        let rules = self.store.list_spam_rules(false)?;
        Ok(serde_json::to_string_pretty(&rules)?)
    }

    pub fn upsert_spam_rule_json(&self, rule_json: String) -> Result<(), VelaError> {
        let rule: SpamRule = serde_json::from_str(&rule_json)?;
        // Validate and compile in SpamEngine first so invalid regexes are rejected atomically.
        {
            let mut engine = self
                .spam_engine
                .lock()
                .map_err(|_| VelaError::msg("spam engine mutex poisoned"))?;
            engine.add_rule(rule.clone())?;
        }
        self.store.upsert_spam_rule(&rule)?;
        Ok(())
    }

    pub fn delete_spam_rule(&self, rule_id: String) -> Result<(), VelaError> {
        self.store.delete_spam_rule(&rule_id)?;
        let mut engine = self
            .spam_engine
            .lock()
            .map_err(|_| VelaError::msg("spam engine mutex poisoned"))?;
        engine.remove_rule(&rule_id);
        Ok(())
    }

    pub fn set_spam_preset_enabled(&self, pack: String, enabled: bool) -> Result<(), VelaError> {
        let parsed = parse_spam_preset(&pack)?;
        let setting_key = spam_preset_setting_key(parsed);
        self.store
            .set_setting(setting_key, if enabled { "1" } else { "0" })?;
        let mut engine = self
            .spam_engine
            .lock()
            .map_err(|_| VelaError::msg("spam engine mutex poisoned"))?;
        engine.set_preset_enabled(parsed, enabled);
        Ok(())
    }

    pub fn add_spam_whitelist(
        &self,
        address: String,
        reason: Option<String>,
    ) -> Result<(), VelaError> {
        let norm = normalize_address(&address);
        self.store
            .add_spam_whitelist(&norm, reason.as_deref(), now_ms())?;
        let mut engine = self
            .spam_engine
            .lock()
            .map_err(|_| VelaError::msg("spam engine mutex poisoned"))?;
        engine.add_whitelist(&norm);
        Ok(())
    }

    pub fn remove_spam_whitelist(&self, address: String) -> Result<(), VelaError> {
        let norm = normalize_address(&address);
        self.store.remove_spam_whitelist(&norm)?;
        let mut engine = self
            .spam_engine
            .lock()
            .map_err(|_| VelaError::msg("spam engine mutex poisoned"))?;
        engine.remove_whitelist(&norm);
        Ok(())
    }

    pub fn list_spam_whitelist(&self) -> Result<Vec<String>, VelaError> {
        Ok(self
            .store
            .list_spam_whitelist()?
            .into_iter()
            .map(|e| e.normalized_address)
            .collect())
    }

    pub fn mark_not_spam_and_whitelist(&self, conversation_id: String) -> Result<(), VelaError> {
        let conv = self
            .store
            .get_conversation(&conversation_id)?
            .ok_or_else(|| VelaError::msg(format!("conversation not found: {conversation_id}")))?;
        let ts = now_ms();
        {
            let mut engine = self
                .spam_engine
                .lock()
                .map_err(|_| VelaError::msg("spam engine mutex poisoned"))?;
            for participant in &conv.participants {
                let norm = normalize_address(participant);
                if !norm.is_empty() {
                    self.store
                        .add_spam_whitelist(&norm, Some("Marked not spam"), ts)?;
                    engine.add_whitelist(&norm);
                }
            }
        }
        self.store
            .set_category(&conversation_id, InboxCategory::Personal, true)?;
        self.emit_conversation_updated(&conversation_id);
        Ok(())
    }

    pub fn export_spam_rules_json(&self) -> Result<String, VelaError> {
        let rules = self.store.list_spam_rules(false)?;
        Ok(spam_export_rules_json(&rules)?)
    }

    pub fn import_spam_rules_json(&self, json: String) -> Result<u32, VelaError> {
        let imported = msg_spam::import_rules_json(&json)?;
        let count = imported.len() as u32;
        {
            let mut engine = self
                .spam_engine
                .lock()
                .map_err(|_| VelaError::msg("spam engine mutex poisoned"))?;
            for rule in &imported {
                engine.add_rule(rule.clone())?;
            }
        }
        for rule in &imported {
            self.store.upsert_spam_rule(rule)?;
        }
        Ok(count)
    }

    pub fn set_spam_threshold(&self, threshold: u32) -> Result<(), VelaError> {
        self.store
            .set_setting(SETTING_SPAM_THRESHOLD, &threshold.to_string())?;
        let mut guard = self
            .spam_threshold
            .lock()
            .map_err(|_| VelaError::msg("spam threshold mutex poisoned"))?;
        *guard = threshold;
        Ok(())
    }

    // ========================================================================
    // Vault Crypto (Argon2id + ChaCha20-Poly1305)
    // ========================================================================

    pub fn is_vault_configured(&self) -> bool {
        self.store.is_vault_configured().unwrap_or(false)
    }

    pub fn is_vault_unlocked(&self) -> bool {
        self.store.is_vault_unlocked()
    }

    pub fn unlock_vault(&self, passphrase: String) -> Result<(), VelaError> {
        self.store.unlock_vault(&passphrase)?;
        Ok(())
    }

    pub fn lock_vault(&self) {
        self.store.lock_vault();
    }

    pub fn set_conversation_vault_locked(
        &self,
        conversation_id: String,
        locked: bool,
    ) -> Result<(), VelaError> {
        self.store.set_vault_locked(&conversation_id, locked)?;
        self.emit_conversation_updated(&conversation_id);
        Ok(())
    }

    // ========================================================================
    // Scheduling, Unread Reminders, Customization & Settings
    // ========================================================================

    pub fn schedule_message_json(&self, json: String) -> Result<String, VelaError> {
        let mut msg: ScheduledMessage = serde_json::from_str(&json)?;
        if msg.id.trim().is_empty() {
            msg.id = Uuid::new_v4().to_string();
        }
        self.store.upsert_scheduled_message(&msg)?;
        Ok(serde_json::to_string_pretty(&msg)?)
    }

    pub fn list_scheduled_json(&self) -> Result<String, VelaError> {
        let items = self.store.list_scheduled_messages(false)?;
        Ok(serde_json::to_string_pretty(&items)?)
    }

    pub fn delete_scheduled(&self, id: String) -> Result<(), VelaError> {
        self.store.delete_scheduled_message(&id)?;
        Ok(())
    }

    pub fn list_due_scheduled_json(&self, now_ms: i64) -> Result<String, VelaError> {
        let items = self.store.list_due_scheduled(now_ms)?;
        Ok(serde_json::to_string_pretty(&items)?)
    }

    pub fn mark_scheduled_sent(&self, id: String, sent_at_ms: i64) -> Result<(), VelaError> {
        self.store.mark_scheduled_sent(&id, sent_at_ms)?;
        Ok(())
    }

    pub fn get_thread_customization_json(
        &self,
        conversation_id: String,
    ) -> Result<String, VelaError> {
        let cust = self
            .store
            .get_thread_customization(&conversation_id)?
            .unwrap_or_else(|| ThreadCustomization::default_for(conversation_id));
        Ok(serde_json::to_string_pretty(&cust)?)
    }

    pub fn set_thread_customization_json(&self, json: String) -> Result<(), VelaError> {
        let cust: ThreadCustomization = serde_json::from_str(&json)?;
        self.store.upsert_thread_customization(&cust)?;
        Ok(())
    }

    pub fn list_conversations_needing_reminder(
        &self,
        now_ms: i64,
    ) -> Result<Vec<ReminderTargetFfi>, VelaError> {
        let convs = self.store.list_conversations(&ConversationFilter {
            is_archived: Some(false),
            include_spam: false,
            include_trash: false,
            only_trash: false,
            limit: 1000,
            offset: 0,
            ..Default::default()
        })?;

        let mut targets = Vec::new();
        for conv in convs {
            if conv.unread_count == 0 {
                continue;
            }
            if conv.is_muted && conv.mute_until_ms.map_or(true, |until| until > now_ms) {
                continue;
            }
            let Some(cust) = self.store.get_thread_customization(&conv.id)? else {
                continue;
            };
            let Some(mins) = cust.repeat_reminder_minutes.filter(|&m| m > 0) else {
                continue;
            };
            let interval_ms = (mins as i64).saturating_mul(60_000);
            if now_ms.saturating_sub(conv.last_message_at_ms) >= interval_ms {
                targets.push(ReminderTargetFfi {
                    conversation_id: conv.id,
                    display_name: conv.display_name,
                    unread_count: conv.unread_count,
                    repeat_reminder_minutes: mins,
                    repeat_reminder_max_count: cust.repeat_reminder_max_count,
                    last_message_at_ms: conv.last_message_at_ms,
                    last_message_preview: conv.last_message_preview,
                    is_vip: cust.is_vip,
                });
            }
        }
        Ok(targets)
    }

    pub fn set_setting(&self, key: String, value: String) -> Result<(), VelaError> {
        self.store.set_setting(&key, &value)?;
        Ok(())
    }

    pub fn get_setting(&self, key: String) -> Result<Option<String>, VelaError> {
        Ok(self.store.get_setting(&key)?)
    }

    pub fn list_settings_json(&self) -> Result<String, VelaError> {
        let map: std::collections::BTreeMap<String, String> =
            self.store.list_settings()?.into_iter().collect();
        Ok(serde_json::to_string_pretty(&map)?)
    }

    pub fn register_sims(&self, sims: Vec<SimInfoFfi>) -> Result<(), VelaError> {
        let mut guard = self
            .sims
            .write()
            .map_err(|_| VelaError::msg("sims lock poisoned"))?;
        *guard = sims
            .into_iter()
            .map(|s| SimInfo {
                subscription_id: s.subscription_id,
                slot_index: s.slot_index,
                display_name: s.display_name,
                carrier_name: s.carrier_name,
                color_argb: s.color_argb,
                phone_number: s.phone_number,
            })
            .collect();
        Ok(())
    }

    // ========================================================================
    // Backup & Export
    // ========================================================================

    pub fn create_encrypted_backup_file(
        &self,
        path: String,
        passphrase: String,
    ) -> Result<u64, VelaError> {
        let bytes = create_encrypted_backup(&self.store, &passphrase)?;
        std::fs::write(&path, &bytes)?;
        Ok(bytes.len() as u64)
    }

    pub fn restore_encrypted_backup_file(
        &self,
        path: String,
        passphrase: String,
    ) -> Result<String, VelaError> {
        let bytes = std::fs::read(&path)?;
        let stats = restore_encrypted_backup(&self.store, &bytes, &passphrase)?;
        self.reload_spam_engine()?;
        Ok(serde_json::to_string_pretty(&stats)?)
    }

    pub fn export_backup_to_file(
        &self,
        format: String,
        path: String,
        conversation_id: Option<String>,
    ) -> Result<u64, VelaError> {
        let content = match format.trim().to_ascii_lowercase().as_str() {
            "json" => export_json(&self.store)?,
            "xml" => export_sms_backup_restore_xml(&self.store)?,
            "csv" => export_csv(&self.store)?,
            "html" => export_html_transcript(&self.store, conversation_id.as_deref())?,
            other => {
                return Err(VelaError::msg(format!(
                    "unsupported export format '{other}'; expected json, xml, csv, or html"
                )));
            }
        };
        std::fs::write(&path, content.as_bytes())?;
        Ok(content.len() as u64)
    }

    // ========================================================================
    // LAN Sync Web Companion
    // ========================================================================

    pub fn set_outbound_sms_host(&self, host: Arc<dyn OutboundSmsHost>) -> Result<(), VelaError> {
        let mut guard = self
            .sms_host
            .write()
            .map_err(|_| VelaError::msg("sms_host lock poisoned"))?;
        *guard = Some(host);
        Ok(())
    }

    pub fn start_lan_sync(
        &self,
        bind_ip: String,
        port: u16,
    ) -> Result<LanSyncInfoFfi, VelaError> {
        let mut guard = self
            .lan_server
            .lock()
            .map_err(|_| VelaError::msg("lan_server mutex poisoned"))?;
        if let Some(existing) = guard.take() {
            self.runtime.block_on(existing.shutdown());
        }

        let backend = Arc::new(EngineLanBackend {
            store: Arc::clone(&self.store),
            sims: Arc::clone(&self.sims),
            sms_host: Arc::clone(&self.sms_host),
        });
        let config = LanSyncConfig {
            bind_addr: bind_ip,
            port,
            ..Default::default()
        };
        let server = self.runtime.block_on(LanSyncServer::start(config, backend))?;
        let info = lan_info_to_ffi(server.pairing_info());
        *guard = Some(server);
        Ok(info)
    }

    pub fn stop_lan_sync(&self) -> Result<(), VelaError> {
        let server = self
            .lan_server
            .lock()
            .map_err(|_| VelaError::msg("lan_server mutex poisoned"))?
            .take();
        if let Some(srv) = server {
            self.runtime.block_on(srv.shutdown());
        }
        Ok(())
    }

    pub fn get_lan_sync_info(&self) -> Option<LanSyncInfoFfi> {
        self.lan_server
            .lock()
            .ok()
            .and_then(|g| g.as_ref().map(|s| lan_info_to_ffi(s.pairing_info())))
    }

    pub fn list_lan_sessions_json(&self) -> Result<String, VelaError> {
        let guard = self
            .lan_server
            .lock()
            .map_err(|_| VelaError::msg("lan_server mutex poisoned"))?;
        let sessions = guard
            .as_ref()
            .map(|s| s.list_paired_sessions())
            .unwrap_or_default();
        Ok(serde_json::to_string_pretty(&sessions)?)
    }

    pub fn revoke_lan_session(&self, session_id: String) -> Result<(), VelaError> {
        let guard = self
            .lan_server
            .lock()
            .map_err(|_| VelaError::msg("lan_server mutex poisoned"))?;
        if let Some(srv) = guard.as_ref() {
            srv.revoke_session(&session_id);
        }
        Ok(())
    }

    pub fn revoke_all_lan_sessions(&self) -> Result<(), VelaError> {
        let guard = self
            .lan_server
            .lock()
            .map_err(|_| VelaError::msg("lan_server mutex poisoned"))?;
        if let Some(srv) = guard.as_ref() {
            srv.revoke_all_sessions();
        }
        Ok(())
    }

    // ========================================================================
    // GSMA RCS UP 2.7/3.0 & Android 12+ SipDelegateManager Bridge
    // ========================================================================

    pub fn register_sip_delegate_host(
        &self,
        host: Arc<dyn SipDelegateHost>,
    ) -> Result<(), VelaError> {
        {
            let mut guard = self
                .sip_host
                .lock()
                .map_err(|_| VelaError::msg("sip_host mutex poisoned"))?;
            *guard = Some(Arc::clone(&host));
        }
        self.attach_sip_host_callback(&host);
        if let Ok(mut ov) = self.sip_status_override.lock() {
            *ov = Some((true, None));
        }
        Ok(())
    }

    pub fn set_android_sip_delegate_status(
        &self,
        available: bool,
        reason: Option<String>,
    ) -> Result<(), VelaError> {
        if available {
            let host_opt = self
                .sip_host
                .lock()
                .map_err(|_| VelaError::msg("sip_host mutex poisoned"))?
                .clone();
            if let Some(ref host) = host_opt {
                self.attach_sip_host_callback(host);
            }
        } else {
            self.sip_delegate.set_unavailable(
                reason
                    .clone()
                    .unwrap_or_else(|| "SipDelegate reported unavailable by Android".to_string()),
            );
        }
        let mut ov = self
            .sip_status_override
            .lock()
            .map_err(|_| VelaError::msg("sip_status_override mutex poisoned"))?;
        *ov = Some((available, reason));
        Ok(())
    }

    pub fn on_android_sip_message_received(&self, raw_sip: String) -> Result<(), VelaError> {
        self.sip_delegate.on_sip_message_received(&raw_sip)?;
        Ok(())
    }

    pub fn get_rcs_status(&self) -> RcsStatusFfi {
        if let Ok(ov) = self.sip_status_override.lock() {
            if let Some((available, ref reason)) = *ov {
                if !available {
                    return RcsStatusFfi {
                        status: "android_sip_delegate_unavailable".to_string(),
                        detail: reason
                            .clone()
                            .unwrap_or_else(|| "Android SipDelegate unavailable".to_string()),
                        is_available: false,
                    };
                }
                if available && !self.sip_delegate.is_available() {
                    return RcsStatusFfi {
                        status: "android_sip_delegate_active".to_string(),
                        detail: reason
                            .clone()
                            .unwrap_or_else(|| "Android SipDelegate active".to_string()),
                        is_available: true,
                    };
                }
            }
        }
        rcs_status_to_ffi(self.sip_delegate.status())
    }

    pub fn parse_acs_xml_json(&self, xml: String) -> Result<String, VelaError> {
        let cfg = parse_wap_provisioning_doc(&xml)?;
        Ok(serde_json::to_string_pretty(&cfg)?)
    }

    pub fn mls_create_participant(&self, identity: String) -> Result<String, VelaError> {
        let participant = MlsParticipant::generate(&identity)?;
        let snapshot_json = participant.export_snapshot_json()?;
        self.store
            .save_rcs_session(&mls_participant_key(&identity), &snapshot_json, now_ms())?;
        Ok(snapshot_json)
    }

    pub fn mls_export_key_package(&self, identity: String) -> Result<String, VelaError> {
        let participant = self.load_mls_participant(&identity)?;
        let kp_bytes = participant.generate_key_package()?;
        let updated_snap = participant.export_snapshot_json()?;
        self.store
            .save_rcs_session(&mls_participant_key(&identity), &updated_snap, now_ms())?;
        Ok(B64.encode(kp_bytes))
    }

    pub fn mls_create_group(
        &self,
        identity: String,
        group_id: String,
    ) -> Result<String, VelaError> {
        let participant = self.load_mls_participant(&identity)?;
        let mut group = participant.create_group(Some(group_id.as_bytes().to_vec()))?;
        let group_snap = group.export_snapshot_json()?;
        let participant_snap = participant.export_snapshot_json()?;
        let ts = now_ms();
        self.store
            .save_rcs_session(&mls_participant_key(&identity), &participant_snap, ts)?;
        self.store
            .save_rcs_session(&mls_group_key(&identity, &group_id), &group_snap, ts)?;
        Ok(group_snap)
    }

    pub fn mls_add_member(
        &self,
        identity: String,
        group_id: String,
        key_package_b64: String,
    ) -> Result<String, VelaError> {
        let kp_bytes = B64
            .decode(key_package_b64.trim().as_bytes())
            .map_err(|e| VelaError::msg(format!("invalid key_package base64: {e}")))?;
        let participant = self.load_mls_participant(&identity)?;
        let mut group = self.load_mls_group(&participant, &identity, &group_id)?;
        let commit_res = group.add_member(&kp_bytes)?;
        let ts = now_ms();
        self.store.save_rcs_session(
            &mls_group_key(&identity, &group_id),
            &group.export_snapshot_json()?,
            ts,
        )?;
        self.store.save_rcs_session(
            &mls_participant_key(&identity),
            &participant.export_snapshot_json()?,
            ts,
        )?;
        let out = serde_json::json!({
            "new_epoch": commit_res.new_epoch,
            "commit_b64": B64.encode(&commit_res.commit_bytes),
            "welcome_b64": commit_res.welcome_bytes.iter().map(|w| B64.encode(w)).collect::<Vec<_>>(),
        });
        Ok(serde_json::to_string_pretty(&out)?)
    }

    pub fn mls_join_from_welcome(
        &self,
        identity: String,
        group_id: String,
        welcome_b64: String,
    ) -> Result<String, VelaError> {
        let welcome_bytes = B64
            .decode(welcome_b64.trim().as_bytes())
            .map_err(|e| VelaError::msg(format!("invalid welcome base64: {e}")))?;
        let participant = self.load_mls_participant(&identity)?;
        let mut group = participant.join_from_welcome(&welcome_bytes)?;
        let group_snap = group.export_snapshot_json()?;
        let ts = now_ms();
        self.store
            .save_rcs_session(&mls_group_key(&identity, &group_id), &group_snap, ts)?;
        self.store.save_rcs_session(
            &mls_participant_key(&identity),
            &participant.export_snapshot_json()?,
            ts,
        )?;
        Ok(group_snap)
    }

    pub fn mls_encrypt_text(
        &self,
        identity: String,
        group_id: String,
        text: String,
    ) -> Result<String, VelaError> {
        let participant = self.load_mls_participant(&identity)?;
        let mut group = self.load_mls_group(&participant, &identity, &group_id)?;
        let cpim = CpimMessage::plain_text(&identity, &group_id, &text);
        let envelope = group.encrypt_cpim(&cpim)?;
        let ts = now_ms();
        self.store.save_rcs_session(
            &mls_group_key(&identity, &group_id),
            &group.export_snapshot_json()?,
            ts,
        )?;
        self.store.save_rcs_session(
            &mls_participant_key(&identity),
            &participant.export_snapshot_json()?,
            ts,
        )?;
        Ok(envelope.to_json()?)
    }

    pub fn mls_decrypt_text(
        &self,
        identity: String,
        group_id: String,
        envelope_json: String,
    ) -> Result<String, VelaError> {
        let envelope = MlsCiphertextEnvelope::from_json(&envelope_json)?;
        let participant = self.load_mls_participant(&identity)?;
        let mut group = self.load_mls_group(&participant, &identity, &group_id)?;
        let (cpim, _sender) = group.decrypt_cpim(&envelope)?;
        let ts = now_ms();
        self.store.save_rcs_session(
            &mls_group_key(&identity, &group_id),
            &group.export_snapshot_json()?,
            ts,
        )?;
        self.store.save_rcs_session(
            &mls_participant_key(&identity),
            &participant.export_snapshot_json()?,
            ts,
        )?;
        Ok(cpim.body_text()?.to_string())
    }

    // ========================================================================
    // Internal Entity Indexing (Folders, Files, Addresses, Links, Codes)
    // ========================================================================

    pub fn list_index_buckets(&self) -> Result<Vec<IndexBucketFfi>, VelaError> {
        let summaries: Vec<IndexBucketSummary> = self.store.list_index_bucket_counts()?;
        Ok(summaries
            .into_iter()
            .map(|b| IndexBucketFfi {
                kind: b.kind.as_str().to_string(),
                count: b.count,
            })
            .collect())
    }

    pub fn query_indexed_entities(
        &self,
        kind: Option<String>,
        query: String,
        limit: u32,
    ) -> Result<Vec<IndexedEntityFfi>, VelaError> {
        let parsed_kind = kind.as_deref().and_then(IndexedEntityKind::from_str_lossy);
        let entities: Vec<IndexedEntity> =
            self.store.query_indexed_entities(parsed_kind, &query, limit)?;
        Ok(entities
            .into_iter()
            .map(|e| IndexedEntityFfi {
                id: e.id,
                message_id: e.message_id,
                conversation_id: e.conversation_id,
                conversation_title: e.conversation_title,
                kind: e.kind.as_str().to_string(),
                value: e.value,
                display_label: e.display_label,
                context_snippet: e.context_snippet,
                timestamp_ms: e.timestamp_ms,
                score: e.score,
            })
            .collect())
    }

    pub fn rebuild_entity_index(&self) -> Result<u32, VelaError> {
        let convs = self.store.list_all_conversations()?;
        let mut titles = std::collections::HashMap::new();
        for c in convs {
            let t = c
                .display_name
                .or(c.contact_tag)
                .or_else(|| c.participants.first().cloned())
                .unwrap_or_else(|| "Conversation".to_string());
            titles.insert(c.id, t);
        }
        let messages = self.store.list_all_messages()?;
        let mut total = 0u32;
        for m in messages {
            if m.is_vault_encrypted || m.deleted_at_ms.is_some() {
                continue;
            }
            let title = titles
                .get(&m.conversation_id)
                .cloned()
                .unwrap_or_else(|| m.sender_address.clone());
            let entities = extract_indexed_entities(
                &m.id,
                &m.conversation_id,
                &title,
                &m.body,
                &m.attachments,
                m.timestamps.sent_at_ms,
            );
            total += entities.len() as u32;
            self.store.upsert_indexed_entities(&m.id, &entities)?;
        }
        Ok(total)
    }
}

// ============================================================================
// Private VelaEngine Helpers
// ============================================================================

impl VelaEngine {
    fn from_store(store: Arc<MessageStore>) -> Result<Arc<Self>, VelaError> {
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()
            .map_err(|e| VelaError::msg(format!("failed to create tokio runtime: {e}")))?;

        let (spam_engine, spam_threshold) = build_spam_engine_from_store(&store)?;
        let sip_delegate = Arc::new(SipDelegateBridgeTransport::new(
            "sip:local@ims",
            "ims.local",
        ));

        Ok(Arc::new(Self {
            store,
            spam_engine: Mutex::new(spam_engine),
            spam_threshold: Mutex::new(spam_threshold),
            sims: Arc::new(RwLock::new(Vec::new())),
            sms_host: Arc::new(RwLock::new(None)),
            lan_server: Mutex::new(None),
            sip_delegate,
            sip_host: Mutex::new(None),
            sip_status_override: Mutex::new(None),
            runtime,
        }))
    }

    fn reload_spam_engine(&self) -> Result<(), VelaError> {
        let (engine, threshold) = build_spam_engine_from_store(&self.store)?;
        *self
            .spam_engine
            .lock()
            .map_err(|_| VelaError::msg("spam engine mutex poisoned"))? = engine;
        *self
            .spam_threshold
            .lock()
            .map_err(|_| VelaError::msg("spam threshold mutex poisoned"))? = threshold;
        Ok(())
    }

    fn broadcast_lan_event(&self, event: LanEvent) {
        if let Ok(guard) = self.lan_server.lock() {
            if let Some(ref srv) = *guard {
                srv.broadcast_event(event);
            }
        }
    }

    fn emit_conversation_updated(&self, conversation_id: &str) {
        if let Ok(Some(conv)) = self.store.get_conversation(conversation_id) {
            self.broadcast_lan_event(LanEvent::ConversationUpdated { conversation: conv });
        }
    }

    fn attach_sip_host_callback(&self, host: &Arc<dyn SipDelegateHost>) {
        let host_clone = Arc::clone(host);
        self.sip_delegate.set_outbound_callback(Arc::new(move |raw_sip| {
            host_clone
                .send_outbound_sip(raw_sip, "tls".to_string())
                .map_err(|e| RcsError::Transport(e.to_string()))
        }));
    }

    fn load_mls_participant(&self, identity: &str) -> Result<MlsParticipant, VelaError> {
        let key = mls_participant_key(identity);
        let rec = self
            .store
            .load_rcs_session(&key)?
            .ok_or_else(|| VelaError::msg(format!("MLS participant not found: {identity}")))?;
        Ok(MlsParticipant::import_snapshot_json(&rec.state_json)?)
    }

    fn load_mls_group(
        &self,
        participant: &MlsParticipant,
        identity: &str,
        group_id: &str,
    ) -> Result<msg_rcs::MlsGroupSession, VelaError> {
        let key = mls_group_key(identity, group_id);
        let rec = self
            .store
            .load_rcs_session(&key)?
            .ok_or_else(|| {
                VelaError::msg(format!(
                    "MLS group '{group_id}' not found for participant '{identity}'"
                ))
            })?;
        Ok(participant.load_group_from_snapshot_json(&rec.state_json)?)
    }
}

// ============================================================================
// Pure Conversion & Parsing Helpers
// ============================================================================

fn now_ms() -> i64 {
    Utc::now().timestamp_millis()
}

fn mls_participant_key(identity: &str) -> String {
    format!("mls:participant:{identity}")
}

fn mls_group_key(identity: &str, group_id: &str) -> String {
    format!("mls:group:{identity}:{group_id}")
}

fn resolve_conversation_id(
    explicit: Option<&str>,
    android_thread_id: Option<i64>,
    norm_sender: &str,
) -> String {
    if let Some(id) = explicit.map(str::trim).filter(|s| !s.is_empty()) {
        return id.to_string();
    }
    if let Some(tid) = android_thread_id.filter(|&id| id > 0) {
        return format!("android_thread:{tid}");
    }
    format!("thread:{norm_sender}")
}

fn build_spam_engine_from_store(store: &MessageStore) -> Result<(SpamEngine, u32), VelaError> {
    let mut engine = SpamEngine::new();
    for rule in store.list_spam_rules(false)? {
        let _ = engine.add_rule(rule);
    }
    for entry in store.list_spam_whitelist()? {
        engine.add_whitelist(&entry.normalized_address);
    }
    for pack in [
        SpamPresetPack::PhishingUrls,
        SpamPresetPack::PromotionalBulk,
        SpamPresetPack::PoliticalSpam,
    ] {
        if store
            .get_setting(spam_preset_setting_key(pack))?
            .as_deref()
            == Some("1")
        {
            engine.set_preset_enabled(pack, true);
        }
    }
    let threshold = store
        .get_setting(SETTING_SPAM_THRESHOLD)?
        .and_then(|s| s.parse::<u32>().ok())
        .unwrap_or(DEFAULT_SPAM_THRESHOLD);
    Ok((engine, threshold))
}

fn spam_preset_setting_key(pack: SpamPresetPack) -> &'static str {
    match pack {
        SpamPresetPack::PhishingUrls => SETTING_SPAM_PRESET_PHISHING,
        SpamPresetPack::PromotionalBulk => SETTING_SPAM_PRESET_PROMO,
        SpamPresetPack::PoliticalSpam => SETTING_SPAM_PRESET_POLITICAL,
    }
}

fn parse_spam_preset(s: &str) -> Result<SpamPresetPack, VelaError> {
    match s.trim().to_ascii_lowercase().as_str() {
        "phishing_urls" | "phishing" => Ok(SpamPresetPack::PhishingUrls),
        "promotional_bulk" | "promo" | "promotional" => Ok(SpamPresetPack::PromotionalBulk),
        "political_spam" | "political" => Ok(SpamPresetPack::PoliticalSpam),
        other => Err(VelaError::msg(format!("unknown spam preset pack: {other}"))),
    }
}

fn parse_direction(s: &str) -> MessageDirection {
    match s.trim().to_ascii_lowercase().as_str() {
        "outgoing" | "out" | "sent" => MessageDirection::Outgoing,
        _ => MessageDirection::Incoming,
    }
}

fn direction_to_str(d: MessageDirection) -> &'static str {
    match d {
        MessageDirection::Incoming => "incoming",
        MessageDirection::Outgoing => "outgoing",
    }
}

fn parse_status(s: &str) -> MessageStatus {
    match s.trim().to_ascii_lowercase().as_str() {
        "pending_delay" | "pending" => MessageStatus::PendingDelay,
        "scheduled" => MessageStatus::Scheduled,
        "sending" => MessageStatus::Sending,
        "sent" => MessageStatus::Sent,
        "delivered" => MessageStatus::Delivered,
        "displayed" | "read" => MessageStatus::Displayed,
        "failed" | "error" => MessageStatus::Failed,
        _ => MessageStatus::Sending,
    }
}

fn status_to_str(s: MessageStatus) -> &'static str {
    match s {
        MessageStatus::PendingDelay => "pending_delay",
        MessageStatus::Scheduled => "scheduled",
        MessageStatus::Sending => "sending",
        MessageStatus::Sent => "sent",
        MessageStatus::Delivered => "delivered",
        MessageStatus::Displayed => "displayed",
        MessageStatus::Failed => "failed",
    }
}

fn parse_transport(s: &str) -> MessageTransport {
    match s.trim().to_ascii_lowercase().as_str() {
        "mms" => MessageTransport::Mms,
        "rcs_ims" | "rcs" => MessageTransport::RcsIms,
        "rcs_mls_peer" | "mls" | "rcs_mls" => MessageTransport::RcsMlsPeer,
        _ => MessageTransport::Sms,
    }
}

fn transport_to_str(t: MessageTransport) -> &'static str {
    match t {
        MessageTransport::Sms => "sms",
        MessageTransport::Mms => "mms",
        MessageTransport::RcsIms => "rcs_ims",
        MessageTransport::RcsMlsPeer => "rcs_mls_peer",
    }
}

fn parse_reaction_source(s: &str) -> ReactionSource {
    match s.trim().to_ascii_lowercase().as_str() {
        "rcs_up27" | "rcs" => ReactionSource::RcsUp27,
        "ios_tapback" | "tapback" => ReactionSource::IosTapback,
        _ => ReactionSource::Local,
    }
}

fn reaction_source_to_str(s: ReactionSource) -> &'static str {
    match s {
        ReactionSource::RcsUp27 => "rcs_up27",
        ReactionSource::IosTapback => "ios_tapback",
        ReactionSource::Local => "local",
    }
}

fn parse_passbook_kind(s: &str) -> Result<PassbookKind, VelaError> {
    match s.trim().to_ascii_lowercase().as_str() {
        "bank_transaction" | "bank" | "transaction" => Ok(PassbookKind::BankTransaction),
        "bill_due" | "bill" => Ok(PassbookKind::BillDue),
        "package_delivery" | "package" | "delivery" => Ok(PassbookKind::PackageDelivery),
        "travel_booking" | "travel" => Ok(PassbookKind::TravelBooking),
        "appointment" => Ok(PassbookKind::Appointment),
        other => Err(VelaError::msg(format!("unknown passbook kind: {other}"))),
    }
}

fn passbook_kind_to_str(k: PassbookKind) -> &'static str {
    match k {
        PassbookKind::BankTransaction => "bank_transaction",
        PassbookKind::BillDue => "bill_due",
        PassbookKind::PackageDelivery => "package_delivery",
        PassbookKind::TravelBooking => "travel_booking",
        PassbookKind::Appointment => "appointment",
    }
}

fn attachment_from_ffi(a: AttachmentFfi, fallback_message_id: &str) -> Attachment {
    let message_id = if a.message_id.trim().is_empty() {
        fallback_message_id.to_string()
    } else {
        a.message_id
    };
    let id = if a.id.trim().is_empty() {
        Uuid::new_v4().to_string()
    } else {
        a.id
    };
    Attachment {
        id,
        message_id,
        mime_type: a.mime_type,
        file_name: a.file_name,
        local_uri: a.local_uri,
        byte_size: a.byte_size,
        thumbnail_uri: a.thumbnail_uri,
        width: a.width,
        height: a.height,
        duration_ms: a.duration_ms,
        is_encrypted: a.is_encrypted,
    }
}

fn attachment_to_ffi(a: Attachment) -> AttachmentFfi {
    AttachmentFfi {
        id: a.id,
        message_id: a.message_id,
        mime_type: a.mime_type,
        file_name: a.file_name,
        local_uri: a.local_uri,
        byte_size: a.byte_size,
        thumbnail_uri: a.thumbnail_uri,
        width: a.width,
        height: a.height,
        duration_ms: a.duration_ms,
        is_encrypted: a.is_encrypted,
    }
}

fn reaction_to_ffi(r: Reaction) -> ReactionFfi {
    ReactionFfi {
        id: r.id,
        message_id: r.message_id,
        emoji: r.emoji,
        sender: r.sender,
        source: reaction_source_to_str(r.source).to_string(),
        created_at_ms: r.created_at_ms,
    }
}

fn message_to_ffi(m: Message) -> MessageFfi {
    MessageFfi {
        id: m.id,
        conversation_id: m.conversation_id,
        android_msg_id: m.android_msg_id,
        rcs_message_id: m.rcs_message_id,
        sender_address: m.sender_address,
        recipient_addresses: m.recipient_addresses,
        body: m.body,
        direction: direction_to_str(m.direction).to_string(),
        status: status_to_str(m.status).to_string(),
        transport: transport_to_str(m.transport).to_string(),
        sent_at_ms: m.timestamps.sent_at_ms,
        received_at_ms: m.timestamps.received_at_ms,
        sim_subscription_id: m.sim_subscription_id,
        sim_slot: m.sim_slot,
        is_read: m.is_read,
        is_starred: m.is_starred,
        is_vault_encrypted: m.is_vault_encrypted,
        edited_at_ms: m.edited_at_ms,
        reply_to_message_id: m.reply_to_message_id,
        deleted_at_ms: m.deleted_at_ms,
        dedup_key: m.dedup_key,
        attachments: m.attachments.into_iter().map(attachment_to_ffi).collect(),
        reactions: m.reactions.into_iter().map(reaction_to_ffi).collect(),
        error_message: m.error_message,
    }
}

fn conversation_to_ffi(c: Conversation) -> ConversationFfi {
    ConversationFfi {
        id: c.id,
        android_thread_id: c.android_thread_id,
        participants: c.participants,
        display_name: c.display_name,
        is_group: c.is_group,
        category: c.category.as_str().to_string(),
        category_manual_override: c.category_manual_override,
        folder_ids: c.folder_ids,
        contact_tag: c.contact_tag,
        is_pinned: c.is_pinned,
        pin_order: c.pin_order,
        is_archived: c.is_archived,
        is_muted: c.is_muted,
        mute_until_ms: c.mute_until_ms,
        is_vault_locked: c.is_vault_locked,
        unread_count: c.unread_count,
        last_message_id: c.last_message_id,
        last_message_preview: c.last_message_preview,
        last_message_at_ms: c.last_message_at_ms,
        last_sim_slot: c.last_sim_slot,
        last_transport: transport_to_str(c.last_transport).to_string(),
        rcs_capable: c.rcs_capable,
        rcs_group_id: c.rcs_group_id,
        draft_text: c.draft_text,
        deleted_at_ms: c.deleted_at_ms,
    }
}

fn folder_to_ffi(f: CustomFolder) -> FolderFfi {
    FolderFfi {
        id: f.id,
        name: f.name,
        color_argb: f.color_argb,
        icon_name: f.icon_name,
        sort_order: f.sort_order,
        created_at_ms: f.created_at_ms,
    }
}

fn contact_tag_to_ffi(t: ContactTag) -> ContactTagFfi {
    ContactTagFfi {
        normalized_address: t.normalized_address,
        label: t.label,
        note: t.note,
        color_argb: t.color_argb,
        updated_at_ms: t.updated_at_ms,
    }
}

fn search_hit_to_ffi(h: SearchHit) -> SearchHitFfi {
    SearchHitFfi {
        message_id: h.message_id,
        conversation_id: h.conversation_id,
        conversation_title: h.conversation_title,
        sender_address: h.sender_address,
        snippet: h.snippet,
        sent_at_ms: h.sent_at_ms,
        sim_slot: h.sim_slot,
        transport: transport_to_str(h.transport).to_string(),
    }
}

fn otp_to_ffi(o: OtpExtract) -> OtpFfi {
    OtpFfi {
        id: o.id,
        message_id: o.message_id,
        conversation_id: o.conversation_id,
        code: o.code,
        service_name: o.service_name,
        sender_address: o.sender_address,
        created_at_ms: o.created_at_ms,
        expires_at_ms: o.expires_at_ms,
        auto_delete_at_ms: o.auto_delete_at_ms,
        was_copied: o.was_copied,
    }
}

fn passbook_card_to_ffi(c: PassbookCard) -> Result<PassbookCardFfi, VelaError> {
    Ok(PassbookCardFfi {
        id: c.id,
        message_id: c.message_id,
        conversation_id: c.conversation_id,
        kind: passbook_kind_to_str(c.kind).to_string(),
        title: c.title,
        subtitle: c.subtitle,
        payload_json: serde_json::to_string(&c.payload)?,
        occurred_at_ms: c.occurred_at_ms,
        is_dismissed: c.is_dismissed,
    })
}

fn lan_info_to_ffi(info: LanSyncPairingInfo) -> LanSyncInfoFfi {
    LanSyncInfoFfi {
        host_ip: info.host_ip,
        port: info.port,
        url: info.url,
        qr_uri: info.qr_uri,
        pairing_token: info.pairing_token,
        fingerprint: info.fingerprint,
        active_sessions: info.active_sessions as u32,
    }
}

fn rcs_status_to_ffi(status: RcsCapabilityStatus) -> RcsStatusFfi {
    match status {
        RcsCapabilityStatus::AndroidSipDelegateActive => RcsStatusFfi {
            status: "android_sip_delegate_active".to_string(),
            detail: "Android 12+ SipDelegate attached and active".to_string(),
            is_available: true,
        },
        RcsCapabilityStatus::AndroidSipDelegateUnavailable { reason } => RcsStatusFfi {
            status: "android_sip_delegate_unavailable".to_string(),
            detail: reason,
            is_available: false,
        },
        RcsCapabilityStatus::DirectImsRegistered {
            domain,
            expires_secs,
        } => RcsStatusFfi {
            status: "direct_ims_registered".to_string(),
            detail: format!("Registered on {domain} (expires {expires_secs}s)"),
            is_available: true,
        },
        RcsCapabilityStatus::MlsPeerConnected { relay_url } => RcsStatusFfi {
            status: "mls_peer_connected".to_string(),
            detail: format!("Connected to MLS peer relay {relay_url}"),
            is_available: true,
        },
        RcsCapabilityStatus::SmsFallbackOnly { reason } => RcsStatusFfi {
            status: "sms_fallback_only".to_string(),
            detail: reason,
            is_available: false,
        },
    }
}
