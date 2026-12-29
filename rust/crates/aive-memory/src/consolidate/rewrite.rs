//! A memory never grows, and it fades along an S-curve (`MemoryRewrite.kt`).
//!
//! Each current version records its memory's original size and its life position (how many rewrites it has been through, fractional
//! after a combination). The size budget at life position `n` is a logistic curve from the original size down to a floor; one memory
//! rewritten continues down its own curve, memories combined re-base it with weights from existing measures only
//! (`w = confidence × (1 − (1 − salience)(1 − strength))`). Fitting a rewrite into its limit keeps sentences by retention weight; the
//! sentences that do not fit become a separate new memory linked to the version (`detail:<id>`), never growth.
//!
//! The retention weight of a sentence is the salience filter's score ([`weigher`]); `fit` and `compress` take it as a parameter.

use std::collections::{HashMap, HashSet};
use std::sync::LazyLock;

use regex::Regex;

use super::blend::condense_text;
use super::kt::{cmp_utf16, len16, lowercase, memory_join, trim};
use super::model::{Bank, Edge, Node, Relation};
use super::salience;
use super::sentences::{memory_sentences, AWB, WS};
use super::strength::{accumulate_association_evidence, is_associative_evidence};

pub const MEMORY_LIFESPAN_PASSES: i32 = 10;
pub const MEMORY_MIDPOINT_FRACTION: f64 = 0.6;
pub const MEMORY_STEEPNESS_PASSES: f64 = 1.0;
pub const MEMORY_FLOOR_FRACTION: f64 = 0.2;
pub const MEMORY_ORIGINAL_SIZE: &str = "originalSize";
pub const MEMORY_REWRITE_PASS: &str = "rewritePass";
/// What detail adds to a sentence's weight when a rewrite chooses what to keep.
pub const DETAIL_WEIGHT: f64 = 0.1;
const MIN_CONTRIBUTOR_WEIGHT: f64 = 1e-3;

/// A memory's place on its curve: current size, original size, life position.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct SizeState {
    pub size: i32,
    pub original: i32,
    pub pass: f64,
    pub weight: f64,
}

pub fn memory_floor(original: i32) -> i32 {
    (MEMORY_FLOOR_FRACTION * original as f64).ceil() as i32
}

/// The size budget at life position `pass` for a memory of `original` characters.
pub fn memory_size_budget(original: i32, pass: f64) -> i32 {
    let floor_size = memory_floor(original);
    let m = MEMORY_MIDPOINT_FRACTION * MEMORY_LIFESPAN_PASSES as f64;
    let sigma = |x: f64| 1.0 / (1.0 + (-x).exp());
    let s0 = sigma(-m / MEMORY_STEEPNESS_PASSES);
    let f = ((sigma((pass - m) / MEMORY_STEEPNESS_PASSES) - s0) / (1.0 - s0)).clamp(0.0, 1.0);
    floor_size + ((original - floor_size) as f64 * (1.0 - f)).floor() as i32
}

/// The curve state of a rewrite of `contributors`: its (effective) original size and life position.
pub fn memory_rewrite_state(contributors: &[SizeState]) -> (i32, f64) {
    assert!(!contributors.is_empty());
    if contributors.len() == 1 {
        return (contributors[0].original, contributors[0].pass + 1.0);
    }
    let mut size = contributors[0].size as f64;
    let mut pass = contributors[0].pass;
    let mut weight = contributors[0].weight;
    for next in &contributors[1..] {
        let total = weight + next.weight;
        size = (weight * size + next.weight * next.size as f64) / total;
        pass = (weight * pass + next.weight * next.pass) / total;
        weight = total;
    }
    (size.floor() as i32, pass + 1.0)
}

/// The longest a rewrite of `contributors` (in order of arrival; the first is the current summary) may be.
pub fn memory_rewrite_limit(contributors: &[SizeState]) -> i32 {
    if contributors.is_empty() {
        return i32::MAX;
    }
    let (original, pass) = memory_rewrite_state(contributors);
    let floor_size = memory_floor(original);
    let previous = contributors.iter().map(|c| c.size).max().unwrap();
    if previous <= floor_size {
        return previous;
    }
    floor_size.max(memory_size_budget(original, pass).min(previous - 1))
}

/// Kotlin `Double.toString` for the magnitudes a life position takes (shortest round trip; `1.0E-4` style outside `1e-3..1e7`).
pub fn kt_double_to_string(value: f64) -> String {
    let magnitude = value.abs();
    if value == 0.0 || (1e-3..1e7).contains(&magnitude) {
        return format!("{value:?}");
    }
    let s = format!("{value:E}");
    let (mantissa, exponent) = s.split_once('E').unwrap();
    let mantissa = if mantissa.contains('.') {
        mantissa.to_string()
    } else {
        format!("{mantissa}.0")
    };
    format!("{mantissa}E{exponent}")
}

/// `MemoryNode.sizeState`.
pub fn size_state(node: &Node, weight: f64) -> SizeState {
    let size = len16(&node.text) as i32;
    SizeState {
        size,
        original: node
            .metadata
            .get(MEMORY_ORIGINAL_SIZE)
            .and_then(|v| v.parse::<i32>().ok())
            .unwrap_or(size),
        pass: node
            .metadata
            .get(MEMORY_REWRITE_PASS)
            .and_then(|v| v.parse::<f64>().ok())
            .unwrap_or(0.0),
        weight,
    }
}

/// `memoryContributorWeight`: salience joined with associative strength by the complementary rule, scaled by confidence, floored.
pub fn memory_contributor_weight(salience: f64, confidence: f64, strength: f64) -> f64 {
    (confidence * memory_join(salience, strength)).max(MIN_CONTRIBUTOR_WEIGHT)
}

/// `contributorStates`: the contributors' curve states in order of arrival (record time, then id), each with its memory-level weight.
pub fn contributor_states(bank: &Bank, ids: &[String]) -> Vec<SizeState> {
    let by_id: HashMap<&str, &Node> = bank.nodes.iter().map(|n| (n.id.as_str(), n)).collect();
    let mut seen = HashSet::new();
    let mut contributors: Vec<&Node> = ids
        .iter()
        .filter(|id| seen.insert(id.as_str()))
        .filter_map(|id| by_id.get(id.as_str()).copied())
        .collect();
    contributors.sort_by(|a, b| {
        a.created_at
            .cmp(&b.created_at)
            .then(cmp_utf16(&a.id, &b.id))
    });
    let evidence: Vec<&Edge> = bank
        .edges
        .iter()
        .filter(|e| is_associative_evidence(e.relation))
        .collect();
    contributors
        .into_iter()
        .map(|node| {
            let touching: Vec<&Edge> = evidence
                .iter()
                .copied()
                .filter(|e| e.from == node.id || e.to == node.id)
                .collect();
            let strength = accumulate_association_evidence(&touching) as f64;
            size_state(
                node,
                memory_contributor_weight(node.salience as f64, node.confidence as f64, strength),
            )
        })
        .collect()
}

/// A rewrite fitted to its limit: what was kept and the sentences dropped (in original order).
#[derive(Debug, Clone, PartialEq)]
pub struct Compression {
    pub text: String,
    pub dropped: Vec<String>,
}

static DETAIL: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(&format!(
        r#"(?i)[0-9]|"[^"]+"|`[^`]+`|{AWB}[A-Za-z]+[_.][A-Za-z0-9_.]+{AWB}|{AWB}(?:not|never|no){AWB}"#
    ))
    .expect("the detail pattern compiles")
});
static SPACES: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(&format!(r"[{WS}]+")).expect("the whitespace pattern compiles"));

/// `MemoryRewrite.weigher`: the retention weight of each sentence of a rewrite of `predecessors`: the salience filter's score applied to
/// the sentence, with the deliberations citing the predecessors as the prompt terms (only banks an older release wrote hold any), IDF over
/// the predecessors' sentences, repeats counted across the predecessors, and the sentence's position in the predecessor that holds it.
/// A sentence that carries detail is kept ahead of one of equal salience that does not. The prompt terms are a Kotlin `HashSet`; here they
/// are taken in first-seen order, which only matters to the last bit of the relevance when a deliberation names three or more distinct words.
pub fn weigher<'a>(bank: &'a Bank, predecessors: &'a [String]) -> impl Fn(&str) -> f64 + 'a {
    let by_id: HashMap<&str, &Node> = bank.nodes.iter().map(|n| (n.id.as_str(), n)).collect();
    let preds: Vec<&Node> = predecessors
        .iter()
        .filter_map(|id| by_id.get(id.as_str()).copied())
        .collect();
    let cited: HashSet<&str> = predecessors.iter().map(String::as_str).collect();
    let mut seen = HashSet::new();
    let prompt_terms: Vec<String> = bank
        .edges
        .iter()
        .filter(|e| e.relation == Relation::Deliberates && cited.contains(e.to.as_str()))
        .filter_map(|e| by_id.get(e.from.as_str()))
        .flat_map(|n| salience::terms(&n.text))
        .filter(|t| seen.insert(t.clone()))
        .collect();
    let pred_sentences: Vec<Vec<String>> = preds
        .iter()
        .map(|n| {
            memory_sentences(&n.text)
                .iter()
                .map(|s| normalize(s))
                .collect()
        })
        .collect();
    let flat: Vec<String> = pred_sentences.iter().flatten().cloned().collect();
    let idf = salience::idf(&flat);
    move |sentence: &str| {
        let norm = normalize(sentence);
        let holders: Vec<&Vec<String>> = pred_sentences
            .iter()
            .filter(|list| list.contains(&norm))
            .collect();
        let position = holders.first().map_or(1.0f32, |list| {
            if list.len() > 1 {
                list.iter().position(|s| *s == norm).unwrap() as f32 / (list.len() - 1) as f32
            } else {
                0.0
            }
        });
        let salience = salience::score(
            sentence,
            None,
            &prompt_terms,
            &idf,
            holders.len().saturating_sub(1),
            position,
        )
        .score as f64;
        if has_detail(sentence) {
            salience + DETAIL_WEIGHT
        } else {
            salience
        }
    }
}

/// `MemoryRewrite.hasDetail`: a number, a quotation, a code name or a negation: the part that cannot be recovered by reading the rest.
pub fn has_detail(text: &str) -> bool {
    DETAIL.is_match(text)
}

/// `MemoryRewrite.normalize`.
pub fn normalize(text: &str) -> String {
    let collapsed = SPACES.replace_all(&lowercase(text), " ").into_owned();
    trim(&collapsed)
        .trim_end_matches(['.', '!', '?'])
        .to_string()
}

/// Last resort: drop function words, then cut at a word boundary.

/// `MemoryRewrite.compress`: `text` in `limit` characters with something of every sentence in it ([`super::blend`]), and the sentences there
/// was no room for.
pub fn compress(text: &str, limit: i32, weight: &dyn Fn(&str) -> f64) -> Compression {
    let limit = limit.max(0) as usize;
    if len16(text) <= limit {
        return Compression {
            text: text.to_string(),
            dropped: Vec::new(),
        };
    }
    let (text, dropped) = condense_text(text, limit, weight);
    Compression { text, dropped }
}
