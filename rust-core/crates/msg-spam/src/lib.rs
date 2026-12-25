//! On-device, zero-network spam defense rule engine and reviewable quarantine evaluator.

pub mod presets;

pub use presets::{all_preset_rules, preset_rules};

use msg_domain::{
    normalize_address, DomainError, SpamPresetPack, SpamRule, SpamRuleKind, SpamTargetField,
    SpamVerdict,
};
use regex::{Regex, RegexBuilder};
use std::collections::HashSet;

/// Upper bound on compiled regex NFA/program size (1 MiB) to guard against ReDoS/memory bloat.
pub const MAX_REGEX_SIZE_BYTES: usize = 1 << 20;
/// Upper bound on compiled regex DFA cache size (1 MiB).
pub const MAX_REGEX_DFA_SIZE_BYTES: usize = 1 << 20;
/// Upper bound on raw rule pattern length in bytes.
pub const MAX_PATTERN_LEN: usize = 512;

enum CompiledMatcher {
    ExactSender {
        normalized: String,
        case_sensitive: bool,
    },
    SenderPrefix {
        normalized: String,
        case_sensitive: bool,
    },
    Keyword {
        needle: String,
        case_sensitive: bool,
    },
    Wildcard {
        sender_re: Regex,
        body_re: Regex,
    },
    Regex(Regex),
}

struct CompiledRule {
    rule: SpamRule,
    matcher: CompiledMatcher,
}

fn compile_bounded_regex(pattern: &str, case_sensitive: bool) -> Result<Regex, DomainError> {
    RegexBuilder::new(pattern)
        .size_limit(MAX_REGEX_SIZE_BYTES)
        .dfa_size_limit(MAX_REGEX_DFA_SIZE_BYTES)
        .case_insensitive(!case_sensitive)
        .build()
        .map_err(|e| DomainError::Validation(format!("invalid or oversized regex pattern: {e}")))
}

fn wildcard_to_regex(pattern: &str, anchored: bool) -> String {
    let mut out = String::with_capacity(pattern.len() * 2 + 2);
    if anchored {
        out.push('^');
    }
    for ch in pattern.chars() {
        match ch {
            '*' => out.push_str(".*"),
            '?' => out.push('.'),
            c => {
                if "\\.+^$|()[]{}".contains(c) {
                    out.push('\\');
                }
                out.push(c);
            }
        }
    }
    if anchored {
        out.push('$');
    }
    out
}

fn normalize_sender_preserve_case(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    if trimmed.chars().any(|c| c.is_ascii_alphabetic()) {
        trimmed.chars().filter(|c| !c.is_whitespace()).collect()
    } else {
        normalize_address(trimmed)
    }
}

fn compile_rule(rule: &SpamRule) -> Result<CompiledRule, DomainError> {
    if rule.id.trim().is_empty() {
        return Err(DomainError::Validation("spam rule id cannot be empty".to_string()));
    }
    if rule.name.trim().is_empty() {
        return Err(DomainError::Validation("spam rule name cannot be empty".to_string()));
    }
    if rule.pattern.trim().is_empty() {
        return Err(DomainError::Validation("spam rule pattern cannot be empty".to_string()));
    }
    if rule.pattern.len() > MAX_PATTERN_LEN {
        return Err(DomainError::Validation(format!(
            "spam rule pattern exceeds maximum length of {MAX_PATTERN_LEN} bytes"
        )));
    }
    if rule.score_weight == 0 {
        return Err(DomainError::Validation(
            "spam rule score_weight must be greater than 0".to_string(),
        ));
    }

    let matcher = match rule.kind {
        SpamRuleKind::ExactSender => {
            let normalized = if rule.case_sensitive {
                normalize_sender_preserve_case(&rule.pattern)
            } else {
                normalize_address(&rule.pattern)
            };
            CompiledMatcher::ExactSender {
                normalized,
                case_sensitive: rule.case_sensitive,
            }
        }
        SpamRuleKind::SenderPrefix => {
            let normalized = if rule.case_sensitive {
                normalize_sender_preserve_case(&rule.pattern)
            } else {
                normalize_address(&rule.pattern)
            };
            CompiledMatcher::SenderPrefix {
                normalized,
                case_sensitive: rule.case_sensitive,
            }
        }
        SpamRuleKind::Keyword => {
            let needle = if rule.case_sensitive {
                rule.pattern.clone()
            } else {
                rule.pattern.to_lowercase()
            };
            CompiledMatcher::Keyword {
                needle,
                case_sensitive: rule.case_sensitive,
            }
        }
        SpamRuleKind::Wildcard => {
            let sender_pat = wildcard_to_regex(&rule.pattern, true);
            let body_pat = wildcard_to_regex(&rule.pattern, false);
            let sender_re = compile_bounded_regex(&sender_pat, rule.case_sensitive)?;
            let body_re = compile_bounded_regex(&body_pat, rule.case_sensitive)?;
            CompiledMatcher::Wildcard { sender_re, body_re }
        }
        SpamRuleKind::Regex => {
            let re = compile_bounded_regex(&rule.pattern, rule.case_sensitive)?;
            CompiledMatcher::Regex(re)
        }
    };

    Ok(CompiledRule {
        rule: rule.clone(),
        matcher,
    })
}

/// Validates a `SpamRule` including regex compilation and ReDoS size limits.
pub fn validate_rule(rule: &SpamRule) -> Result<(), DomainError> {
    compile_rule(rule).map(|_| ())
}

impl CompiledRule {
    fn matches(&self, sender: &str, body: &str, norm_sender: &str) -> bool {
        let target = self.rule.target;
        match &self.matcher {
            CompiledMatcher::ExactSender {
                normalized,
                case_sensitive,
            } => {
                let candidate = if *case_sensitive {
                    normalize_sender_preserve_case(sender)
                } else {
                    norm_sender.to_string()
                };
                match target {
                    SpamTargetField::Sender | SpamTargetField::Either => candidate == *normalized,
                    SpamTargetField::Body => {
                        if *case_sensitive {
                            body.trim() == self.rule.pattern.trim()
                        } else {
                            body.trim().eq_ignore_ascii_case(self.rule.pattern.trim())
                        }
                    }
                }
            }
            CompiledMatcher::SenderPrefix {
                normalized,
                case_sensitive,
            } => {
                let candidate = if *case_sensitive {
                    normalize_sender_preserve_case(sender)
                } else {
                    norm_sender.to_string()
                };
                match target {
                    SpamTargetField::Sender | SpamTargetField::Either => {
                        candidate.starts_with(normalized)
                    }
                    SpamTargetField::Body => {
                        if *case_sensitive {
                            body.trim_start().starts_with(self.rule.pattern.trim())
                        } else {
                            body.trim_start()
                                .to_lowercase()
                                .starts_with(&self.rule.pattern.trim().to_lowercase())
                        }
                    }
                }
            }
            CompiledMatcher::Keyword {
                needle,
                case_sensitive,
            } => {
                let match_str = |haystack: &str| {
                    if *case_sensitive {
                        haystack.contains(needle.as_str())
                    } else {
                        haystack.to_lowercase().contains(needle.as_str())
                    }
                };
                match target {
                    SpamTargetField::Sender => match_str(sender),
                    SpamTargetField::Body => match_str(body),
                    SpamTargetField::Either => match_str(sender) || match_str(body),
                }
            }
            CompiledMatcher::Wildcard { sender_re, body_re } => match target {
                SpamTargetField::Sender => {
                    sender_re.is_match(sender.trim()) || sender_re.is_match(norm_sender)
                }
                SpamTargetField::Body => body_re.is_match(body),
                SpamTargetField::Either => {
                    sender_re.is_match(sender.trim())
                        || sender_re.is_match(norm_sender)
                        || body_re.is_match(body)
                }
            },
            CompiledMatcher::Regex(re) => match target {
                SpamTargetField::Sender => re.is_match(sender) || re.is_match(norm_sender),
                SpamTargetField::Body => re.is_match(body),
                SpamTargetField::Either => {
                    re.is_match(sender) || re.is_match(norm_sender) || re.is_match(body)
                }
            },
        }
    }
}

/// Serializes a list of spam rules as pretty-printed JSON.
pub fn export_rules_json(rules: &[SpamRule]) -> Result<String, DomainError> {
    serde_json::to_string_pretty(rules)
        .map_err(|e| DomainError::Serialization(format!("failed to export spam rules: {e}")))
}

/// Parses and validates a JSON array of spam rules (rejecting invalid/oversized regexes).
pub fn import_rules_json(json: &str) -> Result<Vec<SpamRule>, DomainError> {
    let rules: Vec<SpamRule> = serde_json::from_str(json)
        .map_err(|e| DomainError::Serialization(format!("failed to parse spam rules JSON: {e}")))?;
    for rule in &rules {
        validate_rule(rule)?;
    }
    Ok(rules)
}

/// Local, deterministic spam rule engine with whitelist protection and toggleable preset packs.
pub struct SpamEngine {
    rules: Vec<SpamRule>,
    compiled_rules: Vec<CompiledRule>,
    whitelist: HashSet<String>,
    enabled_presets: HashSet<SpamPresetPack>,
    compiled_presets: Vec<CompiledRule>,
}

impl Default for SpamEngine {
    fn default() -> Self {
        Self::new()
    }
}

impl SpamEngine {
    pub fn new() -> Self {
        Self {
            rules: Vec::new(),
            compiled_rules: Vec::new(),
            whitelist: HashSet::new(),
            enabled_presets: HashSet::new(),
            compiled_presets: Vec::new(),
        }
    }

    pub fn with_rules(rules: Vec<SpamRule>) -> Result<Self, DomainError> {
        let mut engine = Self::new();
        for rule in rules {
            engine.add_rule(rule)?;
        }
        Ok(engine)
    }

    /// Validates, compiles, and inserts (or replaces by `id`) a rule.
    pub fn add_rule(&mut self, rule: SpamRule) -> Result<(), DomainError> {
        let compiled = compile_rule(&rule)?;
        if let Some(pos) = self.rules.iter().position(|r| r.id == rule.id) {
            self.rules[pos] = rule;
            self.compiled_rules[pos] = compiled;
        } else {
            self.rules.push(rule);
            self.compiled_rules.push(compiled);
        }
        Ok(())
    }

    /// Removes a rule by `id`. Returns `true` if a rule was removed.
    pub fn remove_rule(&mut self, rule_id: &str) -> bool {
        if let Some(pos) = self.rules.iter().position(|r| r.id == rule_id) {
            self.rules.remove(pos);
            self.compiled_rules.remove(pos);
            true
        } else {
            false
        }
    }

    /// Enables or disables a rule by `id`. Returns `true` if found.
    pub fn set_rule_enabled(&mut self, rule_id: &str, enabled: bool) -> bool {
        if let Some(pos) = self.rules.iter().position(|r| r.id == rule_id) {
            self.rules[pos].enabled = enabled;
            self.compiled_rules[pos].rule.enabled = enabled;
            true
        } else {
            false
        }
    }

    pub fn rules(&self) -> &[SpamRule] {
        &self.rules
    }

    /// Adds a sender address (normalized) to the whitelist. Whitelisted senders always bypass spam rules.
    pub fn add_whitelist(&mut self, address: &str) {
        let norm = normalize_address(address);
        if !norm.is_empty() {
            self.whitelist.insert(norm);
        }
    }

    pub fn remove_whitelist(&mut self, address: &str) -> bool {
        let norm = normalize_address(address);
        self.whitelist.remove(&norm)
    }

    pub fn is_whitelisted(&self, address: &str) -> bool {
        let norm = normalize_address(address);
        !norm.is_empty() && self.whitelist.contains(&norm)
    }

    pub fn whitelist(&self) -> Vec<String> {
        let mut items: Vec<String> = self.whitelist.iter().cloned().collect();
        items.sort();
        items
    }

    /// Enables or disables a curated built-in preset pack.
    pub fn set_preset_enabled(&mut self, pack: SpamPresetPack, enabled: bool) {
        if enabled {
            if self.enabled_presets.insert(pack) {
                self.rebuild_presets();
            }
        } else if self.enabled_presets.remove(&pack) {
            self.rebuild_presets();
        }
    }

    pub fn is_preset_enabled(&self, pack: SpamPresetPack) -> bool {
        self.enabled_presets.contains(&pack)
    }

    fn rebuild_presets(&mut self) {
        self.compiled_presets.clear();
        for pack in [
            SpamPresetPack::PhishingUrls,
            SpamPresetPack::PromotionalBulk,
            SpamPresetPack::PoliticalSpam,
        ] {
            if self.enabled_presets.contains(&pack) {
                for rule in preset_rules(pack) {
                    if let Ok(compiled) = compile_rule(&rule) {
                        self.compiled_presets.push(compiled);
                    }
                }
            }
        }
    }

    /// Evaluates an incoming message against the whitelist, user rules, and enabled preset packs.
    ///
    /// Whitelisted senders ALWAYS return `SpamVerdict::whitelisted()`.
    /// Otherwise, accumulates score across all matching enabled rules and returns a reviewable
    /// verdict identifying the primary matched rule and human-readable reason.
    pub fn evaluate(&self, sender: &str, body: &str, threshold: u32) -> SpamVerdict {
        let norm_sender = normalize_address(sender);
        if !norm_sender.is_empty() && self.whitelist.contains(&norm_sender) {
            return SpamVerdict::whitelisted();
        }

        let mut total_score: u32 = 0;
        let mut primary: Option<&SpamRule> = None;
        let mut matched_names: Vec<&str> = Vec::new();

        for compiled in self.compiled_rules.iter().chain(self.compiled_presets.iter()) {
            if !compiled.rule.enabled {
                continue;
            }
            if compiled.matches(sender, body, &norm_sender) {
                total_score = total_score.saturating_add(compiled.rule.score_weight);
                matched_names.push(compiled.rule.name.as_str());
                let replace_primary = match primary {
                    None => true,
                    Some(prev) => compiled.rule.score_weight > prev.score_weight,
                };
                if replace_primary {
                    primary = Some(&compiled.rule);
                }
            }
        }

        let Some(top_rule) = primary else {
            return SpamVerdict::clean();
        };

        let is_spam = if threshold == 0 {
            total_score > 0
        } else {
            total_score >= threshold
        };

        let summary = matched_names
            .iter()
            .take(3)
            .map(|n| format!("\"{n}\""))
            .collect::<Vec<_>>()
            .join(", ");
        let extra = matched_names.len().saturating_sub(3);
        let extra_suffix = if extra > 0 {
            format!(" (+{extra} more)")
        } else {
            String::new()
        };

        let reason = if is_spam {
            format!(
                "Quarantined (score {total_score} >= {threshold}): matched {summary}{extra_suffix}"
            )
        } else {
            format!(
                "Below threshold (score {total_score} < {threshold}): matched {summary}{extra_suffix}"
            )
        };

        SpamVerdict {
            is_spam,
            matched_rule_id: Some(top_rule.id.clone()),
            matched_rule_name: Some(top_rule.name.clone()),
            reason: Some(reason),
            score: total_score,
            whitelisted: false,
        }
    }

    /// Exports user-configured rules (excluding built-in toggles) as JSON.
    pub fn export_rules_json(&self) -> Result<String, DomainError> {
        export_rules_json(&self.rules)
    }

    /// Imports and validates a JSON array of rules atomically, adding/updating them in the engine.
    pub fn import_rules_json(&mut self, json: &str) -> Result<usize, DomainError> {
        let imported = import_rules_json(json)?;
        let count = imported.len();
        for rule in imported {
            self.add_rule(rule)?;
        }
        Ok(count)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rule(
        id: &str,
        name: &str,
        kind: SpamRuleKind,
        target: SpamTargetField,
        pattern: &str,
        case_sensitive: bool,
        weight: u32,
    ) -> SpamRule {
        SpamRule {
            id: id.to_string(),
            name: name.to_string(),
            kind,
            target,
            pattern: pattern.to_string(),
            case_sensitive,
            enabled: true,
            score_weight: weight,
            preset_pack: None,
            created_at_ms: 1_700_000_000_000,
        }
    }

    #[test]
    fn whitelist_overrides_all_rules_and_presets() {
        let mut engine = SpamEngine::new();
        engine.set_preset_enabled(SpamPresetPack::PhishingUrls, true);
        engine
            .add_rule(rule(
                "r1",
                "Block sender",
                SpamRuleKind::ExactSender,
                SpamTargetField::Sender,
                "+1 (415) 555-0199",
                false,
                200,
            ))
            .unwrap();
        engine.add_whitelist(" +14155550199 ");

        let verdict = engine.evaluate(
            "+1 (415) 555-0199",
            "Congratulations! You won! Verify your account at http://evil.xyz/login",
            100,
        );
        assert!(verdict.whitelisted);
        assert!(!verdict.is_spam);
        assert_eq!(verdict.score, 0);
    }

    #[test]
    fn supports_exact_prefix_keyword_wildcard_and_regex_rules() {
        let mut engine = SpamEngine::new();
        engine
            .add_rule(rule(
                "exact",
                "Exact spammer",
                SpamRuleKind::ExactSender,
                SpamTargetField::Sender,
                "VK-SPAMMY",
                false,
                100,
            ))
            .unwrap();
        engine
            .add_rule(rule(
                "prefix_num",
                "Toll-free prefix",
                SpamRuleKind::SenderPrefix,
                SpamTargetField::Sender,
                "1800",
                false,
                60,
            ))
            .unwrap();
        engine
            .add_rule(rule(
                "prefix_alpha",
                "TM sender prefix",
                SpamRuleKind::SenderPrefix,
                SpamTargetField::Sender,
                "TM-",
                false,
                60,
            ))
            .unwrap();
        engine
            .add_rule(rule(
                "prefix_uk",
                "UK prefix",
                SpamRuleKind::SenderPrefix,
                SpamTargetField::Sender,
                "+44",
                false,
                50,
            ))
            .unwrap();
        engine
            .add_rule(rule(
                "kw",
                "Crypto giveaway",
                SpamRuleKind::Keyword,
                SpamTargetField::Body,
                "FREE BITCOIN",
                true,
                100,
            ))
            .unwrap();
        engine
            .add_rule(rule(
                "wc_body",
                "Claim wildcard",
                SpamRuleKind::Wildcard,
                SpamTargetField::Body,
                "claim*cash?now",
                false,
                100,
            ))
            .unwrap();
        engine
            .add_rule(rule(
                "wc_sender",
                "Sender wildcard",
                SpamRuleKind::Wildcard,
                SpamTargetField::Sender,
                "900*99",
                false,
                100,
            ))
            .unwrap();
        engine
            .add_rule(rule(
                "rx",
                "Urgent PIN scam",
                SpamRuleKind::Regex,
                SpamTargetField::Either,
                r"pin\s*=\s*\d{6}",
                false,
                100,
            ))
            .unwrap();

        // Exact sender
        let v = engine.evaluate("vk-spammy", "hello", 100);
        assert!(v.is_spam);
        assert_eq!(v.matched_rule_id.as_deref(), Some("exact"));

        // Sender prefixes (combined with normal body -> below threshold 100, verify score!)
        assert_eq!(engine.evaluate("1800-555-0199", "hi", 100).score, 60);
        assert_eq!(engine.evaluate("tm-promo", "hi", 100).score, 60);
        assert_eq!(engine.evaluate("+44 7911 123456", "hi", 100).score, 50);

        // Case-sensitive keyword
        assert!(!engine.evaluate("5551234", "free bitcoin here", 100).is_spam);
        assert!(engine.evaluate("5551234", "GET FREE BITCOIN NOW", 100).is_spam);

        // Wildcard body & sender
        assert!(engine.evaluate("5551234", "Please claim your cash1now!", 100).is_spam);
        assert!(engine.evaluate("90012399", "hi", 100).is_spam);
        assert!(!engine.evaluate("190012399", "hi", 100).is_spam);

        // Regex
        let rv = engine.evaluate("5551234", "send pin = 123456", 100);
        assert!(rv.is_spam);
        assert_eq!(rv.matched_rule_id.as_deref(), Some("rx"));
        assert!(rv.reason.unwrap().contains("Urgent PIN scam"));
    }

    #[test]
    fn rejects_invalid_and_oversized_regex_patterns() {
        let mut engine = SpamEngine::new();
        let bad = rule(
            "bad",
            "Broken regex",
            SpamRuleKind::Regex,
            SpamTargetField::Body,
            "(unclosed[group",
            false,
            50,
        );
        assert!(matches!(engine.add_rule(bad), Err(DomainError::Validation(_))));

        // Nested large bounded repetition blows past the 1 MiB compiled size limit.
        let huge = rule(
            "huge",
            "Huge regex",
            SpamRuleKind::Regex,
            SpamTargetField::Body,
            "a{1000}{1000}",
            false,
            50,
        );
        assert!(matches!(engine.add_rule(huge), Err(DomainError::Validation(_))));

        // Overlong raw pattern rejected too.
        let too_long = rule(
            "long",
            "Too long",
            SpamRuleKind::Keyword,
            SpamTargetField::Body,
            &"x".repeat(MAX_PATTERN_LEN + 1),
            false,
            10,
        );
        assert!(matches!(engine.add_rule(too_long), Err(DomainError::Validation(_))));
    }

    #[test]
    fn preset_packs_catch_spam_and_spare_normal_messages() {
        let mut engine = SpamEngine::new();
        engine.set_preset_enabled(SpamPresetPack::PhishingUrls, true);
        engine.set_preset_enabled(SpamPresetPack::PromotionalBulk, true);
        engine.set_preset_enabled(SpamPresetPack::PoliticalSpam, true);

        // Phishing caught
        assert!(engine
            .evaluate(
                "+15551112222",
                "USPS: Your package is held at the warehouse due to incomplete address. Pay redelivery fee at https://usps-track.xyz/pay",
                100
            )
            .is_spam);
        assert!(engine
            .evaluate(
                "+15551112223",
                "Your bank account has been suspended! Visit https://bit.ly/3xyz99 immediately.",
                100
            )
            .is_spam);

        // Bulk promo caught
        assert!(engine
            .evaluate(
                "55412",
                "FLASH SALE! 50% OFF all jackets! Use promo code SAVE50, shop now! Reply STOP to unsubscribe.",
                100
            )
            .is_spam);

        // Political fundraising blast caught
        assert!(engine
            .evaluate(
                "78910",
                "URGENT FEC deadline tonight! Rush a donation of $25 for a 500% match before midnight! Paid for by Victory PAC. STOP to end.",
                100
            )
            .is_spam);

        // Normal personal & civic messages remain clean
        let normal_messages = [
            "Hey, are we still meeting for lunch at 12:30?",
            "Did you end up voting this morning?",
            "Check out this article https://example.com/news",
            "Happy birthday! Hope you have an awesome day!",
            "Here's the photo link https://bit.ly/abc123", // single shortener alone is below threshold 100
        ];
        for body in normal_messages {
            let v = engine.evaluate("+14155550123", body, 100);
            assert!(!v.is_spam, "false positive on: {body} -> {v:?}");
        }
    }

    #[test]
    fn json_import_export_roundtrip_and_atomic_validation() {
        let mut engine = SpamEngine::new();
        engine
            .add_rule(rule(
                "r1",
                "Spam keyword",
                SpamRuleKind::Keyword,
                SpamTargetField::Body,
                "free cruise",
                false,
                100,
            ))
            .unwrap();
        engine
            .add_rule(rule(
                "r2",
                "Disabled regex",
                SpamRuleKind::Regex,
                SpamTargetField::Sender,
                r"^999\d+$",
                false,
                80,
            ))
            .unwrap();
        engine.set_rule_enabled("r2", false);

        let exported = engine.export_rules_json().unwrap();

        let mut engine2 = SpamEngine::new();
        let count = engine2.import_rules_json(&exported).unwrap();
        assert_eq!(count, 2);
        assert!(engine2.evaluate("12345", "Win a free cruise today!", 100).is_spam);
        assert!(!engine2.evaluate("9991234", "hi", 80).is_spam);

        // Invalid JSON array should fail atomically without adding the valid rule before it.
        let bad_json = serde_json::json!([
            rule("good", "Good rule", SpamRuleKind::Keyword, SpamTargetField::Body, "ok", false, 10),
            rule("bad", "Bad regex", SpamRuleKind::Regex, SpamTargetField::Body, "[invalid", false, 10)
        ])
        .to_string();
        assert!(matches!(
            engine2.import_rules_json(&bad_json),
            Err(DomainError::Validation(_))
        ));
        assert_eq!(engine2.rules().len(), 2);
    }
}
