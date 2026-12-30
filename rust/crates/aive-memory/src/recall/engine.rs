//! [`GraphRecall`]: recall by question, recall by tags, expanding a memory and counting a term, over a lineage of banks.
//!
//! Every question is answered from the banks' files ([`super::index`]). Between questions a recall holds the contexts of the lineage, one bit a
//! number (and keeps them in a file for the next run, [`super::kept`]), and the vectors of memories it could not save; nothing else of a bank is in RAM.

use super::assoc::{fan_damping, weighted_traversal_score};
use super::bm25::{self, Bm25Scoring, Fields, Lengths};
use super::index::{keyword_forms, Key, Lineage};
use super::kept::{vectors_of, Graph};
use super::vectors::{dot, TextEmbedder};
use crate::bank::codec::{normalized, text_hash};
use crate::bank::model::*;
use crate::bank::reading::{with_readings, Reading};
use crate::bank::store::SqlMemoryStore;
use crate::bank::tags::{tag_id, TAG_ID};
use crate::bank::terms::{memory_terms, query_tokens};
use crate::consolidate::adapter;
use crate::consolidate::context::{thing, Contexts, Item, Link};
use crate::consolidate::language::WordNetLexicon;
use indexmap::IndexMap;
use std::collections::{HashMap, HashSet};
use std::sync::{Arc, Mutex};

const FUSION_K: f64 = 10.0;
const FUSION_RELEVANCE: f64 = 2.0;
const FUSION_SCOPE: f64 = 0.4;
const FUSION_SALIENCE: f64 = 0.15;
const FUSION_CONFIDENCE: f64 = 0.1;
const FUSION_RECENCY: f64 = 0.15;
const FUSION_KEYWORDS: f64 = 0.5;
const FUSION_SEMANTIC: f64 = 1.0;
/// A meaning-only seed's relevance is its similarity times this.
const SEMANTIC_RELEVANCE: f32 = 0.5;
/// A seed with a second vector gains this times its similarity to the query.
const SECOND_RERANK_WEIGHT: f32 = 0.25;
/// Memories a recall adds for being near the best one in context, as many as the vector links a memory gets.
const CONTEXT_NEIGHBOURS: usize = crate::consolidate::alike::PER_MEMORY;
/// The relevance of a memory found by one of its tags.
const KEYWORD_RELEVANCE: f32 = 0.9;
const MAX_RECALL_DEPTH: usize = 6;
const EXPANSION_WEIGHT: f64 = 0.4;

const RECALL_STOPWORDS: &[&str] = &[
    "the", "a", "an", "to", "of", "in", "on", "at", "for", "with", "and", "or", "is", "are", "was",
    "were", "be", "it", "its", "this", "that", "by", "as", "from", "into", "do", "does", "did",
    "we", "you", "i", "how", "what", "why", "when",
];

/// `MemoryResolution`: which kind of node a recall returns.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum MemoryResolution {
    Category,
    Summary,
    Phrase,
    Tag,
    Context,
}

impl MemoryResolution {
    fn node_kinds(self) -> &'static [MemoryNodeKind] {
        match self {
            MemoryResolution::Category => &[MemoryNodeKind::Category],
            MemoryResolution::Summary => &[MemoryNodeKind::Summary],
            MemoryResolution::Phrase => &[MemoryNodeKind::Phrase],
            MemoryResolution::Tag => SEMANTIC_CUE_KINDS,
            MemoryResolution::Context => &[MemoryNodeKind::Context],
        }
    }
}

const SEMANTIC_CUE_KINDS: &[MemoryNodeKind] = &[
    MemoryNodeKind::NounTag,
    MemoryNodeKind::VerbTag,
    MemoryNodeKind::Category,
];

/// `MemoryBankScope`: the scope a tag query or a deposit names. Null fields broaden eligibility.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct MemoryBankScope {
    pub project_id: Option<String>,
    pub workflow_run_id: Option<String>,
    pub workflow_definition_id: Option<String>,
    pub task_run_id: Option<String>,
    pub task_definition_id: Option<String>,
    pub role_id: Option<String>,
}

/// `MemoryQuery`: free-text associative lookup; the default resolution is the tag level.
#[derive(Clone, Debug, PartialEq)]
pub struct MemoryQuery {
    pub text: String,
    pub resolution: MemoryResolution,
    pub max_results: usize,
    pub include_conflicts: bool,
    pub scope: MemoryBankScope,
    /// Normalized variants of the query's words (lemmas, synonyms) that count at reduced weight.
    pub expansion_terms: Vec<String>,
    /// As of: recall only memories valid at this time. `None`: current memories.
    pub valid_at_epoch_millis: Option<i64>,
}

impl MemoryQuery {
    /// A query for `text` with Kotlin's defaults (tag resolution, 12 results, conflicts included).
    pub fn new(text: &str) -> Result<Self> {
        if text.trim().is_empty() {
            return Err(MemoryError::Invalid(
                "Memory query must not be blank".into(),
            ));
        }
        Ok(Self {
            text: text.to_string(),
            resolution: MemoryResolution::Tag,
            max_results: 12,
            include_conflicts: true,
            scope: MemoryBankScope::default(),
            expansion_terms: Vec::new(),
            valid_at_epoch_millis: None,
        })
    }

    pub(crate) fn has_affinity(&self) -> bool {
        let s = &self.scope;
        s.project_id.is_some()
            || s.workflow_run_id.is_some()
            || s.workflow_definition_id.is_some()
            || s.task_run_id.is_some()
            || s.task_definition_id.is_some()
            || s.role_id.is_some()
    }
}

/// `MemoryTagQuery`: tag-addressed recall for agents that already carry semantic tags.
#[derive(Clone, Debug, PartialEq)]
pub struct MemoryTagQuery {
    pub tags: Vec<String>,
    pub resolution: MemoryResolution,
    pub max_results: usize,
    pub include_conflicts: bool,
    pub scope: MemoryBankScope,
    pub valid_at_epoch_millis: Option<i64>,
}

impl MemoryTagQuery {
    pub fn new(tags: &[&str]) -> Result<Self> {
        if tags.is_empty() || tags.iter().any(|t| t.trim().is_empty()) {
            return Err(MemoryError::Invalid(
                "Memory tag query needs non-blank tags".into(),
            ));
        }
        Ok(Self {
            tags: tags.iter().map(|t| t.to_string()).collect(),
            resolution: MemoryResolution::Tag,
            max_results: 12,
            include_conflicts: true,
            scope: MemoryBankScope::default(),
            valid_at_epoch_millis: None,
        })
    }

    fn as_query(&self) -> MemoryQuery {
        MemoryQuery {
            text: self.tags.join(" "),
            resolution: self.resolution,
            max_results: self.max_results,
            include_conflicts: self.include_conflicts,
            scope: self.scope.clone(),
            expansion_terms: Vec::new(),
            valid_at_epoch_millis: self.valid_at_epoch_millis,
        }
    }
}

/// `MemoryRecallHit`.
#[derive(Clone, Debug, PartialEq)]
pub struct MemoryRecallHit {
    pub node: Arc<MemoryNode>,
    pub score: f32,
    pub conflicts: Vec<Arc<MemoryNode>>,
    pub deliberations: Vec<Arc<MemoryNode>>,
    pub outline: Vec<Arc<MemoryNode>>,
}

/// `MemoryRecallBundle`.
#[derive(Clone, Debug, PartialEq)]
pub struct MemoryRecallBundle {
    pub query: MemoryQuery,
    pub hits: Vec<MemoryRecallHit>,
}

/// A vector a bank could not be given, of a memory it holds.
struct Unsaved {
    id: String,
    unit: Vec<f32>,
}

/// The vectors no bank of the lineage took, and what the banks held when they were made.
#[derive(Default)]
struct UnsavedState {
    seen: Vec<(i64, usize)>,
    vectors: Vec<Unsaved>,
}

/// Recall over a lineage of banks (own bank first).
pub struct GraphRecall {
    banks: Vec<Arc<SqlMemoryStore>>,
    embedder: Option<Arc<dyn TextEmbedder>>,
    second_embedder: Option<Arc<dyn TextEmbedder>>,
    word_net: Option<Arc<dyn WordNetLexicon + Send + Sync>>,
    /// The space whose saved vectors contexts are made from; none without a vector model.
    context_space: Option<String>,
    graph: Mutex<Graph>,
    /// How long the lineage's memories are together, and the banks' revisions when that was worked out.
    lengths: Mutex<Option<(Vec<i64>, Lengths)>>,
    unsaved: Mutex<UnsavedState>,
}

impl std::fmt::Debug for GraphRecall {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("GraphRecall")
            .field("banks", &self.banks.len())
            .finish()
    }
}

/// The memories a query may recall: those of the project it names, or every active memory, and how near each is to what is asked for.
struct Scope<'l, 'r, 'c> {
    lineage: &'l Lineage<'r, 'c>,
    near: HashMap<Key, f32>,
    narrowed: bool,
}

impl<'l, 'r, 'c> Scope<'l, 'r, 'c> {
    fn of(lineage: &'l Lineage<'r, 'c>, query: &MemoryQuery) -> Result<Self> {
        Ok(Self {
            lineage,
            near: lineage.affinities(query)?,
            narrowed: query.scope.project_id.is_some(),
        })
    }

    fn admits(&self, key: Key) -> Result<bool> {
        Ok((!self.narrowed || self.near.contains_key(&key)) && self.lineage.is_active(key)?)
    }

    fn admits_of(&self, key: Key, kinds: &[MemoryNodeKind]) -> Result<bool> {
        Ok(self.lineage.is_of(key, kinds)? && self.admits(key)?)
    }

    fn affinity(&self, key: Key) -> f32 {
        self.near.get(&key).copied().unwrap_or(0.0)
    }
}

/// A memory the walk starts from.
#[derive(Clone, Copy, Debug)]
struct Seed {
    key: Key,
    score: f32,
}

/// How near memories are to a question, each way it was measured.
#[derive(Debug, Default)]
struct Nearness {
    words: HashMap<Key, f32>,
    tags: HashMap<Key, f32>,
    meaning: HashMap<Key, f32>,
}

/// `keys` in the order their memories were written, own bank first.
fn as_written(lineage: &Lineage<'_, '_>, keys: HashSet<Key>) -> Result<Vec<Key>> {
    let mut placed = Vec::with_capacity(keys.len());
    for key in keys {
        if let Some(place) = lineage.place(key)? {
            placed.push(((place.bank, place.row), key));
        }
    }
    placed.sort_unstable();
    Ok(placed.into_iter().map(|(_, key)| key).collect())
}

/// `keys` in the order of their memories' ids.
fn by_id<'k>(lineage: &Lineage<'_, '_>, keys: impl Iterator<Item = &'k Key>) -> Result<Vec<Key>> {
    let mut named = Vec::new();
    for key in keys {
        named.push((lineage.id(*key)?, *key));
    }
    named.sort_by(|a, b| a.0.cmp(&b.0));
    Ok(named.into_iter().map(|(_, key)| key).collect())
}

/// Puts what `alike` says is equal among the first `wanted` of `sorted` in the order of the memories' ids.
fn settle_ties<T: Copy>(
    lineage: &Lineage<'_, '_>,
    sorted: &mut [T],
    wanted: usize,
    key: impl Fn(&T) -> Key,
    alike: impl Fn(&T, &T) -> bool,
) -> Result<()> {
    let mut from = 0;
    while from < wanted.min(sorted.len()) {
        let run = &sorted[from..];
        let until = from + run.iter().take_while(|t| alike(&run[0], t)).count().max(1);
        if until - from > 1 {
            let mut named = Vec::with_capacity(until - from);
            for item in &sorted[from..until] {
                named.push((lineage.id(key(item))?, *item));
            }
            named.sort_by(|a, b| a.0.cmp(&b.0));
            for (place, (_, item)) in sorted[from..until].iter_mut().zip(named) {
                *place = item;
            }
        }
        from = until;
    }
    Ok(())
}

impl GraphRecall {
    /// Recall over `banks` (the workflow's own bank first, then its ancestors, then read-only neighbours), each read once however often it is
    /// named.
    pub fn new(banks: Vec<Arc<SqlMemoryStore>>) -> Self {
        assert!(!banks.is_empty(), "A recall reads at least one bank");
        let mut once: Vec<Arc<SqlMemoryStore>> = Vec::with_capacity(banks.len());
        for bank in banks {
            if !once.iter().any(|b| Arc::ptr_eq(b, &bank)) {
                once.push(bank);
            }
        }
        Self {
            banks: once,
            embedder: None,
            second_embedder: None,
            word_net: None,
            context_space: None,
            graph: Mutex::default(),
            lengths: Mutex::default(),
            unsaved: Mutex::default(),
        }
    }

    /// Recall also follows what is alike in its surroundings though nothing links it ([`Contexts`]), by the vectors saved in `space`.
    pub fn with_contexts(mut self, space: &str) -> Self {
        self.context_space = Some(space.to_string());
        self
    }

    /// Adds meaning to recall: memories similar to the query become candidates even without a shared word.
    pub fn with_embedder(mut self, embedder: Arc<dyn TextEmbedder>) -> Self {
        self.embedder = Some(embedder);
        self
    }

    /// A loaded WordNet: keyword matching also tries each single word in its base forms (`keywordForms`).
    pub fn with_word_net(mut self, word_net: Arc<dyn WordNetLexicon + Send + Sync>) -> Self {
        self.word_net = Some(word_net);
        self
    }

    /// The second stage's embedder: re-ranks the top seeds with the vectors saved for them.
    pub fn with_second_embedder(mut self, embedder: Arc<dyn TextEmbedder>) -> Self {
        self.second_embedder = Some(embedder);
        self
    }

    fn lexicon(&self) -> Option<&dyn WordNetLexicon> {
        self.word_net.as_deref().map(|w| w as &dyn WordNetLexicon)
    }

    /// The bytes this recall holds between questions.
    pub fn held_bytes(&self) -> usize {
        let graph = self.graph.lock().unwrap_or_else(|p| p.into_inner());
        let unsaved = self.unsaved.lock().unwrap_or_else(|p| p.into_inner());
        graph.contexts.bytes()
            + unsaved
                .vectors
                .iter()
                .map(|v| v.id.len() + v.unit.len() * 4)
                .sum::<usize>()
    }

    // ---- similarity -------------------------------------------------------------------------------------------

    /// Makes the vectors the banks' memories lack, when the embedder can: each once. The own bank keeps those of its memories; one that takes none
    /// (read-only, or an ancestor's) has them held here.
    fn embed_missing(&self) -> Result<()> {
        let Some(embedder) = self.embedder.as_ref().filter(|e| e.embeds_memories()) else {
            return Ok(());
        };
        let space = embedder.space();
        let mut state = self.unsaved.lock().unwrap_or_else(|p| p.into_inner());
        let held = |bank: &SqlMemoryStore| Ok((bank.revision()?, bank.vector_count(&space)?));
        let seen: Vec<_> = self.banks.iter().map(|b| held(b)).collect::<Result<_>>()?;
        if state.seen == seen {
            return Ok(());
        }
        let mut kept: Vec<Unsaved> = Vec::new();
        for (i, bank) in self.banks.iter().enumerate() {
            let missing = bank.without_vectors(&space)?;
            let texts: Vec<String> = missing.iter().map(|(_, text)| text.clone()).collect();
            if texts.is_empty() {
                continue;
            }
            let vectors = embedder.embed(&texts);
            if vectors.len() != texts.len() {
                continue;
            }
            let made = missing.into_iter().zip(vectors);
            if i == 0 && bank.is_writable() {
                let made: Vec<StoredVector> = made
                    .map(|((node_id, text), vector)| StoredVector {
                        text_hash: text_hash(&text),
                        node_id,
                        vector,
                    })
                    .collect();
                bank.save_vectors(&space, &made)?;
            } else {
                kept.extend(made.map(|((id, _), vector)| Unsaved {
                    id,
                    unit: normalized(&vector),
                }));
            }
        }
        state.vectors = kept;
        state.seen = self.banks.iter().map(|b| held(b)).collect::<Result<_>>()?;
        Ok(())
    }

    /// The active memories nearest the query, by similarity, read from the vectors the banks saved. None is left out for being less alike: one
    /// hardly alike only comes later. A vector made from another text than the memory's is made again, and put in `remade`.
    fn semantic_matches(
        &self,
        scope: &Scope<'_, '_, '_>,
        query: &MemoryQuery,
        remade: &mut Vec<StoredVector>,
    ) -> Result<HashMap<Key, f32>> {
        let Some(embedder) = &self.embedder else {
            return Ok(HashMap::new());
        };
        if query.text.trim().is_empty() || query.valid_at_epoch_millis.is_some() {
            return Ok(HashMap::new());
        }
        let vector = embedder
            .embed(std::slice::from_ref(&query.text))
            .into_iter()
            .next()
            .unwrap_or_default();
        if vector.is_empty() || vector.len() != embedder.dimension() {
            return Ok(HashMap::new());
        }
        let unit = normalized(&vector);
        let lineage = scope.lineage;
        let mut alike: Vec<(Key, Option<i32>, f32)> = Vec::new();
        for (bank, reading) in lineage.banks.iter().enumerate() {
            for (name, hash, closeness) in reading.alike(&embedder.space(), &unit)? {
                if closeness > 0.0 {
                    alike.push((lineage.key(bank, name)?, Some(hash), closeness));
                }
            }
        }
        {
            let unsaved = self.unsaved.lock().unwrap_or_else(|p| p.into_inner());
            for v in unsaved
                .vectors
                .iter()
                .filter(|v| v.unit.len() == unit.len())
            {
                if let Some(key) = lineage.find(&v.id)? {
                    alike.push((key, None, dot(&unit, &v.unit)));
                }
            }
        }
        alike.sort_by(|a, b| b.2.total_cmp(&a.2));
        let mut nearest: HashMap<Key, f32> = HashMap::new();
        for (key, hash, closeness) in alike {
            if closeness <= 0.0 {
                break;
            }
            if nearest.contains_key(&key) || !scope.admits(key)? {
                continue;
            }
            let node = lineage.read(key)?;
            if hash.is_none_or(|h| h == text_hash(&node.text)) {
                nearest.insert(key, closeness);
            } else if embedder.embeds_memories() {
                let made = embedder.embed(std::slice::from_ref(&node.text));
                if let Some(vector) = made.into_iter().next().filter(|v| v.len() == unit.len()) {
                    let closeness = dot(&unit, &normalized(&vector));
                    if closeness > 0.0 {
                        nearest.insert(key, closeness);
                    }
                    if lineage.place(key)?.is_some_and(|p| p.bank == 0) {
                        remade.push(StoredVector {
                            node_id: node.id.value.clone(),
                            text_hash: text_hash(&node.text),
                            vector,
                        });
                    }
                }
            }
        }
        Ok(nearest)
    }

    /// `seeds` scored by the second stage's vectors too, where it has made any for them.
    fn reranked(
        &self,
        lineage: &Lineage<'_, '_>,
        seeds: Vec<Seed>,
        text: &str,
    ) -> Result<Vec<Seed>> {
        let Some(second) = &self.second_embedder else {
            return Ok(seeds);
        };
        if seeds.is_empty() || text.trim().is_empty() {
            return Ok(seeds);
        }
        let Some(unit) = second
            .embed(&[text.to_string()])
            .into_iter()
            .next()
            .map(|v| normalized(&v))
        else {
            return Ok(seeds);
        };
        let mut out = seeds;
        for seed in &mut out {
            if let Some(alike) = lineage.alike_to(&second.space(), seed.key, &unit)? {
                seed.score += SECOND_RERANK_WEIGHT * alike.max(0.0);
            }
        }
        Ok(out)
    }

    // ---- what is near without a link ----------------------------------------------------------------------------

    /// The contexts of the lineage's memories: those held, or those an earlier run kept beside the own bank, for as long as they are of these
    /// banks ([`Graph::is_of`]), and otherwise made now and kept.
    fn contexts(&self, lineage: &Lineage<'_, '_>) -> Result<Arc<Contexts>> {
        let Some(space) = &self.context_space else {
            return Ok(Arc::default());
        };
        if vectors_of(lineage.banks, space)? == 0 {
            return Ok(Arc::default());
        }
        let mut graph = self.graph.lock().unwrap_or_else(|p| p.into_inner());
        if !graph.is_of(lineage, space)? {
            let file = self.banks[0].beside(".graph");
            let kept = match &file {
                Some(file) => Graph::kept(file, lineage, space)?,
                None => None,
            };
            *graph = match kept {
                Some(kept) => kept,
                None => {
                    let made = Graph::made(lineage, space, || contexts_of(lineage, space))?;
                    if let (Some(file), Some(bank)) = (&file, self.banks[0].path()) {
                        made.keep(file, bank);
                    }
                    made
                }
            };
        }
        Ok(graph.contexts.clone())
    }

    /// `bundle` with the few memories nearest to its best one in context that nothing links to it, after everything recall ranked: they take
    /// the place of none.
    fn with_context(&self, scope: &Scope<'_, '_, '_>, bundle: &mut Found) -> Result<()> {
        let query = &bundle.query;
        let (Some(best), Some(last)) = (bundle.hits.first(), bundle.hits.last()) else {
            return Ok(());
        };
        if query.valid_at_epoch_millis.is_some() || self.context_space.is_none() {
            return Ok(());
        }
        let kinds = query.resolution.node_kinds();
        let recalled: HashSet<Key> = bundle.hits.iter().map(|h| h.0).collect();
        let near =
            self.contexts(scope.lineage)?
                .around(best.0, CONTEXT_NEIGHBOURS, &mut |key| {
                    Ok(!recalled.contains(&key) && scope.admits_of(key, kinds)?)
                })?;
        let (best, last) = (best.1, last.1);
        bundle.hits.extend(
            near.into_iter()
                .filter(|n| n.closeness > 0.0)
                .map(|n| (n.id, (best * n.closeness).min(last))),
        );
        Ok(())
    }

    /// `bundle` with the few memories nearest to it through the graph of tags: those that hold a tag linked to one the question names, or to
    /// one its best memory holds. Like the ones [`Self::with_context`] adds, they come last and take the place of none.
    fn with_tags(
        &self,
        scope: &Scope<'_, '_, '_>,
        named: &[String],
        bundle: &mut Found,
    ) -> Result<()> {
        let query = &bundle.query;
        let (Some(space), Some(best), Some(last)) =
            (&self.context_space, bundle.hits.first(), bundle.hits.last())
        else {
            return Ok(());
        };
        if query.valid_at_epoch_millis.is_some() {
            return Ok(());
        }
        let lineage = scope.lineage;
        let last = last.1;
        let mut tags: HashSet<Key> = lineage.tags_of(best.0)?.into_iter().collect();
        for tag in named {
            tags.extend(lineage.find(&tag_id(tag))?);
        }
        let mut near = lineage.near_tags(space, &tags)?;
        for hit in &bundle.hits {
            near.remove(&hit.0);
        }
        let kinds = query.resolution.node_kinds();
        let mut admitted: Vec<(Key, f32)> = Vec::new();
        for (key, closeness) in near {
            if scope.admits_of(key, kinds)? {
                admitted.push((key, closeness));
            }
        }
        admitted.sort_by(|a, b| b.1.total_cmp(&a.1));
        settle_ties(
            lineage,
            &mut admitted,
            CONTEXT_NEIGHBOURS,
            |n| n.0,
            |a, b| a.1 == b.1,
        )?;
        bundle.hits.extend(
            admitted
                .into_iter()
                .take(CONTEXT_NEIGHBOURS)
                .map(|(key, closeness)| (key, last * closeness.min(1.0))),
        );
        Ok(())
    }

    // ---- recall -------------------------------------------------------------------------------------------------

    fn ask<T>(&self, f: impl FnOnce(&[Reading<'_>]) -> Result<T>) -> Result<T> {
        with_readings(&self.banks, f)
    }

    /// How long the lineage's memories are together: worked out again when a bank has changed, for what two banks both hold counts once.
    fn lengths(&self, lineage: &Lineage<'_, '_>, as_of: Option<i64>) -> Result<Lengths> {
        if as_of.is_some() {
            return lineage.lengths();
        }
        let revisions: Vec<i64> = lineage
            .banks
            .iter()
            .map(Reading::revision)
            .collect::<Result<_>>()?;
        let mut known = self.lengths.lock().unwrap_or_else(|p| p.into_inner());
        if let Some((of, lengths)) = &*known {
            if *of == revisions {
                return Ok(*lengths);
            }
        }
        let lengths = lineage.lengths()?;
        *known = Some((revisions, lengths));
        Ok(lengths)
    }

    /// How many active memories contain `term`, out of how many: the larger of the text frequency and the tag-keyword frequency.
    pub fn term_frequency(&self, term: &str) -> Result<(usize, usize)> {
        self.ask(|banks| {
            let lineage = Lineage::new(banks, None);
            let lower = term.to_lowercase();
            let memories = lineage.holders(&lower)?.len();
            Ok((
                memories.max(lineage.keyword_memory_count(&lower)?),
                self.lengths(&lineage, None)?.documents.max(0) as usize,
            ))
        })
    }

    /// Free-text GRIP.
    pub fn grip(&self, query: &MemoryQuery) -> Result<MemoryRecallBundle> {
        if query.valid_at_epoch_millis.is_none() {
            self.embed_missing()?;
        }
        let mut remade = Vec::new();
        let bundle = self.ask(|banks| {
            let lineage = Lineage::new(banks, query.valid_at_epoch_millis);
            self.grip_in(&lineage, query, &mut remade)
        })?;
        if let (Some(embedder), true) = (&self.embedder, self.banks[0].is_writable()) {
            self.banks[0].save_vectors(&embedder.space(), &remade)?;
        }
        Ok(bundle)
    }

    fn grip_in(
        &self,
        lineage: &Lineage<'_, '_>,
        query: &MemoryQuery,
        remade: &mut Vec<StoredVector>,
    ) -> Result<MemoryRecallBundle> {
        let scope = Scope::of(lineage, query)?;
        let query_lower = query.text.trim().to_lowercase();
        let weights = query_term_weights(query);
        // Only memories sharing a term, plus those that may say the question word for word, are scored.
        let mut holders: Vec<(String, usize)> = Vec::with_capacity(weights.len());
        let mut candidates: HashSet<Key> = HashSet::new();
        for (term, _) in &weights {
            let held = lineage.holders(term)?;
            holders.push((term.clone(), held.len()));
            candidates.extend(held);
        }
        let scoring =
            Bm25Scoring::new(self.lengths(lineage, query.valid_at_epoch_millis)?, holders);
        if query_lower.chars().nth(2).is_some() {
            candidates.extend(lineage.may_say(&query_lower)?);
        }
        let mut seeds: Vec<Seed> = Vec::new();
        let mut words: HashMap<Key, f32> = HashMap::new();
        for key in as_written(lineage, candidates)? {
            if !scope.admits(key)? {
                continue;
            }
            let node = lineage.read(key)?;
            let lexical = lexical_score(&weights, &query_lower, &node, &scoring);
            if lexical > 0.0 {
                words.insert(key, lexical);
                seeds.push(Seed {
                    key,
                    score: lexical,
                });
            }
        }
        // The tags the caller's own words name, and what holds those tags.
        let keyword_terms: Vec<String> = weights
            .iter()
            .filter(|w| w.1 >= 1.0)
            .map(|w| w.0.clone())
            .collect();
        let tokens = query_tokens(&query.text);
        let mut keywords: HashMap<Key, f32> = HashMap::new();
        for key in lineage.keyword_matches(&tokens, &keyword_terms, self.lexicon())? {
            if scope.admits(key)? {
                keywords.insert(key, KEYWORD_RELEVANCE);
            }
        }
        for seed in &mut seeds {
            seed.score = seed
                .score
                .max(keywords.get(&seed.key).copied().unwrap_or(0.0));
        }
        let semantic = self.semantic_matches(&scope, query, remade)?;
        let by_tag = keywords.keys().filter(|k| !words.contains_key(k));
        for key in by_id(lineage, by_tag)? {
            seeds.push(Seed {
                key,
                score: KEYWORD_RELEVANCE,
            });
        }
        // Meaning without a shared word: a seed whose relevance is its similarity, scaled down so a lexical match of the same strength ranks first.
        let by_meaning = semantic
            .keys()
            .filter(|k| !words.contains_key(k) && !keywords.contains_key(k));
        for key in by_id(lineage, by_meaning)? {
            seeds.push(Seed {
                key,
                score: semantic[&key] * SEMANTIC_RELEVANCE,
            });
        }
        // Every one of them is a seed: none is left out before the ranking has seen it.
        let seeds = self.reranked(lineage, seeds, &query.text)?;
        let near = Nearness {
            words,
            tags: keywords,
            meaning: semantic,
        };
        let mut found = recall_from_seeds(&scope, query, &seeds, &near)?;
        self.with_context(&scope, &mut found)?;
        let mut named = query_tokens_and_runs(&query.text);
        named.extend(
            keyword_terms
                .iter()
                .flat_map(|t| keyword_forms(t, self.lexicon())),
        );
        self.with_tags(&scope, &named, &mut found)?;
        found.told(lineage)
    }

    /// Tag-addressed GRIP.
    pub fn grip_tags(&self, tags: &MemoryTagQuery) -> Result<MemoryRecallBundle> {
        let query = tags.as_query();
        self.ask(|banks| {
            let lineage = &Lineage::new(banks, query.valid_at_epoch_millis);
            let scope = Scope::of(lineage, &query)?;
            let phrases: Vec<String> = tags
                .tags
                .iter()
                .map(|t| t.trim().to_lowercase())
                .filter(|t| !t.is_empty())
                .collect();
            let terms: HashSet<String> = tags.tags.iter().flat_map(|t| memory_terms(t)).collect();
            let mut candidates: HashSet<Key> = HashSet::new();
            for term in &terms {
                candidates.extend(lineage.holders(term)?);
            }
            for phrase in &phrases {
                candidates.extend(lineage.may_say(phrase)?);
                candidates.extend(lineage.tags_within(phrase)?);
            }
            candidates.extend(lineage.of_kind(MemoryNodeKind::Category)?);
            let mut seeds: Vec<Seed> = Vec::new();
            for key in as_written(lineage, candidates)? {
                if !scope.admits_of(key, SEMANTIC_CUE_KINDS)? {
                    continue;
                }
                let score = tag_address_score(&phrases, &terms, &*lineage.read(key)?);
                if score > 0.0 {
                    seeds.push(Seed { key, score });
                }
            }
            let mut found = recall_from_seeds(&scope, &query, &seeds, &Nearness::default())?;
            self.with_context(&scope, &mut found)?;
            self.with_tags(&scope, &phrases, &mut found)?;
            found.told(lineage)
        })
    }

    /// Explicitly descend or ascend from a known memory when tag cues are insufficient.
    pub fn expand(
        &self,
        node_id: &MemoryNodeId,
        resolution: MemoryResolution,
        max_results: usize,
        include_conflicts: bool,
    ) -> Result<Vec<MemoryRecallHit>> {
        if max_results == 0 {
            return Err(MemoryError::Invalid(
                "expand needs a positive result limit".into(),
            ));
        }
        self.ask(|banks| {
            let lineage = &Lineage::new(banks, None);
            let start = match lineage.find(&node_id.value)? {
                Some(key) if lineage.place(key)?.is_some() => key,
                _ => {
                    return Err(MemoryError::Invalid(format!(
                        "Memory node {} was not found",
                        node_id.value
                    )))
                }
            };
            let mut reached: Vec<(Key, usize, f32)> =
                project_to_kinds(lineage, start, resolution.node_kinds(), MAX_RECALL_DEPTH)?
                    .into_iter()
                    .map(|(key, (depth, strength))| {
                        (key, depth, weighted_traversal_score(strength, depth))
                    })
                    .collect();
            reached.sort_by(|a, b| b.2.total_cmp(&a.2).then_with(|| a.1.cmp(&b.1)));
            settle_ties(
                lineage,
                &mut reached,
                max_results,
                |r| r.0,
                |a, b| a.1 == b.1 && a.2 == b.2,
            )?;
            reached.truncate(max_results);
            let mut query = MemoryQuery::new(&node_id.value)?;
            query.include_conflicts = include_conflicts;
            let hits = reached.into_iter().map(|(key, _, score)| (key, score));
            Found {
                query,
                hits: hits.collect(),
            }
            .told(lineage)
            .map(|bundle| bundle.hits)
        })
    }
}

/// What a recall found, by number, before it is read whole.
struct Found {
    query: MemoryQuery,
    hits: Vec<(Key, f32)>,
}

impl Found {
    /// Reads what was found: each memory with what it conflicts with, and its place in its episode's summary tree.
    fn told(self, lineage: &Lineage<'_, '_>) -> Result<MemoryRecallBundle> {
        let mut hits = Vec::with_capacity(self.hits.len());
        for (key, score) in self.hits {
            let (conflicts, deliberations) = if self.query.include_conflicts {
                (lineage.conflicts_for(key)?, lineage.deliberations_for(key)?)
            } else {
                Default::default()
            };
            hits.push(MemoryRecallHit {
                node: lineage.node(key)?,
                score,
                conflicts,
                deliberations,
                outline: lineage.outline_for(key)?,
            });
        }
        Ok(MemoryRecallBundle {
            query: self.query,
            hits,
        })
    }
}

/// The contexts of a lineage, read from its banks a memory at a time.
fn contexts_of(lineage: &Lineage<'_, '_>, space: &str) -> Result<Contexts> {
    let mut items: Vec<Item> = Vec::new();
    let mut links: Vec<Link> = Vec::new();
    for (bank, reading) in lineage.banks.iter().enumerate() {
        let mut at: HashMap<i64, usize> = HashMap::new();
        let first = items.len();
        reading.each_light(|name, kind, light| {
            let kind = adapter::node_kind(kind);
            let text = match kind.is_thing() {
                false => None,
                true => Some(match reading.text(name)?.strip_prefix(TAG_ID) {
                    Some(said) => said.to_string(),
                    None => reading.node(name)?.map(|n| n.text).unwrap_or_default(),
                }),
            };
            let mut sections = Vec::with_capacity(light.sections.len());
            for section in light.sections {
                sections.push(lineage.key(bank, section)?);
            }
            at.insert(name, items.len());
            items.push(Item {
                id: lineage.key(bank, name)?,
                thing: text.map(|t| thing(kind, &t)),
                sections,
            });
            Ok(())
        })?;
        // A tag is said where the memories that hold it are.
        let mut said: Vec<(i64, i64)> = Vec::new();
        reading.each_tagged(|tag, memory| said.push((tag, memory)))?;
        let own: Vec<usize> = items[first..].iter().map(|i| i.sections.len()).collect();
        for (tag, memory) in said {
            links.push(Link {
                from: lineage.key(bank, tag)?,
                to: lineage.key(bank, memory)?,
                made_of: false,
            });
            if let (Some(tag), Some(memory)) = (at.get(&tag), at.get(&memory)) {
                let sections = items[*memory].sections[..own[*memory - first]].to_vec();
                items[*tag].sections.extend(sections);
            }
        }
        let mut joined: Vec<(i64, i64, bool)> = Vec::new();
        reading.each_link(|from, to, made_of| joined.push((from, to, made_of)))?;
        for (from, to, made_of) in joined {
            links.push(Link {
                from: lineage.key(bank, from)?,
                to: lineage.key(bank, to)?,
                made_of,
            });
        }
    }
    for item in &mut items {
        item.sections.sort_unstable();
        item.sections.dedup();
    }
    Contexts::of(&items, &links, &mut |each| {
        for (bank, reading) in lineage.banks.iter().enumerate() {
            reading.each_vector(space, |name, vector| each(lineage.key(bank, name)?, vector))?;
        }
        Ok(())
    })
}

/// Everything `text` could name a tag by: its words but the stopwords, and every two and three that stand together.
fn query_tokens_and_runs(text: &str) -> Vec<String> {
    let tokens = query_tokens(text);
    let mut out: Vec<String> = tokens
        .iter()
        .filter(|t| !RECALL_STOPWORDS.contains(&t.as_str()))
        .cloned()
        .collect();
    for n in 2..=3 {
        out.extend(tokens.windows(n).map(|w| w.join(" ")));
    }
    out
}

/// The caller's terms at weight 1 (stopwords dropped unless nothing else is left); expansions at 0.4.
fn query_term_weights(query: &MemoryQuery) -> Vec<(String, f64)> {
    let own = memory_terms(&query.text);
    let content: Vec<String> = own
        .iter()
        .filter(|t| !RECALL_STOPWORDS.contains(&t.as_str()))
        .cloned()
        .collect();
    let content = if content.is_empty() { own } else { content };
    let mut weights: IndexMap<String, f64> = IndexMap::new();
    for t in content {
        weights.insert(t, 1.0);
    }
    for t in query.expansion_terms.iter().flat_map(|e| memory_terms(e)) {
        if !weights.contains_key(&t) && !RECALL_STOPWORDS.contains(&t.as_str()) {
            weights.insert(t, EXPANSION_WEIGHT);
        }
    }
    weights.into_iter().collect()
}

fn lower_text(node: &MemoryNode) -> String {
    node.text.trim().to_lowercase()
}

/// Lexical relevance in 0..1: BM25F normalized by the query's best possible score (0.8) and an exact-phrase match (0.2).
fn lexical_score(
    weights: &[(String, f64)],
    query_lower: &str,
    node: &MemoryNode,
    scoring: &Bm25Scoring,
) -> f32 {
    let bm25 = bm25::score(&Fields::of(node), weights, scoring);
    let exact = if !query_lower.is_empty() && lower_text(node).contains(query_lower) {
        0.2f32
    } else {
        0.0
    };
    if bm25 <= 0.0 && exact <= 0.0 {
        return 0.0;
    }
    bm25 * 0.8f32 + exact
}

/// Whether `phrase` (longer than one character) is of a script whose words the index does not hold whole: one written without spaces (Chinese,
/// Japanese, Korean with its joined particles, Thai, Lao, Burmese, Khmer), or one with vowel signs, where the index parts a word.
fn missed_by_words(phrase: &str) -> bool {
    use unicode_general_category::{get_general_category, GeneralCategory as Gc};
    phrase.chars().nth(1).is_some()
        && phrase.chars().any(|c| {
            matches!(c,
                '\u{3005}'..='\u{3007}' | '\u{3040}'..='\u{30FF}' | '\u{31F0}'..='\u{31FF}' | '\u{3400}'..='\u{4DBF}'
                | '\u{4E00}'..='\u{9FFF}' | '\u{F900}'..='\u{FAFF}' | '\u{AC00}'..='\u{D7A3}' | '\u{0E00}'..='\u{0EFF}'
                | '\u{1000}'..='\u{109F}' | '\u{1780}'..='\u{17FF}' | '\u{20000}'..='\u{323AF}')
                || matches!(get_general_category(c), Gc::NonspacingMark | Gc::SpacingMark)
        })
}

fn tag_address_score(phrases: &[String], terms: &HashSet<String>, node: &MemoryNode) -> f32 {
    let text = lower_text(node);
    // A phrase the word index cannot hold whole is said where it stands in the text.
    if phrases
        .iter()
        .any(|p| *p == text || (missed_by_words(p) && text.contains(p.as_str())))
    {
        return 1.0;
    }
    if terms.is_empty() {
        return 0.0;
    }
    let mut node_terms: HashSet<String> = memory_terms(&node.text).into_iter().collect();
    for value in node.metadata.values() {
        node_terms.extend(memory_terms(value));
    }
    if node_terms.is_empty() {
        return 0.0;
    }
    let overlap =
        terms.iter().filter(|t| node_terms.contains(*t)).count() as f32 / terms.len() as f32;
    let bonus = if phrases
        .iter()
        .any(|p| text.contains(p.as_str()) || p.contains(text.as_str()))
    {
        0.25f32
    } else {
        0.0
    };
    (overlap * 0.75f32 + bonus).clamp(0.0, 1.0)
}

/// Orders recall candidates by weighted reciprocal rank fusion (Cormack et al.): relevance (weight 2), scope
/// affinity (0.4, when the query is scoped), salience (0.15), confidence (0.1), recency (0.15) and, when present, keyword weight (0.5) and
/// semantic similarity (1.0), each as Σ w / (k + rank) with k = 10 and competition ranking (equal values
/// share the better rank). A tag in common scores as much as every word in common, so many are equally relevant: of
/// those, the ones nearer the question in words rank first. The returned score stays the relevance itself.
/// Ties end in the memory id, so the order is total. The first `query.max_results` are returned.
fn fused_order(
    scope: &Scope<'_, '_, '_>,
    query: &MemoryQuery,
    candidates: Vec<(Key, f32)>,
    near: &Nearness,
) -> Result<Vec<(Key, f32)>> {
    let of = |held: &HashMap<Key, f32>| -> Vec<f64> {
        candidates
            .iter()
            .map(|c| f64::from(held.get(&c.0).copied().unwrap_or(0.0)))
            .collect()
    };
    let mut fused = vec![0f64; candidates.len()];
    let relevance: Vec<(f64, f64)> = candidates
        .iter()
        .map(|c| f64::from(c.1))
        .zip(of(&near.words))
        .collect();
    add_ranks(&mut fused, FUSION_RELEVANCE, &relevance);
    let mut add = |weight: f64, values: Vec<f64>| {
        let values: Vec<(f64, f64)> = values.into_iter().map(|v| (v, 0.0)).collect();
        add_ranks(&mut fused, weight, &values);
    };
    if query.has_affinity() {
        let affinities = candidates.iter().map(|c| f64::from(scope.affinity(c.0)));
        add(FUSION_SCOPE, affinities.collect());
    }
    let mut lights = Vec::with_capacity(candidates.len());
    for (key, _) in &candidates {
        lights.push(scope.lineage.light(*key)?);
    }
    add(
        FUSION_SALIENCE,
        lights.iter().map(|l| f64::from(l.salience)).collect(),
    );
    add(
        FUSION_CONFIDENCE,
        lights.iter().map(|l| f64::from(l.confidence)).collect(),
    );
    add(
        FUSION_RECENCY,
        lights.iter().map(|l| l.created_at as f64).collect(),
    );
    if !near.tags.is_empty() {
        add(FUSION_KEYWORDS, of(&near.tags));
    }
    if !near.meaning.is_empty() {
        add(FUSION_SEMANTIC, of(&near.meaning));
    }
    let mut order: Vec<usize> = (0..candidates.len()).collect();
    let ranked = |a: usize, b: usize| {
        fused[b]
            .total_cmp(&fused[a])
            .then_with(|| candidates[b].1.total_cmp(&candidates[a].1))
    };
    order.sort_by(|a, b| ranked(*a, *b));
    settle_ties(
        scope.lineage,
        &mut order,
        query.max_results,
        |i| candidates[*i].0,
        |a, b| ranked(*a, *b).is_eq(),
    )?;
    let first = order.into_iter().take(query.max_results);
    Ok(first.map(|i| candidates[i]).collect())
}

/// Adds to each of `fused` what its value's rank among `values` is worth at `weight`; the second number tells equal first ones apart.
fn add_ranks(fused: &mut [f64], weight: f64, values: &[(f64, f64)]) {
    let mut sorted = values.to_vec();
    sorted.sort_by(|a, b| b.0.total_cmp(&a.0).then_with(|| b.1.total_cmp(&a.1)));
    let bits = |v: &(f64, f64)| (v.0.to_bits(), v.1.to_bits());
    let mut rank_of: HashMap<(u64, u64), usize> = HashMap::new();
    for (rank, v) in sorted.iter().enumerate() {
        rank_of.entry(bits(v)).or_insert(rank);
    }
    for (sum, v) in fused.iter_mut().zip(values) {
        *sum += weight / (FUSION_K + 1.0 + rank_of[&bits(v)] as f64);
    }
}

fn recall_from_seeds(
    scope: &Scope<'_, '_, '_>,
    query: &MemoryQuery,
    seeds: &[Seed],
    near: &Nearness,
) -> Result<Found> {
    let target_kinds = query.resolution.node_kinds();
    let mut walk = scope.lineage.walk();
    let mut projected: IndexMap<Key, f32> = IndexMap::new();
    for seed in seeds {
        if scope.lineage.is_of(seed.key, target_kinds)? {
            let best = projected.entry(seed.key).or_default();
            *best = best.max(seed.score);
        }
    }
    // One walk from every seed at once. A path's score is linear in its edge strength, so carrying
    // seedScore x strength per memory and keeping the max per hop equals the best over separate walks.
    let mut best_path: IndexMap<Key, f32> = IndexMap::new();
    let mut frontier: IndexMap<Key, f32> = IndexMap::new();
    for seed in seeds {
        let best = frontier.entry(seed.key).or_default();
        *best = best.max(seed.score);
    }
    for depth in 0..=MAX_RECALL_DEPTH {
        for (key, value) in &frontier {
            let candidate = value * weighted_traversal_score(1.0, depth);
            if candidate > best_path.get(key).copied().unwrap_or(0.0)
                && scope.admits_of(*key, target_kinds)?
            {
                best_path.insert(*key, candidate);
            }
        }
        if depth == MAX_RECALL_DEPTH {
            break;
        }
        let mut next: IndexMap<Key, f32> = IndexMap::new();
        for (key, value) in &frontier {
            let step = walk.step(*key)?;
            let fan = fan_damping(step.links);
            for neighbor in &step.neighbors {
                let carried = value * neighbor.weight * fan;
                if carried > 0.0 && carried > next.get(&neighbor.key).copied().unwrap_or(0.0) {
                    next.insert(neighbor.key, carried);
                }
            }
        }
        frontier = next;
    }
    for (key, path_score) in best_path {
        let best = projected.entry(key).or_default();
        *best = best.max(path_score);
    }
    let candidates = projected.into_iter().collect();
    Ok(Found {
        hits: fused_order(scope, query, candidates, near)?,
        query: query.clone(),
    })
}

/// The strongest weighted path to each requested node kind up to `max_depth`: depth is bounded, so the
/// strongest cumulative edge strength is kept for every memory at each depth without a global visited set.
fn project_to_kinds(
    lineage: &Lineage<'_, '_>,
    start: Key,
    target_kinds: &[MemoryNodeKind],
    max_depth: usize,
) -> Result<IndexMap<Key, (usize, f32)>> {
    let mut result: IndexMap<Key, (usize, f32)> = IndexMap::new();
    let mut walk = lineage.walk();
    let mut frontier: IndexMap<Key, f32> = IndexMap::from([(start, 1.0)]);
    for depth in 0..=max_depth {
        for (key, strength) in &frontier {
            if lineage.is_of(*key, target_kinds)? && lineage.is_active(*key)? {
                let candidate = weighted_traversal_score(*strength, depth);
                if result
                    .get(key)
                    .is_none_or(|(d, s)| candidate > weighted_traversal_score(*s, *d))
                {
                    result.insert(*key, (depth, *strength));
                }
            }
        }
        if depth == max_depth {
            break;
        }
        let mut next: IndexMap<Key, f32> = IndexMap::new();
        for (key, strength) in &frontier {
            let step = walk.step(*key)?;
            let fan = fan_damping(step.links);
            for n in &step.neighbors {
                let cumulative = (strength * n.weight * fan).clamp(0.0, 1.0);
                if cumulative > 0.0 && next.get(&n.key).is_none_or(|e| cumulative > *e) {
                    next.insert(n.key, cumulative);
                }
            }
        }
        frontier = next;
    }
    Ok(result)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_phrase_the_word_index_cannot_hold_whole_is_found_where_it_stands() {
        for (phrase, whole) in [
            ("\u{7F13}\u{5B58}", true),
            ("\u{938}\u{930}\u{94D}\u{935}\u{930}", true),
            ("\u{BE4C}\u{B4DC}", true),
            ("cache", false),
            ("\u{43A}\u{44D}\u{448}", false),
            ("\u{7F13}", false),
        ] {
            assert_eq!(missed_by_words(phrase), whole, "{phrase}");
        }
    }
}
