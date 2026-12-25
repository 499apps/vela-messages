use std::sync::{Arc, Mutex};
use std::time::Duration;

use futures_util::StreamExt;
use msg_domain::{
    Conversation, DomainError, InboxCategory, Message, MessageDirection, MessageStatus,
    MessageTransport, OtpExtract, Reaction, ReactionSource, SearchHit, SearchQuery, SimInfo,
    TimestampInfo,
};
use msg_lan_sync::{LanEvent, LanSyncBackend, LanSyncConfig, LanSyncServer};
use reqwest::StatusCode;
use tokio_tungstenite::tungstenite::Message as WsMessage;

struct MockState {
    conversations: Vec<Conversation>,
    messages: Vec<Message>,
    sims: Vec<SimInfo>,
    otps: Vec<OtpExtract>,
    marked_read: Vec<String>,
}

struct MockBackend {
    state: Mutex<MockState>,
}

impl MockBackend {
    fn seeded() -> Self {
        let conv = Conversation {
            id: "conv-1".to_string(),
            android_thread_id: Some(10),
            participants: vec!["+14155550101".to_string()],
            display_name: Some("Maya Lin".to_string()),
            is_group: false,
            category: InboxCategory::Personal,
            category_manual_override: false,
            folder_ids: vec![],
            contact_tag: None,
            is_pinned: true,
            pin_order: Some(1),
            is_archived: false,
            is_muted: false,
            mute_until_ms: None,
            is_vault_locked: false,
            unread_count: 2,
            last_message_id: Some("msg-1".to_string()),
            last_message_preview: "Dinner at 7?".to_string(),
            last_message_at_ms: 1_700_000_120_000,
            last_sim_slot: Some(0),
            last_transport: MessageTransport::Sms,
            rcs_capable: true,
            rcs_group_id: None,
            draft_text: None,
            deleted_at_ms: None,
        };

        let msg = Message {
            id: "msg-1".to_string(),
            conversation_id: "conv-1".to_string(),
            android_msg_id: Some(101),
            rcs_message_id: None,
            sender_address: "+14155550101".to_string(),
            recipient_addresses: vec!["me".to_string()],
            body: "Dinner at 7?".to_string(),
            direction: MessageDirection::Incoming,
            status: MessageStatus::Displayed,
            transport: MessageTransport::Sms,
            timestamps: TimestampInfo::new(1_700_000_000_000, 1_700_000_120_000),
            sim_subscription_id: Some(1),
            sim_slot: Some(0),
            is_read: false,
            is_starred: false,
            is_vault_encrypted: false,
            edited_at_ms: None,
            reply_to_message_id: None,
            deleted_at_ms: None,
            dedup_key: "android:101".to_string(),
            attachments: vec![],
            reactions: vec![Reaction {
                id: "rx-1".to_string(),
                message_id: "msg-1".to_string(),
                emoji: "❤️".to_string(),
                sender: "+14155550101".to_string(),
                source: ReactionSource::Local,
                created_at_ms: 1_700_000_125_000,
            }],
            error_message: None,
        };

        let sims = vec![
            SimInfo {
                subscription_id: 1,
                slot_index: 0,
                display_name: "Personal".to_string(),
                carrier_name: "Vela Telecom".to_string(),
                color_argb: 0xff2563eb,
                phone_number: Some("+14155550199".to_string()),
            },
            SimInfo {
                subscription_id: 2,
                slot_index: 1,
                display_name: "Work".to_string(),
                carrier_name: "North Carrier".to_string(),
                color_argb: 0xff16a34a,
                phone_number: Some("+14155550200".to_string()),
            },
        ];

        let otps = vec![OtpExtract {
            id: "otp-1".to_string(),
            message_id: "msg-otp".to_string(),
            conversation_id: "conv-otp".to_string(),
            code: "482910".to_string(),
            service_name: Some("Acme Bank".to_string()),
            sender_address: "ACMEBK".to_string(),
            created_at_ms: 1_700_000_130_000,
            expires_at_ms: Some(1_700_000_430_000),
            auto_delete_at_ms: None,
            was_copied: false,
        }];

        Self {
            state: Mutex::new(MockState {
                conversations: vec![conv],
                messages: vec![msg],
                sims,
                otps,
                marked_read: vec![],
            }),
        }
    }
}

impl LanSyncBackend for MockBackend {
    fn list_conversations(
        &self,
        category: Option<InboxCategory>,
        limit: u32,
    ) -> Result<Vec<Conversation>, DomainError> {
        let state = self.state.lock().unwrap();
        let list = state
            .conversations
            .iter()
            .filter(|c| category.map_or(true, |cat| c.category == cat))
            .take(limit as usize)
            .cloned()
            .collect();
        Ok(list)
    }

    fn get_messages(&self, conversation_id: &str, limit: u32) -> Result<Vec<Message>, DomainError> {
        let state = self.state.lock().unwrap();
        let list = state
            .messages
            .iter()
            .filter(|m| m.conversation_id == conversation_id)
            .take(limit as usize)
            .cloned()
            .collect();
        Ok(list)
    }

    fn search_messages(&self, query: &SearchQuery) -> Result<Vec<SearchHit>, DomainError> {
        let state = self.state.lock().unwrap();
        let needle = query.text.to_ascii_lowercase();
        let hits = state
            .messages
            .iter()
            .filter(|m| {
                query
                    .conversation_id
                    .as_deref()
                    .map_or(true, |cid| m.conversation_id == cid)
                    && m.body.to_ascii_lowercase().contains(&needle)
            })
            .take(query.limit as usize)
            .map(|m| SearchHit {
                message_id: m.id.clone(),
                conversation_id: m.conversation_id.clone(),
                conversation_title: "Maya Lin".to_string(),
                sender_address: m.sender_address.clone(),
                snippet: m.body.clone(),
                sent_at_ms: m.timestamps.sent_at_ms,
                sim_slot: m.sim_slot,
                transport: m.transport,
            })
            .collect();
        Ok(hits)
    }

    fn list_sims(&self) -> Result<Vec<SimInfo>, DomainError> {
        Ok(self.state.lock().unwrap().sims.clone())
    }

    fn list_otps(&self) -> Result<Vec<OtpExtract>, DomainError> {
        Ok(self.state.lock().unwrap().otps.clone())
    }

    fn send_message(
        &self,
        conversation_id: &str,
        body: &str,
        sim_subscription_id: Option<i32>,
    ) -> Result<Message, DomainError> {
        let mut state = self.state.lock().unwrap();
        let sim_slot = sim_subscription_id.and_then(|sub_id| {
            state
                .sims
                .iter()
                .find(|s| s.subscription_id == sub_id)
                .map(|s| s.slot_index)
        });
        let msg = Message {
            id: Message::new_id(),
            conversation_id: conversation_id.to_string(),
            android_msg_id: None,
            rcs_message_id: None,
            sender_address: "me".to_string(),
            recipient_addresses: vec!["+14155550101".to_string()],
            body: body.to_string(),
            direction: MessageDirection::Outgoing,
            status: MessageStatus::Sent,
            transport: MessageTransport::Sms,
            timestamps: TimestampInfo::now(1_700_000_200_000),
            sim_subscription_id,
            sim_slot,
            is_read: true,
            is_starred: false,
            is_vault_encrypted: false,
            edited_at_ms: None,
            reply_to_message_id: None,
            deleted_at_ms: None,
            dedup_key: "mock:out:1".to_string(),
            attachments: vec![],
            reactions: vec![],
            error_message: None,
        };
        state.messages.push(msg.clone());
        Ok(msg)
    }

    fn mark_conversation_read(&self, conversation_id: &str) -> Result<(), DomainError> {
        let mut state = self.state.lock().unwrap();
        if let Some(conv) = state
            .conversations
            .iter_mut()
            .find(|c| c.id == conversation_id)
        {
            conv.unread_count = 0;
        }
        state.marked_read.push(conversation_id.to_string());
        Ok(())
    }
}

#[tokio::test]
async fn lan_sync_end_to_end() {
    let backend = Arc::new(MockBackend::seeded());
    let config = LanSyncConfig {
        bind_addr: "127.0.0.1".to_string(),
        port: 0,
        ..Default::default()
    };

    let server = LanSyncServer::start(config, backend.clone())
        .await
        .expect("server should start on loopback ephemeral port");
    let pairing = server.pairing_info();
    assert_eq!(pairing.host_ip, "127.0.0.1");
    assert_eq!(pairing.port, server.port());
    assert!(pairing.qr_uri.starts_with(&format!(
        "vela-lan://127.0.0.1:{}?token={}&fp={}",
        pairing.port, pairing.pairing_token, pairing.fingerprint
    )));

    let base_url = format!("http://127.0.0.1:{}", server.port());
    let client = reqwest::Client::new();

    // 1. Embedded web UI returns HTTP 200 HTML with zero external URLs.
    let index_resp = client.get(&base_url).send().await.expect("GET /");
    assert_eq!(index_resp.status(), StatusCode::OK);
    let html = index_resp.text().await.expect("html body");
    assert!(html.contains("Vela Messages"));
    assert!(!html.contains("http://"), "HTML must not embed external http:// URLs");
    assert!(!html.contains("https://"), "HTML must not embed external https:// URLs");

    // 2. Health endpoint is public.
    let health_resp = client
        .get(format!("{base_url}/api/health"))
        .send()
        .await
        .expect("GET /api/health");
    assert_eq!(health_resp.status(), StatusCode::OK);

    // 3. Unauthenticated protected route returns 401.
    let unauth_resp = client
        .get(format!("{base_url}/api/conversations"))
        .send()
        .await
        .expect("unauth GET /api/conversations");
    assert_eq!(unauth_resp.status(), StatusCode::UNAUTHORIZED);

    // 4. Invalid pairing token returns 401.
    let bad_pair = client
        .post(format!("{base_url}/api/pair"))
        .json(&serde_json::json!({
            "pairing_token": "invalid-token",
            "device_name": "Evil Laptop"
        }))
        .send()
        .await
        .expect("bad pair");
    assert_eq!(bad_pair.status(), StatusCode::UNAUTHORIZED);

    // 5. Valid pairing exchanges token for bearer session token.
    let pair_resp = client
        .post(format!("{base_url}/api/pair"))
        .json(&serde_json::json!({
            "pairing_token": pairing.pairing_token,
            "device_name": "ThinkPad X1"
        }))
        .send()
        .await
        .expect("valid pair");
    assert_eq!(pair_resp.status(), StatusCode::OK);
    let pair_json: serde_json::Value = pair_resp.json().await.expect("pair json");
    let session_token = pair_json["session_token"]
        .as_str()
        .expect("session_token string")
        .to_string();
    assert!(!session_token.is_empty());
    assert_eq!(server.list_paired_sessions().len(), 1);

    let auth_header = format!("Bearer {session_token}");

    // 6. List conversations.
    let convs: Vec<Conversation> = client
        .get(format!("{base_url}/api/conversations?category=personal&limit=20"))
        .header("Authorization", &auth_header)
        .send()
        .await
        .expect("list conversations")
        .error_for_status()
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(convs.len(), 1);
    assert_eq!(convs[0].id, "conv-1");

    // 7. Get messages.
    let msgs: Vec<Message> = client
        .get(format!("{base_url}/api/conversations/conv-1/messages?limit=50"))
        .header("Authorization", &auth_header)
        .send()
        .await
        .expect("get messages")
        .error_for_status()
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(msgs.len(), 1);
    assert_eq!(msgs[0].body, "Dinner at 7?");
    assert_eq!(msgs[0].reactions.len(), 1);

    // 8. Search.
    let hits: Vec<SearchHit> = client
        .get(format!("{base_url}/api/search?q=dinner&limit=10"))
        .header("Authorization", &auth_header)
        .send()
        .await
        .expect("search")
        .error_for_status()
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(hits.len(), 1);
    assert_eq!(hits[0].message_id, "msg-1");

    // 9. List SIMs and OTPs.
    let sims: Vec<SimInfo> = client
        .get(format!("{base_url}/api/sims"))
        .header("Authorization", &auth_header)
        .send()
        .await
        .expect("sims")
        .error_for_status()
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(sims.len(), 2);

    let otps: Vec<OtpExtract> = client
        .get(format!("{base_url}/api/otps"))
        .header("Authorization", &auth_header)
        .send()
        .await
        .expect("otps")
        .error_for_status()
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(otps.len(), 1);
    assert_eq!(otps[0].code, "482910");

    // 10. WebSocket rejects unauthenticated upgrade and receives live NewMessage when authorized.
    let ws_unauth = tokio_tungstenite::connect_async(format!(
        "ws://127.0.0.1:{}/ws?token=bad-token",
        server.port()
    ))
    .await;
    assert!(ws_unauth.is_err(), "WebSocket must reject invalid token");

    let (mut ws_stream, _) = tokio_tungstenite::connect_async(format!(
        "ws://127.0.0.1:{}/ws?token={session_token}",
        server.port()
    ))
    .await
    .expect("WebSocket connects with valid session token");

    // 11. Send message via REST and verify both REST response and WS broadcast.
    let sent: Message = client
        .post(format!("{base_url}/api/messages/send"))
        .header("Authorization", &auth_header)
        .json(&serde_json::json!({
            "conversation_id": "conv-1",
            "body": "See you there!",
            "sim_subscription_id": 2
        }))
        .send()
        .await
        .expect("send message")
        .error_for_status()
        .unwrap()
        .json()
        .await
        .unwrap();
    assert_eq!(sent.body, "See you there!");
    assert_eq!(sent.sim_slot, Some(1));

    // Confirm WS received the send broadcast.
    let ws_msg = tokio::time::timeout(Duration::from_secs(3), ws_stream.next())
        .await
        .expect("WS timeout waiting for NewMessage")
        .expect("WS stream ended")
        .expect("WS frame error");
    if let WsMessage::Text(text) = ws_msg {
        let ev: LanEvent = serde_json::from_str(&text).expect("valid LanEvent JSON");
        match ev {
            LanEvent::NewMessage { message } => assert_eq!(message.body, "See you there!"),
            other => panic!("expected NewMessage, got {other:?}"),
        }
    } else {
        panic!("expected text frame from WS");
    }

    // 12. Explicitly broadcast a live incoming NewMessage event.
    let incoming = Message {
        id: "msg-live-2".to_string(),
        conversation_id: "conv-1".to_string(),
        android_msg_id: Some(202),
        rcs_message_id: None,
        sender_address: "+14155550101".to_string(),
        recipient_addresses: vec!["me".to_string()],
        body: "Running 5 min late!".to_string(),
        direction: MessageDirection::Incoming,
        status: MessageStatus::Displayed,
        transport: MessageTransport::Sms,
        timestamps: TimestampInfo::now(1_700_000_250_000),
        sim_subscription_id: Some(1),
        sim_slot: Some(0),
        is_read: false,
        is_starred: false,
        is_vault_encrypted: false,
        edited_at_ms: None,
        reply_to_message_id: None,
        deleted_at_ms: None,
        dedup_key: "android:202".to_string(),
        attachments: vec![],
        reactions: vec![],
        error_message: None,
    };
    server.broadcast_event(LanEvent::NewMessage {
        message: incoming.clone(),
    });

    let ws_live = tokio::time::timeout(Duration::from_secs(3), ws_stream.next())
        .await
        .expect("WS timeout waiting for live broadcast")
        .expect("WS stream ended")
        .expect("WS frame error");
    if let WsMessage::Text(text) = ws_live {
        let ev: LanEvent = serde_json::from_str(&text).expect("valid LanEvent JSON");
        match ev {
            LanEvent::NewMessage { message } => assert_eq!(message.id, "msg-live-2"),
            other => panic!("expected NewMessage, got {other:?}"),
        }
    } else {
        panic!("expected text frame from WS");
    }

    // 13. Mark conversation read.
    let read_resp = client
        .post(format!("{base_url}/api/conversations/conv-1/read"))
        .header("Authorization", &auth_header)
        .send()
        .await
        .expect("mark read");
    assert_eq!(read_resp.status(), StatusCode::OK);
    assert_eq!(backend.state.lock().unwrap().marked_read, vec!["conv-1"]);

    // 14. Revoke all sessions immediately invalidates HTTP & disconnects WS.
    let revoked_count = server.revoke_all_sessions();
    assert_eq!(revoked_count, 1);
    assert_eq!(server.list_paired_sessions().len(), 0);

    let revoked_http = client
        .get(format!("{base_url}/api/conversations"))
        .header("Authorization", &auth_header)
        .send()
        .await
        .expect("post-revoke GET /api/conversations");
    assert_eq!(revoked_http.status(), StatusCode::UNAUTHORIZED);

    // WS should receive SessionRevoked event and then close.
    let revoked_ws = tokio::time::timeout(Duration::from_secs(3), ws_stream.next())
        .await
        .expect("WS timeout waiting for SessionRevoked")
        .expect("WS stream ended")
        .expect("WS frame error");
    if let WsMessage::Text(text) = revoked_ws {
        let ev: LanEvent = serde_json::from_str(&text).expect("valid LanEvent JSON");
        assert!(matches!(ev, LanEvent::SessionRevoked { session_id: None }));
    } else {
        panic!("expected SessionRevoked text frame, got {revoked_ws:?}");
    }

    server.shutdown().await;
}
