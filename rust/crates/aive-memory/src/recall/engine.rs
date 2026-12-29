//! [`GraphRecall`]: `GraphMemoryTool`'s `grip(MemoryQuery)`, `grip(MemoryTagQuery)`, `expand` and
//! `termFrequency`, over a lineage of banks.
//!
//! Not ported (documented, not silently dropped): the keyed subgraph path (`subgraphRecall`, off by default
//! in Kotlin; its BM25 statistics differ by design), the generations reach (a bound on what is *held*, never on
//! what is read: this port holds one snapshot per bank under [`BankBudget`] and indexes every bank), and the
//! workflow-bank `provenance`. A missing pair summary is written at recall when the recall is given a
//! summarizer (`GraphRecall::with_summarizer`); without one the link is listed with `summary: None`.

use super::assoc::{fan_damping, weighted_traversal_score};
use super::bank_recall::{BankRecall, SharedBankRecalls};
use super::index::{keyword_forms, RecallIndex};
use super::vectors::{new_index, rescore_exact, TextEmbedder, VectorIndex, BINARY_RERANK_FACTOR};
use crate::bank::budget::{snapshot_size, BankBudget};
use crate::bank::codec::{cmp_utf16, java_string_hash, normalized};
use crate::bank::model::*;
use crate::bank::store::SqlMemoryStore;
use crate::bank::terms::{memory_terms, query_tokens};
use crate::consolidate::adapter;
use crate::consolidate::context::{Contexts, Item, Link};
use crate::consolidate::language::WordNetLexicon;
use crate::consolidate::pair_summary;
use crate::consolidate::summary_chain::SummarizerChain;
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
const CONTEXT_NEIGHBOURS: usize = crate::consolidate::semantic::PER_MEMORY;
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

    fn has_hard_scope(&self) -> bool {
        self.scope.project_id.is_some()
    }

    fn has_affinity(&self) -> bool {
        let s = &self.scope;
        s.project_id.is_some()
            || s.workflow_run_id.is_some()
            || s.workflow_definition_id.is_some()
            || s.task_run_id.is_some()
            || s.task_definition_id.is_some()
            || s.role_id.is_some()
    }

    fn matches_hard_scope(&self, episode: &MemoryEpisode) -> bool {
        self.scope.project_id.is_none() || self.scope.project_id == episode.project_id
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

/// A link delivered with a hit (it joins the hit and another delivered memory) and the summary of its two memories
/// together. With a summarizer the recall writes a missing summary (a counted violation); without one `summary` is `None`
/// for a link consolidation has not summarized yet.
#[derive(Clone, Debug, PartialEq)]
pub struct MemoryPairSummary {
    pub edge_id: MemoryEdgeId,
    pub relation: MemoryRelationKind,
    pub partner: MemoryNodeId,
    pub summary: Option<Arc<MemoryNode>>,
}

/// `MemoryRecallHit`.
#[derive(Clone, Debug, PartialEq)]
pub struct MemoryRecallHit {
    pub node: Arc<MemoryNode>,
    pub score: f32,
    pub conflicts: Vec<Arc<MemoryNode>>,
    pub deliberations: Vec<Arc<MemoryNode>>,
    pub pair_summaries: Vec<MemoryPairSummary>,
    pub outline: Vec<Arc<MemoryNode>>,
}

/// `MemoryRecallBundle`.
#[derive(Clone, Debug, PartialEq)]
pub struct MemoryRecallBundle {
    pub query: MemoryQuery,
    pub hits: Vec<MemoryRecallHit>,
}

/// One physical bank in a lineage view.
#[derive(Clone, Debug)]
pub struct RecallBank {
    /// A stable identity: the same bank is the same identity however it is reached.
    pub identity: String,
    pub store: Arc<SqlMemoryStore>,
}

#[derive(Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Debug)]
enum IndexKind {
    Flat,
    Quantized,
    Binary,
}

fn kind_for(active: usize) -> IndexKind {
    if active <= super::vectors::HNSW_THRESHOLD {
        IndexKind::Flat
    } else if active <= super::vectors::QUANTIZED_LIMIT {
        IndexKind::Quantized
    } else {
        IndexKind::Binary
    }
}

#[derive(Default)]
struct SemanticState {
    space: Option<String>,
    kind: Option<IndexKind>,
    index: Option<Box<dyn VectorIndex>>,
    /// The text each indexed memory was embedded from (as a hash): a bank replaced whole can reuse an id for new text.
    indexed_text: HashMap<MemoryNodeId, i32>,
}

/// The contexts of the lineage, and how many vectors they were made from.
#[derive(Default)]
struct ContextState {
    contexts: Arc<Contexts>,
    vectors: usize,
}

/// Recall over a lineage of banks (own bank first).
pub struct GraphRecall {
    banks: Vec<RecallBank>,
    budget: Arc<BankBudget>,
    embedder: Option<Arc<dyn TextEmbedder>>,
    second_embedder: Option<Arc<dyn TextEmbedder>>,
    word_net: Option<Arc<dyn WordNetLexicon + Send + Sync>>,
    summarizer: Option<Arc<SummarizerChain>>,
    parts: Arc<SharedBankRecalls>,
    view: Mutex<Option<Arc<RecallIndex>>>,
    semantic: Mutex<SemanticState>,
    /// The space whose saved vectors contexts are made from; none without a vector model.
    context_space: Option<String>,
    contexts: Mutex<ContextState>,
}

impl std::fmt::Debug for GraphRecall {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("GraphRecall")
            .field("banks", &self.banks.len())
            .finish()
    }
}

/// The memories a query may recall: those a hard scope narrowed them to, or every active memory.
struct ActiveScope<'a> {
    nodes: Vec<Arc<MemoryNode>>,
    scoped_ids: Option<HashSet<MemoryNodeId>>,
    index: &'a RecallIndex,
}

impl ActiveScope<'_> {
    fn contains(&self, id: &MemoryNodeId) -> bool {
        match &self.scoped_ids {
            Some(s) => s.contains(id),
            None => self.index.is_active(id),
        }
    }
}

type Seed = (Arc<MemoryNode>, f32);

/// Descending score, then salience, then confidence. Stable: ties stay in candidate order.
fn sort_seeds(seeds: &mut [Seed]) {
    seeds.sort_by(|a, b| {
        b.1.total_cmp(&a.1)
            .then_with(|| b.0.salience.total_cmp(&a.0.salience))
            .then_with(|| b.0.confidence.total_cmp(&a.0.confidence))
    });
}

impl GraphRecall {
    /// Recall over `banks` (the workflow's own bank first, then its ancestors, then read-only neighbours).
    pub fn new(banks: Vec<RecallBank>, budget: Arc<BankBudget>) -> Self {
        assert!(!banks.is_empty(), "A recall reads at least one bank");
        Self {
            banks,
            budget,
            embedder: None,
            second_embedder: None,
            word_net: None,
            summarizer: None,
            parts: Arc::default(),
            view: Mutex::new(None),
            semantic: Mutex::new(SemanticState::default()),
            context_space: None,
            contexts: Mutex::new(ContextState::default()),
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

    /// Shares the index of each bank with every other recall given `parts`.
    pub fn with_shared_parts(mut self, parts: Arc<SharedBankRecalls>) -> Self {
        self.parts = parts;
        self
    }

    /// The banks whose indexes this recall holds, each with its size ([`snapshot_size`]).
    pub fn held_sizes(&self) -> Vec<(String, u64)> {
        let view = self.view.lock().unwrap_or_else(|p| p.into_inner());
        view.iter()
            .flat_map(|v| &v.parts)
            .map(|p| (p.identity.clone(), snapshot_size(&p.snapshot)))
            .collect()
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

    /// Gives recall a summarizer: a link recalled before consolidation wrote its pair summary gets one now (`MemoryPairSummaries.ensure`
    /// into the own bank, counted as a violation on the chain's metrics), or, where the own bank cannot take it, one computed for this
    /// recall only. Without one a link is listed with `summary: None`.
    pub fn with_summarizer(mut self, chain: Arc<SummarizerChain>) -> Self {
        self.summarizer = Some(chain);
        self
    }

    /// Attaches to each hit the pair summary of every link between it and another delivered memory, and its place in its
    /// episode's summary tree.
    fn with_links(
        &self,
        index: &RecallIndex,
        mut bundle: MemoryRecallBundle,
    ) -> MemoryRecallBundle {
        if bundle.hits.is_empty() {
            return bundle;
        }
        let delivered: HashSet<MemoryNodeId> = bundle
            .hits
            .iter()
            .flat_map(|h| {
                std::iter::once(h.node.id.clone()).chain(h.conflicts.iter().map(|c| c.id.clone()))
            })
            .collect();
        let links: Vec<Vec<Arc<MemoryEdge>>> = bundle
            .hits
            .iter()
            .map(|hit| {
                index
                    .links_of(&hit.node.id)
                    .into_iter()
                    .filter(|e| delivered.contains(e.other(&hit.node.id)))
                    .collect()
            })
            .collect();
        let generated = self.missing_pair_summaries(index, &links);
        for (hit, mine) in bundle.hits.iter_mut().zip(links) {
            hit.pair_summaries = mine
                .into_iter()
                .map(|e| MemoryPairSummary {
                    edge_id: e.id.clone(),
                    relation: e.relation,
                    partner: e.other(&hit.node.id).clone(),
                    summary: index
                        .pair_summary_of(&e.id)
                        .or_else(|| generated.get(&e.id).cloned()),
                })
                .collect();
            hit.outline = index.outline_for(&hit.node);
        }
        bundle
    }

    /// The pair summaries the delivered links lack: written to the own bank, else computed for this recall; a failure leaves the link
    /// without one (Kotlin's `runCatchingCancellable`).
    fn missing_pair_summaries(
        &self,
        index: &RecallIndex,
        links: &[Vec<Arc<MemoryEdge>>],
    ) -> HashMap<MemoryEdgeId, Arc<MemoryNode>> {
        let mut generated = HashMap::new();
        let Some(chain) = &self.summarizer else {
            return generated;
        };
        let mut seen = HashSet::new();
        let missing: Vec<Arc<MemoryEdge>> = links
            .iter()
            .flatten()
            .filter(|e| seen.insert(e.id.clone()))
            .filter(|e| index.pair_summary_of(&e.id).is_none())
            .cloned()
            .collect();
        if missing.is_empty() {
            return generated;
        }
        chain.count_violations(missing.len() as u64);
        let now = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map_or(0, |d| d.as_millis() as i64);
        let ids: HashSet<String> = missing.iter().map(|e| e.id.value.clone()).collect();
        if let Ok(written) = pair_summary::ensure(&self.banks[0].store, &ids, now, chain) {
            for (id, node) in written {
                if let Ok(n) = adapter::bank_node(&node) {
                    generated.insert(MemoryEdgeId::new(id), Arc::new(n));
                }
            }
        }
        let rest: Vec<&Arc<MemoryEdge>> = missing
            .iter()
            .filter(|e| !generated.contains_key(&e.id))
            .collect();
        if !rest.is_empty() {
            let bank = adapter::bank_of(&index.merged_snapshot());
            for edge in rest {
                let edge = adapter::edge_of(edge);
                if let Ok(node) = pair_summary::summary_for(&bank, &edge, now, chain) {
                    if let Ok(n) = adapter::bank_node(&node) {
                        generated.insert(MemoryEdgeId::new(edge.id), Arc::new(n));
                    }
                }
            }
        }
        generated
    }

    /// Drops the held view and similarity index (derived caches); the next recall builds them again. Deletes no memory.
    pub fn drop_indexes(&self) {
        *self.view.lock().unwrap_or_else(|p| p.into_inner()) = None;
        *self.semantic.lock().unwrap_or_else(|p| p.into_inner()) = SemanticState::default();
        for b in &self.banks {
            self.budget.let_go(&b.identity);
        }
    }

    /// Forgets the similarity index and builds it again from the vectors the banks have saved now (a derived cache: no memory is
    /// touched). For a caller whose embedder cannot make a memory's vector itself, and who learns that vectors were saved since.
    pub fn rebuild_semantic(&self) -> Result<()> {
        *self.semantic.lock().unwrap_or_else(|p| p.into_inner()) = SemanticState::default();
        let index = self.index(None)?;
        self.refresh_semantic(&index)
    }

    fn own(&self) -> &SqlMemoryStore {
        &self.banks[0].store
    }

    /// The saved vectors of `ids` in `space`, from whichever bank of the lineage keeps each.
    fn saved_vectors(&self, space: &str, ids: &[String]) -> HashMap<String, StoredVector> {
        let mut found: HashMap<String, StoredVector> = HashMap::new();
        for bank in &self.banks {
            let wanted: Vec<String> = ids
                .iter()
                .filter(|id| !found.contains_key(*id))
                .cloned()
                .collect();
            if wanted.is_empty() {
                break;
            }
            found.extend(bank.store.fetch_vectors(space, &wanted).unwrap_or_default());
        }
        found
    }

    fn index(&self, valid_at: Option<i64>) -> Result<Arc<RecallIndex>> {
        let revisions: Vec<(String, i64)> = self
            .banks
            .iter()
            .map(|b| Ok((b.identity.clone(), b.store.revision()?)))
            .collect::<Result<_>>()?;
        let earlier = self.view.lock().unwrap_or_else(|p| p.into_inner()).clone();
        if valid_at.is_none() {
            if let Some(v) = &earlier {
                if v.is_for(&revisions) {
                    return Ok(v.clone());
                }
            }
        }
        let mut parts = Vec::with_capacity(self.banks.len());
        for (bank, (_, revision)) in self.banks.iter().zip(&revisions) {
            let held = earlier
                .as_ref()
                .and_then(|v| v.parts.iter().find(|p| p.identity == bank.identity))
                .cloned();
            // Another lineage may have the bank's index as it is now, or a later one than this lineage's.
            let held = match self.parts.held(&bank.identity) {
                Some(shared)
                    if held.as_ref().is_none_or(|h| {
                        shared.revision() == *revision || h.revision() < shared.revision()
                    }) =>
                {
                    Some(shared)
                }
                _ => held,
            };
            if let Some(h) = &held {
                if h.revision() == *revision {
                    parts.push(h.clone());
                    continue;
                }
            }
            let snapshot = self.budget.snapshot(&bank.identity, &bank.store)?;
            let part = held
                .as_ref()
                .and_then(|h| h.advanced(snapshot.clone()))
                .unwrap_or_else(|| BankRecall::build(snapshot, &bank.identity));
            let part = Arc::new(part);
            self.parts.share(&part);
            parts.push(part);
        }
        let index = Arc::new(RecallIndex::new(parts, valid_at));
        if valid_at.is_none() {
            *self.view.lock().unwrap_or_else(|p| p.into_inner()) = Some(index.clone());
            self.refresh_semantic(&index)?;
        }
        Ok(index)
    }

    // ---- similarity -------------------------------------------------------------------------------------------

    /// Brings the similarity index to the view's active memories: the ones no longer active leave, the ones new or
    /// whose text changed are embedded (a vector saved for the same text is read, not made again) and saved.
    fn refresh_semantic(&self, index: &RecallIndex) -> Result<()> {
        let Some(embedder) = &self.embedder else {
            return Ok(());
        };
        let active = index.active_list();
        let mut guard = self.semantic.lock().unwrap_or_else(|p| p.into_inner());
        let state = &mut *guard;
        let space = embedder.space();
        let dimension = embedder.dimension();
        let target = kind_for(active.len());
        let rebuild = state.space.as_deref() != Some(space.as_str())
            || state
                .index
                .as_ref()
                .is_some_and(|i| i.dimension() != dimension)
            || state.kind.is_some_and(|k| target > k);
        if rebuild || state.index.is_none() {
            state.index = Some(new_index(dimension, active.len(), true));
            state.kind = Some(target);
            state.space = Some(space.clone());
            state.indexed_text.clear();
            // A fresh index starts from the vectors the bank saved last time: only ones made from the memory's text as it is now.
            let wanted: HashMap<&str, i32> = active
                .iter()
                .map(|n| (n.id.value.as_str(), java_string_hash(&n.text)))
                .collect();
            let mut loaded: Vec<(String, i32, Vec<f32>)> = Vec::new();
            // Every bank of the lineage keeps the vectors of its own memories; a child's bank holds none for its ancestors'.
            for bank in &self.banks {
                let _ = bank.store.load_vectors(&space, |id, hash, v| {
                    if wanted.get(id) == Some(&hash) && v.len() == dimension {
                        loaded.push((id.to_string(), hash, v));
                    }
                });
            }
            let idx = state.index.as_mut().expect("just made");
            for (id, hash, v) in loaded {
                idx.upsert(&id, &v);
                state.indexed_text.insert(MemoryNodeId::new(id), hash);
            }
        }
        // A memory the view does not hold leaves the index.
        let gone: Vec<MemoryNodeId> = state
            .indexed_text
            .keys()
            .filter(|id| !index.is_active(id))
            .cloned()
            .collect();
        for id in gone {
            if let Some(i) = state.index.as_mut() {
                i.remove(&id.value);
            }
            state.indexed_text.remove(&id);
        }
        // A graph index sheds what it dropped once much of it is gone.
        if let Some(rebuilt) = state
            .index
            .as_ref()
            .filter(|i| i.needs_compaction(super::vectors::HNSW_COMPACT_MINIMUM))
            .and_then(|i| i.compacted())
        {
            state.index = Some(rebuilt);
        }
        let stale: Vec<&Arc<MemoryNode>> = active
            .iter()
            .filter(|n| state.indexed_text.get(&n.id) != Some(&java_string_hash(&n.text)))
            .collect();
        if !stale.is_empty() {
            let texts: Vec<String> = stale.iter().map(|n| n.text.clone()).collect();
            let embedded = embedder.embed(&texts);
            if embedded.len() == stale.len() {
                let mut saved = Vec::with_capacity(stale.len());
                for (node, vector) in stale.iter().zip(&embedded) {
                    let hash = java_string_hash(&node.text);
                    if let Some(i) = state.index.as_mut() {
                        i.upsert(&node.id.value, vector);
                    }
                    state.indexed_text.insert(node.id.clone(), hash);
                    saved.push(StoredVector {
                        node_id: node.id.value.clone(),
                        text_hash: hash,
                        vector: vector.clone(),
                    });
                }
                // Each bank keeps the vectors of its own memories. A bank opened read-only takes none: its vectors are made again next time.
                if self.own().is_writable() {
                    saved.retain(|v| {
                        index.parts[0]
                            .node(&MemoryNodeId::new(v.node_id.as_str()))
                            .is_some()
                    });
                    self.own().save_vectors(&space, &saved)?;
                }
            }
        }
        Ok(())
    }

    /// The active memories nearest the query, by similarity. None is left out for being less alike: one hardly alike only comes later.
    fn semantic_matches(
        &self,
        query: &MemoryQuery,
        active: &ActiveScope<'_>,
    ) -> Result<HashMap<MemoryNodeId, f32>> {
        let Some(embedder) = &self.embedder else {
            return Ok(HashMap::new());
        };
        if query.text.trim().is_empty() || query.valid_at_epoch_millis.is_some() {
            return Ok(HashMap::new());
        }
        let query_vector = embedder
            .embed(std::slice::from_ref(&query.text))
            .into_iter()
            .next()
            .unwrap_or_default();
        let state = self.semantic.lock().unwrap_or_else(|p| p.into_inner());
        let Some(index) = state.index.as_ref() else {
            return Ok(HashMap::new());
        };
        if query_vector.len() != index.dimension()
            || state.space.as_deref() != Some(embedder.space().as_str())
        {
            return Ok(HashMap::new());
        }
        let k = (query.max_results * 4).max(24);
        let filter = |id: &str| active.contains(&MemoryNodeId::new(id));
        let hits = match index.shortlist(&query_vector, k * BINARY_RERANK_FACTOR, &filter) {
            // A sign-bit index only shortlists: its candidates' exact vectors are re-scored from the bank's saved vectors.
            Some(shortlist) => {
                let space = embedder.space();
                let fetched = self.saved_vectors(&space, &shortlist);
                let exact: HashMap<String, Vec<f32>> =
                    fetched.into_iter().map(|(k, v)| (k, v.vector)).collect();
                rescore_exact(&query_vector, &shortlist, &exact, k)
            }
            None => index.search(&query_vector, k, &filter),
        };
        Ok(hits
            .into_iter()
            .filter(|h| h.score > 0.0)
            .map(|h| (MemoryNodeId::new(h.id), h.score))
            .collect())
    }

    /// The contexts of the lineage's memories, made again once a tenth more (or fewer) vectors are saved: a memory newer than that is
    /// recalled in every other way until then.
    fn contexts(&self, index: &RecallIndex) -> Result<Arc<Contexts>> {
        let Some(space) = &self.context_space else {
            return Ok(Arc::default());
        };
        let mut vectors = 0;
        for bank in &self.banks {
            vectors += bank.store.vector_count(space)?;
        }
        let mut state = self.contexts.lock().unwrap_or_else(|p| p.into_inner());
        if vectors.abs_diff(state.vectors) * 10 <= state.vectors {
            return Ok(state.contexts.clone());
        }
        let mut items: Vec<Item<'_>> = Vec::new();
        let mut links: Vec<Link<'_>> = Vec::new();
        for part in &index.parts {
            let nodes = part.snapshot.nodes.iter();
            items.extend(nodes.filter(|n| n.kind.is_clerk_memory()).map(|n| {
                Item {
                    id: &n.id.value,
                    kind: adapter::node_kind(n.kind),
                    text: &n.text,
                    sections: n
                        .source_section_ids
                        .iter()
                        .map(|s| s.value.as_str())
                        .collect(),
                }
            }));
            links.extend(part.snapshot.edges.iter().map(|e| Link {
                from: &e.from.value,
                to: &e.to.value,
                made_of: e.relation == MemoryRelationKind::ConsolidatedFrom,
            }));
        }
        let mut failed = None;
        let contexts = Arc::new(Contexts::of(&items, &links, &mut |each| {
            for bank in &self.banks {
                let read = bank.store.load_vectors(space, |id, _, v| each(id, &v));
                failed = read.err().or(failed.take());
            }
        }));
        if let Some(e) = failed {
            return Err(e);
        }
        *state = ContextState {
            contexts: contexts.clone(),
            vectors,
        };
        Ok(contexts)
    }

    /// `bundle` with the few memories nearest to its best one in context that nothing links to it, after everything recall ranked: they take
    /// the place of none.
    fn with_context(
        &self,
        index: &RecallIndex,
        active: &ActiveScope<'_>,
        mut bundle: MemoryRecallBundle,
    ) -> Result<MemoryRecallBundle> {
        let query = &bundle.query;
        let (Some(best), Some(last)) = (bundle.hits.first(), bundle.hits.last()) else {
            return Ok(bundle);
        };
        if query.valid_at_epoch_millis.is_some() {
            return Ok(bundle);
        }
        let kinds = query.resolution.node_kinds();
        let recalled: HashSet<&str> = bundle
            .hits
            .iter()
            .map(|h| h.node.id.value.as_str())
            .collect();
        let near = self
            .contexts(index)?
            .around(&best.node.id.value, CONTEXT_NEIGHBOURS, &|id| {
                let id = MemoryNodeId::new(id);
                !recalled.contains(id.value.as_str())
                    && active.contains(&id)
                    && index.node(&id).is_some_and(|n| kinds.contains(&n.kind))
            });
        let added: Vec<MemoryRecallHit> = near
            .into_iter()
            .filter(|n| n.closeness > 0.0)
            .filter_map(|n| {
                let node = index.node(&MemoryNodeId::new(n.id))?;
                let score = (best.score * n.closeness).min(last.score);
                Some(hit_of(index, query, node, score))
            })
            .collect();
        bundle.hits.extend(added);
        Ok(bundle)
    }

    /// `bundle` with the few memories nearest to it through the graph of tags: those that hold a tag linked to one the question names, or to
    /// one its best memory holds. Like the ones [`Self::with_context`] adds, they come last and take the place of none.
    fn with_tags(
        &self,
        index: &RecallIndex,
        active: &ActiveScope<'_>,
        named: &[String],
        mut bundle: MemoryRecallBundle,
    ) -> Result<MemoryRecallBundle> {
        let query = &bundle.query;
        let (Some(space), Some(best), Some(last)) =
            (&self.context_space, bundle.hits.first(), bundle.hits.last())
        else {
            return Ok(bundle);
        };
        if query.valid_at_epoch_millis.is_some() {
            return Ok(bundle);
        }
        let mut tags = named.to_vec();
        let mut near: HashMap<MemoryNodeId, f32> = HashMap::new();
        for bank in &self.banks {
            tags.extend(bank.store.tags_of(&best.node.id)?.into_iter().map(|t| t.0));
        }
        for bank in &self.banks {
            for (id, closeness) in bank.store.memories_near_tags(space, &tags)? {
                let held = near.entry(id).or_default();
                *held = held.max(closeness);
            }
        }
        let kinds = query.resolution.node_kinds();
        for hit in &bundle.hits {
            near.remove(&hit.node.id);
        }
        let mut near: Vec<(Arc<MemoryNode>, f32)> = near
            .into_iter()
            .filter(|(id, _)| active.contains(id))
            .filter_map(|(id, closeness)| Some((index.node(&id)?, closeness)))
            .filter(|(node, _)| kinds.contains(&node.kind))
            .collect();
        near.sort_by(|a, b| {
            b.1.total_cmp(&a.1)
                .then_with(|| cmp_utf16(&a.0.id.value, &b.0.id.value))
        });
        let added: Vec<MemoryRecallHit> = near
            .into_iter()
            .take(CONTEXT_NEIGHBOURS)
            .map(|(node, closeness)| hit_of(index, query, node, last.score * closeness.min(1.0)))
            .collect();
        bundle.hits.extend(added);
        Ok(bundle)
    }

    /// `seeds` re-ordered by the second stage's vectors, where it has made any for them.
    fn reranked(&self, seeds: Vec<Seed>, text: &str) -> Vec<Seed> {
        let Some(second) = &self.second_embedder else {
            return seeds;
        };
        if seeds.is_empty() || text.trim().is_empty() {
            return seeds;
        }
        let ids: Vec<String> = seeds.iter().map(|s| s.0.id.value.clone()).collect();
        let saved = self.saved_vectors(&second.space(), &ids);
        if saved.is_empty() {
            return seeds;
        }
        let Some(query) = second
            .embed(&[text.to_string()])
            .into_iter()
            .next()
            .map(|v| normalized(&v))
        else {
            return seeds;
        };
        let mut out: Vec<Seed> = seeds
            .into_iter()
            .map(|(node, score)| {
                let vector = saved
                    .get(&node.id.value)
                    .filter(|s| s.vector.len() == query.len())
                    .map(|s| normalized(&s.vector));
                match vector {
                    None => (node, score),
                    Some(v) => {
                        let mut dot = 0f32;
                        for i in 0..query.len() {
                            dot += query[i] * v[i];
                        }
                        (node, score + SECOND_RERANK_WEIGHT * dot.max(0.0))
                    }
                }
            })
            .collect();
        sort_seeds(&mut out);
        out
    }

    // ---- recall -------------------------------------------------------------------------------------------------

    fn active_nodes<'a>(&self, index: &'a RecallIndex, query: &MemoryQuery) -> ActiveScope<'a> {
        let all = index.active_list();
        if !query.has_hard_scope() {
            return ActiveScope {
                nodes: all,
                scoped_ids: None,
                index,
            };
        }
        let scoped: Vec<Arc<MemoryNode>> = all
            .into_iter()
            .filter(|n| {
                !n.source_episode_ids.is_empty()
                    && n.source_episode_ids.iter().any(|e| {
                        index
                            .episode(e)
                            .is_some_and(|ep| query.matches_hard_scope(&ep))
                    })
            })
            .collect();
        let ids = scoped.iter().map(|n| n.id.clone()).collect();
        ActiveScope {
            nodes: scoped,
            scoped_ids: Some(ids),
            index,
        }
    }

    /// How many active memories contain `term`, out of how many: the larger of the text frequency and the tag-keyword frequency.
    pub fn term_frequency(&self, term: &str) -> Result<(usize, usize)> {
        let index = self.index(None)?;
        let lower = term.to_lowercase();
        let (memories, total) = index.bm25_frequency(&lower);
        Ok((memories.max(index.keyword_memory_count(&lower)), total))
    }

    /// Free-text GRIP.
    pub fn grip(&self, query: &MemoryQuery) -> Result<MemoryRecallBundle> {
        let index = self.index(query.valid_at_epoch_millis)?;
        let active = self.active_nodes(&index, query);
        if active.nodes.is_empty() {
            return Ok(MemoryRecallBundle {
                query: query.clone(),
                hits: Vec::new(),
            });
        }
        let query_lower = query.text.trim().to_lowercase();
        let weights = query_term_weights(query);
        // Only nodes sharing a term (BM25F postings), plus exact-phrase matches, are scored.
        let terms: Vec<String> = weights.iter().map(|w| w.0.clone()).collect();
        let candidates = index.bm25_candidates(&terms);
        let scoring = index.bm25_scoring();
        let long_enough = query_lower.chars().nth(2).is_some();
        let mut scored: Vec<Seed> = Vec::new();
        for node in &active.nodes {
            if !(candidates.contains(&node.id)
                || (long_enough && index.lower_text(node).contains(&query_lower)))
            {
                continue;
            }
            let lexical = lexical_score(&weights, &query_lower, node, &index, &scoring);
            if lexical > 0.0 {
                scored.push((node.clone(), lexical));
            }
        }
        // The tags the caller's own words name, and what those tags index.
        let keyword_terms: Vec<String> = weights
            .iter()
            .filter(|w| w.1 >= 1.0)
            .map(|w| w.0.clone())
            .collect();
        let keywords = index.keyword_matches(
            &query.text,
            &keyword_terms,
            &|id| active.contains(id),
            self.word_net.as_deref().map(|w| w as &dyn WordNetLexicon),
        );
        let semantic = self.semantic_matches(query, &active)?;
        let lexical_by_id: HashSet<&MemoryNodeId> = scored.iter().map(|s| &s.0.id).collect();
        let mut merged: Vec<Seed> = scored
            .iter()
            .map(|(n, s)| {
                (
                    n.clone(),
                    s.max(keywords.get(&n.id).copied().unwrap_or(0.0)),
                )
            })
            .collect();
        let mut keyword_only: Vec<(&MemoryNodeId, f32)> = keywords
            .iter()
            .filter(|(id, _)| !lexical_by_id.contains(id))
            .map(|(id, s)| (id, *s))
            .collect();
        keyword_only.sort_by(|a, b| cmp_utf16(&a.0.value, &b.0.value));
        merged.extend(
            keyword_only
                .into_iter()
                .filter_map(|(id, s)| index.node(id).map(|n| (n, s))),
        );
        // Meaning without a shared word: a seed whose relevance is its similarity, scaled down so a lexical match of the same strength ranks first.
        let mut meaning_only: Vec<(&MemoryNodeId, f32)> = semantic
            .iter()
            .filter(|(id, _)| !lexical_by_id.contains(id) && !keywords.contains_key(*id))
            .map(|(id, s)| (id, *s))
            .collect();
        meaning_only.sort_by(|a, b| cmp_utf16(&a.0.value, &b.0.value));
        merged.extend(
            meaning_only
                .into_iter()
                .filter_map(|(id, s)| index.node(id).map(|n| (n, s * SEMANTIC_RELEVANCE))),
        );
        // One keyword in common scores as much as every word in common, so many tie: of those, the ones nearer the query in words and in
        // meaning are kept.
        let words: HashMap<&MemoryNodeId, f32> = scored.iter().map(|(n, s)| (&n.id, *s)).collect();
        let nearer = |n: &MemoryNode| {
            words.get(&n.id).copied().unwrap_or(0.0) + semantic.get(&n.id).copied().unwrap_or(0.0)
        };
        merged.sort_by(|a, b| {
            b.1.total_cmp(&a.1)
                .then_with(|| nearer(&b.0).total_cmp(&nearer(&a.0)))
                .then_with(|| b.0.salience.total_cmp(&a.0.salience))
                .then_with(|| b.0.confidence.total_cmp(&a.0.confidence))
        });
        merged.truncate((query.max_results * 4).max(24));
        let seeds = self.reranked(merged, &query.text);
        let bundle = recall_from_seeds(&index, query, &seeds, &active, &keywords, &semantic);
        let bundle = self.with_context(&index, &active, bundle)?;
        let word_net = self.word_net.as_deref().map(|w| w as &dyn WordNetLexicon);
        let mut named = query_tokens_and_runs(&query.text);
        named.extend(
            keyword_terms
                .iter()
                .flat_map(|t| keyword_forms(t, word_net)),
        );
        let bundle = self.with_tags(&index, &active, &named, bundle)?;
        Ok(self.with_links(&index, bundle))
    }

    /// Tag-addressed GRIP.
    pub fn grip_tags(&self, tags: &MemoryTagQuery) -> Result<MemoryRecallBundle> {
        let query = tags.as_query();
        let index = self.index(query.valid_at_epoch_millis)?;
        let active = self.active_nodes(&index, &query);
        if active.nodes.is_empty() {
            return Ok(MemoryRecallBundle {
                query,
                hits: Vec::new(),
            });
        }
        let phrases: Vec<String> = tags
            .tags
            .iter()
            .map(|t| t.trim().to_lowercase())
            .filter(|t| !t.is_empty())
            .collect();
        let terms: HashSet<String> = tags.tags.iter().flat_map(|t| memory_terms(t)).collect();
        let mut seeds: Vec<Seed> = active
            .nodes
            .iter()
            .filter(|n| SEMANTIC_CUE_KINDS.contains(&n.kind))
            .filter_map(|n| {
                let m = tag_address_score(&phrases, &terms, n, &index);
                (m > 0.0).then(|| (n.clone(), m))
            })
            .collect();
        sort_seeds(&mut seeds);
        seeds.truncate((query.max_results * 4).max(24));
        let bundle = recall_from_seeds(
            &index,
            &query,
            &seeds,
            &active,
            &HashMap::new(),
            &HashMap::new(),
        );
        let bundle = self.with_context(&index, &active, bundle)?;
        let bundle = self.with_tags(&index, &active, &phrases, bundle)?;
        Ok(self.with_links(&index, bundle))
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
        let index = self.index(None)?;
        if index.node(node_id).is_none() {
            return Err(MemoryError::Invalid(format!(
                "Memory node {} was not found",
                node_id.value
            )));
        }
        let paths = project_to_kinds(&index, node_id, resolution.node_kinds(), 6);
        let mut entries: Vec<(&MemoryNodeId, &(usize, f32))> = paths.iter().collect();
        entries.sort_by(|a, b| {
            let (sa, sb) = (
                weighted_traversal_score(a.1 .1, a.1 .0),
                weighted_traversal_score(b.1 .1, b.1 .0),
            );
            sb.total_cmp(&sa)
                .then_with(|| a.1 .0.cmp(&b.1 .0))
                .then_with(|| cmp_utf16(&a.0.value, &b.0.value))
        });
        let hits: Vec<MemoryRecallHit> = entries
            .into_iter()
            .take(max_results)
            .filter_map(|(id, (depth, strength))| {
                index.node(id).map(|node| MemoryRecallHit {
                    score: weighted_traversal_score(*strength, *depth),
                    conflicts: if include_conflicts {
                        index.conflicts_for(id)
                    } else {
                        Vec::new()
                    },
                    deliberations: if include_conflicts {
                        index.deliberations_for(id)
                    } else {
                        Vec::new()
                    },
                    pair_summaries: Vec::new(),
                    outline: Vec::new(),
                    node,
                })
            })
            .collect();
        Ok(self
            .with_links(
                &index,
                MemoryRecallBundle {
                    query: MemoryQuery::new(&node_id.value)?,
                    hits,
                },
            )
            .hits)
    }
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

/// Lexical relevance in 0..1: BM25F normalized by the query's best possible score (0.8) and an exact-phrase match (0.2).
fn lexical_score(
    weights: &[(String, f64)],
    query_lower: &str,
    node: &MemoryNode,
    index: &RecallIndex,
    scoring: &super::bm25::Bm25Scoring<'_>,
) -> f32 {
    let bm25 = index.bm25_score(scoring, &node.id, weights);
    let exact = if !query_lower.is_empty() && index.lower_text(node).contains(query_lower) {
        0.2f32
    } else {
        0.0
    };
    if bm25 <= 0.0 && exact <= 0.0 {
        return 0.0;
    }
    bm25 * 0.8f32 + exact
}

fn tag_address_score(
    phrases: &[String],
    terms: &HashSet<String>,
    node: &MemoryNode,
    index: &RecallIndex,
) -> f32 {
    let text = index.lower_text(node);
    if phrases.contains(&text) {
        return 1.0;
    }
    if terms.is_empty() {
        return 0.0;
    }
    let node_terms = index.terms(node);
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

fn scope_affinity(query: &MemoryQuery, node: &MemoryNode, index: &RecallIndex) -> f32 {
    if !query.has_affinity() {
        return 0.0;
    }
    let s = &query.scope;
    let mut best: Option<f32> = None;
    for ep in node
        .source_episode_ids
        .iter()
        .filter_map(|e| index.episode(e))
        .filter(|e| query.matches_hard_scope(e))
    {
        let mut score = 0f32;
        if s.project_id.is_some() && s.project_id == ep.project_id {
            score += 0.05;
        }
        if s.role_id.is_some() && s.role_id == ep.role_id {
            score += 0.08;
        }
        if s.workflow_definition_id.is_some()
            && s.workflow_definition_id == ep.workflow_definition_id
        {
            score += 0.12;
        }
        if s.workflow_run_id.is_some() && s.workflow_run_id == ep.workflow_run_id {
            score += 0.16;
        }
        if s.task_definition_id.is_some() && s.task_definition_id == ep.task_definition_id {
            score += 0.18;
        }
        if s.task_run_id.is_some() && s.task_run_id == ep.task_run_id {
            score += 0.25;
        }
        best = Some(best.map_or(score, |b| b.max(score)));
    }
    best.map_or(0.0, |b| b.min(0.45))
}

/// Orders recall candidates by weighted reciprocal rank fusion (Cormack et al.): relevance (weight 2), scope
/// affinity (0.4, when the query is scoped), salience (0.15), confidence (0.1), recency (0.15) and, when
/// present, keyword weight (0.5) and semantic similarity (1.0), each as Σ w / (k + rank) with k = 10 and
/// competition ranking (equal values share the better rank). The returned score stays the relevance itself.
/// Ties end in the memory id, so the order is total.
fn fused_order(
    index: &RecallIndex,
    query: &MemoryQuery,
    candidates: Vec<Seed>,
    keywords: &HashMap<MemoryNodeId, f32>,
    semantic: &HashMap<MemoryNodeId, f32>,
) -> Vec<Seed> {
    if candidates.len() <= 1 {
        return candidates;
    }
    let mut signals: Vec<(f64, Vec<f64>)> = Vec::new();
    signals.push((
        FUSION_RELEVANCE,
        candidates.iter().map(|c| c.1 as f64).collect(),
    ));
    if query.has_affinity() {
        signals.push((
            FUSION_SCOPE,
            candidates
                .iter()
                .map(|c| scope_affinity(query, &c.0, index) as f64)
                .collect(),
        ));
    }
    signals.push((
        FUSION_SALIENCE,
        candidates.iter().map(|c| c.0.salience as f64).collect(),
    ));
    signals.push((
        FUSION_CONFIDENCE,
        candidates.iter().map(|c| c.0.confidence as f64).collect(),
    ));
    signals.push((
        FUSION_RECENCY,
        candidates
            .iter()
            .map(|c| c.0.created_at_epoch_millis as f64)
            .collect(),
    ));
    if !keywords.is_empty() {
        signals.push((
            FUSION_KEYWORDS,
            candidates
                .iter()
                .map(|c| keywords.get(&c.0.id).copied().unwrap_or(0.0) as f64)
                .collect(),
        ));
    }
    if !semantic.is_empty() {
        signals.push((
            FUSION_SEMANTIC,
            candidates
                .iter()
                .map(|c| semantic.get(&c.0.id).copied().unwrap_or(0.0) as f64)
                .collect(),
        ));
    }
    let mut fused = vec![0f64; candidates.len()];
    for (weight, values) in &signals {
        let mut sorted = values.clone();
        sorted.sort_by(|a, b| b.total_cmp(a));
        let mut rank_of: HashMap<u64, usize> = HashMap::new();
        for (rank, v) in sorted.iter().enumerate() {
            rank_of.entry(v.to_bits()).or_insert(rank);
        }
        for (i, v) in values.iter().enumerate() {
            fused[i] += weight / (FUSION_K + 1.0 + rank_of[&v.to_bits()] as f64);
        }
    }
    let mut order: Vec<usize> = (0..candidates.len()).collect();
    order.sort_by(|&a, &b| {
        fused[b]
            .total_cmp(&fused[a])
            .then_with(|| candidates[b].1.total_cmp(&candidates[a].1))
            .then_with(|| cmp_utf16(&candidates[a].0.id.value, &candidates[b].0.id.value))
    });
    order.into_iter().map(|i| candidates[i].clone()).collect()
}

fn hit_of(
    index: &RecallIndex,
    query: &MemoryQuery,
    node: Arc<MemoryNode>,
    score: f32,
) -> MemoryRecallHit {
    MemoryRecallHit {
        conflicts: if query.include_conflicts {
            index.conflicts_for(&node.id)
        } else {
            Vec::new()
        },
        deliberations: if query.include_conflicts {
            index.deliberations_for(&node.id)
        } else {
            Vec::new()
        },
        pair_summaries: Vec::new(),
        outline: Vec::new(),
        node,
        score,
    }
}

fn recall_from_seeds(
    index: &RecallIndex,
    query: &MemoryQuery,
    seeds: &[Seed],
    scoped_active: &ActiveScope<'_>,
    keywords: &HashMap<MemoryNodeId, f32>,
    semantic: &HashMap<MemoryNodeId, f32>,
) -> MemoryRecallBundle {
    if seeds.is_empty() {
        return MemoryRecallBundle {
            query: query.clone(),
            hits: Vec::new(),
        };
    }
    let target_kinds = query.resolution.node_kinds();
    let mut walk = index.graph();
    let mut projected: IndexMap<MemoryNodeId, f32> = IndexMap::new();
    for (seed, score) in seeds {
        if target_kinds.contains(&seed.kind) {
            let cur = projected.get(&seed.id).copied().unwrap_or(0.0);
            projected.insert(seed.id.clone(), cur.max(*score));
        }
    }
    // One walk from every seed at once. A path's score is linear in its edge strength, so carrying
    // seedScore x strength per node and keeping the max per hop equals the best over separate walks.
    let mut best_path: IndexMap<MemoryNodeId, f32> = IndexMap::new();
    let mut frontier: IndexMap<MemoryNodeId, f32> = IndexMap::new();
    for (seed, score) in seeds {
        let cur = frontier.get(&seed.id).copied().unwrap_or(0.0);
        frontier.insert(seed.id.clone(), cur.max(*score));
    }
    for depth in 0..=MAX_RECALL_DEPTH {
        for (id, value) in &frontier {
            let kind_ok = index
                .node(id)
                .is_some_and(|n| target_kinds.contains(&n.kind));
            if scoped_active.contains(id) && kind_ok {
                let candidate = value * weighted_traversal_score(1.0, depth);
                if candidate > best_path.get(id).copied().unwrap_or(0.0) {
                    best_path.insert(id.clone(), candidate);
                }
            }
        }
        if depth == MAX_RECALL_DEPTH {
            break;
        }
        let mut next: IndexMap<MemoryNodeId, f32> = IndexMap::new();
        for (id, value) in &frontier {
            let fan = fan_damping(walk.links(id));
            for neighbor in walk.neighbors(id) {
                let carried = value * neighbor.weight * fan;
                if carried > 0.0 && carried > next.get(&neighbor.id).copied().unwrap_or(0.0) {
                    next.insert(neighbor.id, carried);
                }
            }
        }
        frontier = next;
    }
    for (id, path_score) in best_path {
        let cur = projected.get(&id).copied().unwrap_or(0.0);
        projected.insert(id, cur.max(path_score));
    }
    let candidates: Vec<Seed> = projected
        .iter()
        .filter_map(|(id, s)| index.node(id).map(|n| (n, *s)))
        .collect();
    let hits = fused_order(index, query, candidates, keywords, semantic)
        .into_iter()
        .take(query.max_results)
        .map(|(node, score)| hit_of(index, query, node, score))
        .collect();
    MemoryRecallBundle {
        query: query.clone(),
        hits,
    }
}

/// The strongest weighted path to each requested node kind up to `max_depth`: depth is bounded, so the
/// strongest cumulative edge strength is kept for every node at each depth without a global visited set.
fn project_to_kinds(
    index: &RecallIndex,
    start: &MemoryNodeId,
    target_kinds: &[MemoryNodeKind],
    max_depth: usize,
) -> IndexMap<MemoryNodeId, (usize, f32)> {
    let mut result: IndexMap<MemoryNodeId, (usize, f32)> = IndexMap::new();
    let mut walk = index.graph();
    let mut frontier: IndexMap<MemoryNodeId, f32> = IndexMap::from([(start.clone(), 1.0)]);
    let mut depth = 0;
    while !frontier.is_empty() && depth <= max_depth {
        for (id, strength) in &frontier {
            if index.is_active(id)
                && index
                    .node(id)
                    .is_some_and(|n| target_kinds.contains(&n.kind))
            {
                let candidate = weighted_traversal_score(*strength, depth);
                if result
                    .get(id)
                    .is_none_or(|(d, s)| candidate > weighted_traversal_score(*s, *d))
                {
                    result.insert(id.clone(), (depth, *strength));
                }
            }
        }
        if depth == max_depth {
            break;
        }
        let mut next: IndexMap<MemoryNodeId, f32> = IndexMap::new();
        for (id, strength) in &frontier {
            let fan = fan_damping(walk.links(id));
            for n in walk.neighbors(id) {
                let cumulative = (strength * n.weight * fan).clamp(0.0, 1.0);
                if cumulative <= 0.0 {
                    continue;
                }
                if next.get(&n.id).is_none_or(|e| cumulative > *e) {
                    next.insert(n.id, cumulative);
                }
            }
        }
        frontier = next;
        depth += 1;
    }
    result
}
