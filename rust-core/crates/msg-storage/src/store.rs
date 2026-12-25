use std::collections::{BTreeMap, HashSet};
use std::path::Path;
use std::sync::Mutex;

use chrono::{DateTime, Datelike, Months, TimeZone, Utc};
use msg_domain::{
    normalize_address, Attachment, ContactTag, Conversation, CustomFolder, DomainError,
    InboxCategory, IndexBucketSummary, IndexedEntity, IndexedEntityKind, LockScreenRedaction,
    Message, MessageDirection, MessageStatus, MessageTransport, MonthlySpendSummary, OtpExtract, PassbookCard, PassbookKind, PassbookPayload, Reaction,
    ReactionSource, Recurrence, ScheduledMessage, SearchHit, SearchQuery, SpamPresetPack,
    SpamRule, SpamRuleKind, SpamTargetField, ThreadCustomization, TimestampInfo,
    TransactionDirection,
};
use rusqlite::{params, params_from_iter, types::Value, Connection, OptionalExtension, Row};
use serde::{Deserialize, Serialize};

use crate::schema::{configure_connection, run_migrations};
use crate::vault::{
    self, VaultKdfParams, VaultKey, SETTING_VAULT_KDF_PARAMS, SETTING_VAULT_SALT,
    SETTING_VAULT_VERIFIER,
};

/// Default soft-delete retention window: 30 days in milliseconds.
pub const DEFAULT_TRASH_RETENTION_MS: i64 = 30 * 24 * 60 * 60 * 1000;

#[derive(Debug, thiserror::Error)]
pub enum StorageError {
    #[error("sqlite error: {0}")]
    Sqlite(#[from] rusqlite::Error),
    #[error("serialization error: {0}")]
    Json(#[from] serde_json::Error),
    #[error("{0}")]
    Domain(#[from] DomainError),
}

impl From<StorageError> for DomainError {
    fn from(err: StorageError) -> Self {
        match err {
            StorageError::Domain(d) => d,
            other => DomainError::Storage(other.to_string()),
        }
    }
}

pub type Result<T> = std::result::Result<T, StorageError>;

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct ConversationFilter {
    pub category: Option<InboxCategory>,
    pub folder_id: Option<String>,
    pub is_archived: Option<bool>,
    pub is_vault_locked: Option<bool>,
    /// If true, include spam-categorized conversations. Defaults to false unless `category == Some(Spam)`.
    pub include_spam: bool,
    /// If true, include soft-deleted conversations.
    pub include_trash: bool,
    /// If true, return ONLY soft-deleted conversations (Trash Bin view).
    pub only_trash: bool,
    pub limit: u32,
    pub offset: u32,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct BatchImportStats {
    pub total: usize,
    pub inserted: usize,
    pub deduplicated: usize,
    pub conversations_touched: usize,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct TrashPurgeStats {
    pub conversations_deleted: usize,
    pub messages_deleted: usize,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SpamWhitelistEntry {
    pub normalized_address: String,
    pub note: Option<String>,
    pub added_at_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RcsSessionRecord {
    pub session_key: String,
    pub state_json: String,
    pub updated_at_ms: i64,
}

/// Thread-safe SQLite storage engine for Improved Messages App.
pub struct MessageStore {
    conn: Mutex<Connection>,
    vault_key: Mutex<Option<VaultKey>>,
}

impl MessageStore {
    /// Opens or creates a file-backed SQLite database with WAL mode, foreign keys ON, and migrations.
    pub fn open(path: impl AsRef<Path>) -> Result<Self> {
        let conn = Connection::open(path)?;
        configure_connection(&conn)?;
        run_migrations(&conn)?;
        Ok(Self {
            conn: Mutex::new(conn),
            vault_key: Mutex::new(None),
        })
    }

    /// Opens an isolated in-memory SQLite database (useful for tests).
    pub fn open_in_memory() -> Result<Self> {
        let conn = Connection::open_in_memory()?;
        configure_connection(&conn)?;
        run_migrations(&conn)?;
        Ok(Self {
            conn: Mutex::new(conn),
            vault_key: Mutex::new(None),
        })
    }

    fn lock_conn(&self) -> Result<std::sync::MutexGuard<'_, Connection>> {
        self.conn
            .lock()
            .map_err(|_| StorageError::Domain(DomainError::Storage("storage mutex poisoned".into())))
    }

    // ========================================================================
    // Conversations
    // ========================================================================

    pub fn upsert_conversation(&self, conv: &Conversation) -> Result<()> {
        let conn = self.lock_conn()?;
        let tx = conn.unchecked_transaction()?;
        upsert_conversation_tx(&tx, conv)?;
        tx.commit()?;
        Ok(())
    }

    pub fn get_conversation(&self, id: &str) -> Result<Option<Conversation>> {
        let conn = self.lock_conn()?;
        let conv = conn
            .query_row(
                "SELECT id, android_thread_id, participants_json, display_name, is_group,
                        category, category_manual_override, contact_tag, is_pinned, pin_order,
                        is_archived, is_muted, mute_until_ms, is_vault_locked, unread_count,
                        last_message_id, last_message_preview, last_message_at_ms, last_sim_slot,
                        last_transport, rcs_capable, rcs_group_id, draft_text, deleted_at_ms
                 FROM conversations WHERE id = ?1",
                params![id],
                row_to_conversation,
            )
            .optional()?;
        match conv {
            Some(mut c) => {
                c.folder_ids = load_conversation_folder_ids(&conn, &c.id)?;
                Ok(Some(c))
            }
            None => Ok(None),
        }
    }

    pub fn list_conversations(&self, filter: &ConversationFilter) -> Result<Vec<Conversation>> {
        let conn = self.lock_conn()?;
        let mut clauses: Vec<String> = Vec::new();
        let mut args: Vec<Value> = Vec::new();

        if filter.only_trash {
            clauses.push("c.deleted_at_ms IS NOT NULL".to_string());
        } else if !filter.include_trash {
            clauses.push("c.deleted_at_ms IS NULL".to_string());
        }

        if let Some(cat) = filter.category {
            clauses.push("c.category = ?".to_string());
            args.push(Value::Text(cat.as_str().to_string()));
        } else if !filter.include_spam && !filter.only_trash {
            clauses.push("c.category != 'spam'".to_string());
        }

        if let Some(archived) = filter.is_archived {
            clauses.push("c.is_archived = ?".to_string());
            args.push(Value::Integer(bool_to_int(archived)));
        }

        if let Some(vault_locked) = filter.is_vault_locked {
            clauses.push("c.is_vault_locked = ?".to_string());
            args.push(Value::Integer(bool_to_int(vault_locked)));
        }

        if let Some(ref fid) = filter.folder_id {
            clauses.push(
                "EXISTS (SELECT 1 FROM conversation_folders cf WHERE cf.conversation_id = c.id AND cf.folder_id = ?)"
                    .to_string(),
            );
            args.push(Value::Text(fid.clone()));
        }

        let where_sql = if clauses.is_empty() {
            String::new()
        } else {
            format!("WHERE {}", clauses.join(" AND "))
        };

        let limit = if filter.limit == 0 {
            200
        } else {
            filter.limit.min(2000)
        };
        args.push(Value::Integer(limit as i64));
        args.push(Value::Integer(filter.offset as i64));

        let sql = format!(
            "SELECT c.id, c.android_thread_id, c.participants_json, c.display_name, c.is_group,
                    c.category, c.category_manual_override, c.contact_tag, c.is_pinned, c.pin_order,
                    c.is_archived, c.is_muted, c.mute_until_ms, c.is_vault_locked, c.unread_count,
                    c.last_message_id, c.last_message_preview, c.last_message_at_ms, c.last_sim_slot,
                    c.last_transport, c.rcs_capable, c.rcs_group_id, c.draft_text, c.deleted_at_ms
             FROM conversations c
             {where_sql}
             ORDER BY c.is_pinned DESC, COALESCE(c.pin_order, 0) DESC, c.last_message_at_ms DESC
             LIMIT ? OFFSET ?"
        );

        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map(params_from_iter(args), row_to_conversation)?;
        let mut out = Vec::new();
        for r in rows {
            let mut c = r?;
            c.folder_ids = load_conversation_folder_ids(&conn, &c.id)?;
            out.push(c);
        }
        Ok(out)
    }

    /// Lists every conversation including archived, spam, vault-locked, and trash (used by backups).
    pub fn list_all_conversations(&self) -> Result<Vec<Conversation>> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT id, android_thread_id, participants_json, display_name, is_group,
                    category, category_manual_override, contact_tag, is_pinned, pin_order,
                    is_archived, is_muted, mute_until_ms, is_vault_locked, unread_count,
                    last_message_id, last_message_preview, last_message_at_ms, last_sim_slot,
                    last_transport, rcs_capable, rcs_group_id, draft_text, deleted_at_ms
             FROM conversations
             ORDER BY last_message_at_ms DESC, id ASC",
        )?;
        let rows = stmt.query_map([], row_to_conversation)?;
        let mut out = Vec::new();
        for r in rows {
            let mut c = r?;
            c.folder_ids = load_conversation_folder_ids(&conn, &c.id)?;
            out.push(c);
        }
        Ok(out)
    }

    /// Pins or unpins a conversation with NO artificial limit on pinned count.
    /// Assigning a monotonic `pin_order` ensures stable ordering of unlimited pins.
    pub fn set_pinned(&self, id: &str, pinned: bool) -> Result<Option<i64>> {
        let conn = self.lock_conn()?;
        let tx = conn.unchecked_transaction()?;
        let order = if pinned {
            let next: i64 = tx.query_row(
                "SELECT COALESCE(MAX(pin_order), 0) + 1 FROM conversations",
                [],
                |r| r.get(0),
            )?;
            let changed = tx.execute(
                "UPDATE conversations SET is_pinned = 1, pin_order = ?1 WHERE id = ?2",
                params![next, id],
            )?;
            if changed == 0 {
                return Err(StorageError::Domain(DomainError::NotFound(format!(
                    "conversation {id}"
                ))));
            }
            Some(next)
        } else {
            let changed = tx.execute(
                "UPDATE conversations SET is_pinned = 0, pin_order = NULL WHERE id = ?1",
                params![id],
            )?;
            if changed == 0 {
                return Err(StorageError::Domain(DomainError::NotFound(format!(
                    "conversation {id}"
                ))));
            }
            None
        };
        tx.commit()?;
        Ok(order)
    }

    /// Updates a conversation's inbox category and marks `category_manual_override`.
    pub fn set_category(
        &self,
        id: &str,
        category: InboxCategory,
        manual_override: bool,
    ) -> Result<()> {
        let conn = self.lock_conn()?;
        let changed = conn.execute(
            "UPDATE conversations SET category = ?1, category_manual_override = ?2 WHERE id = ?3",
            params![category.as_str(), bool_to_int(manual_override), id],
        )?;
        if changed == 0 {
            return Err(StorageError::Domain(DomainError::NotFound(format!(
                "conversation {id}"
            ))));
        }
        Ok(())
    }

    pub fn set_archived(&self, id: &str, archived: bool) -> Result<()> {
        let conn = self.lock_conn()?;
        let changed = conn.execute(
            "UPDATE conversations SET is_archived = ?1 WHERE id = ?2",
            params![bool_to_int(archived), id],
        )?;
        if changed == 0 {
            return Err(StorageError::Domain(DomainError::NotFound(format!(
                "conversation {id}"
            ))));
        }
        Ok(())
    }

    pub fn set_muted(&self, id: &str, muted: bool, mute_until_ms: Option<i64>) -> Result<()> {
        let conn = self.lock_conn()?;
        let changed = conn.execute(
            "UPDATE conversations SET is_muted = ?1, mute_until_ms = ?2 WHERE id = ?3",
            params![bool_to_int(muted), mute_until_ms, id],
        )?;
        if changed == 0 {
            return Err(StorageError::Domain(DomainError::NotFound(format!(
                "conversation {id}"
            ))));
        }
        Ok(())
    }

    pub fn set_draft(&self, id: &str, draft_text: Option<&str>) -> Result<()> {
        let conn = self.lock_conn()?;
        let changed = conn.execute(
            "UPDATE conversations SET draft_text = ?1 WHERE id = ?2",
            params![draft_text, id],
        )?;
        if changed == 0 {
            return Err(StorageError::Domain(DomainError::NotFound(format!(
                "conversation {id}"
            ))));
        }
        Ok(())
    }

    pub fn mark_conversation_read(&self, id: &str) -> Result<()> {
        let conn = self.lock_conn()?;
        let tx = conn.unchecked_transaction()?;
        tx.execute(
            "UPDATE messages SET is_read = 1 WHERE conversation_id = ?1 AND is_read = 0",
            params![id],
        )?;
        let changed = tx.execute(
            "UPDATE conversations SET unread_count = 0 WHERE id = ?1",
            params![id],
        )?;
        if changed == 0 {
            return Err(StorageError::Domain(DomainError::NotFound(format!(
                "conversation {id}"
            ))));
        }
        tx.commit()?;
        Ok(())
    }

    pub fn mark_conversation_unread(&self, id: &str) -> Result<()> {
        let conn = self.lock_conn()?;
        let tx = conn.unchecked_transaction()?;
        let changed = tx.execute(
            "UPDATE conversations SET unread_count = MAX(unread_count, 1) WHERE id = ?1",
            params![id],
        )?;
        if changed == 0 {
            return Err(StorageError::Domain(DomainError::NotFound(format!(
                "conversation {id}"
            ))));
        }
        tx.execute(
            "UPDATE messages SET is_read = 0
             WHERE id = (
                 SELECT id FROM messages
                 WHERE conversation_id = ?1 AND deleted_at_ms IS NULL
                 ORDER BY sent_at_ms DESC, seq DESC
                 LIMIT 1
             )",
            params![id],
        )?;
        tx.commit()?;
        Ok(())
    }

    pub fn recalculate_unread_count(&self, id: &str) -> Result<u32> {
        let conn = self.lock_conn()?;
        recalc_unread_tx(&conn, id)
    }

    // ========================================================================
    // Messages
    // ========================================================================

    /// Inserts a message idempotently keyed on `dedup_key`.
    /// Returns `(message, was_new)`. If a row with the same `dedup_key` already exists,
    /// returns the existing message with `was_new = false`.
    pub fn insert_message(&self, msg: &Message) -> Result<(Message, bool)> {
        let conn = self.lock_conn()?;
        let tx = conn.unchecked_transaction()?;
        let inserted = insert_message_row_tx(&tx, msg)?;
        if inserted {
            for att in &msg.attachments {
                upsert_attachment_tx(&tx, att)?;
            }
            for rx in &msg.reactions {
                upsert_reaction_tx(&tx, rx)?;
            }
            refresh_conversation_summary_tx(&tx, &msg.conversation_id)?;
            recalc_unread_tx(&tx, &msg.conversation_id)?;
            tx.commit()?;
            Ok((msg.clone(), true))
        } else {
            let existing = load_message_by_dedup_key(&tx, &msg.dedup_key)?
                .ok_or_else(|| StorageError::Domain(DomainError::NotFound(msg.dedup_key.clone())))?;
            tx.commit()?;
            Ok((existing, false))
        }
    }

    /// High-throughput transactional batch import designed for 50k+ Android Telephony syncs.
    /// Deduplicates by `dedup_key` and updates affected conversation summaries once at the end.
    pub fn batch_import_messages(&self, messages: &[Message]) -> Result<BatchImportStats> {
        let mut stats = BatchImportStats {
            total: messages.len(),
            ..Default::default()
        };
        if messages.is_empty() {
            return Ok(stats);
        }

        let conn = self.lock_conn()?;
        let tx = conn.unchecked_transaction()?;
        let mut touched_convs: HashSet<&str> = HashSet::new();

        {
            let mut msg_stmt = tx.prepare_cached(
                "INSERT OR IGNORE INTO messages (
                    id, conversation_id, android_msg_id, rcs_message_id, sender_address,
                    recipient_addresses_json, body, direction, status, transport,
                    sent_at_ms, received_at_ms, sim_subscription_id, sim_slot,
                    is_read, is_starred, is_vault_encrypted, edited_at_ms,
                    reply_to_message_id, deleted_at_ms, dedup_key, error_message
                ) VALUES (
                    ?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10,
                    ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19, ?20, ?21, ?22
                )",
            )?;

            let mut att_stmt = tx.prepare_cached(
                "INSERT OR REPLACE INTO attachments (
                    id, message_id, mime_type, file_name, local_uri, byte_size,
                    thumbnail_uri, width, height, duration_ms, is_encrypted
                ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)",
            )?;

            let mut rx_stmt = tx.prepare_cached(
                "INSERT OR REPLACE INTO reactions (
                    id, message_id, emoji, sender, source, created_at_ms
                ) VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
            )?;

            for msg in messages {
                let recipients_json = serde_json::to_string(&msg.recipient_addresses)?;
                let changes = msg_stmt.execute(params![
                    msg.id,
                    msg.conversation_id,
                    msg.android_msg_id,
                    msg.rcs_message_id,
                    msg.sender_address,
                    recipients_json,
                    msg.body,
                    direction_to_str(msg.direction),
                    status_to_str(msg.status),
                    transport_to_str(msg.transport),
                    msg.timestamps.sent_at_ms,
                    msg.timestamps.received_at_ms,
                    msg.sim_subscription_id,
                    msg.sim_slot,
                    bool_to_int(msg.is_read),
                    bool_to_int(msg.is_starred),
                    bool_to_int(msg.is_vault_encrypted),
                    msg.edited_at_ms,
                    msg.reply_to_message_id,
                    msg.deleted_at_ms,
                    msg.dedup_key,
                    msg.error_message,
                ])?;

                if changes > 0 {
                    stats.inserted += 1;
                    touched_convs.insert(msg.conversation_id.as_str());
                    for att in &msg.attachments {
                        att_stmt.execute(params![
                            att.id,
                            att.message_id,
                            att.mime_type,
                            att.file_name,
                            att.local_uri,
                            att.byte_size as i64,
                            att.thumbnail_uri,
                            att.width.map(|v| v as i64),
                            att.height.map(|v| v as i64),
                            att.duration_ms.map(|v| v as i64),
                            bool_to_int(att.is_encrypted),
                        ])?;
                    }
                    for rx in &msg.reactions {
                        rx_stmt.execute(params![
                            rx.id,
                            rx.message_id,
                            rx.emoji,
                            rx.sender,
                            reaction_source_to_str(rx.source),
                            rx.created_at_ms,
                        ])?;
                    }
                } else {
                    stats.deduplicated += 1;
                }
            }
        }

        stats.conversations_touched = touched_convs.len();
        for conv_id in touched_convs {
            refresh_conversation_summary_tx(&tx, conv_id)?;
            recalc_unread_tx(&tx, conv_id)?;
        }

        tx.commit()?;
        Ok(stats)
    }

    pub fn get_message(&self, id: &str) -> Result<Option<Message>> {
        let conn = self.lock_conn()?;
        let msg = conn
            .query_row(
                "SELECT id, conversation_id, android_msg_id, rcs_message_id, sender_address,
                        recipient_addresses_json, body, direction, status, transport,
                        sent_at_ms, received_at_ms, sim_subscription_id, sim_slot,
                        is_read, is_starred, is_vault_encrypted, edited_at_ms,
                        reply_to_message_id, deleted_at_ms, dedup_key, error_message
                 FROM messages WHERE id = ?1",
                params![id],
                row_to_message,
            )
            .optional()?;
        match msg {
            Some(mut m) => {
                m.attachments = load_attachments_for(&conn, &m.id)?;
                m.reactions = load_reactions_for(&conn, &m.id)?;
                Ok(Some(m))
            }
            None => Ok(None),
        }
    }

    /// Lists paginated messages for a conversation in chronological order (`sent_at_ms ASC`).
    pub fn list_messages(
        &self,
        conversation_id: &str,
        limit: u32,
        offset: u32,
        include_deleted: bool,
    ) -> Result<Vec<Message>> {
        self.list_messages_paged(conversation_id, limit, offset, false, include_deleted)
    }

    /// Lists paginated messages for a conversation preserving both `sent_at_ms` and `received_at_ms`.
    pub fn list_messages_paged(
        &self,
        conversation_id: &str,
        limit: u32,
        offset: u32,
        descending: bool,
        include_deleted: bool,
    ) -> Result<Vec<Message>> {
        let conn = self.lock_conn()?;
        let limit = if limit == 0 { 100 } else { limit.min(2000) };
        let deleted_clause = if include_deleted {
            ""
        } else {
            "AND deleted_at_ms IS NULL"
        };
        let order = if descending {
            "ORDER BY sent_at_ms DESC, seq DESC"
        } else {
            "ORDER BY sent_at_ms ASC, seq ASC"
        };
        let sql = format!(
            "SELECT id, conversation_id, android_msg_id, rcs_message_id, sender_address,
                    recipient_addresses_json, body, direction, status, transport,
                    sent_at_ms, received_at_ms, sim_subscription_id, sim_slot,
                    is_read, is_starred, is_vault_encrypted, edited_at_ms,
                    reply_to_message_id, deleted_at_ms, dedup_key, error_message
             FROM messages
             WHERE conversation_id = ?1 {deleted_clause}
             {order}
             LIMIT ?2 OFFSET ?3"
        );
        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map(
            params![conversation_id, limit as i64, offset as i64],
            row_to_message,
        )?;
        let mut out = Vec::new();
        for r in rows {
            let mut m = r?;
            m.attachments = load_attachments_for(&conn, &m.id)?;
            m.reactions = load_reactions_for(&conn, &m.id)?;
            out.push(m);
        }
        Ok(out)
    }

    /// Lists every message in the store (including deleted/vaulted) with attachments and reactions.
    pub fn list_all_messages(&self) -> Result<Vec<Message>> {
        let conn = self.lock_conn()?;
        let mut att_map = load_all_attachments_map(&conn)?;
        let mut rx_map = load_all_reactions_map(&conn)?;

        let mut stmt = conn.prepare(
            "SELECT id, conversation_id, android_msg_id, rcs_message_id, sender_address,
                    recipient_addresses_json, body, direction, status, transport,
                    sent_at_ms, received_at_ms, sim_subscription_id, sim_slot,
                    is_read, is_starred, is_vault_encrypted, edited_at_ms,
                    reply_to_message_id, deleted_at_ms, dedup_key, error_message
             FROM messages
             ORDER BY sent_at_ms ASC, seq ASC",
        )?;
        let rows = stmt.query_map([], row_to_message)?;
        let mut out = Vec::new();
        for r in rows {
            let mut m = r?;
            if let Some(atts) = att_map.remove(&m.id) {
                m.attachments = atts;
            }
            if let Some(rxs) = rx_map.remove(&m.id) {
                m.reactions = rxs;
            }
            out.push(m);
        }
        Ok(out)
    }

    pub fn update_message_status(
        &self,
        id: &str,
        status: MessageStatus,
        error_message: Option<&str>,
    ) -> Result<()> {
        let conn = self.lock_conn()?;
        let changed = conn.execute(
            "UPDATE messages SET status = ?1, error_message = ?2 WHERE id = ?3",
            params![status_to_str(status), error_message, id],
        )?;
        if changed == 0 {
            return Err(StorageError::Domain(DomainError::NotFound(format!(
                "message {id}"
            ))));
        }
        Ok(())
    }

    pub fn edit_message_body(&self, id: &str, new_body: &str, edited_at_ms: i64) -> Result<()> {
        let conn = self.lock_conn()?;
        let tx = conn.unchecked_transaction()?;
        let conv_id: Option<String> = tx
            .query_row(
                "SELECT conversation_id FROM messages WHERE id = ?1",
                params![id],
                |r| r.get(0),
            )
            .optional()?;
        let Some(conv_id) = conv_id else {
            return Err(StorageError::Domain(DomainError::NotFound(format!(
                "message {id}"
            ))));
        };
        tx.execute(
            "UPDATE messages SET body = ?1, edited_at_ms = ?2 WHERE id = ?3",
            params![new_body, edited_at_ms, id],
        )?;
        refresh_conversation_summary_tx(&tx, &conv_id)?;
        tx.commit()?;
        Ok(())
    }

    pub fn set_message_starred(&self, id: &str, starred: bool) -> Result<()> {
        let conn = self.lock_conn()?;
        let changed = conn.execute(
            "UPDATE messages SET is_starred = ?1 WHERE id = ?2",
            params![bool_to_int(starred), id],
        )?;
        if changed == 0 {
            return Err(StorageError::Domain(DomainError::NotFound(format!(
                "message {id}"
            ))));
        }
        Ok(())
    }

    pub fn add_reaction(&self, reaction: &Reaction) -> Result<()> {
        let conn = self.lock_conn()?;
        upsert_reaction_tx(&conn, reaction)
    }

    pub fn remove_reaction(&self, reaction_id: &str) -> Result<()> {
        let conn = self.lock_conn()?;
        conn.execute("DELETE FROM reactions WHERE id = ?1", params![reaction_id])?;
        Ok(())
    }

    pub fn remove_reaction_by_key(
        &self,
        message_id: &str,
        sender: &str,
        emoji: &str,
    ) -> Result<usize> {
        let conn = self.lock_conn()?;
        let n = conn.execute(
            "DELETE FROM reactions WHERE message_id = ?1 AND sender = ?2 AND emoji = ?3",
            params![message_id, sender, emoji],
        )?;
        Ok(n)
    }

    pub fn list_reactions(&self, message_id: &str) -> Result<Vec<Reaction>> {
        let conn = self.lock_conn()?;
        load_reactions_for(&conn, message_id)
    }

    pub fn list_all_reactions(&self) -> Result<Vec<Reaction>> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT id, message_id, emoji, sender, source, created_at_ms
             FROM reactions ORDER BY created_at_ms ASC, id ASC",
        )?;
        let rows = stmt.query_map([], row_to_reaction)?;
        collect_rows(rows)
    }

    pub fn attach_media(&self, attachment: &Attachment) -> Result<()> {
        let conn = self.lock_conn()?;
        upsert_attachment_tx(&conn, attachment)
    }

    pub fn list_attachments(&self, message_id: &str) -> Result<Vec<Attachment>> {
        let conn = self.lock_conn()?;
        load_attachments_for(&conn, message_id)
    }

    pub fn list_all_attachments(&self) -> Result<Vec<Attachment>> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT id, message_id, mime_type, file_name, local_uri, byte_size,
                    thumbnail_uri, width, height, duration_ms, is_encrypted
             FROM attachments ORDER BY id ASC",
        )?;
        let rows = stmt.query_map([], row_to_attachment)?;
        collect_rows(rows)
    }

    // ========================================================================
    // Soft-Delete 30-Day Trash Bin
    // ========================================================================

    pub fn soft_delete_conversation(&self, id: &str, deleted_at_ms: i64) -> Result<()> {
        let conn = self.lock_conn()?;
        let tx = conn.unchecked_transaction()?;
        let changed = tx.execute(
            "UPDATE conversations SET deleted_at_ms = ?1 WHERE id = ?2",
            params![deleted_at_ms, id],
        )?;
        if changed == 0 {
            return Err(StorageError::Domain(DomainError::NotFound(format!(
                "conversation {id}"
            ))));
        }
        tx.execute(
            "UPDATE messages SET deleted_at_ms = ?1 WHERE conversation_id = ?2 AND deleted_at_ms IS NULL",
            params![deleted_at_ms, id],
        )?;
        tx.commit()?;
        Ok(())
    }

    pub fn soft_delete_message(&self, id: &str, deleted_at_ms: i64) -> Result<()> {
        let conn = self.lock_conn()?;
        let tx = conn.unchecked_transaction()?;
        let conv_id: Option<String> = tx
            .query_row(
                "SELECT conversation_id FROM messages WHERE id = ?1",
                params![id],
                |r| r.get(0),
            )
            .optional()?;
        let Some(conv_id) = conv_id else {
            return Err(StorageError::Domain(DomainError::NotFound(format!(
                "message {id}"
            ))));
        };
        tx.execute(
            "UPDATE messages SET deleted_at_ms = ?1 WHERE id = ?2",
            params![deleted_at_ms, id],
        )?;
        refresh_conversation_summary_tx(&tx, &conv_id)?;
        recalc_unread_tx(&tx, &conv_id)?;
        tx.commit()?;
        Ok(())
    }

    pub fn restore_conversation(&self, id: &str) -> Result<()> {
        let conn = self.lock_conn()?;
        let tx = conn.unchecked_transaction()?;
        let deleted_at: Option<Option<i64>> = tx
            .query_row(
                "SELECT deleted_at_ms FROM conversations WHERE id = ?1",
                params![id],
                |r| r.get(0),
            )
            .optional()?;
        let Some(deleted_at) = deleted_at else {
            return Err(StorageError::Domain(DomainError::NotFound(format!(
                "conversation {id}"
            ))));
        };
        tx.execute(
            "UPDATE conversations SET deleted_at_ms = NULL WHERE id = ?1",
            params![id],
        )?;
        if let Some(ts) = deleted_at {
            // Restore messages that were trashed together with the conversation.
            tx.execute(
                "UPDATE messages SET deleted_at_ms = NULL WHERE conversation_id = ?1 AND deleted_at_ms = ?2",
                params![id, ts],
            )?;
        }
        refresh_conversation_summary_tx(&tx, id)?;
        recalc_unread_tx(&tx, id)?;
        tx.commit()?;
        Ok(())
    }

    pub fn restore_message(&self, id: &str) -> Result<()> {
        let conn = self.lock_conn()?;
        let tx = conn.unchecked_transaction()?;
        let conv_id: Option<String> = tx
            .query_row(
                "SELECT conversation_id FROM messages WHERE id = ?1",
                params![id],
                |r| r.get(0),
            )
            .optional()?;
        let Some(conv_id) = conv_id else {
            return Err(StorageError::Domain(DomainError::NotFound(format!(
                "message {id}"
            ))));
        };
        tx.execute(
            "UPDATE messages SET deleted_at_ms = NULL WHERE id = ?1",
            params![id],
        )?;
        // Also restore parent conversation if it was soft-deleted so the restored message is visible.
        tx.execute(
            "UPDATE conversations SET deleted_at_ms = NULL WHERE id = ?1 AND deleted_at_ms IS NOT NULL",
            params![conv_id],
        )?;
        refresh_conversation_summary_tx(&tx, &conv_id)?;
        recalc_unread_tx(&tx, &conv_id)?;
        tx.commit()?;
        Ok(())
    }

    /// Permanently deletes conversations and messages whose `deleted_at_ms <= now_ms - retention_ms`.
    pub fn purge_expired_trash(&self, now_ms: i64, retention_ms: i64) -> Result<TrashPurgeStats> {
        let cutoff = now_ms.saturating_sub(retention_ms);
        let conn = self.lock_conn()?;
        let tx = conn.unchecked_transaction()?;

        let mut affected_convs = Vec::new();
        {
            let mut stmt = tx.prepare(
                "SELECT DISTINCT conversation_id FROM messages
                 WHERE deleted_at_ms IS NOT NULL AND deleted_at_ms <= ?1",
            )?;
            let rows = stmt.query_map(params![cutoff], |r| r.get::<_, String>(0))?;
            for r in rows {
                affected_convs.push(r?);
            }
        }

        let msgs_in_expired_convs: usize = tx.query_row(
            "SELECT COUNT(*) FROM messages m
             JOIN conversations c ON c.id = m.conversation_id
             WHERE c.deleted_at_ms IS NOT NULL AND c.deleted_at_ms <= ?1",
            params![cutoff],
            |r| r.get::<_, i64>(0),
        )? as usize;

        let convs_deleted = tx.execute(
            "DELETE FROM conversations WHERE deleted_at_ms IS NOT NULL AND deleted_at_ms <= ?1",
            params![cutoff],
        )?;

        let standalone_msgs_deleted = tx.execute(
            "DELETE FROM messages WHERE deleted_at_ms IS NOT NULL AND deleted_at_ms <= ?1",
            params![cutoff],
        )?;

        for conv_id in affected_convs {
            let exists: bool = tx.query_row(
                "SELECT EXISTS(SELECT 1 FROM conversations WHERE id = ?1)",
                params![conv_id],
                |r| r.get(0),
            )?;
            if exists {
                refresh_conversation_summary_tx(&tx, &conv_id)?;
                recalc_unread_tx(&tx, &conv_id)?;
            }
        }

        tx.commit()?;
        Ok(TrashPurgeStats {
            conversations_deleted: convs_deleted,
            messages_deleted: msgs_in_expired_convs + standalone_msgs_deleted,
        })
    }

    /// Permanently deletes all soft-deleted conversations and messages immediately.
    pub fn empty_trash(&self) -> Result<TrashPurgeStats> {
        self.purge_expired_trash(i64::MAX, 0)
    }

    // ========================================================================
    // Instant FTS5 Search (Global + In-Thread + Filters)
    // ========================================================================

    pub fn search_messages(&self, query: &SearchQuery) -> Result<Vec<SearchHit>> {
        let conn = self.lock_conn()?;
        let limit = if query.limit == 0 {
            50
        } else {
            query.limit.min(500)
        };

        let trimmed = query.text.trim();
        let fts_query = build_safe_fts5_query(trimmed);
        let use_like_fallback = !trimmed.is_empty() && fts_query.is_none();

        let mut clauses: Vec<String> = Vec::new();
        let mut args: Vec<Value> = Vec::new();

        // Always hide vault-encrypted ciphertext from search.
        clauses.push("m.is_vault_encrypted = 0".to_string());

        if let Some(ref fts_expr) = fts_query {
            clauses.push("messages_fts MATCH ?".to_string());
            args.push(Value::Text(fts_expr.clone()));
        } else if use_like_fallback {
            let escaped = escape_like(trimmed);
            clauses.push(
                "(m.body LIKE ? ESCAPE '\\' OR m.sender_address LIKE ? ESCAPE '\\')".to_string(),
            );
            let pattern = format!("%{escaped}%");
            args.push(Value::Text(pattern.clone()));
            args.push(Value::Text(pattern));
        }

        if let Some(ref cid) = query.conversation_id {
            clauses.push("m.conversation_id = ?".to_string());
            args.push(Value::Text(cid.clone()));
        }

        if let Some(cat) = query.category {
            clauses.push("c.category = ?".to_string());
            args.push(Value::Text(cat.as_str().to_string()));
        } else if !query.include_spam {
            clauses.push("c.category != 'spam'".to_string());
        }

        if let Some(ref fid) = query.folder_id {
            clauses.push(
                "EXISTS (SELECT 1 FROM conversation_folders cf WHERE cf.conversation_id = c.id AND cf.folder_id = ?)"
                    .to_string(),
            );
            args.push(Value::Text(fid.clone()));
        }

        if let Some(slot) = query.sim_slot {
            clauses.push("m.sim_slot = ?".to_string());
            args.push(Value::Integer(slot as i64));
        }

        if let Some(has_media) = query.has_media {
            if has_media {
                clauses.push(
                    "EXISTS (SELECT 1 FROM attachments a WHERE a.message_id = m.id)".to_string(),
                );
            } else {
                clauses.push(
                    "NOT EXISTS (SELECT 1 FROM attachments a WHERE a.message_id = m.id)"
                        .to_string(),
                );
            }
        }

        if let Some(has_link) = query.has_link {
            let link_expr = "(LOWER(m.body) LIKE '%http://%' OR LOWER(m.body) LIKE '%https://%' OR LOWER(m.body) LIKE '%www.%')";
            if has_link {
                clauses.push(link_expr.to_string());
            } else {
                clauses.push(format!("NOT {link_expr}"));
            }
        }

        if let Some(from_ms) = query.date_from_ms {
            clauses.push("m.sent_at_ms >= ?".to_string());
            args.push(Value::Integer(from_ms));
        }

        if let Some(to_ms) = query.date_to_ms {
            clauses.push("m.sent_at_ms <= ?".to_string());
            args.push(Value::Integer(to_ms));
        }

        if !query.include_trash {
            clauses.push("m.deleted_at_ms IS NULL AND c.deleted_at_ms IS NULL".to_string());
        }

        args.push(Value::Integer(limit as i64));
        args.push(Value::Integer(query.offset as i64));

        let sql = if fts_query.is_some() {
            format!(
                "SELECT m.id, m.conversation_id,
                        COALESCE(NULLIF(c.display_name, ''), c.contact_tag, m.sender_address) AS conv_title,
                        m.sender_address,
                        snippet(messages_fts, 0, '[', ']', '...', 12) AS snip,
                        m.sent_at_ms, m.sim_slot, m.transport
                 FROM messages_fts
                 JOIN messages m ON m.seq = messages_fts.rowid
                 JOIN conversations c ON c.id = m.conversation_id
                 WHERE {}
                 ORDER BY bm25(messages_fts), m.sent_at_ms DESC
                 LIMIT ? OFFSET ?",
                clauses.join(" AND ")
            )
        } else {
            format!(
                "SELECT m.id, m.conversation_id,
                        COALESCE(NULLIF(c.display_name, ''), c.contact_tag, m.sender_address) AS conv_title,
                        m.sender_address,
                        SUBSTR(m.body, 1, 160) AS snip,
                        m.sent_at_ms, m.sim_slot, m.transport
                 FROM messages m
                 JOIN conversations c ON c.id = m.conversation_id
                 WHERE {}
                 ORDER BY m.sent_at_ms DESC
                 LIMIT ? OFFSET ?",
                clauses.join(" AND ")
            )
        };

        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map(params_from_iter(args), |r| {
            let transport_s: String = r.get(7)?;
            Ok(SearchHit {
                message_id: r.get(0)?,
                conversation_id: r.get(1)?,
                conversation_title: r.get(2)?,
                sender_address: r.get(3)?,
                snippet: r.get(4)?,
                sent_at_ms: r.get(5)?,
                sim_slot: r.get(6)?,
                transport: transport_from_str(&transport_s),
            })
        })?;
        collect_rows(rows)
    }

    // ========================================================================
    // Custom Folders
    // ========================================================================

    pub fn upsert_folder(&self, folder: &CustomFolder) -> Result<()> {
        let conn = self.lock_conn()?;
        conn.execute(
            "INSERT INTO folders (id, name, color_argb, icon_name, sort_order, created_at_ms)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6)
             ON CONFLICT(id) DO UPDATE SET
                 name = excluded.name,
                 color_argb = excluded.color_argb,
                 icon_name = excluded.icon_name,
                 sort_order = excluded.sort_order",
            params![
                folder.id,
                folder.name,
                folder.color_argb,
                folder.icon_name,
                folder.sort_order,
                folder.created_at_ms,
            ],
        )?;
        Ok(())
    }

    pub fn get_folder(&self, id: &str) -> Result<Option<CustomFolder>> {
        let conn = self.lock_conn()?;
        let row = conn
            .query_row(
                "SELECT id, name, color_argb, icon_name, sort_order, created_at_ms
                 FROM folders WHERE id = ?1",
                params![id],
                row_to_folder,
            )
            .optional()?;
        Ok(row)
    }

    pub fn list_folders(&self) -> Result<Vec<CustomFolder>> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT id, name, color_argb, icon_name, sort_order, created_at_ms
             FROM folders ORDER BY sort_order ASC, name ASC",
        )?;
        let rows = stmt.query_map([], row_to_folder)?;
        collect_rows(rows)
    }

    pub fn delete_folder(&self, id: &str) -> Result<()> {
        let conn = self.lock_conn()?;
        conn.execute("DELETE FROM folders WHERE id = ?1", params![id])?;
        Ok(())
    }

    pub fn assign_conversation_folder(&self, conversation_id: &str, folder_id: &str) -> Result<()> {
        let conn = self.lock_conn()?;
        conn.execute(
            "INSERT OR IGNORE INTO conversation_folders (conversation_id, folder_id)
             VALUES (?1, ?2)",
            params![conversation_id, folder_id],
        )?;
        Ok(())
    }

    pub fn unassign_conversation_folder(
        &self,
        conversation_id: &str,
        folder_id: &str,
    ) -> Result<()> {
        let conn = self.lock_conn()?;
        conn.execute(
            "DELETE FROM conversation_folders WHERE conversation_id = ?1 AND folder_id = ?2",
            params![conversation_id, folder_id],
        )?;
        Ok(())
    }

    pub fn list_conversation_folders(&self, conversation_id: &str) -> Result<Vec<String>> {
        let conn = self.lock_conn()?;
        load_conversation_folder_ids(&conn, conversation_id)
    }

    // ========================================================================
    // Temporary Contact Tags (Never modifies system Contacts)
    // ========================================================================

    pub fn upsert_contact_tag(&self, tag: &ContactTag) -> Result<()> {
        let normalized = normalize_address(&tag.normalized_address);
        let conn = self.lock_conn()?;
        conn.execute(
            "INSERT INTO contact_tags (normalized_address, label, note, color_argb, updated_at_ms)
             VALUES (?1, ?2, ?3, ?4, ?5)
             ON CONFLICT(normalized_address) DO UPDATE SET
                 label = excluded.label,
                 note = excluded.note,
                 color_argb = excluded.color_argb,
                 updated_at_ms = excluded.updated_at_ms",
            params![
                normalized,
                tag.label,
                tag.note,
                tag.color_argb,
                tag.updated_at_ms
            ],
        )?;
        Ok(())
    }

    pub fn get_contact_tag(&self, address: &str) -> Result<Option<ContactTag>> {
        let normalized = normalize_address(address);
        let conn = self.lock_conn()?;
        let row = conn
            .query_row(
                "SELECT normalized_address, label, note, color_argb, updated_at_ms
                 FROM contact_tags WHERE normalized_address = ?1",
                params![normalized],
                row_to_contact_tag,
            )
            .optional()?;
        Ok(row)
    }

    pub fn list_contact_tags(&self) -> Result<Vec<ContactTag>> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT normalized_address, label, note, color_argb, updated_at_ms
             FROM contact_tags ORDER BY updated_at_ms DESC, normalized_address ASC",
        )?;
        let rows = stmt.query_map([], row_to_contact_tag)?;
        collect_rows(rows)
    }

    pub fn delete_contact_tag(&self, address: &str) -> Result<()> {
        let normalized = normalize_address(address);
        let conn = self.lock_conn()?;
        conn.execute(
            "DELETE FROM contact_tags WHERE normalized_address = ?1",
            params![normalized],
        )?;
        Ok(())
    }

    // ========================================================================
    // OTP Records & Auto-Delete
    // ========================================================================

    pub fn upsert_otp_record(&self, otp: &OtpExtract) -> Result<()> {
        let conn = self.lock_conn()?;
        conn.execute(
            "INSERT INTO otp_records (
                id, message_id, conversation_id, code, service_name, sender_address,
                created_at_ms, expires_at_ms, auto_delete_at_ms, was_copied
             ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)
             ON CONFLICT(id) DO UPDATE SET
                code = excluded.code,
                service_name = excluded.service_name,
                expires_at_ms = excluded.expires_at_ms,
                auto_delete_at_ms = excluded.auto_delete_at_ms,
                was_copied = excluded.was_copied",
            params![
                otp.id,
                otp.message_id,
                otp.conversation_id,
                otp.code,
                otp.service_name,
                otp.sender_address,
                otp.created_at_ms,
                otp.expires_at_ms,
                otp.auto_delete_at_ms,
                bool_to_int(otp.was_copied),
            ],
        )?;
        Ok(())
    }

    pub fn list_active_otps(&self, now_ms: i64) -> Result<Vec<OtpExtract>> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT id, message_id, conversation_id, code, service_name, sender_address,
                    created_at_ms, expires_at_ms, auto_delete_at_ms, was_copied
             FROM otp_records
             WHERE (expires_at_ms IS NULL OR expires_at_ms > ?1)
             ORDER BY created_at_ms DESC",
        )?;
        let rows = stmt.query_map(params![now_ms], row_to_otp)?;
        collect_rows(rows)
    }

    pub fn mark_otp_copied(&self, id: &str) -> Result<()> {
        let conn = self.lock_conn()?;
        let changed = conn.execute(
            "UPDATE otp_records SET was_copied = 1 WHERE id = ?1",
            params![id],
        )?;
        if changed == 0 {
            return Err(StorageError::Domain(DomainError::NotFound(format!(
                "otp record {id}"
            ))));
        }
        Ok(())
    }

    /// Deletes OTP records AND their underlying messages where `auto_delete_at_ms <= now_ms`.
    /// Returns the number of OTP records deleted.
    pub fn delete_expired_otps(&self, now_ms: i64) -> Result<u32> {
        let conn = self.lock_conn()?;
        let tx = conn.unchecked_transaction()?;

        let mut msg_ids: Vec<(String, String)> = Vec::new();
        {
            let mut stmt = tx.prepare(
                "SELECT message_id, conversation_id FROM otp_records
                 WHERE auto_delete_at_ms IS NOT NULL AND auto_delete_at_ms <= ?1",
            )?;
            let rows = stmt.query_map(params![now_ms], |r| Ok((r.get(0)?, r.get(1)?)))?;
            for r in rows {
                msg_ids.push(r?);
            }
        }

        let deleted_otps = tx.execute(
            "DELETE FROM otp_records
             WHERE auto_delete_at_ms IS NOT NULL AND auto_delete_at_ms <= ?1",
            params![now_ms],
        )?;

        let mut touched_convs: HashSet<String> = HashSet::new();
        for (msg_id, conv_id) in msg_ids {
            tx.execute("DELETE FROM messages WHERE id = ?1", params![msg_id])?;
            touched_convs.insert(conv_id);
        }

        for conv_id in touched_convs {
            refresh_conversation_summary_tx(&tx, &conv_id)?;
            recalc_unread_tx(&tx, &conv_id)?;
        }

        tx.commit()?;
        Ok(deleted_otps as u32)
    }

    // ========================================================================
    // Passbook Cards & Monthly Spend Summary
    // ========================================================================

    pub fn upsert_passbook_card(&self, card: &PassbookCard) -> Result<()> {
        let payload_json = serde_json::to_string(&card.payload)?;
        let conn = self.lock_conn()?;
        conn.execute(
            "INSERT INTO passbook_cards (
                id, message_id, conversation_id, kind, title, subtitle,
                payload_json, occurred_at_ms, is_dismissed
             ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)
             ON CONFLICT(id) DO UPDATE SET
                kind = excluded.kind,
                title = excluded.title,
                subtitle = excluded.subtitle,
                payload_json = excluded.payload_json,
                occurred_at_ms = excluded.occurred_at_ms,
                is_dismissed = excluded.is_dismissed",
            params![
                card.id,
                card.message_id,
                card.conversation_id,
                passbook_kind_to_str(card.kind),
                card.title,
                card.subtitle,
                payload_json,
                card.occurred_at_ms,
                bool_to_int(card.is_dismissed),
            ],
        )?;
        Ok(())
    }

    pub fn list_passbook_cards(
        &self,
        kind: Option<PassbookKind>,
        include_dismissed: bool,
    ) -> Result<Vec<PassbookCard>> {
        let conn = self.lock_conn()?;
        let mut clauses = Vec::new();
        let mut args = Vec::new();
        if let Some(k) = kind {
            clauses.push("kind = ?".to_string());
            args.push(Value::Text(passbook_kind_to_str(k).to_string()));
        }
        if !include_dismissed {
            clauses.push("is_dismissed = 0".to_string());
        }
        let where_sql = if clauses.is_empty() {
            String::new()
        } else {
            format!("WHERE {}", clauses.join(" AND "))
        };
        let sql = format!(
            "SELECT id, message_id, conversation_id, kind, title, subtitle,
                    payload_json, occurred_at_ms, is_dismissed
             FROM passbook_cards {where_sql}
             ORDER BY occurred_at_ms DESC"
        );
        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map(params_from_iter(args), row_to_passbook_card)?;
        collect_rows(rows)
    }

    pub fn dismiss_passbook_card(&self, id: &str, dismissed: bool) -> Result<()> {
        let conn = self.lock_conn()?;
        conn.execute(
            "UPDATE passbook_cards SET is_dismissed = ?1 WHERE id = ?2",
            params![bool_to_int(dismissed), id],
        )?;
        Ok(())
    }

    /// Aggregates `BankTransaction` passbook cards by currency for a UTC `(year, month)`.
    pub fn monthly_spend_summary(&self, year: i32, month: u32) -> Result<Vec<MonthlySpendSummary>> {
        if !(1..=12).contains(&month) {
            return Err(StorageError::Domain(DomainError::Validation(format!(
                "invalid month: {month}"
            ))));
        }
        let start = Utc
            .with_ymd_and_hms(year, month, 1, 0, 0, 0)
            .single()
            .ok_or_else(|| {
                StorageError::Domain(DomainError::Validation(format!(
                    "invalid year/month: {year}-{month}"
                )))
            })?;
        let (next_year, next_month) = if month == 12 {
            (year + 1, 1)
        } else {
            (year, month + 1)
        };
        let end = Utc
            .with_ymd_and_hms(next_year, next_month, 1, 0, 0, 0)
            .single()
            .ok_or_else(|| {
                StorageError::Domain(DomainError::Validation(format!(
                    "invalid next year/month: {next_year}-{next_month}"
                )))
            })?;

        let start_ms = start.timestamp_millis();
        let end_ms = end.timestamp_millis();

        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT payload_json FROM passbook_cards
             WHERE kind = 'bank_transaction'
               AND is_dismissed = 0
               AND occurred_at_ms >= ?1
               AND occurred_at_ms < ?2",
        )?;
        let rows = stmt.query_map(params![start_ms, end_ms], |r| r.get::<_, String>(0))?;

        let mut by_currency: BTreeMap<String, (f64, f64, u32)> = BTreeMap::new();
        for r in rows {
            let payload_json = r?;
            let payload: PassbookPayload = serde_json::from_str(&payload_json)?;
            if let PassbookPayload::BankTransaction {
                direction,
                currency,
                amount,
                ..
            } = payload
            {
                let key = currency.trim().to_ascii_uppercase();
                let entry = by_currency.entry(key).or_insert((0.0, 0.0, 0));
                match direction {
                    TransactionDirection::Debit => entry.0 += amount,
                    TransactionDirection::Credit => entry.1 += amount,
                }
                entry.2 += 1;
            }
        }

        Ok(by_currency
            .into_iter()
            .map(
                |(currency, (total_debit, total_credit, transaction_count))| MonthlySpendSummary {
                    year,
                    month,
                    currency,
                    total_debit,
                    total_credit,
                    transaction_count,
                },
            )
            .collect())
    }

    // ========================================================================
    // Spam Rules & Whitelist
    // ========================================================================

    pub fn upsert_spam_rule(&self, rule: &SpamRule) -> Result<()> {
        let conn = self.lock_conn()?;
        conn.execute(
            "INSERT INTO spam_rules (
                id, name, kind, target, pattern, case_sensitive, enabled,
                score_weight, preset_pack, created_at_ms
             ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)
             ON CONFLICT(id) DO UPDATE SET
                name = excluded.name,
                kind = excluded.kind,
                target = excluded.target,
                pattern = excluded.pattern,
                case_sensitive = excluded.case_sensitive,
                enabled = excluded.enabled,
                score_weight = excluded.score_weight,
                preset_pack = excluded.preset_pack",
            params![
                rule.id,
                rule.name,
                spam_rule_kind_to_str(rule.kind),
                spam_target_to_str(rule.target),
                rule.pattern,
                bool_to_int(rule.case_sensitive),
                bool_to_int(rule.enabled),
                rule.score_weight as i64,
                rule.preset_pack.map(spam_preset_to_str),
                rule.created_at_ms,
            ],
        )?;
        Ok(())
    }

    pub fn get_spam_rule(&self, id: &str) -> Result<Option<SpamRule>> {
        let conn = self.lock_conn()?;
        let row = conn
            .query_row(
                "SELECT id, name, kind, target, pattern, case_sensitive, enabled,
                        score_weight, preset_pack, created_at_ms
                 FROM spam_rules WHERE id = ?1",
                params![id],
                row_to_spam_rule,
            )
            .optional()?;
        Ok(row)
    }

    pub fn list_spam_rules(&self, enabled_only: bool) -> Result<Vec<SpamRule>> {
        let conn = self.lock_conn()?;
        let sql = if enabled_only {
            "SELECT id, name, kind, target, pattern, case_sensitive, enabled,
                    score_weight, preset_pack, created_at_ms
             FROM spam_rules WHERE enabled = 1 ORDER BY created_at_ms ASC, id ASC"
        } else {
            "SELECT id, name, kind, target, pattern, case_sensitive, enabled,
                    score_weight, preset_pack, created_at_ms
             FROM spam_rules ORDER BY created_at_ms ASC, id ASC"
        };
        let mut stmt = conn.prepare(sql)?;
        let rows = stmt.query_map([], row_to_spam_rule)?;
        collect_rows(rows)
    }

    pub fn delete_spam_rule(&self, id: &str) -> Result<()> {
        let conn = self.lock_conn()?;
        conn.execute("DELETE FROM spam_rules WHERE id = ?1", params![id])?;
        Ok(())
    }

    pub fn add_spam_whitelist(
        &self,
        address: &str,
        note: Option<&str>,
        added_at_ms: i64,
    ) -> Result<()> {
        let normalized = normalize_address(address);
        let conn = self.lock_conn()?;
        conn.execute(
            "INSERT INTO spam_whitelist (normalized_address, note, added_at_ms)
             VALUES (?1, ?2, ?3)
             ON CONFLICT(normalized_address) DO UPDATE SET
                 note = excluded.note,
                 added_at_ms = excluded.added_at_ms",
            params![normalized, note, added_at_ms],
        )?;
        Ok(())
    }

    pub fn remove_spam_whitelist(&self, address: &str) -> Result<()> {
        let normalized = normalize_address(address);
        let conn = self.lock_conn()?;
        conn.execute(
            "DELETE FROM spam_whitelist WHERE normalized_address = ?1",
            params![normalized],
        )?;
        Ok(())
    }

    pub fn is_whitelisted(&self, address: &str) -> Result<bool> {
        let normalized = normalize_address(address);
        let conn = self.lock_conn()?;
        let exists: bool = conn.query_row(
            "SELECT EXISTS(SELECT 1 FROM spam_whitelist WHERE normalized_address = ?1)",
            params![normalized],
            |r| r.get(0),
        )?;
        Ok(exists)
    }

    pub fn list_spam_whitelist(&self) -> Result<Vec<SpamWhitelistEntry>> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT normalized_address, note, added_at_ms
             FROM spam_whitelist ORDER BY added_at_ms DESC, normalized_address ASC",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok(SpamWhitelistEntry {
                normalized_address: r.get(0)?,
                note: r.get(1)?,
                added_at_ms: r.get(2)?,
            })
        })?;
        collect_rows(rows)
    }

    // ========================================================================
    // Scheduled Messages
    // ========================================================================

    pub fn upsert_scheduled_message(&self, msg: &ScheduledMessage) -> Result<()> {
        let recipients_json = serde_json::to_string(&msg.recipient_addresses)?;
        let conn = self.lock_conn()?;
        conn.execute(
            "INSERT INTO scheduled_messages (
                id, conversation_id, recipient_addresses_json, body, sim_subscription_id,
                transport, scheduled_for_ms, recurrence, is_active, last_sent_at_ms, created_at_ms
             ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)
             ON CONFLICT(id) DO UPDATE SET
                conversation_id = excluded.conversation_id,
                recipient_addresses_json = excluded.recipient_addresses_json,
                body = excluded.body,
                sim_subscription_id = excluded.sim_subscription_id,
                transport = excluded.transport,
                scheduled_for_ms = excluded.scheduled_for_ms,
                recurrence = excluded.recurrence,
                is_active = excluded.is_active,
                last_sent_at_ms = excluded.last_sent_at_ms",
            params![
                msg.id,
                msg.conversation_id,
                recipients_json,
                msg.body,
                msg.sim_subscription_id,
                transport_to_str(msg.transport),
                msg.scheduled_for_ms,
                recurrence_to_str(msg.recurrence),
                bool_to_int(msg.is_active),
                msg.last_sent_at_ms,
                msg.created_at_ms,
            ],
        )?;
        Ok(())
    }

    pub fn get_scheduled_message(&self, id: &str) -> Result<Option<ScheduledMessage>> {
        let conn = self.lock_conn()?;
        let row = conn
            .query_row(
                "SELECT id, conversation_id, recipient_addresses_json, body, sim_subscription_id,
                        transport, scheduled_for_ms, recurrence, is_active, last_sent_at_ms, created_at_ms
                 FROM scheduled_messages WHERE id = ?1",
                params![id],
                row_to_scheduled_message,
            )
            .optional()?;
        Ok(row)
    }

    pub fn list_scheduled_messages(&self, active_only: bool) -> Result<Vec<ScheduledMessage>> {
        let conn = self.lock_conn()?;
        let sql = if active_only {
            "SELECT id, conversation_id, recipient_addresses_json, body, sim_subscription_id,
                    transport, scheduled_for_ms, recurrence, is_active, last_sent_at_ms, created_at_ms
             FROM scheduled_messages WHERE is_active = 1 ORDER BY scheduled_for_ms ASC"
        } else {
            "SELECT id, conversation_id, recipient_addresses_json, body, sim_subscription_id,
                    transport, scheduled_for_ms, recurrence, is_active, last_sent_at_ms, created_at_ms
             FROM scheduled_messages ORDER BY scheduled_for_ms ASC"
        };
        let mut stmt = conn.prepare(sql)?;
        let rows = stmt.query_map([], row_to_scheduled_message)?;
        collect_rows(rows)
    }

    pub fn list_due_scheduled(&self, now_ms: i64) -> Result<Vec<ScheduledMessage>> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT id, conversation_id, recipient_addresses_json, body, sim_subscription_id,
                    transport, scheduled_for_ms, recurrence, is_active, last_sent_at_ms, created_at_ms
             FROM scheduled_messages
             WHERE is_active = 1 AND scheduled_for_ms <= ?1
             ORDER BY scheduled_for_ms ASC",
        )?;
        let rows = stmt.query_map(params![now_ms], row_to_scheduled_message)?;
        collect_rows(rows)
    }

    /// Marks a scheduled message as sent; disables `Once` jobs or advances `scheduled_for_ms` for recurring jobs.
    pub fn mark_scheduled_sent(
        &self,
        id: &str,
        sent_at_ms: i64,
    ) -> Result<Option<ScheduledMessage>> {
        let conn = self.lock_conn()?;
        let tx = conn.unchecked_transaction()?;
        let Some(mut msg) = tx
            .query_row(
                "SELECT id, conversation_id, recipient_addresses_json, body, sim_subscription_id,
                        transport, scheduled_for_ms, recurrence, is_active, last_sent_at_ms, created_at_ms
                 FROM scheduled_messages WHERE id = ?1",
                params![id],
                row_to_scheduled_message,
            )
            .optional()?
        else {
            return Ok(None);
        };

        msg.last_sent_at_ms = Some(sent_at_ms);
        match next_occurrence_ms(msg.scheduled_for_ms, msg.recurrence) {
            Some(next_ms) => {
                msg.scheduled_for_ms = next_ms;
                msg.is_active = true;
            }
            None => {
                msg.is_active = false;
            }
        }

        tx.execute(
            "UPDATE scheduled_messages
             SET scheduled_for_ms = ?1, is_active = ?2, last_sent_at_ms = ?3
             WHERE id = ?4",
            params![
                msg.scheduled_for_ms,
                bool_to_int(msg.is_active),
                msg.last_sent_at_ms,
                id
            ],
        )?;
        tx.commit()?;
        Ok(Some(msg))
    }

    pub fn delete_scheduled_message(&self, id: &str) -> Result<()> {
        let conn = self.lock_conn()?;
        conn.execute("DELETE FROM scheduled_messages WHERE id = ?1", params![id])?;
        Ok(())
    }

    // ========================================================================
    // Thread Customizations & Generic App Settings KV
    // ========================================================================

    pub fn upsert_thread_customization(&self, custom: &ThreadCustomization) -> Result<()> {
        let vib_json = custom
            .vibration_pattern
            .as_ref()
            .map(serde_json::to_string)
            .transpose()?;
        let conn = self.lock_conn()?;
        conn.execute(
            "INSERT INTO thread_customizations (
                conversation_id, bubble_outgoing_argb, bubble_incoming_argb, wallpaper_uri,
                ringtone_uri, vibration_pattern_json, repeat_reminder_minutes,
                repeat_reminder_max_count, is_vip, default_sim_subscription_id,
                preferred_transport, redaction_override
             ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)
             ON CONFLICT(conversation_id) DO UPDATE SET
                bubble_outgoing_argb = excluded.bubble_outgoing_argb,
                bubble_incoming_argb = excluded.bubble_incoming_argb,
                wallpaper_uri = excluded.wallpaper_uri,
                ringtone_uri = excluded.ringtone_uri,
                vibration_pattern_json = excluded.vibration_pattern_json,
                repeat_reminder_minutes = excluded.repeat_reminder_minutes,
                repeat_reminder_max_count = excluded.repeat_reminder_max_count,
                is_vip = excluded.is_vip,
                default_sim_subscription_id = excluded.default_sim_subscription_id,
                preferred_transport = excluded.preferred_transport,
                redaction_override = excluded.redaction_override",
            params![
                custom.conversation_id,
                custom.bubble_outgoing_argb,
                custom.bubble_incoming_argb,
                custom.wallpaper_uri,
                custom.ringtone_uri,
                vib_json,
                custom.repeat_reminder_minutes.map(|v| v as i64),
                custom.repeat_reminder_max_count.map(|v| v as i64),
                bool_to_int(custom.is_vip),
                custom.default_sim_subscription_id,
                custom.preferred_transport.map(transport_to_str),
                custom.redaction_override.map(redaction_to_str),
            ],
        )?;
        Ok(())
    }

    pub fn get_thread_customization(
        &self,
        conversation_id: &str,
    ) -> Result<Option<ThreadCustomization>> {
        let conn = self.lock_conn()?;
        let row = conn
            .query_row(
                "SELECT conversation_id, bubble_outgoing_argb, bubble_incoming_argb, wallpaper_uri,
                        ringtone_uri, vibration_pattern_json, repeat_reminder_minutes,
                        repeat_reminder_max_count, is_vip, default_sim_subscription_id,
                        preferred_transport, redaction_override
                 FROM thread_customizations WHERE conversation_id = ?1",
                params![conversation_id],
                row_to_thread_customization,
            )
            .optional()?;
        Ok(row)
    }

    pub fn list_thread_customizations(&self) -> Result<Vec<ThreadCustomization>> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT conversation_id, bubble_outgoing_argb, bubble_incoming_argb, wallpaper_uri,
                    ringtone_uri, vibration_pattern_json, repeat_reminder_minutes,
                    repeat_reminder_max_count, is_vip, default_sim_subscription_id,
                    preferred_transport, redaction_override
             FROM thread_customizations ORDER BY conversation_id ASC",
        )?;
        let rows = stmt.query_map([], row_to_thread_customization)?;
        collect_rows(rows)
    }

    pub fn delete_thread_customization(&self, conversation_id: &str) -> Result<()> {
        let conn = self.lock_conn()?;
        conn.execute(
            "DELETE FROM thread_customizations WHERE conversation_id = ?1",
            params![conversation_id],
        )?;
        Ok(())
    }

    pub fn set_setting(&self, key: &str, value: &str) -> Result<()> {
        let conn = self.lock_conn()?;
        set_setting_tx(&conn, key, value)
    }

    pub fn get_setting(&self, key: &str) -> Result<Option<String>> {
        let conn = self.lock_conn()?;
        get_setting_tx(&conn, key)
    }

    pub fn delete_setting(&self, key: &str) -> Result<()> {
        let conn = self.lock_conn()?;
        conn.execute("DELETE FROM app_settings WHERE key = ?1", params![key])?;
        Ok(())
    }

    pub fn list_settings(&self) -> Result<Vec<(String, String)>> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare("SELECT key, value FROM app_settings ORDER BY key ASC")?;
        let rows = stmt.query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?;
        collect_rows(rows)
    }

    // ========================================================================
    // RCS Session State KV Persistence
    // ========================================================================

    pub fn save_rcs_session(
        &self,
        session_key: &str,
        state_json: &str,
        updated_at_ms: i64,
    ) -> Result<()> {
        let conn = self.lock_conn()?;
        conn.execute(
            "INSERT INTO rcs_sessions (session_key, state_json, updated_at_ms)
             VALUES (?1, ?2, ?3)
             ON CONFLICT(session_key) DO UPDATE SET
                 state_json = excluded.state_json,
                 updated_at_ms = excluded.updated_at_ms",
            params![session_key, state_json, updated_at_ms],
        )?;
        Ok(())
    }

    pub fn load_rcs_session(&self, session_key: &str) -> Result<Option<RcsSessionRecord>> {
        let conn = self.lock_conn()?;
        let row = conn
            .query_row(
                "SELECT session_key, state_json, updated_at_ms
                 FROM rcs_sessions WHERE session_key = ?1",
                params![session_key],
                |r| {
                    Ok(RcsSessionRecord {
                        session_key: r.get(0)?,
                        state_json: r.get(1)?,
                        updated_at_ms: r.get(2)?,
                    })
                },
            )
            .optional()?;
        Ok(row)
    }

    pub fn list_rcs_sessions(&self) -> Result<Vec<RcsSessionRecord>> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT session_key, state_json, updated_at_ms
             FROM rcs_sessions ORDER BY updated_at_ms DESC, session_key ASC",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok(RcsSessionRecord {
                session_key: r.get(0)?,
                state_json: r.get(1)?,
                updated_at_ms: r.get(2)?,
            })
        })?;
        collect_rows(rows)
    }

    pub fn delete_rcs_session(&self, session_key: &str) -> Result<()> {
        let conn = self.lock_conn()?;
        conn.execute(
            "DELETE FROM rcs_sessions WHERE session_key = ?1",
            params![session_key],
        )?;
        Ok(())
    }

    // ========================================================================
    // Per-Chat Vault (Argon2id + ChaCha20-Poly1305)
    // ========================================================================

    pub fn is_vault_configured(&self) -> Result<bool> {
        let conn = self.lock_conn()?;
        Ok(get_setting_tx(&conn, SETTING_VAULT_SALT)?.is_some()
            && get_setting_tx(&conn, SETTING_VAULT_VERIFIER)?.is_some())
    }

    pub fn is_vault_unlocked(&self) -> bool {
        self.vault_key
            .lock()
            .map(|g| g.is_some())
            .unwrap_or(false)
    }

    /// Initializes the vault (on first use) or unlocks an existing vault using Argon2id.
    /// Rejects wrong passphrases without overwriting existing vault metadata.
    pub fn unlock_vault(&self, passphrase: &str) -> Result<()> {
        let conn = self.lock_conn()?;
        let existing_salt = get_setting_tx(&conn, SETTING_VAULT_SALT)?;
        let existing_verifier = get_setting_tx(&conn, SETTING_VAULT_VERIFIER)?;

        let derived = match (existing_salt, existing_verifier) {
            (Some(salt_b64), Some(verifier_b64)) => {
                let kdf = match get_setting_tx(&conn, SETTING_VAULT_KDF_PARAMS)? {
                    Some(json) => serde_json::from_str::<VaultKdfParams>(&json)?,
                    None => VaultKdfParams::default(),
                };
                let salt = vault::decode_salt(&salt_b64)?;
                let key = vault::derive_key(passphrase, &salt, kdf)?;
                vault::verify_verifier_b64(&key, &verifier_b64)?;
                key
            }
            _ => {
                let kdf = VaultKdfParams::default();
                let salt = vault::generate_salt();
                let key = vault::derive_key(passphrase, &salt, kdf)?;
                let verifier_b64 = vault::create_verifier_b64(&key)?;
                let kdf_json = serde_json::to_string(&kdf)?;
                let tx = conn.unchecked_transaction()?;
                set_setting_tx(&tx, SETTING_VAULT_SALT, &vault::encode_salt(&salt))?;
                set_setting_tx(&tx, SETTING_VAULT_VERIFIER, &verifier_b64)?;
                set_setting_tx(&tx, SETTING_VAULT_KDF_PARAMS, &kdf_json)?;
                tx.commit()?;
                key
            }
        };

        let mut guard = self
            .vault_key
            .lock()
            .map_err(|_| StorageError::Domain(DomainError::Storage("vault mutex poisoned".into())))?;
        *guard = Some(derived);
        Ok(())
    }

    /// Locks the vault and drops the in-memory `VaultKey` (zeroized automatically via `ZeroizeOnDrop`).
    pub fn lock_vault(&self) {
        if let Ok(mut guard) = self.vault_key.lock() {
            *guard = None;
        }
    }

    pub fn encrypt_text_with_vault(&self, plaintext: &str) -> Result<String> {
        let guard = self
            .vault_key
            .lock()
            .map_err(|_| StorageError::Domain(DomainError::Storage("vault mutex poisoned".into())))?;
        let key = guard
            .as_ref()
            .ok_or_else(|| StorageError::Domain(DomainError::Unauthorized("vault is locked".into())))?;
        Ok(vault::encrypt_text(key, plaintext)?)
    }

    pub fn decrypt_text_with_vault(&self, encoded: &str) -> Result<String> {
        let guard = self
            .vault_key
            .lock()
            .map_err(|_| StorageError::Domain(DomainError::Storage("vault mutex poisoned".into())))?;
        let key = guard
            .as_ref()
            .ok_or_else(|| StorageError::Domain(DomainError::Unauthorized("vault is locked".into())))?;
        Ok(vault::decrypt_text(key, encoded)?)
    }

    pub fn encrypt_bytes_with_vault(&self, plaintext: &[u8]) -> Result<Vec<u8>> {
        let guard = self
            .vault_key
            .lock()
            .map_err(|_| StorageError::Domain(DomainError::Storage("vault mutex poisoned".into())))?;
        let key = guard
            .as_ref()
            .ok_or_else(|| StorageError::Domain(DomainError::Unauthorized("vault is locked".into())))?;
        Ok(vault::encrypt_bytes(key, plaintext)?)
    }

    pub fn decrypt_bytes_with_vault(&self, payload: &[u8]) -> Result<Vec<u8>> {
        let guard = self
            .vault_key
            .lock()
            .map_err(|_| StorageError::Domain(DomainError::Storage("vault mutex poisoned".into())))?;
        let key = guard
            .as_ref()
            .ok_or_else(|| StorageError::Domain(DomainError::Unauthorized("vault is locked".into())))?;
        Ok(vault::decrypt_bytes(key, payload)?)
    }

    /// Locks or unlocks a conversation in the per-chat vault.
    ///
    /// When `locked == true`, encrypts every plaintext message body in the conversation using
    /// ChaCha20-Poly1305 (bound to `message_id` via AAD), strips it from the FTS5 index via
    /// trigger, and redacts `last_message_preview`.
    /// When `locked == false`, decrypts every encrypted message body, restores FTS5 indexing,
    /// and rebuilds `last_message_preview`.
    pub fn set_vault_locked(&self, conversation_id: &str, locked: bool) -> Result<u32> {
        let key_guard = self
            .vault_key
            .lock()
            .map_err(|_| StorageError::Domain(DomainError::Storage("vault mutex poisoned".into())))?;
        let key = key_guard
            .as_ref()
            .ok_or_else(|| StorageError::Domain(DomainError::Unauthorized("vault is locked".into())))?;

        let conn = self.lock_conn()?;
        let tx = conn.unchecked_transaction()?;

        let exists: bool = tx.query_row(
            "SELECT EXISTS(SELECT 1 FROM conversations WHERE id = ?1)",
            params![conversation_id],
            |r| r.get(0),
        )?;
        if !exists {
            return Err(StorageError::Domain(DomainError::NotFound(format!(
                "conversation {conversation_id}"
            ))));
        }

        let target_flag = if locked { 0i64 } else { 1i64 };
        let mut rows_to_update: Vec<(String, String)> = Vec::new();
        {
            let mut stmt = tx.prepare(
                "SELECT id, body FROM messages WHERE conversation_id = ?1 AND is_vault_encrypted = ?2",
            )?;
            let rows = stmt.query_map(params![conversation_id, target_flag], |r| {
                Ok((r.get(0)?, r.get(1)?))
            })?;
            for r in rows {
                rows_to_update.push(r?);
            }
        }

        let mut transformed = 0u32;
        for (msg_id, body) in rows_to_update {
            let new_body = if locked {
                vault::encrypt_text_with_aad(key, &body, msg_id.as_bytes())?
            } else {
                vault::decrypt_text_with_aad(key, &body, msg_id.as_bytes())?
            };
            let new_flag = bool_to_int(locked);
            tx.execute(
                "UPDATE messages SET body = ?1, is_vault_encrypted = ?2 WHERE id = ?3",
                params![new_body, new_flag, msg_id],
            )?;
            transformed += 1;
        }

        tx.execute(
            "UPDATE conversations SET is_vault_locked = ?1 WHERE id = ?2",
            params![bool_to_int(locked), conversation_id],
        )?;
        refresh_conversation_summary_tx(&tx, conversation_id)?;

        tx.commit()?;
        Ok(transformed)
    }

    // ========================================================================
    // Entity Indexing (Internal Search Algorithm for Volume-Rocker Selector)
    // ========================================================================

    pub fn upsert_indexed_entities(
        &self,
        message_id: &str,
        entities: &[IndexedEntity],
    ) -> Result<()> {
        let mut conn = self.lock_conn()?;
        let tx = conn.transaction()?;
        tx.execute(
            "DELETE FROM indexed_entities WHERE message_id = ?1",
            params![message_id],
        )?;
        for ent in entities {
            tx.execute(
                "INSERT INTO indexed_entities (
                    id, message_id, conversation_id, conversation_title, kind,
                    value, display_label, context_snippet, timestamp_ms, score
                 ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)
                 ON CONFLICT(id) DO UPDATE SET
                    conversation_title = excluded.conversation_title,
                    display_label = excluded.display_label,
                    context_snippet = excluded.context_snippet,
                    timestamp_ms = excluded.timestamp_ms,
                    score = excluded.score",
                params![
                    ent.id,
                    ent.message_id,
                    ent.conversation_id,
                    ent.conversation_title,
                    ent.kind.as_str(),
                    ent.value,
                    ent.display_label,
                    ent.context_snippet,
                    ent.timestamp_ms,
                    ent.score as f64,
                ],
            )?;
        }
        tx.commit()?;
        Ok(())
    }

    pub fn query_indexed_entities(
        &self,
        kind: Option<IndexedEntityKind>,
        query: &str,
        limit: u32,
    ) -> Result<Vec<IndexedEntity>> {
        let conn = self.lock_conn()?;
        let trimmed = query.trim();
        let lim = limit.clamp(1, 500) as i64;
        let kind_str = kind.map(|k| k.as_str().to_string());

        let row_mapper = |r: &Row<'_>| -> rusqlite::Result<IndexedEntity> {
            let kind_raw: String = r.get(4)?;
            Ok(IndexedEntity {
                id: r.get(0)?,
                message_id: r.get(1)?,
                conversation_id: r.get(2)?,
                conversation_title: r.get(3)?,
                kind: IndexedEntityKind::from_str_lossy(&kind_raw)
                    .unwrap_or(IndexedEntityKind::Code),
                value: r.get(5)?,
                display_label: r.get(6)?,
                context_snippet: r.get(7)?,
                timestamp_ms: r.get(8)?,
                score: r.get::<_, f64>(9)? as f32,
            })
        };

        if trimmed.is_empty() {
            let mut stmt = if kind_str.is_some() {
                conn.prepare(
                    "SELECT id, message_id, conversation_id, conversation_title, kind,
                            value, display_label, context_snippet, timestamp_ms, score
                     FROM indexed_entities
                     WHERE kind = ?1
                     ORDER BY timestamp_ms DESC
                     LIMIT ?2",
                )?
            } else {
                conn.prepare(
                    "SELECT id, message_id, conversation_id, conversation_title, kind,
                            value, display_label, context_snippet, timestamp_ms, score
                     FROM indexed_entities
                     ORDER BY timestamp_ms DESC
                     LIMIT ?1",
                )?
            };
            return if let Some(k) = kind_str {
                let rows = stmt.query_map(params![k, lim], row_mapper)?;
                collect_rows(rows)
            } else {
                let rows = stmt.query_map(params![lim], row_mapper)?;
                collect_rows(rows)
            };
        }

        if let Some(fts_query) = build_safe_fts5_query(trimmed) {
            let mut sql = String::from(
                "SELECT e.id, e.message_id, e.conversation_id, e.conversation_title, e.kind,
                        e.value, e.display_label, e.context_snippet, e.timestamp_ms,
                        (-bm25(indexed_entities_fts) + 1.0) AS rank_score
                 FROM indexed_entities_fts
                 JOIN indexed_entities e ON e.seq = indexed_entities_fts.rowid
                 WHERE indexed_entities_fts MATCH ?1",
            );
            let mut bind_vals: Vec<Value> = vec![Value::Text(fts_query)];
            if let Some(k) = kind_str {
                sql.push_str(" AND e.kind = ?2 ORDER BY rank_score DESC, e.timestamp_ms DESC LIMIT ?3");
                bind_vals.push(Value::Text(k));
                bind_vals.push(Value::Integer(lim));
            } else {
                sql.push_str(" ORDER BY rank_score DESC, e.timestamp_ms DESC LIMIT ?2");
                bind_vals.push(Value::Integer(lim));
            }
            let mut stmt = conn.prepare(&sql)?;
            let rows = stmt.query_map(params_from_iter(bind_vals), row_mapper)?;
            collect_rows(rows)
        } else {
            let like = format!("%{}%", trimmed.replace('\\', "\\\\").replace('%', "\\%").replace('_', "\\_"));
            let mut stmt = if kind_str.is_some() {
                conn.prepare(
                    "SELECT id, message_id, conversation_id, conversation_title, kind,
                            value, display_label, context_snippet, timestamp_ms, score
                     FROM indexed_entities
                     WHERE kind = ?1 AND (value LIKE ?2 ESCAPE '\\' OR display_label LIKE ?2 ESCAPE '\\' OR context_snippet LIKE ?2 ESCAPE '\\')
                     ORDER BY timestamp_ms DESC
                     LIMIT ?3",
                )?
            } else {
                conn.prepare(
                    "SELECT id, message_id, conversation_id, conversation_title, kind,
                            value, display_label, context_snippet, timestamp_ms, score
                     FROM indexed_entities
                     WHERE value LIKE ?1 ESCAPE '\\' OR display_label LIKE ?1 ESCAPE '\\' OR context_snippet LIKE ?1 ESCAPE '\\'
                     ORDER BY timestamp_ms DESC
                     LIMIT ?2",
                )?
            };
            if let Some(k) = kind_str {
                let rows = stmt.query_map(params![k, like, lim], row_mapper)?;
                collect_rows(rows)
            } else {
                let rows = stmt.query_map(params![like, lim], row_mapper)?;
                collect_rows(rows)
            }
        }
    }

    pub fn list_index_bucket_counts(&self) -> Result<Vec<IndexBucketSummary>> {
        let conn = self.lock_conn()?;
        let mut stmt = conn.prepare(
            "SELECT kind, COUNT(*) FROM indexed_entities GROUP BY kind ORDER BY COUNT(*) DESC",
        )?;
        let rows = stmt.query_map([], |r| {
            let k: String = r.get(0)?;
            let count: i64 = r.get(1)?;
            Ok((k, count as u32))
        })?;
        let mut out = Vec::new();
        for row in rows {
            let (k, count) = row?;
            if let Some(kind) = IndexedEntityKind::from_str_lossy(&k) {
                out.push(IndexBucketSummary { kind, count });
            }
        }
        let folder_count: i64 = conn.query_row("SELECT COUNT(*) FROM folders", [], |r| r.get(0))?;
        out.push(IndexBucketSummary {
            kind: IndexedEntityKind::Folder,
            count: folder_count as u32,
        });
        Ok(out)
    }
}

// ============================================================================
// Internal SQL Helpers
// ============================================================================

fn upsert_conversation_tx(conn: &Connection, conv: &Conversation) -> Result<()> {
    let participants_json = serde_json::to_string(&conv.participants)?;
    conn.execute(
        "INSERT INTO conversations (
            id, android_thread_id, participants_json, display_name, is_group,
            category, category_manual_override, contact_tag, is_pinned, pin_order,
            is_archived, is_muted, mute_until_ms, is_vault_locked, unread_count,
            last_message_id, last_message_preview, last_message_at_ms, last_sim_slot,
            last_transport, rcs_capable, rcs_group_id, draft_text, deleted_at_ms
         ) VALUES (
            ?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12,
            ?13, ?14, ?15, ?16, ?17, ?18, ?19, ?20, ?21, ?22, ?23, ?24
         )
         ON CONFLICT(id) DO UPDATE SET
            android_thread_id = excluded.android_thread_id,
            participants_json = excluded.participants_json,
            display_name = excluded.display_name,
            is_group = excluded.is_group,
            category = excluded.category,
            category_manual_override = excluded.category_manual_override,
            contact_tag = excluded.contact_tag,
            is_pinned = excluded.is_pinned,
            pin_order = excluded.pin_order,
            is_archived = excluded.is_archived,
            is_muted = excluded.is_muted,
            mute_until_ms = excluded.mute_until_ms,
            is_vault_locked = excluded.is_vault_locked,
            unread_count = excluded.unread_count,
            last_message_id = excluded.last_message_id,
            last_message_preview = excluded.last_message_preview,
            last_message_at_ms = excluded.last_message_at_ms,
            last_sim_slot = excluded.last_sim_slot,
            last_transport = excluded.last_transport,
            rcs_capable = excluded.rcs_capable,
            rcs_group_id = excluded.rcs_group_id,
            draft_text = excluded.draft_text,
            deleted_at_ms = excluded.deleted_at_ms",
        params![
            conv.id,
            conv.android_thread_id,
            participants_json,
            conv.display_name,
            bool_to_int(conv.is_group),
            conv.category.as_str(),
            bool_to_int(conv.category_manual_override),
            conv.contact_tag,
            bool_to_int(conv.is_pinned),
            conv.pin_order,
            bool_to_int(conv.is_archived),
            bool_to_int(conv.is_muted),
            conv.mute_until_ms,
            bool_to_int(conv.is_vault_locked),
            conv.unread_count as i64,
            conv.last_message_id,
            conv.last_message_preview,
            conv.last_message_at_ms,
            conv.last_sim_slot,
            transport_to_str(conv.last_transport),
            bool_to_int(conv.rcs_capable),
            conv.rcs_group_id,
            conv.draft_text,
            conv.deleted_at_ms,
        ],
    )?;

    if !conv.folder_ids.is_empty() {
        for fid in &conv.folder_ids {
            conn.execute(
                "INSERT OR IGNORE INTO conversation_folders (conversation_id, folder_id)
                 VALUES (?1, ?2)",
                params![conv.id, fid],
            )?;
        }
    }
    Ok(())
}

fn insert_message_row_tx(conn: &Connection, msg: &Message) -> Result<bool> {
    let recipients_json = serde_json::to_string(&msg.recipient_addresses)?;
    let changes = conn.execute(
        "INSERT OR IGNORE INTO messages (
            id, conversation_id, android_msg_id, rcs_message_id, sender_address,
            recipient_addresses_json, body, direction, status, transport,
            sent_at_ms, received_at_ms, sim_subscription_id, sim_slot,
            is_read, is_starred, is_vault_encrypted, edited_at_ms,
            reply_to_message_id, deleted_at_ms, dedup_key, error_message
         ) VALUES (
            ?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10,
            ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19, ?20, ?21, ?22
         )",
        params![
            msg.id,
            msg.conversation_id,
            msg.android_msg_id,
            msg.rcs_message_id,
            msg.sender_address,
            recipients_json,
            msg.body,
            direction_to_str(msg.direction),
            status_to_str(msg.status),
            transport_to_str(msg.transport),
            msg.timestamps.sent_at_ms,
            msg.timestamps.received_at_ms,
            msg.sim_subscription_id,
            msg.sim_slot,
            bool_to_int(msg.is_read),
            bool_to_int(msg.is_starred),
            bool_to_int(msg.is_vault_encrypted),
            msg.edited_at_ms,
            msg.reply_to_message_id,
            msg.deleted_at_ms,
            msg.dedup_key,
            msg.error_message,
        ],
    )?;
    Ok(changes > 0)
}

fn upsert_attachment_tx(conn: &Connection, att: &Attachment) -> Result<()> {
    conn.execute(
        "INSERT OR REPLACE INTO attachments (
            id, message_id, mime_type, file_name, local_uri, byte_size,
            thumbnail_uri, width, height, duration_ms, is_encrypted
         ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)",
        params![
            att.id,
            att.message_id,
            att.mime_type,
            att.file_name,
            att.local_uri,
            att.byte_size as i64,
            att.thumbnail_uri,
            att.width.map(|v| v as i64),
            att.height.map(|v| v as i64),
            att.duration_ms.map(|v| v as i64),
            bool_to_int(att.is_encrypted),
        ],
    )?;
    Ok(())
}

fn upsert_reaction_tx(conn: &Connection, rx: &Reaction) -> Result<()> {
    conn.execute(
        "INSERT OR REPLACE INTO reactions (
            id, message_id, emoji, sender, source, created_at_ms
         ) VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
        params![
            rx.id,
            rx.message_id,
            rx.emoji,
            rx.sender,
            reaction_source_to_str(rx.source),
            rx.created_at_ms,
        ],
    )?;
    Ok(())
}

fn load_message_by_dedup_key(conn: &Connection, dedup_key: &str) -> Result<Option<Message>> {
    let msg = conn
        .query_row(
            "SELECT id, conversation_id, android_msg_id, rcs_message_id, sender_address,
                    recipient_addresses_json, body, direction, status, transport,
                    sent_at_ms, received_at_ms, sim_subscription_id, sim_slot,
                    is_read, is_starred, is_vault_encrypted, edited_at_ms,
                    reply_to_message_id, deleted_at_ms, dedup_key, error_message
             FROM messages WHERE dedup_key = ?1",
            params![dedup_key],
            row_to_message,
        )
        .optional()?;
    match msg {
        Some(mut m) => {
            m.attachments = load_attachments_for(conn, &m.id)?;
            m.reactions = load_reactions_for(conn, &m.id)?;
            Ok(Some(m))
        }
        None => Ok(None),
    }
}

fn refresh_conversation_summary_tx(conn: &Connection, conversation_id: &str) -> Result<()> {
    let is_vault_locked: Option<bool> = conn
        .query_row(
            "SELECT is_vault_locked FROM conversations WHERE id = ?1",
            params![conversation_id],
            |r| Ok(r.get::<_, i64>(0)? != 0),
        )
        .optional()?;
    let Some(is_vault_locked) = is_vault_locked else {
        return Ok(());
    };

    let latest: Option<(String, String, i64, Option<i32>, String, bool)> = conn
        .query_row(
            "SELECT id, body, sent_at_ms, sim_slot, transport, is_vault_encrypted
             FROM messages
             WHERE conversation_id = ?1 AND deleted_at_ms IS NULL
             ORDER BY sent_at_ms DESC, seq DESC
             LIMIT 1",
            params![conversation_id],
            |r| {
                Ok((
                    r.get(0)?,
                    r.get(1)?,
                    r.get(2)?,
                    r.get(3)?,
                    r.get(4)?,
                    r.get::<_, i64>(5)? != 0,
                ))
            },
        )
        .optional()?;

    match latest {
        Some((msg_id, body, sent_at_ms, sim_slot, transport, is_encrypted)) => {
            let preview = if is_vault_locked || is_encrypted {
                "Locked message".to_string()
            } else {
                truncate_chars(&body, 140)
            };
            conn.execute(
                "UPDATE conversations
                 SET last_message_id = ?1,
                     last_message_preview = ?2,
                     last_message_at_ms = ?3,
                     last_sim_slot = ?4,
                     last_transport = ?5
                 WHERE id = ?6",
                params![msg_id, preview, sent_at_ms, sim_slot, transport, conversation_id],
            )?;
        }
        None => {
            conn.execute(
                "UPDATE conversations
                 SET last_message_id = NULL,
                     last_message_preview = ''
                 WHERE id = ?1",
                params![conversation_id],
            )?;
        }
    }
    Ok(())
}

fn recalc_unread_tx(conn: &Connection, conversation_id: &str) -> Result<u32> {
    let unread: i64 = conn.query_row(
        "SELECT COUNT(*) FROM messages
         WHERE conversation_id = ?1
           AND direction = 'incoming'
           AND is_read = 0
           AND deleted_at_ms IS NULL",
        params![conversation_id],
        |r| r.get(0),
    )?;
    conn.execute(
        "UPDATE conversations SET unread_count = ?1 WHERE id = ?2",
        params![unread, conversation_id],
    )?;
    Ok(unread as u32)
}

fn load_conversation_folder_ids(conn: &Connection, conversation_id: &str) -> Result<Vec<String>> {
    let mut stmt = conn.prepare(
        "SELECT folder_id FROM conversation_folders WHERE conversation_id = ?1 ORDER BY folder_id ASC",
    )?;
    let rows = stmt.query_map(params![conversation_id], |r| r.get(0))?;
    collect_rows(rows)
}

fn load_attachments_for(conn: &Connection, message_id: &str) -> Result<Vec<Attachment>> {
    let mut stmt = conn.prepare(
        "SELECT id, message_id, mime_type, file_name, local_uri, byte_size,
                thumbnail_uri, width, height, duration_ms, is_encrypted
         FROM attachments WHERE message_id = ?1 ORDER BY id ASC",
    )?;
    let rows = stmt.query_map(params![message_id], row_to_attachment)?;
    collect_rows(rows)
}

fn load_reactions_for(conn: &Connection, message_id: &str) -> Result<Vec<Reaction>> {
    let mut stmt = conn.prepare(
        "SELECT id, message_id, emoji, sender, source, created_at_ms
         FROM reactions WHERE message_id = ?1 ORDER BY created_at_ms ASC, id ASC",
    )?;
    let rows = stmt.query_map(params![message_id], row_to_reaction)?;
    collect_rows(rows)
}

fn load_all_attachments_map(conn: &Connection) -> Result<BTreeMap<String, Vec<Attachment>>> {
    let mut stmt = conn.prepare(
        "SELECT id, message_id, mime_type, file_name, local_uri, byte_size,
                thumbnail_uri, width, height, duration_ms, is_encrypted
         FROM attachments ORDER BY id ASC",
    )?;
    let rows = stmt.query_map([], row_to_attachment)?;
    let mut map: BTreeMap<String, Vec<Attachment>> = BTreeMap::new();
    for r in rows {
        let att = r?;
        map.entry(att.message_id.clone()).or_default().push(att);
    }
    Ok(map)
}

fn load_all_reactions_map(conn: &Connection) -> Result<BTreeMap<String, Vec<Reaction>>> {
    let mut stmt = conn.prepare(
        "SELECT id, message_id, emoji, sender, source, created_at_ms
         FROM reactions ORDER BY created_at_ms ASC, id ASC",
    )?;
    let rows = stmt.query_map([], row_to_reaction)?;
    let mut map: BTreeMap<String, Vec<Reaction>> = BTreeMap::new();
    for r in rows {
        let rx = r?;
        map.entry(rx.message_id.clone()).or_default().push(rx);
    }
    Ok(map)
}

fn set_setting_tx(conn: &Connection, key: &str, value: &str) -> Result<()> {
    conn.execute(
        "INSERT INTO app_settings (key, value) VALUES (?1, ?2)
         ON CONFLICT(key) DO UPDATE SET value = excluded.value",
        params![key, value],
    )?;
    Ok(())
}

fn get_setting_tx(conn: &Connection, key: &str) -> Result<Option<String>> {
    let v = conn
        .query_row(
            "SELECT value FROM app_settings WHERE key = ?1",
            params![key],
            |r| r.get(0),
        )
        .optional()?;
    Ok(v)
}

// ============================================================================
// FTS5 Query Sanitizer
// ============================================================================

/// Builds a syntax-safe FTS5 query string from arbitrary user input.
/// Every token is double-quoted with internal quotes doubled, preventing FTS5 injection
/// or crashes from reserved operators (`AND`, `OR`, `NOT`, `NEAR`), parens, colons, `*`, etc.
/// Returns `None` if no alphanumeric/searchable tokens exist (caller should skip MATCH or fall back to LIKE).
pub fn build_safe_fts5_query(raw: &str) -> Option<String> {
    let tokens: Vec<String> = raw
        .split_whitespace()
        .filter(|t| t.chars().any(|c| c.is_alphanumeric()))
        .map(|t| {
            let escaped = t.replace('"', "\"\"");
            format!("\"{escaped}\"*")
        })
        .collect();
    if tokens.is_empty() {
        None
    } else {
        Some(tokens.join(" "))
    }
}

fn escape_like(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for c in raw.chars() {
        match c {
            '\\' | '%' | '_' => {
                out.push('\\');
                out.push(c);
            }
            other => out.push(other),
        }
    }
    out
}

fn truncate_chars(s: &str, max_chars: usize) -> String {
    let mut chars = s.chars();
    let mut out: String = chars.by_ref().take(max_chars).collect();
    if chars.next().is_some() {
        out.push('…');
    }
    out
}

fn next_occurrence_ms(current_ms: i64, recurrence: Recurrence) -> Option<i64> {
    match recurrence {
        Recurrence::Once => None,
        Recurrence::Daily => Some(current_ms + 24 * 60 * 60 * 1000),
        Recurrence::Weekly => Some(current_ms + 7 * 24 * 60 * 60 * 1000),
        Recurrence::Monthly => {
            let dt: DateTime<Utc> = Utc.timestamp_millis_opt(current_ms).single()?;
            let next = dt.checked_add_months(Months::new(1))?;
            Some(next.timestamp_millis())
        }
        Recurrence::Yearly => {
            let dt: DateTime<Utc> = Utc.timestamp_millis_opt(current_ms).single()?;
            let next = dt.checked_add_months(Months::new(12))?;
            // Preserve valid leap-day behavior handled by chrono's checked_add_months.
            let _ = next.year();
            Some(next.timestamp_millis())
        }
    }
}

// ============================================================================
// Row Mappers & Enum Conversions
// ============================================================================

fn collect_rows<T>(
    rows: rusqlite::MappedRows<'_, impl FnMut(&Row<'_>) -> rusqlite::Result<T>>,
) -> Result<Vec<T>> {
    let mut out = Vec::new();
    for r in rows {
        out.push(r?);
    }
    Ok(out)
}

fn row_to_conversation(r: &Row<'_>) -> rusqlite::Result<Conversation> {
    let participants_json: String = r.get(2)?;
    let participants: Vec<String> = serde_json::from_str(&participants_json).unwrap_or_default();
    let cat_s: String = r.get(5)?;
    let transport_s: String = r.get(19)?;
    Ok(Conversation {
        id: r.get(0)?,
        android_thread_id: r.get(1)?,
        participants,
        display_name: r.get(3)?,
        is_group: r.get::<_, i64>(4)? != 0,
        category: InboxCategory::from_str_lossy(&cat_s),
        category_manual_override: r.get::<_, i64>(6)? != 0,
        folder_ids: Vec::new(),
        contact_tag: r.get(7)?,
        is_pinned: r.get::<_, i64>(8)? != 0,
        pin_order: r.get(9)?,
        is_archived: r.get::<_, i64>(10)? != 0,
        is_muted: r.get::<_, i64>(11)? != 0,
        mute_until_ms: r.get(12)?,
        is_vault_locked: r.get::<_, i64>(13)? != 0,
        unread_count: r.get::<_, i64>(14)?.max(0) as u32,
        last_message_id: r.get(15)?,
        last_message_preview: r.get(16)?,
        last_message_at_ms: r.get(17)?,
        last_sim_slot: r.get(18)?,
        last_transport: transport_from_str(&transport_s),
        rcs_capable: r.get::<_, i64>(20)? != 0,
        rcs_group_id: r.get(21)?,
        draft_text: r.get(22)?,
        deleted_at_ms: r.get(23)?,
    })
}

fn row_to_message(r: &Row<'_>) -> rusqlite::Result<Message> {
    let recipients_json: String = r.get(5)?;
    let recipient_addresses: Vec<String> = serde_json::from_str(&recipients_json).unwrap_or_default();
    let dir_s: String = r.get(7)?;
    let status_s: String = r.get(8)?;
    let transport_s: String = r.get(9)?;
    Ok(Message {
        id: r.get(0)?,
        conversation_id: r.get(1)?,
        android_msg_id: r.get(2)?,
        rcs_message_id: r.get(3)?,
        sender_address: r.get(4)?,
        recipient_addresses,
        body: r.get(6)?,
        direction: direction_from_str(&dir_s),
        status: status_from_str(&status_s),
        transport: transport_from_str(&transport_s),
        timestamps: TimestampInfo {
            sent_at_ms: r.get(10)?,
            received_at_ms: r.get(11)?,
        },
        sim_subscription_id: r.get(12)?,
        sim_slot: r.get(13)?,
        is_read: r.get::<_, i64>(14)? != 0,
        is_starred: r.get::<_, i64>(15)? != 0,
        is_vault_encrypted: r.get::<_, i64>(16)? != 0,
        edited_at_ms: r.get(17)?,
        reply_to_message_id: r.get(18)?,
        deleted_at_ms: r.get(19)?,
        dedup_key: r.get(20)?,
        attachments: Vec::new(),
        reactions: Vec::new(),
        error_message: r.get(21)?,
    })
}

fn row_to_attachment(r: &Row<'_>) -> rusqlite::Result<Attachment> {
    Ok(Attachment {
        id: r.get(0)?,
        message_id: r.get(1)?,
        mime_type: r.get(2)?,
        file_name: r.get(3)?,
        local_uri: r.get(4)?,
        byte_size: r.get::<_, i64>(5)?.max(0) as u64,
        thumbnail_uri: r.get(6)?,
        width: r.get::<_, Option<i64>>(7)?.map(|v| v.max(0) as u32),
        height: r.get::<_, Option<i64>>(8)?.map(|v| v.max(0) as u32),
        duration_ms: r.get::<_, Option<i64>>(9)?.map(|v| v.max(0) as u64),
        is_encrypted: r.get::<_, i64>(10)? != 0,
    })
}

fn row_to_reaction(r: &Row<'_>) -> rusqlite::Result<Reaction> {
    let source_s: String = r.get(4)?;
    Ok(Reaction {
        id: r.get(0)?,
        message_id: r.get(1)?,
        emoji: r.get(2)?,
        sender: r.get(3)?,
        source: reaction_source_from_str(&source_s),
        created_at_ms: r.get(5)?,
    })
}

fn row_to_folder(r: &Row<'_>) -> rusqlite::Result<CustomFolder> {
    Ok(CustomFolder {
        id: r.get(0)?,
        name: r.get(1)?,
        color_argb: r.get(2)?,
        icon_name: r.get(3)?,
        sort_order: r.get(4)?,
        created_at_ms: r.get(5)?,
    })
}

fn row_to_contact_tag(r: &Row<'_>) -> rusqlite::Result<ContactTag> {
    Ok(ContactTag {
        normalized_address: r.get(0)?,
        label: r.get(1)?,
        note: r.get(2)?,
        color_argb: r.get(3)?,
        updated_at_ms: r.get(4)?,
    })
}

fn row_to_otp(r: &Row<'_>) -> rusqlite::Result<OtpExtract> {
    Ok(OtpExtract {
        id: r.get(0)?,
        message_id: r.get(1)?,
        conversation_id: r.get(2)?,
        code: r.get(3)?,
        service_name: r.get(4)?,
        sender_address: r.get(5)?,
        created_at_ms: r.get(6)?,
        expires_at_ms: r.get(7)?,
        auto_delete_at_ms: r.get(8)?,
        was_copied: r.get::<_, i64>(9)? != 0,
    })
}

fn row_to_passbook_card(r: &Row<'_>) -> rusqlite::Result<PassbookCard> {
    let kind_s: String = r.get(3)?;
    let payload_json: String = r.get(6)?;
    let payload: PassbookPayload = serde_json::from_str(&payload_json).map_err(|e| {
        rusqlite::Error::FromSqlConversionFailure(6, rusqlite::types::Type::Text, Box::new(e))
    })?;
    Ok(PassbookCard {
        id: r.get(0)?,
        message_id: r.get(1)?,
        conversation_id: r.get(2)?,
        kind: passbook_kind_from_str(&kind_s),
        title: r.get(4)?,
        subtitle: r.get(5)?,
        payload,
        occurred_at_ms: r.get(7)?,
        is_dismissed: r.get::<_, i64>(8)? != 0,
    })
}

fn row_to_spam_rule(r: &Row<'_>) -> rusqlite::Result<SpamRule> {
    let kind_s: String = r.get(2)?;
    let target_s: String = r.get(3)?;
    let preset_s: Option<String> = r.get(8)?;
    Ok(SpamRule {
        id: r.get(0)?,
        name: r.get(1)?,
        kind: spam_rule_kind_from_str(&kind_s),
        target: spam_target_from_str(&target_s),
        pattern: r.get(4)?,
        case_sensitive: r.get::<_, i64>(5)? != 0,
        enabled: r.get::<_, i64>(6)? != 0,
        score_weight: r.get::<_, i64>(7)?.max(0) as u32,
        preset_pack: preset_s.as_deref().and_then(spam_preset_from_str),
        created_at_ms: r.get(9)?,
    })
}

fn row_to_scheduled_message(r: &Row<'_>) -> rusqlite::Result<ScheduledMessage> {
    let recipients_json: String = r.get(2)?;
    let recipient_addresses: Vec<String> = serde_json::from_str(&recipients_json).unwrap_or_default();
    let transport_s: String = r.get(5)?;
    let recurrence_s: String = r.get(7)?;
    Ok(ScheduledMessage {
        id: r.get(0)?,
        conversation_id: r.get(1)?,
        recipient_addresses,
        body: r.get(3)?,
        sim_subscription_id: r.get(4)?,
        transport: transport_from_str(&transport_s),
        scheduled_for_ms: r.get(6)?,
        recurrence: recurrence_from_str(&recurrence_s),
        is_active: r.get::<_, i64>(8)? != 0,
        last_sent_at_ms: r.get(9)?,
        created_at_ms: r.get(10)?,
    })
}

fn row_to_thread_customization(r: &Row<'_>) -> rusqlite::Result<ThreadCustomization> {
    let vib_json: Option<String> = r.get(5)?;
    let vibration_pattern = vib_json
        .as_deref()
        .and_then(|s| serde_json::from_str::<Vec<i64>>(s).ok());
    let transport_s: Option<String> = r.get(10)?;
    let redaction_s: Option<String> = r.get(11)?;
    Ok(ThreadCustomization {
        conversation_id: r.get(0)?,
        bubble_outgoing_argb: r.get(1)?,
        bubble_incoming_argb: r.get(2)?,
        wallpaper_uri: r.get(3)?,
        ringtone_uri: r.get(4)?,
        vibration_pattern,
        repeat_reminder_minutes: r.get::<_, Option<i64>>(6)?.map(|v| v.max(0) as u32),
        repeat_reminder_max_count: r.get::<_, Option<i64>>(7)?.map(|v| v.max(0) as u32),
        is_vip: r.get::<_, i64>(8)? != 0,
        default_sim_subscription_id: r.get(9)?,
        preferred_transport: transport_s.as_deref().map(transport_from_str),
        redaction_override: redaction_s.as_deref().and_then(redaction_from_str),
    })
}

fn bool_to_int(b: bool) -> i64 {
    if b { 1 } else { 0 }
}

fn direction_to_str(d: MessageDirection) -> &'static str {
    match d {
        MessageDirection::Incoming => "incoming",
        MessageDirection::Outgoing => "outgoing",
    }
}

fn direction_from_str(s: &str) -> MessageDirection {
    match s {
        "outgoing" => MessageDirection::Outgoing,
        _ => MessageDirection::Incoming,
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

fn status_from_str(s: &str) -> MessageStatus {
    match s {
        "pending_delay" => MessageStatus::PendingDelay,
        "scheduled" => MessageStatus::Scheduled,
        "sending" => MessageStatus::Sending,
        "delivered" => MessageStatus::Delivered,
        "displayed" => MessageStatus::Displayed,
        "failed" => MessageStatus::Failed,
        _ => MessageStatus::Sent,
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

fn transport_from_str(s: &str) -> MessageTransport {
    match s {
        "mms" => MessageTransport::Mms,
        "rcs_ims" => MessageTransport::RcsIms,
        "rcs_mls_peer" => MessageTransport::RcsMlsPeer,
        _ => MessageTransport::Sms,
    }
}

fn reaction_source_to_str(s: ReactionSource) -> &'static str {
    match s {
        ReactionSource::RcsUp27 => "rcs_up27",
        ReactionSource::IosTapback => "ios_tapback",
        ReactionSource::Local => "local",
    }
}

fn reaction_source_from_str(s: &str) -> ReactionSource {
    match s {
        "rcs_up27" => ReactionSource::RcsUp27,
        "ios_tapback" => ReactionSource::IosTapback,
        _ => ReactionSource::Local,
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

fn passbook_kind_from_str(s: &str) -> PassbookKind {
    match s {
        "bill_due" => PassbookKind::BillDue,
        "package_delivery" => PassbookKind::PackageDelivery,
        "travel_booking" => PassbookKind::TravelBooking,
        "appointment" => PassbookKind::Appointment,
        _ => PassbookKind::BankTransaction,
    }
}

fn spam_rule_kind_to_str(k: SpamRuleKind) -> &'static str {
    match k {
        SpamRuleKind::ExactSender => "exact_sender",
        SpamRuleKind::SenderPrefix => "sender_prefix",
        SpamRuleKind::Keyword => "keyword",
        SpamRuleKind::Wildcard => "wildcard",
        SpamRuleKind::Regex => "regex",
    }
}

fn spam_rule_kind_from_str(s: &str) -> SpamRuleKind {
    match s {
        "exact_sender" => SpamRuleKind::ExactSender,
        "sender_prefix" => SpamRuleKind::SenderPrefix,
        "wildcard" => SpamRuleKind::Wildcard,
        "regex" => SpamRuleKind::Regex,
        _ => SpamRuleKind::Keyword,
    }
}

fn spam_target_to_str(t: SpamTargetField) -> &'static str {
    match t {
        SpamTargetField::Sender => "sender",
        SpamTargetField::Body => "body",
        SpamTargetField::Either => "either",
    }
}

fn spam_target_from_str(s: &str) -> SpamTargetField {
    match s {
        "sender" => SpamTargetField::Sender,
        "body" => SpamTargetField::Body,
        _ => SpamTargetField::Either,
    }
}

fn spam_preset_to_str(p: SpamPresetPack) -> &'static str {
    match p {
        SpamPresetPack::PhishingUrls => "phishing_urls",
        SpamPresetPack::PromotionalBulk => "promotional_bulk",
        SpamPresetPack::PoliticalSpam => "political_spam",
    }
}

fn spam_preset_from_str(s: &str) -> Option<SpamPresetPack> {
    match s {
        "phishing_urls" => Some(SpamPresetPack::PhishingUrls),
        "promotional_bulk" => Some(SpamPresetPack::PromotionalBulk),
        "political_spam" => Some(SpamPresetPack::PoliticalSpam),
        _ => None,
    }
}

fn recurrence_to_str(r: Recurrence) -> &'static str {
    match r {
        Recurrence::Once => "once",
        Recurrence::Daily => "daily",
        Recurrence::Weekly => "weekly",
        Recurrence::Monthly => "monthly",
        Recurrence::Yearly => "yearly",
    }
}

fn recurrence_from_str(s: &str) -> Recurrence {
    match s {
        "daily" => Recurrence::Daily,
        "weekly" => Recurrence::Weekly,
        "monthly" => Recurrence::Monthly,
        "yearly" => Recurrence::Yearly,
        _ => Recurrence::Once,
    }
}

fn redaction_to_str(r: LockScreenRedaction) -> &'static str {
    match r {
        LockScreenRedaction::ShowAll => "show_all",
        LockScreenRedaction::SenderOnly => "sender_only",
        LockScreenRedaction::HideAll => "hide_all",
    }
}

fn redaction_from_str(s: &str) -> Option<LockScreenRedaction> {
    match s {
        "show_all" => Some(LockScreenRedaction::ShowAll),
        "sender_only" => Some(LockScreenRedaction::SenderOnly),
        "hide_all" => Some(LockScreenRedaction::HideAll),
        _ => None,
    }
}
