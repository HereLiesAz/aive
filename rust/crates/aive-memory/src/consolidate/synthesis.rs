//! What the clerks make summaries with, and how alike two texts are. A summary is made of the text it summarizes, a share of every sentence;
//! nothing writes a claim of its own, and nothing decides which of two texts is right. Lengths are UTF-16 units.

use std::collections::HashMap;
use std::sync::LazyLock;

use regex::Regex;

use super::blend::{blend, shorten};
use super::kt::{lowercase, trim};
use super::sentences::AWB;

/// `String.memorySemanticKey`: trimmed, lowercased, runs of whitespace as one space.
pub fn memory_semantic_key(text: &str) -> String {
    collapse_spaces(&trim(text).to_lowercase())
}

/// `replace(Regex("\\s+"), " ")` with Java's ASCII `\s`.
fn collapse_spaces(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    let mut in_run = false;
    for c in text.chars() {
        if matches!(c, ' ' | '\t' | '\n' | '\u{0B}' | '\u{0C}' | '\r') {
            if !in_run {
                out.push(' ');
            }
            in_run = true;
        } else {
            in_run = false;
            out.push(c);
        }
    }
    out
}

fn re(pattern: String) -> Regex {
    Regex::new(&pattern).expect("the synthesis pattern compiles")
}

// ---------------------------------------------------------------------------------------------
// Summaries.
// ---------------------------------------------------------------------------------------------

/// `MemoryExtractiveSummary.MAX_CHARS`.
pub const SUMMARY_MAX_CHARS: usize = 280;

const SUMMARY_STOPWORDS: &[&str] = &[
    "the", "and", "for", "with", "that", "this", "from", "was", "were", "are", "but", "you",
    "have", "has", "had", "will", "would", "can", "could", "should", "its", "into", "than", "then",
    "there", "their", "they", "them", "which", "what", "when", "where", "who", "how", "all", "any",
    "also", "just", "only", "very", "about", "after", "before", "been", "being",
];

static OUTCOME: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?i){AWB}(?:fail[A-Za-z0-9_]*|error|exception|crash[A-Za-z0-9_]*|pass(?:ed|es)?|succeed[A-Za-z0-9_]*|fixed|resolved|BUILD (?:FAILED|SUCCESSFUL)|decided|chose){AWB}"
    ))
});

fn is_outcome(text: &str) -> bool {
    OUTCOME.is_match(text)
}

static WORD: LazyLock<Regex> = LazyLock::new(|| re(r"\p{L}[\p{L}\p{M}\p{N}_]+".to_string()));

/// The sentence's words of over two letters in lower case, without its function words: each once, in the order it says them.
pub fn content_words(sentence: &str) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for m in WORD.find_iter(&lowercase(sentence)) {
        let word = m.as_str();
        if word.chars().count() > 2
            && !SUMMARY_STOPWORDS.contains(&word)
            && !out.iter().any(|w| w == word)
        {
            out.push(word.to_string());
        }
    }
    out
}

/// Something of every sentence in up to `max_chars` ([`super::blend`]). A sentence's share follows its score: mean content-word probability,
/// more for the first and last sentence and for outcome sentences.
pub fn summarize(sentences: &[String], max_chars: usize) -> Option<String> {
    let mut candidates: Vec<String> = Vec::new();
    let mut seen: std::collections::HashSet<String> = std::collections::HashSet::new();
    for sentence in sentences {
        let t = trim(sentence);
        if !t.is_empty() && seen.insert(t.clone()) {
            candidates.push(t);
        }
    }
    let words: Vec<Vec<String>> = candidates.iter().map(|c| content_words(c)).collect();
    let mut probability: HashMap<String, f64> = HashMap::new();
    let total = words.iter().map(Vec::len).sum::<usize>().max(1);
    for w in words.iter().flatten() {
        *probability.entry(w.clone()).or_insert(0.0) += 1.0 / total as f64;
    }
    let weights: Vec<f64> = (0..candidates.len())
        .map(|i| sentence_score(i, &candidates, &words, &probability))
        .collect();
    let (text, _) = blend(&candidates, &weights, max_chars, " ", &shorten);
    (!text.is_empty()).then_some(text)
}

fn sentence_score(
    i: usize,
    sentences: &[String],
    words: &[Vec<String>],
    p: &HashMap<String, f64>,
) -> f64 {
    if words[i].is_empty() {
        return 0.0;
    }
    let mut sum = 0.0;
    for w in &words[i] {
        sum += p.get(w).copied().unwrap_or(0.0);
    }
    let mut s = sum / words[i].len() as f64;
    if i == 0 {
        s *= 1.5;
    }
    if i == sentences.len() - 1 && i > 0 {
        s *= 1.3;
    }
    if is_outcome(&sentences[i]) {
        s *= 1.3;
    }
    s
}
