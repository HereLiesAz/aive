//! `MemoryLexicalSemantics.kt`: `RuleBasedMemoryLexicon.resolveVerb` (a verb only when its normalized form belongs to the bounded action
//! vocabulary Aive already treats as meaningful; [`resolve_verb`] keeps only the lemma) and `MemoryLexicalAnalyzer.analyze` ([`lexical_features`]:
//! the deterministic features the lexical associator groups memories by).

use super::kt::{is_blank, lowercase, trim, units};
use super::synthesis::memory_semantic_key as semantic_key;

const VERB_DETACHMENT_RULES: &[(&str, &str)] = &[
    ("ies", "y"),
    ("es", "e"),
    ("es", ""),
    ("ed", "e"),
    ("ed", ""),
    ("ing", "e"),
    ("ing", ""),
    ("s", ""),
];

const ACTION_NORMALIZATION: &[(&str, &str)] = &[
    ("wrote", "write"),
    ("written", "write"),
    ("sent", "send"),
    ("built", "build"),
    ("ran", "run"),
    ("read", "read"),
    ("saved", "persist"),
    ("saving", "persist"),
    ("saves", "persist"),
    ("persisted", "persist"),
    ("persists", "persist"),
    ("removed", "delete"),
    ("removes", "delete"),
    ("deleted", "delete"),
    ("deletes", "delete"),
    ("fetched", "fetch"),
    ("fetches", "fetch"),
    ("got", "fetch"),
    ("gets", "fetch"),
    ("verified", "verify"),
    ("verifies", "verify"),
];

const CANONICAL_ACTIONS: &[&str] = &[
    "create",
    "build",
    "compile",
    "assemble",
    "generate",
    "read",
    "fetch",
    "load",
    "receive",
    "download",
    "write",
    "update",
    "save",
    "persist",
    "serialize",
    "upload",
    "send",
    "delete",
    "remove",
    "parse",
    "deserialize",
    "decode",
    "encode",
    "map",
    "filter",
    "sort",
    "transform",
    "validate",
    "test",
    "verify",
    "lint",
    "check",
    "merge",
    "commit",
    "checkout",
    "rebase",
    "push",
    "pull",
    "deploy",
    "release",
    "run",
];

fn is_letter_or_digit_or_mark(unit: u16) -> bool {
    super::text_clerks::is_letter_or_digit(unit) || unit == b'_' as u16 || unit == b'-' as u16
}

/// `String.memoryLexicalToken`: lowercased, trimmed of anything that is not a letter, digit, `_` or `-`; `None` when nothing is left.
fn lexical_token(word: &str) -> Option<String> {
    let lower = lowercase(&trim(word));
    let u = units(&lower);
    let start = u.iter().position(|&c| is_letter_or_digit_or_mark(c))?;
    let end = u.iter().rposition(|&c| is_letter_or_digit_or_mark(c))? + 1;
    let token = String::from_utf16_lossy(&u[start..end]);
    (!is_blank(&token)).then_some(token)
}

fn normalize_known_action(value: &str) -> Option<String> {
    let lower = semantic_key(value);
    if let Some((_, to)) = ACTION_NORMALIZATION.iter().find(|(from, _)| *from == lower) {
        return Some((*to).to_string());
    }
    if CANONICAL_ACTIONS.contains(&lower.as_str()) {
        return Some(lower);
    }
    for (suffix, replacement) in VERB_DETACHMENT_RULES {
        if lower.encode_utf16().count() > suffix.len() + 1 && lower.ends_with(suffix) {
            let candidate = format!("{}{replacement}", &lower[..lower.len() - suffix.len()]);
            if CANONICAL_ACTIONS.contains(&candidate.as_str()) {
                return Some(candidate);
            }
        }
    }
    None
}

/// `RuleBasedMemoryLexicon.resolveVerb(word, context)?.lemma`.
pub fn resolve_verb(word: &str) -> Option<String> {
    normalize_known_action(&lexical_token(word)?)
}

const STOPWORDS: &[&str] = &[
    "a", "an", "the", "of", "to", "in", "on", "at", "for", "with", "and", "or", "is", "are", "was",
    "were", "be", "been", "being", "by", "as", "it", "its", "that", "this", "from", "into", "than",
    "then", "so", "not", "no", "do", "does", "did", "has", "have", "had", "will", "would", "can",
    "could", "should", "may", "might", "we", "you", "i", "they", "he", "she", "them", "our",
];

/// `MemoryLexicalFeatureKind`, in declaration order.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum FeatureKind {
    NounLemma,
    NounSense,
    VerbLemma,
    VerbSense,
    VerbClass,
    CodeEntity,
    CodeAction,
    SubjectVerb,
    VerbObject,
    SubjectVerbObject,
}

impl FeatureKind {
    pub fn name(self) -> &'static str {
        match self {
            FeatureKind::NounLemma => "NounLemma",
            FeatureKind::NounSense => "NounSense",
            FeatureKind::VerbLemma => "VerbLemma",
            FeatureKind::VerbSense => "VerbSense",
            FeatureKind::VerbClass => "VerbClass",
            FeatureKind::CodeEntity => "CodeEntity",
            FeatureKind::CodeAction => "CodeAction",
            FeatureKind::SubjectVerb => "SubjectVerb",
            FeatureKind::VerbObject => "VerbObject",
            FeatureKind::SubjectVerbObject => "SubjectVerbObject",
        }
    }

    /// `semanticAssociationBaseWeight`.
    pub fn base_weight(self) -> f32 {
        match self {
            FeatureKind::CodeEntity => 0.94,
            FeatureKind::CodeAction => 0.90,
            FeatureKind::NounSense => 0.90,
            FeatureKind::VerbSense => 0.92,
            FeatureKind::SubjectVerbObject => 0.86,
            FeatureKind::VerbObject => 0.80,
            FeatureKind::SubjectVerb => 0.74,
            FeatureKind::VerbClass => 0.72,
            FeatureKind::VerbLemma => 0.70,
            FeatureKind::NounLemma => 0.58,
        }
    }
}

/// `MemoryLexicalFeature`.
#[derive(Debug, Clone, PartialEq)]
pub struct Feature {
    pub kind: FeatureKind,
    pub value: String,
    pub confidence: f32,
}

/// Kotlin's `linkedSetOf<MemoryLexicalFeature>()`: insertion order, a data-class equal feature kept once.
fn add_feature(features: &mut Vec<Feature>, kind: FeatureKind, value: String, confidence: f32) {
    let feature = Feature {
        kind,
        value,
        confidence,
    };
    let seen = features.iter().any(|f| {
        f.kind == feature.kind
            && f.value == feature.value
            && f.confidence.to_bits() == feature.confidence.to_bits()
    });
    if !seen {
        features.push(feature);
    }
}

/// `MEMORY_WORD`: `[A-Za-z][A-Za-z0-9_-]*`, left to right, non-overlapping.
fn memory_words(text: &str) -> Vec<&str> {
    let bytes = text.as_bytes();
    let mut words = Vec::new();
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i].is_ascii_alphabetic() {
            let start = i;
            i += 1;
            while i < bytes.len()
                && (bytes[i].is_ascii_alphanumeric() || bytes[i] == b'_' || bytes[i] == b'-')
            {
                i += 1;
            }
            words.push(&text[start..i]);
        } else {
            i += 1;
        }
    }
    words
}

fn conservative_noun_lemma(value: &str) -> String {
    let n = len16_ascii(value);
    let drop = |k: usize| value[..value.len() - k].to_string();
    if n > 5 && value.ends_with("ies") {
        format!("{}y", drop(3))
    } else if (n > 5 && (value.ends_with("ches") || value.ends_with("shes")))
        || (n > 4 && (value.ends_with("xes") || value.ends_with("zes")))
    {
        drop(2)
    } else if n > 4 && value.ends_with('s') && !value.ends_with("ss") && !value.ends_with("us") {
        drop(1)
    } else {
        value.to_string()
    }
}

/// A token is ASCII (it came from `MEMORY_WORD`), so bytes are UTF-16 units.
fn len16_ascii(s: &str) -> usize {
    s.len()
}

fn action_family(lemma: &str) -> &'static str {
    match lemma {
        "create" | "build" | "compile" | "assemble" | "generate" => "creation",
        "read" | "fetch" | "load" | "receive" | "download" => "acquisition",
        "write" | "update" | "save" | "persist" | "serialize" | "upload" | "send" => "persistence",
        "delete" | "remove" => "deletion",
        "parse" | "deserialize" | "decode" | "map" | "filter" | "sort" | "transform" => {
            "transformation"
        }
        "validate" | "test" | "verify" | "lint" | "check" => "validation",
        "merge" | "commit" | "checkout" | "rebase" | "push" | "pull" => "source-control",
        "deploy" | "release" => "deployment",
        _ => "action",
    }
}

/// `RuleBasedMemoryLexicon.resolveNoun(word, _)?.lemma`; the confidence is always `0.72`.
fn rule_resolve_noun(word: &str) -> Option<String> {
    let normalized = lexical_token(word)?;
    if STOPWORDS.contains(&normalized.as_str())
        || normalized.len() < 3
        || normalized.bytes().all(|b| b.is_ascii_digit())
    {
        return None;
    }
    Some(conservative_noun_lemma(&normalized))
}

const NOUN_CONFIDENCE: f32 = 0.72;
const VERB_CONFIDENCE: f32 = 0.94;
const CODE_CONFIDENCE: f32 = 0.99;

fn is_content_word(word: &str) -> bool {
    lexical_token(word).is_some_and(|t| !STOPWORDS.contains(&t.as_str()))
}

/// `parseMemorySvo`: the first known verb with a content word on each side; the nearest on the left, the last on the right.
fn svo(words: &[&str], lexicon: &dyn Lexicon) -> Option<(String, String, String)> {
    if words.len() < 3 {
        return None;
    }
    for index in 1..words.len() - 1 {
        let Some(verb) = lexicon.resolve_verb(words[index], "").map(|s| s.lemma) else {
            continue;
        };
        let Some(subject) = words[..index].iter().rev().find(|w| is_content_word(w)) else {
            continue;
        };
        let Some(object) = words[index + 1..].iter().rev().find(|w| is_content_word(w)) else {
            continue;
        };
        return Some((subject.to_string(), verb, object.to_string()));
    }
    None
}

/// `MemoryLexicalAnalyzer.analyze(text).features` with the built-in lexicon, in Kotlin's set order.
pub fn lexical_features(text: &str) -> Vec<Feature> {
    lexical_features_with(text, &RuleBased)
}

/// What a lexicon says of one word (`MemoryLexicalSense`): a lemma, optionally a stable sense id (a WordNet synset) and a coarse class.
#[derive(Debug, Clone, PartialEq)]
pub struct Sense {
    pub lemma: String,
    pub sense_id: Option<String>,
    pub semantic_class: Option<String>,
    pub confidence: f32,
}

/// `MemoryLexicon`: the seam a richer (WordNet/VerbNet-derived) backend plugs into. The lexical associator takes any of these.
pub trait Lexicon {
    fn resolve_noun(&self, word: &str, context: &str) -> Option<Sense>;
    fn resolve_verb(&self, word: &str, context: &str) -> Option<Sense>;
}

/// `RuleBasedMemoryLexicon`: the bounded technical-action vocabulary and light noun morphology.
#[derive(Debug, Clone, Copy, Default)]
pub struct RuleBased;

impl Lexicon for RuleBased {
    fn resolve_noun(&self, word: &str, _context: &str) -> Option<Sense> {
        Some(Sense {
            lemma: rule_resolve_noun(word)?,
            sense_id: None,
            semantic_class: None,
            confidence: NOUN_CONFIDENCE,
        })
    }

    fn resolve_verb(&self, word: &str, _context: &str) -> Option<Sense> {
        let lemma = resolve_verb(word)?;
        Some(Sense {
            semantic_class: Some(action_family(&lemma).to_string()),
            lemma,
            sense_id: None,
            confidence: VERB_CONFIDENCE,
        })
    }
}

/// `MemoryLexicalAnalyzer(lexicon).analyze(text).features`.
pub fn lexical_features_with(text: &str, lexicon: &dyn Lexicon) -> Vec<Feature> {
    let mut features: Vec<Feature> = Vec::new();
    if is_blank(text) {
        return features;
    }
    let code = super::code_semantics::extract_code_semantic_hints(text);
    for candidate in &code.noun_candidates {
        let trimmed = trim(candidate);
        if !trimmed.is_empty() {
            add_feature(
                &mut features,
                FeatureKind::CodeEntity,
                semantic_key(&trimmed),
                CODE_CONFIDENCE,
            );
        }
    }
    for candidate in &code.verb_candidates {
        let normalized =
            normalize_known_action(candidate).unwrap_or_else(|| semantic_key(candidate));
        add_feature(
            &mut features,
            FeatureKind::CodeAction,
            normalized,
            CODE_CONFIDENCE,
        );
    }
    let words = memory_words(text);
    for word in &words {
        if let Some(sense) = lexicon.resolve_noun(word, text) {
            add_feature(
                &mut features,
                FeatureKind::NounLemma,
                sense.lemma,
                sense.confidence,
            );
            if let Some(id) = sense.sense_id {
                add_feature(&mut features, FeatureKind::NounSense, id, sense.confidence);
            }
        }
        if let Some(sense) = lexicon.resolve_verb(word, text) {
            add_feature(
                &mut features,
                FeatureKind::VerbLemma,
                sense.lemma,
                sense.confidence,
            );
            if let Some(id) = sense.sense_id {
                add_feature(&mut features, FeatureKind::VerbSense, id, sense.confidence);
            }
            if let Some(class) = sense.semantic_class {
                add_feature(
                    &mut features,
                    FeatureKind::VerbClass,
                    class,
                    sense.confidence,
                );
            }
        }
    }
    if let Some((subject, verb, object)) = svo(&words, lexicon) {
        let (s, v, o) = (
            semantic_key(&subject),
            semantic_key(&verb),
            semantic_key(&object),
        );
        add_feature(
            &mut features,
            FeatureKind::SubjectVerb,
            format!("{s}|{v}"),
            0.72,
        );
        add_feature(
            &mut features,
            FeatureKind::VerbObject,
            format!("{v}|{o}"),
            0.78,
        );
        add_feature(
            &mut features,
            FeatureKind::SubjectVerbObject,
            format!("{s}|{v}|{o}"),
            0.84,
        );
    }
    features
}

/// `String.memoryLexicalTerms()`: the lemmas, code entities and code actions of `text`, each once, in feature order.
pub fn lexical_terms(text: &str) -> Vec<String> {
    let mut terms: Vec<String> = Vec::new();
    for f in lexical_features(text) {
        if matches!(
            f.kind,
            FeatureKind::NounLemma
                | FeatureKind::VerbLemma
                | FeatureKind::CodeEntity
                | FeatureKind::CodeAction
        ) && !terms.contains(&f.value)
        {
            terms.push(f.value);
        }
    }
    terms
}

/// `MemoryLexicalPairEvidence`: the strongest decisive feature two texts share.
#[derive(Debug, Clone, PartialEq)]
pub struct PairEvidence {
    pub kind: FeatureKind,
    pub value: String,
    pub weight: f32,
}

const MIN_STRONG_PAIR_WEIGHT: f32 = 0.72;

fn is_decisive_code_entity(value: &str) -> bool {
    value.encode_utf16().count() >= 6
        || value
            .chars()
            .any(|c| matches!(c, '.' | '/' | '_' | ':' | '#' | '('))
}

fn can_suppress_embedding(f: &Feature) -> bool {
    match f.kind {
        FeatureKind::CodeEntity => is_decisive_code_entity(&f.value),
        FeatureKind::NounSense
        | FeatureKind::VerbSense
        | FeatureKind::SubjectVerbObject
        | FeatureKind::VerbObject => true,
        _ => false,
    }
}

/// `strongestMemoryLexicalPairEvidence(left, right, lexicon)`: of the left text's decisive features the right one also has, the heaviest (the
/// first of equals), `base weight * min(confidences)` at least `0.72`.
pub fn strongest_pair_evidence(
    left: &str,
    right: &str,
    lexicon: &dyn Lexicon,
) -> Option<PairEvidence> {
    let left_features = lexical_features_with(left, lexicon);
    let mut right_by_key: std::collections::HashMap<(FeatureKind, String), f32> =
        std::collections::HashMap::new();
    for f in lexical_features_with(right, lexicon) {
        right_by_key.insert((f.kind, f.value), f.confidence);
    }
    let mut best: Option<PairEvidence> = None;
    for f in left_features.iter().filter(|f| can_suppress_embedding(f)) {
        let Some(&other) = right_by_key.get(&(f.kind, f.value.clone())) else {
            continue;
        };
        let confidence = if f.confidence <= other {
            f.confidence
        } else {
            other
        };
        let weight = (f.kind.base_weight() * confidence).clamp(0.0, 1.0);
        if weight < MIN_STRONG_PAIR_WEIGHT {
            continue;
        }
        if best.as_ref().is_none_or(|b| weight > b.weight) {
            best = Some(PairEvidence {
                kind: f.kind,
                value: f.value.clone(),
                weight,
            });
        }
    }
    best
}
