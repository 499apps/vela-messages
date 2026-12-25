//! RFC 5438 IMDN (Instant Message Disposition Notification) XML codec (`application/imdn+xml`).

use chrono::{DateTime, Utc};
use msg_domain::MessageStatus;
use quick_xml::events::Event;
use quick_xml::Reader;
use serde::{Deserialize, Serialize};

use crate::error::RcsError;

pub const IMDN_CONTENT_TYPE: &str = "message/imdn+xml";
pub const IMDN_NAMESPACE: &str = "urn:ietf:params:xml:ns:imdn";

/// Disposition notification kind per RFC 5438.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ImdnDisposition {
    Delivered,
    Displayed,
    Failed,
}

impl ImdnDisposition {
    pub fn to_message_status(self) -> MessageStatus {
        match self {
            Self::Delivered => MessageStatus::Delivered,
            Self::Displayed => MessageStatus::Displayed,
            Self::Failed => MessageStatus::Failed,
        }
    }
}

/// Parsed or outbound RFC 5438 IMDN XML document.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ImdnNotification {
    pub message_id: String,
    pub datetime: String,
    pub recipient_uri: Option<String>,
    pub disposition: ImdnDisposition,
    /// Optional status detail (e.g. `"error"` or `"forbidden"`).
    pub status_detail: Option<String>,
}

impl ImdnNotification {
    pub fn delivered(message_id: impl Into<String>) -> Self {
        Self::new(message_id, ImdnDisposition::Delivered)
    }

    pub fn displayed(message_id: impl Into<String>) -> Self {
        Self::new(message_id, ImdnDisposition::Displayed)
    }

    pub fn failed(message_id: impl Into<String>, detail: Option<String>) -> Self {
        let mut n = Self::new(message_id, ImdnDisposition::Failed);
        n.status_detail = detail;
        n
    }

    pub fn new(message_id: impl Into<String>, disposition: ImdnDisposition) -> Self {
        Self {
            message_id: message_id.into(),
            datetime: Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Secs, true),
            recipient_uri: None,
            disposition,
            status_detail: None,
        }
    }

    pub fn with_datetime(mut self, dt: DateTime<Utc>) -> Self {
        self.datetime = dt.to_rfc3339();
        self
    }

    pub fn with_recipient(mut self, uri: impl Into<String>) -> Self {
        self.recipient_uri = Some(uri.into());
        self
    }

    pub fn to_message_status(&self) -> MessageStatus {
        self.disposition.to_message_status()
    }
}

/// Serializes an [`ImdnNotification`] into RFC 5438 XML.
pub fn build_imdn_xml(notification: &ImdnNotification) -> String {
    let recipient_xml = notification
        .recipient_uri
        .as_deref()
        .map(|u| format!("<recipient-uri>{}</recipient-uri>", xml_escape(u)))
        .unwrap_or_default();

    let status_xml = match notification.disposition {
        ImdnDisposition::Delivered => "<delivery-notification><status><delivered/></status></delivery-notification>".to_string(),
        ImdnDisposition::Displayed => "<display-notification><status><displayed/></status></display-notification>".to_string(),
        ImdnDisposition::Failed => {
            let inner = notification
                .status_detail
                .as_deref()
                .map(|d| format!("<error>{}</error>", xml_escape(d)))
                .unwrap_or_else(|| "<error/>".to_string());
            format!("<delivery-notification><status>{inner}</status></delivery-notification>")
        }
    };

    format!(
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\
<imdn xmlns=\"{IMDN_NAMESPACE}\">\
<message-id>{}</message-id>\
<datetime>{}</datetime>\
{recipient_xml}\
{status_xml}\
</imdn>",
        xml_escape(&notification.message_id),
        xml_escape(&notification.datetime),
    )
}

/// Parses an RFC 5438 IMDN XML payload.
pub fn parse_imdn_xml(xml: &str) -> Result<ImdnNotification, RcsError> {
    let mut reader = Reader::from_str(xml);
    reader.config_mut().trim_text(true);

    let mut current_tag = String::new();
    let mut message_id = None;
    let mut datetime = None;
    let mut recipient_uri = None;
    let mut disposition = None;
    let mut status_detail = None;
    let mut in_error = false;
    let mut saw_root = false;

    loop {
        match reader.read_event() {
            Ok(Event::Start(e)) => {
                let tag = local_name(e.name().as_ref());
                match tag.as_str() {
                    "imdn" => saw_root = true,
                    "delivered" => disposition = Some(ImdnDisposition::Delivered),
                    "displayed" => disposition = Some(ImdnDisposition::Displayed),
                    "failed" | "error" | "forbidden" => {
                        disposition = Some(ImdnDisposition::Failed);
                        if tag == "error" || tag == "forbidden" {
                            in_error = true;
                        }
                    }
                    _ => {}
                }
                current_tag = tag;
            }
            Ok(Event::Empty(e)) => {
                let tag = local_name(e.name().as_ref());
                match tag.as_str() {
                    "delivered" => disposition = Some(ImdnDisposition::Delivered),
                    "displayed" => disposition = Some(ImdnDisposition::Displayed),
                    "failed" | "error" | "forbidden" => {
                        disposition = Some(ImdnDisposition::Failed);
                    }
                    _ => {}
                }
            }
            Ok(Event::Text(t)) => {
                let text = t
                    .unescape()
                    .map_err(|e| RcsError::Imdn(format!("XML unescape error: {e}")))?
                    .into_owned();
                if text.is_empty() {
                    continue;
                }
                match current_tag.as_str() {
                    "message-id" => message_id = Some(text),
                    "datetime" => datetime = Some(text),
                    "recipient-uri" => recipient_uri = Some(text),
                    _ if in_error => status_detail = Some(text),
                    _ => {}
                }
            }
            Ok(Event::End(e)) => {
                let tag = local_name(e.name().as_ref());
                if tag == "error" || tag == "forbidden" {
                    in_error = false;
                }
                current_tag.clear();
            }
            Ok(Event::Eof) => break,
            Err(e) => return Err(RcsError::Imdn(format!("invalid IMDN XML: {e}"))),
            _ => {}
        }
    }

    if !saw_root {
        return Err(RcsError::Imdn("missing <imdn> root element".into()));
    }

    Ok(ImdnNotification {
        message_id: message_id.ok_or_else(|| RcsError::Imdn("IMDN missing <message-id>".into()))?,
        datetime: datetime.unwrap_or_default(),
        recipient_uri,
        disposition: disposition
            .ok_or_else(|| RcsError::Imdn("IMDN missing disposition status".into()))?,
        status_detail,
    })
}

fn local_name(raw: &[u8]) -> String {
    let s = String::from_utf8_lossy(raw);
    match s.rsplit_once(':') {
        Some((_, local)) => local.to_ascii_lowercase(),
        None => s.to_ascii_lowercase(),
    }
}

pub(crate) fn xml_escape(input: &str) -> String {
    input
        .replace('&', "&amp;")
        .replace('<', "&lt;")
        .replace('>', "&gt;")
        .replace('"', "&quot;")
        .replace('\'', "&apos;")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn imdn_roundtrip_all_statuses() {
        for orig in [
            ImdnNotification::delivered("msg-1").with_recipient("sip:+1555@ims"),
            ImdnNotification::displayed("msg-2"),
            ImdnNotification::failed("msg-3", Some("timeout".into())),
        ] {
            let xml = build_imdn_xml(&orig);
            let parsed = parse_imdn_xml(&xml).unwrap();
            assert_eq!(parsed.message_id, orig.message_id);
            assert_eq!(parsed.disposition, orig.disposition);
            assert_eq!(parsed.recipient_uri, orig.recipient_uri);
            assert_eq!(parsed.status_detail, orig.status_detail);
        }
    }
}
