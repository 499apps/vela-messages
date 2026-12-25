use rusqlite::{Connection, Result as SqlResult};

pub const CURRENT_SCHEMA_VERSION: i32 = 2;

/// Configures recommended SQLite connection pragmas (WAL, foreign keys, busy timeout).
pub fn configure_connection(conn: &Connection) -> SqlResult<()> {
    conn.pragma_update(None, "foreign_keys", "ON")?;
    conn.pragma_update(None, "busy_timeout", 5000)?;
    // WAL mode is persisted on file-backed DBs; in-memory DBs report "memory" and ignore it safely.
    let _ = conn.pragma_update(None, "journal_mode", "WAL");
    let _ = conn.pragma_update(None, "synchronous", "NORMAL");
    let _ = conn.pragma_update(None, "temp_store", "MEMORY");
    Ok(())
}

/// Runs schema migrations up to `CURRENT_SCHEMA_VERSION`.
pub fn run_migrations(conn: &Connection) -> SqlResult<()> {
    conn.execute_batch(
        r#"
        CREATE TABLE IF NOT EXISTS schema_migrations (
            version     INTEGER PRIMARY KEY,
            applied_at  INTEGER NOT NULL
        );
        "#,
    )?;

    let current_version: i32 = conn.query_row(
        "SELECT COALESCE(MAX(version), 0) FROM schema_migrations",
        [],
        |row| row.get(0),
    )?;

    if current_version < 1 {
        let tx = conn.unchecked_transaction()?;
        tx.execute_batch(MIGRATION_V1)?;
        let now_ms = chrono::Utc::now().timestamp_millis();
        tx.execute(
            "INSERT INTO schema_migrations (version, applied_at) VALUES (?1, ?2)",
            rusqlite::params![1, now_ms],
        )?;
        tx.commit()?;
    }

    if current_version < 2 {
        let tx = conn.unchecked_transaction()?;
        tx.execute_batch(MIGRATION_V2)?;
        let now_ms = chrono::Utc::now().timestamp_millis();
        tx.execute(
            "INSERT INTO schema_migrations (version, applied_at) VALUES (?1, ?2)",
            rusqlite::params![2, now_ms],
        )?;
        tx.commit()?;
    }

    Ok(())
}

const MIGRATION_V1: &str = r#"
CREATE TABLE IF NOT EXISTS conversations (
    id                       TEXT PRIMARY KEY,
    android_thread_id        INTEGER,
    participants_json        TEXT NOT NULL,
    display_name             TEXT,
    is_group                 INTEGER NOT NULL DEFAULT 0,
    category                 TEXT NOT NULL DEFAULT 'personal',
    category_manual_override INTEGER NOT NULL DEFAULT 0,
    contact_tag              TEXT,
    is_pinned                INTEGER NOT NULL DEFAULT 0,
    pin_order                INTEGER,
    is_archived              INTEGER NOT NULL DEFAULT 0,
    is_muted                 INTEGER NOT NULL DEFAULT 0,
    mute_until_ms            INTEGER,
    is_vault_locked          INTEGER NOT NULL DEFAULT 0,
    unread_count             INTEGER NOT NULL DEFAULT 0,
    last_message_id          TEXT,
    last_message_preview     TEXT NOT NULL DEFAULT '',
    last_message_at_ms       INTEGER NOT NULL DEFAULT 0,
    last_sim_slot            INTEGER,
    last_transport           TEXT NOT NULL DEFAULT 'sms',
    rcs_capable              INTEGER NOT NULL DEFAULT 0,
    rcs_group_id             TEXT,
    draft_text               TEXT,
    deleted_at_ms            INTEGER
);

CREATE INDEX IF NOT EXISTS idx_conversations_category
    ON conversations (category, is_archived, deleted_at_ms);
CREATE INDEX IF NOT EXISTS idx_conversations_sort
    ON conversations (is_pinned DESC, pin_order DESC, last_message_at_ms DESC);
CREATE INDEX IF NOT EXISTS idx_conversations_deleted
    ON conversations (deleted_at_ms);
CREATE INDEX IF NOT EXISTS idx_conversations_vault
    ON conversations (is_vault_locked);

CREATE TABLE IF NOT EXISTS messages (
    seq                      INTEGER PRIMARY KEY AUTOINCREMENT,
    id                       TEXT NOT NULL UNIQUE,
    conversation_id          TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    android_msg_id           INTEGER,
    rcs_message_id           TEXT,
    sender_address           TEXT NOT NULL,
    recipient_addresses_json TEXT NOT NULL,
    body                     TEXT NOT NULL,
    direction                TEXT NOT NULL,
    status                   TEXT NOT NULL,
    transport                TEXT NOT NULL,
    sent_at_ms               INTEGER NOT NULL,
    received_at_ms           INTEGER NOT NULL,
    sim_subscription_id      INTEGER,
    sim_slot                 INTEGER,
    is_read                  INTEGER NOT NULL DEFAULT 0,
    is_starred               INTEGER NOT NULL DEFAULT 0,
    is_vault_encrypted       INTEGER NOT NULL DEFAULT 0,
    edited_at_ms             INTEGER,
    reply_to_message_id      TEXT,
    deleted_at_ms            INTEGER,
    dedup_key                TEXT NOT NULL UNIQUE,
    error_message            TEXT
);

CREATE INDEX IF NOT EXISTS idx_messages_conv_sent
    ON messages (conversation_id, deleted_at_ms, sent_at_ms DESC);
CREATE INDEX IF NOT EXISTS idx_messages_android_id
    ON messages (android_msg_id);
CREATE INDEX IF NOT EXISTS idx_messages_deleted
    ON messages (deleted_at_ms);
CREATE INDEX IF NOT EXISTS idx_messages_sent
    ON messages (sent_at_ms);

CREATE TABLE IF NOT EXISTS attachments (
    id            TEXT PRIMARY KEY,
    message_id    TEXT NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    mime_type     TEXT NOT NULL,
    file_name     TEXT,
    local_uri     TEXT NOT NULL,
    byte_size     INTEGER NOT NULL DEFAULT 0,
    thumbnail_uri TEXT,
    width         INTEGER,
    height        INTEGER,
    duration_ms   INTEGER,
    is_encrypted  INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_attachments_message
    ON attachments (message_id);

CREATE TABLE IF NOT EXISTS reactions (
    id            TEXT PRIMARY KEY,
    message_id    TEXT NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    emoji         TEXT NOT NULL,
    sender        TEXT NOT NULL,
    source        TEXT NOT NULL,
    created_at_ms INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_reactions_message
    ON reactions (message_id);

CREATE TABLE IF NOT EXISTS folders (
    id            TEXT PRIMARY KEY,
    name          TEXT NOT NULL,
    color_argb    INTEGER NOT NULL,
    icon_name     TEXT,
    sort_order    INTEGER NOT NULL DEFAULT 0,
    created_at_ms INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS conversation_folders (
    conversation_id TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    folder_id       TEXT NOT NULL REFERENCES folders(id) ON DELETE CASCADE,
    PRIMARY KEY (conversation_id, folder_id)
);

CREATE INDEX IF NOT EXISTS idx_conv_folders_folder
    ON conversation_folders (folder_id);

CREATE TABLE IF NOT EXISTS contact_tags (
    normalized_address TEXT PRIMARY KEY,
    label              TEXT NOT NULL,
    note               TEXT,
    color_argb         INTEGER,
    updated_at_ms      INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS passbook_cards (
    id              TEXT PRIMARY KEY,
    message_id      TEXT NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    conversation_id TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    kind            TEXT NOT NULL,
    title           TEXT NOT NULL,
    subtitle        TEXT NOT NULL,
    payload_json    TEXT NOT NULL,
    occurred_at_ms  INTEGER NOT NULL,
    is_dismissed    INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_passbook_kind_time
    ON passbook_cards (kind, is_dismissed, occurred_at_ms DESC);

CREATE TABLE IF NOT EXISTS otp_records (
    id                TEXT PRIMARY KEY,
    message_id        TEXT NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    conversation_id   TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    code              TEXT NOT NULL,
    service_name      TEXT,
    sender_address    TEXT NOT NULL,
    created_at_ms     INTEGER NOT NULL,
    expires_at_ms     INTEGER,
    auto_delete_at_ms INTEGER,
    was_copied        INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_otp_auto_delete
    ON otp_records (auto_delete_at_ms);

CREATE TABLE IF NOT EXISTS spam_rules (
    id             TEXT PRIMARY KEY,
    name           TEXT NOT NULL,
    kind           TEXT NOT NULL,
    target         TEXT NOT NULL,
    pattern        TEXT NOT NULL,
    case_sensitive INTEGER NOT NULL DEFAULT 0,
    enabled        INTEGER NOT NULL DEFAULT 1,
    score_weight   INTEGER NOT NULL DEFAULT 100,
    preset_pack    TEXT,
    created_at_ms  INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS spam_whitelist (
    normalized_address TEXT PRIMARY KEY,
    note               TEXT,
    added_at_ms        INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS scheduled_messages (
    id                       TEXT PRIMARY KEY,
    conversation_id          TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    recipient_addresses_json TEXT NOT NULL,
    body                     TEXT NOT NULL,
    sim_subscription_id      INTEGER,
    transport                TEXT NOT NULL,
    scheduled_for_ms         INTEGER NOT NULL,
    recurrence               TEXT NOT NULL,
    is_active                INTEGER NOT NULL DEFAULT 1,
    last_sent_at_ms          INTEGER,
    created_at_ms            INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_scheduled_due
    ON scheduled_messages (is_active, scheduled_for_ms);

CREATE TABLE IF NOT EXISTS thread_customizations (
    conversation_id             TEXT PRIMARY KEY REFERENCES conversations(id) ON DELETE CASCADE,
    bubble_outgoing_argb        INTEGER,
    bubble_incoming_argb        INTEGER,
    wallpaper_uri               TEXT,
    ringtone_uri                TEXT,
    vibration_pattern_json      TEXT,
    repeat_reminder_minutes     INTEGER,
    repeat_reminder_max_count   INTEGER,
    is_vip                      INTEGER NOT NULL DEFAULT 0,
    default_sim_subscription_id INTEGER,
    preferred_transport         TEXT,
    redaction_override          TEXT
);

CREATE TABLE IF NOT EXISTS rcs_sessions (
    session_key   TEXT PRIMARY KEY,
    state_json    TEXT NOT NULL,
    updated_at_ms INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS app_settings (
    key   TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

-- FTS5 virtual table keyed by rowid = messages.seq.
-- Vault-encrypted messages are intentionally excluded so locked contents never leak into search.
CREATE VIRTUAL TABLE IF NOT EXISTS messages_fts USING fts5(
    body,
    sender_address,
    conversation_id UNINDEXED,
    message_id UNINDEXED,
    tokenize = 'unicode61 remove_diacritics 2'
);

CREATE TRIGGER IF NOT EXISTS trg_messages_fts_ai
AFTER INSERT ON messages
WHEN NEW.is_vault_encrypted = 0
BEGIN
    INSERT INTO messages_fts(rowid, body, sender_address, conversation_id, message_id)
    VALUES (NEW.seq, NEW.body, NEW.sender_address, NEW.conversation_id, NEW.id);
END;

CREATE TRIGGER IF NOT EXISTS trg_messages_fts_ad
AFTER DELETE ON messages
BEGIN
    DELETE FROM messages_fts WHERE rowid = OLD.seq;
END;

CREATE TRIGGER IF NOT EXISTS trg_messages_fts_au
AFTER UPDATE OF body, sender_address, is_vault_encrypted, conversation_id ON messages
BEGIN
    DELETE FROM messages_fts WHERE rowid = OLD.seq;
    INSERT INTO messages_fts(rowid, body, sender_address, conversation_id, message_id)
    SELECT NEW.seq, NEW.body, NEW.sender_address, NEW.conversation_id, NEW.id
    WHERE NEW.is_vault_encrypted = 0;
END;
"#;

const MIGRATION_V2: &str = r#"
CREATE TABLE IF NOT EXISTS indexed_entities (
    seq                INTEGER PRIMARY KEY AUTOINCREMENT,
    id                 TEXT NOT NULL UNIQUE,
    message_id         TEXT NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    conversation_id    TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    conversation_title TEXT NOT NULL,
    kind               TEXT NOT NULL,
    value              TEXT NOT NULL,
    display_label      TEXT NOT NULL,
    context_snippet    TEXT NOT NULL,
    timestamp_ms       INTEGER NOT NULL,
    score              REAL NOT NULL DEFAULT 1.0
);

CREATE INDEX IF NOT EXISTS idx_indexed_entities_kind_time
    ON indexed_entities (kind, timestamp_ms DESC);
CREATE INDEX IF NOT EXISTS idx_indexed_entities_msg
    ON indexed_entities (message_id);

CREATE VIRTUAL TABLE IF NOT EXISTS indexed_entities_fts USING fts5(
    value,
    display_label,
    context_snippet,
    conversation_title,
    kind UNINDEXED,
    entity_id UNINDEXED,
    tokenize = 'unicode61 remove_diacritics 2'
);

CREATE TRIGGER IF NOT EXISTS trg_indexed_entities_fts_ai
AFTER INSERT ON indexed_entities
BEGIN
    INSERT INTO indexed_entities_fts(rowid, value, display_label, context_snippet, conversation_title, kind, entity_id)
    VALUES (NEW.seq, NEW.value, NEW.display_label, NEW.context_snippet, NEW.conversation_title, NEW.kind, NEW.id);
END;

CREATE TRIGGER IF NOT EXISTS trg_indexed_entities_fts_ad
AFTER DELETE ON indexed_entities
BEGIN
    DELETE FROM indexed_entities_fts WHERE rowid = OLD.seq;
END;

CREATE TRIGGER IF NOT EXISTS trg_indexed_entities_fts_au
AFTER UPDATE OF value, display_label, context_snippet, conversation_title, kind ON indexed_entities
BEGIN
    DELETE FROM indexed_entities_fts WHERE rowid = OLD.seq;
    INSERT INTO indexed_entities_fts(rowid, value, display_label, context_snippet, conversation_title, kind, entity_id)
    VALUES (NEW.seq, NEW.value, NEW.display_label, NEW.context_snippet, NEW.conversation_title, NEW.kind, NEW.id);
END;
"#;
