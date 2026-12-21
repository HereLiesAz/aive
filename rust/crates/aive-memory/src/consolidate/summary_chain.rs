//! `MemorySummarizerChain` (`MemorySummaryChain.kt`): the on-device summarizer the summary tree and the pair summaries use.
//!
//! Input is whole paragraphs in source order, a character limit and each paragraph's salience. The first engine that answers wins:
//! verbatim (the whole fits), LexRank with cue, position and heading signals (not for very short or noisy segments), then Luhn
//! clusters (the last engine: the chain always answers). Extractive output is a selection of whole paragraphs in their original
//! order; only when not even one fits does the rewrite rule's last resort apply (`rewrite::compress`, then a cut at a word).
//!
//! The two engines Kotlin tries first when one is installed are here too, as traits the host supplies: [`AbstractiveSummarizer`] (the
//! SummarySynthesizer clerk, abstractive: its text is kept only if [`SummarizerChain::validate`] passes it) and an embedder for the
//! centroid engine ([`EmbedTexts`]: paragraphs ranked by cosine to the segment centroid, joined with salience). A chain built
//! [`SummarizerChain::new`] has neither, and answers as Kotlin's `MemorySummarizerChain()` does. Text is read in UTF-16 units as Kotlin
//! reads it; a cut through a surrogate pair cannot be written down in a Rust `String`.

use std::collections::{BTreeSet, HashMap, HashSet};
use std::sync::Mutex;

use indexmap::IndexMap;

use super::claim::claim_signature;
use super::kt::{cmp_f64, is_blank, is_not_blank, lowercase, memory_join, take, trim};
use super::rewrite::compress;
use super::salience;
use super::sentences::memory_sentences;

pub const ENGINE_VERBATIM: &str = "verbatim";
pub const ENGINE_MODEL: &str = "model";
pub const ENGINE_CENTROID: &str = "centroid";
pub const ENGINE_LEXRANK: &str = "lexrank";
pub const ENGINE_LUHN: &str = "luhn";
pub const PARAGRAPH_SEPARATOR: &str = "\n\n";

/// `DEFAULT_SUMMARY_INSTRUCTION`.
pub const DEFAULT_SUMMARY_INSTRUCTION: &str = "Summarize these paragraphs as exactly one Summary node within the character limit. Keep the numbers, quoted values and negation of what you keep; add no facts; do not judge which paragraph is right.";
/// `MemoryPairSummaries.PAIR_SIDE_INSTRUCTION`.
pub const PAIR_SIDE_INSTRUCTION: &str =
    "Summarize this memory, one side of a linked pair, within the character limit. Add no facts.";
/// `MemoryPairSummaries.DIVERGENCE_INSTRUCTION`.
pub const DIVERGENCE_INSTRUCTION: &str = "Summarize this side of a divergence within the character limit. State what it says; do not judge whether it is right.";
const MAX_CACHED_EMBEDDINGS: usize = 4_096;

/// `MemoryPairSummaries.JUDGING`: the words a divergence pair summary's model wording may not add (it describes, never judges):
/// `\b(correct|incorrect|wrong|right|true|false|better|worse|outdated|obsolete|mistaken|wins?|chosen|prefer\w*|should)\b`, matched by
/// hand with Java's ASCII `\b` and `\w`, as `claim` matches its regexes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Judging;

impl Judging {
    const WORDS: [&'static str; 13] = [
        "correct",
        "incorrect",
        "wrong",
        "right",
        "true",
        "false",
        "better",
        "worse",
        "outdated",
        "obsolete",
        "mistaken",
        "chosen",
        "should",
    ];

    fn is_word(c: char) -> bool {
        c.is_ascii_alphanumeric() || c == '_'
    }

    fn boundary(chars: &[char], at: usize) -> bool {
        (at > 0 && Self::is_word(chars[at - 1])) != (at < chars.len() && Self::is_word(chars[at]))
    }

    fn literal(chars: &[char], at: usize, word: &str) -> Option<usize> {
        let end = at + word.chars().count();
        (end <= chars.len() && word.chars().zip(&chars[at..]).all(|(a, b)| a == *b)).then_some(end)
    }

    /// The end of the alternative that matches at `at`, in the pattern's order, with its trailing `\b`.
    fn end_at(chars: &[char], at: usize) -> Option<usize> {
        let tries = |ends: Vec<usize>| ends.into_iter().find(|&e| Self::boundary(chars, e));
        // No alternative is a prefix of another that could also fit, so the pattern's order does not change which one matches.
        for word in Self::WORDS {
            if let Some(e) = Self::literal(chars, at, word).filter(|&e| Self::boundary(chars, e)) {
                return Some(e);
            }
        }
        if let Some(e) = Self::literal(chars, at, "win") {
            // `wins?` is greedy: the `s` first.
            let with_s = (e < chars.len() && chars[e] == 's').then_some(e + 1);
            if let Some(end) = tries(with_s.into_iter().chain([e]).collect()) {
                return Some(end);
            }
        }
        if let Some(mut e) = Self::literal(chars, at, "prefer") {
            while e < chars.len() && Self::is_word(chars[e]) {
                e += 1;
            }
            return Some(e);
        }
        None
    }

    /// Every non-overlapping match in `text`, leftmost first.
    pub fn find_all(text: &str) -> Vec<String> {
        let chars: Vec<char> = text.chars().collect();
        let mut found = Vec::new();
        let mut i = 0;
        while i < chars.len() {
            match Self::boundary(&chars, i)
                .then(|| Self::end_at(&chars, i))
                .flatten()
            {
                Some(end) => {
                    found.push(chars[i..end].iter().collect());
                    i = end;
                }
                None => i += 1,
            }
        }
        found
    }
}

const LEXRANK_THRESHOLD: f64 = 0.1;
const LEXRANK_DAMPING: f64 = 0.15;
const LEXRANK_EPSILON: f64 = 1e-9;
const LEXRANK_MAX_ITERATIONS: usize = 200;
const LEXRANK_WEIGHT: f64 = 0.55;
const EDMUNDSON_WEIGHT: f64 = 0.15;
const LUHN_GAP: i64 = 4;
const LUHN_MIN_TERMS: f64 = 6.0;
const CUE_PARTS: [&str; 3] = ["decision", "error", "actionItem"];

/// `MemorySummaryRequest`: whole paragraphs in source order, a limit and each paragraph's salience.
#[derive(Debug, Clone)]
pub struct SummaryRequest {
    pub paragraphs: Vec<String>,
    pub limit: usize,
    pub salience: Vec<f64>,
    /// Heading terms of the segment (Edmundson's title signal).
    pub title_terms: BTreeSet<String>,
    pub separator: String,
    /// Words a model output may not add (a divergence pair summary never judges).
    pub forbidden: Option<Judging>,
    /// What the model clerk is asked.
    pub instruction: String,
}

impl SummaryRequest {
    /// The Kotlin `init` checks: paragraphs non-empty and non-blank, one salience each, a positive limit.
    pub fn new(paragraphs: Vec<String>, limit: usize, salience: Vec<f64>, separator: &str) -> Self {
        assert!(!paragraphs.is_empty() && paragraphs.iter().all(|p| is_not_blank(p)));
        assert_eq!(salience.len(), paragraphs.len());
        assert!(limit > 0);
        SummaryRequest {
            paragraphs,
            limit,
            salience,
            title_terms: BTreeSet::new(),
            separator: separator.to_string(),
            forbidden: None,
            instruction: DEFAULT_SUMMARY_INSTRUCTION.to_string(),
        }
    }

    /// The pair summary's request for one side: `divergence` forbids judging words and asks the divergence question.
    pub fn for_pair_side(mut self, divergence: bool) -> Self {
        if divergence {
            self.forbidden = Some(Judging);
            self.instruction = DIVERGENCE_INSTRUCTION.to_string();
        } else {
            self.instruction = PAIR_SIDE_INSTRUCTION.to_string();
        }
        self
    }
}

/// `MemorySummary`: a summary and how it was made; `selected` are the kept paragraph indices (extractive only).
#[derive(Debug, Clone, PartialEq)]
pub struct Summary {
    pub text: String,
    pub engine: String,
    pub selected: Vec<usize>,
    pub last_resort: bool,
    pub model_calls: u64,
    pub embedding_calls: u64,
    pub millis: u64,
}

/// `MemorySummaryMetrics`, the counts the port keeps.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct SummaryMetrics {
    pub model_calls: u64,
    pub model_failures: u64,
    pub embedding_calls: u64,
    pub embedding_failures: u64,
    pub summaries: u64,
    pub millis: u64,
    /// Pair summaries written.
    pub pair_summaries: u64,
    /// Links recalled before their pair summary existed (generated synchronously at recall).
    pub pair_summary_violations: u64,
    pub by_engine: IndexMap<String, u64>,
}

/// `MemoryAbstractiveSummarizer`: an abstractive summary of `paragraphs` in at most `limit` characters (a model clerk). An `Err` is
/// a failed call, which the chain counts and answers by trying the next engine.
pub trait AbstractiveSummarizer: Send + Sync {
    fn summarize(
        &self,
        paragraphs: &[String],
        limit: usize,
        instruction: &str,
    ) -> Result<String, String>;
}

/// `MemoryTextEmbedder`: one vector per text, in order.
pub type EmbedTexts = Box<dyn Fn(&[String]) -> Result<Vec<Vec<f32>>, String> + Send + Sync>;

#[derive(Default)]
struct EmbeddingState {
    cache: IndexMap<String, Vec<f32>>,
    down: bool,
}

/// `MemorySummarizerChain`: model clerk, embedding centroid, LexRank, Luhn; each of the first two only when the host supplied it.
#[derive(Default)]
pub struct SummarizerChain {
    metrics: Mutex<SummaryMetrics>,
    model: Option<Box<dyn AbstractiveSummarizer>>,
    embedder: Option<EmbedTexts>,
    embeddings: Mutex<EmbeddingState>,
}

impl std::fmt::Debug for SummarizerChain {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("SummarizerChain")
            .field("model", &self.model.is_some())
            .field("embedder", &self.embedder.is_some())
            .finish()
    }
}

impl SummarizerChain {
    /// A chain with neither a model clerk nor an embedder (Kotlin's `MemorySummarizerChain()`).
    pub fn new() -> Self {
        Self::default()
    }

    /// The chain with a model clerk as its first engine.
    pub fn with_model(mut self, model: Box<dyn AbstractiveSummarizer>) -> Self {
        self.model = Some(model);
        self
    }

    /// The chain with the centroid engine over `embedder`.
    pub fn with_embedder(mut self, embedder: EmbedTexts) -> Self {
        self.embedder = Some(embedder);
        self
    }

    pub fn metrics(&self) -> SummaryMetrics {
        self.metrics
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .clone()
    }

    pub(crate) fn count_pair_summaries(&self, n: u64) {
        self.metrics
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .pair_summaries += n;
    }

    pub(crate) fn count_violations(&self, n: u64) {
        self.metrics
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .pair_summary_violations += n;
    }

    fn done(
        &self,
        mark: std::time::Instant,
        text: String,
        engine: &str,
        selected: Vec<usize>,
        last_resort: bool,
        (model_calls, embedding_calls): (u64, u64),
    ) -> Summary {
        let millis = mark.elapsed().as_millis() as u64;
        let mut m = self.metrics.lock().unwrap_or_else(|p| p.into_inner());
        m.summaries += 1;
        m.millis += millis;
        *m.by_engine.entry(engine.to_string()).or_insert(0) += 1;
        Summary {
            text,
            engine: engine.to_string(),
            selected,
            last_resort,
            model_calls,
            embedding_calls,
            millis,
        }
    }

    fn bump(&self, change: impl FnOnce(&mut SummaryMetrics)) {
        change(&mut self.metrics.lock().unwrap_or_else(|p| p.into_inner()));
    }

    /// The embeddings of `texts` (cached), or `None` when no embedder is available or it fails: a failure, a wrong count, an empty
    /// vector or vectors of different sizes marks the embedder down for the chain's life, as Kotlin's `embeddings` does.
    fn embeddings(&self, texts: &[String]) -> Option<Vec<Vec<f32>>> {
        let embedder = self.embedder.as_ref()?;
        let mut state = self.embeddings.lock().unwrap_or_else(|p| p.into_inner());
        if state.down {
            return None;
        }
        let mut missing: Vec<String> = Vec::new();
        for text in texts {
            if !state.cache.contains_key(text) && !missing.contains(text) {
                missing.push(text.clone());
            }
        }
        if !missing.is_empty() {
            self.bump(|m| m.embedding_calls += 1);
            let vectors = embedder(&missing).ok();
            let valid = vectors.as_ref().is_some_and(|v| {
                v.len() == missing.len()
                    && v.iter().all(|x| !x.is_empty())
                    && v.iter().all(|x| x.len() == v[0].len())
            });
            if !valid {
                self.bump(|m| m.embedding_failures += 1);
                state.down = true;
                return None;
            }
            for (text, vector) in missing.into_iter().zip(vectors.expect("valid")) {
                state.cache.insert(text, vector);
            }
            while state.cache.len() > MAX_CACHED_EMBEDDINGS {
                state.cache.shift_remove_index(0);
            }
        }
        texts.iter().map(|t| state.cache.get(t).cloned()).collect()
    }

    /// The retention rule every output must pass: non-blank, within the limit, and keeping the anchor, the highest-salience paragraph
    /// that fits on its own. An extractive output keeps the anchor whole; an abstractive one must restate the anchor's values (numbers,
    /// quoted values) and its negation, must not state a value no paragraph states, and must not add a forbidden word.
    pub fn validate(text: &str, request: &SummaryRequest, abstractive: bool) -> bool {
        if is_blank(text) || super::kt::len16(text) > request.limit {
            return false;
        }
        let anchors = anchor_candidates(request);
        if anchors.is_empty() {
            return true;
        }
        if !abstractive {
            return anchors
                .iter()
                .any(|&i| text.contains(request.paragraphs[i].as_str()));
        }
        let out = claim_signature(text);
        let source_values: HashSet<String> = request
            .paragraphs
            .iter()
            .flat_map(|p| claim_signature(p).values)
            .collect();
        let keeps_anchor = anchors.iter().any(|&anchor| {
            let claims = claim_signature(&request.paragraphs[anchor]);
            claims.values.is_subset(&out.values) && (!claims.negated || out.negated)
        });
        if !keeps_anchor || !out.values.iter().all(|v| source_values.contains(v)) {
            return false;
        }
        if request.forbidden.is_some() {
            let sources = lowercase(&request.paragraphs.join("\n"));
            if Judging::find_all(&lowercase(text))
                .iter()
                .any(|word| !sources.contains(word.as_str()))
            {
                return false;
            }
        }
        true
    }

    /// `MemorySummarizerChain.summarize`.
    pub fn summarize(&self, request: &SummaryRequest) -> Summary {
        let mark = std::time::Instant::now();
        let mut model_calls = 0u64;
        let mut embedding_calls = 0u64;
        let whole = request.paragraphs.join(&request.separator);
        if super::kt::len16(&whole) <= request.limit {
            return self.done(
                mark,
                whole,
                ENGINE_VERBATIM,
                (0..request.paragraphs.len()).collect(),
                false,
                (0, 0),
            );
        }

        // a. Model clerk (abstractive).
        if let Some(clerk) = &self.model {
            model_calls += 1;
            self.bump(|m| m.model_calls += 1);
            let text = clerk
                .summarize(&request.paragraphs, request.limit, &request.instruction)
                .ok()
                .map(|t| trim(&t));
            if let Some(text) = text {
                if Self::validate(&text, request, true) {
                    return self.done(
                        mark,
                        text,
                        ENGINE_MODEL,
                        Vec::new(),
                        false,
                        (model_calls, 0),
                    );
                }
            }
            self.bump(|m| m.model_failures += 1);
        }

        // b. Embedding centroid.
        if self.embedder.is_some()
            && !self
                .embeddings
                .lock()
                .unwrap_or_else(|p| p.into_inner())
                .down
        {
            let before = self.metrics().embedding_calls;
            let vectors = self.embeddings(&request.paragraphs);
            embedding_calls += self.metrics().embedding_calls - before;
            if let Some(vectors) = vectors {
                let weights: Vec<f64> = centroid_weights(&vectors)
                    .iter()
                    .enumerate()
                    .map(|(i, w)| memory_join(*w, request.salience[i]))
                    .collect();
                if let Some((text, selected, last)) = extract(request, &weights) {
                    return self.done(
                        mark,
                        text,
                        ENGINE_CENTROID,
                        selected,
                        last,
                        (model_calls, embedding_calls),
                    );
                }
            }
        }

        // c. LexRank with cue/position/heading signals, unless the segment is very short or noisy.
        if !short_or_noisy(&request.paragraphs) {
            let weights: Vec<f64> =
                lex_rank_edmundson_weights(&request.paragraphs, &request.title_terms)
                    .iter()
                    .enumerate()
                    .map(|(i, w)| memory_join(*w, request.salience[i]))
                    .collect();
            if let Some((text, selected, last)) = extract(request, &weights) {
                return self.done(
                    mark,
                    text,
                    ENGINE_LEXRANK,
                    selected,
                    last,
                    (model_calls, embedding_calls),
                );
            }
        }

        // d. Luhn significant-word clusters.
        let weights: Vec<f64> = luhn_weights(&request.paragraphs)
            .iter()
            .enumerate()
            .map(|(i, w)| memory_join(*w, request.salience[i]))
            .collect();
        let (text, selected, last) = extract(request, &weights)
            .unwrap_or_else(|| (cut_to_limit(&whole, request.limit), Vec::new(), true));
        self.done(
            mark,
            text,
            ENGINE_LUHN,
            selected,
            last,
            (model_calls, embedding_calls),
        )
    }
}

/// `centroidWeights`: the cosine of each vector to the centroid, clamped to 0..1.
pub fn centroid_weights(vectors: &[Vec<f32>]) -> Vec<f64> {
    let dimension = vectors[0].len();
    let mut centroid = vec![0.0f64; dimension];
    for v in vectors {
        for d in 0..dimension {
            centroid[d] += v[d] as f64 / vectors.len() as f64;
        }
    }
    vectors
        .iter()
        .map(|v| {
            let (mut dot, mut nv, mut nc) = (0.0f64, 0.0f64, 0.0f64);
            for d in 0..dimension {
                dot += v[d] as f64 * centroid[d];
                nv += v[d] as f64 * v[d] as f64;
                nc += centroid[d] * centroid[d];
            }
            if nv == 0.0 || nc == 0.0 {
                0.0
            } else {
                (dot / (nv.sqrt() * nc.sqrt())).clamp(0.0, 1.0)
            }
        })
        .collect()
}

/// The paragraphs that fit on their own and have the highest salience among those that do.
fn anchor_candidates(request: &SummaryRequest) -> Vec<usize> {
    let fitting: Vec<usize> = (0..request.paragraphs.len())
        .filter(|&i| super::kt::len16(&request.paragraphs[i]) <= request.limit)
        .collect();
    let Some(best) = fitting
        .iter()
        .map(|&i| request.salience[i])
        .max_by(|a, b| cmp_f64(*a, *b))
    else {
        return Vec::new();
    };
    fitting
        .into_iter()
        .filter(|&i| request.salience[i] == best)
        .collect()
}

/// The anchor: among the candidates, the engine's highest weight (ties: earlier).
fn anchor_of(request: &SummaryRequest, weights: &[f64]) -> Option<usize> {
    anchor_candidates(request)
        .into_iter()
        .max_by(|&a, &b| cmp_f64(weights[a], weights[b]).then(b.cmp(&a)))
}

/// Whole paragraphs by weight within the limit, the anchor first, kept in source order.
fn extract(request: &SummaryRequest, weights: &[f64]) -> Option<(String, Vec<usize>, bool)> {
    let selected = select_paragraphs(
        &request.paragraphs,
        weights,
        request.limit,
        &request.separator,
        anchor_of(request, weights),
    );
    if !selected.is_empty() {
        let text = selected
            .iter()
            .map(|&i| request.paragraphs[i].as_str())
            .collect::<Vec<_>>()
            .join(&request.separator);
        return if SummarizerChain::validate(&text, request, false) {
            Some((text, selected, false))
        } else {
            None
        };
    }
    // Last resort (no paragraph fits): the rewrite rule on the best paragraph.
    let best = (0..request.paragraphs.len())
        .max_by(|&a, &b| cmp_f64(weights[a], weights[b]).then(b.cmp(&a)))
        .expect("a request has a paragraph");
    let idf = salience::idf(&memory_sentences(&request.paragraphs[best]));
    let compressed = compress(
        &request.paragraphs[best],
        request.limit as i32,
        &|sentence| salience::score(sentence, None, &[], &idf, 0, 0.0).score as f64,
    );
    let text = cut_to_limit(&compressed.text, request.limit);
    if is_not_blank(&text) {
        Some((text, vec![best], true))
    } else {
        None
    }
}

/// `memorySelectParagraphs`: the anchor first, then the rest by weight (ties: earlier first) while they fit; source order.
pub fn select_paragraphs(
    paragraphs: &[String],
    weights: &[f64],
    limit: usize,
    separator: &str,
    anchor: Option<usize>,
) -> Vec<usize> {
    let mut order: Vec<usize> = (0..paragraphs.len()).collect();
    order.sort_by(|&a, &b| cmp_f64(weights[b], weights[a]).then(a.cmp(&b)));
    let mut chosen: HashSet<usize> = HashSet::new();
    let mut length = 0usize;
    for i in anchor.into_iter().chain(order) {
        if chosen.contains(&i) {
            continue;
        }
        let extra = super::kt::len16(&paragraphs[i])
            + if chosen.is_empty() {
                0
            } else {
                super::kt::len16(separator)
            };
        if length + extra <= limit {
            chosen.insert(i);
            length += extra;
        }
    }
    let mut out: Vec<usize> = chosen.into_iter().collect();
    out.sort_unstable();
    out
}

/// A TF-IDF vector kept in the order its terms first occur (Kotlin's `LinkedHashMap`: the sums below follow that order).
struct Sparse {
    entries: Vec<(String, f64)>,
    by_term: HashMap<String, f64>,
}

fn tf_idf(texts: &[String]) -> Vec<Sparse> {
    let idf = salience::idf(texts);
    texts
        .iter()
        .map(|text| {
            let mut counts: IndexMap<String, usize> = IndexMap::new();
            for term in salience::terms(text) {
                *counts.entry(term).or_insert(0) += 1;
            }
            let entries: Vec<(String, f64)> = counts
                .into_iter()
                .map(|(t, c)| {
                    let w = c as f64 * idf.get(&t).copied().unwrap_or(0.0);
                    (t, w)
                })
                .collect();
            let by_term = entries.iter().cloned().collect();
            Sparse { entries, by_term }
        })
        .collect()
}

fn sparse_cosine(left: &Sparse, right: &Sparse) -> f64 {
    if left.entries.is_empty() || right.entries.is_empty() {
        return 0.0;
    }
    let (small, large) = if left.entries.len() <= right.entries.len() {
        (left, right)
    } else {
        (right, left)
    };
    let dot = small.entries.iter().fold(0.0f64, |acc, (t, v)| {
        acc + v * large.by_term.get(t).copied().unwrap_or(0.0)
    });
    let nl = left
        .entries
        .iter()
        .fold(0.0f64, |a, (_, v)| a + v * v)
        .sqrt();
    let nr = right
        .entries
        .iter()
        .fold(0.0f64, |a, (_, v)| a + v * v)
        .sqrt();
    if nl == 0.0 || nr == 0.0 {
        0.0
    } else {
        dot / (nl * nr)
    }
}

fn normalize_max(values: &[f64]) -> Vec<f64> {
    let Some(max) = values.iter().copied().max_by(|a, b| cmp_f64(*a, *b)) else {
        return values.to_vec();
    };
    if max <= 0.0 {
        values.iter().map(|_| 0.0).collect()
    } else {
        values.iter().map(|v| v / max).collect()
    }
}

/// `lexRank`: continuous LexRank over the cosine TF-IDF graph, normalized to 0..1 (max = 1).
pub fn lex_rank(paragraphs: &[String]) -> Vec<f64> {
    let n = paragraphs.len();
    if n == 1 {
        return vec![1.0];
    }
    let vectors = tf_idf(paragraphs);
    let mut weights = vec![vec![0.0f64; n]; n];
    for i in 0..n {
        for j in (i + 1)..n {
            let c = sparse_cosine(&vectors[i], &vectors[j]);
            if c >= LEXRANK_THRESHOLD {
                weights[i][j] = c;
                weights[j][i] = c;
            }
        }
    }
    let row_sums: Vec<f64> = weights
        .iter()
        .map(|r| r.iter().fold(0.0, |a, v| a + v))
        .collect();
    let mut p = vec![1.0 / n as f64; n];
    for _ in 0..LEXRANK_MAX_ITERATIONS {
        let mut next = vec![LEXRANK_DAMPING / n as f64; n];
        for i in 0..n {
            if row_sums[i] == 0.0 {
                for slot in next.iter_mut() {
                    *slot += (1.0 - LEXRANK_DAMPING) * p[i] / n as f64;
                }
            } else {
                for j in 0..n {
                    if weights[i][j] != 0.0 {
                        next[j] += (1.0 - LEXRANK_DAMPING) * p[i] * weights[i][j] / row_sums[i];
                    }
                }
            }
        }
        let change = (0..n).fold(0.0f64, |a, k| a + (next[k] - p[k]).abs());
        p = next;
        if change < LEXRANK_EPSILON {
            return normalize_max(&p);
        }
    }
    normalize_max(&p)
}

/// `lexRankEdmundsonWeights`: `0.55·lexrank + 0.15·(cue + location + title)`.
pub fn lex_rank_edmundson_weights(
    paragraphs: &[String],
    title_terms: &BTreeSet<String>,
) -> Vec<f64> {
    let central = lex_rank(paragraphs);
    paragraphs
        .iter()
        .enumerate()
        .map(|(i, text)| {
            let score = salience::score(text, None, &[], &HashMap::new(), 0, 0.0);
            let parts: HashSet<&str> = score.parts.iter().map(|p| p.0).collect();
            let cue = CUE_PARTS.iter().filter(|p| parts.contains(**p)).count() as f64
                / CUE_PARTS.len() as f64;
            let location = if i == 0 || i == paragraphs.len() - 1 {
                1.0
            } else {
                0.0
            };
            let title = if title_terms.is_empty() {
                0.0
            } else {
                let mine: HashSet<String> = salience::terms(text).into_iter().collect();
                mine.iter().filter(|t| title_terms.contains(*t)).count() as f64
                    / title_terms.len() as f64
            };
            LEXRANK_WEIGHT * central[i] + EDMUNDSON_WEIGHT * (cue + location + title)
        })
        .collect()
}

/// `[a-z][a-z0-9_]+` over the lowercased text, every non-overlapping match.
fn luhn_words(text: &str) -> Vec<String> {
    let lower: Vec<char> = lowercase(text).chars().collect();
    let mut out = Vec::new();
    let mut i = 0;
    while i < lower.len() {
        if lower[i].is_ascii_lowercase() {
            let mut j = i + 1;
            while j < lower.len()
                && (lower[j].is_ascii_lowercase() || lower[j].is_ascii_digit() || lower[j] == '_')
            {
                j += 1;
            }
            if j - i >= 2 {
                out.push(lower[i..j].iter().collect());
                i = j;
                continue;
            }
        }
        i += 1;
    }
    out
}

/// `luhnWeights`: a paragraph scores its best cluster's (significant count)² / span, normalized to 0..1.
pub fn luhn_weights(paragraphs: &[String]) -> Vec<f64> {
    let words: Vec<Vec<String>> = paragraphs.iter().map(|p| luhn_words(p)).collect();
    let mut counts: HashMap<String, usize> = HashMap::new();
    for p in paragraphs {
        for t in salience::terms(p) {
            *counts.entry(t).or_insert(0) += 1;
        }
    }
    let mut significant: HashSet<&String> = counts
        .iter()
        .filter(|(_, c)| **c >= 2)
        .map(|(t, _)| t)
        .collect();
    if significant.is_empty() {
        significant = counts.keys().collect();
    }
    let scores: Vec<f64> = words
        .iter()
        .map(|tokens| {
            let mut best = 0.0f64;
            let (mut start, mut last, mut count) = (-1i64, -1i64, 0i64);
            let close = |best: &mut f64, start: i64, last: i64, count: i64| {
                if count > 0 {
                    *best = best.max(count as f64 * count as f64 / (last - start + 1) as f64);
                }
            };
            for (i, token) in tokens.iter().enumerate() {
                if !significant.contains(token) {
                    continue;
                }
                let i = i as i64;
                if start >= 0 && i - last - 1 <= LUHN_GAP {
                    last = i;
                    count += 1;
                } else {
                    close(&mut best, start, last, count);
                    start = i;
                    last = i;
                    count = 1;
                }
            }
            close(&mut best, start, last, count);
            best
        })
        .collect();
    normalize_max(&scores)
}

/// `shortOrNoisy`: under three paragraphs, few terms per paragraph, or mostly tool noise.
pub fn short_or_noisy(paragraphs: &[String]) -> bool {
    if paragraphs.len() < 3 {
        return true;
    }
    let terms: f64 = paragraphs
        .iter()
        .map(|p| salience::terms(p).len())
        .sum::<usize>() as f64
        / paragraphs.len() as f64;
    if terms < LUHN_MIN_TERMS {
        return true;
    }
    paragraphs
        .iter()
        .filter(|p| salience::is_tool_noise(p))
        .count()
        * 2
        >= paragraphs.len()
}

/// `cutToLimit`: the text, or its first `limit` characters cut back to a word.
pub fn cut_to_limit(text: &str, limit: usize) -> String {
    if super::kt::len16(text) <= limit {
        return text.to_string();
    }
    let head = take(text, limit);
    let before = match head.rfind(' ') {
        Some(at) => head[..at].to_string(),
        None => head.clone(),
    };
    trim(&if is_blank(&before) { head } else { before })
}
