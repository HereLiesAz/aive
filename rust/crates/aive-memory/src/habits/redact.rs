//! The redactor habits ask whether a text carries a key: a port of Kotlin's one redactor,
//! `ControlRedaction.scrub` (`control/ControlRedaction.kt`), written for the `regex` crate: a linear-time
//! engine with no backtracking limit, so no text goes unchecked. The two look-around checks the keyed pattern needs are
//! made in code.

use super::hit;
use aive_core::secret_shape::{holds_value, looks_like_credential};
use regex::Regex;
use std::sync::OnceLock;

/// Whether a field named `name` holds a credential. The unmistakable words count anywhere in it; the short ones only as a
/// whole part of it (`api_key`, `authHeader`), so `keywords`, `author` and `certainty` are plain fields.
pub fn secret_name(name: &str) -> bool {
    hit(
        find!(r"(?i)token|secret|password|passwd|passphrase|credential|bearer|(api|access|private|signing|ssh|auth)key"),
        name,
    ) || name
        .split(|c: char| !c.is_ascii_alphanumeric())
        .flat_map(camel_parts)
        .any(|p| {
            hit(
                full!("auth|authorization|authentication|oauth|oauth2|keys?|private|certs?|certificates?|pwd"),
                &p,
            )
        })
}

/// `authHeader` as `auth`, `header`; `APIKey` as `api`, `key`.
fn camel_parts(word: &str) -> Vec<String> {
    let chars: Vec<char> = word.chars().collect();
    let mut parts = vec![String::new()];
    for (i, c) in chars.iter().enumerate() {
        let starts = c.is_ascii_uppercase()
            && i > 0
            && (!chars[i - 1].is_ascii_uppercase()
                || chars.get(i + 1).is_some_and(char::is_ascii_lowercase));
        if starts {
            parts.push(String::new());
        }
        if let Some(last) = parts.last_mut() {
            last.push(c.to_ascii_lowercase());
        }
    }
    parts
}

/// What a secret becomes.
pub const MASK: &str = "[redacted]";

/// The key shapes that are the whole match. `(?-u:\b)` is the ASCII word boundary, so a key glued to a letter of another
/// script is still found.
const PLAIN: &[&str] = &[
    r"(?-u:\b)(?:sk|pk|rk)-[A-Za-z0-9_\-]{16,}",
    r"(?-u:\b)gh[pousr]_[A-Za-z0-9]{20,}",
    r"(?-u:\b)github_pat_[A-Za-z0-9_]{20,}",
    r"(?-u:\b)glpat-[A-Za-z0-9_\-]{16,}",
    r"(?-u:\b)xai-[A-Za-z0-9]{20,}",
    r"(?-u:\b)hf_[A-Za-z0-9]{20,}",
    r"(?-u:\b)xox[abprs]-[A-Za-z0-9\-]{10,}",
    r"(?-u:\b)AIza[0-9A-Za-z_\-]{30,}",
    r"(?-u:\b)(?:AKIA|ASIA)[0-9A-Z]{16}(?-u:\b)",
];

/// `Bearer` or `Basic` and a credential: the scheme and the space stay, the credential goes.
const SCHEME: &str = r"(?i)(?-u:\b)((?:bearer|basic)\s+)([A-Za-z0-9._~+/=\-]{8,})";

/// `key: value`, `"key": "value"`, `key=value`: the key and its separator stay, the value goes. A match counts only when the
/// character before it is not a word character or a dash (no look-behind) and the value is not itself a `Bearer` or `Basic`
/// credential (no look-ahead). A value that is code reading a credential is left alone ([`holds_value`]).
const KEYED: &str = r#"(?i)("?(?:x-)?(?:api[_-]?key|access[_-]?token|refresh[_-]?token|client[_-]?secret|secret|token|password|passwd|authorization)"?\s*[:=](\s*)"?)([^\s",}&]{4,})"#;

/// The shapes that are the whole match and need no care at the edges.
const TAIL: &[&str] = &[
    r"(?-u:\b)[0-9]{6,12}:[A-Za-z0-9_\-]{30,}",
    r"(?-u:\b)[A-Za-z0-9_\-]{23,28}\.[A-Za-z0-9_\-]{6,7}\.[A-Za-z0-9_\-]{27,}",
    r"(?-u:\b)eyJ[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}",
    r#"-----BEGIN [A-Z ]*PRIVATE KEY-----(?:(?s:.*?)-----END [A-Z ]*PRIVATE KEY-----|[^"'<>\]}]*)"#,
];

struct Patterns {
    plain: Vec<Regex>,
    scheme: Regex,
    keyed: Regex,
    tail: Vec<Regex>,
}

fn patterns() -> &'static Patterns {
    static CELL: OnceLock<Patterns> = OnceLock::new();
    CELL.get_or_init(|| {
        let all = |list: &[&str]| -> Vec<Regex> {
            list.iter()
                .map(|p| Regex::new(p).expect("redaction pattern compiles"))
                .collect()
        };
        Patterns {
            plain: all(PLAIN),
            scheme: Regex::new(SCHEME).expect("redaction pattern compiles"),
            keyed: Regex::new(KEYED).expect("redaction pattern compiles"),
            tail: all(TAIL),
        }
    })
}

fn word_or_dash(c: char) -> bool {
    c.is_ascii_alphanumeric() || c == '_' || c == '-'
}

/// Whether `value` opens with a `Bearer` or `Basic` scheme word and a space.
fn opens_with_scheme(value: &str) -> bool {
    ["bearer", "basic"].iter().any(|scheme| {
        value
            .get(..scheme.len())
            .is_some_and(|head| head.eq_ignore_ascii_case(scheme))
            && value[scheme.len()..]
                .chars()
                .next()
                .is_some_and(char::is_whitespace)
    })
}

/// `text` with the value of every `key: value` pair of a credential key replaced.
fn scrub_keyed(re: &Regex, text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    let mut copied = 0;
    let mut at = 0;
    while let Some(caps) = re.captures_at(text, at) {
        let (Some(whole), Some(key), Some(space), Some(value)) =
            (caps.get(0), caps.get(1), caps.get(2), caps.get(3))
        else {
            break;
        };
        let glued = text[..whole.start()]
            .chars()
            .next_back()
            .is_some_and(word_or_dash);
        if glued
            || opens_with_scheme(&text[value.start()..])
            || !holds_value(key.as_str(), space.as_str(), value.as_str())
        {
            // Not a match here; the next start is one character on.
            at = whole.start()
                + text[whole.start()..]
                    .chars()
                    .next()
                    .map_or(1, char::len_utf8);
            continue;
        }
        out.push_str(&text[copied..whole.start()]);
        out.push_str(key.as_str());
        out.push_str(MASK);
        copied = whole.end();
        at = whole.end();
    }
    out.push_str(&text[copied..]);
    out
}

/// `text` with every known key shape replaced.
pub fn scrub(text: &str) -> String {
    let p = patterns();
    let mut out = text.to_string();
    for re in &p.plain {
        if let std::borrow::Cow::Owned(next) = re.replace_all(&out, MASK) {
            out = next;
        }
    }
    let scheme = |caps: &regex::Captures<'_>| {
        if looks_like_credential(&caps[2]) {
            format!("{}{MASK}", &caps[1])
        } else {
            caps[0].to_string()
        }
    };
    if let std::borrow::Cow::Owned(next) = p.scheme.replace_all(&out, scheme) {
        out = next;
    }
    if p.keyed.is_match(&out) {
        out = scrub_keyed(&p.keyed, &out);
    }
    for re in &p.tail {
        if let std::borrow::Cow::Owned(next) = re.replace_all(&out, MASK) {
            out = next;
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_name_is_secret_by_its_words_and_not_by_letters_inside_one() {
        for secret in [
            "api_key",
            "apiKey",
            "authHeader",
            "access_token",
            "private_key",
            "password",
        ] {
            assert!(secret_name(secret), "{secret}");
        }
        for plain in ["keywords", "author", "certainty", "monkey", "query"] {
            assert!(!secret_name(plain), "{plain}");
        }
    }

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
