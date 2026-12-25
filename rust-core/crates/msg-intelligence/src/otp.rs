use chrono::{DateTime, Duration, Utc};
use msg_domain::{normalize_address, OtpExtract};
use regex::Regex;
use std::sync::OnceLock;
use uuid::Uuid;

/// Configuration controlling on-device OTP extraction and retention.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct OtpExtractionConfig {
    /// Hours after `created_at_ms` before the OTP should be auto-deleted (0 disables auto-delete).
    pub retention_hours: u64,
}

impl Default for OtpExtractionConfig {
    fn default() -> Self {
        Self { retention_hours: 24 }
    }
}

impl OtpExtractionConfig {
    pub fn with_retention_hours(retention_hours: u64) -> Self {
        Self { retention_hours }
    }
}

struct OtpPatterns {
    // High-confidence explicit prefix formats like "G-123456"
    prefixed_code: Regex,
    // Strong cue BEFORE code: "code is 123456", "OTP: 482-910", "passcode AB12CD"
    cue_before: Regex,
    // Strong cue AFTER code: "123456 is your Google verification code"
    cue_after: Regex,
    // Generic short-form "do not share 123456" / "use 123456 to verify/login/sign in"
    action_cue: Regex,
    // "Your <Service> verification code"
    service_your: Regex,
    // Leading "<Service>: ..."
    service_leading: Regex,
    // Expiry phrasing: "expires in 10 minutes", "valid for 5 mins", "valid for 1 hour"
    expiry: Regex,
    // Patterns to mask out before scanning for codes (so phones/dates/times/amounts/cards never match)
    url: Regex,
    iso_date: Regex,
    slash_dash_date: Regex,
    time_expr: Regex,
    phone_intl: Regex,
    phone_us: Regex,
    currency_prefix: Regex,
    currency_suffix: Regex,
    decimal_amount: Regex,
    card_acct_last4: Regex,
    long_digits: Regex,
    otp_intent_hint: Regex,
}

fn patterns() -> &'static OtpPatterns {
    static PATTERNS: OnceLock<OtpPatterns> = OnceLock::new();
    PATTERNS.get_or_init(|| OtpPatterns {
        // e.g. G-123456 (Google), A-123456
        prefixed_code: Regex::new(r"(?i)\b([A-Z]-\d{5,8})\b").unwrap(),
        // e.g. "your OTP is 492817", "verification code: 123-456", "2FA code is K9X4M2"
        cue_before: Regex::new(
            r"(?i)\b(?:otp|one[\s-]?time[\s-]?(?:password|passcode|pin|code)|verification\s+code|verify\s+code|security\s+code|login\s+code|auth(?:entication)?\s+code|access\s+code|confirm(?:ation)?\s+code|reset\s+code|2fa\s+code|mfa\s+code|passcode|pin|code|token|secret)\b(?:\s+(?:for\s+[\w\s.&'-]{1,28})?)?(?:\s*(?:is\s*:?|[:=-])\s*|\s+)(?:<)?([A-Z0-9]{4,8}|\d{3}[-\s]\d{3})(?:>)?\b",
        )
        .unwrap(),
        // e.g. "123456 is your Google verification code", "482-910 is the OTP for..."
        cue_after: Regex::new(
            r"(?i)\b([A-Z0-9]{4,8}|\d{3}[-\s]\d{3})\s+is\s+(?:your|the)\s+(?:[\w.&'-]+\s+){0,4}(?:otp|one[\s-]?time[\s-]?(?:password|passcode|pin|code)|verification\s+code|security\s+code|login\s+code|auth(?:entication)?\s+code|access\s+code|passcode|pin|code|2fa\s+code)\b",
        )
        .unwrap(),
        // e.g. "enter 583920 to verify", "use 8392 as your UPI PIN", "do not share 738291"
        action_cue: Regex::new(
            r"(?i)\b(?:use|enter|type|share|input|do\s+not\s+share(?:\s+code)?)\s+([A-Z0-9]{4,8}|\d{3}[-\s]\d{3})\s+(?:to\s+(?:verify|login|log\s+in|sign\s+in|authenticate|confirm|complete|reset|approve)|as\s+your\s+(?:otp|code|pin|passcode|upi)|with\s+anyone)\b",
        )
        .unwrap(),
        service_your: Regex::new(
            r"(?i)\byour\s+([A-Z][A-Za-z0-9&.]+(?:\s+[A-Z][A-Za-z0-9&.]+)?)\s+(?:verification|security|login|one[\s-]?time|otp|2fa|account|id)\s+(?:code|otp|pin|passcode)\b",
        )
        .unwrap(),
        service_leading: Regex::new(r"^([A-Za-z][A-Za-z0-9&.\- ]{1,24}):\s").unwrap(),
        expiry: Regex::new(
            r"(?i)\b(?:expires?|valid(?:\s+for)?)\s+(?:in\s+)?(\d{1,3})\s*(sec(?:ond)?s?|min(?:ute)?s?|hrs?|hours?)\b",
        )
        .unwrap(),
        url: Regex::new(r"(?i)https?://\S+|www\.\S+").unwrap(),
        iso_date: Regex::new(r"\b\d{4}[-/.]\d{1,2}[-/.]\d{1,2}\b").unwrap(),
        slash_dash_date: Regex::new(r"\b\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4}\b").unwrap(),
        time_expr: Regex::new(r"(?i)\b\d{1,2}:\d{2}(?::\d{2})?(?:\s*[ap]\.?m\.?)?\b").unwrap(),
        phone_intl: Regex::new(r"\+\d[\d\s().-]{6,18}\d").unwrap(),
        phone_us: Regex::new(r"\b(?:\+?1[-.\s]?)?(?:\(\d{3}\)|\d{3})[-.\s]\d{3}[-.\s]\d{4}\b").unwrap(),
        currency_prefix: Regex::new(
            r"(?i)(?:[\$€£₹¥]|(?:US\$|C\$|A\$|S\$|USD|INR|EUR|GBP|CAD|AUD|SGD|AED|JPY|Rs\.?|Re\.?)\s*)\d[\d,]*(?:\.\d{1,2})?",
        )
        .unwrap(),
        currency_suffix: Regex::new(
            r"(?i)\b\d[\d,]*(?:\.\d{1,2})?\s*(?:USD|INR|EUR|GBP|CAD|AUD|SGD|AED|JPY|dollars?|euros?|pounds?|rupees?)\b",
        )
        .unwrap(),
        decimal_amount: Regex::new(r"\b\d+\.\d{2}\b").unwrap(),
        card_acct_last4: Regex::new(
            r"(?i)(?:\b(?:ending\s+(?:in\s+)?|acct\.?\s*(?:no\.?\s*)?|a/c\.?\s*(?:no\.?\s*)?|card\.?\s*(?:no\.?\s*)?)[x*]*|[x*]{2,})\d{4}\b",
        )
        .unwrap(),
        long_digits: Regex::new(r"\b\d{9,}\b").unwrap(),
        otp_intent_hint: Regex::new(
            r"(?i)\b(?:otp|one[\s-]?time|verification\s+code|verify|security\s+code|login\s+code|passcode|2fa|mfa|do\s+not\s+share|never\s+share|auth(?:entication)?\s+code)\b",
        )
        .unwrap(),
    })
}

const KNOWN_SERVICES: &[(&str, &str)] = &[
    ("google", "Google"),
    ("apple", "Apple"),
    ("whatsapp", "WhatsApp"),
    ("paypal", "PayPal"),
    ("amazon", "Amazon"),
    ("hdfc", "HDFC Bank"),
    ("icici", "ICICI Bank"),
    ("sbi", "SBI"),
    ("axis bank", "Axis Bank"),
    ("kotak", "Kotak Bank"),
    ("chase", "Chase"),
    ("citibank", "Citibank"),
    ("bank of america", "Bank of America"),
    ("wells fargo", "Wells Fargo"),
    ("capital one", "Capital One"),
    ("amex", "American Express"),
    ("american express", "American Express"),
    ("microsoft", "Microsoft"),
    ("github", "GitHub"),
    ("instagram", "Instagram"),
    ("facebook", "Facebook"),
    ("meta", "Meta"),
    ("telegram", "Telegram"),
    ("signal", "Signal"),
    ("uber", "Uber"),
    ("lyft", "Lyft"),
    ("doordash", "DoorDash"),
    ("swiggy", "Swiggy"),
    ("zomato", "Zomato"),
    ("stripe", "Stripe"),
    ("coinbase", "Coinbase"),
    ("binance", "Binance"),
    ("discord", "Discord"),
    ("slack", "Slack"),
    ("linkedin", "LinkedIn"),
    ("netflix", "Netflix"),
    ("spotify", "Spotify"),
    ("steam", "Steam"),
    ("airbnb", "Airbnb"),
    ("venmo", "Venmo"),
    ("cash app", "Cash App"),
    ("zelle", "Zelle"),
    ("upi", "UPI"),
    ("phonepe", "PhonePe"),
    ("paytm", "Paytm"),
    ("gpay", "Google Pay"),
];

const REJECTED_WORDS: &[&str] = &[
    "CODE", "YOUR", "THIS", "THAT", "WITH", "FROM", "HAVE", "WILL", "BANK", "CARD", "VISA",
    "HTTP", "HTTPS", "INFO", "NOTE", "FREE", "SALE", "STOP", "HELP", "TIME", "DATE", "CALL",
    "TEXT", "LINK", "PASS", "HERE", "NEXT", "ONLY", "NONE", "AUTO", "ONCE", "MORE", "LESS",
    "USED", "SENT", "PAID", "VIEW", "OPEN", "DONE", "TRUE", "FAIL", "SAVE", "USER", "NAME",
    "AUTH", "ACCT", "HDFC", "ICICI", "AMEX", "DEBIT", "CREDIT", "NEVER", "SHARE", "ENTER",
    "EXPIRE", "EXPIRES", "VALID", "HOURS", "MINUTE", "MINUTES",
];

fn mask_ranges(input: &str, re: &Regex) -> String {
    let mut out = input.to_string();
    let matches: Vec<(usize, usize)> = re.find_iter(input).map(|m| (m.start(), m.end())).collect();
    for (start, end) in matches.into_iter().rev() {
        let replacement = " ".repeat(end - start);
        out.replace_range(start..end, &replacement);
    }
    out
}

/// Replaces noise tokens (URLs, dates, times, phones, currency amounts, card last-4, 9+ digit IDs)
/// with equal-length spaces so regex captures cannot latch onto false positives.
fn sanitize_for_otp_scan(body: &str) -> String {
    let p = patterns();
    let mut s = body.to_string();
    for re in [
        &p.url,
        &p.iso_date,
        &p.slash_dash_date,
        &p.time_expr,
        &p.phone_intl,
        &p.phone_us,
        &p.currency_prefix,
        &p.currency_suffix,
        &p.decimal_amount,
        &p.card_acct_last4,
        &p.long_digits,
    ] {
        s = mask_ranges(&s, re);
    }
    s
}

fn normalize_code_candidate(raw: &str, keep_prefix: bool) -> Option<String> {
    let trimmed = raw.trim();
    if keep_prefix {
        // e.g. "G-123456"
        return Some(trimmed.to_ascii_uppercase());
    }
    // Strip optional dash/space separator in formats like "123-456" or "123 456"
    let compact: String = trimmed
        .chars()
        .filter(|c| c.is_ascii_alphanumeric())
        .collect();
    if compact.len() < 4 || compact.len() > 8 {
        return None;
    }
    let upper = compact.to_ascii_uppercase();
    if REJECTED_WORDS.contains(&upper.as_str()) {
        return None;
    }
    // Must contain at least one digit so plain English words are never extracted.
    let digit_count = upper.chars().filter(|c| c.is_ascii_digit()).count();
    if digit_count == 0 {
        return None;
    }
    // For alphanumeric codes (mix of letters and digits), ensure original token wasn't a common suffix like "10min" / "24hrs" / "3days".
    let lower = compact.to_ascii_lowercase();
    for unit in ["min", "mins", "hr", "hrs", "sec", "secs", "day", "days", "am", "pm", "usd", "inr", "eur", "gbp"] {
        if lower.ends_with(unit) && lower[..lower.len() - unit.len()].chars().all(|c| c.is_ascii_digit()) {
            return None;
        }
    }
    // Reject bare calendar years 1990..=2099 only if length == 4 and no explicit OTP context;
    // the caller checks explicit OTP cue context separately.
    Some(upper)
}

fn is_likely_bare_year(code: &str) -> bool {
    code.len() == 4
        && code.chars().all(|c| c.is_ascii_digit())
        && code
            .parse::<i32>()
            .map(|y| (1990..=2099).contains(&y))
            .unwrap_or(false)
}

/// Extracts just the OTP code string, if a high-confidence 2FA/OTP code is present.
pub fn extract_otp_code(body: &str) -> Option<String> {
    let p = patterns();
    let trimmed = body.trim();
    if trimmed.is_empty() {
        return None;
    }

    let sanitized = sanitize_for_otp_scan(trimmed);

    // 1. Explicit prefixed code like "G-123456" (only if OTP intent is present).
    if p.otp_intent_hint.is_match(trimmed) {
        if let Some(caps) = p.prefixed_code.captures(&sanitized) {
            if let Some(m) = caps.get(1) {
                if let Some(code) = normalize_code_candidate(m.as_str(), true) {
                    return Some(code);
                }
            }
        }
    }

    // 2. Code after explicit OTP cue: "Your verification code is 123456", "OTP: 482-910"
    for caps in p.cue_before.captures_iter(&sanitized) {
        if let Some(m) = caps.get(1) {
            if let Some(code) = normalize_code_candidate(m.as_str(), false) {
                // Allow a 4-digit year-like code only if explicit strong keyword ("otp", "pin", "passcode", "code") immediately preceded it.
                if is_likely_bare_year(&code) && !p.otp_intent_hint.is_match(trimmed) {
                    continue;
                }
                return Some(code);
            }
        }
    }

    // 3. Code before explicit OTP cue: "123456 is your Google verification code"
    for caps in p.cue_after.captures_iter(&sanitized) {
        if let Some(m) = caps.get(1) {
            if let Some(code) = normalize_code_candidate(m.as_str(), false) {
                return Some(code);
            }
        }
    }

    // 4. Action cue: "Enter 583920 to verify", "Do not share 738291 with anyone"
    for caps in p.action_cue.captures_iter(&sanitized) {
        if let Some(m) = caps.get(1) {
            if let Some(code) = normalize_code_candidate(m.as_str(), false) {
                if !is_likely_bare_year(&code) {
                    return Some(code);
                }
            }
        }
    }

    None
}

/// Attempts to infer the originating service name from message text and sender ID.
pub fn infer_service_name(sender: &str, body: &str) -> Option<String> {
    let body_lower = body.to_ascii_lowercase();
    let sender_lower = sender.to_ascii_lowercase();

    for &(needle, display) in KNOWN_SERVICES {
        if body_lower.contains(needle) {
            return Some(display.to_string());
        }
    }
    for &(needle, display) in KNOWN_SERVICES {
        if sender_lower.contains(needle) {
            return Some(display.to_string());
        }
    }

    let p = patterns();
    if let Some(caps) = p.service_your.captures(body) {
        if let Some(m) = caps.get(1) {
            let candidate = m.as_str().trim();
            if !candidate.is_empty()
                && !matches!(
                    candidate.to_ascii_lowercase().as_str(),
                    "one" | "new" | "secret" | "temporary" | "single"
                )
            {
                return Some(candidate.to_string());
            }
        }
    }

    if let Some(caps) = p.service_leading.captures(body.trim()) {
        if let Some(m) = caps.get(1) {
            let candidate = m.as_str().trim();
            if !matches!(
                candidate.to_ascii_lowercase().as_str(),
                "otp" | "alert" | "info" | "note" | "code" | "reminder" | "notice" | "update"
            ) {
                return Some(candidate.to_string());
            }
        }
    }

    // Fallback to alphanumeric sender ID (e.g. "VK-HDFCBK" -> "HDFCBK")
    let norm = normalize_address(sender);
    if !norm.is_empty() && norm.chars().any(|c| c.is_ascii_alphabetic()) {
        let cleaned = norm
            .split('-')
            .last()
            .unwrap_or(&norm)
            .trim();
        if !cleaned.is_empty() {
            return Some(cleaned.to_string());
        }
    }

    None
}

fn parse_expiry_ms(body: &str, created_at_ms: i64) -> Option<i64> {
    let p = patterns();
    let caps = p.expiry.captures(body)?;
    let value: i64 = caps.get(1)?.as_str().parse().ok()?;
    let unit = caps.get(2)?.as_str().to_ascii_lowercase();
    let delta = if unit.starts_with("sec") {
        Duration::seconds(value)
    } else if unit.starts_with("min") {
        Duration::minutes(value)
    } else if unit.starts_with("hr") || unit.starts_with("hour") {
        Duration::hours(value)
    } else {
        return None;
    };
    let dt: DateTime<Utc> = DateTime::from_timestamp_millis(created_at_ms)?;
    Some((dt + delta).timestamp_millis())
}

/// Returns `true` when the text reads like a 2FA/OTP message rather than a completed transaction.
pub fn looks_like_otp_message(body: &str) -> bool {
    let lower = body.to_ascii_lowercase();
    lower.contains("otp")
        || lower.contains("one-time")
        || lower.contains("one time")
        || lower.contains("verification code")
        || lower.contains("security code")
        || lower.contains("login code")
        || lower.contains("passcode")
        || lower.contains("2fa")
        || lower.contains("do not share")
        || lower.contains("never share")
}

/// Extracts a full `OtpExtract` record if an OTP/2FA code is detected.
pub fn extract_otp(
    message_id: &str,
    conversation_id: &str,
    sender: &str,
    body: &str,
    created_at_ms: i64,
    config: OtpExtractionConfig,
) -> Option<OtpExtract> {
    let code = extract_otp_code(body)?;
    let service_name = infer_service_name(sender, body);
    let expires_at_ms = parse_expiry_ms(body, created_at_ms);
    let auto_delete_at_ms = if config.retention_hours > 0 {
        let retention_ms = (config.retention_hours as i64).saturating_mul(3_600_000);
        Some(created_at_ms.saturating_add(retention_ms))
    } else {
        None
    };

    Some(OtpExtract {
        id: Uuid::new_v4().to_string(),
        message_id: message_id.to_string(),
        conversation_id: conversation_id.to_string(),
        code,
        service_name,
        sender_address: normalize_address(sender),
        created_at_ms,
        expires_at_ms,
        auto_delete_at_ms,
        was_copied: false,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn extracts_international_and_brand_otps() {
        let cases = [
            ("GOOGLE", "G-123456 is your Google verification code.", "G-123456", Some("Google")),
            ("Apple", "Your Apple Account code is: 849201. Do not share it.", "849201", Some("Apple")),
            ("WhatsApp", "Your WhatsApp code: 482-910", "482910", Some("WhatsApp")),
            ("PayPal", "PayPal: 901234 is your security code. Expires in 10 minutes.", "901234", Some("PayPal")),
            ("AM-AMAZN", "Amazon: Your OTP is 492817 for signing in.", "492817", Some("Amazon")),
            (
                "VK-HDFCBK",
                "739204 is the OTP for transaction of Rs. 2,500.00 at SWIGGY on HDFC Bank card XX1234. Valid for 5 mins.",
                "739204",
                Some("HDFC Bank"),
            ),
            (
                "28107",
                "Chase: We'll never call you for this code. Enter 583920 to verify your identity.",
                "583920",
                Some("Chase"),
            ),
            ("UPI", "Use 8392 as your UPI PIN reset OTP.", "8392", Some("UPI")),
            ("GitHub", "Your 2FA code: K9X4M2", "K9X4M2", Some("GitHub")),
            ("55443", "Your one-time passcode is 77412829.", "77412829", None),
        ];

        let cfg = OtpExtractionConfig::with_retention_hours(24);
        let now = 1_766_600_000_000i64;
        for (sender, body, expected_code, expected_service) in cases {
            let otp = extract_otp("m1", "c1", sender, body, now, cfg)
                .unwrap_or_else(|| panic!("failed to extract OTP from: {body}"));
            assert_eq!(otp.code, expected_code, "body: {body}");
            if let Some(svc) = expected_service {
                assert_eq!(otp.service_name.as_deref(), Some(svc), "body: {body}");
            }
            assert_eq!(otp.auto_delete_at_ms, Some(now + 24 * 3_600_000));
            assert!(!otp.was_copied);
        }
    }

    #[test]
    fn parses_expiry_and_disables_auto_delete_when_zero() {
        let now = 1_700_000_000_000i64;
        let otp = extract_otp(
            "m1",
            "c1",
            "PayPal",
            "PayPal: 901234 is your security code. Expires in 10 minutes.",
            now,
            OtpExtractionConfig::with_retention_hours(0),
        )
        .unwrap();
        assert_eq!(otp.expires_at_ms, Some(now + 10 * 60_000));
        assert_eq!(otp.auto_delete_at_ms, None);
    }

    #[test]
    fn rejects_phones_dates_times_prices_and_card_last4() {
        let false_positives = [
            "Call me at +1 (415) 555-0199 tomorrow.",
            "Our support code line is 1-800-555-1234.",
            "Meeting scheduled for 2026-12-24 at 14:30.",
            "Your total is $1250 and the due date is 12/31/2026.",
            "Paid ₹4,500 on card ending in 4321 at 09:45 AM.",
            "Transaction of USD 100.00 on A/c XXXX5678.",
            "Happy New Year 2026! See you at 18:00.",
            "Your confirmation code is NONE for now.",
            "Save 50% off today with promo code FREE!",
        ];

        for body in false_positives {
            assert_eq!(
                extract_otp_code(body),
                None,
                "expected no OTP for false positive: {body}"
            );
        }
    }
}
