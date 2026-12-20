//! `RuleBasedMemoryLexicon.resolveVerb` (`MemoryLexicalSemantics.kt`): a verb only when its normalized form belongs to the bounded action
//! vocabulary Aive already treats as meaningful. Only the lemma is kept (the clerks read nothing else of the sense).

use super::kt::{is_blank, lowercase, trim, units};
use super::synthesis::memory_semantic_key as semantic_key;

const VERB_DETACHMENT_RULES: &[(&str, &str)] = &[
    ("ies", "y"),
    ("es", "e"),
    ("es", ""),
    ("ed", "e"),
    ("ed", ""),
    ("ing", "e"),
    ("ing", ""),
    ("s", ""),
];

const ACTION_NORMALIZATION: &[(&str, &str)] = &[
    ("wrote", "write"),
    ("written", "write"),
    ("sent", "send"),
    ("built", "build"),
    ("ran", "run"),
    ("read", "read"),
    ("saved", "persist"),
    ("saving", "persist"),
    ("saves", "persist"),
    ("persisted", "persist"),
    ("persists", "persist"),
    ("removed", "delete"),
    ("removes", "delete"),
    ("deleted", "delete"),
    ("deletes", "delete"),
    ("fetched", "fetch"),
    ("fetches", "fetch"),
    ("got", "fetch"),
    ("gets", "fetch"),
    ("verified", "verify"),
    ("verifies", "verify"),
];

const CANONICAL_ACTIONS: &[&str] = &[
    "create",
    "build",
    "compile",
    "assemble",
    "generate",
    "read",
    "fetch",
    "load",
    "receive",
    "download",
    "write",
    "update",
    "save",
    "persist",
    "serialize",
    "upload",
    "send",
    "delete",
    "remove",
    "parse",
    "deserialize",
    "decode",
    "encode",
    "map",
    "filter",
    "sort",
    "transform",
    "validate",
    "test",
    "verify",
    "lint",
    "check",
    "merge",
    "commit",
    "checkout",
    "rebase",
    "push",
    "pull",
    "deploy",
    "release",
    "run",
];

fn is_letter_or_digit_or_mark(unit: u16) -> bool {
    super::text_clerks::is_letter_or_digit(unit) || unit == b'_' as u16 || unit == b'-' as u16
}

/// `String.memoryLexicalToken`: lowercased, trimmed of anything that is not a letter, digit, `_` or `-`; `None` when nothing is left.
fn lexical_token(word: &str) -> Option<String> {
    let lower = lowercase(&trim(word));
    let u = units(&lower);
    let start = u.iter().position(|&c| is_letter_or_digit_or_mark(c))?;
    let end = u.iter().rposition(|&c| is_letter_or_digit_or_mark(c))? + 1;
    let token = String::from_utf16_lossy(&u[start..end]);
    (!is_blank(&token)).then_some(token)
}

fn normalize_known_action(value: &str) -> Option<String> {
    let lower = semantic_key(value);
    if let Some((_, to)) = ACTION_NORMALIZATION.iter().find(|(from, _)| *from == lower) {
        return Some((*to).to_string());
    }
    if CANONICAL_ACTIONS.contains(&lower.as_str()) {
        return Some(lower);
    }
    for (suffix, replacement) in VERB_DETACHMENT_RULES {
        if lower.encode_utf16().count() > suffix.len() + 1 && lower.ends_with(suffix) {
            let candidate = format!("{}{replacement}", &lower[..lower.len() - suffix.len()]);
            if CANONICAL_ACTIONS.contains(&candidate.as_str()) {
                return Some(candidate);
            }
        }
    }
    None
}

/// `RuleBasedMemoryLexicon.resolveVerb(word, context)?.lemma`.
pub fn resolve_verb(word: &str) -> Option<String> {
    normalize_known_action(&lexical_token(word)?)
}
