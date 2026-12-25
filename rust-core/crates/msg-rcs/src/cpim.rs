//! RFC 3862 CPIM (Common Presence and Instant Messaging) envelope with
//! GSMA RCS Universal Profile 2.7 / 3.0 extensions (reply, reaction, edit, delete, MLS).

use chrono::{DateTime, Utc};
use msg_domain::ReactionSource;
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::error::RcsError;

pub const IMDN_NAMESPACE_URI: &str = "urn:ietf:params:imdn";
pub const GSMA_REFERENCE_NAMESPACE_URI: &str = "urn:gsma:params:xml:ns:rcs:rcs:rr";
pub const DEFAULT_IMDN_DISPOSITION: &str = "positive-delivery, display";

/// GSMA UP 2.7 `Reference-Type` values for threaded replies, reactions, edits, and deletes.
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum CpimReferenceType {
    Reply,
    Reaction,
    Edit,
    Delete,
    Custom(String),
}

impl CpimReferenceType {
    pub fn as_str(&self) -> &str {
        match self {
            Self::Reply => "Reply",
            Self::Reaction => "Reaction",
            Self::Edit => "Edit",
            Self::Delete => "Delete",
            Self::Custom(s) => s.as_str(),
        }
    }

    pub fn parse(value: &str) -> Self {
        match value.trim().to_ascii_lowercase().as_str() {
            "reply" => Self::Reply,
            "reaction" => Self::Reaction,
            "edit" | "replacement" => Self::Edit,
            "delete" | "recall" => Self::Delete,
            _ => Self::Custom(value.trim().to_string()),
        }
    }
}

/// RFC 3862 `message/cpim` envelope containing outer CPIM headers and wrapped MIME payload.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CpimMessage {
    pub from: String,
    pub to: Vec<String>,
    pub cc: Vec<String>,
    pub date_time: String,
    pub subject: Option<String>,
    /// Namespace prefix bindings (`NS: <prefix> <<uri>>`).
    pub namespaces: Vec<(String, String)>,
    /// `imdn.Message-ID`.
    pub message_id: Option<String>,
    /// `imdn.Disposition-Notification`.
    pub disposition_notification: Option<String>,
    /// `Reference-ID` (UP 2.7 reply/reaction/edit/delete target message ID).
    pub reference_id: Option<String>,
    /// `Reference-Type` (UP 2.7 `Reply`, `Reaction`, `Edit`, `Delete`).
    pub reference_type: Option<CpimReferenceType>,
    /// Any additional outer CPIM headers preserved verbatim.
    pub extra_headers: Vec<(String, String)>,
    /// Inner wrapped MIME `Content-Type`.
    pub content_type: String,
    /// Optional inner wrapped `Content-Transfer-Encoding`.
    pub content_transfer_encoding: Option<String>,
    /// Raw wrapped MIME payload body.
    pub body: Vec<u8>,
}

impl CpimMessage {
    /// Creates a general CPIM envelope wrapping an arbitrary MIME payload.
    pub fn with_body(
        from: impl Into<String>,
        to: impl Into<String>,
        content_type: impl Into<String>,
        body: impl Into<Vec<u8>>,
    ) -> Self {
        Self {
            from: from.into(),
            to: vec![to.into()],
            cc: Vec::new(),
            date_time: now_rfc3339(),
            subject: None,
            namespaces: vec![("imdn".to_string(), IMDN_NAMESPACE_URI.to_string())],
            message_id: Some(Uuid::new_v4().to_string()),
            disposition_notification: Some(DEFAULT_IMDN_DISPOSITION.to_string()),
            reference_id: None,
            reference_type: None,
            extra_headers: Vec::new(),
            content_type: content_type.into(),
            content_transfer_encoding: None,
            body: body.into(),
        }
    }

    /// Plain text RCS chat message (`text/plain; charset=utf-8`).
    pub fn plain_text(
        from: impl Into<String>,
        to: impl Into<String>,
        text: impl Into<String>,
    ) -> Self {
        Self::with_body(
            from,
            to,
            "text/plain; charset=utf-8",
            text.into().into_bytes(),
        )
    }

    /// GSMA UP 2.7 threaded reply envelope.
    pub fn reply(
        from: impl Into<String>,
        to: impl Into<String>,
        target_message_id: impl Into<String>,
        text: impl Into<String>,
    ) -> Self {
        let mut msg = Self::plain_text(from, to, text);
        msg.reference_id = Some(target_message_id.into());
        msg.reference_type = Some(CpimReferenceType::Reply);
        msg
    }

    /// GSMA UP 2.7 emoji reaction envelope.
    pub fn reaction(
        from: impl Into<String>,
        to: impl Into<String>,
        target_message_id: impl Into<String>,
        emoji: impl Into<String>,
    ) -> Self {
        let mut msg = Self::with_body(
            from,
            to,
            "text/plain; charset=utf-8",
            emoji.into().into_bytes(),
        );
        msg.reference_id = Some(target_message_id.into());
        msg.reference_type = Some(CpimReferenceType::Reaction);
        msg
    }

    /// GSMA UP 2.7 message edit envelope.
    pub fn edit(
        from: impl Into<String>,
        to: impl Into<String>,
        target_message_id: impl Into<String>,
        new_text: impl Into<String>,
    ) -> Self {
        let mut msg = Self::plain_text(from, to, new_text);
        msg.reference_id = Some(target_message_id.into());
        msg.reference_type = Some(CpimReferenceType::Edit);
        msg
    }

    /// GSMA UP 2.7 message delete/recall envelope.
    pub fn delete(
        from: impl Into<String>,
        to: impl Into<String>,
        target_message_id: impl Into<String>,
    ) -> Self {
        let mut msg = Self::with_body(from, to, "text/plain; charset=utf-8", Vec::new());
        msg.reference_id = Some(target_message_id.into());
        msg.reference_type = Some(CpimReferenceType::Delete);
        msg
    }

    /// Sets the `imdn.Message-ID` fluently.
    pub fn with_message_id(mut self, id: impl Into<String>) -> Self {
        self.message_id = Some(id.into());
        self
    }

    /// Sets the `DateTime` header explicitly (RFC 3339).
    pub fn with_datetime(mut self, dt: DateTime<Utc>) -> Self {
        self.date_time = dt.to_rfc3339();
        self
    }

    /// Returns the UTF-8 body text if valid UTF-8.
    pub fn body_text(&self) -> Result<&str, RcsError> {
        std::str::from_utf8(&self.body)
            .map_err(|e| RcsError::Cpim(format!("CPIM body is not valid UTF-8: {e}")))
    }

    /// Returns the canonical `msg_domain::ReactionSource` for UP 2.7 reactions.
    pub fn reaction_source(&self) -> Option<ReactionSource> {
        matches!(self.reference_type, Some(CpimReferenceType::Reaction))
            .then_some(ReactionSource::RcsUp27)
    }

    /// Serializes this envelope into RFC 3862 `message/cpim` wire bytes.
    pub fn to_bytes(&self) -> Vec<u8> {
        let mut out = String::new();
        out.push_str(&format!("From: {}\r\n", format_uri_header(&self.from)));
        for recipient in &self.to {
            out.push_str(&format!("To: {}\r\n", format_uri_header(recipient)));
        }
        for cc in &self.cc {
            out.push_str(&format!("cc: {}\r\n", format_uri_header(cc)));
        }
        if !self.date_time.is_empty() {
            out.push_str(&format!("DateTime: {}\r\n", self.date_time));
        }
        if let Some(ref subj) = self.subject {
            out.push_str(&format!("Subject: {subj}\r\n"));
        }
        for (prefix, uri) in &self.namespaces {
            out.push_str(&format!("NS: {prefix} <{uri}>\r\n"));
        }
        if let Some(ref mid) = self.message_id {
            out.push_str(&format!("imdn.Message-ID: {mid}\r\n"));
        }
        if let Some(ref disp) = self.disposition_notification {
            out.push_str(&format!("imdn.Disposition-Notification: {disp}\r\n"));
        }
        if let Some(ref ref_id) = self.reference_id {
            out.push_str(&format!("Reference-ID: {ref_id}\r\n"));
        }
        if let Some(ref ref_type) = self.reference_type {
            out.push_str(&format!("Reference-Type: {}\r\n", ref_type.as_str()));
        }
        for (k, v) in &self.extra_headers {
            out.push_str(&format!("{k}: {v}\r\n"));
        }
        out.push_str("\r\n");

        // Inner MIME headers
        out.push_str(&format!("Content-type: {}\r\n", self.content_type));
        if let Some(ref cte) = self.content_transfer_encoding {
            out.push_str(&format!("Content-Transfer-Encoding: {cte}\r\n"));
        }
        out.push_str(&format!("Content-Length: {}\r\n", self.body.len()));
        out.push_str("\r\n");

        let mut bytes = out.into_bytes();
        bytes.extend_from_slice(&self.body);
        bytes
    }

    /// Parses an RFC 3862 `message/cpim` envelope from wire bytes.
    pub fn parse(raw: &[u8]) -> Result<Self, RcsError> {
        let (outer_end, sep1_len) = find_double_newline(raw)
            .ok_or_else(|| RcsError::Cpim("missing separator after CPIM outer headers".into()))?;
        let outer_str = std::str::from_utf8(&raw[..outer_end])
            .map_err(|e| RcsError::Cpim(format!("outer CPIM headers not UTF-8: {e}")))?;

        let rest = &raw[outer_end + sep1_len..];
        let (inner_end, sep2_len) = find_double_newline(rest)
            .ok_or_else(|| RcsError::Cpim("missing separator after CPIM inner MIME headers".into()))?;
        let inner_str = std::str::from_utf8(&rest[..inner_end])
            .map_err(|e| RcsError::Cpim(format!("inner CPIM MIME headers not UTF-8: {e}")))?;
        let body = rest[inner_end + sep2_len..].to_vec();

        let mut from = String::new();
        let mut to = Vec::new();
        let mut cc = Vec::new();
        let mut date_time = String::new();
        let mut subject = None;
        let mut namespaces = Vec::new();
        let mut message_id = None;
        let mut disposition_notification = None;
        let mut reference_id = None;
        let mut reference_type = None;
        let mut extra_headers = Vec::new();

        for line in outer_str.lines().map(str::trim).filter(|l| !l.is_empty()) {
            let (k, v) = line
                .split_once(':')
                .ok_or_else(|| RcsError::Cpim(format!("malformed CPIM header: {line}")))?;
            let key = k.trim();
            let val = v.trim();
            match key.to_ascii_lowercase().as_str() {
                "from" => from = val.to_string(),
                "to" => to.push(val.to_string()),
                "cc" => cc.push(val.to_string()),
                "datetime" => date_time = val.to_string(),
                "subject" => subject = Some(val.to_string()),
                "ns" => {
                    if let Some((prefix, uri_raw)) = val.split_once(' ') {
                        let uri = uri_raw.trim().trim_start_matches('<').trim_end_matches('>');
                        namespaces.push((prefix.trim().to_string(), uri.to_string()));
                    }
                }
                "imdn.message-id" => message_id = Some(val.to_string()),
                "imdn.disposition-notification" => {
                    disposition_notification = Some(val.to_string())
                }
                "reference-id" => reference_id = Some(val.to_string()),
                "reference-type" => reference_type = Some(CpimReferenceType::parse(val)),
                _ => extra_headers.push((key.to_string(), val.to_string())),
            }
        }

        let mut content_type = "text/plain; charset=utf-8".to_string();
        let mut content_transfer_encoding = None;
        let mut declared_length: Option<usize> = None;

        for line in inner_str.lines().map(str::trim).filter(|l| !l.is_empty()) {
            let (k, v) = line
                .split_once(':')
                .ok_or_else(|| RcsError::Cpim(format!("malformed CPIM MIME header: {line}")))?;
            let key = k.trim();
            let val = v.trim();
            match key.to_ascii_lowercase().as_str() {
                "content-type" => content_type = val.to_string(),
                "content-transfer-encoding" => content_transfer_encoding = Some(val.to_string()),
                "content-length" => declared_length = val.parse::<usize>().ok(),
                _ => {}
            }
        }

        let body = match declared_length {
            Some(len) if len <= body.len() => body[..len].to_vec(),
            _ => body,
        };

        Ok(Self {
            from,
            to,
            cc,
            date_time,
            subject,
            namespaces,
            message_id,
            disposition_notification,
            reference_id,
            reference_type,
            extra_headers,
            content_type,
            content_transfer_encoding,
            body,
        })
    }
}

fn format_uri_header(value: &str) -> String {
    let trimmed = value.trim();
    if trimmed.contains('<') && trimmed.contains('>') {
        trimmed.to_string()
    } else {
        format!("<{trimmed}>")
    }
}

fn now_rfc3339() -> String {
    Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Secs, true)
}

fn find_double_newline(buf: &[u8]) -> Option<(usize, usize)> {
    let mut i = 0;
    while i < buf.len() {
        if i + 4 <= buf.len() && &buf[i..i + 4] == b"\r\n\r\n" {
            return Some((i, 4));
        }
        if i + 2 <= buf.len() && &buf[i..i + 2] == b"\n\n" {
            return Some((i, 2));
        }
        i += 1;
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cpim_plain_reply_reaction_edit_delete_roundtrip() {
        let plain = CpimMessage::plain_text("sip:+1@ims", "sip:+2@ims", "Hello RCS");
        let parsed = CpimMessage::parse(&plain.to_bytes()).unwrap();
        assert_eq!(parsed.body_text().unwrap(), "Hello RCS");
        assert_eq!(parsed.message_id, plain.message_id);

        let react = CpimMessage::reaction("sip:+1@ims", "sip:+2@ims", "orig-1", "👍");
        let rp = CpimMessage::parse(&react.to_bytes()).unwrap();
        assert_eq!(rp.reference_id.as_deref(), Some("orig-1"));
        assert_eq!(rp.reference_type, Some(CpimReferenceType::Reaction));
        assert_eq!(rp.body_text().unwrap(), "👍");
        assert_eq!(rp.reaction_source(), Some(ReactionSource::RcsUp27));

        let edit = CpimMessage::edit("sip:+1@ims", "sip:+2@ims", "orig-1", "Updated text");
        let ep = CpimMessage::parse(&edit.to_bytes()).unwrap();
        assert_eq!(ep.reference_type, Some(CpimReferenceType::Edit));
        assert_eq!(ep.body_text().unwrap(), "Updated text");

        let reply = CpimMessage::reply("sip:+1@ims", "sip:+2@ims", "orig-1", "My reply");
        assert_eq!(
            CpimMessage::parse(&reply.to_bytes()).unwrap().reference_type,
            Some(CpimReferenceType::Reply)
        );

        let del = CpimMessage::delete("sip:+1@ims", "sip:+2@ims", "orig-1");
        let dp = CpimMessage::parse(&del.to_bytes()).unwrap();
        assert_eq!(dp.reference_type, Some(CpimReferenceType::Delete));
        assert!(dp.body.is_empty());
    }
}
