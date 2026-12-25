use msg_domain::{SpamPresetPack, SpamRule, SpamRuleKind, SpamTargetField};

fn make_preset(
    id: &str,
    name: &str,
    kind: SpamRuleKind,
    target: SpamTargetField,
    pattern: &str,
    score_weight: u32,
    pack: SpamPresetPack,
) -> SpamRule {
    SpamRule {
        id: id.to_string(),
        name: name.to_string(),
        kind,
        target,
        pattern: pattern.to_string(),
        case_sensitive: false,
        enabled: true,
        score_weight,
        preset_pack: Some(pack),
        created_at_ms: 0,
    }
}

/// Returns curated, high-signal, low-false-positive built-in rules for a preset pack.
pub fn preset_rules(pack: SpamPresetPack) -> Vec<SpamRule> {
    match pack {
        SpamPresetPack::PhishingUrls => vec![
            make_preset(
                "preset:phishing:suspicious_tld_url",
                "Suspicious TLD link",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"https?://[^\s/]+\.(?:xyz|top|click|loan|buzz|gq|tk|ml|cf|ga|zip|mov|work)(?:/|\b)",
                75,
                pack,
            ),
            make_preset(
                "preset:phishing:ip_literal_url",
                "Raw IP-address link",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"https?://\d{1,3}(?:\.\d{1,3}){3}(?::\d+)?(?:/|\b)",
                95,
                pack,
            ),
            make_preset(
                "preset:phishing:url_shortener",
                "Shortened link",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"(?:https?://)?(?:bit\.ly|tinyurl\.com|cutt\.ly|rb\.gy|is\.gd|shorturl\.at|tiny\.cc|rebrand\.ly)/[A-Za-z0-9_-]+",
                45,
                pack,
            ),
            make_preset(
                "preset:phishing:account_suspended_lure",
                "Urgent account suspension lure",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"(?:account|card|wallet|profile)\s+(?:has\s+been\s+|is\s+|will\s+be\s+)?(?:suspended|locked|frozen|restricted|deactivated|closed)",
                65,
                pack,
            ),
            make_preset(
                "preset:phishing:verify_identity_lure",
                "Urgent credential/identity verification lure",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"(?:verify|confirm|update|restore)\s+your\s+(?:account|identity|billing|payment|kyc|pan)\b.{0,80}(?:https?://|www\.|bit\.ly|tinyurl)",
                105,
                pack,
            ),
            make_preset(
                "preset:phishing:delivery_toll_fee_scam",
                "Fake unpaid toll / customs / delivery fee",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"(?:unpaid\s+toll|customs\s+fee|redelivery\s+fee|incomplete\s+address|package\s+held\s+at\s+(?:the\s+)?warehouse|tax\s+refund\s+pending).{0,80}(?:https?://|www\.|bit\.ly|tinyurl)",
                110,
                pack,
            ),
            make_preset(
                "preset:phishing:prize_claim_scam",
                "Fake lottery or prize claim",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"(?:congratulations!?\s+you(?:'ve|\s+have)?\s+won|claim\s+your\s+(?:free\s+)?(?:prize|reward|gift\s+card|iphone|cash))",
                100,
                pack,
            ),
        ],
        SpamPresetPack::PromotionalBulk => vec![
            make_preset(
                "preset:promo:opt_out_footer",
                "Bulk SMS opt-out footer",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"(?:reply|text|txt)\s+stop\s+to\s+(?:unsubscribe|opt[\s-]?out|end|cancel|quit)",
                55,
                pack,
            ),
            make_preset(
                "preset:promo:discount_urgency",
                "Bulk discount / flash-sale hook",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"(?:\b\d{2,3}%\s*off\b|flash\s+sale|limited[\s-]time\s+offer|exclusive\s+deal|buy\s+1\s+get\s+1|\bbogo\b|lowest\s+price\s+guaranteed)",
                50,
                pack,
            ),
            make_preset(
                "preset:promo:coupon_call_to_action",
                "Promo code call to action",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"(?:use\s+(?:promo\s+)?code|coupon\s+code).{0,40}(?:shop\s+now|order\s+now|save\s+[$€£₹\d]|https?://)",
                55,
                pack,
            ),
            make_preset(
                "preset:promo:loan_spam",
                "Unsolicited loan / credit blast",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"(?:pre[\s-]?approved\s+(?:personal\s+)?loan|instant\s+(?:personal\s+)?loan|0%\s+apr\s+(?:credit|financing)|guaranteed\s+loan\s+approval)",
                100,
                pack,
            ),
            make_preset(
                "preset:promo:msg_rates_disclosure",
                "Bulk SMS carrier disclosure",
                SpamRuleKind::Keyword,
                SpamTargetField::Body,
                "msg&data rates may apply",
                35,
                pack,
            ),
            make_preset(
                "preset:promo:tnc_apply",
                "Promotional T&C disclaimer",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"\b(?:t\s*&\s*c\s*apply|terms\s+&\s+conditions\s+apply)\b",
                35,
                pack,
            ),
        ],
        SpamPresetPack::PoliticalSpam => vec![
            make_preset(
                "preset:political:fundraising_ask",
                "Campaign fundraising donation ask",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"(?:rush\s+a\s+donation|chip\s+in\s+\$\d+|contribute\s+(?:\$\d+|today|now)|give\s+before\s+midnight|please\s+donate\s+before)",
                75,
                pack,
            ),
            make_preset(
                "preset:political:donation_match",
                "Donation match urgency tactic",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"(?:\d{2,4}%\s+match|\b[2-9]x\s+(?:match|impact)\b|match(?:ing)?\s+your\s+donation|all\s+gifts\s+matched)",
                70,
                pack,
            ),
            make_preset(
                "preset:political:fec_deadline",
                "Campaign finance deadline",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"(?:fec\s+(?:deadline|filing)|end[\s-]of[\s-](?:quarter|month)\s+deadline|midnight\s+fundraising\s+deadline)",
                85,
                pack,
            ),
            make_preset(
                "preset:political:paid_for_by",
                "Political committee disclaimer",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"\bpaid\s+for\s+by\b",
                65,
                pack,
            ),
            make_preset(
                "preset:political:stop_to_end",
                "Political SMS opt-out tag",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"(?:stop\s+to\s+end|end2end|stop\s+2\s+quit|text\s+stop\s+to\s+stop)",
                40,
                pack,
            ),
            make_preset(
                "preset:political:partisan_slogans",
                "Partisan campaign blast phrasing",
                SpamRuleKind::Regex,
                SpamTargetField::Body,
                r"(?:flip\s+the\s+seat|save\s+america|keep\s+the\s+(?:senate|house)|take\s+back\s+the\s+(?:senate|house)|final\s+notice:\s+membership|stand\s+with\s+(?:trump|biden|harris|desantis|the\s+gop|democrats))",
                60,
                pack,
            ),
        ],
    }
}

/// Returns all built-in preset rules across every `SpamPresetPack`.
pub fn all_preset_rules() -> Vec<SpamRule> {
    let mut rules = Vec::new();
    for pack in [
        SpamPresetPack::PhishingUrls,
        SpamPresetPack::PromotionalBulk,
        SpamPresetPack::PoliticalSpam,
    ] {
        rules.extend(preset_rules(pack));
    }
    rules
}
