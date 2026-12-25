use std::io::{Read, Write};

use chacha20poly1305::aead::{Aead, Payload};
use chacha20poly1305::{ChaCha20Poly1305, Key, KeyInit, Nonce};
use flate2::read::GzDecoder;
use flate2::write::GzEncoder;
use flate2::Compression;
use msg_domain::{
    Attachment, ContactTag, Conversation, CustomFolder, DomainError, Message, Reaction, SpamRule,
    ThreadCustomization,
};
use msg_storage::{
    derive_key, generate_nonce, generate_salt, MessageStore, RcsSessionRecord, SpamWhitelistEntry,
    VaultKdfParams, VAULT_NONCE_LEN, VAULT_SALT_LEN, VAULT_TAG_LEN,
};
use serde::{Deserialize, Serialize};

use crate::{BackupError, Result};

/// File magic header for encrypted `.velabak` archives.
pub const VELABAK_MAGIC: &[u8; 8] = b"VELABAK1";
/// Header layout: 8B magic + 4B m_cost + 4B t_cost + 4B p_cost + 16B salt + 12B nonce = 48 bytes.
pub const VELABAK_HEADER_LEN: usize = 8 + 4 + 4 + 4 + VAULT_SALT_LEN + VAULT_NONCE_LEN;
pub const BACKUP_FORMAT_VERSION: u32 = 1;

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct BackupSnapshot {
    pub format_version: u32,
    pub created_at_ms: i64,
    pub conversations: Vec<Conversation>,
    pub messages: Vec<Message>,
    #[serde(default)]
    pub attachments: Vec<Attachment>,
    #[serde(default)]
    pub reactions: Vec<Reaction>,
    pub folders: Vec<CustomFolder>,
    pub contact_tags: Vec<ContactTag>,
    pub spam_rules: Vec<SpamRule>,
    pub spam_whitelist: Vec<SpamWhitelistEntry>,
    pub customizations: Vec<ThreadCustomization>,
    pub settings: Vec<(String, String)>,
    #[serde(default)]
    pub rcs_sessions: Vec<RcsSessionRecord>,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct RestoreStats {
    pub folders_restored: usize,
    pub conversations_restored: usize,
    pub messages_inserted: usize,
    pub messages_deduplicated: usize,
    pub attachments_restored: usize,
    pub reactions_restored: usize,
    pub contact_tags_restored: usize,
    pub spam_rules_restored: usize,
    pub spam_whitelist_restored: usize,
    pub customizations_restored: usize,
    pub settings_restored: usize,
    pub rcs_sessions_restored: usize,
}

/// Captures a complete serializable snapshot from `MessageStore`.
pub fn build_snapshot(store: &MessageStore) -> Result<BackupSnapshot> {
    let conversations = store.list_all_conversations()?;
    let messages = store.list_all_messages()?;
    let attachments = store.list_all_attachments()?;
    let reactions = store.list_all_reactions()?;
    let folders = store.list_folders()?;
    let contact_tags = store.list_contact_tags()?;
    let spam_rules = store.list_spam_rules(false)?;
    let spam_whitelist = store.list_spam_whitelist()?;
    let customizations = store.list_thread_customizations()?;
    let settings = store.list_settings()?;
    let rcs_sessions = store.list_rcs_sessions()?;

    Ok(BackupSnapshot {
        format_version: BACKUP_FORMAT_VERSION,
        created_at_ms: chrono::Utc::now().timestamp_millis(),
        conversations,
        messages,
        attachments,
        reactions,
        folders,
        contact_tags,
        spam_rules,
        spam_whitelist,
        customizations,
        settings,
        rcs_sessions,
    })
}

/// Serializes, gzip-compresses, and encrypts a full `.velabak` backup using Argon2id + ChaCha20-Poly1305.
pub fn create_encrypted_backup(store: &MessageStore, passphrase: &str) -> Result<Vec<u8>> {
    create_encrypted_backup_with_kdf(store, passphrase, VaultKdfParams::default())
}

/// Same as `create_encrypted_backup` with explicit Argon2id parameters (stored inside the authenticated header).
pub fn create_encrypted_backup_with_kdf(
    store: &MessageStore,
    passphrase: &str,
    kdf: VaultKdfParams,
) -> Result<Vec<u8>> {
    let snapshot = build_snapshot(store)?;
    let json_bytes = serde_json::to_vec(&snapshot)?;

    let mut encoder = GzEncoder::new(Vec::new(), Compression::default());
    encoder.write_all(&json_bytes)?;
    let compressed = encoder.finish()?;

    let salt = generate_salt();
    let nonce_bytes = generate_nonce();
    let key = derive_key(passphrase, &salt, kdf)?;

    // Build authenticated header: magic || m_cost || t_cost || p_cost || salt || nonce.
    let mut header = Vec::with_capacity(VELABAK_HEADER_LEN);
    header.extend_from_slice(VELABAK_MAGIC);
    header.extend_from_slice(&kdf.m_cost_kib.to_le_bytes());
    header.extend_from_slice(&kdf.t_cost.to_le_bytes());
    header.extend_from_slice(&kdf.p_cost.to_le_bytes());
    header.extend_from_slice(&salt);
    header.extend_from_slice(&nonce_bytes);
    debug_assert_eq!(header.len(), VELABAK_HEADER_LEN);

    let cipher = ChaCha20Poly1305::new(Key::from_slice(key.as_bytes()));
    let nonce = Nonce::from_slice(&nonce_bytes);
    let ciphertext = cipher
        .encrypt(
            nonce,
            Payload {
                msg: &compressed,
                aad: &header,
            },
        )
        .map_err(|_| BackupError::Domain(DomainError::Crypto("backup encryption failed".into())))?;

    let mut out = Vec::with_capacity(header.len() + ciphertext.len());
    out.extend_from_slice(&header);
    out.extend_from_slice(&ciphertext);
    Ok(out)
}

/// Decrypts, decompresses, and idempotently restores a `.velabak` archive into `MessageStore`.
/// Rejects wrong passphrases, bad magic headers, or any tampered byte in header or ciphertext.
pub fn restore_encrypted_backup(
    store: &MessageStore,
    bytes: &[u8],
    passphrase: &str,
) -> Result<RestoreStats> {
    if bytes.len() < VELABAK_HEADER_LEN + VAULT_TAG_LEN {
        return Err(BackupError::InvalidFormat(
            "backup archive is truncated or too short".to_string(),
        ));
    }

    let (header, ciphertext) = bytes.split_at(VELABAK_HEADER_LEN);
    if &header[0..8] != VELABAK_MAGIC {
        return Err(BackupError::InvalidFormat(
            "invalid .velabak magic header".to_string(),
        ));
    }

    let m_cost_kib = u32::from_le_bytes([header[8], header[9], header[10], header[11]]);
    let t_cost = u32::from_le_bytes([header[12], header[13], header[14], header[15]]);
    let p_cost = u32::from_le_bytes([header[16], header[17], header[18], header[19]]);
    let salt = &header[20..20 + VAULT_SALT_LEN];
    let nonce_bytes = &header[20 + VAULT_SALT_LEN..VELABAK_HEADER_LEN];

    let kdf = VaultKdfParams {
        m_cost_kib,
        t_cost,
        p_cost,
    };
    let key = derive_key(passphrase, salt, kdf)?;

    let cipher = ChaCha20Poly1305::new(Key::from_slice(key.as_bytes()));
    let nonce = Nonce::from_slice(nonce_bytes);
    let compressed = cipher
        .decrypt(
            nonce,
            Payload {
                msg: ciphertext,
                aad: header,
            },
        )
        .map_err(|_| {
            BackupError::Domain(DomainError::Unauthorized(
                "backup decryption failed: wrong passphrase or tampered archive".to_string(),
            ))
        })?;

    let mut decoder = GzDecoder::new(compressed.as_slice());
    let mut json_bytes = Vec::new();
    decoder.read_to_end(&mut json_bytes)?;
    let snapshot: BackupSnapshot = serde_json::from_slice(&json_bytes)?;

    if snapshot.format_version > BACKUP_FORMAT_VERSION {
        return Err(BackupError::InvalidFormat(format!(
            "unsupported backup format version {}",
            snapshot.format_version
        )));
    }

    restore_snapshot(store, &snapshot)
}

/// Restores a deserialized `BackupSnapshot` into `store` idempotently.
pub fn restore_snapshot(store: &MessageStore, snapshot: &BackupSnapshot) -> Result<RestoreStats> {
    let mut stats = RestoreStats::default();

    for folder in &snapshot.folders {
        store.upsert_folder(folder)?;
        stats.folders_restored += 1;
    }

    for conv in &snapshot.conversations {
        store.upsert_conversation(conv)?;
        stats.conversations_restored += 1;
    }

    let import_stats = store.batch_import_messages(&snapshot.messages)?;
    stats.messages_inserted = import_stats.inserted;
    stats.messages_deduplicated = import_stats.deduplicated;

    for att in &snapshot.attachments {
        if store.get_message(&att.message_id)?.is_some() {
            store.attach_media(att)?;
            stats.attachments_restored += 1;
        }
    }

    for rx in &snapshot.reactions {
        if store.get_message(&rx.message_id)?.is_some() {
            store.add_reaction(rx)?;
            stats.reactions_restored += 1;
        }
    }

    for tag in &snapshot.contact_tags {
        store.upsert_contact_tag(tag)?;
        stats.contact_tags_restored += 1;
    }

    for rule in &snapshot.spam_rules {
        store.upsert_spam_rule(rule)?;
        stats.spam_rules_restored += 1;
    }

    for entry in &snapshot.spam_whitelist {
        store.add_spam_whitelist(
            &entry.normalized_address,
            entry.note.as_deref(),
            entry.added_at_ms,
        )?;
        stats.spam_whitelist_restored += 1;
    }

    for custom in &snapshot.customizations {
        if store.get_conversation(&custom.conversation_id)?.is_some() {
            store.upsert_thread_customization(custom)?;
            stats.customizations_restored += 1;
        }
    }

    for (key, value) in &snapshot.settings {
        store.set_setting(key, value)?;
        stats.settings_restored += 1;
    }

    for rec in &snapshot.rcs_sessions {
        store.save_rcs_session(&rec.session_key, &rec.state_json, rec.updated_at_ms)?;
        stats.rcs_sessions_restored += 1;
    }

    Ok(stats)
}
