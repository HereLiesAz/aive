//! The words a memory is found by. This is `memoryIndexTerms` and the tokenizers of `MemoryTool.kt`:
//! the bank's `memory_term` table is written with them and recall's BM25 postings are built from them,
//! so both sides must split text the same way.
//!
//! Kotlin walks UTF-16 code units: a unit is part of a word when `Char.isLetterOrDigit()` (a letter
//! `L*` or a decimal digit `Nd`), or is `_` or `-`; a surrogate half is never one, so a supplementary
//! letter breaks a word. A word counts only when longer than one unit.

use super::model::{MemoryNode, Metadata};
use std::collections::{BTreeSet, HashMap};
use unicode_general_category::{get_general_category, GeneralCategory as Gc};

/// Metadata key of a tag's alias list.
pub const TAG_ALIASES: &str = "aliases";
/// Metadata key of a tag's trigger keywords (`term:weight|term:weight`).
pub const TAG_KEYWORDS: &str = "keywords";
/// Metadata key naming a tag's concept key.
pub const TAG_KEY: &str = "conceptKey";
/// Metadata key of the memories that imply a tag.
pub const TAG_IMPLIED_BY: &str = "impliedBy";
/// Metadata key of a tag's word sense.
pub const TAG_SENSE: &str = "sense";
/// Metadata key of a tag's object keys.
pub const TAG_OBJECTS: &str = "objectKeys";

/// Bookkeeping metadata whose values are ids, provenance or scores, not content (`UNINDEXED_METADATA`).
pub const UNINDEXED_METADATA: &[&str] = &[
    "microAgentRole",
    "semanticSource",
    "salienceFeatures",
    TAG_KEY,
    TAG_SENSE,
    TAG_IMPLIED_BY,
    TAG_OBJECTS,
    TAG_ALIASES,
    TAG_KEYWORDS,
    "sourceEpisodeIds",
    "sourceSectionIds",
    "representative",
    "appendedFrom",
    "salience",
    "confidence",
    "collapsedRepeatedLines",
    "nearDuplicatesDropped",
    "summaryMethod",
    "taxonomy",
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

fn is_word_unit(unit: u16) -> bool {
    if (0xD800..=0xDFFF).contains(&unit) {
        return false;
    }
    let Some(c) = char::from_u32(unit as u32) else {
        return false;
    };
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

/// Each word of the lowercased `text` longer than one unit, in order, repeats included.
fn words(text: &str) -> Vec<String> {
    let lower = text.to_lowercase();
    let mut out = Vec::new();
    let mut token: Vec<u16> = Vec::new();
    let flush = |token: &mut Vec<u16>, out: &mut Vec<String>| {
        if token.len() > 1 {
            if let Ok(s) = String::from_utf16(token) {
                out.push(s);
            }
        }
        token.clear();
    };
    for unit in lower.encode_utf16() {
        if is_word_unit(unit) {
            token.push(unit);
        } else {
            flush(&mut token, &mut out);
        }
    }
    flush(&mut token, &mut out);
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

/// `MemoryTagKeywords.decode`: `term:weight` entries split on `|`; an entry without a parsable weight is skipped.
pub fn decode_tag_keywords(value: Option<&str>) -> Vec<(String, f32)> {
    value
        .unwrap_or("")
        .split('|')
        .filter_map(|entry| {
            let at = entry.rfind(':')?;
            if at == 0 {
                return None;
            }
            let weight: f32 = entry[at + 1..].parse().ok()?;
            Some((entry[..at].to_string(), weight))
        })
        .collect()
}

/// `memoryIndexTerms`: the words a memory is found by (its text, its tag aliases, its indexed
/// metadata, and the words of its stored keywords).
pub fn memory_index_terms(node: &MemoryNode) -> BTreeSet<String> {
    let mut out: BTreeSet<String> = BTreeSet::new();
    out.extend(words(&node.text));
    out.extend(words(
        node.metadata
            .get(TAG_ALIASES)
            .map(String::as_str)
            .unwrap_or(""),
    ));
    out.extend(words(&indexed_metadata_text(&node.metadata)));
    let keywords = decode_tag_keywords(node.metadata.get(TAG_KEYWORDS).map(String::as_str));
    out.extend(words(
        &keywords
            .iter()
            .map(|k| k.0.as_str())
            .collect::<Vec<_>>()
            .join(" "),
    ));
    out
}

/// The query-token split of `MemoryRecallIndex.keywordMatches` (`[^\p{L}\p{N}_-]+`), over code points.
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
        assert!(!counts.contains_key("x"), "a one-unit word is not indexed");
        assert!(!counts.contains_key("s"));
    }

    #[test]
    fn a_supplementary_letter_breaks_a_word() {
        // U+1D4D0 (a mathematical letter) is a surrogate pair in UTF-16: Kotlin's isLetterOrDigit is false for each half.
        let counts = term_counts("ab\u{1D4D0}cd");
        assert!(counts.contains_key("ab") && counts.contains_key("cd"));
    }

    #[test]
    fn keywords_decode_and_skip_bad_entries() {
        let k = decode_tag_keywords(Some("build:0.90|ci pipeline:0.50|:0.3|nope|x:abc"));
        assert_eq!(
            k,
            vec![("build".to_string(), 0.9), ("ci pipeline".to_string(), 0.5)]
        );
    }
}
