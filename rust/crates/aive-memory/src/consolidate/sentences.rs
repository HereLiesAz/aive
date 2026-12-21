//! `memorySentences` (`MemorySectioning.kt`): a sentence split that never breaks inside URLs, paths, versions, decimals, dotted
//! identifiers or after common abbreviations. Breaks at `.`/`!`/`?` runs followed by whitespace, and at blank lines.
//!
//! The protected-span pattern is the Kotlin one with `java.util.regex` (Java 21) classes written out: `\w`, `\d`, `\s` and `\b` are
//! ASCII there, so they are spelled as ASCII classes and lookarounds here. Indices are UTF-16 units, as Kotlin's are.

use std::sync::LazyLock;

use fancy_regex::Regex;

use super::kt::{is_whitespace, trim, units};

/// Java's `\b` (ASCII word boundary), as lookarounds, for the patterns that need `fancy-regex` for other reasons.
pub(crate) const WB: &str =
    r"(?:(?<=[A-Za-z0-9_])(?![A-Za-z0-9_])|(?<![A-Za-z0-9_])(?=[A-Za-z0-9_]))";
/// The ASCII word boundary for the `regex` crate: `\b` with Unicode off, so a word is `[A-Za-z0-9_]`.
pub(crate) const AWB: &str = r"(?-u:\b)";
/// Java's `\s` inside a class.
pub(crate) const WS: &str = r" \t\n\x0B\f\r";

static PROTECTED_SPANS: LazyLock<Regex> = LazyLock::new(|| {
    let w = "A-Za-z0-9_";
    let pattern = [
        format!(r"https?://[^{WS}]*[{w}/=#&%-]"),
        r"`[^`\n]*`".to_string(),
        format!(r"(?:[{w}.@-]+/)+[{w}.@-]*[{w}@-]"),
        format!(r"{WB}v?[0-9]+(?:\.[0-9]+)+{WB}"),
        format!(r"{WB}[0-9]+\.[0-9]+{WB}"),
        format!(r"[A-Za-z_$][{w}$]*(?:\.[A-Za-z_$][{w}$]*)+(?:\(\))?"),
        format!(
            r"{WB}[{w}-]+\.[a-z]{{1,5}}{WB}(?=[{WS}]|$|[,;:)]|[\u{{85}}\u{{2028}}\u{{2029}}]$)"
        ),
        format!(r"{WB}(?:e\.g|i\.e|etc|vs|cf)\."),
    ]
    .join("|");
    Regex::new(&pattern).expect("the protected-span pattern compiles")
});

const SENTENCE_ABBREVIATIONS: &[&str] = &[
    "e.g", "i.e", "etc", "vs", "approx", "cf", "fig", "no", "mr", "mrs", "ms", "dr", "st", "jr",
    "sr", "inc", "ltd", "al", "eg", "ie", "esp", "incl", "min", "max", "sec", "ref",
];

fn is_letter(unit: u16) -> bool {
    char::from_u32(unit as u32).is_some_and(char::is_alphabetic)
}

fn text_of(u: &[u16]) -> String {
    String::from_utf16_lossy(u)
}

/// `memorySentences`.
pub fn memory_sentences(text: &str) -> Vec<String> {
    let u = units(text);
    let mut protected = vec![false; u.len()];
    // Match offsets are bytes; Kotlin's ranges are UTF-16 indices.
    let mut at_unit = Vec::with_capacity(text.len() + 1);
    let mut index = 0usize;
    for ch in text.chars() {
        for _ in 0..ch.len_utf8() {
            at_unit.push(index);
        }
        index += ch.len_utf16();
    }
    at_unit.push(index);
    for found in PROTECTED_SPANS.find_iter(text).flatten() {
        for flag in &mut protected[at_unit[found.start()]..at_unit[found.end()]] {
            *flag = true;
        }
    }
    let mut out = Vec::new();
    let mut start = 0usize;
    let mut k = 0usize;
    let push = |out: &mut Vec<String>, from: usize, to: usize| {
        let piece = trim(&text_of(&u[from..to]));
        if !piece.is_empty() {
            out.push(piece);
        }
    };
    while k < u.len() {
        let c = u[k];
        if (c == b'.' as u16 || c == b'!' as u16 || c == b'?' as u16) && !protected[k] {
            let mut end = k + 1;
            while end < u.len() && matches!(u[end], 0x2E | 0x21 | 0x3F | 0x22 | 0x27 | 0x29) {
                end += 1;
            }
            let followed_by_space = end >= u.len() || is_whitespace(u[end]);
            let tail_from = u[start..k]
                .iter()
                .rposition(|&x| !(is_letter(x) || x == b'.' as u16))
                .map_or(start, |p| start + p + 1);
            let word = text_of(&u[tail_from..k]).to_lowercase();
            let abbreviation = SENTENCE_ABBREVIATIONS.contains(&word.trim_end_matches('.'));
            let single_letter = word.encode_utf16().count() == 1
                && word.encode_utf16().next().is_some_and(is_letter);
            if followed_by_space && !abbreviation && !single_letter {
                push(&mut out, start, end);
                start = end;
            }
            k = end;
            continue;
        }
        if c == b'\n' as u16 && k + 1 < u.len() && u[k + 1] == b'\n' as u16 {
            push(&mut out, start, k);
            start = k + 1;
        }
        k += 1;
    }
    push(&mut out, start, u.len());
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn it_splits_at_sentence_ends_and_protects_names() {
        assert_eq!(
            memory_sentences("See https://a.b/cc. Then use foo.bar() now. Dr. Who? Yes!"),
            [
                "See https://a.b/cc.",
                "Then use foo.bar() now.",
                "Dr. Who?",
                "Yes!"
            ]
        );
        assert_eq!(
            memory_sentences("Version 1.2.3 shipped. It is e.g. fine"),
            ["Version 1.2.3 shipped.", "It is e.g. fine"]
        );
    }
}
