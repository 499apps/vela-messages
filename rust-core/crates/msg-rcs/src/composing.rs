//! RFC 3994 `application/im-iscomposing+xml` typing indicator codec.

use chrono::{DateTime, Utc};
use quick_xml::events::Event;
use quick_xml::Reader;
use serde::{Deserialize, Serialize};

use crate::error::RcsError;
use crate::imdn::xml_escape;

pub const IS_COMPOSING_CONTENT_TYPE: &str = "application/im-iscomposing+xml";
pub const IS_COMPOSING_NAMESPACE: &str = "urn:ietf:params:xml:ns:im-iscomposing";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ComposingState {
    Active,
    Idle,
}

impl ComposingState {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Active => "active",
            Self::Idle => "idle",
        }
    }

    pub fn parse(value: &str) -> Result<Self, RcsError> {
        match value.trim().to_ascii_lowercase().as_str() {
            "active" => Ok(Self::Active),
            "idle" => Ok(Self::Idle),
            other => Err(RcsError::Composing(format!(
                "invalid isComposing state: '{other}'"
            ))),
        }
    }
}

/// RFC 3994 typing indicator payload.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct IsComposing {
    pub state: ComposingState,
    pub last_active: Option<String>,
    pub content_type: Option<String>,
    pub refresh_secs: Option<u32>,
}

impl IsComposing {
    pub fn active(refresh_secs: u32) -> Self {
        Self {
            state: ComposingState::Active,
            last_active: Some(Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Secs, true)),
            content_type: Some("text".to_string()),
            refresh_secs: Some(refresh_secs),
        }
    }

    pub fn idle() -> Self {
        Self {
            state: ComposingState::Idle,
            last_active: Some(Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Secs, true)),
            content_type: Some("text".to_string()),
            refresh_secs: None,
        }
    }

    pub fn with_last_active(mut self, dt: DateTime<Utc>) -> Self {
        self.last_active = Some(dt.to_rfc3339());
        self
    }

    pub fn with_content_type(mut self, ct: impl Into<String>) -> Self {
        self.content_type = Some(ct.into());
        self
    }
}

/// Serializes an [`IsComposing`] notification into RFC 3994 XML.
pub fn build_is_composing_xml(msg: &IsComposing) -> String {
    let mut inner = format!("<state>{}</state>", msg.state.as_str());
    if let Some(ref la) = msg.last_active {
        inner.push_str(&format!("<lastactive>{}</lastactive>", xml_escape(la)));
    }
    if let Some(ref ct) = msg.content_type {
        inner.push_str(&format!("<contenttype>{}</contenttype>", xml_escape(ct)));
    }
    if let Some(refresh) = msg.refresh_secs {
        inner.push_str(&format!("<refresh>{refresh}</refresh>"));
    }
    format!(
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><isComposing xmlns=\"{IS_COMPOSING_NAMESPACE}\">{inner}</isComposing>"
    )
}

/// Parses an RFC 3994 `application/im-iscomposing+xml` payload.
pub fn parse_is_composing_xml(xml: &str) -> Result<IsComposing, RcsError> {
    let mut reader = Reader::from_str(xml);
    reader.config_mut().trim_text(true);

    let mut saw_root = false;
    let mut current_tag = String::new();
    let mut state = None;
    let mut last_active = None;
    let mut content_type = None;
    let mut refresh_secs = None;

    loop {
        match reader.read_event() {
            Ok(Event::Start(e)) => {
                let tag = local_name(e.name().as_ref());
                if tag == "iscomposing" {
                    saw_root = true;
                }
                current_tag = tag;
            }
            Ok(Event::Text(t)) => {
                let text = t
                    .unescape()
                    .map_err(|e| RcsError::Composing(format!("XML unescape error: {e}")))?
                    .into_owned();
                if text.is_empty() {
                    continue;
                }
                match current_tag.as_str() {
                    "state" => state = Some(ComposingState::parse(&text)?),
                    "lastactive" => last_active = Some(text),
                    "contenttype" => content_type = Some(text),
                    "refresh" => {
                        refresh_secs = Some(text.parse::<u32>().map_err(|e| {
                            RcsError::Composing(format!("invalid <refresh> '{text}': {e}"))
                        })?);
                    }
                    _ => {}
                }
            }
            Ok(Event::End(_)) => current_tag.clear(),
            Ok(Event::Eof) => break,
            Err(e) => return Err(RcsError::Composing(format!("invalid isComposing XML: {e}"))),
            _ => {}
        }
    }

    if !saw_root {
        return Err(RcsError::Composing(
            "missing <isComposing> root element".into(),
        ));
    }

    Ok(IsComposing {
        state: state.ok_or_else(|| RcsError::Composing("missing <state> element".into()))?,
        last_active,
        content_type,
        refresh_secs,
    })
}

fn local_name(raw: &[u8]) -> String {
    let s = String::from_utf8_lossy(raw);
    match s.rsplit_once(':') {
        Some((_, local)) => local.to_ascii_lowercase(),
        None => s.to_ascii_lowercase(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn is_composing_active_and_idle_roundtrip() {
        let active = IsComposing::active(60);
        let parsed = parse_is_composing_xml(&build_is_composing_xml(&active)).unwrap();
        assert_eq!(parsed.state, ComposingState::Active);
        assert_eq!(parsed.refresh_secs, Some(60));
        assert_eq!(parsed.content_type.as_deref(), Some("text"));

        let idle = IsComposing::idle();
        let parsed_idle = parse_is_composing_xml(&build_is_composing_xml(&idle)).unwrap();
        assert_eq!(parsed_idle.state, ComposingState::Idle);
        assert_eq!(parsed_idle.refresh_secs, None);
    }
}
