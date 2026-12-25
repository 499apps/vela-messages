//! RFC 4975 Message Session Relay Protocol (MSRP) framing, chunking & reassembly.

use std::collections::{BTreeMap, HashMap};
use std::fmt;

use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::error::RcsError;

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum MsrpMethod {
    Send,
    Report,
    Extension(String),
}

impl MsrpMethod {
    pub fn as_str(&self) -> &str {
        match self {
            Self::Send => "SEND",
            Self::Report => "REPORT",
            Self::Extension(s) => s.as_str(),
        }
    }

    pub fn parse(s: &str) -> Self {
        match s.trim().to_ascii_uppercase().as_str() {
            "SEND" => Self::Send,
            "REPORT" => Self::Report,
            other => Self::Extension(other.to_string()),
        }
    }
}

impl fmt::Display for MsrpMethod {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.as_str())
    }
}

/// MSRP end-line continuation flag (`$`, `+`, or `#`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum MsrpContinuation {
    /// `$` — final chunk of message.
    Complete,
    /// `+` — more chunks follow.
    Continued,
    /// `#` — message aborted.
    Aborted,
}

impl MsrpContinuation {
    pub fn as_char(&self) -> char {
        match self {
            Self::Complete => '$',
            Self::Continued => '+',
            Self::Aborted => '#',
        }
    }

    pub fn from_char(c: char) -> Result<Self, RcsError> {
        match c {
            '$' => Ok(Self::Complete),
            '+' => Ok(Self::Continued),
            '#' => Ok(Self::Aborted),
            other => Err(RcsError::Msrp(format!(
                "invalid MSRP continuation flag: '{other}'"
            ))),
        }
    }
}

/// RFC 4975 `Byte-Range: <start>-<end>/<total>` header value.
/// Positions are 1-indexed inclusive per RFC 4975 (or `1-0/0` for empty payloads).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct MsrpByteRange {
    pub start: u64,
    pub end: Option<u64>,
    pub total: Option<u64>,
}

impl MsrpByteRange {
    pub fn parse(value: &str) -> Result<Self, RcsError> {
        let (range, total_s) = value
            .trim()
            .split_once('/')
            .ok_or_else(|| RcsError::Msrp(format!("invalid Byte-Range: {value}")))?;
        let (start_s, end_s) = range
            .split_once('-')
            .ok_or_else(|| RcsError::Msrp(format!("invalid Byte-Range range: {value}")))?;
        let start = start_s
            .trim()
            .parse::<u64>()
            .map_err(|e| RcsError::Msrp(format!("invalid Byte-Range start '{start_s}': {e}")))?;
        let end = if end_s.trim() == "*" {
            None
        } else {
            Some(
                end_s
                    .trim()
                    .parse::<u64>()
                    .map_err(|e| RcsError::Msrp(format!("invalid Byte-Range end '{end_s}': {e}")))?,
            )
        };
        let total = if total_s.trim() == "*" {
            None
        } else {
            Some(total_s.trim().parse::<u64>().map_err(|e| {
                RcsError::Msrp(format!("invalid Byte-Range total '{total_s}': {e}"))
            })?)
        };
        Ok(Self { start, end, total })
    }
}

impl fmt::Display for MsrpByteRange {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let end_s = self
            .end
            .map(|e| e.to_string())
            .unwrap_or_else(|| "*".to_string());
        let total_s = self
            .total
            .map(|t| t.to_string())
            .unwrap_or_else(|| "*".to_string());
        write!(f, "{}-{end_s}/{total_s}", self.start)
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MsrpRequest {
    pub tx_id: String,
    pub method: MsrpMethod,
    pub to_path: String,
    pub from_path: String,
    pub message_id: String,
    pub byte_range: Option<MsrpByteRange>,
    pub content_type: Option<String>,
    pub success_report: Option<bool>,
    pub failure_report: Option<String>,
    pub status: Option<String>,
    pub extra_headers: Vec<(String, String)>,
    pub body: Vec<u8>,
    pub continuation: MsrpContinuation,
}

impl MsrpRequest {
    pub fn to_bytes(&self) -> Vec<u8> {
        let mut head = format!(
            "MSRP {} {}\r\nTo-Path: {}\r\nFrom-Path: {}\r\nMessage-ID: {}\r\n",
            self.tx_id, self.method, self.to_path, self.from_path, self.message_id
        );
        if let Some(br) = self.byte_range {
            head.push_str(&format!("Byte-Range: {br}\r\n"));
        }
        if let Some(sr) = self.success_report {
            head.push_str(&format!(
                "Success-Report: {}\r\n",
                if sr { "yes" } else { "no" }
            ));
        }
        if let Some(ref fr) = self.failure_report {
            head.push_str(&format!("Failure-Report: {fr}\r\n"));
        }
        if let Some(ref st) = self.status {
            head.push_str(&format!("Status: {st}\r\n"));
        }
        for (k, v) in &self.extra_headers {
            head.push_str(&format!("{k}: {v}\r\n"));
        }
        if let Some(ref ct) = self.content_type {
            head.push_str(&format!("Content-Type: {ct}\r\n"));
        }
        let mut out = head.into_bytes();
        if !self.body.is_empty() {
            out.extend_from_slice(b"\r\n");
            out.extend_from_slice(&self.body);
            out.extend_from_slice(b"\r\n");
        }
        out.extend_from_slice(
            format!("-------{}{}\r\n", self.tx_id, self.continuation.as_char()).as_bytes(),
        );
        out
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MsrpResponse {
    pub tx_id: String,
    pub status_code: u16,
    pub comment: String,
    pub to_path: String,
    pub from_path: String,
    pub byte_range: Option<MsrpByteRange>,
    pub extra_headers: Vec<(String, String)>,
}

impl MsrpResponse {
    pub fn to_bytes(&self) -> Vec<u8> {
        let mut out = format!(
            "MSRP {} {} {}\r\nTo-Path: {}\r\nFrom-Path: {}\r\n",
            self.tx_id, self.status_code, self.comment, self.to_path, self.from_path
        );
        if let Some(br) = self.byte_range {
            out.push_str(&format!("Byte-Range: {br}\r\n"));
        }
        for (k, v) in &self.extra_headers {
            out.push_str(&format!("{k}: {v}\r\n"));
        }
        out.push_str(&format!("-------{}$\r\n", self.tx_id));
        out.into_bytes()
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub enum MsrpMessage {
    Request(MsrpRequest),
    Response(MsrpResponse),
}

impl MsrpMessage {
    pub fn to_bytes(&self) -> Vec<u8> {
        match self {
            Self::Request(r) => r.to_bytes(),
            Self::Response(r) => r.to_bytes(),
        }
    }

    pub fn parse(raw: &[u8]) -> Result<Self, RcsError> {
        match try_parse_msrp_message(raw)? {
            Some((msg, _)) => Ok(msg),
            None => Err(RcsError::Msrp("incomplete MSRP message".into())),
        }
    }
}

/// Builds a `200 OK` MSRP response acknowledging a received `SEND` request.
pub fn build_ok_response(req: &MsrpRequest) -> MsrpResponse {
    MsrpResponse {
        tx_id: req.tx_id.clone(),
        status_code: 200,
        comment: "OK".to_string(),
        to_path: req.from_path.clone(),
        from_path: req.to_path.clone(),
        byte_range: req.byte_range,
        extra_headers: Vec::new(),
    }
}

/// Builds an RFC 4975 `REPORT` request for a received `SEND`.
pub fn build_report_for_send(
    req: &MsrpRequest,
    status_code: u16,
    comment: &str,
) -> MsrpRequest {
    MsrpRequest {
        tx_id: short_tx_id(),
        method: MsrpMethod::Report,
        to_path: req.from_path.clone(),
        from_path: req.to_path.clone(),
        message_id: req.message_id.clone(),
        byte_range: req.byte_range,
        content_type: None,
        success_report: None,
        failure_report: None,
        status: Some(format!("000 {status_code} {comment}")),
        extra_headers: Vec::new(),
        body: Vec::new(),
        continuation: MsrpContinuation::Complete,
    }
}

/// Attempts to parse one complete RFC 4975 MSRP message from a TCP/TLS byte stream.
pub fn try_parse_msrp_message(buf: &[u8]) -> Result<Option<(MsrpMessage, usize)>, RcsError> {
    let Some(first_crlf) = find_bytes(buf, b"\r\n") else {
        return Ok(None);
    };
    let start_line = std::str::from_utf8(&buf[..first_crlf])
        .map_err(|e| RcsError::Msrp(format!("invalid MSRP start-line UTF-8: {e}")))?;

    let mut parts = start_line.splitn(3, ' ');
    let magic = parts.next().unwrap_or("");
    if magic != "MSRP" {
        return Err(RcsError::Msrp(format!(
            "expected MSRP magic prefix, got '{magic}'"
        )));
    }
    let tx_id = parts
        .next()
        .filter(|s| !s.is_empty())
        .ok_or_else(|| RcsError::Msrp("missing MSRP transaction ID".into()))?
        .to_string();
    let tail = parts
        .next()
        .ok_or_else(|| RcsError::Msrp("missing MSRP method or status code".into()))?;

    let end_prefix = format!("-------{tx_id}");
    let end_prefix_bytes = end_prefix.as_bytes();

    // Locate the end-line `-------<txid>($|+|#)\r\n` starting after the start-line.
    let mut search_from = first_crlf + 2;
    let (end_line_pos, continuation, consumed) = loop {
        let Some(rel) = find_bytes(&buf[search_from..], end_prefix_bytes) else {
            return Ok(None);
        };
        let pos = search_from + rel;
        let flag_idx = pos + end_prefix_bytes.len();
        if flag_idx + 3 > buf.len() {
            return Ok(None);
        }
        let flag_char = buf[flag_idx] as char;
        if matches!(flag_char, '$' | '+' | '#')
            && &buf[flag_idx + 1..flag_idx + 3] == b"\r\n"
            && (pos == first_crlf + 2 || (pos >= 2 && &buf[pos - 2..pos] == b"\r\n"))
        {
            break (pos, MsrpContinuation::from_char(flag_char)?, flag_idx + 3);
        }
        search_from = pos + 1;
    };

    let payload_slice = &buf[first_crlf + 2..end_line_pos];
    let (headers_bytes, body) = if let Some(sep) = find_bytes(payload_slice, b"\r\n\r\n") {
        let body_raw = &payload_slice[sep + 4..];
        let body_trimmed = body_raw.strip_suffix(b"\r\n").unwrap_or(body_raw);
        (&payload_slice[..sep], body_trimmed.to_vec())
    } else {
        let h = payload_slice.strip_suffix(b"\r\n").unwrap_or(payload_slice);
        (h, Vec::new())
    };

    let headers_str = std::str::from_utf8(headers_bytes)
        .map_err(|e| RcsError::Msrp(format!("invalid MSRP headers UTF-8: {e}")))?;

    let mut to_path = None;
    let mut from_path = None;
    let mut message_id = None;
    let mut byte_range = None;
    let mut content_type = None;
    let mut success_report = None;
    let mut failure_report = None;
    let mut status = None;
    let mut extra_headers = Vec::new();

    for line in headers_str.split("\r\n").filter(|l| !l.is_empty()) {
        let (k, v) = line
            .split_once(':')
            .ok_or_else(|| RcsError::Msrp(format!("malformed MSRP header: {line}")))?;
        let key = k.trim();
        let val = v.trim();
        match key.to_ascii_lowercase().as_str() {
            "to-path" => to_path = Some(val.to_string()),
            "from-path" => from_path = Some(val.to_string()),
            "message-id" => message_id = Some(val.to_string()),
            "byte-range" => byte_range = Some(MsrpByteRange::parse(val)?),
            "content-type" => content_type = Some(val.to_string()),
            "success-report" => success_report = Some(val.eq_ignore_ascii_case("yes")),
            "failure-report" => failure_report = Some(val.to_string()),
            "status" => status = Some(val.to_string()),
            _ => extra_headers.push((key.to_string(), val.to_string())),
        }
    }

    let to_path = to_path.ok_or_else(|| RcsError::Msrp("MSRP message missing To-Path".into()))?;
    let from_path =
        from_path.ok_or_else(|| RcsError::Msrp("MSRP message missing From-Path".into()))?;

    // Determine whether this is a response (`<3-digit-code> [comment]`) or request (`<METHOD>`).
    let mut tail_parts = tail.splitn(2, ' ');
    let first_tok = tail_parts.next().unwrap_or("");
    if first_tok.len() == 3 && first_tok.chars().all(|c| c.is_ascii_digit()) {
        let status_code = first_tok
            .parse::<u16>()
            .map_err(|e| RcsError::Msrp(format!("invalid MSRP status code: {e}")))?;
        let comment = tail_parts.next().unwrap_or("").to_string();
        Ok(Some((
            MsrpMessage::Response(MsrpResponse {
                tx_id,
                status_code,
                comment,
                to_path,
                from_path,
                byte_range,
                extra_headers,
            }),
            consumed,
        )))
    } else {
        Ok(Some((
            MsrpMessage::Request(MsrpRequest {
                tx_id,
                method: MsrpMethod::parse(first_tok),
                to_path,
                from_path,
                message_id: message_id
                    .ok_or_else(|| RcsError::Msrp("MSRP request missing Message-ID".into()))?,
                byte_range,
                content_type,
                success_report,
                failure_report,
                status,
                extra_headers,
                body,
                continuation,
            }),
            consumed,
        )))
    }
}

/// Splits large MSRP payloads into RFC 4975 chunked `SEND` requests.
#[derive(Debug, Clone)]
pub struct MsrpChunker {
    pub max_chunk_size: usize,
}

impl Default for MsrpChunker {
    fn default() -> Self {
        Self {
            max_chunk_size: 2048,
        }
    }
}

impl MsrpChunker {
    pub fn new(max_chunk_size: usize) -> Self {
        Self {
            max_chunk_size: max_chunk_size.max(1),
        }
    }

    pub fn chunk_send(
        &self,
        to_path: &str,
        from_path: &str,
        message_id: &str,
        content_type: &str,
        payload: &[u8],
        success_report: bool,
    ) -> Vec<MsrpRequest> {
        if payload.is_empty() {
            return vec![MsrpRequest {
                tx_id: short_tx_id(),
                method: MsrpMethod::Send,
                to_path: to_path.to_string(),
                from_path: from_path.to_string(),
                message_id: message_id.to_string(),
                byte_range: Some(MsrpByteRange {
                    start: 1,
                    end: Some(0),
                    total: Some(0),
                }),
                content_type: Some(content_type.to_string()),
                success_report: Some(success_report),
                failure_report: Some("yes".to_string()),
                status: None,
                extra_headers: Vec::new(),
                body: Vec::new(),
                continuation: MsrpContinuation::Complete,
            }];
        }

        let total = payload.len() as u64;
        let slices: Vec<&[u8]> = payload.chunks(self.max_chunk_size).collect();
        let last_idx = slices.len() - 1;
        let mut offset = 0u64;

        slices
            .into_iter()
            .enumerate()
            .map(|(idx, chunk)| {
                let start = offset + 1;
                let end = offset + chunk.len() as u64;
                offset = end;
                let continuation = if idx == last_idx {
                    MsrpContinuation::Complete
                } else {
                    MsrpContinuation::Continued
                };
                MsrpRequest {
                    tx_id: short_tx_id(),
                    method: MsrpMethod::Send,
                    to_path: to_path.to_string(),
                    from_path: from_path.to_string(),
                    message_id: message_id.to_string(),
                    byte_range: Some(MsrpByteRange {
                        start,
                        end: Some(end),
                        total: Some(total),
                    }),
                    content_type: Some(content_type.to_string()),
                    success_report: Some(success_report),
                    failure_report: Some("yes".to_string()),
                    status: None,
                    extra_headers: Vec::new(),
                    body: chunk.to_vec(),
                    continuation,
                }
            })
            .collect()
    }
}

/// Completed reassembled MSRP message payload.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ReassembledMsrpMessage {
    pub message_id: String,
    pub content_type: Option<String>,
    pub from_path: String,
    pub to_path: String,
    pub body: Vec<u8>,
}

#[derive(Debug, Default)]
struct PendingAssembly {
    content_type: Option<String>,
    from_path: String,
    to_path: String,
    expected_total: Option<u64>,
    saw_complete_flag: bool,
    /// Map of 1-indexed start byte offset -> chunk bytes (supports out-of-order arrival).
    chunks: BTreeMap<u64, Vec<u8>>,
}

/// Reassembles multi-chunk and out-of-order MSRP `SEND` messages.
#[derive(Debug)]
pub struct MsrpReassembler {
    max_message_bytes: usize,
    pending: HashMap<String, PendingAssembly>,
}

impl Default for MsrpReassembler {
    fn default() -> Self {
        Self::new(16 * 1024 * 1024)
    }
}

impl MsrpReassembler {
    pub fn new(max_message_bytes: usize) -> Self {
        Self {
            max_message_bytes,
            pending: HashMap::new(),
        }
    }

    /// Feeds one MSRP `SEND` chunk into the reassembler.
    /// Returns `Ok(Some(message))` once all bytes up to `total` have arrived contiguously.
    pub fn push(&mut self, req: &MsrpRequest) -> Result<Option<ReassembledMsrpMessage>, RcsError> {
        if req.method != MsrpMethod::Send {
            return Ok(None);
        }
        if req.continuation == MsrpContinuation::Aborted {
            self.pending.remove(&req.message_id);
            return Err(RcsError::Msrp(format!(
                "MSRP message '{}' was aborted by sender",
                req.message_id
            )));
        }

        // Fast-path empty single chunk message.
        if let Some(br) = req.byte_range {
            if br.start == 1 && br.end == Some(0) && br.total == Some(0) {
                return Ok(Some(ReassembledMsrpMessage {
                    message_id: req.message_id.clone(),
                    content_type: req.content_type.clone(),
                    from_path: req.from_path.clone(),
                    to_path: req.to_path.clone(),
                    body: Vec::new(),
                }));
            }
        }

        let br = req.byte_range.unwrap_or(MsrpByteRange {
            start: 1,
            end: Some(req.body.len() as u64),
            total: Some(req.body.len() as u64),
        });

        let entry = self
            .pending
            .entry(req.message_id.clone())
            .or_insert_with(|| PendingAssembly {
                content_type: req.content_type.clone(),
                from_path: req.from_path.clone(),
                to_path: req.to_path.clone(),
                ..Default::default()
            });

        if entry.content_type.is_none() {
            entry.content_type = req.content_type.clone();
        }
        if let Some(total) = br.total {
            if total as usize > self.max_message_bytes {
                self.pending.remove(&req.message_id);
                return Err(RcsError::Msrp(format!(
                    "MSRP message exceeds max size {} bytes",
                    self.max_message_bytes
                )));
            }
            entry.expected_total = Some(total);
        }
        if req.continuation == MsrpContinuation::Complete {
            entry.saw_complete_flag = true;
            if entry.expected_total.is_none() {
                if let Some(end) = br.end {
                    entry.expected_total = Some(end);
                } else {
                    entry.expected_total = Some(br.start - 1 + req.body.len() as u64);
                }
            }
        }

        entry.chunks.insert(br.start, req.body.clone());

        let buffered_bytes: usize = entry.chunks.values().map(Vec::len).sum();
        if buffered_bytes > self.max_message_bytes {
            self.pending.remove(&req.message_id);
            return Err(RcsError::Msrp(format!(
                "MSRP buffered chunks exceed max size {} bytes",
                self.max_message_bytes
            )));
        }

        let Some(total) = entry.expected_total else {
            return Ok(None);
        };
        if !entry.saw_complete_flag && total == 0 {
            return Ok(None);
        }

        // Verify contiguous coverage from byte 1..=total.
        let mut cursor = 1u64;
        for (&start, chunk) in &entry.chunks {
            if start > cursor {
                return Ok(None);
            }
            let chunk_end = start + chunk.len() as u64;
            if chunk_end > cursor {
                cursor = chunk_end;
            }
        }
        if cursor - 1 < total {
            return Ok(None);
        }

        let assembly = self.pending.remove(&req.message_id).unwrap();
        let mut body = Vec::with_capacity(total as usize);
        let mut written = 0u64;
        for (start, chunk) in assembly.chunks {
            let zero_idx = start - 1;
            if zero_idx >= written {
                body.extend_from_slice(&chunk);
                written = zero_idx + chunk.len() as u64;
            } else {
                let skip = (written - zero_idx) as usize;
                if skip < chunk.len() {
                    body.extend_from_slice(&chunk[skip..]);
                    written += (chunk.len() - skip) as u64;
                }
            }
        }
        body.truncate(total as usize);

        Ok(Some(ReassembledMsrpMessage {
            message_id: req.message_id.clone(),
            content_type: assembly.content_type,
            from_path: assembly.from_path,
            to_path: assembly.to_path,
            body,
        }))
    }
}

fn find_bytes(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    if needle.is_empty() || needle.len() > haystack.len() {
        return None;
    }
    haystack.windows(needle.len()).position(|w| w == needle)
}

fn short_tx_id() -> String {
    Uuid::new_v4().simple().to_string()[..12].to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn chunk_and_reassemble_out_of_order() {
        let payload = b"0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".to_vec();
        let chunker = MsrpChunker::new(16);
        let chunks = chunker.chunk_send(
            "msrp://bob.example:2855/s1;tcp",
            "msrp://alice.example:2855/s2;tcp",
            "msg-42",
            "message/cpim",
            &payload,
            true,
        );
        assert!(chunks.len() >= 4);
        assert_eq!(chunks.first().unwrap().continuation, MsrpContinuation::Continued);
        assert_eq!(chunks.last().unwrap().continuation, MsrpContinuation::Complete);

        // Serialize and re-parse each frame on the wire.
        let mut parsed = Vec::new();
        for c in &chunks {
            let wire = c.to_bytes();
            let MsrpMessage::Request(req) = MsrpMessage::parse(&wire).unwrap() else {
                panic!("expected MSRP request");
            };
            parsed.push(req);
        }

        // Feed in reverse order to verify out-of-order reassembly.
        let mut reassembler = MsrpReassembler::default();
        let mut result = None;
        for req in parsed.into_iter().rev() {
            if let Some(done) = reassembler.push(&req).unwrap() {
                result = Some(done);
            }
        }
        let done = result.expect("message should be completely reassembled");
        assert_eq!(done.message_id, "msg-42");
        assert_eq!(done.content_type.as_deref(), Some("message/cpim"));
        assert_eq!(done.body, payload);
    }

    #[test]
    fn ok_response_and_report_roundtrip() {
        let chunker = MsrpChunker::new(1024);
        let req = chunker
            .chunk_send("msrp://b", "msrp://a", "m1", "text/plain", b"hello", true)
            .remove(0);
        let ok = build_ok_response(&req);
        let MsrpMessage::Response(ok_parsed) = MsrpMessage::parse(&ok.to_bytes()).unwrap() else {
            panic!("expected response");
        };
        assert_eq!(ok_parsed.status_code, 200);
        assert_eq!(ok_parsed.tx_id, req.tx_id);

        let report = build_report_for_send(&req, 200, "OK");
        let MsrpMessage::Request(rep_parsed) = MsrpMessage::parse(&report.to_bytes()).unwrap()
        else {
            panic!("expected report");
        };
        assert_eq!(rep_parsed.method, MsrpMethod::Report);
        assert_eq!(rep_parsed.status.as_deref(), Some("000 200 OK"));
    }
}
