//! SQLite + FTS5 persistence and per-chat Argon2id/ChaCha20-Poly1305 vault storage.

pub mod schema;
pub mod store;
pub mod vault;

pub use schema::CURRENT_SCHEMA_VERSION;
pub use store::{
    build_safe_fts5_query, BatchImportStats, ConversationFilter, MessageStore, RcsSessionRecord,
    Result, SpamWhitelistEntry, StorageError, TrashPurgeStats, DEFAULT_TRASH_RETENTION_MS,
};
pub use vault::{
    create_verifier_b64, decrypt_bytes, decrypt_bytes_with_aad, decrypt_text,
    decrypt_text_with_aad, derive_key, encrypt_bytes, encrypt_bytes_with_aad, encrypt_text,
    encrypt_text_with_aad, generate_nonce, generate_salt, verify_verifier_b64, VaultKdfParams,
    VaultKey, VAULT_ENVELOPE_PREFIX, VAULT_KEY_LEN, VAULT_NONCE_LEN, VAULT_SALT_LEN, VAULT_TAG_LEN,
};

#[cfg(test)]
mod tests {
    use super::*;
    use chrono::{TimeZone, Utc};
    use msg_domain::{
        compute_dedup_key, Attachment, ContactTag, Conversation, CustomFolder, InboxCategory,
        LockScreenRedaction, Message, MessageDirection, MessageStatus, MessageTransport,
        OtpExtract, PassbookCard, PassbookKind, PassbookPayload, Reaction, ReactionSource,
        Recurrence, ScheduledMessage, SearchQuery, SpamPresetPack, SpamRule, SpamRuleKind,
        SpamTargetField, ThreadCustomization, TimestampInfo, TransactionDirection,
    };

    fn make_conv(id: &str, name: &str, category: InboxCategory) -> Conversation {
        Conversation {
            id: id.to_string(),
            android_thread_id: Some(1),
            participants: vec!["+14155550100".to_string()],
            display_name: Some(name.to_string()),
            is_group: false,
            category,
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
            last_message_at_ms: 0,
            last_sim_slot: Some(0),
            last_transport: MessageTransport::Sms,
            rcs_capable: false,
            rcs_group_id: None,
            draft_text: None,
            deleted_at_ms: None,
        }
    }

    fn make_msg(
        id: &str,
        conv_id: &str,
        sender: &str,
        body: &str,
        sent_at_ms: i64,
        received_at_ms: i64,
        direction: MessageDirection,
        sim_slot: Option<i32>,
    ) -> Message {
        let dedup_key = compute_dedup_key(None, sender, sent_at_ms, direction, body);
        Message {
            id: id.to_string(),
            conversation_id: conv_id.to_string(),
            android_msg_id: None,
            rcs_message_id: None,
            sender_address: sender.to_string(),
            recipient_addresses: vec!["+14155550199".to_string()],
            body: body.to_string(),
            direction,
            status: MessageStatus::Delivered,
            transport: MessageTransport::Sms,
            timestamps: TimestampInfo::new(sent_at_ms, received_at_ms),
            sim_subscription_id: sim_slot.map(|s| s + 1),
            sim_slot,
            is_read: direction == MessageDirection::Outgoing,
            is_starred: false,
            is_vault_encrypted: false,
            edited_at_ms: None,
            reply_to_message_id: None,
            deleted_at_ms: None,
            dedup_key,
            attachments: Vec::new(),
            reactions: Vec::new(),
            error_message: None,
        }
    }

    #[test]
    fn fts5_global_in_thread_filters_and_special_chars() {
        let store = MessageStore::open_in_memory().unwrap();
        store
            .upsert_conversation(&make_conv("c1", "Alice", InboxCategory::Personal))
            .unwrap();
        store
            .upsert_conversation(&make_conv("c2", "Bank", InboxCategory::Transactions))
            .unwrap();
        store
            .upsert_conversation(&make_conv("c_spam", "Spammer", InboxCategory::Spam))
            .unwrap();

        let folder = CustomFolder {
            id: "f_work".into(),
            name: "Work".into(),
            color_argb: 0xFF112233,
            icon_name: Some("briefcase".into()),
            sort_order: 0,
            created_at_ms: 1000,
        };
        store.upsert_folder(&folder).unwrap();
        store.assign_conversation_folder("c1", "f_work").unwrap();

        let mut m1 = make_msg(
            "m1",
            "c1",
            "+14155550100",
            "Please review invoice https://example.com/inv-42 before Friday",
            1_000,
            1_000,
            MessageDirection::Incoming,
            Some(0),
        );
        m1.attachments.push(Attachment {
            id: "a1".into(),
            message_id: "m1".into(),
            mime_type: "application/pdf".into(),
            file_name: Some("inv-42.pdf".into()),
            local_uri: "file:///inv-42.pdf".into(),
            byte_size: 2048,
            thumbnail_uri: None,
            width: None,
            height: None,
            duration_ms: None,
            is_encrypted: false,
        });
        store.insert_message(&m1).unwrap();

        store
            .insert_message(&make_msg(
                "m2",
                "c2",
                "HDFCBK",
                "Your invoice payment of $100 succeeded",
                2_000,
                2_000,
                MessageDirection::Incoming,
                Some(1),
            ))
            .unwrap();
        store
            .insert_message(&make_msg(
                "m3",
                "c_spam",
                "BADGUY",
                "Win free invoice prize now!",
                3_000,
                3_000,
                MessageDirection::Incoming,
                Some(0),
            ))
            .unwrap();

        // Global excludes spam by default
        let hits = store
            .search_messages(&SearchQuery {
                text: "invoice".into(),
                ..Default::default()
            })
            .unwrap();
        assert_eq!(hits.len(), 2);

        // Include spam
        let hits = store
            .search_messages(&SearchQuery {
                text: "invoice".into(),
                include_spam: true,
                ..Default::default()
            })
            .unwrap();
        assert_eq!(hits.len(), 3);

        // In-thread search
        let hits = store
            .search_messages(&SearchQuery {
                text: "invoice".into(),
                conversation_id: Some("c1".into()),
                ..Default::default()
            })
            .unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].message_id, "m1");

        // Filters: folder, sim_slot, has_media, has_link, date range, category
        let hits = store
            .search_messages(&SearchQuery {
                text: "invoice".into(),
                folder_id: Some("f_work".into()),
                sim_slot: Some(0),
                has_media: Some(true),
                has_link: Some(true),
                date_from_ms: Some(500),
                date_to_ms: Some(1500),
                ..Default::default()
            })
            .unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].message_id, "m1");

        let hits = store
            .search_messages(&SearchQuery {
                category: Some(InboxCategory::Transactions),
                sim_slot: Some(1),
                has_media: Some(false),
                has_link: Some(false),
                ..Default::default()
            })
            .unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].message_id, "m2");

        // Special FTS5 syntax / injection strings must never error
        for nasty in [
            "\"unclosed",
            "foo OR (bar AND NOT baz)",
            "NEAR/5:test*",
            "*** --- +++",
            "$100",
            "inv-42",
            "http://",
            "a:b {c} [d] ^e ~f",
        ] {
            let res = store.search_messages(&SearchQuery {
                text: nasty.into(),
                include_spam: true,
                include_trash: true,
                ..Default::default()
            });
            assert!(res.is_ok(), "search failed for query {nasty:?}: {res:?}");
        }

        // Pure punctuation LIKE fallback finds "$100" / "$"
        let hits = store
            .search_messages(&SearchQuery {
                text: "$".into(),
                ..Default::default()
            })
            .unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].message_id, "m2");
    }

    #[test]
    fn batch_import_dedup_and_true_timestamps() {
        let store = MessageStore::open_in_memory().unwrap();
        store
            .upsert_conversation(&make_conv("c1", "Bob", InboxCategory::Personal))
            .unwrap();

        let sent = 1_700_000_000_000;
        let received = sent + 3 * 60 * 60 * 1000; // 3 hours delayed

        let mut msgs = Vec::new();
        for i in 0..500 {
            let mut m = make_msg(
                &format!("m{i}"),
                "c1",
                "+14155550101",
                &format!("Message body #{i}"),
                sent + i * 2000,
                received + i * 2000,
                MessageDirection::Incoming,
                Some(0),
            );
            m.android_msg_id = Some(i + 1);
            m.dedup_key = format!("android:{}", i + 1);
            msgs.push(m);
        }

        let s1 = store.batch_import_messages(&msgs).unwrap();
        assert_eq!(s1.total, 500);
        assert_eq!(s1.inserted, 500);
        assert_eq!(s1.deduplicated, 0);
        assert_eq!(s1.conversations_touched, 1);

        // Re-import with duplicates (new UUIDs, same dedup_keys)
        let dupes: Vec<Message> = msgs
            .iter()
            .take(100)
            .enumerate()
            .map(|(i, m)| {
                let mut d = m.clone();
                d.id = format!("dupe_{i}");
                d
            })
            .collect();
        let s2 = store.batch_import_messages(&dupes).unwrap();
        assert_eq!(s2.inserted, 0);
        assert_eq!(s2.deduplicated, 100);

        // Verify idempotent single insert
        let (existing, was_new) = store.insert_message(&dupes[0]).unwrap();
        assert!(!was_new);
        assert_eq!(existing.id, "m0");

        // Verify true sent_at_ms vs received_at_ms preserved
        let page = store.list_messages("c1", 5, 0, false).unwrap();
        assert_eq!(page.len(), 5);
        assert_eq!(page[0].timestamps.sent_at_ms, sent);
        assert_eq!(page[0].timestamps.received_at_ms, received);
        assert!(page[0].timestamps.was_delayed(60_000));

        // Verify unread count updated
        let conv = store.get_conversation("c1").unwrap().unwrap();
        assert_eq!(conv.unread_count, 500);
        store.mark_conversation_read("c1").unwrap();
        assert_eq!(store.get_conversation("c1").unwrap().unwrap().unread_count, 0);
        store.mark_conversation_unread("c1").unwrap();
        assert_eq!(store.get_conversation("c1").unwrap().unwrap().unread_count, 1);
    }

    #[test]
    fn unlimited_pins_and_category_manual_override() {
        let store = MessageStore::open_in_memory().unwrap();
        for i in 0..12 {
            let id = format!("pin_{i}");
            store
                .upsert_conversation(&make_conv(&id, &format!("User {i}"), InboxCategory::Personal))
                .unwrap();
            let order = store.set_pinned(&id, true).unwrap();
            assert_eq!(order, Some(i + 1));
        }

        let listed = store
            .list_conversations(&ConversationFilter::default())
            .unwrap();
        assert_eq!(listed.len(), 12);
        assert!(listed.iter().all(|c| c.is_pinned));
        // Highest pin_order first
        assert_eq!(listed[0].id, "pin_11");
        assert_eq!(listed[11].id, "pin_0");

        store
            .set_category("pin_0", InboxCategory::Updates, true)
            .unwrap();
        let c = store.get_conversation("pin_0").unwrap().unwrap();
        assert_eq!(c.category, InboxCategory::Updates);
        assert!(c.category_manual_override);

        store.set_archived("pin_1", true).unwrap();
        store.set_muted("pin_2", true, Some(9_999_999)).unwrap();
        store.set_draft("pin_3", Some("Draft reply...")).unwrap();
        assert_eq!(
            store.get_conversation("pin_3").unwrap().unwrap().draft_text.as_deref(),
            Some("Draft reply...")
        );
        let non_archived = store
            .list_conversations(&ConversationFilter {
                is_archived: Some(false),
                ..Default::default()
            })
            .unwrap();
        assert_eq!(non_archived.len(), 11);
    }

    #[test]
    fn trash_bin_soft_delete_restore_and_30_day_purge() {
        let store = MessageStore::open_in_memory().unwrap();
        store
            .upsert_conversation(&make_conv("c1", "Keep", InboxCategory::Personal))
            .unwrap();
        store
            .upsert_conversation(&make_conv("c2", "OldTrash", InboxCategory::Personal))
            .unwrap();
        store
            .insert_message(&make_msg(
                "m1",
                "c1",
                "+111",
                "secret keep message",
                1000,
                1000,
                MessageDirection::Incoming,
                None,
            ))
            .unwrap();
        store
            .insert_message(&make_msg(
                "m2",
                "c2",
                "+222",
                "old trashed message",
                2000,
                2000,
                MessageDirection::Incoming,
                None,
            ))
            .unwrap();

        let t0 = 10_000_000_000i64;
        store.soft_delete_message("m1", t0).unwrap();
        assert!(store.list_messages("c1", 10, 0, false).unwrap().is_empty());
        assert_eq!(
            store
                .search_messages(&SearchQuery {
                    text: "secret".into(),
                    ..Default::default()
                })
                .unwrap()
                .len(),
            0
        );
        assert_eq!(
            store
                .search_messages(&SearchQuery {
                    text: "secret".into(),
                    include_trash: true,
                    ..Default::default()
                })
                .unwrap()
                .len(),
            1
        );

        // Restore message
        store.restore_message("m1").unwrap();
        assert_eq!(store.list_messages("c1", 10, 0, false).unwrap().len(), 1);

        // Soft delete c2 at t0 and verify 29 days does NOT purge, 30 days DOES purge
        store.soft_delete_conversation("c2", t0).unwrap();
        let trash_list = store
            .list_conversations(&ConversationFilter {
                only_trash: true,
                ..Default::default()
            })
            .unwrap();
        assert_eq!(trash_list.len(), 1);
        assert_eq!(trash_list[0].id, "c2");

        let day_ms = 24 * 60 * 60 * 1000i64;
        let p_early = store
            .purge_expired_trash(t0 + 29 * day_ms, DEFAULT_TRASH_RETENTION_MS)
            .unwrap();
        assert_eq!(p_early.conversations_deleted, 0);
        assert!(store.get_conversation("c2").unwrap().is_some());

        let p_due = store
            .purge_expired_trash(t0 + 30 * day_ms, DEFAULT_TRASH_RETENTION_MS)
            .unwrap();
        assert_eq!(p_due.conversations_deleted, 1);
        assert_eq!(p_due.messages_deleted, 1);
        assert!(store.get_conversation("c2").unwrap().is_none());
        assert!(store.get_message("m2").unwrap().is_none());

        // empty_trash clears remaining soft-deleted rows
        store.soft_delete_message("m1", t0).unwrap();
        let emptied = store.empty_trash().unwrap();
        assert_eq!(emptied.messages_deleted, 1);
        assert!(store.get_message("m1").unwrap().is_none());
    }

    #[test]
    fn contact_tags_reactions_edit_star_and_customizations() {
        let store = MessageStore::open_in_memory().unwrap();
        store
            .upsert_conversation(&make_conv("c1", "Unknown", InboxCategory::Personal))
            .unwrap();
        store
            .insert_message(&make_msg(
                "m1",
                "c1",
                "+14155550100",
                "Original text",
                1000,
                1000,
                MessageDirection::Incoming,
                Some(0),
            ))
            .unwrap();

        // Contact tags normalize phone number
        store
            .upsert_contact_tag(&ContactTag {
                normalized_address: "+1 (415) 555-0100".into(),
                label: "Landlord".into(),
                note: Some("Temporary until lease ends".into()),
                color_argb: Some(0xFF00AAFF),
                updated_at_ms: 5000,
            })
            .unwrap();
        let tag = store.get_contact_tag(" +14155550100 ").unwrap().unwrap();
        assert_eq!(tag.label, "Landlord");
        assert_eq!(store.list_contact_tags().unwrap().len(), 1);
        store.delete_contact_tag("+14155550100").unwrap();
        assert!(store.get_contact_tag("+14155550100").unwrap().is_none());

        // Reactions + star + edit reindexes FTS5
        store
            .add_reaction(&Reaction {
                id: "r1".into(),
                message_id: "m1".into(),
                emoji: "👍".into(),
                sender: "+1999".into(),
                source: ReactionSource::IosTapback,
                created_at_ms: 2000,
            })
            .unwrap();
        store.set_message_starred("m1", true).unwrap();
        store
            .edit_message_body("m1", "Updated searchable body", 3000)
            .unwrap();
        store
            .update_message_status("m1", MessageStatus::Displayed, None)
            .unwrap();

        let m = store.get_message("m1").unwrap().unwrap();
        assert!(m.is_starred);
        assert_eq!(m.status, MessageStatus::Displayed);
        assert_eq!(m.edited_at_ms, Some(3000));
        assert_eq!(m.reactions.len(), 1);
        assert_eq!(
            store
                .search_messages(&SearchQuery {
                    text: "searchable".into(),
                    ..Default::default()
                })
                .unwrap()
                .len(),
            1
        );
        assert_eq!(
            store
                .search_messages(&SearchQuery {
                    text: "Original".into(),
                    ..Default::default()
                })
                .unwrap()
                .len(),
            0
        );
        store.remove_reaction("r1").unwrap();
        assert!(store.list_reactions("m1").unwrap().is_empty());

        // Thread customization + app settings + RCS sessions
        store
            .upsert_thread_customization(&ThreadCustomization {
                conversation_id: "c1".into(),
                bubble_outgoing_argb: Some(0xFF0055FF),
                bubble_incoming_argb: Some(0xFF222222),
                wallpaper_uri: Some("file:///wp.png".into()),
                ringtone_uri: None,
                vibration_pattern: Some(vec![0, 100, 50, 100]),
                repeat_reminder_minutes: Some(5),
                repeat_reminder_max_count: Some(3),
                is_vip: true,
                default_sim_subscription_id: Some(1),
                preferred_transport: Some(MessageTransport::RcsIms),
                redaction_override: Some(LockScreenRedaction::SenderOnly),
            })
            .unwrap();
        let cust = store.get_thread_customization("c1").unwrap().unwrap();
        assert!(cust.is_vip);
        assert_eq!(cust.vibration_pattern, Some(vec![0, 100, 50, 100]));

        store.set_setting("theme", "amoled").unwrap();
        assert_eq!(store.get_setting("theme").unwrap().as_deref(), Some("amoled"));

        store
            .save_rcs_session("peer:+1415", "{\"mls_epoch\":3}", 9000)
            .unwrap();
        assert_eq!(
            store
                .load_rcs_session("peer:+1415")
                .unwrap()
                .unwrap()
                .state_json,
            "{\"mls_epoch\":3}"
        );
    }

    #[test]
    fn otp_auto_delete_and_monthly_spend_summary() {
        let store = MessageStore::open_in_memory().unwrap();
        store
            .upsert_conversation(&make_conv("c_otp", "Auth", InboxCategory::Otp))
            .unwrap();
        store
            .upsert_conversation(&make_conv("c_bank", "Bank", InboxCategory::Transactions))
            .unwrap();

        store
            .insert_message(&make_msg(
                "m_otp_1",
                "c_otp",
                "AUTH",
                "Your code is 482910",
                1000,
                1000,
                MessageDirection::Incoming,
                None,
            ))
            .unwrap();
        store
            .insert_message(&make_msg(
                "m_otp_2",
                "c_otp",
                "AUTH",
                "Your code is 991204",
                2000,
                2000,
                MessageDirection::Incoming,
                None,
            ))
            .unwrap();

        store
            .upsert_otp_record(&OtpExtract {
                id: "o1".into(),
                message_id: "m_otp_1".into(),
                conversation_id: "c_otp".into(),
                code: "482910".into(),
                service_name: Some("GitHub".into()),
                sender_address: "AUTH".into(),
                created_at_ms: 1000,
                expires_at_ms: Some(10_000),
                auto_delete_at_ms: Some(5_000),
                was_copied: false,
            })
            .unwrap();
        store
            .upsert_otp_record(&OtpExtract {
                id: "o2".into(),
                message_id: "m_otp_2".into(),
                conversation_id: "c_otp".into(),
                code: "991204".into(),
                service_name: Some("Linear".into()),
                sender_address: "AUTH".into(),
                created_at_ms: 2000,
                expires_at_ms: Some(20_000),
                auto_delete_at_ms: Some(25_000),
                was_copied: false,
            })
            .unwrap();

        store.mark_otp_copied("o1").unwrap();
        assert_eq!(store.list_active_otps(3_000).unwrap().len(), 2);

        let purged = store.delete_expired_otps(6_000).unwrap();
        assert_eq!(purged, 1);
        assert!(store.get_message("m_otp_1").unwrap().is_none());
        assert!(store.get_message("m_otp_2").unwrap().is_some());

        // Monthly spend summary
        let march_5 = Utc
            .with_ymd_and_hms(2026, 3, 5, 12, 0, 0)
            .single()
            .unwrap()
            .timestamp_millis();
        let march_20 = Utc
            .with_ymd_and_hms(2026, 3, 20, 18, 0, 0)
            .single()
            .unwrap()
            .timestamp_millis();
        let april_1 = Utc
            .with_ymd_and_hms(2026, 4, 1, 0, 0, 0)
            .single()
            .unwrap()
            .timestamp_millis();

        store
            .insert_message(&make_msg(
                "mb1",
                "c_bank",
                "BANK",
                "Debit USD 42.50",
                march_5,
                march_5,
                MessageDirection::Incoming,
                None,
            ))
            .unwrap();
        store
            .upsert_passbook_card(&PassbookCard {
                id: "p1".into(),
                message_id: "mb1".into(),
                conversation_id: "c_bank".into(),
                kind: PassbookKind::BankTransaction,
                title: "Coffee Shop".into(),
                subtitle: "Debit".into(),
                payload: PassbookPayload::BankTransaction {
                    direction: TransactionDirection::Debit,
                    currency: "usd".into(),
                    amount: 42.50,
                    merchant: Some("Coffee Shop".into()),
                    account_last4: Some("1234".into()),
                    balance_after: Some(500.0),
                },
                occurred_at_ms: march_5,
                is_dismissed: false,
            })
            .unwrap();
        store
            .upsert_passbook_card(&PassbookCard {
                id: "p2".into(),
                message_id: "mb1".into(),
                conversation_id: "c_bank".into(),
                kind: PassbookKind::BankTransaction,
                title: "Payroll".into(),
                subtitle: "Credit".into(),
                payload: PassbookPayload::BankTransaction {
                    direction: TransactionDirection::Credit,
                    currency: "USD".into(),
                    amount: 1000.0,
                    merchant: Some("ACME Corp".into()),
                    account_last4: Some("1234".into()),
                    balance_after: Some(1500.0),
                },
                occurred_at_ms: march_20,
                is_dismissed: false,
            })
            .unwrap();
        store
            .upsert_passbook_card(&PassbookCard {
                id: "p3".into(),
                message_id: "mb1".into(),
                conversation_id: "c_bank".into(),
                kind: PassbookKind::BankTransaction,
                title: "April rent".into(),
                subtitle: "Debit".into(),
                payload: PassbookPayload::BankTransaction {
                    direction: TransactionDirection::Debit,
                    currency: "USD".into(),
                    amount: 2000.0,
                    merchant: None,
                    account_last4: None,
                    balance_after: None,
                },
                occurred_at_ms: april_1,
                is_dismissed: false,
            })
            .unwrap();

        let summary = store.monthly_spend_summary(2026, 3).unwrap();
        assert_eq!(summary.len(), 1);
        assert_eq!(summary[0].currency, "USD");
        assert!((summary[0].total_debit - 42.50).abs() < 1e-6);
        assert!((summary[0].total_credit - 1000.0).abs() < 1e-6);
        assert_eq!(summary[0].transaction_count, 2);
    }

    #[test]
    fn spam_rules_whitelist_and_scheduled_recurrence() {
        let store = MessageStore::open_in_memory().unwrap();
        store
            .upsert_conversation(&make_conv("c1", "Friend", InboxCategory::Personal))
            .unwrap();

        store
            .upsert_spam_rule(&SpamRule {
                id: "sr1".into(),
                name: "Block crypto promo".into(),
                kind: SpamRuleKind::Keyword,
                target: SpamTargetField::Body,
                pattern: "free bitcoin".into(),
                case_sensitive: false,
                enabled: true,
                score_weight: 80,
                preset_pack: Some(SpamPresetPack::PhishingUrls),
                created_at_ms: 100,
            })
            .unwrap();
        assert_eq!(store.list_spam_rules(true).unwrap().len(), 1);
        store.delete_spam_rule("sr1").unwrap();
        assert!(store.list_spam_rules(false).unwrap().is_empty());

        store
            .add_spam_whitelist("+1 (415) 555-9999", Some("Mom"), 100)
            .unwrap();
        assert!(store.is_whitelisted("+14155559999").unwrap());
        assert!(!store.is_whitelisted("+14155550000").unwrap());
        store.remove_spam_whitelist("+14155559999").unwrap();
        assert!(!store.is_whitelisted("+14155559999").unwrap());

        let base_ts = Utc
            .with_ymd_and_hms(2026, 1, 15, 9, 0, 0)
            .single()
            .unwrap()
            .timestamp_millis();
        store
            .upsert_scheduled_message(&ScheduledMessage {
                id: "sch1".into(),
                conversation_id: "c1".into(),
                recipient_addresses: vec!["+14155550100".into()],
                body: "Monthly reminder".into(),
                sim_subscription_id: Some(1),
                transport: MessageTransport::Sms,
                scheduled_for_ms: base_ts,
                recurrence: Recurrence::Monthly,
                is_active: true,
                last_sent_at_ms: None,
                created_at_ms: base_ts - 1000,
            })
            .unwrap();
        store
            .upsert_scheduled_message(&ScheduledMessage {
                id: "sch2".into(),
                conversation_id: "c1".into(),
                recipient_addresses: vec!["+14155550100".into()],
                body: "One-off".into(),
                sim_subscription_id: Some(1),
                transport: MessageTransport::Sms,
                scheduled_for_ms: base_ts,
                recurrence: Recurrence::Once,
                is_active: true,
                last_sent_at_ms: None,
                created_at_ms: base_ts - 1000,
            })
            .unwrap();

        let due = store.list_due_scheduled(base_ts).unwrap();
        assert_eq!(due.len(), 2);

        let advanced = store.mark_scheduled_sent("sch1", base_ts + 500).unwrap().unwrap();
        assert!(advanced.is_active);
        assert!(advanced.scheduled_for_ms > base_ts);

        let done = store.mark_scheduled_sent("sch2", base_ts + 500).unwrap().unwrap();
        assert!(!done.is_active);
        assert_eq!(store.list_due_scheduled(base_ts + 1000).unwrap().len(), 0);
    }

    #[test]
    fn vault_encryption_wrong_passphrase_and_tamper_rejection() {
        let store = MessageStore::open_in_memory().unwrap();
        store
            .upsert_conversation(&make_conv("c_vault", "Secret Chat", InboxCategory::Personal))
            .unwrap();
        store
            .insert_message(&make_msg(
                "mv1",
                "c_vault",
                "+1555",
                "Top secret nuclear recipe",
                1000,
                1000,
                MessageDirection::Incoming,
                None,
            ))
            .unwrap();

        // Locking before unlocking vault must fail
        assert!(store.set_vault_locked("c_vault", true).is_err());

        store.unlock_vault("correct horse battery staple").unwrap();
        assert!(store.is_vault_unlocked());

        // Standalone encrypt/decrypt round-trip + tamper detection
        let ct_text = store.encrypt_text_with_vault("hello vault").unwrap();
        assert!(ct_text.starts_with(VAULT_ENVELOPE_PREFIX));
        assert_eq!(
            store.decrypt_text_with_vault(&ct_text).unwrap(),
            "hello vault"
        );
        let mut ct_bytes = store.encrypt_bytes_with_vault(b"binary payload").unwrap();
        assert_eq!(
            store.decrypt_bytes_with_vault(&ct_bytes).unwrap(),
            b"binary payload"
        );
        // Flip a byte in ciphertext -> authentication tag must reject
        let last = ct_bytes.len() - 1;
        ct_bytes[last] ^= 0xFF;
        assert!(store.decrypt_bytes_with_vault(&ct_bytes).is_err());

        // Lock conversation in DB
        let count = store.set_vault_locked("c_vault", true).unwrap();
        assert_eq!(count, 1);
        let locked_msg = store.get_message("mv1").unwrap().unwrap();
        assert!(locked_msg.is_vault_encrypted);
        assert!(locked_msg.body.starts_with(VAULT_ENVELOPE_PREFIX));
        assert!(!locked_msg.body.contains("nuclear"));
        assert_eq!(
            store
                .get_conversation("c_vault")
                .unwrap()
                .unwrap()
                .last_message_preview,
            "Locked message"
        );
        // Must NOT be searchable in FTS5 while locked
        assert_eq!(
            store
                .search_messages(&SearchQuery {
                    text: "nuclear".into(),
                    ..Default::default()
                })
                .unwrap()
                .len(),
            0
        );

        // Lock vault & verify wrong passphrase rejected
        store.lock_vault();
        assert!(!store.is_vault_unlocked());
        assert!(store.unlock_vault("wrong passphrase").is_err());
        assert!(!store.is_vault_unlocked());

        // Re-unlock with right passphrase and unlock conversation
        store.unlock_vault("correct horse battery staple").unwrap();
        let unlocked_count = store.set_vault_locked("c_vault", false).unwrap();
        assert_eq!(unlocked_count, 1);
        let restored = store.get_message("mv1").unwrap().unwrap();
        assert!(!restored.is_vault_encrypted);
        assert_eq!(restored.body, "Top secret nuclear recipe");

        // Now searchable in FTS5 again
        assert_eq!(
            store
                .search_messages(&SearchQuery {
                    text: "nuclear".into(),
                    ..Default::default()
                })
                .unwrap()
                .len(),
            1
        );
    }

    #[test]
    fn indexed_entities_fts5_search_and_bucket_counts() {
        use msg_domain::{IndexedEntity, IndexedEntityKind};

        let store = MessageStore::open_in_memory().unwrap();
        store
            .upsert_conversation(&make_conv("c_idx", "Jordan", InboxCategory::Personal))
            .unwrap();
        let msg = make_msg(
            "m_idx_1",
            "c_idx",
            "+15125550100",
            "Meet at 742 Evergreen Terrace, Austin, TX 78701 with lease_agreement_2026.pdf",
            1_766_600_000_000,
            1_766_600_000_000,
            MessageDirection::Incoming,
            Some(0),
        );
        store.insert_message(&msg).unwrap();

        let entities = vec![
            IndexedEntity {
                id: "ent_addr_1".into(),
                message_id: "m_idx_1".into(),
                conversation_id: "c_idx".into(),
                conversation_title: "Jordan".into(),
                kind: IndexedEntityKind::Address,
                value: "742 Evergreen Terrace, Austin, TX 78701".into(),
                display_label: "Street Address".into(),
                context_snippet: "Meet at 742 Evergreen Terrace".into(),
                timestamp_ms: 1_766_600_000_000,
                score: 1.0,
            },
            IndexedEntity {
                id: "ent_file_1".into(),
                message_id: "m_idx_1".into(),
                conversation_id: "c_idx".into(),
                conversation_title: "Jordan".into(),
                kind: IndexedEntityKind::File,
                value: "lease_agreement_2026.pdf".into(),
                display_label: "PDF file".into(),
                context_snippet: "with lease_agreement_2026.pdf".into(),
                timestamp_ms: 1_766_600_000_000,
                score: 1.0,
            },
        ];
        store.upsert_indexed_entities("m_idx_1", &entities).unwrap();

        let addrs = store
            .query_indexed_entities(Some(IndexedEntityKind::Address), "Evergreen", 20)
            .unwrap();
        assert_eq!(addrs.len(), 1);
        assert!(addrs[0].value.contains("Austin"));

        let files = store
            .query_indexed_entities(Some(IndexedEntityKind::File), "lease", 20)
            .unwrap();
        assert_eq!(files.len(), 1);
        assert_eq!(files[0].value, "lease_agreement_2026.pdf");

        let counts = store.list_index_bucket_counts().unwrap();
        assert!(counts.iter().any(|b| b.kind == IndexedEntityKind::Address && b.count == 1));
        assert!(counts.iter().any(|b| b.kind == IndexedEntityKind::File && b.count == 1));
    }
}
