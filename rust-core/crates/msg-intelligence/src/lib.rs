//! 100% on-device, zero-network intelligence engine for message categorization,
//! OTP extraction, structured Passbook parsing, and iOS SMS tapback parsing.

pub mod categorizer;
pub mod indexer;
pub mod otp;
pub mod passbook;
pub mod tapback;

pub use categorizer::{categorize_message, categorize_with_reason, CategoryContext, CategoryDecision};
pub use indexer::{extract_indexed_entities, rank_indexed_entities};
pub use otp::{extract_otp, extract_otp_code, infer_service_name, OtpExtractionConfig};
pub use passbook::{
    compute_monthly_spend, normalize_currency, parse_passbook_cards, parse_primary_passbook_card,
};
pub use tapback::{match_tapback_target, parse_tapback, ParsedTapback, TapbackAction};

use msg_domain::{InboxCategory, OtpExtract, PassbookCard};
use regex::Regex;
use serde::{Deserialize, Serialize};
use std::sync::OnceLock;

/// Combined result of running all on-device intelligence extractors on an incoming message.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct IntelligenceAnalysis {
    pub category: InboxCategory,
    pub otp: Option<OtpExtract>,
    pub passbook_cards: Vec<PassbookCard>,
    pub tapback: Option<ParsedTapback>,
    pub has_links: bool,
    pub extracted_urls: Vec<String>,
}

fn url_regex() -> &'static Regex {
    static RE: OnceLock<Regex> = OnceLock::new();
    RE.get_or_init(|| Regex::new(r#"(?i)\b(?:https?://|www\.)[^\s<>"']+"#).unwrap())
}

/// Extracts URLs (`http://`, `https://`, `www.`) from message text, stripping trailing punctuation.
pub fn extract_urls(text: &str) -> Vec<String> {
    url_regex()
        .find_iter(text)
        .filter_map(|m| {
            let trimmed = m
                .as_str()
                .trim_end_matches(|c: char| matches!(c, '.' | ',' | ';' | ':' | '!' | '?' | ')' | ']' | '}'));
            (!trimmed.is_empty()).then(|| trimmed.to_string())
        })
        .collect()
}

/// Unified entry point running tapback parsing, OTP extraction, Passbook parsing,
/// link extraction, and auto-categorization completely on-device.
#[allow(clippy::too_many_arguments)]
pub fn analyze_incoming_message(
    message_id: &str,
    conversation_id: &str,
    sender: &str,
    body: &str,
    received_at_ms: i64,
    is_known_contact: bool,
    manual_override: Option<InboxCategory>,
    otp_retention_hours: u64,
) -> IntelligenceAnalysis {
    let extracted_urls = extract_urls(body);
    let has_links = !extracted_urls.is_empty();

    let tapback = parse_tapback(body);
    let otp = if tapback.is_some() {
        None
    } else {
        extract_otp(
            message_id,
            conversation_id,
            sender,
            body,
            received_at_ms,
            OtpExtractionConfig::with_retention_hours(otp_retention_hours),
        )
    };

    let passbook_cards = if tapback.is_some() || otp.is_some() {
        Vec::new()
    } else {
        parse_passbook_cards(message_id, conversation_id, sender, body, received_at_ms)
    };

    let category = categorize_message(&CategoryContext {
        sender,
        body,
        is_known_contact,
        manual_override,
        has_otp: otp.is_some(),
        passbook_kind: passbook_cards.first().map(|c| c.kind),
    });

    IntelligenceAnalysis {
        category,
        otp,
        passbook_cards,
        tapback,
        has_links,
        extracted_urls,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use msg_domain::{PassbookKind, ReactionSource};

    #[test]
    fn unified_analysis_extracts_otp_and_links() {
        let analysis = analyze_incoming_message(
            "m1",
            "c1",
            "GOOGLE",
            "G-654321 is your Google verification code. Learn more at https://g.co/verify.",
            1_766_600_000_000,
            false,
            None,
            24,
        );
        assert_eq!(analysis.category, InboxCategory::Otp);
        assert_eq!(analysis.otp.as_ref().unwrap().code, "G-654321");
        assert!(analysis.passbook_cards.is_empty());
        assert!(analysis.tapback.is_none());
        assert!(analysis.has_links);
        assert_eq!(analysis.extracted_urls, vec!["https://g.co/verify"]);
    }

    #[test]
    fn unified_analysis_handles_tapback_without_false_cards() {
        let analysis = analyze_incoming_message(
            "m2",
            "c2",
            "+14155550199",
            "Loved \u{201C}Your flight to SFO is confirmed for $250!\u{201D}",
            1_766_600_000_000,
            true,
            None,
            24,
        );
        assert_eq!(analysis.category, InboxCategory::Personal);
        let tb = analysis.tapback.expect("expected tapback");
        assert_eq!(tb.emoji, "❤️");
        assert_eq!(tb.action, TapbackAction::Add);
        assert_eq!(tb.source, ReactionSource::IosTapback);
        assert!(analysis.otp.is_none());
        assert!(analysis.passbook_cards.is_empty());
        assert!(!analysis.has_links);
    }

    #[test]
    fn unified_analysis_extracts_passbook_and_categorizes_bank_alert() {
        let analysis = analyze_incoming_message(
            "m3",
            "c3",
            "VK-HDFCBK",
            "Rs. 2,150.00 debited from A/c XX9900 at AMAZON on 25-12-2026. Avl Bal: Rs. 18,400.00.",
            1_766_600_000_000,
            false,
            None,
            24,
        );
        assert_eq!(analysis.category, InboxCategory::Transactions);
        assert_eq!(analysis.passbook_cards.len(), 1);
        assert_eq!(analysis.passbook_cards[0].kind, PassbookKind::BankTransaction);
        assert!(analysis.otp.is_none());
        assert!(!analysis.has_links);
    }

    #[test]
    fn extracts_multiple_urls_cleanly() {
        let urls = extract_urls("Track at https://ups.com/track?id=123, or visit www.example.com/help!");
        assert_eq!(
            urls,
            vec!["https://ups.com/track?id=123", "www.example.com/help"]
        );
    }
}
