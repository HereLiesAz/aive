//! The redactor habits ask whether a text carries a key: a port of Kotlin's one redactor,
//! `ControlRedaction.scrub` (`control/ControlRedaction.kt`). If matching fails at run time (a
//! backtracking limit) the whole text is masked: fail closed, so a text that cannot be checked reads as
//! secret-shaped.

use fancy_regex::{Captures, Regex};
use std::sync::OnceLock;

/// What a secret becomes.
pub const MASK: &str = "[redacted]";

const PATTERNS: &[&str] = &[
    r"\b(?:sk|pk|rk)-[A-Za-z0-9_\-]{16,}",
    r"\bgh[pousr]_[A-Za-z0-9]{20,}",
    r"\bgithub_pat_[A-Za-z0-9_]{20,}",
    r"\bglpat-[A-Za-z0-9_\-]{16,}",
    r"\bxai-[A-Za-z0-9]{20,}",
    r"\bhf_[A-Za-z0-9]{20,}",
    r"\bxox[abprs]-[A-Za-z0-9\-]{10,}",
    r"\bAIza[0-9A-Za-z_\-]{30,}",
    r"\b(?:AKIA|ASIA)[0-9A-Z]{16}\b",
    r"(?i)\b(bearer|basic)(\s+)[A-Za-z0-9._~+/=\-]{8,}",
    r#"(?i)(?<![A-Za-z0-9_\-])("?(?:x-)?(?:api[_-]?key|access[_-]?token|refresh[_-]?token|client[_-]?secret|secret|token|password|passwd|authorization)"?\s*[:=]\s*"?)(?!(?:bearer|basic)\s)[^\s",}&]{4,}"#,
    r"\b[0-9]{6,12}:[A-Za-z0-9_\-]{30,}",
    r"\b[A-Za-z0-9_\-]{23,28}\.[A-Za-z0-9_\-]{6,7}\.[A-Za-z0-9_\-]{27,}",
    r"\beyJ[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}",
    r#"-----BEGIN [A-Z ]*PRIVATE KEY-----(?:[\s\S]*?-----END [A-Z ]*PRIVATE KEY-----|[^"'<>\]}]*)"#,
];

fn compiled() -> &'static [Regex] {
    static CELL: OnceLock<Vec<Regex>> = OnceLock::new();
    CELL.get_or_init(|| {
        PATTERNS
            .iter()
            .map(|p| Regex::new(&super::java_pattern(p)).expect("redaction pattern compiles"))
            .collect()
    })
}

fn replacement(caps: &Captures<'_, str>) -> String {
    let first = caps.get(1).map_or("", |m| m.as_str());
    if matches!(first.to_lowercase().as_str(), "bearer" | "basic") {
        format!("{first}{}{MASK}", caps.get(2).map_or("", |m| m.as_str()))
    } else if !first.is_empty() {
        format!("{first}{MASK}")
    } else {
        MASK.to_string()
    }
}

/// `text` with every known key shape replaced.
pub fn scrub(text: &str) -> String {
    let mut out = text.to_string();
    for re in compiled() {
        let mut next = String::with_capacity(out.len());
        let mut last = 0;
        for caps in re.captures_iter(out.as_str()) {
            let Ok(caps) = caps else {
                return MASK.to_string();
            };
            let Some(whole) = caps.get(0) else { continue };
            next.push_str(&out[last..whole.start()]);
            next.push_str(&replacement(&caps));
            last = whole.end();
        }
        next.push_str(&out[last..]);
        out = next;
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn keys_are_masked_and_plain_text_is_not() {
        assert_eq!(
            scrub("use sk-abcdefghijklmnop1234 now"),
            "use [redacted] now"
        );
        assert_eq!(
            scrub("Authorization: Bearer abcdefgh12345"),
            "Authorization: Bearer [redacted]"
        );
        assert_eq!(scrub("password=hunter22"), "password=[redacted]");
        assert_eq!(
            scrub("a normal sentence about a build"),
            "a normal sentence about a build"
        );
    }
}
