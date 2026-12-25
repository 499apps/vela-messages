use std::sync::{Arc, Mutex};

use chrono::{TimeZone, Utc};
use vela_core::{
    IncomingMessageInput, OutboundSmsHost, OutgoingMessageInput, SipDelegateHost, VelaEngine,
    VelaError,
};

struct RecordingSipHost {
    sent: Mutex<Vec<(String, String)>>,
}

impl RecordingSipHost {
    fn new() -> Self {
        Self {
            sent: Mutex::new(Vec::new()),
        }
    }
}

impl SipDelegateHost for RecordingSipHost {
    fn send_outbound_sip(&self, raw_sip: String, transport_hint: String) -> Result<(), VelaError> {
        self.sent.lock().unwrap().push((raw_sip, transport_hint));
        Ok(())
    }
}

struct RecordingSmsHost {
    dispatched: Mutex<Vec<(String, Vec<String>, String, Option<i32>)>>,
}

impl RecordingSmsHost {
    fn new() -> Self {
        Self {
            dispatched: Mutex::new(Vec::new()),
        }
    }
}

impl OutboundSmsHost for RecordingSmsHost {
    fn dispatch_sms(
        &self,
        conversation_id: String,
        recipients: Vec<String>,
        body: String,
        sim_subscription_id: Option<i32>,
    ) -> Result<String, VelaError> {
        self.dispatched
            .lock()
            .unwrap()
            .push((conversation_id, recipients, body, sim_subscription_id));
        Ok("sms-dispatched-1".to_string())
    }
}

fn incoming(
    sender: &str,
    body: &str,
    sent_at_ms: i64,
    received_at_ms: i64,
    conv_id: Option<&str>,
) -> IncomingMessageInput {
    IncomingMessageInput {
        conversation_id: conv_id.map(str::to_string),
        android_thread_id: None,
        android_msg_id: None,
        rcs_message_id: None,
        sender_address: sender.to_string(),
        recipient_addresses: vec!["+14155550199".to_string()],
        body: body.to_string(),
        transport: "sms".to_string(),
        sent_at_ms,
        received_at_ms,
        sim_subscription_id: Some(1),
        sim_slot: Some(0),
        is_known_contact: false,
        display_name: None,
        otp_retention_hours: Some(24),
        reply_to_message_id: None,
        attachments: Vec::new(),
    }
}

#[test]
fn inbound_pipeline_otp_passbook_tapback_spam_and_whitelist() {
    let engine = VelaEngine::open_in_memory().unwrap();
    let march_10 = Utc
        .with_ymd_and_hms(2026, 3, 10, 12, 0, 0)
        .single()
        .unwrap()
        .timestamp_millis();

    // 1. OTP extraction + dual timestamps preserved + idempotent dedup
    let otp_in = incoming(
        "google",
        "G-482910 is your Google verification code. Do not share.",
        march_10,
        march_10 + 180_000,
        None,
    );
    let otp_res = engine.ingest_incoming_message(otp_in.clone()).unwrap();
    assert!(otp_res.was_new);
    assert_eq!(otp_res.category, "otp");
    assert!(!otp_res.is_spam);
    assert_eq!(otp_res.otp_code.as_deref(), Some("G-482910"));
    assert!(otp_res.otp_auto_delete_at_ms.is_some());

    // Duplicate ingest is idempotent
    let otp_dup = engine.ingest_incoming_message(otp_in).unwrap();
    assert!(!otp_dup.was_new);
    assert_eq!(otp_dup.message_id, otp_res.message_id);

    // Check dual timestamps preserved
    let msgs = engine
        .get_messages(otp_res.conversation_id.clone(), 10, 0)
        .unwrap();
    assert_eq!(msgs.len(), 1);
    assert_eq!(msgs[0].sent_at_ms, march_10);
    assert_eq!(msgs[0].received_at_ms, march_10 + 180_000);

    let active_otps = engine.list_active_otps(10).unwrap();
    assert_eq!(active_otps.len(), 1);
    engine.mark_otp_copied(active_otps[0].id.clone()).unwrap();
    assert!(engine.list_active_otps(10).unwrap()[0].was_copied);

    // Expire OTPs cleanly
    let deleted_otps = engine
        .delete_expired_otps(otp_res.otp_auto_delete_at_ms.unwrap() + 1)
        .unwrap();
    assert_eq!(deleted_otps, 1);

    // 2. Passbook card extraction + monthly spend JSON
    let bank_res = engine
        .ingest_incoming_message(incoming(
            "vk-hdfcbk",
            "Rs. 2,150.00 debited from A/c XX9900 at AMAZON on 10-03-2026. Avl Bal: Rs. 18,400.00.",
            march_10,
            march_10,
            None,
        ))
        .unwrap();
    assert_eq!(bank_res.category, "transactions");
    assert_eq!(bank_res.passbook_cards_count, 1);
    let cards = engine
        .list_passbook_cards(Some("bank_transaction".to_string()), 10)
        .unwrap();
    assert_eq!(cards.len(), 1);
    let spend_json = engine.get_monthly_spend_json(2026, 3).unwrap();
    assert!(spend_json.contains("2150"));
    assert!(spend_json.contains("INR"));
    engine.dismiss_passbook_card(cards[0].id.clone()).unwrap();
    assert!(engine.list_passbook_cards(None, 10).unwrap().is_empty());

    // 2b. Internal entity indexing for addresses, files, links, codes
    let _ent_msg = engine
        .ingest_incoming_message(incoming(
            "+15125550177",
            "Drop off lease_agreement_2026.pdf at 742 Evergreen Terrace, Austin, TX 78701. Tracking 1Z999AA10123456784 https://maps.google.com/?q=Austin",
            march_10,
            march_10,
            None,
        ))
        .unwrap();
    let buckets = engine.list_index_buckets().unwrap();
    assert!(buckets.iter().any(|b| b.kind == "address" && b.count >= 1));
    assert!(buckets.iter().any(|b| b.kind == "file" && b.count >= 1));
    let addr_hits = engine
        .query_indexed_entities(Some("address".to_string()), "Evergreen".to_string(), 20)
        .unwrap();
    assert!(!addr_hits.is_empty());
    let rebuilt = engine.rebuild_entity_index().unwrap();
    assert!(rebuilt >= 3);

    // 3. iOS Tapback Add & Remove applied to prior outgoing message
    let out = engine
        .prepare_outgoing_message(OutgoingMessageInput {
            conversation_id: "thread:+14155550101".to_string(),
            recipient_addresses: vec!["+14155550101".to_string()],
            body: "See you at 7pm for dinner!".to_string(),
            transport: "sms".to_string(),
            sim_subscription_id: Some(1),
            sim_slot: Some(0),
            undo_delay_secs: 0,
            reply_to_message_id: None,
            sender_address: Some("me".to_string()),
            now_ms: Some(march_10),
            attachments: Vec::new(),
        })
        .unwrap();

    let tb_add = engine
        .ingest_incoming_message(incoming(
            "+1 (415) 555-0101",
            "Loved \u{201C}See you at 7pm for dinner!\u{201D}",
            march_10 + 1000,
            march_10 + 1000,
            Some("thread:+14155550101"),
        ))
        .unwrap();
    assert_eq!(
        tb_add.tapback_applied_to_message_id.as_deref(),
        Some(out.id.as_str())
    );
    let thread_msgs = engine
        .get_messages("thread:+14155550101".to_string(), 10, 0)
        .unwrap();
    let target = thread_msgs.iter().find(|m| m.id == out.id).unwrap();
    assert_eq!(target.reactions.len(), 1);
    assert_eq!(target.reactions[0].emoji, "❤️");

    let tb_rem = engine
        .ingest_incoming_message(incoming(
            "+1 (415) 555-0101",
            "Removed a heart from \"See you at 7pm for dinner!\"",
            march_10 + 2000,
            march_10 + 2000,
            Some("thread:+14155550101"),
        ))
        .unwrap();
    assert_eq!(
        tb_rem.tapback_applied_to_message_id.as_deref(),
        Some(out.id.as_str())
    );
    let thread_msgs = engine
        .get_messages("thread:+14155550101".to_string(), 10, 0)
        .unwrap();
    assert!(thread_msgs
        .iter()
        .find(|m| m.id == out.id)
        .unwrap()
        .reactions
        .is_empty());

    // 4. Spam preset quarantine + whitelist override + export/import rules
    engine
        .set_spam_preset_enabled("phishing_urls".to_string(), true)
        .unwrap();
    let spam_res = engine
        .ingest_incoming_message(incoming(
            "+15551112222",
            "USPS: Your package is held at the warehouse due to incomplete address. Pay redelivery fee at https://usps-track.xyz/pay",
            march_10 + 3000,
            march_10 + 3000,
            None,
        ))
        .unwrap();
    assert!(spam_res.is_spam);
    assert_eq!(spam_res.category, "spam");
    assert!(spam_res.spam_reason.is_some());
    assert!(spam_res.matched_rule_name.is_some());

    // Mark not spam & whitelist -> future messages from same sender bypass spam rules
    engine
        .mark_not_spam_and_whitelist(spam_res.conversation_id.clone())
        .unwrap();
    assert!(engine
        .list_spam_whitelist()
        .unwrap()
        .contains(&"+15551112222".to_string()));
    let after_wl = engine
        .ingest_incoming_message(incoming(
            "+1 (555) 111-2222",
            "Your bank account has been suspended! Visit https://bit.ly/3xyz99 immediately.",
            march_10 + 4000,
            march_10 + 4000,
            None,
        ))
        .unwrap();
    assert!(!after_wl.is_spam);
    assert_eq!(after_wl.category, "personal");

    // Batch import with dedup stats
    let batch_json = serde_json::json!([
        {
            "sender_address": "+14155550200",
            "body": "Batch hello 1",
            "sent_at_ms": march_10 + 5000,
            "android_msg_id": 777
        },
        {
            "sender_address": "+14155550200",
            "body": "Batch hello 1 dup",
            "sent_at_ms": march_10 + 5000,
            "android_msg_id": 777
        },
        {
            "sender_address": "me",
            "recipient_addresses": ["+14155550200"],
            "direction": "outgoing",
            "body": "Batch reply",
            "sent_at_ms": march_10 + 6000,
            "android_msg_id": 778
        }
    ])
    .to_string();
    let import_stats = engine.batch_import_messages(batch_json).unwrap();
    assert_eq!(import_stats.total, 3);
    assert_eq!(import_stats.inserted, 2);
    assert_eq!(import_stats.deduplicated, 1);

    // Custom spam rule round-trip
    let rule_json = serde_json::json!({
        "id": "r-crypto",
        "name": "Block crypto scam",
        "kind": "keyword",
        "target": "body",
        "pattern": "free airdrop",
        "case_sensitive": false,
        "enabled": true,
        "score_weight": 100,
        "preset_pack": null,
        "created_at_ms": march_10
    })
    .to_string();
    engine.upsert_spam_rule_json(rule_json).unwrap();
    let exported_rules = engine.export_spam_rules_json().unwrap();
    assert!(exported_rules.contains("r-crypto"));
    engine.delete_spam_rule("r-crypto".to_string()).unwrap();
    let imported_count = engine.import_spam_rules_json(exported_rules).unwrap();
    assert_eq!(imported_count, 1);
    engine.set_spam_threshold(50).unwrap();
    let custom_spam = engine
        .ingest_incoming_message(incoming(
            "+15559990000",
            "Claim your free airdrop token!",
            march_10 + 7000,
            march_10 + 7000,
            None,
        ))
        .unwrap();
    assert!(custom_spam.is_spam);
}

#[test]
fn fts5_search_pins_folders_tags_trash_and_undo_send() {
    let engine = VelaEngine::open_in_memory().unwrap();
    let t0 = 1_750_000_000_000i64;

    // Unlimited pins (10 conversations)
    let mut conv_ids = Vec::new();
    for i in 0..10 {
        let res = engine
            .ingest_incoming_message(incoming(
                &format!("+141555503{i:02}"),
                &format!("Quarterly architecture review note #{i}"),
                t0 + i * 1000,
                t0 + i * 1000,
                None,
            ))
            .unwrap();
        engine
            .set_conversation_pinned(res.conversation_id.clone(), true)
            .unwrap();
        conv_ids.push(res.conversation_id);
    }

    let pinned_list = engine
        .list_conversations(None, None, false, false, false, 50, 0)
        .unwrap();
    assert_eq!(pinned_list.len(), 10);
    assert!(pinned_list.iter().all(|c| c.is_pinned));
    assert_eq!(pinned_list[0].id, conv_ids[9]);

    // Folders & filtering
    let work = engine
        .create_folder("Work".to_string(), 0xFF1166CC, Some("briefcase".to_string()))
        .unwrap();
    assert_eq!(engine.list_folders().unwrap().len(), 1);
    engine
        .assign_folder(conv_ids[0].clone(), work.id.clone())
        .unwrap();
    let in_work = engine
        .list_conversations(None, Some(work.id.clone()), false, false, false, 50, 0)
        .unwrap();
    assert_eq!(in_work.len(), 1);
    assert_eq!(in_work[0].id, conv_ids[0]);
    engine
        .unassign_folder(conv_ids[0].clone(), work.id.clone())
        .unwrap();
    engine.delete_folder(work.id).unwrap();

    // Contact tags
    engine
        .set_contact_tag(
            "+1 (415) 555-0300".to_string(),
            "Contractor".to_string(),
            Some("Kitchen remodel".to_string()),
            Some(0xFFFF8800),
        )
        .unwrap();
    assert_eq!(engine.list_contact_tags().unwrap().len(), 1);
    engine
        .remove_contact_tag("+14155550300".to_string())
        .unwrap();
    assert!(engine.list_contact_tags().unwrap().is_empty());

    // FTS5 global & in-thread search
    let global_hits = engine
        .search_messages(serde_json::json!({ "text": "architecture" }).to_string())
        .unwrap();
    assert_eq!(global_hits.len(), 10);
    let in_thread = engine
        .search_messages(
            serde_json::json!({
                "text": "architecture",
                "conversation_id": conv_ids[3]
            })
            .to_string(),
        )
        .unwrap();
    assert_eq!(in_thread.len(), 1);
    assert_eq!(in_thread[0].conversation_id, conv_ids[3]);

    // Undo-Send pending & cancel
    let pending = engine
        .prepare_outgoing_message(OutgoingMessageInput {
            conversation_id: conv_ids[0].clone(),
            recipient_addresses: vec!["+14155550300".to_string()],
            body: "Oops wrong chat!".to_string(),
            transport: "sms".to_string(),
            sim_subscription_id: Some(1),
            sim_slot: Some(0),
            undo_delay_secs: 5,
            reply_to_message_id: None,
            sender_address: None,
            now_ms: Some(t0 + 20_000),
            attachments: Vec::new(),
        })
        .unwrap();
    assert_eq!(pending.status, "pending_delay");
    engine.cancel_pending_message(pending.id.clone()).unwrap();
    let active_msgs = engine.get_messages(conv_ids[0].clone(), 50, 0).unwrap();
    assert!(!active_msgs.iter().any(|m| m.id == pending.id));

    // Edit, star, reaction, draft, read/unread
    let editable_id = active_msgs[0].id.clone();
    engine
        .edit_message(editable_id.clone(), "Edited searchable sapphire".to_string(), t0 + 30_000)
        .unwrap();
    engine.toggle_message_star(editable_id.clone(), true).unwrap();
    engine
        .add_reaction(
            editable_id.clone(),
            "👍".to_string(),
            "me".to_string(),
            "local".to_string(),
        )
        .unwrap();
    engine
        .set_draft(conv_ids[0].clone(), Some("Draft text".to_string()))
        .unwrap();
    engine.mark_conversation_read(conv_ids[0].clone()).unwrap();
    engine.mark_conversation_unread(conv_ids[0].clone()).unwrap();

    let edited_hits = engine
        .search_messages(serde_json::json!({ "text": "sapphire" }).to_string())
        .unwrap();
    assert_eq!(edited_hits.len(), 1);

    // 30-day Trash soft delete / restore / purge / empty
    engine
        .soft_delete_conversation(conv_ids[1].clone(), t0)
        .unwrap();
    assert_eq!(
        engine
            .list_conversations(None, None, false, false, false, 50, 0)
            .unwrap()
            .len(),
        9
    );
    engine.restore_conversation(conv_ids[1].clone()).unwrap();
    assert_eq!(
        engine
            .list_conversations(None, None, false, false, false, 50, 0)
            .unwrap()
            .len(),
        10
    );

    engine
        .soft_delete_conversation(conv_ids[2].clone(), t0)
        .unwrap();
    let day_ms = 24 * 60 * 60 * 1000i64;
    assert_eq!(engine.purge_expired_trash(t0 + 29 * day_ms, 30).unwrap(), 0);
    assert!(engine.purge_expired_trash(t0 + 30 * day_ms, 30).unwrap() >= 1);

    engine
        .soft_delete_conversation(conv_ids[3].clone(), t0)
        .unwrap();
    assert!(engine.empty_trash().unwrap() >= 1);
}

#[test]
fn vault_lock_unlock_wrong_passphrase_and_search_redaction() {
    let engine = VelaEngine::open_in_memory().unwrap();
    let res = engine
        .ingest_incoming_message(incoming(
            "+14155550400",
            "Top secret obsidian launch code",
            1_750_000_000_000,
            1_750_000_000_000,
            None,
        ))
        .unwrap();

    assert!(!engine.is_vault_configured());
    assert!(!engine.is_vault_unlocked());

    engine.unlock_vault("correct-horse-battery".to_string()).unwrap();
    assert!(engine.is_vault_configured());
    assert!(engine.is_vault_unlocked());

    // Lock conversation -> encrypts body and hides from FTS5 search
    engine
        .set_conversation_vault_locked(res.conversation_id.clone(), true)
        .unwrap();
    let locked_msgs = engine
        .get_messages(res.conversation_id.clone(), 10, 0)
        .unwrap();
    assert!(locked_msgs[0].is_vault_encrypted);
    assert!(locked_msgs[0].body.starts_with("velavault:v1:"));
    assert!(engine
        .search_messages(serde_json::json!({ "text": "obsidian" }).to_string())
        .unwrap()
        .is_empty());

    // Lock vault -> wrong passphrase rejected
    engine.lock_vault();
    assert!(!engine.is_vault_unlocked());
    assert!(engine.unlock_vault("wrong-passphrase".to_string()).is_err());
    assert!(!engine.is_vault_unlocked());

    // Right passphrase unlocks & decrypts conversation back into FTS5
    engine.unlock_vault("correct-horse-battery".to_string()).unwrap();
    engine
        .set_conversation_vault_locked(res.conversation_id.clone(), false)
        .unwrap();
    let unlocked_msgs = engine.get_messages(res.conversation_id, 10, 0).unwrap();
    assert!(!unlocked_msgs[0].is_vault_encrypted);
    assert_eq!(unlocked_msgs[0].body, "Top secret obsidian launch code");
    assert_eq!(
        engine
            .search_messages(serde_json::json!({ "text": "obsidian" }).to_string())
            .unwrap()
            .len(),
        1
    );
}

#[test]
fn backup_exports_settings_reminders_scheduling_and_lan_sync() {
    let engine = VelaEngine::open_in_memory().unwrap();
    let t0 = 1_750_000_000_000i64;
    let res = engine
        .ingest_incoming_message(incoming(
            "+14155550500",
            "Hello backup <world> & friends!",
            t0,
            t0,
            None,
        ))
        .unwrap();

    // Settings, thread customization & unread reminders
    engine
        .set_setting("ui.theme".to_string(), "amoled".to_string())
        .unwrap();
    assert_eq!(
        engine.get_setting("ui.theme".to_string()).unwrap().as_deref(),
        Some("amoled")
    );
    assert!(engine.list_settings_json().unwrap().contains("amoled"));

    let cust_json = serde_json::json!({
        "conversation_id": res.conversation_id,
        "bubble_outgoing_argb": 0xFF0055FFu32 as i64,
        "bubble_incoming_argb": null,
        "wallpaper_uri": null,
        "ringtone_uri": null,
        "vibration_pattern": [0, 80, 40, 80],
        "repeat_reminder_minutes": 15,
        "repeat_reminder_max_count": 3,
        "is_vip": true,
        "default_sim_subscription_id": 1,
        "preferred_transport": "rcs_ims",
        "redaction_override": null
    })
    .to_string();
    engine.set_thread_customization_json(cust_json).unwrap();
    assert!(engine
        .get_thread_customization_json(res.conversation_id.clone())
        .unwrap()
        .contains("\"is_vip\": true"));

    assert!(engine
        .list_conversations_needing_reminder(t0 + 10 * 60_000)
        .unwrap()
        .is_empty());
    let due_reminders = engine
        .list_conversations_needing_reminder(t0 + 20 * 60_000)
        .unwrap();
    assert_eq!(due_reminders.len(), 1);
    assert!(due_reminders[0].is_vip);

    // Scheduling
    let sched_out = engine
        .schedule_message_json(
            serde_json::json!({
                "id": "",
                "conversation_id": res.conversation_id,
                "recipient_addresses": ["+14155550500"],
                "body": "Happy birthday!",
                "sim_subscription_id": 1,
                "transport": "sms",
                "scheduled_for_ms": t0 + 60_000,
                "recurrence": "once",
                "is_active": true,
                "last_sent_at_ms": null,
                "created_at_ms": t0
            })
            .to_string(),
        )
        .unwrap();
    let sched_val: serde_json::Value = serde_json::from_str(&sched_out).unwrap();
    let sched_id = sched_val["id"].as_str().unwrap().to_string();
    assert!(engine.list_scheduled_json().unwrap().contains(&sched_id));
    assert!(engine
        .list_due_scheduled_json(t0 + 60_000)
        .unwrap()
        .contains(&sched_id));
    engine
        .mark_scheduled_sent(sched_id.clone(), t0 + 60_000)
        .unwrap();
    assert!(!engine
        .list_due_scheduled_json(t0 + 120_000)
        .unwrap()
        .contains(&sched_id));
    engine.delete_scheduled(sched_id).unwrap();

    // Encrypted .velabak backup + restore into fresh engine + 4 open export formats
    let tmp = std::env::temp_dir().join(format!("vela_ffi_test_{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&tmp).unwrap();
    let bak_path = tmp.join("backup.velabak").to_string_lossy().to_string();
    let written = engine
        .create_encrypted_backup_file(bak_path.clone(), "backup-passphrase".to_string())
        .unwrap();
    assert!(written > 48);

    let restored = VelaEngine::open_in_memory().unwrap();
    assert!(restored
        .restore_encrypted_backup_file(bak_path.clone(), "wrong-pass".to_string())
        .is_err());
    let stats_json = restored
        .restore_encrypted_backup_file(bak_path, "backup-passphrase".to_string())
        .unwrap();
    assert!(stats_json.contains("\"messages_inserted\": 1"));
    assert_eq!(
        restored.get_setting("ui.theme".to_string()).unwrap().as_deref(),
        Some("amoled")
    );

    for (fmt, ext, expected) in [
        ("json", "json", "Hello backup <world> & friends!"),
        ("xml", "xml", "<smses count=\"1\""),
        ("csv", "csv", "Hello backup <world> & friends!"),
        ("html", "html", "&lt;world&gt; &amp;"),
    ] {
        let out_path = tmp.join(format!("export.{ext}"));
        let bytes = engine
            .export_backup_to_file(
                fmt.to_string(),
                out_path.to_string_lossy().to_string(),
                if fmt == "html" {
                    Some(res.conversation_id.clone())
                } else {
                    None
                },
            )
            .unwrap();
        assert!(bytes > 0);
        let text = std::fs::read_to_string(&out_path).unwrap();
        assert!(text.contains(expected), "format {fmt} missing {expected}");
    }
    let _ = std::fs::remove_dir_all(&tmp);

    // LAN Sync start / info / sessions / stop
    engine
        .register_sims(vec![vela_core::SimInfoFfi {
            subscription_id: 1,
            slot_index: 0,
            display_name: "Personal".to_string(),
            carrier_name: "Vela".to_string(),
            color_argb: 0xFF2563EB,
            phone_number: Some("+14155550199".to_string()),
        }])
        .unwrap();
    engine
        .set_outbound_sms_host(Arc::new(RecordingSmsHost::new()))
        .unwrap();

    assert!(engine.get_lan_sync_info().is_none());
    let info = engine.start_lan_sync("127.0.0.1".to_string(), 0).unwrap();
    assert!(info.port > 0);
    assert!(info.qr_uri.starts_with("vela-lan://127.0.0.1:"));
    assert_eq!(engine.get_lan_sync_info().unwrap().port, info.port);
    assert_eq!(engine.list_lan_sessions_json().unwrap().trim(), "[]");
    engine.revoke_lan_session("nonexistent".to_string()).unwrap();
    engine.revoke_all_lan_sessions().unwrap();
    engine.stop_lan_sync().unwrap();
    assert!(engine.get_lan_sync_info().is_none());
}

#[test]
fn rcs_sip_delegate_acs_and_mls_e2ee_round_trip() {
    let engine = VelaEngine::open_in_memory().unwrap();

    // Initially unavailable
    assert!(!engine.get_rcs_status().is_available);

    // Register Android SipDelegateHost callback
    let sip_host = Arc::new(RecordingSipHost::new());
    engine.register_sip_delegate_host(sip_host.clone()).unwrap();
    assert!(engine.get_rcs_status().is_available);
    assert_eq!(
        engine.get_rcs_status().status,
        "android_sip_delegate_active"
    );

    // Simulate unavailable status & recovery
    engine
        .set_android_sip_delegate_status(false, Some("Carrier deregistered".to_string()))
        .unwrap();
    let down = engine.get_rcs_status();
    assert!(!down.is_available);
    assert!(down.detail.contains("Carrier deregistered"));

    engine.set_android_sip_delegate_status(true, None).unwrap();
    assert!(engine.get_rcs_status().is_available);

    // Inbound raw SIP message parsing
    let raw_sip = "MESSAGE sip:+14155550199@ims.local SIP/2.0\r\n\
Via: SIP/2.0/TLS pcscf.ims.local\r\n\
From: <sip:+14155550101@ims.local>;tag=abc\r\n\
To: <sip:+14155550199@ims.local>\r\n\
Call-ID: call-1@ims.local\r\n\
CSeq: 1 MESSAGE\r\n\
Content-Type: text/plain\r\n\
Content-Length: 5\r\n\
\r\n\
Hello";
    engine
        .on_android_sip_message_received(raw_sip.to_string())
        .unwrap();

    // ACS XML parser
    let acs_xml = r#"<?xml version="1.0"?>
<wap-provisioningdoc version="1.1">
  <characteristic type="VERS">
    <parm name="version" value="2"/>
    <parm name="validity" value="86400"/>
  </characteristic>
  <characteristic type="APPLICATION">
    <parm name="AppID" value="ap2001"/>
    <characteristic type="ConRef">
      <parm name="ConRef" value="ims"/>
    </characteristic>
    <parm name="Home_network_domain_name" value="ims.mnc001.mcc001.3gppnetwork.org"/>
  </characteristic>
</wap-provisioningdoc>"#;
    let acs_json = engine.parse_acs_xml_json(acs_xml.to_string()).unwrap();
    assert!(acs_json.contains("ims.mnc001.mcc001.3gppnetwork.org"));

    // RFC 9420 MLS E2EE round-trip persisted in msg-storage rcs_sessions
    let alice = "sip:+14155550101@ims.local".to_string();
    let bob = "sip:+14155550102@ims.local".to_string();
    let group_id = "chat-mls-1".to_string();

    engine.mls_create_participant(alice.clone()).unwrap();
    engine.mls_create_participant(bob.clone()).unwrap();
    let bob_kp = engine.mls_export_key_package(bob.clone()).unwrap();
    engine
        .mls_create_group(alice.clone(), group_id.clone())
        .unwrap();

    let add_json = engine
        .mls_add_member(alice.clone(), group_id.clone(), bob_kp)
        .unwrap();
    let add_val: serde_json::Value = serde_json::from_str(&add_json).unwrap();
    let welcome_b64 = add_val["welcome_b64"][0].as_str().unwrap().to_string();
    engine
        .mls_join_from_welcome(bob.clone(), group_id.clone(), welcome_b64)
        .unwrap();

    let envelope_json = engine
        .mls_encrypt_text(
            alice.clone(),
            group_id.clone(),
            "Hello Bob via Vela MLS!".to_string(),
        )
        .unwrap();
    let decrypted = engine
        .mls_decrypt_text(bob, group_id, envelope_json)
        .unwrap();
    assert_eq!(decrypted, "Hello Bob via Vela MLS!");
}
