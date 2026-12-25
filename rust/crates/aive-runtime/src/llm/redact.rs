//! Scrubs credential-shaped text from provider error bodies before they become
//! messages, which are persisted and leave the device in run exports. A port of
//! Kotlin's one redactor, `ControlRedaction.scrub` (`control/ControlRedaction.kt`),
//! which `ErrorBodyRedaction.kt` delegates to. Pure-Rust `fancy-regex`, because
//! the assignment pattern needs look-around. If matching ever fails at run time
//! (a backtracking limit), the whole text is masked: fail closed.

use aive_core::secret_shape::{holds_value, looks_like_credential};
use fancy_regex::{Captures, Regex};
use std::sync::OnceLock;

/// What a secret becomes.
pub const MASK: &str = "[redacted]";

const PATTERNS: &[&str] = &[
    // Provider and platform keys with a recognisable prefix.
    r"\b(?:sk|pk|rk)-[A-Za-z0-9_\-]{16,}",
    r"\bgh[pousr]_[A-Za-z0-9]{20,}",
    r"\bgithub_pat_[A-Za-z0-9_]{20,}",
    r"\bglpat-[A-Za-z0-9_\-]{16,}",
    r"\bxai-[A-Za-z0-9]{20,}",
    r"\bhf_[A-Za-z0-9]{20,}",
    r"\bxox[abprs]-[A-Za-z0-9\-]{10,}",
    r"\bAIza[0-9A-Za-z_\-]{30,}",
    r"\b(?:AKIA|ASIA)[0-9A-Z]{16}\b",
    // An Authorization header value: the scheme word stays, the credential goes.
    r"(?i)\b(bearer|basic)(\s+)([A-Za-z0-9._~+/=\-]{8,})",
    // A key=value assignment that names what it holds; the name stays, the value goes.
    r#"(?i)(?<![A-Za-z0-9_\-])("?(?:x-)?(?:api[_-]?key|access[_-]?token|refresh[_-]?token|client[_-]?secret|secret|token|password|passwd|authorization)"?\s*[:=](\s*)"?)(?!(?:bearer|basic)\s)([^\s",}&]{4,})"#,
    // A Telegram bot token and a Discord bot token.
    r"\b[0-9]{6,12}:[A-Za-z0-9_\-]{30,}",
    r"\b[A-Za-z0-9_\-]{23,28}\.[A-Za-z0-9_\-]{6,7}\.[A-Za-z0-9_\-]{27,}",
    // JSON Web Tokens.
    r"\beyJ[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}",
    // A PEM private key block; one with no END line ends at the next quote or bracket.
    r#"-----BEGIN [A-Z ]*PRIVATE KEY-----(?:[\s\S]*?-----END [A-Z ]*PRIVATE KEY-----|[^"'<>\]}]*)"#,
];

fn compiled() -> &'static [Regex] {
    static CELL: OnceLock<Vec<Regex>> = OnceLock::new();
    CELL.get_or_init(|| {
        PATTERNS
            .iter()
            .map(|p| Regex::new(p).expect("redaction pattern compiles"))
            .collect()
    })
}

fn replacement(caps: &Captures<'_, str>) -> String {
    let group = |i| caps.get(i).map_or("", |m| m.as_str());
    let (first, whole) = (group(1), group(0));
    if first.is_empty() {
        MASK.to_string()
    } else if matches!(first.to_lowercase().as_str(), "bearer" | "basic") {
        if looks_like_credential(group(3)) {
            format!("{first}{}{MASK}", group(2))
        } else {
            whole.to_string()
        }
    } else if holds_value(first, group(2), group(3)) {
        format!("{first}{MASK}")
    } else {
        whole.to_string()
    }
}

/// `text` with every known key shape replaced, and each of `also_mask` (for
/// example a control token) of at least 8 characters removed.
pub fn scrub_with(text: &str, also_mask: &[&str]) -> String {
    let mut out = text.to_string();
    for v in also_mask.iter().filter(|v| v.len() >= 8) {
        out = out.replace(v, MASK);
    }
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

/// [`scrub_with`] with no extra values.
pub fn scrub(text: &str) -> String {
    scrub_with(text, &[])
}

#[cfg(test)]
mod tests {
    use super::*;

    const FILLER: &str = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";

    #[test]
    fn echoed_authorization_headers_keep_the_scheme_and_lose_the_credential() {
        // ErrorBodyRedactionTest / ControlRedactionTest
        assert_eq!(
            scrub("Authorization: Bearer abc123def456ghi789"),
            format!("Authorization: Bearer {MASK}")
        );
        let basic = scrub("Authorization: Basic dXNlcjpwYXNz");
        assert!(!basic.contains("dXNlcjpwYXNz"), "{basic}");
    }

    #[test]
    fn credential_fields_are_redacted_and_their_names_stay() {
        let body = r#"{"api_key":"k-1234567890","password":"hunter22","x-api-key": "zzzz9999"} token=qwertyuiop"#;
        let out = scrub(body);
        for secret in ["k-1234567890", "hunter22", "zzzz9999", "qwertyuiop"] {
            assert!(!out.contains(secret), "{secret} in {out}");
        }
        assert!(
            out.contains("api_key") && out.contains("password") && out.contains("token="),
            "{out}"
        );
    }

    #[test]
    fn known_key_prefixes_are_redacted() {
        // Assembled from prefix and filler so no literal looks like a credential to a scanner.
        let keys = [
            format!("{}{}{}", "sk-", "ant-api03-", &FILLER[..22]),
            format!("{}{}{}", "gh", "p_", &FILLER[..26]),
            format!("{}{}{}", "gl", "pat-", &FILLER[..20]),
            format!("{}{}{}{}", "AI", "za", "Sy", &FILLER[..33]),
            format!("{}{}{}", "x", "ai-", &FILLER[..24]),
            format!("{}{}{}", "h", "f_", &FILLER[..24]),
        ];
        for key in keys {
            assert!(
                !scrub(&format!("invalid key {key}")).contains(&key),
                "{key}"
            );
        }
    }

    #[test]
    fn ordinary_error_text_is_unchanged() {
        let body = r#"{"error":{"message":"max_tokens: 4096 exceeds limit; reasoning is not supported for this model"}}"#;
        assert_eq!(scrub(body), body);
    }

    #[test]
    fn pem_blocks_terminated_or_not() {
        let begin = format!("-----BEGIN {}", "PRIVATE KEY-----");
        let text =
            format!(r#"{{"a":"{begin}\nMIIEvQIBADANBgkqhkiG9w0BAQEFAASC","b":"keep-me-visible"}}"#);
        let out = scrub(&text);
        assert!(!out.contains("MIIEvQIBADANBgkqhkiG9w0BAQEFAASC"), "{out}");
        assert!(
            out.contains("keep-me-visible"),
            "text after the key must survive: {out}"
        );
        let rsa_begin = format!("-----BEGIN RSA {}", "PRIVATE KEY-----");
        let rsa_end = format!("-----END RSA {}", "PRIVATE KEY-----");
        assert_eq!(
            scrub(&format!(
                "before {rsa_begin}\nQUJDREVGRw==\n{rsa_end} after"
            )),
            format!("before {MASK} after")
        );
    }

    #[test]
    fn jwts_telegram_and_aws_shapes_and_extra_values() {
        let jwt = format!("eyJ{}.{}.{}", "abcdefghij", "klmnopqrst", "uvwxyz0123");
        assert_eq!(scrub(&format!("t {jwt} t")), format!("t {MASK} t"));
        let tg = format!("{}:{}", "123456789", &FILLER[..32]);
        assert!(!scrub(&format!("bot {tg}")).contains(&tg));
        let aws = format!("{}{}", "AKIA", "ABCDEFGHIJKLMNOP");
        assert_eq!(scrub(&aws), MASK);
        assert_eq!(
            scrub_with("the control-token-123 leaked", &["control-token-123"]),
            format!("the {MASK} leaked")
        );
        assert_eq!(
            scrub_with("short", &["short"]),
            "short",
            "values under 8 characters are not masked"
        );
    }

    #[test]
    fn hostile_input_is_scanned_in_bounded_time() {
        let evil = "token=".repeat(20_000);
        let started = std::time::Instant::now();
        let out = scrub(&evil);
        assert!(started.elapsed() < std::time::Duration::from_secs(5));
        assert!(!out.is_empty());
    }
}
