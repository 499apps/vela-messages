//! SIP/SDP signaling layer for GSMA RCS Universal Profile 2.7 / 3.0.
//!
//! Includes:
//! - Typed [`SipRequest`], [`SipResponse`], [`SipMethod`]
//! - RFC 3261 wire parser & serializer (including compact header forms and CRLF framing)
//! - RFC 2617 / RFC 7616 HTTP Digest auth helper (`MD5`, `MD5-sess`, `SHA-256`, `SHA-256-sess`)
//! - Standard GSMA RCS capability tags
//! - SDP offer/answer builder & parser for MSRP chat sessions

use std::collections::BTreeMap;
use std::fmt;

use md5::Md5;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::error::RcsError;

// ============================================================================
// GSMA RCS Capability Feature Tags (RCC.07 / UP 2.7 / UP 3.0)
// ============================================================================

pub const CAP_ICSI_CPM_SESSION: &str =
    "+g.3gpp.icsi-ref=\"urn%3Aurn-7%3A3gpp-service.ims.icsi.oma.cpm.session\"";
pub const CAP_ICSI_CPM_MSG: &str =
    "+g.3gpp.icsi-ref=\"urn%3Aurn-7%3A3gpp-service.ims.icsi.oma.cpm.msg\"";
pub const CAP_ICSI_CPM_LARGE_MSG: &str =
    "+g.3gpp.icsi-ref=\"urn%3Aurn-7%3A3gpp-service.ims.icsi.oma.cpm.largemsg\"";
pub const CAP_ICSI_CPM_FILE_TRANSFER: &str =
    "+g.3gpp.icsi-ref=\"urn%3Aurn-7%3A3gpp-service.ims.icsi.oma.cpm.filetransfer\"";
pub const CAP_IARI_RCSE_IM: &str =
    "+g.3gpp.iari-ref=\"urn%3Aurn-7%3A3gpp-application.ims.iari.rcse.im\"";
pub const CAP_IARI_RCSE_FT_HTTP: &str =
    "+g.3gpp.iari-ref=\"urn%3Aurn-7%3A3gpp-application.ims.iari.rcs.fthttp\"";
pub const CAP_IARI_CHATBOT: &str =
    "+g.3gpp.iari-ref=\"urn%3Aurn-7%3A3gpp-application.ims.iari.rcs.chatbot\"";
pub const CAP_IARI_MLS_E2EE: &str =
    "+g.3gpp.iari-ref=\"urn%3Aurn-7%3A3gpp-application.ims.iari.rcs.mls\"";

/// Default GSMA RCS UP 3.0 capability tag list advertised in `Contact` / `Accept-Contact`.
pub const GSMA_RCS_CAPABILITY_TAGS: &[&str] = &[
    CAP_ICSI_CPM_SESSION,
    CAP_ICSI_CPM_MSG,
    CAP_ICSI_CPM_LARGE_MSG,
    CAP_ICSI_CPM_FILE_TRANSFER,
    CAP_IARI_RCSE_IM,
    CAP_IARI_RCSE_FT_HTTP,
    CAP_IARI_CHATBOT,
    CAP_IARI_MLS_E2EE,
];

// ============================================================================
// SIP Methods, Headers, Requests & Responses
// ============================================================================

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum SipMethod {
    Register,
    Invite,
    Ack,
    Bye,
    Cancel,
    Message,
    Options,
    Publish,
    Notify,
    Subscribe,
    Extension(String),
}

impl SipMethod {
    pub fn as_str(&self) -> &str {
        match self {
            Self::Register => "REGISTER",
            Self::Invite => "INVITE",
            Self::Ack => "ACK",
            Self::Bye => "BYE",
            Self::Cancel => "CANCEL",
            Self::Message => "MESSAGE",
            Self::Options => "OPTIONS",
            Self::Publish => "PUBLISH",
            Self::Notify => "NOTIFY",
            Self::Subscribe => "SUBSCRIBE",
            Self::Extension(s) => s.as_str(),
        }
    }

    pub fn parse(token: &str) -> Self {
        match token.trim().to_ascii_uppercase().as_str() {
            "REGISTER" => Self::Register,
            "INVITE" => Self::Invite,
            "ACK" => Self::Ack,
            "BYE" => Self::Bye,
            "CANCEL" => Self::Cancel,
            "MESSAGE" => Self::Message,
            "OPTIONS" => Self::Options,
            "PUBLISH" => Self::Publish,
            "NOTIFY" => Self::Notify,
            "SUBSCRIBE" => Self::Subscribe,
            other => Self::Extension(other.to_string()),
        }
    }
}

impl fmt::Display for SipMethod {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.as_str())
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SipHeader {
    pub name: String,
    pub value: String,
}

impl SipHeader {
    pub fn new(name: impl Into<String>, value: impl Into<String>) -> Self {
        Self {
            name: name.into(),
            value: value.into(),
        }
    }
}

/// Expands RFC 3261 compact SIP header names to canonical long names.
pub fn expand_compact_header(name: &str) -> &str {
    match name {
        "i" | "I" => "Call-ID",
        "m" | "M" => "Contact",
        "e" | "E" => "Content-Encoding",
        "l" | "L" => "Content-Length",
        "c" | "C" => "Content-Type",
        "f" | "F" => "From",
        "s" | "S" => "Subject",
        "k" | "K" => "Supported",
        "t" | "T" => "To",
        "v" | "V" => "Via",
        "o" | "O" => "Event",
        "u" | "U" => "Allow-Events",
        "r" | "R" => "Refer-To",
        other => other,
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SipRequest {
    pub method: SipMethod,
    pub uri: String,
    pub version: String,
    pub headers: Vec<SipHeader>,
    pub body: Vec<u8>,
}

impl SipRequest {
    pub fn new(method: SipMethod, uri: impl Into<String>) -> Self {
        Self {
            method,
            uri: uri.into(),
            version: "SIP/2.0".to_string(),
            headers: Vec::new(),
            body: Vec::new(),
        }
    }

    pub fn header(&mut self, name: impl Into<String>, value: impl Into<String>) -> &mut Self {
        self.headers.push(SipHeader::new(name, value));
        self
    }

    pub fn with_body(mut self, content_type: impl Into<String>, body: impl Into<Vec<u8>>) -> Self {
        let bytes = body.into();
        self.headers.retain(|h| {
            !h.name.eq_ignore_ascii_case("Content-Type")
                && !h.name.eq_ignore_ascii_case("Content-Length")
        });
        self.headers.push(SipHeader::new("Content-Type", content_type));
        self.headers
            .push(SipHeader::new("Content-Length", bytes.len().to_string()));
        self.body = bytes;
        self
    }

    pub fn get_header(&self, name: &str) -> Option<&str> {
        let target = expand_compact_header(name);
        self.headers
            .iter()
            .find(|h| expand_compact_header(&h.name).eq_ignore_ascii_case(target))
            .map(|h| h.value.as_str())
    }

    pub fn get_headers(&self, name: &str) -> Vec<&str> {
        let target = expand_compact_header(name);
        self.headers
            .iter()
            .filter(|h| expand_compact_header(&h.name).eq_ignore_ascii_case(target))
            .map(|h| h.value.as_str())
            .collect()
    }

    pub fn set_header(&mut self, name: impl Into<String>, value: impl Into<String>) {
        let name = name.into();
        let target = expand_compact_header(&name);
        self.headers
            .retain(|h| !expand_compact_header(&h.name).eq_ignore_ascii_case(target));
        self.headers.push(SipHeader::new(name, value));
    }

    pub fn to_bytes(&self) -> Vec<u8> {
        let mut out = format!("{} {} {}\r\n", self.method, self.uri, self.version);
        let mut wrote_cl = false;
        for h in &self.headers {
            if expand_compact_header(&h.name).eq_ignore_ascii_case("Content-Length") {
                out.push_str(&format!("Content-Length: {}\r\n", self.body.len()));
                wrote_cl = true;
            } else {
                out.push_str(&format!("{}: {}\r\n", h.name, h.value));
            }
        }
        if !wrote_cl {
            out.push_str(&format!("Content-Length: {}\r\n", self.body.len()));
        }
        out.push_str("\r\n");
        let mut bytes = out.into_bytes();
        bytes.extend_from_slice(&self.body);
        bytes
    }

    pub fn to_wire_string(&self) -> Result<String, RcsError> {
        String::from_utf8(self.to_bytes())
            .map_err(|e| RcsError::Sip(format!("SIP request body is not valid UTF-8: {e}")))
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SipResponse {
    pub version: String,
    pub status_code: u16,
    pub reason_phrase: String,
    pub headers: Vec<SipHeader>,
    pub body: Vec<u8>,
}

impl SipResponse {
    pub fn new(status_code: u16, reason_phrase: impl Into<String>) -> Self {
        Self {
            version: "SIP/2.0".to_string(),
            status_code,
            reason_phrase: reason_phrase.into(),
            headers: Vec::new(),
            body: Vec::new(),
        }
    }

    pub fn header(&mut self, name: impl Into<String>, value: impl Into<String>) -> &mut Self {
        self.headers.push(SipHeader::new(name, value));
        self
    }

    pub fn with_body(mut self, content_type: impl Into<String>, body: impl Into<Vec<u8>>) -> Self {
        let bytes = body.into();
        self.headers.retain(|h| {
            !h.name.eq_ignore_ascii_case("Content-Type")
                && !h.name.eq_ignore_ascii_case("Content-Length")
        });
        self.headers.push(SipHeader::new("Content-Type", content_type));
        self.headers
            .push(SipHeader::new("Content-Length", bytes.len().to_string()));
        self.body = bytes;
        self
    }

    pub fn get_header(&self, name: &str) -> Option<&str> {
        let target = expand_compact_header(name);
        self.headers
            .iter()
            .find(|h| expand_compact_header(&h.name).eq_ignore_ascii_case(target))
            .map(|h| h.value.as_str())
    }

    pub fn get_headers(&self, name: &str) -> Vec<&str> {
        let target = expand_compact_header(name);
        self.headers
            .iter()
            .filter(|h| expand_compact_header(&h.name).eq_ignore_ascii_case(target))
            .map(|h| h.value.as_str())
            .collect()
    }

    pub fn is_success(&self) -> bool {
        (200..300).contains(&self.status_code)
    }

    pub fn to_bytes(&self) -> Vec<u8> {
        let mut out = format!(
            "{} {} {}\r\n",
            self.version, self.status_code, self.reason_phrase
        );
        let mut wrote_cl = false;
        for h in &self.headers {
            if expand_compact_header(&h.name).eq_ignore_ascii_case("Content-Length") {
                out.push_str(&format!("Content-Length: {}\r\n", self.body.len()));
                wrote_cl = true;
            } else {
                out.push_str(&format!("{}: {}\r\n", h.name, h.value));
            }
        }
        if !wrote_cl {
            out.push_str(&format!("Content-Length: {}\r\n", self.body.len()));
        }
        out.push_str("\r\n");
        let mut bytes = out.into_bytes();
        bytes.extend_from_slice(&self.body);
        bytes
    }

    pub fn to_wire_string(&self) -> Result<String, RcsError> {
        String::from_utf8(self.to_bytes())
            .map_err(|e| RcsError::Sip(format!("SIP response body is not valid UTF-8: {e}")))
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub enum SipMessage {
    Request(SipRequest),
    Response(SipResponse),
}

impl SipMessage {
    pub fn to_bytes(&self) -> Vec<u8> {
        match self {
            Self::Request(r) => r.to_bytes(),
            Self::Response(r) => r.to_bytes(),
        }
    }

    pub fn parse(raw: &[u8]) -> Result<Self, RcsError> {
        match try_parse_sip_message(raw)? {
            Some((msg, _)) => Ok(msg),
            None => Err(RcsError::Sip("incomplete SIP message".into())),
        }
    }
}

/// Attempts to parse one complete SIP message from a streaming TCP/TLS byte buffer.
/// Returns `Ok(Some((message, bytes_consumed)))` if a full message is buffered, or `Ok(None)`
/// if more bytes are needed.
pub fn try_parse_sip_message(buf: &[u8]) -> Result<Option<(SipMessage, usize)>, RcsError> {
    let Some((header_end, delim_len)) = find_header_end(buf) else {
        return Ok(None);
    };

    let head = std::str::from_utf8(&buf[..header_end])
        .map_err(|e| RcsError::Sip(format!("SIP headers are not valid UTF-8: {e}")))?;

    let mut lines = head.split("\r\n").flat_map(|l| l.split('\n'));
    let start_line = lines
        .next()
        .map(str::trim)
        .filter(|l| !l.is_empty())
        .ok_or_else(|| RcsError::Sip("empty SIP start-line".into()))?;

    let mut headers: Vec<SipHeader> = Vec::new();
    for line in lines {
        if line.is_empty() {
            continue;
        }
        // RFC 3261 header folding continuation line.
        if line.starts_with(' ') || line.starts_with('\t') {
            if let Some(last) = headers.last_mut() {
                last.value.push(' ');
                last.value.push_str(line.trim());
            }
            continue;
        }
        let (raw_name, raw_val) = line
            .split_once(':')
            .ok_or_else(|| RcsError::Sip(format!("malformed SIP header line: {line}")))?;
        let name = expand_compact_header(raw_name.trim()).to_string();
        headers.push(SipHeader::new(name, raw_val.trim()));
    }

    let content_length = headers
        .iter()
        .find(|h| h.name.eq_ignore_ascii_case("Content-Length"))
        .map(|h| {
            h.value
                .parse::<usize>()
                .map_err(|e| RcsError::Sip(format!("invalid Content-Length '{}': {e}", h.value)))
        })
        .transpose()?
        .unwrap_or(0);

    let body_start = header_end + delim_len;
    let total_len = body_start + content_length;
    if buf.len() < total_len {
        return Ok(None);
    }
    let body = buf[body_start..total_len].to_vec();

    let msg = if start_line.starts_with("SIP/") {
        let mut parts = start_line.splitn(3, ' ');
        let version = parts
            .next()
            .ok_or_else(|| RcsError::Sip("missing SIP version".into()))?
            .to_string();
        let code_str = parts
            .next()
            .ok_or_else(|| RcsError::Sip("missing SIP status code".into()))?;
        let status_code = code_str
            .parse::<u16>()
            .map_err(|e| RcsError::Sip(format!("invalid status code '{code_str}': {e}")))?;
        let reason_phrase = parts.next().unwrap_or("").to_string();
        SipMessage::Response(SipResponse {
            version,
            status_code,
            reason_phrase,
            headers,
            body,
        })
    } else {
        let mut parts = start_line.splitn(3, ' ');
        let method_s = parts
            .next()
            .ok_or_else(|| RcsError::Sip("missing SIP method".into()))?;
        let uri = parts
            .next()
            .ok_or_else(|| RcsError::Sip("missing SIP Request-URI".into()))?
            .to_string();
        let version = parts
            .next()
            .ok_or_else(|| RcsError::Sip("missing SIP version".into()))?
            .to_string();
        SipMessage::Request(SipRequest {
            method: SipMethod::parse(method_s),
            uri,
            version,
            headers,
            body,
        })
    };

    Ok(Some((msg, total_len)))
}

fn find_header_end(buf: &[u8]) -> Option<(usize, usize)> {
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

// ============================================================================
// RFC 2617 / RFC 7616 HTTP Digest Authentication
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum DigestAlgorithm {
    Md5,
    Md5Sess,
    Sha256,
    Sha256Sess,
}

impl DigestAlgorithm {
    pub fn parse(value: &str) -> Result<Self, RcsError> {
        match value.trim().to_ascii_uppercase().as_str() {
            "MD5" | "" => Ok(Self::Md5),
            "MD5-SESS" => Ok(Self::Md5Sess),
            "SHA-256" => Ok(Self::Sha256),
            "SHA-256-SESS" => Ok(Self::Sha256Sess),
            other => Err(RcsError::Sip(format!("unsupported Digest algorithm: {other}"))),
        }
    }

    pub fn as_str(&self) -> &'static str {
        match self {
            Self::Md5 => "MD5",
            Self::Md5Sess => "MD5-sess",
            Self::Sha256 => "SHA-256",
            Self::Sha256Sess => "SHA-256-sess",
        }
    }

    fn hash_hex(&self, data: &str) -> String {
        match self {
            Self::Md5 | Self::Md5Sess => {
                let mut h = Md5::new();
                h.update(data.as_bytes());
                hex::encode(h.finalize())
            }
            Self::Sha256 | Self::Sha256Sess => {
                let mut h = Sha256::new();
                h.update(data.as_bytes());
                hex::encode(h.finalize())
            }
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DigestChallenge {
    pub realm: String,
    pub nonce: String,
    pub opaque: Option<String>,
    pub qop: Option<String>,
    pub algorithm: DigestAlgorithm,
    pub stale: bool,
}

/// Parses a `WWW-Authenticate` or `Proxy-Authenticate` `Digest ...` header value.
pub fn parse_digest_challenge(header_value: &str) -> Result<DigestChallenge, RcsError> {
    let trimmed = header_value.trim();
    let rest = trimmed
        .strip_prefix("Digest ")
        .or_else(|| trimmed.strip_prefix("digest "))
        .ok_or_else(|| RcsError::Sip(format!("not a Digest challenge: {trimmed}")))?;

    let params = parse_kv_params(rest);
    let realm = params
        .get("realm")
        .cloned()
        .ok_or_else(|| RcsError::Sip("Digest challenge missing realm".into()))?;
    let nonce = params
        .get("nonce")
        .cloned()
        .ok_or_else(|| RcsError::Sip("Digest challenge missing nonce".into()))?;
    let algorithm = params
        .get("algorithm")
        .map(|s| DigestAlgorithm::parse(s))
        .transpose()?
        .unwrap_or(DigestAlgorithm::Md5);
    let stale = params
        .get("stale")
        .map(|s| s.eq_ignore_ascii_case("true"))
        .unwrap_or(false);

    Ok(DigestChallenge {
        realm,
        nonce,
        opaque: params.get("opaque").cloned(),
        qop: params.get("qop").cloned(),
        algorithm,
        stale,
    })
}

/// Computes an RFC 2617 / RFC 7616 `Authorization` header value for SIP Digest auth.
#[allow(clippy::too_many_arguments)]
pub fn compute_digest_authorization(
    challenge: &DigestChallenge,
    username: &str,
    password: &str,
    method: &str,
    uri: &str,
    cnonce: &str,
    nc: u32,
    entity_body: Option<&[u8]>,
) -> Result<String, RcsError> {
    let alg = challenge.algorithm;
    let mut ha1 = alg.hash_hex(&format!("{username}:{}:{password}", challenge.realm));
    if matches!(alg, DigestAlgorithm::Md5Sess | DigestAlgorithm::Sha256Sess) {
        ha1 = alg.hash_hex(&format!("{ha1}:{}:{cnonce}", challenge.nonce));
    }

    let selected_qop = challenge.qop.as_deref().and_then(|qop_list| {
        let opts: Vec<&str> = qop_list.split(',').map(str::trim).collect();
        if opts.iter().any(|o| o.eq_ignore_ascii_case("auth")) {
            Some("auth")
        } else if opts.iter().any(|o| o.eq_ignore_ascii_case("auth-int")) {
            Some("auth-int")
        } else {
            None
        }
    });

    let ha2 = match selected_qop {
        Some("auth-int") => {
            let body_bytes = entity_body.unwrap_or(&[]);
            let body_str = String::from_utf8_lossy(body_bytes);
            let hbody = alg.hash_hex(&body_str);
            alg.hash_hex(&format!("{method}:{uri}:{hbody}"))
        }
        _ => alg.hash_hex(&format!("{method}:{uri}")),
    };

    let nc_str = format!("{nc:08x}");
    let response = match selected_qop {
        Some(qop) => alg.hash_hex(&format!(
            "{ha1}:{}:{nc_str}:{cnonce}:{qop}:{ha2}",
            challenge.nonce
        )),
        None => alg.hash_hex(&format!("{ha1}:{}:{ha2}", challenge.nonce)),
    };

    let mut header = format!(
        "Digest username=\"{username}\", realm=\"{}\", nonce=\"{}\", uri=\"{uri}\", response=\"{response}\", algorithm={}",
        challenge.realm,
        challenge.nonce,
        alg.as_str()
    );
    if let Some(qop) = selected_qop {
        header.push_str(&format!(", qop={qop}, nc={nc_str}, cnonce=\"{cnonce}\""));
    }
    if let Some(ref opaque) = challenge.opaque {
        header.push_str(&format!(", opaque=\"{opaque}\""));
    }
    Ok(header)
}

fn parse_kv_params(input: &str) -> BTreeMap<String, String> {
    let mut map = BTreeMap::new();
    let mut chars = input.chars().peekable();
    while chars.peek().is_some() {
        while matches!(chars.peek(), Some(' ' | '\t' | ',')) {
            chars.next();
        }
        let mut key = String::new();
        while let Some(&c) = chars.peek() {
            if c == '=' {
                chars.next();
                break;
            }
            if c == ',' {
                break;
            }
            key.push(c);
            chars.next();
        }
        let key = key.trim().to_ascii_lowercase();
        if key.is_empty() {
            continue;
        }
        while matches!(chars.peek(), Some(' ' | '\t')) {
            chars.next();
        }
        let mut val = String::new();
        if matches!(chars.peek(), Some('"')) {
            chars.next();
            while let Some(c) = chars.next() {
                if c == '\\' {
                    if let Some(escaped) = chars.next() {
                        val.push(escaped);
                    }
                } else if c == '"' {
                    break;
                } else {
                    val.push(c);
                }
            }
        } else {
            while let Some(&c) = chars.peek() {
                if c == ',' {
                    break;
                }
                val.push(c);
                chars.next();
            }
            val = val.trim().to_string();
        }
        map.insert(key, val);
    }
    map
}

// ============================================================================
// SDP Offer / Answer for MSRP Chat Sessions
// ============================================================================

/// SDP session descriptor for RFC 4975 MSRP messaging inside a SIP `INVITE` / `200 OK`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SdpMsrpSession {
    pub origin_user: String,
    pub session_id: String,
    pub session_version: String,
    pub connection_addr: String,
    pub session_name: String,
    pub port: u16,
    /// e.g. `"TCP/TLS/MSRP"` or `"TCP/MSRP"`.
    pub transport: String,
    /// `a=path:msrp://...` URI.
    pub path: String,
    /// `a=accept-types:...` (e.g. `["message/cpim", "application/im-iscomposing+xml"]`).
    pub accept_types: Vec<String>,
    /// `a=accept-wrapped-types:...` (e.g. `["text/plain", "application/imdn+xml", "message/mls"]`).
    pub accept_wrapped_types: Vec<String>,
    /// `a=setup:active|passive|actpass`.
    pub setup: Option<String>,
    /// `sendonly` | `recvonly` | `sendrecv` | `inactive`.
    pub direction: Option<String>,
    /// `a=max-size:<bytes>`.
    pub max_size: Option<u64>,
}

impl SdpMsrpSession {
    pub fn new(connection_addr: impl Into<String>, port: u16, path: impl Into<String>, use_tls: bool) -> Self {
        let addr = connection_addr.into();
        Self {
            origin_user: "-".to_string(),
            session_id: "1".to_string(),
            session_version: "1".to_string(),
            connection_addr: addr,
            session_name: "RCS Chat".to_string(),
            port,
            transport: if use_tls {
                "TCP/TLS/MSRP".to_string()
            } else {
                "TCP/MSRP".to_string()
            },
            path: path.into(),
            accept_types: vec!["message/cpim".to_string()],
            accept_wrapped_types: vec![
                "text/plain".to_string(),
                "application/im-iscomposing+xml".to_string(),
                "application/imdn+xml".to_string(),
                "application/vnd.gsma.rcs-ft-http+xml".to_string(),
                "message/mls".to_string(),
            ],
            setup: Some("active".to_string()),
            direction: Some("sendrecv".to_string()),
            max_size: None,
        }
    }
}

/// Serializes an [`SdpMsrpSession`] into an RFC 4566 / RFC 4975 SDP offer/answer string.
pub fn build_sdp_msrp(sdp: &SdpMsrpSession) -> String {
    let addr_type = if sdp.connection_addr.contains(':') {
        "IP6"
    } else {
        "IP4"
    };
    let mut out = String::new();
    out.push_str("v=0\r\n");
    out.push_str(&format!(
        "o={} {} {} IN {} {}\r\n",
        sdp.origin_user, sdp.session_id, sdp.session_version, addr_type, sdp.connection_addr
    ));
    out.push_str(&format!("s={}\r\n", sdp.session_name));
    out.push_str(&format!("c=IN {} {}\r\n", addr_type, sdp.connection_addr));
    out.push_str("t=0 0\r\n");
    out.push_str(&format!("m=message {} {} *\r\n", sdp.port, sdp.transport));
    out.push_str(&format!("a=path:{}\r\n", sdp.path));
    if !sdp.accept_types.is_empty() {
        out.push_str(&format!(
            "a=accept-types:{}\r\n",
            sdp.accept_types.join(" ")
        ));
    }
    if !sdp.accept_wrapped_types.is_empty() {
        out.push_str(&format!(
            "a=accept-wrapped-types:{}\r\n",
            sdp.accept_wrapped_types.join(" ")
        ));
    }
    if let Some(ref setup) = sdp.setup {
        out.push_str(&format!("a=setup:{setup}\r\n"));
    }
    if let Some(max_size) = sdp.max_size {
        out.push_str(&format!("a=max-size:{max_size}\r\n"));
    }
    if let Some(ref dir) = sdp.direction {
        out.push_str(&format!("a={dir}\r\n"));
    }
    out
}

/// Parses an RFC 4566 / RFC 4975 SDP MSRP session description.
pub fn parse_sdp_msrp(raw: &str) -> Result<SdpMsrpSession, RcsError> {
    let mut origin_user = "-".to_string();
    let mut session_id = "0".to_string();
    let mut session_version = "0".to_string();
    let mut session_name = "RCS".to_string();
    let mut connection_addr = None;
    let mut port = None;
    let mut transport = None;
    let mut path = None;
    let mut accept_types = Vec::new();
    let mut accept_wrapped_types = Vec::new();
    let mut setup = None;
    let mut direction = None;
    let mut max_size = None;

    for line in raw.lines().map(str::trim).filter(|l| !l.is_empty()) {
        if let Some(v) = line.strip_prefix("o=") {
            let parts: Vec<&str> = v.split_whitespace().collect();
            if parts.len() >= 3 {
                origin_user = parts[0].to_string();
                session_id = parts[1].to_string();
                session_version = parts[2].to_string();
            }
        } else if let Some(v) = line.strip_prefix("s=") {
            session_name = v.to_string();
        } else if let Some(v) = line.strip_prefix("c=") {
            let parts: Vec<&str> = v.split_whitespace().collect();
            if parts.len() >= 3 {
                connection_addr = Some(parts[2].to_string());
            }
        } else if let Some(v) = line.strip_prefix("m=message ") {
            let parts: Vec<&str> = v.split_whitespace().collect();
            if parts.len() >= 2 {
                port = parts[0].parse::<u16>().ok();
                transport = Some(parts[1].to_string());
            }
        } else if let Some(v) = line.strip_prefix("a=path:") {
            path = Some(v.trim().to_string());
        } else if let Some(v) = line.strip_prefix("a=accept-types:") {
            accept_types = v.split_whitespace().map(str::to_string).collect();
        } else if let Some(v) = line.strip_prefix("a=accept-wrapped-types:") {
            accept_wrapped_types = v.split_whitespace().map(str::to_string).collect();
        } else if let Some(v) = line.strip_prefix("a=setup:") {
            setup = Some(v.trim().to_string());
        } else if let Some(v) = line.strip_prefix("a=max-size:") {
            max_size = v.trim().parse::<u64>().ok();
        } else if matches!(
            line,
            "a=sendrecv" | "a=sendonly" | "a=recvonly" | "a=inactive"
        ) {
            direction = Some(line[2..].to_string());
        }
    }

    Ok(SdpMsrpSession {
        origin_user,
        session_id,
        session_version,
        connection_addr: connection_addr
            .ok_or_else(|| RcsError::Sdp("SDP missing c= connection line".into()))?,
        session_name,
        port: port.ok_or_else(|| RcsError::Sdp("SDP missing m=message port".into()))?,
        transport: transport
            .ok_or_else(|| RcsError::Sdp("SDP missing m=message transport".into()))?,
        path: path.ok_or_else(|| RcsError::Sdp("SDP missing a=path attribute".into()))?,
        accept_types,
        accept_wrapped_types,
        setup,
        direction,
        max_size,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sip_wire_roundtrip_and_compact_headers() {
        let raw = concat!(
            "REGISTER sip:ims.example.org SIP/2.0\r\n",
            "v: SIP/2.0/TLS 10.0.0.2:5061;branch=z9hG4bK123\r\n",
            "f: <sip:+14155550100@ims.example.org>;tag=abc\r\n",
            "t: <sip:+14155550100@ims.example.org>\r\n",
            "i: call-1@ims.example.org\r\n",
            "CSeq: 1 REGISTER\r\n",
            "m: <sip:10.0.0.2:5061>;",
            "+g.3gpp.iari-ref=\"urn%3Aurn-7%3A3gpp-application.ims.iari.rcse.im\"\r\n",
            "l: 0\r\n\r\n"
        );
        let SipMessage::Request(req) = SipMessage::parse(raw.as_bytes()).unwrap() else {
            panic!("expected request");
        };
        assert_eq!(req.method, SipMethod::Register);
        assert_eq!(req.get_header("Call-ID"), Some("call-1@ims.example.org"));
        assert!(req.get_header("Contact").unwrap().contains("rcse.im"));

        let wire = req.to_bytes();
        let SipMessage::Request(reparsed) = SipMessage::parse(&wire).unwrap() else {
            panic!("expected request");
        };
        assert_eq!(reparsed.uri, req.uri);
        assert_eq!(reparsed.get_header("CSeq"), Some("1 REGISTER"));
    }

    #[test]
    fn digest_auth_md5_and_sha256() {
        let md5_chal = parse_digest_challenge(
            r#"Digest realm="ims.example.org", nonce="dcd98b7102dd2f0e8b11d0f600bfb0c093", qop="auth", algorithm=MD5, opaque="5ccc069c403ebaf9f0171e9517f40e41""#,
        )
        .unwrap();
        let auth_md5 = compute_digest_authorization(
            &md5_chal,
            "alice",
            "secret",
            "REGISTER",
            "sip:ims.example.org",
            "0a4f113b",
            1,
            None,
        )
        .unwrap();
        assert!(auth_md5.contains("algorithm=MD5"));
        assert!(auth_md5.contains("qop=auth, nc=00000001, cnonce=\"0a4f113b\""));
        assert!(auth_md5.contains("opaque=\"5ccc069c403ebaf9f0171e9517f40e41\""));

        let sha_chal = parse_digest_challenge(
            r#"Digest realm="ims.example.org", nonce="abc123", qop="auth,auth-int", algorithm=SHA-256"#,
        )
        .unwrap();
        let auth_sha = compute_digest_authorization(
            &sha_chal,
            "alice",
            "secret",
            "REGISTER",
            "sip:ims.example.org",
            "deadbeef",
            2,
            None,
        )
        .unwrap();
        assert!(auth_sha.contains("algorithm=SHA-256"));
        assert!(auth_sha.contains("nc=00000002"));
    }

    #[test]
    fn sdp_msrp_roundtrip() {
        let offer = SdpMsrpSession::new(
            "127.0.0.1",
            2855,
            "msrps://127.0.0.1:2855/sess123;tcp",
            true,
        );
        let sdp_str = build_sdp_msrp(&offer);
        assert!(sdp_str.contains("m=message 2855 TCP/TLS/MSRP *"));
        let parsed = parse_sdp_msrp(&sdp_str).unwrap();
        assert_eq!(parsed.port, 2855);
        assert_eq!(parsed.transport, "TCP/TLS/MSRP");
        assert_eq!(parsed.path, offer.path);
        assert!(parsed.accept_types.contains(&"message/cpim".to_string()));
        assert!(parsed.accept_wrapped_types.contains(&"message/mls".to_string()));
    }
}
