//! Encrypted `.velabak` backup/restore, open exports (JSON, SMS Backup & Restore XML, CSV, HTML),
//! and optional pure-Rust WebDAV sync client.

pub mod backup;
pub mod export;
pub mod webdav;

pub use backup::{
    build_snapshot, create_encrypted_backup, create_encrypted_backup_with_kdf,
    restore_encrypted_backup, restore_snapshot, BackupSnapshot, RestoreStats,
    BACKUP_FORMAT_VERSION, VELABAK_HEADER_LEN, VELABAK_MAGIC,
};
pub use export::{
    csv_escape, export_csv, export_html_transcript, export_json, export_sms_backup_restore_xml,
    html_escape,
};
pub use webdav::{parse_propfind_xml, WebDavClient, WebDavConfig, WebDavEntry};

#[derive(Debug, thiserror::Error)]
pub enum BackupError {
    #[error("storage error: {0}")]
    Storage(#[from] msg_storage::StorageError),
    #[error("{0}")]
    Domain(#[from] msg_domain::DomainError),
    #[error("serialization error: {0}")]
    Json(#[from] serde_json::Error),
    #[error("io error: {0}")]
    Io(#[from] std::io::Error),
    #[error("xml error: {0}")]
    Xml(String),
    #[error("invalid backup format: {0}")]
    InvalidFormat(String),
    #[error("http/webdav error: {0}")]
    Http(String),
}

pub type Result<T> = std::result::Result<T, BackupError>;

#[cfg(test)]
mod tests {
    use super::*;
    use msg_domain::{
        compute_dedup_key, Attachment, ContactTag, Conversation, CustomFolder, InboxCategory,
        LockScreenRedaction, Message, MessageDirection, MessageStatus, MessageTransport,
        Reaction, ReactionSource, SpamPresetPack, SpamRule, SpamRuleKind, SpamTargetField,
        ThreadCustomization, TimestampInfo,
    };
    use msg_storage::{MessageStore, VaultKdfParams};

    fn seeded_store() -> MessageStore {
        let store = MessageStore::open_in_memory().unwrap();
        store
            .upsert_folder(&CustomFolder {
                id: "f1".into(),
                name: "VIP".into(),
                color_argb: 0xFFAA00FF,
                icon_name: Some("star".into()),
                sort_order: 1,
                created_at_ms: 1000,
            })
            .unwrap();

        let conv = Conversation {
            id: "c1".into(),
            android_thread_id: Some(7),
            participants: vec!["+14155550123".into()],
            display_name: Some("Alice <Work>".into()),
            is_group: false,
            category: InboxCategory::Personal,
            category_manual_override: true,
            folder_ids: vec!["f1".into()],
            contact_tag: Some("Architect".into()),
            is_pinned: true,
            pin_order: Some(1),
            is_archived: false,
            is_muted: false,
            mute_until_ms: None,
            is_vault_locked: false,
            unread_count: 1,
            last_message_id: None,
            last_message_preview: String::new(),
            last_message_at_ms: 0,
            last_sim_slot: Some(0),
            last_transport: MessageTransport::RcsIms,
            rcs_capable: true,
            rcs_group_id: None,
            draft_text: Some("See you!".into()),
            deleted_at_ms: None,
        };
        store.upsert_conversation(&conv).unwrap();

        let sent = 1_710_000_000_000i64;
        let recv = sent + 120_000;
        let body = "Hello \"world\", <tag> & line1\nline2!";
        let msg = Message {
            id: "m1".into(),
            conversation_id: "c1".into(),
            android_msg_id: Some(101),
            rcs_message_id: Some("rcs-1".into()),
            sender_address: "+14155550123".into(),
            recipient_addresses: vec!["+14155550199".into()],
            body: body.into(),
            direction: MessageDirection::Incoming,
            status: MessageStatus::Delivered,
            transport: MessageTransport::RcsIms,
            timestamps: TimestampInfo::new(sent, recv),
            sim_subscription_id: Some(1),
            sim_slot: Some(0),
            is_read: false,
            is_starred: true,
            is_vault_encrypted: false,
            edited_at_ms: None,
            reply_to_message_id: None,
            deleted_at_ms: None,
            dedup_key: compute_dedup_key(Some(101), "+14155550123", sent, MessageDirection::Incoming, body),
            attachments: vec![Attachment {
                id: "a1".into(),
                message_id: "m1".into(),
                mime_type: "image/jpeg".into(),
                file_name: Some("photo.jpg".into()),
                local_uri: "file:///photo.jpg".into(),
                byte_size: 4096,
                thumbnail_uri: None,
                width: Some(800),
                height: Some(600),
                duration_ms: None,
                is_encrypted: false,
            }],
            reactions: vec![Reaction {
                id: "rx1".into(),
                message_id: "m1".into(),
                emoji: "❤️".into(),
                sender: "+14155550199".into(),
                source: ReactionSource::RcsUp27,
                created_at_ms: sent + 5000,
            }],
            error_message: None,
        };
        store.insert_message(&msg).unwrap();

        store
            .upsert_contact_tag(&ContactTag {
                normalized_address: "+14155550123".into(),
                label: "Architect".into(),
                note: Some("Project contact".into()),
                color_argb: Some(0xFF00AA00),
                updated_at_ms: sent,
            })
            .unwrap();
        store
            .upsert_spam_rule(&SpamRule {
                id: "sr1".into(),
                name: "Block scams".into(),
                kind: SpamRuleKind::Regex,
                target: SpamTargetField::Body,
                pattern: r"bit\.ly".into(),
                case_sensitive: false,
                enabled: true,
                score_weight: 90,
                preset_pack: Some(SpamPresetPack::PhishingUrls),
                created_at_ms: sent,
            })
            .unwrap();
        store
            .add_spam_whitelist("+14155550123", Some("Trusted"), sent)
            .unwrap();
        store
            .upsert_thread_customization(&ThreadCustomization {
                conversation_id: "c1".into(),
                bubble_outgoing_argb: Some(0xFF0055FF),
                bubble_incoming_argb: None,
                wallpaper_uri: None,
                ringtone_uri: None,
                vibration_pattern: Some(vec![0, 50, 50]),
                repeat_reminder_minutes: Some(10),
                repeat_reminder_max_count: Some(2),
                is_vip: true,
                default_sim_subscription_id: Some(1),
                preferred_transport: Some(MessageTransport::RcsIms),
                redaction_override: Some(LockScreenRedaction::SenderOnly),
            })
            .unwrap();
        store.set_setting("ui.theme", "slate").unwrap();
        store.save_rcs_session("s1", "{\"ok\":true}", sent).unwrap();
        store
    }

    #[test]
    fn encrypted_backup_round_trip_idempotent_and_tamper_checks() {
        let src = seeded_store();
        let fast_kdf = VaultKdfParams {
            m_cost_kib: 1024,
            t_cost: 1,
            p_cost: 1,
        };
        let archive = create_encrypted_backup_with_kdf(&src, "super-secret-pass", fast_kdf).unwrap();
        assert!(archive.starts_with(VELABAK_MAGIC));

        // Wrong passphrase rejected
        let dst = MessageStore::open_in_memory().unwrap();
        assert!(restore_encrypted_backup(&dst, &archive, "wrong-pass").is_err());

        // Tampered header rejected
        let mut bad_header = archive.clone();
        bad_header[22] ^= 0x01;
        assert!(restore_encrypted_backup(&dst, &bad_header, "super-secret-pass").is_err());

        // Tampered ciphertext rejected
        let mut bad_ct = archive.clone();
        let last = bad_ct.len() - 1;
        bad_ct[last] ^= 0xAA;
        assert!(restore_encrypted_backup(&dst, &bad_ct, "super-secret-pass").is_err());

        // Bad magic rejected
        let mut bad_magic = archive.clone();
        bad_magic[0] = b'X';
        assert!(restore_encrypted_backup(&dst, &bad_magic, "super-secret-pass").is_err());

        // Clean restore succeeds with full fidelity
        let stats1 = restore_encrypted_backup(&dst, &archive, "super-secret-pass").unwrap();
        assert_eq!(stats1.folders_restored, 1);
        assert_eq!(stats1.conversations_restored, 1);
        assert_eq!(stats1.messages_inserted, 1);
        assert_eq!(stats1.messages_deduplicated, 0);
        assert_eq!(stats1.attachments_restored, 1);
        assert_eq!(stats1.reactions_restored, 1);
        assert_eq!(stats1.contact_tags_restored, 1);
        assert_eq!(stats1.spam_rules_restored, 1);
        assert_eq!(stats1.spam_whitelist_restored, 1);
        assert_eq!(stats1.customizations_restored, 1);
        assert_eq!(stats1.settings_restored, 1);
        assert_eq!(stats1.rcs_sessions_restored, 1);

        let restored_msg = dst.get_message("m1").unwrap().unwrap();
        assert_eq!(restored_msg.body, "Hello \"world\", <tag> & line1\nline2!");
        assert_eq!(restored_msg.attachments.len(), 1);
        assert_eq!(restored_msg.reactions.len(), 1);
        assert_eq!(dst.get_setting("ui.theme").unwrap().as_deref(), Some("slate"));
        assert!(dst.is_whitelisted("+14155550123").unwrap());
        assert_eq!(dst.load_rcs_session("s1").unwrap().unwrap().state_json, "{\"ok\":true}");

        // Second restore is idempotent (deduplicated)
        let stats2 = restore_encrypted_backup(&dst, &archive, "super-secret-pass").unwrap();
        assert_eq!(stats2.messages_inserted, 0);
        assert_eq!(stats2.messages_deduplicated, 1);
        assert_eq!(dst.list_all_messages().unwrap().len(), 1);
    }

    #[test]
    fn json_xml_csv_and_html_exports_escape_and_preserve_data() {
        let store = seeded_store();

        // JSON
        let json = export_json(&store).unwrap();
        let parsed: BackupSnapshot = serde_json::from_str(&json).unwrap();
        assert_eq!(parsed.messages.len(), 1);
        assert_eq!(parsed.conversations.len(), 1);

        // Android SMS Backup & Restore XML
        let xml = export_sms_backup_restore_xml(&store).unwrap();
        assert!(xml.contains("<smses count=\"1\""));
        assert!(xml.contains("date_sent=\"1710000000000\""));
        assert!(xml.contains("date=\"1710000120000\""));
        assert!(xml.contains("&lt;tag&gt; &amp;"));
        assert!(xml.contains("Alice &lt;Work&gt;"));
        // Verify XML parses cleanly with quick-xml
        let mut reader = quick_xml::Reader::from_str(&xml);
        let mut buf = Vec::new();
        let mut sms_count = 0usize;
        loop {
            match reader.read_event_into(&mut buf) {
                Ok(quick_xml::events::Event::Empty(e)) if e.name().as_ref() == b"sms" => {
                    sms_count += 1;
                }
                Ok(quick_xml::events::Event::Eof) => break,
                Ok(_) => {}
                Err(e) => panic!("invalid exported XML: {e}"),
            }
            buf.clear();
        }
        assert_eq!(sms_count, 1);

        // RFC 4180 CSV
        let csv = export_csv(&store).unwrap();
        assert!(csv.starts_with("message_id,conversation_id,"));
        assert!(csv.contains("\"Hello \"\"world\"\", <tag> & line1\nline2!\""));

        // Printable HTML transcript (zero external CDNs, strictly escaped)
        let html = export_html_transcript(&store, Some("c1")).unwrap();
        assert!(html.contains("<!DOCTYPE html>"));
        assert!(html.contains("@media print"));
        assert!(html.contains("Alice &lt;Work&gt;"));
        assert!(html.contains("&lt;tag&gt; &amp;"));
        assert!(!html.contains("<tag>"));
        assert!(!html.contains("http://"));
        assert!(!html.contains("https://"));
        assert!(html.contains("photo.jpg"));
        assert!(html.contains("❤️"));
    }

    #[test]
    fn webdav_url_join_and_propfind_parsing() {
        let client = WebDavClient::new(WebDavConfig {
            base_url: "https://cloud.example.com/remote.php/dav/files/alice/".into(),
            username: "alice".into(),
            password: "app-password".into(),
        })
        .unwrap();
        assert_eq!(
            client.resolve_url("/backups/2026.velabak"),
            "https://cloud.example.com/remote.php/dav/files/alice/backups/2026.velabak"
        );

        let xml = r#"<?xml version="1.0"?>
<d:multistatus xmlns:d="DAV:">
  <d:response>
    <d:href>/backups/</d:href>
    <d:propstat>
      <d:prop>
        <d:displayname>backups</d:displayname>
        <d:resourcetype><d:collection/></d:resourcetype>
      </d:prop>
    </d:propstat>
  </d:response>
  <d:response>
    <d:href>/backups/msg-2026.velabak</d:href>
    <d:propstat>
      <d:prop>
        <d:displayname>msg-2026.velabak</d:displayname>
        <d:getcontentlength>12345</d:getcontentlength>
        <d:getlastmodified>Wed, 25 Dec 2026 06:00:00 GMT</d:getlastmodified>
        <d:resourcetype/>
      </d:prop>
    </d:propstat>
  </d:response>
</d:multistatus>"#;

        let entries = parse_propfind_xml(xml).unwrap();
        assert_eq!(entries.len(), 2);
        assert!(entries[0].is_collection);
        assert_eq!(entries[1].href, "/backups/msg-2026.velabak");
        assert_eq!(entries[1].content_length, Some(12345));
        assert!(!entries[1].is_collection);
    }
}
