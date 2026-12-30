//! The words a memory is found by. This is `memoryIndexTerms` and the tokenizers of `MemoryTool.kt`:
//! the bank's `memory_term` table is written with them and recall counts the words of a memory with them,
//! so both sides must split text the same way.
//!
//! A character is part of a word when it is a letter (`L*`) or a decimal digit (`Nd`) of any script, or is `_` or `-`. A word counts only
//! when longer than one character.

use super::model::{MemoryNode, Metadata};
use std::collections::{BTreeSet, HashMap};
use unicode_general_category::{get_general_category, GeneralCategory as Gc};

/// Bookkeeping metadata whose values are ids, times, counts or scores, not words anyone said (`UNINDEXED_METADATA`).
pub const UNINDEXED_METADATA: &[&str] = &[
    "sourceEpisodeIds",
    "sourceSectionIds",
    "salience",
    "confidence",
    "timeFrom",
    "timeTo",
    "occurrences",
    "recordedAt",
    "episodeAt",
    "sessions",
    "projectId",
    "workflowRunId",
    "taskRunId",
    "roleId",
    "outlineLevel",
    "outlinePath",
    "outlineLeaf",
    "originalSize",
    "rewritePass",
];

fn is_letter(c: char) -> bool {
    matches!(
        get_general_category(c),
        Gc::UppercaseLetter
            | Gc::LowercaseLetter
            | Gc::TitlecaseLetter
            | Gc::ModifierLetter
            | Gc::OtherLetter
    )
}

fn is_word_char(c: char) -> bool {
    c == '_' || c == '-' || is_letter(c) || get_general_category(c) == Gc::DecimalNumber
}

/// The words of `text` in order of first appearance, each with how many times it occurs
/// (`memoryTermCounts`, with the order Kotlin's hash map does not give but a caller may want).
pub fn term_counts_ordered(text: &str) -> Vec<(String, u32)> {
    let mut out: Vec<(String, u32)> = Vec::new();
    let mut at: HashMap<String, usize> = HashMap::new();
    for word in words(text) {
        match at.get(&word) {
            Some(&i) => out[i].1 += 1,
            None => {
                at.insert(word.clone(), out.len());
                out.push((word, 1));
            }
        }
    }
    out
}

/// The words of `text` (`memoryTermCounts` keys), with their counts.
pub fn term_counts(text: &str) -> HashMap<String, u32> {
    let mut counts = HashMap::new();
    for word in words(text) {
        *counts.entry(word).or_insert(0) += 1;
    }
    counts
}

/// Each word of the lowercased `text` longer than one character, in order, repeats included.
fn words(text: &str) -> Vec<String> {
    phrase_words(&text.to_lowercase())
        .into_iter()
        .map(|(word, _)| word)
        .collect()
}

/// The words of `phrase` (lowercase) longer than one character, in order, each with whether it stands whole wherever the phrase does: its first word may
/// be the end of a longer one there, and its last the start.
pub(crate) fn phrase_words(phrase: &str) -> Vec<(String, bool)> {
    let long_enough = |word: &str| word.chars().nth(1).is_some();
    let mut out = Vec::new();
    let mut rest = phrase;
    while let Some(start) = rest.find(is_word_char) {
        let after_start = start > 0 || rest.len() < phrase.len();
        rest = &rest[start..];
        let end = rest.find(|c| !is_word_char(c));
        let word = &rest[..end.unwrap_or(rest.len())];
        if long_enough(word) {
            out.push((word.to_string(), after_start && end.is_some()));
        }
        rest = &rest[word.len()..];
    }
    out
}

/// `String.memoryTerms()`: the distinct words of `text`, in order of first appearance.
pub fn memory_terms(text: &str) -> Vec<String> {
    let mut seen = BTreeSet::new();
    words(text)
        .into_iter()
        .filter(|w| seen.insert(w.clone()))
        .collect()
}

/// `memoryQueryTerms`: the words of a query, as an index of [`memory_index_terms`] holds them.
pub fn memory_query_terms(text: &str) -> BTreeSet<String> {
    words(text).into_iter().collect()
}

/// The metadata values BM25 indexes: everything outside [`UNINDEXED_METADATA`], values joined by a space.
pub fn indexed_metadata_text(metadata: &Metadata) -> String {
    metadata
        .iter()
        .filter(|(k, _)| !UNINDEXED_METADATA.contains(&k.as_str()))
        .map(|(_, v)| v.as_str())
        .collect::<Vec<_>>()
        .join(" ")
}

/// The words a memory is found by: its text and its indexed metadata.
pub fn memory_index_terms(node: &MemoryNode) -> BTreeSet<String> {
    let mut out: BTreeSet<String> = words(&node.text).into_iter().collect();
    out.extend(words(&indexed_metadata_text(&node.metadata)));
    out
}

/// What a tag is matched by: its whole text and each of its words, in lower case.
pub fn tag_words(text: &str) -> Vec<String> {
    let words = query_tokens(text);
    let mut out = vec![words.join(" ")];
    for word in words {
        if word.chars().count() > 1 && !out.contains(&word) {
            out.push(word);
        }
    }
    out.retain(|w| !w.is_empty());
    out
}

/// The words of a query (or a tag) as tags are matched by: split at `[^\p{L}\p{N}_-]+`, over code points.
pub fn query_tokens(text: &str) -> Vec<String> {
    let lower = text.to_lowercase();
    let mut out = Vec::new();
    let mut token = String::new();
    for c in lower.chars() {
        let cat = get_general_category(c);
        let keep = c == '_'
            || c == '-'
            || is_letter(c)
            || matches!(cat, Gc::DecimalNumber | Gc::LetterNumber | Gc::OtherNumber);
        if keep {
            token.push(c);
        } else if !token.is_empty() {
            out.push(std::mem::take(&mut token));
        }
    }
    if !token.is_empty() {
        out.push(token);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn splits_like_kotlin() {
        let counts = term_counts("The build-system's x, a_b and the 2nd; THE end");
        assert_eq!(counts.get("the"), Some(&3));
        assert_eq!(counts.get("build-system"), Some(&1));
        assert_eq!(counts.get("a_b"), Some(&1));
        assert_eq!(counts.get("2nd"), Some(&1));
        assert!(
            !counts.contains_key("x"),
            "a one-character word is not indexed"
        );
        assert!(!counts.contains_key("s"));
    }

    #[test]
    fn ids_times_and_counts_are_not_words_a_memory_is_found_by() {
        let mut metadata = Metadata::default();
        for (key, value) in [
            ("timeFrom", "1735689600000"),
            ("occurrences", "12"),
            ("outlineLeaf", "true"),
            ("workflowRunId", "run-7"),
            ("cues", "gradle,cache"),
        ] {
            metadata.insert(key.into(), value.into());
        }
        assert_eq!(indexed_metadata_text(&metadata), "gradle,cache");
    }

    #[test]
    fn a_letter_of_any_script_is_part_of_a_word() {
        // U+10400 lowercases to U+10428; both are letters outside the Basic Multilingual Plane, and an emoji is none.
        let counts = term_counts("ab\u{10400}cd \u{10400}\u{10400} \u{10400} x\u{1F600}yz");
        let mut words: Vec<&str> = counts.keys().map(String::as_str).collect();
        words.sort_unstable();
        assert_eq!(words, ["ab\u{10428}cd", "yz", "\u{10428}\u{10428}"]);
    }

    #[test]
    fn the_ends_of_a_phrase_may_be_parts_of_longer_words() {
        let words = phrase_words("art of the build");
        let whole: Vec<(&str, bool)> = words.iter().map(|(w, b)| (w.as_str(), *b)).collect();
        assert_eq!(
            whole,
            [
                ("art", false),
                ("of", true),
                ("the", true),
                ("build", false)
            ]
        );
        assert!(phrase_words(" build ")[0].1);
    }

    #[test]
    fn a_tag_is_matched_by_its_text_and_its_words() {
        assert_eq!(tag_words("Build cache"), ["build cache", "build", "cache"]);
        assert_eq!(tag_words("café"), ["café"]);
    }
}
