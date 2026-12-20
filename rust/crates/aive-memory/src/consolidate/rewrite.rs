//! A memory never grows, and it fades along an S-curve (`MemoryRewrite.kt`).
//!
//! Each current version records its memory's original size and its life position (how many rewrites it has been through, fractional
//! after a combination). The size budget at life position `n` is a logistic curve from the original size down to a floor; one memory
//! rewritten continues down its own curve, memories combined re-base it with weights from existing measures only
//! (`w = confidence × (1 − (1 − salience)(1 − strength))`). Fitting a rewrite into its limit keeps sentences by retention weight; the
//! sentences that do not fit become a separate new memory linked to the version (`detail:<id>`), never growth.
//!
//! The retention weight of a sentence is the salience filter's score ([`weigher`]); `fit` and `compress` take it as a parameter.

use std::collections::{BTreeMap, HashMap, HashSet};
use std::sync::LazyLock;

use fancy_regex::Regex;

use super::kt::{cmp_f64, cmp_utf16, len16, lowercase, memory_join, take, trim};
use super::model::{Bank, Edge, Node, Relation};
use super::salience;
use super::sentences::{memory_sentences, WB, WS};
use super::strength::{accumulate_association_evidence, is_associative_evidence};
use super::time::{
    occurrences, time_range_metadata, version_valid_from, MEMORY_OCCURRENCES, MEMORY_VALID_UNTIL,
};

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
        r#"(?i)[0-9]|"[^"]+"|`[^`]+`|{WB}[A-Za-z]+[_.][A-Za-z0-9_.]+{WB}|{WB}(?:not|never|no){WB}"#
    ))
    .expect("the detail pattern compiles")
});
static CLAUSE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(&format!(r"[,;:][{WS}]+")).expect("the clause pattern compiles"));
static FUNCTION_WORDS: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(&format!(
        r"(?i){WB}(?:the|a|an|of|that|which|very|just|really)[{WS}]+"
    ))
    .expect("the function-word pattern compiles")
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
    DETAIL.is_match(text).unwrap_or(false)
}

/// `MemoryRewrite.normalize`.
pub fn normalize(text: &str) -> String {
    let collapsed = SPACES.replace_all(&lowercase(text), " ").into_owned();
    trim(&collapsed)
        .trim_end_matches(['.', '!', '?'])
        .to_string()
}

/// Last resort: drop function words, then cut at a word boundary.
fn cut(text: &str, limit: usize) -> String {
    let without = FUNCTION_WORDS.replace_all(text, "").into_owned();
    let terse = trim(&SPACES.replace_all(&without, " "));
    if len16(&terse) <= limit {
        return terse;
    }
    let head = take(&terse, limit);
    let before = head
        .rfind(' ')
        .map_or_else(|| head.clone(), |at| head[..at].to_string());
    if before.is_empty() {
        head
    } else {
        before
    }
}

fn select(
    parts: &[String],
    limit: usize,
    separator: &str,
    weight: &dyn Fn(&str) -> f64,
) -> Vec<usize> {
    let weights: Vec<f64> = parts.iter().map(|p| weight(p)).collect();
    let mut order: Vec<usize> = (0..parts.len()).collect();
    order.sort_by(|&a, &b| cmp_f64(weights[b], weights[a]).then(a.cmp(&b)));
    let mut chosen: Vec<usize> = Vec::new();
    let mut length = 0usize;
    for i in order {
        let extra = len16(&parts[i])
            + if chosen.is_empty() {
                0
            } else {
                len16(separator)
            };
        if length + extra <= limit {
            chosen.push(i);
            length += extra;
        }
    }
    chosen.sort_unstable();
    chosen
}

/// `MemoryRewrite.compress`: fits `text` into `limit` characters, keeping the highest-weight sentences that fit (ties: earlier first),
/// in their original order; if not even one sentence fits, the best sentence's highest-weight clauses; at last a cut at a word.
pub fn compress(text: &str, limit: i32, weight: &dyn Fn(&str) -> f64) -> Compression {
    let limit = limit.max(0) as usize;
    if len16(text) <= limit {
        return Compression {
            text: text.to_string(),
            dropped: Vec::new(),
        };
    }
    let sentences: Vec<String> = memory_sentences(text)
        .iter()
        .map(|s| trim(s))
        .filter(|s| !s.is_empty())
        .collect();
    let kept = select(&sentences, limit, " ", weight);
    if !kept.is_empty() {
        return Compression {
            text: kept
                .iter()
                .map(|&i| sentences[i].as_str())
                .collect::<Vec<_>>()
                .join(" "),
            dropped: sentences
                .iter()
                .enumerate()
                .filter(|(i, _)| !kept.contains(i))
                .map(|(_, s)| s.clone())
                .collect(),
        };
    }
    let weights: Vec<f64> = sentences.iter().map(|s| weight(s)).collect();
    let mut order: Vec<usize> = (0..sentences.len()).collect();
    order.sort_by(|&a, &b| cmp_f64(weights[b], weights[a]).then(a.cmp(&b)));
    let Some(&best_index) = order.first() else {
        return Compression {
            text: cut(text, limit),
            dropped: vec![text.to_string()],
        };
    };
    let best = &sentences[best_index];
    let mut clauses: Vec<String> = Vec::new();
    let mut from = 0usize;
    for found in CLAUSE.find_iter(best).flatten() {
        clauses.push(best[from..found.start()].to_string());
        from = found.end();
    }
    clauses.push(best[from..].to_string());
    let clauses: Vec<String> = clauses
        .iter()
        .map(|c| trim(c))
        .filter(|c| !c.is_empty())
        .collect();
    let kept_clauses = select(&clauses, limit, "; ", weight);
    let gist = if kept_clauses.is_empty() {
        cut(best, limit)
    } else {
        kept_clauses
            .iter()
            .map(|&i| clauses[i].as_str())
            .collect::<Vec<_>>()
            .join("; ")
    };
    // The best sentence itself stays whole in history; only the other sentences spill.
    Compression {
        text: gist,
        dropped: sentences
            .iter()
            .enumerate()
            .filter(|(i, _)| *i != best_index)
            .map(|(_, s)| s.clone())
            .collect(),
    }
}

/// `MemoryRewrite.isExactRepeat`: every contributor states exactly `text`; folding repeats rewrites nothing.
pub fn is_exact_repeat(bank: &Bank, text: &str, contributors: &[String]) -> bool {
    let ids: HashSet<&str> = contributors.iter().map(String::as_str).collect();
    let texts: Vec<String> = bank
        .nodes
        .iter()
        .filter(|n| ids.contains(n.id.as_str()))
        .map(|n| normalize(&n.text))
        .collect();
    let wanted = normalize(text);
    !texts.is_empty() && texts.iter().all(|t| *t == wanted)
}

/// `MemoryRewrite.fit`: a rewrite of `predecessors` fitted to its limit, with the detail it drops.
pub fn fit(
    bank: &Bank,
    text: &str,
    predecessors: &[String],
    weight: &dyn Fn(&str) -> f64,
) -> Compression {
    if is_exact_repeat(bank, text, predecessors) {
        return Compression {
            text: text.to_string(),
            dropped: Vec::new(),
        };
    }
    compress(
        text,
        memory_rewrite_limit(&contributor_states(bank, predecessors)),
        weight,
    )
}

/// `MemoryRewrite.versionMetadata`: the version's curve state, time range and occurrences, from its predecessors.
pub fn version_metadata(bank: &Bank, predecessors: &[String]) -> BTreeMap<String, String> {
    let states = contributor_states(bank, predecessors);
    let mut out = BTreeMap::new();
    if states.is_empty() {
        return out;
    }
    let (original, pass) = memory_rewrite_state(&states);
    out.insert(MEMORY_ORIGINAL_SIZE.to_string(), original.to_string());
    out.insert(MEMORY_REWRITE_PASS.to_string(), kt_double_to_string(pass));
    out.extend(time_range_metadata(bank, predecessors));
    out.insert(
        MEMORY_OCCURRENCES.to_string(),
        occurrences(bank, predecessors).to_string(),
    );
    out
}

/// `MemoryRewrite.spillFor`: the dropped detail of a rewrite `version` as a separate new memory linked to it (not growth).
pub fn spill_for(version: &Node, dropped: &[String]) -> Option<(Node, Edge)> {
    if dropped.is_empty() {
        return None;
    }
    let id = format!("detail:{}", version.id);
    let spill = Node {
        id: id.clone(),
        kind: version.kind,
        text: dropped.join(" "),
        source_episode_ids: version.source_episode_ids.clone(),
        source_section_ids: Vec::new(),
        salience: 0.5,
        confidence: 1.0,
        created_at: version.created_at,
        metadata: BTreeMap::from([("detailOf".to_string(), version.id.clone())]),
        valid_from: version.valid_from,
    };
    let mut edge = Edge::new(
        &format!("{id}:associated:{}", version.id),
        &id,
        &version.id,
        Relation::AssociatedWith,
        1.0,
        version.created_at,
    );
    edge.metadata.insert("basis".into(), "detail-spill".into());
    Some((spill, edge))
}

/// `fitCondensation`: the folded version fitted to its sources by weight, whatever clerk wrote it, with the detail it drops as a
/// separate linked memory.
pub fn fit_condensation(
    bank: &Bank,
    sources: &[String],
    batch: super::condense::Batch,
    weight: &dyn Fn(&str) -> f64,
) -> super::condense::Batch {
    let [generalized] = batch.nodes.as_slice() else {
        return batch;
    };
    let fitted = fit(bank, &generalized.text, sources, weight);
    let mut version = generalized.clone();
    version.text = fitted.text;
    version.metadata.extend(version_metadata(bank, sources));
    // It restates its sources, so it holds once all of them do; they stop at that time.
    version.valid_from = version_valid_from(bank, sources).unwrap_or(generalized.valid_from);
    let spill = spill_for(&version, &fitted.dropped);
    let mut edges = batch.edges;
    let mut nodes = vec![version];
    if let Some((node, edge)) = spill {
        nodes.push(node);
        edges.push(edge);
    }
    super::condense::Batch { nodes, edges }
}

/// `condensationEngineEdges`: the edges only the engine writes for a condensation: the sources' divergence markers and variant
/// attestations carried over to the generalized memory (its sources agree, so it states what they state), then `Supersedes` from the
/// generalized memory to every source (consolidation rewrites; each edge records when its source stopped being valid).
pub fn condensation_engine_edges(bank: &Bank, sources: &[String], generalized: &Node) -> Vec<Edge> {
    let source_ids: HashSet<&str> = sources.iter().map(String::as_str).collect();
    let valid_until = version_valid_from(bank, sources).unwrap_or(generalized.valid_from);
    let existing: HashSet<&str> = bank.edges.iter().map(|e| e.id.as_str()).collect();
    let mut inherited: Vec<Edge> = Vec::new();
    let mut put = |edge: Edge| match inherited.iter_mut().find(|e| e.id == edge.id) {
        Some(slot) => *slot = edge,
        None => inherited.push(edge),
    };
    for edge in &bank.edges {
        match edge.relation {
            Relation::Diverges => {
                let partner = if source_ids.contains(edge.from.as_str())
                    && !source_ids.contains(edge.to.as_str())
                {
                    &edge.to
                } else if source_ids.contains(edge.to.as_str())
                    && !source_ids.contains(edge.from.as_str())
                {
                    &edge.from
                } else {
                    continue;
                };
                let (from, to) = if cmp_utf16(&generalized.id, partner).is_le() {
                    (&generalized.id, partner)
                } else {
                    (partner, &generalized.id)
                };
                let id = format!("diverges:{from}|{to}");
                if !existing.contains(id.as_str()) {
                    let mut copy = edge.clone();
                    copy.id = id;
                    copy.from = from.clone();
                    copy.to = to.clone();
                    copy.created_at = generalized.created_at;
                    copy.metadata
                        .insert("inheritedFrom".into(), edge.id.clone());
                    put(copy);
                }
            }
            Relation::Attests if source_ids.contains(edge.from.as_str()) => {
                let id = format!("attests:{}|{}", generalized.id, edge.to);
                if !existing.contains(id.as_str()) {
                    let mut copy = edge.clone();
                    copy.id = id;
                    copy.from = generalized.id.clone();
                    copy.created_at = generalized.created_at;
                    copy.metadata
                        .insert("recordedAt".into(), generalized.created_at.to_string());
                    copy.metadata.insert(
                        "sourceEpisodeIds".into(),
                        generalized.source_episode_ids.join(","),
                    );
                    copy.metadata
                        .insert("inheritedFrom".into(), edge.from.clone());
                    put(copy);
                }
            }
            _ => {}
        }
    }
    let supersedes = sources.iter().map(|id| {
        let mut edge = Edge::new(
            &format!("{}:supersedes:{id}", generalized.id),
            &generalized.id,
            id,
            Relation::Supersedes,
            1.0,
            generalized.created_at,
        );
        edge.metadata.insert("basis".into(), "condensation".into());
        edge.metadata
            .insert(MEMORY_VALID_UNTIL.into(), valid_until.to_string());
        edge
    });
    inherited.into_iter().chain(supersedes).collect()
}
