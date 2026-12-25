//! Offline entity extractor & relevance-scored internal search index
//! powering Vela's Volume-Rocker menu selector (Folders, Files, Addresses, Links, Codes, Emails, Phones).

use std::collections::HashSet;
use std::sync::OnceLock;

use msg_domain::{fnv1a_64, Attachment, IndexedEntity, IndexedEntityKind};
use regex::Regex;

use crate::extract_urls;
use crate::otp::extract_otp_code;

fn address_regex() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| {
        Regex::new(
            r#"(?i)\b(\d{1,5}\s+(?:[A-Z0-9][a-zA-Z0-9.'-]*\s+){1,4}(?:St|Street|Ave|Avenue|Rd|Road|Blvd|Boulevard|Dr|Drive|Ln|Lane|Way|Ct|Court|Pl|Place|Pkwy|Parkway|Terrace|Ter|Cir|Circle|Hwy|Highway)\.?(?:\s*(?:Apt|Suite|Ste|Unit|#)\s*[A-Za-z0-9-]+)?(?:\s*,\s*[A-Za-z .'-]+,\s*[A-Z]{2}\s+\d{5}(?:-\d{4})?)?)"#,
        )
        .unwrap()
    })
}

fn inline_file_regex() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| {
        Regex::new(
            r#"(?i)\b([A-Za-z0-9][A-Za-z0-9._-]{0,80}\.(?:pdf|docx?|xlsx?|pptx?|csv|zip|rar|7z|png|jpe?g|webp|gif|heic|heif|mp4|mov|mp3|wav|ics|txt|apk))\b"#,
        )
        .unwrap()
    })
}

fn is_image_extension(name: &str) -> bool {
    let lower = name.to_ascii_lowercase();
    matches!(
        lower.rsplit('.').next().unwrap_or(""),
        "png" | "jpg" | "jpeg" | "webp" | "gif" | "heic" | "heif"
    )
}

fn tracking_or_ref_regex() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| {
        Regex::new(
            r#"(?i)(?:\b(?:tracking|awb|pnr|ref|reference|confirmation|order)\s*(?:#|no\.?|id|code)?\s*[:#-]?\s*)([A-Z0-9-]{5,22})\b|\b(1Z[0-9A-Z]{16})\b"#,
        )
        .unwrap()
    })
}

fn email_regex() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| {
        Regex::new(r#"(?i)\b([a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,10})\b"#).unwrap()
    })
}

fn phone_regex() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| {
        Regex::new(r#"(?:\+\d{1,3}[\s.-]?)?(?:\(\d{3}\)|\d{3})[\s.-]\d{3}[\s.-]\d{4}\b"#).unwrap()
    })
}

fn make_entity_id(message_id: &str, kind: IndexedEntityKind, value: &str) -> String {
    let key = format!("{}:{}:{}", message_id, kind.as_str(), value.trim().to_ascii_lowercase());
    format!("ent_{:016x}", fnv1a_64(key.as_bytes()))
}

fn snippet_around(body: &str, needle: &str) -> String {
    let trimmed = body.trim();
    if trimmed.chars().count() <= 110 {
        return trimmed.to_string();
    }
    let lower_body = trimmed.to_ascii_lowercase();
    let lower_needle = needle.to_ascii_lowercase();
    if let Some(pos) = lower_body.find(&lower_needle) {
        let start = pos.saturating_sub(32);
        let mut s = start;
        while s > 0 && !trimmed.is_char_boundary(s) {
            s -= 1;
        }
        let mut end = (pos + needle.len() + 56).min(trimmed.len());
        while end < trimmed.len() && !trimmed.is_char_boundary(end) {
            end += 1;
        }
        let mut out = String::new();
        if s > 0 {
            out.push('…');
        }
        out.push_str(trimmed[s..end].trim());
        if end < trimmed.len() {
            out.push('…');
        }
        return out;
    }
    let mut end = 110.min(trimmed.len());
    while end < trimmed.len() && !trimmed.is_char_boundary(end) {
        end -= 1;
    }
    format!("{}…", trimmed[..end].trim())
}

fn host_label(url: &str) -> String {
    let without_scheme = url
        .strip_prefix("https://")
        .or_else(|| url.strip_prefix("http://"))
        .unwrap_or(url);
    let host = without_scheme
        .split('/')
        .next()
        .unwrap_or(without_scheme)
        .strip_prefix("www.")
        .unwrap_or_else(|| without_scheme.split('/').next().unwrap_or(without_scheme));
    host.to_string()
}

/// Extracts all structured entities from a message & its attachments completely on-device.
pub fn extract_indexed_entities(
    message_id: &str,
    conversation_id: &str,
    conversation_title: &str,
    body: &str,
    attachments: &[Attachment],
    timestamp_ms: i64,
) -> Vec<IndexedEntity> {
    let mut out = Vec::new();
    let mut seen: HashSet<(IndexedEntityKind, String)> = HashSet::new();

    let mut push_unique =
        |kind: IndexedEntityKind, value: String, label: String, snippet: String| {
            let v = value.trim().to_string();
            if v.is_empty() {
                return;
            }
            let key = (kind, v.to_ascii_lowercase());
            if seen.insert(key) {
                out.push(IndexedEntity {
                    id: make_entity_id(message_id, kind, &v),
                    message_id: message_id.to_string(),
                    conversation_id: conversation_id.to_string(),
                    conversation_title: conversation_title.to_string(),
                    kind,
                    display_label: label,
                    context_snippet: snippet,
                    value: v,
                    timestamp_ms,
                    score: 1.0,
                });
            }
        };

    // 1. Attachments (route image/* & photo extensions into Image bucket; others into File)
    for att in attachments {
        let name = att
            .file_name
            .clone()
            .filter(|n| !n.trim().is_empty())
            .unwrap_or_else(|| {
                att.local_uri
                    .rsplit('/')
                    .next()
                    .unwrap_or("attachment")
                    .to_string()
            });
        let is_img = att.mime_type.to_ascii_lowercase().starts_with("image/")
            || is_image_extension(&name);
        let kind = if is_img {
            IndexedEntityKind::Image
        } else {
            IndexedEntityKind::File
        };
        let label = if is_img {
            format!("Photo · {}", att.mime_type)
        } else {
            format!("{} · {}", name, att.mime_type)
        };
        let snippet = if body.trim().is_empty() {
            format!("Attachment ({} bytes)", att.byte_size)
        } else {
            snippet_around(body, &name)
        };
        push_unique(kind, name, label, snippet);
    }

    // 2. Links (also detect map URLs as Address hints)
    let urls = extract_urls(body);
    for url in &urls {
        let host = host_label(url);
        let snippet = snippet_around(body, url);
        if host.contains("maps.google.")
            || host.contains("maps.apple.")
            || host.contains("goo.gl")
            || host.contains("waze.com")
        {
            push_unique(
                IndexedEntityKind::Address,
                url.clone(),
                format!("Map Pin · {host}"),
                snippet.clone(),
            );
        }
        push_unique(IndexedEntityKind::Link, url.clone(), host, snippet);
    }

    // 3. Inline file references (skip URLs)
    let lower_urls: Vec<String> = urls.iter().map(|u| u.to_ascii_lowercase()).collect();
    for cap in inline_file_regex().captures_iter(body) {
        let fname = cap[1].trim();
        let lower_fname = fname.to_ascii_lowercase();
        if lower_urls.iter().any(|u| u.contains(&lower_fname)) {
            continue;
        }
        let ext = fname
            .rsplit('.')
            .next()
            .unwrap_or("file")
            .to_ascii_uppercase();
        let is_img = is_image_extension(fname);
        let kind = if is_img {
            IndexedEntityKind::Image
        } else {
            IndexedEntityKind::File
        };
        let label = if is_img {
            format!("{ext} photo")
        } else {
            format!("{ext} file")
        };
        push_unique(kind, fname.to_string(), label, snippet_around(body, fname));
    }

    // 4. Physical street addresses
    for cap in address_regex().captures_iter(body) {
        let addr = cap[1].trim().trim_end_matches(|c: char| c == '.' || c == ',');
        if addr.len() >= 8 {
            push_unique(
                IndexedEntityKind::Address,
                addr.to_string(),
                "Street Address".to_string(),
                snippet_around(body, addr),
            );
        }
    }

    // 5. Codes (OTP, tracking numbers, confirmation/order refs)
    if let Some(otp) = extract_otp_code(body) {
        push_unique(
            IndexedEntityKind::Code,
            otp.clone(),
            "OTP / Verification Code".to_string(),
            snippet_around(body, &otp),
        );
    }
    for cap in tracking_or_ref_regex().captures_iter(body) {
        let matched = cap.get(1).or_else(|| cap.get(2)).map(|m| m.as_str().trim());
        if let Some(code) = matched {
            let has_digit = code.chars().any(|c| c.is_ascii_digit());
            if has_digit && code.len() >= 5 {
                let label = if code.starts_with("1Z") {
                    "UPS Tracking".to_string()
                } else {
                    "Ref / Tracking Code".to_string()
                };
                push_unique(
                    IndexedEntityKind::Code,
                    code.to_string(),
                    label,
                    snippet_around(body, code),
                );
            }
        }
    }

    // 6. Emails
    for cap in email_regex().captures_iter(body) {
        let email = cap[1].trim();
        push_unique(
            IndexedEntityKind::Email,
            email.to_string(),
            "Email Address".to_string(),
            snippet_around(body, email),
        );
    }

    // 7. Phone numbers
    for m in phone_regex().find_iter(body) {
        let phone = m.as_str().trim();
        push_unique(
            IndexedEntityKind::Phone,
            phone.to_string(),
            "Phone Number".to_string(),
            snippet_around(body, phone),
        );
    }

    out
}

/// Internal relevance-scored ranking algorithm for indexed entities.
/// Exact match > prefix match > substring match on value/label > context/title match + recency boost.
pub fn rank_indexed_entities(
    entities: &[IndexedEntity],
    kind_filter: Option<IndexedEntityKind>,
    query: &str,
    now_ms: i64,
) -> Vec<IndexedEntity> {
    let q = query.trim().to_ascii_lowercase();
    let tokens: Vec<&str> = q.split_whitespace().filter(|t| !t.is_empty()).collect();

    let mut ranked: Vec<IndexedEntity> = entities
        .iter()
        .filter(|e| kind_filter.is_none_or(|k| e.kind == k))
        .filter_map(|e| {
            let recency_days = ((now_ms - e.timestamp_ms).max(0) as f32) / 86_400_000.0;
            let recency_boost = 1.0 / (1.0 + recency_days * 0.08);

            if tokens.is_empty() {
                let mut item = e.clone();
                item.score = recency_boost;
                return Some(item);
            }

            let val = e.value.to_ascii_lowercase();
            let lbl = e.display_label.to_ascii_lowercase();
            let ctx = e.context_snippet.to_ascii_lowercase();
            let title = e.conversation_title.to_ascii_lowercase();

            let mut score = 0.0f32;
            for tok in &tokens {
                let tok_score = if val == *tok {
                    10.0
                } else if val.starts_with(tok) {
                    6.5
                } else if val.contains(tok) {
                    4.5
                } else if lbl.contains(tok) {
                    3.2
                } else if title.contains(tok) {
                    2.4
                } else if ctx.contains(tok) {
                    1.5
                } else {
                    return None;
                };
                score += tok_score;
            }

            let mut item = e.clone();
            item.score = score + recency_boost;
            Some(item)
        })
        .collect();

    ranked.sort_by(|a, b| {
        b.score
            .partial_cmp(&a.score)
            .unwrap_or(std::cmp::Ordering::Equal)
            .then_with(|| b.timestamp_ms.cmp(&a.timestamp_ms))
    });
    ranked
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn extracts_addresses_files_links_codes_emails_and_phones() {
        let atts = vec![
            Attachment {
                id: "a1".into(),
                message_id: "m1".into(),
                mime_type: "application/pdf".into(),
                file_name: Some("lease_agreement_2026.pdf".into()),
                local_uri: "content://media/1".into(),
                byte_size: 204800,
                thumbnail_uri: None,
                width: None,
                height: None,
                duration_ms: None,
                is_encrypted: false,
            },
            Attachment {
                id: "a2".into(),
                message_id: "m1".into(),
                mime_type: "image/jpeg".into(),
                file_name: Some("ramen_spot_photo.jpg".into()),
                local_uri: "content://media/2".into(),
                byte_size: 409600,
                thumbnail_uri: None,
                width: Some(1280),
                height: Some(960),
                duration_ms: None,
                is_encrypted: false,
            },
        ];
        let body = "Meet at 742 Evergreen Terrace, Austin, TX 78701. Also attached report_q4.xlsx, check https://maps.google.com/?q=Austin, tracking 1Z999AA10123456784, email ops@vela.org or call (512) 555-0199.";
        let ents = extract_indexed_entities("m1", "c1", "Jordan", body, &atts, 1_766_600_000_000);

        assert!(ents.iter().any(|e| e.kind == IndexedEntityKind::Address && e.value.contains("742 Evergreen Terrace")));
        assert!(ents.iter().any(|e| e.kind == IndexedEntityKind::Image && e.value == "ramen_spot_photo.jpg"));
        assert!(ents.iter().any(|e| e.kind == IndexedEntityKind::File && e.value == "lease_agreement_2026.pdf"));
        assert!(ents.iter().any(|e| e.kind == IndexedEntityKind::File && e.value == "report_q4.xlsx"));
        assert!(ents.iter().any(|e| e.kind == IndexedEntityKind::Link && e.value.contains("maps.google.com")));
        assert!(ents.iter().any(|e| e.kind == IndexedEntityKind::Code && e.value == "1Z999AA10123456784"));
        assert!(ents.iter().any(|e| e.kind == IndexedEntityKind::Email && e.value == "ops@vela.org"));
        assert!(ents.iter().any(|e| e.kind == IndexedEntityKind::Phone && e.value.contains("555-0199")));
    }

    #[test]
    fn ranks_exact_and_prefix_above_context_match() {
        let now = 1_766_600_000_000;
        let items = vec![
            IndexedEntity {
                id: "1".into(),
                message_id: "m1".into(),
                conversation_id: "c1".into(),
                conversation_title: "Alex".into(),
                kind: IndexedEntityKind::File,
                value: "notes.txt".into(),
                display_label: "TXT file".into(),
                context_snippet: "contains invoice summary".into(),
                timestamp_ms: now,
                score: 0.0,
            },
            IndexedEntity {
                id: "2".into(),
                message_id: "m2".into(),
                conversation_id: "c2".into(),
                conversation_title: "Billing".into(),
                kind: IndexedEntityKind::File,
                value: "invoice_2026.pdf".into(),
                display_label: "PDF file".into(),
                context_snippet: "Monthly invoice".into(),
                timestamp_ms: now - 10_000,
                score: 0.0,
            },
        ];
        let ranked = rank_indexed_entities(&items, Some(IndexedEntityKind::File), "invoice", now);
        assert_eq!(ranked.len(), 2);
        assert_eq!(ranked[0].id, "2");
        assert!(ranked[0].score > ranked[1].score);
    }
}
