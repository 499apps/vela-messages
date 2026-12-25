use msg_domain::ReactionSource;
use regex::Regex;
use serde::{Deserialize, Serialize};
use std::sync::OnceLock;

/// Whether an iOS SMS Tapback fallback adds or removes a reaction.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TapbackAction {
    Add,
    Remove,
}

/// Structured representation of an iOS SMS fallback tapback message.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ParsedTapback {
    pub emoji: String,
    pub action: TapbackAction,
    pub quoted_text: String,
    pub source: ReactionSource,
}

struct TapbackPatterns {
    add: Regex,
    remove: Regex,
}

fn patterns() -> &'static TapbackPatterns {
    static PATTERNS: OnceLock<TapbackPatterns> = OnceLock::new();
    PATTERNS.get_or_init(|| TapbackPatterns {
        // Matches straight "..." and curly “...” quotes (greedy inside so nested quotes stay intact).
        add: Regex::new(
            r#"^(Liked|Loved|Disliked|Laughed at|Emphasized|Questioned)\s+["\u{201C}](.+)["\u{201D}]$"#,
        )
        .unwrap(),
        remove: Regex::new(
            r#"^Removed\s+(?:a|an)\s+(heart|love|like|thumbs up|dislike|thumbs down|laugh|exclamation|emphasis|question mark|question)\s+from\s+["\u{201C}](.+)["\u{201D}]$"#,
        )
        .unwrap(),
    })
}

fn add_verb_to_emoji(verb: &str) -> Option<&'static str> {
    match verb {
        "Liked" => Some("👍"),
        "Loved" => Some("❤️"),
        "Disliked" => Some("👎"),
        "Laughed at" => Some("😂"),
        "Emphasized" => Some("‼️"),
        "Questioned" => Some("❓"),
        _ => None,
    }
}

fn remove_noun_to_emoji(noun: &str) -> Option<&'static str> {
    match noun {
        "heart" | "love" => Some("❤️"),
        "like" | "thumbs up" => Some("👍"),
        "dislike" | "thumbs down" => Some("👎"),
        "laugh" => Some("😂"),
        "exclamation" | "emphasis" => Some("‼️"),
        "question mark" | "question" => Some("❓"),
        _ => None,
    }
}

/// Parses an incoming iOS SMS fallback tapback string (supporting both straight and curly quotes).
pub fn parse_tapback(body: &str) -> Option<ParsedTapback> {
    let trimmed = body.trim();
    if trimmed.is_empty() {
        return None;
    }
    let p = patterns();

    if let Some(caps) = p.add.captures(trimmed) {
        let emoji = add_verb_to_emoji(caps.get(1)?.as_str())?;
        let quoted_text = caps.get(2)?.as_str().to_string();
        return Some(ParsedTapback {
            emoji: emoji.to_string(),
            action: TapbackAction::Add,
            quoted_text,
            source: ReactionSource::IosTapback,
        });
    }

    if let Some(caps) = p.remove.captures(trimmed) {
        let emoji = remove_noun_to_emoji(caps.get(1)?.as_str())?;
        let quoted_text = caps.get(2)?.as_str().to_string();
        return Some(ParsedTapback {
            emoji: emoji.to_string(),
            action: TapbackAction::Remove,
            quoted_text,
            source: ReactionSource::IosTapback,
        });
    }

    None
}

fn normalize_quote_text(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    let mut last_was_space = false;
    for ch in s.trim().chars() {
        let mapped = match ch {
            '\u{2018}' | '\u{2019}' => '\'',
            '\u{201C}' | '\u{201D}' => '"',
            c if c.is_whitespace() => {
                if !last_was_space {
                    last_was_space = true;
                    out.push(' ');
                }
                continue;
            }
            c => c,
        };
        last_was_space = false;
        out.push(mapped);
    }
    out
}

/// Matches the quoted text from an iOS tapback to the best target `(message_id, body)` candidate.
/// Prefers exact match, then ellipsis-truncated prefix match, then direct prefix match.
pub fn match_tapback_target(quoted: &str, candidates: &[(String, String)]) -> Option<String> {
    let norm_quoted = normalize_quote_text(quoted);
    if norm_quoted.is_empty() {
        return None;
    }

    // 1. Exact match
    for (id, body) in candidates {
        if normalize_quote_text(body) == norm_quoted {
            return Some(id.clone());
        }
    }

    // 2. Ellipsis-truncated prefix match (e.g., "Running late, see you..." or "Running late…")
    let stripped = norm_quoted
        .strip_suffix("...")
        .or_else(|| norm_quoted.strip_suffix('\u{2026}'))
        .map(str::trim_end);

    if let Some(prefix) = stripped {
        if !prefix.is_empty() {
            for (id, body) in candidates {
                if normalize_quote_text(body).starts_with(prefix) {
                    return Some(id.clone());
                }
            }
        }
    }

    // 3. Direct prefix match (case-sensitive first, then case-insensitive)
    for (id, body) in candidates {
        if normalize_quote_text(body).starts_with(&norm_quoted) {
            return Some(id.clone());
        }
    }

    let q_lower = norm_quoted.to_ascii_lowercase();
    for (id, body) in candidates {
        if normalize_quote_text(body)
            .to_ascii_lowercase()
            .starts_with(&q_lower)
        {
            return Some(id.clone());
        }
    }

    None
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_all_add_variants_straight_and_curly_quotes() {
        let cases = [
            ("Liked \"See you at 7!\"", "👍", "See you at 7!"),
            ("Loved \u{201C}Happy birthday!\u{201D}", "❤️", "Happy birthday!"),
            ("Disliked \"Pineapple on pizza\"", "👎", "Pineapple on pizza"),
            ("Laughed at \u{201C}That joke was hilarious\u{201D}", "😂", "That joke was hilarious"),
            ("Emphasized \"Don't forget the keys\"", "‼️", "Don't forget the keys"),
            ("Questioned \u{201C}Are we leaving now?\u{201D}", "❓", "Are we leaving now?"),
        ];

        for (input, emoji, quoted) in cases {
            let parsed = parse_tapback(input).unwrap_or_else(|| panic!("failed on: {input}"));
            assert_eq!(parsed.emoji, emoji);
            assert_eq!(parsed.action, TapbackAction::Add);
            assert_eq!(parsed.quoted_text, quoted);
            assert_eq!(parsed.source, ReactionSource::IosTapback);
        }
    }

    #[test]
    fn parses_all_remove_variants() {
        let cases = [
            ("Removed a heart from \"Miss you\"", "❤️", "Miss you"),
            ("Removed a like from \u{201C}Sounds good\u{201D}", "👍", "Sounds good"),
            ("Removed a dislike from \"Maybe later\"", "👎", "Maybe later"),
            ("Removed a laugh from \"LOL\"", "😂", "LOL"),
            ("Removed an exclamation from \u{201C}Call me\u{201D}", "‼️", "Call me"),
            ("Removed a question mark from \"Where are you?\"", "❓", "Where are you?"),
        ];

        for (input, emoji, quoted) in cases {
            let parsed = parse_tapback(input).unwrap_or_else(|| panic!("failed on: {input}"));
            assert_eq!(parsed.emoji, emoji);
            assert_eq!(parsed.action, TapbackAction::Remove);
            assert_eq!(parsed.quoted_text, quoted);
            assert_eq!(parsed.source, ReactionSource::IosTapback);
        }
    }

    #[test]
    fn ignores_non_tapback_messages_and_preserves_nested_quotes() {
        assert_eq!(parse_tapback("I really liked that movie!"), None);
        assert_eq!(parse_tapback("Liked it"), None);

        let nested = parse_tapback("Liked \"He said \"hello\" to me\"").unwrap();
        assert_eq!(nested.quoted_text, "He said \"hello\" to me");
    }

    #[test]
    fn matches_exact_and_truncated_targets() {
        let candidates = vec![
            ("m1".to_string(), "Hey, are we still on for dinner tonight?".to_string()),
            ("m2".to_string(), "Don't forget to grab the milk from the store.".to_string()),
            ("m3".to_string(), "I'll be there in 10".to_string()),
        ];

        assert_eq!(
            match_tapback_target("I\u{2019}ll be there in 10", &candidates),
            Some("m3".to_string())
        );
        assert_eq!(
            match_tapback_target("Hey, are we still on...", &candidates),
            Some("m1".to_string())
        );
        assert_eq!(
            match_tapback_target("Don't forget to grab\u{2026}", &candidates),
            Some("m2".to_string())
        );
        assert_eq!(match_tapback_target("Unrelated message", &candidates), None);
    }
}
