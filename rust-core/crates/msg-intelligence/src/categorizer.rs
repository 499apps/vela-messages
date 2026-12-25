use msg_domain::{normalize_address, InboxCategory, PassbookKind};
use regex::Regex;
use serde::{Deserialize, Serialize};
use std::sync::OnceLock;

/// Input context for deterministic on-device inbox categorization.
#[derive(Debug, Clone, Copy)]
pub struct CategoryContext<'a> {
    pub sender: &'a str,
    pub body: &'a str,
    pub is_known_contact: bool,
    pub manual_override: Option<InboxCategory>,
    pub has_otp: bool,
    pub passbook_kind: Option<PassbookKind>,
}

/// Categorization outcome with human-readable reasoning.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CategoryDecision {
    pub category: InboxCategory,
    pub reason: String,
    pub score: u32,
}

struct CategorizerPatterns {
    transactions_strong: Regex,
    transactions_medium: Regex,
    promotions_strong: Regex,
    promotions_medium: Regex,
    updates_strong: Regex,
    updates_medium: Regex,
    otp_keywords: Regex,
}

fn patterns() -> &'static CategorizerPatterns {
    static PATTERNS: OnceLock<CategorizerPatterns> = OnceLock::new();
    PATTERNS.get_or_init(|| CategorizerPatterns {
        transactions_strong: Regex::new(
            r"(?i)\b(?:debited|credited|avl\.?\s*bal|available\s+balance|withdrawn|deposited|payment\s+(?:of|received|due|successful)|bill\s+(?:due|generated|paid)|amount\s+due|total\s+due|minimum\s+due|statement\s+ready|upi|neft|imps|rtgs|card\s+ending|a/c\s*(?:no\.?)?\s*[x*]*\d{4}|account\s+ending|charged\s+[$€£₹]|spent\s+[$€£₹]|refund\s+of|emi\s+due)\b",
        )
        .unwrap(),
        transactions_medium: Regex::new(
            r"(?i)\b(?:bank|transaction|txn|invoice|receipt|bill|balance|salary|payroll|transfer|wire|cheque|check\s+deposited|auto[\s-]?pay|credit\s+card|debit\s+card)\b",
        )
        .unwrap(),
        promotions_strong: Regex::new(
            r"(?i)(?:\b\d{1,2}%\s*off\b|\bflash\s+sale\b|\blimited[\s-]time\s+offer\b|\bexclusive\s+(?:offer|deal)\b|\bspecial\s+offer\b|\bpromo\s+code\b|\bcoupon\s+code\b|\buse\s+code\b|\bbogo\b|\bbuy\s+1\s+get\s+1\b|\bfree\s+shipping\b|\bshop\s+now\b|\bbuy\s+now\b|\bclaim\s+your\b|\breply\s+stop\b|\btext\s+stop\b|\bunsubscribe\b|\bopt\s*out\b|\bclearance\s+sale\b|\bdeal\s+ends\b|\bblack\s+friday\b|\bcyber\s+monday\b|\bsave\s+[$€£₹]\d+)",
        )
        .unwrap(),
        promotions_medium: Regex::new(
            r"(?i)\b(?:sale|discount|offer|deal|coupon|voucher|cashback|rewards?|bonus|points|free\s+gift|hurry|ends\s+tonight|don't\s+miss|t&c\s+apply|pre[\s-]?approved|subscribe|upgrade\s+now|win\s+a)\b",
        )
        .unwrap(),
        updates_strong: Regex::new(
            r"(?i)\b(?:out\s+for\s+delivery|has\s+been\s+delivered|package\s+delivered|tracking\s*(?:id|no|number|#)|awb|in\s+transit|order\s+(?:confirmed|shipped|dispatched|delivered|ready)|flight\s+[A-Z]{2}\d+|pnr|boarding\s+pass|appointment\s+(?:reminder|confirmed|scheduled)|service\s+update|scheduled\s+maintenance|outage|privacy\s+policy|terms\s+of\s+service|shipment|ready\s+for\s+pickup|delivery\s+attempted)\b",
        )
        .unwrap(),
        updates_medium: Regex::new(
            r"(?i)\b(?:shipped|dispatched|delivered|package|parcel|courier|delivery|flight|train|bus|boarding|gate|appointment|appt|reminder|newsletter|digest|notification|ticket|update|alert|notice|confirmation|itinerary|booking)\b",
        )
        .unwrap(),
        otp_keywords: Regex::new(
            r"(?i)\b(?:otp|one[\s-]?time\s+(?:password|passcode|pin|code)|verification\s+code|security\s+code|2fa\s+code|login\s+code|passcode)\b",
        )
        .unwrap(),
    })
}

fn is_commercial_sender(sender: &str) -> bool {
    let norm = normalize_address(sender);
    if norm.is_empty() {
        return false;
    }
    // Alphanumeric sender IDs (e.g. "VK-HDFCBK", "AMAZON", "PAYPAL")
    if norm.chars().any(|c| c.is_ascii_alphabetic()) {
        return true;
    }
    // SMS shortcodes (3..=7 digits, no '+')
    let digits_only = norm.chars().all(|c| c.is_ascii_digit());
    digits_only && (3..=7).contains(&norm.len())
}

fn count_matches(re: &Regex, text: &str) -> u32 {
    re.find_iter(text).count() as u32
}

/// Categorizes an incoming message using deterministic priority rules and weighted local scoring.
pub fn categorize_with_reason(ctx: &CategoryContext<'_>) -> CategoryDecision {
    // 1. User manual override always wins.
    if let Some(manual) = ctx.manual_override {
        return CategoryDecision {
            category: manual,
            reason: "manual user override".to_string(),
            score: 100,
        };
    }

    // 2. Explicit OTP always routes to Otp (even for known contacts).
    if ctx.has_otp {
        return CategoryDecision {
            category: InboxCategory::Otp,
            reason: "detected one-time passcode".to_string(),
            score: 100,
        };
    }

    // 3. Known contacts stay in Personal (unless explicit OTP above).
    if ctx.is_known_contact {
        return CategoryDecision {
            category: InboxCategory::Personal,
            reason: "known contact".to_string(),
            score: 90,
        };
    }

    let p = patterns();
    let body = ctx.body;
    let commercial_sender = is_commercial_sender(ctx.sender);

    let mut tx_score: u32 = 0;
    let mut promo_score: u32 = 0;
    let mut update_score: u32 = 0;

    // Passbook structured extraction gives strong deterministic signals.
    if let Some(kind) = ctx.passbook_kind {
        match kind {
            PassbookKind::BankTransaction | PassbookKind::BillDue => tx_score += 60,
            PassbookKind::PackageDelivery
            | PassbookKind::TravelBooking
            | PassbookKind::Appointment => update_score += 60,
        }
    }

    tx_score += count_matches(&p.transactions_strong, body) * 35;
    tx_score += count_matches(&p.transactions_medium, body) * 12;

    promo_score += count_matches(&p.promotions_strong, body) * 35;
    promo_score += count_matches(&p.promotions_medium, body) * 12;

    update_score += count_matches(&p.updates_strong, body) * 35;
    update_score += count_matches(&p.updates_medium, body) * 12;

    // Mild boost from commercial alphanumeric/shortcode senders when content already has a category signal.
    if commercial_sender {
        if tx_score > 0 {
            tx_score += 10;
        }
        if promo_score > 0 {
            promo_score += 10;
        }
        if update_score > 0 {
            update_score += 10;
        }
    }

    // Weak OTP cue without extracted code gets routed to Updates rather than Personal.
    if tx_score == 0 && promo_score == 0 && update_score == 0 && p.otp_keywords.is_match(body) && commercial_sender {
        return CategoryDecision {
            category: InboxCategory::Updates,
            reason: "commercial security notice".to_string(),
            score: 30,
        };
    }

    let best = [
        (InboxCategory::Transactions, tx_score, "banking/billing signals"),
        (InboxCategory::Promotions, promo_score, "promotional/offer signals"),
        (InboxCategory::Updates, update_score, "delivery/travel/update signals"),
    ]
    .into_iter()
    .max_by_key(|&(_, score, _)| score)
    .unwrap();

    const MIN_CATEGORY_SCORE: u32 = 25;
    if best.1 >= MIN_CATEGORY_SCORE {
        CategoryDecision {
            category: best.0,
            reason: best.2.to_string(),
            score: best.1,
        }
    } else {
        CategoryDecision {
            category: InboxCategory::Personal,
            reason: "default personal conversation".to_string(),
            score: 0,
        }
    }
}

/// Returns just the assigned `InboxCategory` for an incoming message.
pub fn categorize_message(ctx: &CategoryContext<'_>) -> InboxCategory {
    categorize_with_reason(ctx).category
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn manual_override_always_wins() {
        let cat = categorize_message(&CategoryContext {
            sender: "GOOGLE",
            body: "G-123456 is your Google verification code",
            is_known_contact: false,
            manual_override: Some(InboxCategory::Personal),
            has_otp: true,
            passbook_kind: None,
        });
        assert_eq!(cat, InboxCategory::Personal);
    }

    #[test]
    fn known_contact_stays_personal_except_explicit_otp() {
        let normal = categorize_message(&CategoryContext {
            sender: "+14155550199",
            body: "Hey, huge sale at Target! 50% off jackets, want to go?",
            is_known_contact: true,
            manual_override: None,
            has_otp: false,
            passbook_kind: None,
        });
        assert_eq!(normal, InboxCategory::Personal);

        let otp = categorize_message(&CategoryContext {
            sender: "+14155550199",
            body: "Your verification code is 482910",
            is_known_contact: true,
            manual_override: None,
            has_otp: true,
            passbook_kind: None,
        });
        assert_eq!(otp, InboxCategory::Otp);
    }

    #[test]
    fn classifies_transactions_promotions_updates_and_personal() {
        assert_eq!(
            categorize_message(&CategoryContext {
                sender: "VK-HDFCBK",
                body: "INR 1,200 debited from A/c XX1234. Avl Bal: INR 15,000.",
                is_known_contact: false,
                manual_override: None,
                has_otp: false,
                passbook_kind: Some(PassbookKind::BankTransaction),
            }),
            InboxCategory::Transactions
        );

        assert_eq!(
            categorize_message(&CategoryContext {
                sender: "55412",
                body: "Flash sale! Get 40% off all shoes today only. Use code RUN40. Reply STOP to opt out.",
                is_known_contact: false,
                manual_override: None,
                has_otp: false,
                passbook_kind: None,
            }),
            InboxCategory::Promotions
        );

        assert_eq!(
            categorize_message(&CategoryContext {
                sender: "UPS",
                body: "Your package is out for delivery today.",
                is_known_contact: false,
                manual_override: None,
                has_otp: false,
                passbook_kind: Some(PassbookKind::PackageDelivery),
            }),
            InboxCategory::Updates
        );

        assert_eq!(
            categorize_message(&CategoryContext {
                sender: "+14155550100",
                body: "Are we still grabbing coffee at 3?",
                is_known_contact: false,
                manual_override: None,
                has_otp: false,
                passbook_kind: None,
            }),
            InboxCategory::Personal
        );
    }
}
