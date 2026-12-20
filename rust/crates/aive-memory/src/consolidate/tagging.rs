//! The keyphrase and verb-list tagging rules of `ProgrammaticMemoryClerks.kt`: what the noun and verb clerks fall back to when the language
//! resources are not loaded (RAKE-style keyphrases, a bounded action vocabulary), and the YAKE-style importance that ranks a tag.

use std::collections::{HashMap, HashSet};
use std::sync::LazyLock;

use fancy_regex::Regex;

use super::code_semantics::extract_code_semantic_hints;
use super::kt::{is_upper, len16, lowercase, trim, units};
use super::lexical::resolve_verb;
use super::synthesis::memory_semantic_key;

static WORD: LazyLock<Regex> =
    LazyLock::new(|| Regex::new("[A-Za-z][A-Za-z0-9_'-]*").expect("compiles"));
static PHRASE_BOUNDARY: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r#"[.,;:!?()\[\]{}"`\n]+"#).expect("compiles"));

const STOPWORDS: &[&str] = &[
    "a", "an", "the", "of", "to", "in", "on", "at", "for", "with", "and", "or", "is", "are", "was",
    "were", "be", "been", "being", "by", "as", "it", "its", "that", "this", "these", "those",
    "from", "into", "than", "then", "so", "not", "no", "do", "does", "did", "has", "have", "had",
    "will", "would", "can", "could", "should", "may", "might", "must", "we", "you", "i", "they",
    "he", "she", "them", "our", "your", "their", "my", "me", "us", "if", "but", "also", "just",
    "only", "very", "any", "all", "each", "some", "more", "most", "other", "such", "about", "over",
    "under", "after", "before", "when", "where", "which", "who", "what", "why", "how", "there",
    "here", "now", "still", "yet", "via", "per", "out", "up", "down", "off",
];

const GENERAL_VERBS: &[&str] = &[
    "add",
    "change",
    "move",
    "rename",
    "refactor",
    "configure",
    "install",
    "uninstall",
    "migrate",
    "implement",
    "replace",
    "investigate",
    "debug",
    "document",
    "review",
    "approve",
    "reject",
    "decide",
    "prefer",
    "choose",
    "fix",
    "fail",
    "break",
    "require",
    "use",
    "need",
    "enable",
    "disable",
    "open",
    "close",
    "start",
    "stop",
    "restart",
    "retry",
    "revert",
    "restore",
    "split",
    "combine",
    "extract",
    "inline",
    "export",
    "import",
    "measure",
    "benchmark",
    "profile",
    "train",
    "quantize",
    "download",
    "upload",
    "sign",
    "verify",
    "report",
];

const GENERAL_VERB_FORMS: &[(&str, &str)] = &[
    ("broke", "break"),
    ("broken", "break"),
    ("chose", "choose"),
    ("chosen", "choose"),
    ("made", "make"),
    ("found", "find"),
    ("kept", "keep"),
    ("left", "leave"),
    ("began", "start"),
];

const DETACHMENT: &[(&str, &str)] = &[
    ("ies", "y"),
    ("ed", "e"),
    ("ed", ""),
    ("ing", "e"),
    ("ing", ""),
    ("es", ""),
    ("s", ""),
];

/// `generalVerbLemma`.
pub fn general_verb_lemma(word: &str) -> Option<String> {
    let lower = lowercase(word);
    if GENERAL_VERBS.contains(&lower.as_str()) {
        return Some(lower);
    }
    if let Some((_, to)) = GENERAL_VERB_FORMS.iter().find(|(from, _)| *from == lower) {
        return Some((*to).to_string());
    }
    for (suffix, replacement) in DETACHMENT {
        if len16(&lower) > suffix.len() + 2 && lower.ends_with(suffix) {
            let candidate = format!("{}{replacement}", &lower[..lower.len() - suffix.len()]);
            if GENERAL_VERBS.contains(&candidate.as_str()) {
                return Some(candidate);
            }
        }
    }
    None
}

/// `String.nounTags`: code entities, then RAKE-style keyphrases, one per semantic key.
pub fn noun_tags(text: &str, max_keyphrases: usize) -> Vec<String> {
    let mut all: Vec<String> = extract_code_semantic_hints(text)
        .noun_candidates
        .iter()
        .map(|c| trim(c))
        .filter(|c| (2..=80).contains(&len16(c)))
        .collect();
    all.extend(keyphrases(text, max_keyphrases));
    let mut seen = HashSet::new();
    all.retain(|t| seen.insert(memory_semantic_key(t)));
    all
}

/// `String.verbTags`: code actions, then every word the rule lexicon or the general verbs know, lowercased and distinct.
pub fn verb_tags(text: &str) -> Vec<String> {
    let mut all = extract_code_semantic_hints(text).verb_candidates;
    for m in WORD.find_iter(text).flatten() {
        if let Some(lemma) = resolve_verb(m.as_str()).or_else(|| general_verb_lemma(m.as_str())) {
            all.push(lemma);
        }
    }
    let mut seen = HashSet::new();
    all.into_iter()
        .map(|t| lowercase(&t))
        .filter(|t| seen.insert(t.clone()))
        .collect()
}

/// `String.keyphrases`: runs of content words between stopwords, verbs and punctuation, scored by degree.
pub fn keyphrases(text: &str, max: usize) -> Vec<String> {
    let mut phrases: Vec<Vec<String>> = Vec::new();
    let mut fragments: Vec<&str> = Vec::new();
    let mut from = 0;
    for m in PHRASE_BOUNDARY.find_iter(text).flatten() {
        fragments.push(&text[from..m.start()]);
        from = m.end();
    }
    fragments.push(&text[from..]);
    for fragment in fragments {
        let mut run: Vec<String> = Vec::new();
        for m in WORD.find_iter(fragment).flatten() {
            let word = m.as_str();
            let lower = lowercase(word);
            let boundary = STOPWORDS.contains(&lower.as_str())
                || len16(word) < 3
                || general_verb_lemma(word).is_some()
                || resolve_verb(word).is_some();
            if boundary {
                if !run.is_empty() {
                    phrases.push(std::mem::take(&mut run));
                }
            } else {
                run.push(word.to_string());
                if run.len() == 3 {
                    phrases.push(std::mem::take(&mut run));
                }
            }
        }
        if !run.is_empty() {
            phrases.push(run);
        }
    }
    if phrases.is_empty() {
        return Vec::new();
    }
    let mut frequency: HashMap<String, i32> = HashMap::new();
    let mut degree: HashMap<String, i32> = HashMap::new();
    for phrase in &phrases {
        for word in phrase {
            let key = lowercase(word);
            *frequency.entry(key.clone()).or_insert(0) += 1;
            *degree.entry(key).or_insert(0) += phrase.len() as i32;
        }
    }
    let mut scored: Vec<(String, f64)> = Vec::new();
    let mut seen = HashSet::new();
    for phrase in &phrases {
        let joined = phrase.join(" ");
        let score = phrase.iter().fold(0.0, |sum, word| {
            let key = lowercase(word);
            sum + f64::from(degree[&key]) / f64::from(frequency[&key])
        });
        if seen.insert(lowercase(&joined)) {
            scored.push((joined, score));
        }
    }
    scored.sort_by(|a, b| b.1.total_cmp(&a.1));
    scored.into_iter().take(max).map(|(t, _)| t).collect()
}

/// `keyphraseImportance`: YAKE-style importance of a tag (Campos et al., 2020), higher first, from statistics of the packet alone: spread
/// (share of sections it occurs in), casing (capitalised, acronym or identifier text earns 0.5), and position, damped by
/// `ln(ln(3 + first section index))` so early mentions lead.
pub fn keyphrase_importance(text: &str, sections: &[i32], section_count: usize) -> f64 {
    if sections.is_empty() {
        return 0.0;
    }
    let distinct: HashSet<i32> = sections.iter().copied().collect();
    let spread = distinct.len() as f64 / section_count.max(1) as f64;
    let casing = if units(text).iter().any(|&u| is_upper(u))
        || text.contains('_')
        || text.contains('.')
        || text.contains('/')
    {
        0.5
    } else {
        0.0
    };
    let first = *sections.iter().min().expect("not empty");
    let position = (3.0 + f64::from(first)).ln().ln();
    (spread + casing) / position
}

/// Tag node metadata written by the programmatic tagger.
pub const TAG_ALIASES: &str = "aliases";
pub const TAG_IMPLIED_BY: &str = "impliedBy";
pub const TAG_SENSE: &str = "sense";
pub const TAG_NEGATED: &str = "negated";
pub const TAG_OBJECTS: &str = "objectKeys";
pub const TAG_PHRASES: &str = "objectPhrases";
pub const TAG_SPANS: &str = "objectSpans";
pub const TAG_SENTENCES: &str = "objectSentences";
/// Phrase node metadata: where in the source the pair was read.
pub const PHRASE_SPAN: &str = "span";
