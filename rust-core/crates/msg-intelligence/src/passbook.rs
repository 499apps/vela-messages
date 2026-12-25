use chrono::{DateTime, Datelike, NaiveDate, NaiveTime, TimeZone, Utc};
use msg_domain::{
    MonthlySpendSummary, PassbookCard, PassbookKind, PassbookPayload, TransactionDirection,
};
use regex::Regex;
use std::collections::BTreeMap;
use std::sync::OnceLock;
use uuid::Uuid;

use crate::otp::looks_like_otp_message;

struct PassbookPatterns {
    currency_amount_prefix: Regex,
    currency_amount_suffix: Regex,
    debit_cue: Regex,
    credit_cue: Regex,
    account_last4: Regex,
    balance_after: Regex,
    merchant: Regex,
    bill_keyword: Regex,
    bill_due_cue: Regex,
    bill_paid_cue: Regex,
    bill_due_date: Regex,
    bill_provider_your: Regex,
    bill_provider_leading: Regex,
    courier_ups_tracking: Regex,
    tracking_code: Regex,
    awb_code: Regex,
    delivery_cue: Regex,
    delivery_eta: Regex,
    travel_flight: Regex,
    travel_train: Regex,
    travel_bus: Regex,
    pnr_ref: Regex,
    route_from_to: Regex,
    route_iata: Regex,
    departure_text: Regex,
    appt_cue: Regex,
    appt_venue: Regex,
    appt_when: Regex,
    iso_date: Regex,
    month_day_year: Regex,
    day_month_year: Regex,
    slash_date: Regex,
    time_12h: Regex,
    time_24h: Regex,
    promo_bank_guard: Regex,
}

fn patterns() -> &'static PassbookPatterns {
    static PATTERNS: OnceLock<PassbookPatterns> = OnceLock::new();
    PATTERNS.get_or_init(|| PassbookPatterns {
        currency_amount_prefix: Regex::new(
            r"(?i)(US\$|C\$|A\$|S\$|[\$€£₹¥]|USD|INR|EUR|GBP|CAD|AUD|SGD|AED|JPY|Rs\.?|Re\.?)\s*(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)",
        )
        .unwrap(),
        currency_amount_suffix: Regex::new(
            r"(?i)\b(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)\s*(USD|INR|EUR|GBP|CAD|AUD|SGD|AED|JPY)\b",
        )
        .unwrap(),
        debit_cue: Regex::new(
            r"(?i)\b(?:debited|spent|charged|withdrawn|deducted|purchased?|purchase\s+of|payment\s+of|paid|sent|auto[\s-]?debited|pos\s+txn)\b",
        )
        .unwrap(),
        credit_cue: Regex::new(
            r"(?i)\b(?:credited|received|deposited|refund(?:ed)?|cashback\s+credited|reversal|reversed)\b",
        )
        .unwrap(),
        account_last4: Regex::new(
            r"(?i)(?:ending\s+(?:in\s+)?|a/c\.?\s*(?:no\.?\s*)?[x*]*|acct\.?\s*(?:no\.?\s*)?[x*]*|account\.?\s*(?:no\.?\s*)?[x*]*|card\.?\s*(?:no\.?\s*)?[x*]*|[x*]{2,})(\d{4})\b",
        )
        .unwrap(),
        balance_after: Regex::new(
            r"(?i)\b(?:avl\.?\s*bal(?:ance)?|avail(?:able)?\.?\s*bal(?:ance)?|bal(?:ance)?(?:\s+after)?)\b[:\s-]*(?:is\s*)?(US\$|C\$|A\$|S\$|[\$€£₹¥]|USD|INR|EUR|GBP|CAD|AUD|SGD|AED|JPY|Rs\.?|Re\.?)?\s*(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)",
        )
        .unwrap(),
        merchant: Regex::new(
            r"(?i)\b(?:at|to|from|merchant[:\s]+)\s+([A-Z0-9][A-Za-z0-9&.'\-\s]{1,36}?)(?:\s+(?:on|via|using|with|for|into|avl\.?|avail(?:able)?|bal(?:ance)?|ref\.?|upi|card|a/c|acct|if\s+not|not\s+you|dated|tx[n]?)\b|[.,;\n]|$)",
        )
        .unwrap(),
        bill_keyword: Regex::new(
            r"(?i)\b(?:bill|invoice|statement|electricity|water\s+bill|gas\s+bill|broadband|internet\s+bill|mobile\s+bill|postpaid|utility|emi|insurance\s+premium|premium|amount\s+due|total\s+due|minimum\s+due|min\.?\s+due)\b",
        )
        .unwrap(),
        bill_due_cue: Regex::new(
            r"(?i)\b(?:is\s+due|due\s+(?:on|by|date)|pay\s+(?:by|before)|overdue|unpaid|bill\s+generated|statement\s+(?:is\s+)?ready|amount\s+due|total\s+due|minimum\s+due)\b",
        )
        .unwrap(),
        bill_paid_cue: Regex::new(
            r"(?i)\b(?:bill\s+paid|thank\s+you\s+for\s+(?:your\s+)?payment|payment\s+(?:received|successful|confirmed)|no\s+payment\s+due|marked\s+as\s+paid|settled|cleared)\b",
        )
        .unwrap(),
        bill_due_date: Regex::new(
            r"(?i)\b(?:due\s+(?:on|by|date)[:\s]*|pay\s+(?:by|before)[:\s]*|before\s+)([A-Za-z0-9,/\- ]{3,28}?)(?:[.;\n]|\s+(?:to\s+avoid|please|ignore|thank|auto[\s-]?pay|or\s+log|visit|click)|$)",
        )
        .unwrap(),
        bill_provider_your: Regex::new(
            r"\b(?i:your)\s+([A-Z][A-Za-z0-9&.'\-]*(?:\s+[A-Z][A-Za-z0-9&.'\-]*)?)\s+(?i:(?:electricity|water|gas|broadband|internet|mobile|postpaid|phone|utility|credit\s+card|home|auto|health)\s+)?(?i:bill|invoice|statement|emi|policy|premium)\b",
        )
        .unwrap(),
        bill_provider_leading: Regex::new(r"^([A-Za-z][A-Za-z0-9&.\- ]{1,24}):\s").unwrap(),
        courier_ups_tracking: Regex::new(r"\b(1Z[0-9A-Z]{16})\b").unwrap(),
        tracking_code: Regex::new(
            r"(?i)\btracking\s*(?:id|no\.?|number|code|#)?[:\s#-]*([A-Z0-9][A-Z0-9-]{7,25})\b",
        )
        .unwrap(),
        awb_code: Regex::new(
            r"(?i)\b(?:awb|waybill)\s*(?:no\.?|number|#)?[:\s#-]*([A-Z0-9][A-Z0-9-]{7,20})\b",
        )
        .unwrap(),
        delivery_cue: Regex::new(
            r"(?i)\b(?:package|parcel|shipment|consignment|courier|delivery|delivered|out\s+for\s+delivery|in\s+transit|shipped|dispatched|ready\s+for\s+pickup|delivery\s+attempted|tracking\s*(?:id|no|number|#)|awb|waybill)\b",
        )
        .unwrap(),
        delivery_eta: Regex::new(
            r"(?i)\b(?:expected(?:\s+delivery)?(?:\s+on|\s+by)?|estimated\s+delivery(?:\s+on|\s+by)?|arriving|eta|deliver(?:y)?\s+by|scheduled\s+for)[:\s]+([A-Za-z0-9,:/\- ]{3,32}?)(?:[.;\n]|\s+(?:track|view|manage|at\s+http|please)|$)",
        )
        .unwrap(),
        travel_flight: Regex::new(r"(?i)\b(?:flight|airline|boarding\s+pass|boarding\s+at|gate\s+[A-Z0-9]+|indigo|air\s+india|emirates|lufthansa|delta|united|american\s+airlines|southwest|british\s+airways|ryanair|vistara|spicejet|qatar\s+airways)\b").unwrap(),
        travel_train: Regex::new(r"(?i)\b(?:train|rail|amtrak|irctc|eurostar|coach\s+[A-Z0-9]+|berth|platform\s+\d+|express\s+#?\d+)\b").unwrap(),
        travel_bus: Regex::new(r"(?i)\b(?:bus|greyhound|flixbus|megabus|redbus|sleeper\s+bus)\b").unwrap(),
        pnr_ref: Regex::new(
            r"(?i)\b(?:pnr|confirmation\s*(?:code|no\.?|number|#)?|booking\s*(?:ref|id|code|no\.?|number|#)|record\s+locator|ref(?:erence)?\s*(?:code|no\.?|#))[:\s#-]*([A-Z0-9]{5,12})\b",
        )
        .unwrap(),
        route_from_to: Regex::new(
            r"(?i)\bfrom\s+([A-Za-z][A-Za-z\s]{1,22}?)\s+to\s+([A-Za-z][A-Za-z\s]{1,22}?)(?:\s+(?:on|at|dep(?:art(?:s|ing|ure)?)?|is|has|for|scheduled|via)|[.,;\n]|$)",
        )
        .unwrap(),
        route_iata: Regex::new(
            r"\b(?:([A-Z]{2,5})\s*(?:->|→)\s*([A-Z]{2,5})|([A-Z]{3})\s*(?:–|-)\s*([A-Z]{3}))\b",
        )
        .unwrap(),
        departure_text: Regex::new(
            r"(?i)\b(?:dep(?:art(?:s|ing|ure)?)?(?:\s+time|\s+on|\s+at)?|boarding(?:\s+at)?)[:\s]+([A-Za-z0-9,:/\- ]{3,32}?)(?:[.;\n]|\s+(?:gate|seat|coach|pnr|terminal|please|have\s+a)|$)",
        )
        .unwrap(),
        appt_cue: Regex::new(
            r"(?i)\b(?:appointment|appt\.?|dental|dentist|clinic|doctor|dr\.\s+[A-Z]|check-?up|consultation|service\s+appointment|oil\s+change|salon\s+booking|therapy\s+session)\b",
        )
        .unwrap(),
        appt_venue: Regex::new(
            r"(?i)\b(?:location|venue|address|clinic)[:\s]+([A-Za-z0-9&.'\-,\s]{3,48}?)(?:[.;\n]|\s+(?:on|please|to\s+reschedule|call)|$)",
        )
        .unwrap(),
        appt_when: Regex::new(
            r"(?i)\b(?:on|for|scheduled\s+for)\s+((?:mon|tue|wed|thu|fri|sat|sun)[a-z]*,?\s+)?([A-Za-z]{3,9}\s+\d{1,2}(?:,?\s+\d{4})?|\d{4}-\d{2}-\d{2}|\d{1,2}/\d{1,2}(?:/\d{2,4})?|tomorrow|today)(?:\s+at\s+\d{1,2}:\d{2}(?:\s*[ap]\.?m\.?)?)?",
        )
        .unwrap(),
        iso_date: Regex::new(r"\b(\d{4})-(\d{2})-(\d{2})\b").unwrap(),
        month_day_year: Regex::new(
            r"(?i)\b(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(\d{4})\b",
        )
        .unwrap(),
        day_month_year: Regex::new(
            r"(?i)\b(\d{1,2})(?:st|nd|rd|th)?\s+(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?,?\s+(\d{4})\b",
        )
        .unwrap(),
        slash_date: Regex::new(r"\b(\d{1,2})/(\d{1,2})/(\d{4})\b").unwrap(),
        time_12h: Regex::new(r"(?i)\b(\d{1,2}):(\d{2})\s*([ap])\.?m\.?\b").unwrap(),
        time_24h: Regex::new(r"\b([01]?\d|2[0-3]):([0-5]\d)\b").unwrap(),
        promo_bank_guard: Regex::new(
            r"(?i)\b(?:get\s+.{0,15}cashback|earn\s+\d+%?\s*cashback|save\s+[$€£₹]|up\s+to\s+\d+%\s*off|on\s+orders\s+above|use\s+code|promo\s+code|limited\s+time\s+offer)\b",
        )
        .unwrap(),
    })
}

const KNOWN_COURIERS: &[(&str, &str)] = &[
    ("ups", "UPS"),
    ("fedex", "FedEx"),
    ("usps", "USPS"),
    ("dhl", "DHL"),
    ("amazon", "Amazon"),
    ("bluedart", "BlueDart"),
    ("blue dart", "BlueDart"),
    ("delhivery", "Delhivery"),
    ("dtdc", "DTDC"),
    ("ekart", "Ekart"),
    ("royal mail", "Royal Mail"),
    ("dpd", "DPD"),
    ("evri", "Evri"),
    ("hermes", "Hermes"),
    ("canada post", "Canada Post"),
    ("australia post", "Australia Post"),
    ("ontrac", "OnTrac"),
    ("lasership", "LaserShip"),
    ("purolator", "Purolator"),
    ("india post", "India Post"),
    ("ecom express", "Ecom Express"),
    ("xpressbees", "XpressBees"),
    ("tnt", "TNT"),
    ("gls", "GLS"),
];

pub fn normalize_currency(raw: &str) -> String {
    match raw.trim().to_ascii_uppercase().as_str() {
        "$" | "US$" | "USD" => "USD".to_string(),
        "₹" | "INR" | "RS" | "RS." | "RE" | "RE." => "INR".to_string(),
        "€" | "EUR" => "EUR".to_string(),
        "£" | "GBP" => "GBP".to_string(),
        "C$" | "CAD" => "CAD".to_string(),
        "A$" | "AUD" => "AUD".to_string(),
        "S$" | "SGD" => "SGD".to_string(),
        "¥" | "JPY" => "JPY".to_string(),
        "AED" => "AED".to_string(),
        other => other.to_string(),
    }
}

fn parse_amount(raw: &str) -> Option<f64> {
    let cleaned = raw.replace(',', "");
    let val: f64 = cleaned.parse().ok()?;
    if val.is_finite() && val > 0.0 {
        Some((val * 100.0).round() / 100.0)
    } else {
        None
    }
}

fn extract_first_money(text: &str) -> Option<(String, f64)> {
    let p = patterns();
    let pref = p.currency_amount_prefix.captures(text).and_then(|c| {
        let cur = normalize_currency(c.get(1)?.as_str());
        let amt = parse_amount(c.get(2)?.as_str())?;
        Some((c.get(0)?.start(), cur, amt))
    });
    let suff = p.currency_amount_suffix.captures(text).and_then(|c| {
        let amt = parse_amount(c.get(1)?.as_str())?;
        let cur = normalize_currency(c.get(2)?.as_str());
        Some((c.get(0)?.start(), cur, amt))
    });
    match (pref, suff) {
        (Some((i1, c1, a1)), Some((i2, c2, a2))) => {
            if i1 <= i2 {
                Some((c1, a1))
            } else {
                Some((c2, a2))
            }
        }
        (Some((_, c, a)), None) | (None, Some((_, c, a))) => Some((c, a)),
        (None, None) => None,
    }
}

fn month_from_name(name: &str) -> Option<u32> {
    match name.to_ascii_lowercase().get(..3)? {
        "jan" => Some(1),
        "feb" => Some(2),
        "mar" => Some(3),
        "apr" => Some(4),
        "may" => Some(5),
        "jun" => Some(6),
        "jul" => Some(7),
        "aug" => Some(8),
        "sep" => Some(9),
        "oct" => Some(10),
        "nov" => Some(11),
        "dec" => Some(12),
        _ => None,
    }
}

fn parse_optional_time(text: &str) -> NaiveTime {
    let p = patterns();
    if let Some(c) = p.time_12h.captures(text) {
        if let (Ok(mut h), Ok(m)) = (c[1].parse::<u32>(), c[2].parse::<u32>()) {
            let is_pm = c[3].eq_ignore_ascii_case("p");
            if is_pm && h < 12 {
                h += 12;
            } else if !is_pm && h == 12 {
                h = 0;
            }
            if let Some(t) = NaiveTime::from_hms_opt(h, m, 0) {
                return t;
            }
        }
    }
    if let Some(c) = p.time_24h.captures(text) {
        if let (Ok(h), Ok(m)) = (c[1].parse::<u32>(), c[2].parse::<u32>()) {
            if let Some(t) = NaiveTime::from_hms_opt(h, m, 0) {
                return t;
            }
        }
    }
    NaiveTime::from_hms_opt(9, 0, 0).unwrap()
}

fn parse_datetime_ms(text: &str) -> Option<i64> {
    let p = patterns();
    let date = if let Some(c) = p.iso_date.captures(text) {
        NaiveDate::from_ymd_opt(c[1].parse().ok()?, c[2].parse().ok()?, c[3].parse().ok()?)?
    } else if let Some(c) = p.month_day_year.captures(text) {
        NaiveDate::from_ymd_opt(
            c[3].parse().ok()?,
            month_from_name(&c[1])?,
            c[2].parse().ok()?,
        )?
    } else if let Some(c) = p.day_month_year.captures(text) {
        NaiveDate::from_ymd_opt(
            c[3].parse().ok()?,
            month_from_name(&c[2])?,
            c[1].parse().ok()?,
        )?
    } else if let Some(c) = p.slash_date.captures(text) {
        let a: u32 = c[1].parse().ok()?;
        let b: u32 = c[2].parse().ok()?;
        let y: i32 = c[3].parse().ok()?;
        // Disambiguate MM/DD vs DD/MM
        if a > 12 {
            NaiveDate::from_ymd_opt(y, b, a)?
        } else {
            NaiveDate::from_ymd_opt(y, a, b)?
        }
    } else {
        return None;
    };
    let time = parse_optional_time(text);
    Some(Utc.from_utc_datetime(&date.and_time(time)).timestamp_millis())
}

fn parse_bank_transaction(
    message_id: &str,
    conversation_id: &str,
    sender: &str,
    body: &str,
    occurred_at_ms: i64,
) -> Option<PassbookCard> {
    let p = patterns();
    // Skip OTP prompts and marketing cashback promos.
    if looks_like_otp_message(body) || p.promo_bank_guard.is_match(body) {
        return None;
    }

    // If it's clearly an unpaid bill due reminder (not a completed payment), let BillDue handle it.
    let has_debit = p.debit_cue.is_match(body);
    let has_credit = p.credit_cue.is_match(body);
    if p.bill_due_cue.is_match(body) && !p.bill_paid_cue.is_match(body) && !has_credit {
        let lower = body.to_ascii_lowercase();
        if !lower.contains("debited") && !lower.contains("charged") && !lower.contains("withdrawn") {
            return None;
        }
    }

    if !has_debit && !has_credit {
        return None;
    }

    let (currency, amount) = extract_first_money(body)?;

    // Choose direction: whichever cue matches (prefer explicit credit/debit verbs if both appear).
    let direction = if has_debit && has_credit {
        let d_pos = p.debit_cue.find(body).map(|m| m.start()).unwrap_or(usize::MAX);
        let c_pos = p.credit_cue.find(body).map(|m| m.start()).unwrap_or(usize::MAX);
        if c_pos < d_pos {
            TransactionDirection::Credit
        } else {
            TransactionDirection::Debit
        }
    } else if has_credit {
        TransactionDirection::Credit
    } else {
        TransactionDirection::Debit
    };

    let account_last4 = p
        .account_last4
        .captures(body)
        .and_then(|c| c.get(1).map(|m| m.as_str().to_string()));

    let balance_after = p.balance_after.captures(body).and_then(|c| {
        let amt = parse_amount(c.get(2)?.as_str())?;
        // Ensure we didn't capture the same token as the transaction amount? Fine if it followed "bal"/"balance".
        Some(amt)
    });

    // Exclude balance portion from merchant regex so "at Rs. 5000" isn't grabbed.
    let merchant = p.merchant.captures(body).and_then(|c| {
        let m = c.get(1)?.as_str().trim();
        let lower = m.to_ascii_lowercase();
        if m.len() < 2
            || lower.starts_with("your ")
            || lower.starts_with("rs")
            || lower.starts_with("inr")
            || lower.starts_with("usd")
            || lower.contains("balance")
            || m.chars().all(|ch| ch.is_ascii_digit() || ch == '.' || ch == ',')
        {
            return None;
        }
        Some(m.to_string())
    });

    let dir_label = match direction {
        TransactionDirection::Debit => "Spent",
        TransactionDirection::Credit => "Received",
    };
    let title = format!("{dir_label} {currency} {amount:.2}");
    let subtitle = match (&merchant, &account_last4) {
        (Some(m), Some(last4)) => format!("{m} • •••• {last4}"),
        (Some(m), None) => m.clone(),
        (None, Some(last4)) => format!("Account •••• {last4}"),
        (None, None) => sender.trim().to_string(),
    };

    Some(PassbookCard {
        id: Uuid::new_v4().to_string(),
        message_id: message_id.to_string(),
        conversation_id: conversation_id.to_string(),
        kind: PassbookKind::BankTransaction,
        title,
        subtitle,
        payload: PassbookPayload::BankTransaction {
            direction,
            currency,
            amount,
            merchant,
            account_last4,
            balance_after,
        },
        occurred_at_ms,
        is_dismissed: false,
    })
}

fn parse_bill_due(
    message_id: &str,
    conversation_id: &str,
    sender: &str,
    body: &str,
    occurred_at_ms: i64,
) -> Option<PassbookCard> {
    let p = patterns();
    if looks_like_otp_message(body) {
        return None;
    }
    if !p.bill_keyword.is_match(body) {
        return None;
    }
    let is_paid = p.bill_paid_cue.is_match(body);
    let has_due = p.bill_due_cue.is_match(body);
    if !has_due && !is_paid {
        return None;
    }

    let provider = p
        .bill_provider_your
        .captures(body)
        .and_then(|c| c.get(1).map(|m| m.as_str().trim().to_string()))
        .or_else(|| {
            p.bill_provider_leading
                .captures(body.trim())
                .and_then(|c| c.get(1).map(|m| m.as_str().trim().to_string()))
        })
        .unwrap_or_else(|| {
            let s = sender.trim();
            if s.is_empty() {
                "Utility Provider".to_string()
            } else {
                s.to_string()
            }
        });

    let money = extract_first_money(body);
    let (currency, amount) = match money {
        Some((c, a)) => (Some(c), Some(a)),
        None => (None, None),
    };

    let due_date_text = if is_paid {
        "Paid".to_string()
    } else {
        p.bill_due_date
            .captures(body)
            .and_then(|c| c.get(1).map(|m| m.as_str().trim().trim_end_matches(',').to_string()))
            .unwrap_or_else(|| "Due soon".to_string())
    };
    let due_at_ms = if is_paid {
        None
    } else {
        parse_datetime_ms(&due_date_text).or_else(|| parse_datetime_ms(body))
    };

    let title = format!("{provider} Bill");
    let subtitle = match (&currency, amount, is_paid) {
        (Some(c), Some(a), true) => format!("Paid {c} {a:.2}"),
        (Some(c), Some(a), false) => format!("{c} {a:.2} • Due {due_date_text}"),
        (_, _, true) => "Paid".to_string(),
        _ => format!("Due {due_date_text}"),
    };

    Some(PassbookCard {
        id: Uuid::new_v4().to_string(),
        message_id: message_id.to_string(),
        conversation_id: conversation_id.to_string(),
        kind: PassbookKind::BillDue,
        title,
        subtitle,
        payload: PassbookPayload::BillDue {
            provider,
            currency,
            amount,
            due_date_text,
            due_at_ms,
            is_paid,
        },
        occurred_at_ms,
        is_dismissed: false,
    })
}

fn detect_courier(sender: &str, body: &str) -> Option<String> {
    let body_lower = body.to_ascii_lowercase();
    let sender_lower = sender.to_ascii_lowercase();
    for &(needle, display) in KNOWN_COURIERS {
        if body_lower.contains(needle) {
            return Some(display.to_string());
        }
    }
    for &(needle, display) in KNOWN_COURIERS {
        if sender_lower.contains(needle) {
            return Some(display.to_string());
        }
    }
    None
}

fn detect_delivery_status(body: &str) -> &'static str {
    let lower = body.to_ascii_lowercase();
    if lower.contains("out for delivery") {
        "Out for delivery"
    } else if lower.contains("delivery attempted") || lower.contains("failed delivery") {
        "Delivery attempted"
    } else if lower.contains("ready for pickup") || lower.contains("ready to pick up") {
        "Ready for pickup"
    } else if lower.contains("delivered") {
        "Delivered"
    } else if lower.contains("delayed") {
        "Delayed"
    } else if lower.contains("in transit") {
        "In transit"
    } else if lower.contains("shipped") {
        "Shipped"
    } else if lower.contains("dispatched") {
        "Dispatched"
    } else {
        "Update"
    }
}

fn parse_package_delivery(
    message_id: &str,
    conversation_id: &str,
    sender: &str,
    body: &str,
    occurred_at_ms: i64,
) -> Option<PassbookCard> {
    let p = patterns();
    if !p.delivery_cue.is_match(body) {
        return None;
    }

    let courier = detect_courier(sender, body);
    let tracking_code = p
        .courier_ups_tracking
        .captures(body)
        .and_then(|c| c.get(1).map(|m| m.as_str().to_string()))
        .or_else(|| {
            p.tracking_code.captures(body).and_then(|c| {
                let code = c.get(1)?.as_str().to_string();
                code.chars().any(|ch| ch.is_ascii_digit()).then_some(code)
            })
        })
        .or_else(|| {
            p.awb_code.captures(body).and_then(|c| {
                let code = c.get(1)?.as_str().to_string();
                code.chars().any(|ch| ch.is_ascii_digit()).then_some(code)
            })
        });

    // Require either a recognized courier, a tracking code, or a very strong status phrase.
    let status = detect_delivery_status(body).to_string();
    if courier.is_none() && tracking_code.is_none() && status == "Update" {
        return None;
    }

    let eta_text = p
        .delivery_eta
        .captures(body)
        .and_then(|c| c.get(1).map(|m| m.as_str().trim().trim_end_matches(',').to_string()));

    let title = match &courier {
        Some(c) => format!("{c} • {status}"),
        None => format!("Package {status}"),
    };
    let subtitle = match (&tracking_code, &eta_text) {
        (Some(code), Some(eta)) => format!("Tracking {code} • ETA {eta}"),
        (Some(code), None) => format!("Tracking {code}"),
        (None, Some(eta)) => format!("ETA {eta}"),
        (None, None) => "Delivery update".to_string(),
    };

    Some(PassbookCard {
        id: Uuid::new_v4().to_string(),
        message_id: message_id.to_string(),
        conversation_id: conversation_id.to_string(),
        kind: PassbookKind::PackageDelivery,
        title,
        subtitle,
        payload: PassbookPayload::PackageDelivery {
            courier,
            tracking_code,
            status,
            eta_text,
        },
        occurred_at_ms,
        is_dismissed: false,
    })
}

fn parse_travel_booking(
    message_id: &str,
    conversation_id: &str,
    _sender: &str,
    body: &str,
    occurred_at_ms: i64,
) -> Option<PassbookCard> {
    let p = patterns();
    let mode = if p.travel_flight.is_match(body) {
        "flight"
    } else if p.travel_train.is_match(body) {
        "train"
    } else if p.travel_bus.is_match(body) {
        "bus"
    } else {
        return None;
    };

    let pnr_or_ref = p.pnr_ref.captures(body).and_then(|c| {
        let code = c.get(1)?.as_str().trim().to_ascii_uppercase();
        if matches!(code.as_str(), "NUMBER" | "CONFIRMED" | "PENDING" | "CANCELLED") {
            return None;
        }
        Some(code)
    });

    let (origin, destination) = if let Some(c) = p.route_from_to.captures(body) {
        (
            Some(c[1].trim().to_string()),
            Some(c[2].trim().to_string()),
        )
    } else if let Some(c) = p.route_iata.captures(body) {
        let o = c.get(1).or_else(|| c.get(3)).unwrap().as_str().to_string();
        let d = c.get(2).or_else(|| c.get(4)).unwrap().as_str().to_string();
        if matches!(o.as_str(), "SMS" | "OTP" | "MSG" | "MON" | "TUE" | "WED" | "THU" | "FRI" | "SAT" | "SUN")
            || matches!(d.as_str(), "SMS" | "OTP" | "MSG" | "MON" | "TUE" | "WED" | "THU" | "FRI" | "SAT" | "SUN")
        {
            (None, None)
        } else {
            (Some(o), Some(d))
        }
    } else {
        (None, None)
    };

    let departure_text = p
        .departure_text
        .captures(body)
        .and_then(|c| c.get(1).map(|m| m.as_str().trim().trim_end_matches(',').to_string()));

    // Require at least one concrete travel detail (PNR, route, or departure time) to avoid casual chatter like "I missed my bus".
    if pnr_or_ref.is_none() && origin.is_none() && departure_text.is_none() {
        return None;
    }

    let departure_at_ms = departure_text
        .as_deref()
        .and_then(parse_datetime_ms)
        .or_else(|| parse_datetime_ms(body));

    let mode_title = match mode {
        "flight" => "Flight",
        "train" => "Train",
        "bus" => "Bus",
        _ => "Travel",
    };
    let title = match (&origin, &destination) {
        (Some(o), Some(d)) => format!("{mode_title}: {o} → {d}"),
        _ => format!("{mode_title} Booking"),
    };
    let subtitle = match (&pnr_or_ref, &departure_text) {
        (Some(pnr), Some(dep)) => format!("PNR {pnr} • Departs {dep}"),
        (Some(pnr), None) => format!("PNR {pnr}"),
        (None, Some(dep)) => format!("Departs {dep}"),
        (None, None) => "Booking confirmed".to_string(),
    };

    Some(PassbookCard {
        id: Uuid::new_v4().to_string(),
        message_id: message_id.to_string(),
        conversation_id: conversation_id.to_string(),
        kind: PassbookKind::TravelBooking,
        title,
        subtitle,
        payload: PassbookPayload::TravelBooking {
            mode: mode.to_string(),
            pnr_or_ref,
            origin,
            destination,
            departure_text,
            departure_at_ms,
        },
        occurred_at_ms,
        is_dismissed: false,
    })
}

fn parse_appointment(
    message_id: &str,
    conversation_id: &str,
    sender: &str,
    body: &str,
    occurred_at_ms: i64,
    has_travel: bool,
) -> Option<PassbookCard> {
    if has_travel || looks_like_otp_message(body) {
        return None;
    }
    let p = patterns();
    if !p.appt_cue.is_match(body) {
        return None;
    }

    let lower = body.to_ascii_lowercase();
    let title = if lower.contains("dental") || lower.contains("dentist") {
        "Dental Appointment".to_string()
    } else if lower.contains("oil change") || lower.contains("service appointment") {
        "Service Appointment".to_string()
    } else if lower.contains("salon") {
        "Salon Appointment".to_string()
    } else if lower.contains("clinic") || lower.contains("doctor") || lower.contains("check-up") || lower.contains("checkup") {
        "Clinic Appointment".to_string()
    } else if lower.contains("therapy") {
        "Therapy Session".to_string()
    } else {
        "Appointment".to_string()
    };

    let venue = p
        .appt_venue
        .captures(body)
        .and_then(|c| c.get(1).map(|m| m.as_str().trim().to_string()))
        .or_else(|| {
            // Try leading "Sender: ..." when it looks like a clinic/business name
            let s = sender.trim();
            if !s.is_empty() && s.chars().any(|ch| ch.is_ascii_alphabetic()) {
                Some(s.to_string())
            } else {
                None
            }
        });

    let when_text = p
        .appt_when
        .captures(body)
        .and_then(|c| c.get(0).map(|m| m.as_str().trim().to_string()))
        .or_else(|| {
            // Fall back to a matching time expression if present.
            p.time_12h
                .find(body)
                .or_else(|| p.time_24h.find(body))
                .map(|m| m.as_str().trim().to_string())
        })?;

    let when_at_ms = parse_datetime_ms(&when_text).or_else(|| parse_datetime_ms(body));

    let subtitle = match &venue {
        Some(v) => format!("{when_text} • {v}"),
        None => when_text.clone(),
    };

    Some(PassbookCard {
        id: Uuid::new_v4().to_string(),
        message_id: message_id.to_string(),
        conversation_id: conversation_id.to_string(),
        kind: PassbookKind::Appointment,
        title: title.clone(),
        subtitle,
        payload: PassbookPayload::Appointment {
            title: match &venue {
                Some(v) if !title.contains(v) => format!("{title} ({v})"),
                _ => title,
            },
            venue,
            when_text,
            when_at_ms,
        },
        occurred_at_ms,
        is_dismissed: false,
    })
}

/// Runs all offline Passbook extractors against an incoming message.
pub fn parse_passbook_cards(
    message_id: &str,
    conversation_id: &str,
    sender: &str,
    body: &str,
    occurred_at_ms: i64,
) -> Vec<PassbookCard> {
    let mut cards = Vec::new();
    let trimmed = body.trim();
    if trimmed.is_empty() {
        return cards;
    }

    if let Some(card) = parse_bill_due(message_id, conversation_id, sender, trimmed, occurred_at_ms) {
        cards.push(card);
    }
    if let Some(card) = parse_bank_transaction(message_id, conversation_id, sender, trimmed, occurred_at_ms) {
        cards.push(card);
    }
    if let Some(card) = parse_package_delivery(message_id, conversation_id, sender, trimmed, occurred_at_ms) {
        cards.push(card);
    }
    let travel = parse_travel_booking(message_id, conversation_id, sender, trimmed, occurred_at_ms);
    let has_travel = travel.is_some();
    if let Some(card) = travel {
        cards.push(card);
    }
    if let Some(card) = parse_appointment(message_id, conversation_id, sender, trimmed, occurred_at_ms, has_travel) {
        cards.push(card);
    }

    cards
}

/// Convenience helper returning the highest-priority extracted `PassbookCard`, if any.
pub fn parse_primary_passbook_card(
    message_id: &str,
    conversation_id: &str,
    sender: &str,
    body: &str,
    occurred_at_ms: i64,
) -> Option<PassbookCard> {
    parse_passbook_cards(message_id, conversation_id, sender, body, occurred_at_ms)
        .into_iter()
        .next()
}

/// Aggregates non-dismissed `BankTransaction` cards for the given UTC calendar `(year, month)`
/// grouped deterministically by currency.
pub fn compute_monthly_spend(cards: &[PassbookCard], year: i32, month: u32) -> Vec<MonthlySpendSummary> {
    let mut buckets: BTreeMap<String, (f64, f64, u32)> = BTreeMap::new();

    for card in cards {
        if card.is_dismissed {
            continue;
        }
        let Some(dt) = DateTime::<Utc>::from_timestamp_millis(card.occurred_at_ms) else {
            continue;
        };
        if dt.year() != year || dt.month() != month {
            continue;
        }
        if let PassbookPayload::BankTransaction {
            direction,
            currency,
            amount,
            ..
        } = &card.payload
        {
            let entry = buckets.entry(currency.clone()).or_insert((0.0, 0.0, 0));
            match direction {
                TransactionDirection::Debit => entry.0 += *amount,
                TransactionDirection::Credit => entry.1 += *amount,
            }
            entry.2 += 1;
        }
    }

    buckets
        .into_iter()
        .map(|(currency, (debit, credit, count))| MonthlySpendSummary {
            year,
            month,
            currency,
            total_debit: (debit * 100.0).round() / 100.0,
            total_credit: (credit * 100.0).round() / 100.0,
            transaction_count: count,
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ts(year: i32, month: u32, day: u32) -> i64 {
        Utc.with_ymd_and_hms(year, month, day, 12, 0, 0)
            .single()
            .unwrap()
            .timestamp_millis()
    }

    #[test]
    fn parses_inr_bank_debit_and_credit_alerts() {
        let debit_cards = parse_passbook_cards(
            "m1",
            "c1",
            "VK-HDFCBK",
            "INR 1,249.50 debited from A/c XX4321 at SWIGGY on 24-12-2026. Avl Bal: INR 45,320.75.",
            ts(2026, 12, 24),
        );
        assert_eq!(debit_cards.len(), 1);
        assert_eq!(debit_cards[0].kind, PassbookKind::BankTransaction);
        match &debit_cards[0].payload {
            PassbookPayload::BankTransaction {
                direction,
                currency,
                amount,
                merchant,
                account_last4,
                balance_after,
            } => {
                assert_eq!(*direction, TransactionDirection::Debit);
                assert_eq!(currency, "INR");
                assert!((amount - 1249.50).abs() < 0.001);
                assert_eq!(merchant.as_deref(), Some("SWIGGY"));
                assert_eq!(account_last4.as_deref(), Some("4321"));
                assert_eq!(*balance_after, Some(45320.75));
            }
            other => panic!("unexpected payload: {other:?}"),
        }

        let credit_cards = parse_passbook_cards(
            "m2",
            "c1",
            "Chase",
            "You received $500.00 from ACME PAYROLL into account ending in 8899. Available Balance: $3,210.00",
            ts(2026, 12, 25),
        );
        assert_eq!(credit_cards.len(), 1);
        match &credit_cards[0].payload {
            PassbookPayload::BankTransaction {
                direction,
                currency,
                amount,
                account_last4,
                balance_after,
                ..
            } => {
                assert_eq!(*direction, TransactionDirection::Credit);
                assert_eq!(currency, "USD");
                assert!((amount - 500.0).abs() < 0.001);
                assert_eq!(account_last4.as_deref(), Some("8899"));
                assert_eq!(*balance_after, Some(3210.0));
            }
            other => panic!("unexpected payload: {other:?}"),
        }
    }

    #[test]
    fn parses_eur_and_gbp_bank_alerts_and_ignores_otp_txns() {
        let eur = parse_primary_passbook_card(
            "m3",
            "c1",
            "N26",
            "Your card ending 1122 was charged €42.80 at CARREFOUR.",
            ts(2026, 12, 20),
        )
        .unwrap();
        match eur.payload {
            PassbookPayload::BankTransaction { currency, amount, .. } => {
                assert_eq!(currency, "EUR");
                assert!((amount - 42.80).abs() < 0.001);
            }
            other => panic!("unexpected: {other:?}"),
        }

        let gbp = parse_primary_passbook_card(
            "m4",
            "c1",
            "Monzo",
            "You spent £18.40 at TESCO METRO.",
            ts(2026, 12, 21),
        )
        .unwrap();
        match gbp.payload {
            PassbookPayload::BankTransaction { currency, amount, .. } => {
                assert_eq!(currency, "GBP");
                assert!((amount - 18.40).abs() < 0.001);
            }
            other => panic!("unexpected: {other:?}"),
        }

        // OTP alert mentioning an amount must NOT create a BankTransaction card.
        let otp_alert = parse_passbook_cards(
            "m5",
            "c1",
            "VK-HDFCBK",
            "739204 is the OTP for transaction of Rs. 2,500 at SWIGGY on HDFC Bank card XX1234.",
            ts(2026, 12, 21),
        );
        assert!(otp_alert.is_empty());
    }

    #[test]
    fn parses_bill_due_unpaid_and_paid() {
        let unpaid = parse_primary_passbook_card(
            "b1",
            "c2",
            "PG&E",
            "Your PG&E electricity bill of $142.35 is due on Dec 31, 2026. Pay before due date to avoid late fees.",
            ts(2026, 12, 18),
        )
        .unwrap();
        assert_eq!(unpaid.kind, PassbookKind::BillDue);
        match unpaid.payload {
            PassbookPayload::BillDue {
                provider,
                currency,
                amount,
                due_date_text,
                is_paid,
                due_at_ms,
            } => {
                assert_eq!(provider, "PG&E");
                assert_eq!(currency.as_deref(), Some("USD"));
                assert_eq!(amount, Some(142.35));
                assert!(due_date_text.contains("Dec 31, 2026"));
                assert!(!is_paid);
                assert!(due_at_ms.is_some());
            }
            other => panic!("unexpected: {other:?}"),
        }

        let paid = parse_primary_passbook_card(
            "b2",
            "c2",
            "Airtel",
            "Airtel: Thank you for your payment of ₹799.00 for your broadband bill.",
            ts(2026, 12, 19),
        )
        .unwrap();
        assert_eq!(paid.kind, PassbookKind::BillDue);
        match paid.payload {
            PassbookPayload::BillDue { is_paid, amount, currency, .. } => {
                assert!(is_paid);
                assert_eq!(currency.as_deref(), Some("INR"));
                assert_eq!(amount, Some(799.0));
            }
            other => panic!("unexpected: {other:?}"),
        }
    }

    #[test]
    fn parses_package_delivery() {
        let ups = parse_primary_passbook_card(
            "d1",
            "c3",
            "UPS",
            "UPS Update: Your package 1Z999AA10123456784 is out for delivery. Expected delivery by 8:00 PM today.",
            ts(2026, 12, 24),
        )
        .unwrap();
        assert_eq!(ups.kind, PassbookKind::PackageDelivery);
        match ups.payload {
            PassbookPayload::PackageDelivery {
                courier,
                tracking_code,
                status,
                eta_text,
            } => {
                assert_eq!(courier.as_deref(), Some("UPS"));
                assert_eq!(tracking_code.as_deref(), Some("1Z999AA10123456784"));
                assert_eq!(status, "Out for delivery");
                assert!(eta_text.is_some());
            }
            other => panic!("unexpected: {other:?}"),
        }

        let bluedart = parse_primary_passbook_card(
            "d2",
            "c3",
            "AD-BLUDRT",
            "Your BlueDart shipment AWB: BD987654321 has been delivered.",
            ts(2026, 12, 24),
        )
        .unwrap();
        match bluedart.payload {
            PassbookPayload::PackageDelivery {
                courier,
                tracking_code,
                status,
                ..
            } => {
                assert_eq!(courier.as_deref(), Some("BlueDart"));
                assert_eq!(tracking_code.as_deref(), Some("BD987654321"));
                assert_eq!(status, "Delivered");
            }
            other => panic!("unexpected: {other:?}"),
        }
    }

    #[test]
    fn parses_travel_bookings() {
        let flight = parse_primary_passbook_card(
            "t1",
            "c4",
            "Delta",
            "Delta Flight DL402 from JFK to SFO is confirmed. PNR: AB12CD. Departs 2026-12-28 08:45.",
            ts(2026, 12, 20),
        )
        .unwrap();
        assert_eq!(flight.kind, PassbookKind::TravelBooking);
        match flight.payload {
            PassbookPayload::TravelBooking {
                mode,
                pnr_or_ref,
                origin,
                destination,
                departure_text,
                departure_at_ms,
            } => {
                assert_eq!(mode, "flight");
                assert_eq!(pnr_or_ref.as_deref(), Some("AB12CD"));
                assert_eq!(origin.as_deref(), Some("JFK"));
                assert_eq!(destination.as_deref(), Some("SFO"));
                assert!(departure_text.is_some());
                assert!(departure_at_ms.is_some());
            }
            other => panic!("unexpected: {other:?}"),
        }

        let train = parse_primary_passbook_card(
            "t2",
            "c4",
            "IRCTC",
            "IRCTC PNR: 4521896321 Train 12951 NDLS -> MMCT Departs 16:55 on 30 Dec 2026.",
            ts(2026, 12, 20),
        )
        .unwrap();
        match train.payload {
            PassbookPayload::TravelBooking {
                mode,
                pnr_or_ref,
                origin,
                destination,
                ..
            } => {
                assert_eq!(mode, "train");
                assert_eq!(pnr_or_ref.as_deref(), Some("4521896321"));
                assert_eq!(origin.as_deref(), Some("NDLS"));
                assert_eq!(destination.as_deref(), Some("MMCT"));
            }
            other => panic!("unexpected: {other:?}"),
        }
    }

    #[test]
    fn parses_appointments() {
        let appt = parse_primary_passbook_card(
            "a1",
            "c5",
            "Bright Smile Dental",
            "Reminder: Your dental appointment is scheduled for Dec 29, 2026 at 10:30 AM. Location: 450 Market St.",
            ts(2026, 12, 24),
        )
        .unwrap();
        assert_eq!(appt.kind, PassbookKind::Appointment);
        match appt.payload {
            PassbookPayload::Appointment {
                title,
                venue,
                when_text,
                when_at_ms,
            } => {
                assert!(title.contains("Dental Appointment"));
                assert_eq!(venue.as_deref(), Some("450 Market St"));
                assert!(when_text.contains("Dec 29, 2026"));
                assert!(when_at_ms.is_some());
            }
            other => panic!("unexpected: {other:?}"),
        }
    }

    #[test]
    fn computes_monthly_spend_grouped_by_currency() {
        let mut dismissed = parse_primary_passbook_card(
            "x",
            "c1",
            "Bank",
            "You spent $999.00 at IGNORED.",
            ts(2026, 12, 10),
        )
        .unwrap();
        dismissed.is_dismissed = true;

        let cards = vec![
            parse_primary_passbook_card("1", "c1", "Bank", "You spent $25.50 at CAFE.", ts(2026, 12, 5)).unwrap(),
            parse_primary_passbook_card("2", "c1", "Bank", "You spent $74.50 at GROCER.", ts(2026, 12, 12)).unwrap(),
            parse_primary_passbook_card("3", "c1", "Bank", "You received $200.00 from REFUND.", ts(2026, 12, 15)).unwrap(),
            parse_primary_passbook_card("4", "c1", "Bank", "INR 500.00 debited at METRO.", ts(2026, 12, 16)).unwrap(),
            // Wrong month: should be excluded
            parse_primary_passbook_card("5", "c1", "Bank", "You spent $50.00 at NOV.", ts(2026, 11, 28)).unwrap(),
            dismissed,
        ];

        let summary = compute_monthly_spend(&cards, 2026, 12);
        assert_eq!(summary.len(), 2);
        assert_eq!(summary[0].currency, "INR");
        assert_eq!(summary[0].total_debit, 500.0);
        assert_eq!(summary[0].total_credit, 0.0);
        assert_eq!(summary[0].transaction_count, 1);

        assert_eq!(summary[1].currency, "USD");
        assert_eq!(summary[1].total_debit, 100.0);
        assert_eq!(summary[1].total_credit, 200.0);
        assert_eq!(summary[1].transaction_count, 3);
    }
}
