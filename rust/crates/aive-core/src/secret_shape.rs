//! Whether the text after a credential's name reads as a value or as code. The rules of Kotlin's one redactor
//! (`control/ControlRedaction.kt`), shared by the two Rust ports of it.

const CODE_WORDS: &[&str] = &[
    "null",
    "none",
    "nil",
    "true",
    "false",
    "undefined",
    "str",
    "string",
    "int",
    "bool",
    "boolean",
    "bytes",
    "any",
];

fn ident_len(s: &str) -> usize {
    let mut chars = s.char_indices();
    match chars.next() {
        Some((_, c)) if c.is_ascii_alphabetic() || c == '_' => {}
        _ => return 0,
    }
    chars
        .find(|(_, c)| !(c.is_ascii_alphanumeric() || *c == '_'))
        .map_or(s.len(), |(i, _)| i)
}

/// `value` read as an identifier chain: how many names it has, and what follows them.
fn chain(value: &str) -> (usize, &str) {
    let mut len = ident_len(value);
    if len == 0 {
        return (0, value);
    }
    let mut names = 1;
    loop {
        let rest = &value[len..];
        let next = ["?.", "!!.", ".", "::", "->"].iter().find_map(|sep| {
            let after = rest.strip_prefix(sep)?;
            let n = ident_len(after);
            (n > 0).then_some(sep.len() + n)
        });
        let Some(n) = next else {
            return (names, rest);
        };
        len += n;
        names += 1;
    }
}

/// Whether an assignment assigns a value rather than code that reads one (a call, a variable, a type, a placeholder).
/// `before` is the name, separator and any opening quote; `space` the blank after the separator; `raw` what follows.
pub fn holds_value(before: &str, space: &str, raw: &str) -> bool {
    let quoted = before.ends_with('"') || raw.starts_with('\'') || raw.starts_with('`');
    let value = raw.trim_start_matches(['\'', '`']);
    if value.starts_with(['$', '<', '{']) || value.starts_with("[redacted]") {
        return false;
    }
    if quoted {
        return true;
    }
    let (names, rest) = chain(value);
    let after_marks = rest.trim_start_matches(['?', '!']);
    if names > 0 && rest.len() - after_marks.len() <= 2 && after_marks.starts_with(['(', '[', '<'])
    {
        return false;
    }
    let spaced = !space.is_empty();
    let core = value.trim_end_matches([';', ')', ']', '?', '!']);
    if names > 1 && rest.chars().all(|c| "?!;)]".contains(c)) {
        return !(spaced || core != value);
    }
    if core.is_empty() || !core.chars().all(|c| c.is_ascii_alphabetic() || c == '_') {
        return true;
    }
    !(spaced || core != value || CODE_WORDS.contains(&core.to_ascii_lowercase().as_str()))
}

/// Whether what follows `Bearer` or `Basic` reads as a credential and not as the next word of a sentence.
pub fn looks_like_credential(value: &str) -> bool {
    let core = value.trim_end_matches(['.', '-']);
    core.chars()
        .any(|c| c.is_ascii_digit() || "+/=._~".contains(c))
        || core.chars().skip(1).any(char::is_uppercase)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn code_is_not_a_value() {
        for (space, raw) in [
            (" ", "request.header(name)"),
            (" ", "env("),
            (" ", "token"),
            (" ", "os.environ["),
            (" ", "String?"),
            (" ", "config.apiKey"),
            ("", "null"),
        ] {
            assert!(!holds_value("token =", space, raw), "{raw}");
        }
        for (space, raw) in [
            ("", "abcdefghijklmnop"),
            ("", "hunter2hunter2"),
            ("", "ya29.a0AfB_byC"),
            (" ", "k-1234567890"),
        ] {
            assert!(holds_value("token=", space, raw), "{raw}");
        }
        assert!(holds_value(r#"password":""#, "", "hunter"));
        assert!(!looks_like_credential("authentication."));
        assert!(looks_like_credential("dXNlcjpwYXNz"));
    }
}
