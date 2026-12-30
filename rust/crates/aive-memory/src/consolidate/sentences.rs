//! A sentence split that never breaks inside URLs, paths, versions, decimals, dotted
//! identifiers or after common abbreviations. Breaks at `.`/`!`/`?` runs followed by whitespace, and at blank lines.

use std::sync::LazyLock;

use regex::Regex;

use crate::text::{is_space, trim};

/// A word boundary where a word is `[A-Za-z0-9_]`.
pub(crate) const WB: &str = r"(?-u:\b)";
/// ASCII white space, inside a class.
pub(crate) const WS: &str = r" \t\n\x0B\f\r";

/// The spans a sentence does not end in. A file name needs no span of its own: no space follows its dot.
static PROTECTED_SPANS: LazyLock<Regex> = LazyLock::new(|| {
    let w = "A-Za-z0-9_";
    let pattern = [
        format!(r"https?://[^{WS}]*[{w}/=#&%-]"),
        r"`[^`\n]*`".to_string(),
        format!(r"(?:[{w}.@-]+/)+[{w}.@-]*[{w}@-]"),
        format!(r"{WB}v?[0-9]+(?:\.[0-9]+)+{WB}"),
        format!(r"[A-Za-z_$][{w}$]*(?:\.[A-Za-z_$][{w}$]*)+(?:\(\))?"),
        format!(r"{WB}(?:e\.g|i\.e|etc|vs|cf)\."),
    ]
    .join("|");
    Regex::new(&pattern).expect("the protected-span pattern compiles")
});

const SENTENCE_ABBREVIATIONS: &[&str] = &[
    "e.g", "i.e", "etc", "vs", "approx", "cf", "fig", "no", "mr", "mrs", "ms", "dr", "st", "jr",
    "sr", "inc", "ltd", "al", "eg", "ie", "esp", "incl", "min", "max", "sec", "ref",
];

/// Whether the stop after `said` belongs to its last word: an abbreviation, or one letter ("J. Smith").
fn shortens(said: &str) -> bool {
    let word = said
        .rsplit(|c: char| !c.is_alphabetic() && c != '.')
        .next()
        .unwrap_or_default()
        .to_lowercase();
    let mut chars = word.chars();
    let one_letter = matches!((chars.next(), chars.next()), (Some(c), None) if c != '.');
    one_letter || SENTENCE_ABBREVIATIONS.contains(&word.trim_end_matches('.'))
}

/// The sentences of `text`, each as it writes them, without the white space around them.
pub fn memory_sentences(text: &str) -> Vec<&str> {
    let bytes = text.as_bytes();
    let mut spans = PROTECTED_SPANS.find_iter(text).peekable();
    let mut out = Vec::new();
    let mut start = 0;
    let mut at = 0;
    while at < text.len() {
        while spans.next_if(|span| span.end() <= at).is_some() {}
        let protected = spans.peek().is_some_and(|span| span.start() <= at);
        match bytes[at] {
            b'.' | b'!' | b'?' if !protected => {
                let rest = text[at + 1..].trim_start_matches(['.', '!', '?', '"', '\'', ')']);
                let end = text.len() - rest.len();
                if (rest.is_empty() || rest.starts_with(is_space)) && !shortens(&text[start..at]) {
                    out.push(&text[start..end]);
                    start = end;
                }
                at = end;
                continue;
            }
            b'\n' if bytes.get(at + 1) == Some(&b'\n') => {
                out.push(&text[start..at]);
                start = at + 1;
            }
            _ => {}
        }
        at += 1;
    }
    out.push(&text[start..]);
    out.into_iter()
        .map(trim)
        .filter(|sentence| !sentence.is_empty())
        .collect()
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

    #[test]
    fn a_file_name_and_an_initial_do_not_end_a_sentence() {
        assert_eq!(
            memory_sentences(
                "Open my-notes.md, then J. Smith's build-2.gradle. Größe 🎉! `a. b` stays"
            ),
            [
                "Open my-notes.md, then J. Smith's build-2.gradle.",
                "Größe 🎉!",
                "`a. b` stays"
            ]
        );
        assert_eq!(
            memory_sentences("One line\n\nAnother (\"quoted.\") Last"),
            ["One line", "Another (\"quoted.\")", "Last"]
        );
        assert!(memory_sentences(" \n\n ").is_empty());
    }
}
