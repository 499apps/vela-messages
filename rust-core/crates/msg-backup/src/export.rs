use std::collections::HashMap;
use std::io::Cursor;

use chrono::{TimeZone, Utc};
use msg_domain::{Conversation, Message, MessageDirection, MessageStatus, MessageTransport};
use msg_storage::MessageStore;
use quick_xml::events::{BytesDecl, BytesEnd, BytesStart, Event};
use quick_xml::Writer;

use crate::backup::build_snapshot;
use crate::{BackupError, Result};

/// Exports the full message store snapshot as pretty-printed JSON.
pub fn export_json(store: &MessageStore) -> Result<String> {
    let snapshot = build_snapshot(store)?;
    Ok(serde_json::to_string_pretty(&snapshot)?)
}

/// Exports all messages in Android SMS Backup & Restore XML format (`<smses><sms .../></smses>`).
/// Preserves both `date` (`received_at_ms`) and `date_sent` (`sent_at_ms`).
pub fn export_sms_backup_restore_xml(store: &MessageStore) -> Result<String> {
    let conversations = store.list_all_conversations()?;
    let conv_map: HashMap<&str, &Conversation> =
        conversations.iter().map(|c| (c.id.as_str(), c)).collect();
    let messages = store.list_all_messages()?;

    let mut writer = Writer::new_with_indent(Cursor::new(Vec::new()), b' ', 2);
    writer
        .write_event(Event::Decl(BytesDecl::new("1.0", Some("UTF-8"), Some("yes"))))
        .map_err(|e| BackupError::Xml(e.to_string()))?;

    let backup_date = Utc::now().timestamp_millis().to_string();
    let count = messages.len().to_string();
    let mut root = BytesStart::new("smses");
    root.push_attribute(("count", count.as_str()));
    root.push_attribute(("backup_date", backup_date.as_str()));
    writer
        .write_event(Event::Start(root))
        .map_err(|e| BackupError::Xml(e.to_string()))?;

    for msg in &messages {
        let mut sms = BytesStart::new("sms");
        let address = if msg.direction == MessageDirection::Incoming {
            msg.sender_address.as_str()
        } else {
            msg.recipient_addresses
                .first()
                .map(|s| s.as_str())
                .unwrap_or(msg.sender_address.as_str())
        };
        let msg_type = match msg.direction {
            MessageDirection::Incoming => "1",
            MessageDirection::Outgoing => "2",
        };
        let status = match msg.status {
            MessageStatus::Delivered | MessageStatus::Sent | MessageStatus::Displayed => "0",
            MessageStatus::PendingDelay | MessageStatus::Scheduled | MessageStatus::Sending => "32",
            MessageStatus::Failed => "64",
        };
        let date = msg.timestamps.received_at_ms.to_string();
        let date_sent = msg.timestamps.sent_at_ms.to_string();
        let read = if msg.is_read { "1" } else { "0" };
        let locked = if msg.is_starred { "1" } else { "0" };
        let sub_id = msg
            .sim_subscription_id
            .map(|s| s.to_string())
            .unwrap_or_else(|| "-1".to_string());
        let readable_date = format_timestamp(msg.timestamps.sent_at_ms);
        let contact_name = conv_map
            .get(msg.conversation_id.as_str())
            .and_then(|c| c.display_name.as_deref().or(c.contact_tag.as_deref()))
            .unwrap_or("(Unknown)");

        sms.push_attribute(("protocol", "0"));
        sms.push_attribute(("address", address));
        sms.push_attribute(("date", date.as_str()));
        sms.push_attribute(("type", msg_type));
        sms.push_attribute(("subject", "null"));
        sms.push_attribute(("body", msg.body.as_str()));
        sms.push_attribute(("toa", "null"));
        sms.push_attribute(("sc_toa", "null"));
        sms.push_attribute(("service_center", "null"));
        sms.push_attribute(("read", read));
        sms.push_attribute(("status", status));
        sms.push_attribute(("locked", locked));
        sms.push_attribute(("date_sent", date_sent.as_str()));
        sms.push_attribute(("sub_id", sub_id.as_str()));
        sms.push_attribute(("readable_date", readable_date.as_str()));
        sms.push_attribute(("contact_name", contact_name));

        writer
            .write_event(Event::Empty(sms))
            .map_err(|e| BackupError::Xml(e.to_string()))?;
    }

    writer
        .write_event(Event::End(BytesEnd::new("smses")))
        .map_err(|e| BackupError::Xml(e.to_string()))?;

    let bytes = writer.into_inner().into_inner();
    String::from_utf8(bytes).map_err(|e| BackupError::InvalidFormat(e.to_string()))
}

/// Exports all messages as RFC 4180 CSV with proper quoting and escaping.
pub fn export_csv(store: &MessageStore) -> Result<String> {
    let conversations = store.list_all_conversations()?;
    let conv_map: HashMap<&str, &Conversation> =
        conversations.iter().map(|c| (c.id.as_str(), c)).collect();
    let messages = store.list_all_messages()?;

    let mut out = String::new();
    out.push_str(
        "message_id,conversation_id,conversation_title,direction,transport,status,sender,recipients,sent_at_ms,received_at_ms,sent_at_iso,sim_slot,is_read,is_starred,attachment_count,body\r\n",
    );

    for msg in &messages {
        let conv_title = conv_map
            .get(msg.conversation_id.as_str())
            .and_then(|c| c.display_name.as_deref().or(c.contact_tag.as_deref()))
            .unwrap_or("");
        let recipients = msg.recipient_addresses.join(";");
        let fields: [String; 16] = [
            msg.id.clone(),
            msg.conversation_id.clone(),
            conv_title.to_string(),
            direction_label(msg.direction).to_string(),
            transport_label(msg.transport).to_string(),
            status_label(msg.status).to_string(),
            msg.sender_address.clone(),
            recipients,
            msg.timestamps.sent_at_ms.to_string(),
            msg.timestamps.received_at_ms.to_string(),
            format_timestamp(msg.timestamps.sent_at_ms),
            msg.sim_slot.map(|s| s.to_string()).unwrap_or_default(),
            msg.is_read.to_string(),
            msg.is_starred.to_string(),
            msg.attachments.len().to_string(),
            msg.body.clone(),
        ];
        for (idx, field) in fields.iter().enumerate() {
            if idx > 0 {
                out.push(',');
            }
            out.push_str(&csv_escape(field));
        }
        out.push_str("\r\n");
    }

    Ok(out)
}

/// Exports either a single conversation or all conversations as a standalone, printable HTML/PDF-ready
/// transcript. Contains zero external URLs/CDNs and strictly escapes all untrusted text.
pub fn export_html_transcript(store: &MessageStore, conversation_id: Option<&str>) -> Result<String> {
    let conversations: Vec<Conversation> = match conversation_id {
        Some(id) => match store.get_conversation(id)? {
            Some(c) => vec![c],
            None => Vec::new(),
        },
        None => store.list_all_conversations()?,
    };

    let mut messages_by_conv: HashMap<String, Vec<Message>> = HashMap::new();
    match conversation_id {
        Some(id) => {
            messages_by_conv.insert(id.to_string(), store.list_messages(id, 2000, 0, true)?);
        }
        None => {
            for msg in store.list_all_messages()? {
                messages_by_conv
                    .entry(msg.conversation_id.clone())
                    .or_default()
                    .push(msg);
            }
        }
    }

    let doc_title = match conversation_id {
        Some(_) => conversations
            .first()
            .and_then(|c| c.display_name.as_deref())
            .unwrap_or("Conversation Transcript"),
        None => "Messages Export Transcript",
    };

    let mut html = String::with_capacity(4096);
    html.push_str("<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n<meta charset=\"UTF-8\">\n");
    html.push_str("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">\n");
    html.push_str(&format!("<title>{}</title>\n", html_escape(doc_title)));
    html.push_str(TRANSCRIPT_CSS);
    html.push_str("</head>\n<body>\n<main class=\"container\">\n");
    html.push_str(&format!(
        "<header class=\"doc-header\"><h1>{}</h1><p class=\"meta\">Exported {} &middot; {} conversation(s)</p></header>\n",
        html_escape(doc_title),
        html_escape(&format_timestamp(Utc::now().timestamp_millis())),
        conversations.len()
    ));

    for conv in &conversations {
        let title = conv
            .display_name
            .as_deref()
            .or(conv.contact_tag.as_deref())
            .unwrap_or(&conv.id);
        let msgs = messages_by_conv
            .get(&conv.id)
            .map(Vec::as_slice)
            .unwrap_or(&[]);

        html.push_str("<section class=\"thread\">\n");
        html.push_str(&format!(
            "<div class=\"thread-header\"><h2>{}</h2><span class=\"thread-meta\">{} &middot; {} message(s)</span></div>\n",
            html_escape(title),
            html_escape(&conv.participants.join(", ")),
            msgs.len()
        ));

        for msg in msgs {
            let role_class = match msg.direction {
                MessageDirection::Incoming => "incoming",
                MessageDirection::Outgoing => "outgoing",
            };
            let sent_str = format_timestamp(msg.timestamps.sent_at_ms);
            let delayed_note = if msg.timestamps.was_delayed(60_000) {
                format!(
                    " (received {})",
                    format_timestamp(msg.timestamps.received_at_ms)
                )
            } else {
                String::new()
            };
            html.push_str(&format!("<article class=\"msg {role_class}\">\n"));
            html.push_str(&format!(
                "<div class=\"msg-meta\"><strong>{}</strong> &middot; {} &middot; {}{}</div>\n",
                html_escape(&msg.sender_address),
                html_escape(transport_label(msg.transport)),
                html_escape(&sent_str),
                html_escape(&delayed_note)
            ));
            html.push_str(&format!(
                "<div class=\"msg-body\">{}</div>\n",
                html_escape(&msg.body).replace('\n', "<br>")
            ));
            if !msg.attachments.is_empty() {
                html.push_str("<div class=\"msg-attachments\">");
                for att in &msg.attachments {
                    let label = att.file_name.as_deref().unwrap_or(&att.mime_type);
                    html.push_str(&format!(
                        "<span class=\"chip\">{} ({})</span>",
                        html_escape(label),
                        html_escape(&att.mime_type)
                    ));
                }
                html.push_str("</div>\n");
            }
            if !msg.reactions.is_empty() {
                html.push_str("<div class=\"msg-reactions\">");
                for rx in &msg.reactions {
                    html.push_str(&format!(
                        "<span class=\"rx\">{}</span>",
                        html_escape(&rx.emoji)
                    ));
                }
                html.push_str("</div>\n");
            }
            html.push_str("</article>\n");
        }

        html.push_str("</section>\n");
    }

    html.push_str("</main>\n</body>\n</html>\n");
    Ok(html)
}

pub fn csv_escape(field: &str) -> String {
    if field.contains([',', '"', '\r', '\n']) {
        let escaped = field.replace('"', "\"\"");
        format!("\"{escaped}\"")
    } else {
        field.to_string()
    }
}

pub fn html_escape(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for ch in input.chars() {
        match ch {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&#39;"),
            other => out.push(other),
        }
    }
    out
}

fn format_timestamp(ts_ms: i64) -> String {
    Utc.timestamp_millis_opt(ts_ms)
        .single()
        .map(|dt| dt.format("%Y-%m-%d %H:%M:%S UTC").to_string())
        .unwrap_or_else(|| ts_ms.to_string())
}

fn direction_label(d: MessageDirection) -> &'static str {
    match d {
        MessageDirection::Incoming => "incoming",
        MessageDirection::Outgoing => "outgoing",
    }
}

fn transport_label(t: MessageTransport) -> &'static str {
    match t {
        MessageTransport::Sms => "SMS",
        MessageTransport::Mms => "MMS",
        MessageTransport::RcsIms => "RCS",
        MessageTransport::RcsMlsPeer => "RCS-MLS",
    }
}

fn status_label(s: MessageStatus) -> &'static str {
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

const TRANSCRIPT_CSS: &str = r#"<style>
  :root { color-scheme: light; }
  body { font-family: system-ui, -apple-system, Segoe UI, Roboto, sans-serif; margin: 0; background: #f6f7f9; color: #1b1f24; }
  .container { max-width: 820px; margin: 24px auto; padding: 0 20px 48px; }
  .doc-header { border-bottom: 2px solid #d0d7de; padding-bottom: 12px; margin-bottom: 24px; }
  .doc-header h1 { margin: 0 0 6px; font-size: 1.5rem; }
  .meta, .thread-meta, .msg-meta { font-size: 0.78rem; color: #57606a; }
  .thread { background: #ffffff; border: 1px solid #d8dee4; border-radius: 10px; padding: 16px; margin-bottom: 20px; page-break-inside: avoid; }
  .thread-header { border-bottom: 1px solid #eaeef2; padding-bottom: 8px; margin-bottom: 12px; display: flex; justify-content: space-between; align-items: baseline; gap: 12px; }
  .thread-header h2 { margin: 0; font-size: 1.1rem; }
  .msg { border-radius: 10px; padding: 10px 12px; margin: 8px 0; max-width: 82%; page-break-inside: avoid; }
  .msg.incoming { background: #eef1f5; margin-right: auto; }
  .msg.outgoing { background: #dbeafe; margin-left: auto; }
  .msg-body { margin-top: 4px; white-space: pre-wrap; word-wrap: break-word; line-height: 1.4; }
  .msg-attachments, .msg-reactions { margin-top: 6px; display: flex; flex-wrap: wrap; gap: 6px; }
  .chip { background: #ffffff; border: 1px solid #cbd5e1; border-radius: 6px; padding: 2px 6px; font-size: 0.75rem; }
  .rx { background: #ffffff; border-radius: 999px; padding: 1px 6px; font-size: 0.8rem; border: 1px solid #d8dee4; }
  @media print {
    body { background: #ffffff; }
    .container { max-width: none; margin: 0; padding: 0; }
    .thread { border: 1px solid #ccc; }
  }
</style>
"#;
