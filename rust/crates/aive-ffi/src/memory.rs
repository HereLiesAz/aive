//! The memory layer across the boundary, slice 2 of `docs/RUST-MEMORY-SWITCHOVER.md`: read-only recall over a lineage of bank files.
//!
//! Kotlin passes the paths of the banks (`aive_memory::bank::store`'s SQLite files), own bank first, and a query record; recall opens its
//! own read-only connection on each file, runs `aive_memory::recall::GraphRecall` and returns flat hit records. Nothing is written and
//! nothing is created: a missing file is an error.
//!
//! A [`GraphRecall`] is kept per lineage, embedder choice and WordNet choice (a small process-wide cache, least recently used dropped), so
//! its index is built once and a commit by Kotlin is seen by the next call (the banks' revisions say so). Embedders: none, the built-in
//! hashing embedder (made here, with WordNet concepts when the WordNet is loaded, so it equals Kotlin's `MemoryVectorEmbedder`), or a
//! query vector Kotlin made with a model (the MiniLM catalog model) in a space whose memory vectors Kotlin has saved in the banks.

use crate::FfiError;
use aive_memory::bank::budget::BankBudget;
use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::bank::MemoryNodeId;
use aive_memory::bank::{MemoryError, MemoryNode};
use aive_memory::consolidate::language::{Pos, WordNetLexicon};
use aive_memory::consolidate::pos_tagger::PerceptronTagger;
use aive_memory::consolidate::wordnet::PackedWordNet;
use aive_memory::recall::bank_recall::SharedBankRecalls;
use aive_memory::recall::embedder::BuiltInTextEmbedder;
use aive_memory::recall::vectors::TextEmbedder;
use aive_memory::recall::{
    GraphRecall, MemoryQuery, MemoryRecallHit, MemoryResolution, MemoryTagQuery, RecallBank,
};
use std::collections::HashMap;
use std::path::Path;
use std::sync::{Arc, Mutex, OnceLock};

/// Which kind of node a recall returns (Kotlin `MemoryResolution`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum RecallResolution {
    /// Category nodes.
    Category,
    /// Summary nodes.
    Summary,
    /// Phrase nodes.
    Phrase,
    /// Noun, verb and category tags (Kotlin's default).
    Tag,
    /// Retained context.
    Context,
}

/// The scope a recall names (Kotlin `MemoryBankScope`): null fields broaden eligibility.
#[derive(Clone, Debug, Default, PartialEq, uniffi::Record)]
pub struct RecallScope {
    /// Hard scope: only memories of this project's episodes.
    pub project_id: Option<String>,
    /// Affinity: this workflow run.
    pub workflow_run_id: Option<String>,
    /// Affinity: this workflow definition.
    pub workflow_definition_id: Option<String>,
    /// Affinity: this task run.
    pub task_run_id: Option<String>,
    /// Affinity: this task definition.
    pub task_definition_id: Option<String>,
    /// Affinity: this role.
    pub role_id: Option<String>,
}

/// A free-text recall query (Kotlin `MemoryQuery`).
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct RecallQuery {
    /// The words asked for; blank is refused.
    pub text: String,
    /// The kind of node to return.
    pub resolution: RecallResolution,
    /// How many hits at most.
    pub max_results: u32,
    /// Whether divergent partners come back with each hit.
    pub include_conflicts: bool,
    /// The scope.
    pub scope: RecallScope,
    /// Normalized variants of the query's words that count at reduced weight.
    pub expansion_terms: Vec<String>,
    /// As of: only memories valid at this epoch millisecond; `None` is current memories.
    pub valid_at_epoch_millis: Option<i64>,
}

/// A tag-addressed recall query (Kotlin `MemoryTagQuery`).
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct RecallTagQuery {
    /// The tags; at least one, none blank.
    pub tags: Vec<String>,
    /// The kind of node to return.
    pub resolution: RecallResolution,
    /// How many hits at most.
    pub max_results: u32,
    /// Whether divergent partners come back with each hit.
    pub include_conflicts: bool,
    /// The scope.
    pub scope: RecallScope,
    /// As of: only memories valid at this epoch millisecond; `None` is current memories.
    pub valid_at_epoch_millis: Option<i64>,
}

/// The embedder a recall uses for meaning without a shared word.
#[derive(Clone, Debug, PartialEq, uniffi::Enum)]
pub enum RecallEmbedder {
    /// Lexical recall only.
    None,
    /// The built-in hashing embedder (`MemoryVectorEmbedder`): made here for the query and for any memory without a saved vector.
    /// `wordnet_concepts` is whether Kotlin's embedder resolved with WordNet (the space `builtin-hash-wordnet`); it needs [`load_word_net`].
    Hashing {
        /// The vector dimension (Kotlin's default is 384).
        dimension: u32,
        /// Whether WordNet concepts are features.
        wordnet_concepts: bool,
    },
    /// A model's vector for the query, made by Kotlin, in the space `space`. Memories are matched through the vectors the banks have
    /// saved in that space (Rust makes none), so Kotlin saves them first and bumps [`RecallOptions::vectors_epoch`].
    QueryVector {
        /// The embedding space (`id@version/dimension`).
        space: String,
        /// The query's vector.
        vector: Vec<f32>,
    },
}

/// The second stage's query vector (Kotlin's `secondEmbedder`): re-ranks the top seeds with the vectors saved in `space`.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct SecondQueryVector {
    /// The embedding space.
    pub space: String,
    /// The query's vector.
    pub vector: Vec<f32>,
}

/// How a call recalls.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct RecallOptions {
    /// The embedder.
    pub embedder: RecallEmbedder,
    /// The second stage, when one is ready.
    pub second: Option<SecondQueryVector>,
    /// Whether keyword matching tries base forms (needs [`load_word_net`]).
    pub word_net: bool,
    /// Bumped by Kotlin whenever it saves vectors into any bank: a recall by query vector then reads the saved vectors again.
    pub vectors_epoch: u64,
}

/// A link delivered with a hit.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct RecallPair {
    /// The link's id.
    pub edge_id: String,
    /// The link's relation (Kotlin `MemoryRelationKind`).
    pub relation: String,
    /// The memory at the link's other end.
    pub partner_id: String,
    /// The pair summary's node id, when the bank holds one; Kotlin writes a missing one, as it always has.
    pub summary_id: Option<String>,
}

/// One recalled memory (the fields of Kotlin `MemoryRecallHit` a caller reads; the rest is looked up by id).
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct RecallHit {
    /// The memory's id.
    pub node_id: String,
    /// The node kind's name (Kotlin `MemoryNodeKind`).
    pub kind: String,
    /// The memory's text.
    pub text: String,
    /// The fused relevance.
    pub score: f32,
    /// Divergent partners, in order.
    pub conflict_ids: Vec<String>,
    /// Deliberations on the conflicts, in order.
    pub deliberation_ids: Vec<String>,
    /// The hit's place in its episode's summary tree, root first.
    pub outline_ids: Vec<String>,
    /// The links delivered with the hit, in order.
    pub pairs: Vec<RecallPair>,
}

/// How many active memories contain a term, out of how many.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RecallTermFrequency {
    /// The memories that contain the term.
    pub memories: u64,
    /// The active memories.
    pub total: u64,
}

/// The most hits one call returns.
pub const MAX_RESULTS: u32 = 10_000;

/// The most lineages whose recall index is kept. They share the index of a bank they have in common ([`shared_parts`]), and past the
/// budget's size the least recently used go, whatever their number.
const MAX_LINEAGES: usize = 16;

fn refused(e: MemoryError) -> FfiError {
    FfiError::Memory {
        reason: e.to_string(),
    }
}

fn invalid(reason: impl Into<String>) -> FfiError {
    FfiError::Memory {
        reason: reason.into(),
    }
}

impl From<RecallResolution> for MemoryResolution {
    fn from(r: RecallResolution) -> Self {
        match r {
            RecallResolution::Category => Self::Category,
            RecallResolution::Summary => Self::Summary,
            RecallResolution::Phrase => Self::Phrase,
            RecallResolution::Tag => Self::Tag,
            RecallResolution::Context => Self::Context,
        }
    }
}

fn ids(nodes: &[Arc<MemoryNode>]) -> Vec<String> {
    nodes.iter().map(|n| n.id.value.clone()).collect()
}

fn hit(h: &MemoryRecallHit) -> RecallHit {
    RecallHit {
        node_id: h.node.id.value.clone(),
        kind: format!("{:?}", h.node.kind),
        text: h.node.text.clone(),
        score: h.score,
        conflict_ids: ids(&h.conflicts),
        deliberation_ids: ids(&h.deliberations),
        outline_ids: ids(&h.outline),
        pairs: h
            .pair_summaries
            .iter()
            .map(|p| RecallPair {
                edge_id: p.edge_id.value.clone(),
                relation: format!("{:?}", p.relation),
                partner_id: p.partner.value.clone(),
                summary_id: p.summary.as_ref().map(|n| n.id.value.clone()),
            })
            .collect(),
    }
}

fn apply_scope(scope: RecallScope, into: &mut aive_memory::recall::MemoryBankScope) {
    into.project_id = scope.project_id;
    into.workflow_run_id = scope.workflow_run_id;
    into.workflow_definition_id = scope.workflow_definition_id;
    into.task_run_id = scope.task_run_id;
    into.task_definition_id = scope.task_definition_id;
    into.role_id = scope.role_id;
}

/// Capped: recall multiplies the limit, which overflows a 32-bit usize (armv7 Android) for a huge request.
fn capped(max_results: u32) -> usize {
    max_results.min(MAX_RESULTS) as usize
}

/// The bank indexes every lineage of this process shares.
fn shared_parts() -> Arc<SharedBankRecalls> {
    static PARTS: OnceLock<Arc<SharedBankRecalls>> = OnceLock::new();
    PARTS.get_or_init(Arc::default).clone()
}

// ---- the process-wide state ---------------------------------------------------------------------------------------------------

fn budget() -> Arc<BankBudget> {
    static BUDGET: OnceLock<Arc<BankBudget>> = OnceLock::new();
    BUDGET
        .get_or_init(|| Arc::new(BankBudget::default()))
        .clone()
}

static WORD_NET: OnceLock<Arc<PackedWordNet>> = OnceLock::new();

/// Loads the WordNet (the gzip'd resource `aive-wordnet-v1.txt.gz`) once for the process; a second call is a no-op. Only Rust holds it.
#[uniffi::export]
pub fn load_word_net(gz: Vec<u8>) -> Result<(), FfiError> {
    if WORD_NET.get().is_some() {
        return Ok(());
    }
    let parsed = PackedWordNet::from_gz(&gz)
        .map_err(|e| invalid(format!("the WordNet is unreadable: {e}")))?;
    let _ = WORD_NET.set(Arc::new(parsed));
    Ok(())
}

/// The WordNet, if it is loaded.
pub(crate) fn loaded_word_net() -> Option<Arc<PackedWordNet>> {
    WORD_NET.get().cloned()
}

static POS_TAGGER: OnceLock<Arc<PerceptronTagger<PackedWordNet>>> = OnceLock::new();

/// Loads the part-of-speech tagger (the gzip'd resource `aive-pos-tagger-v1.txt.gz`) once for the process, after [`load_word_net`]; a second
/// call is a no-op. The tag and category clerks need it.
#[uniffi::export]
pub fn load_pos_tagger(gz: Vec<u8>) -> Result<(), FfiError> {
    if POS_TAGGER.get().is_some() {
        return Ok(());
    }
    let parsed = PerceptronTagger::from_gz(&gz, word_net()?)
        .map_err(|e| invalid(format!("the tagger is unreadable: {e}")))?;
    let _ = POS_TAGGER.set(Arc::new(parsed));
    Ok(())
}

/// What the clerks read with, or an error when either half is not loaded.
#[allow(clippy::type_complexity)]
pub(crate) fn language(
) -> Result<(Arc<PackedWordNet>, Arc<PerceptronTagger<PackedWordNet>>), FfiError> {
    let tagger = POS_TAGGER
        .get()
        .cloned()
        .ok_or_else(|| invalid("the part-of-speech tagger is not loaded"))?;
    Ok((word_net()?, tagger))
}

fn word_net() -> Result<Arc<PackedWordNet>, FfiError> {
    WORD_NET
        .get()
        .cloned()
        .ok_or_else(|| invalid("the WordNet is not loaded"))
}

/// An embedder that answers only for the query it was handed: Kotlin made the vector with a model Rust does not run. It makes no memory's
/// vector (an empty answer, which recall reads as "not embedded"); memories are matched through the vectors the banks saved.
struct QueryVectorEmbedder {
    space: String,
    dimension: usize,
    current: Mutex<Option<(String, Vec<f32>)>>,
}

impl QueryVectorEmbedder {
    fn new(space: &str, dimension: usize) -> Self {
        Self {
            space: space.to_string(),
            dimension,
            current: Mutex::new(None),
        }
    }

    fn set(&self, text: &str, vector: &[f32]) {
        *self.current.lock().unwrap_or_else(|p| p.into_inner()) =
            Some((text.to_string(), vector.to_vec()));
    }
}

impl TextEmbedder for QueryVectorEmbedder {
    fn space(&self) -> String {
        self.space.clone()
    }

    fn dimension(&self) -> usize {
        self.dimension
    }

    fn embed(&self, texts: &[String]) -> Vec<Vec<f32>> {
        match (
            texts,
            &*self.current.lock().unwrap_or_else(|p| p.into_inner()),
        ) {
            ([text], Some((query, vector))) if text == query => vec![vector.clone()],
            _ => Vec::new(),
        }
    }
}

/// Kotlin `MemoryVectorEmbedder`'s concept function: for a word, the first sense of each of its noun and verb base forms, without repeats.
fn concepts_of(wn: Arc<PackedWordNet>) -> impl Fn(&str) -> Vec<i32> + Send + Sync + 'static {
    move |word| {
        let mut out: Vec<i32> = Vec::new();
        for pos in [Pos::Noun, Pos::Verb] {
            for base in wn.base_forms(word, pos) {
                if let Some(sense) = wn.senses(&base, pos).first() {
                    if !out.contains(sense) {
                        out.push(*sense);
                    }
                }
            }
        }
        out
    }
}

/// `texts` in the built-in embedder's space: the WordNet one when [`load_word_net`] was called with `word_net_concepts`, else the plain one.
#[uniffi::export]
pub fn embed_built_in(
    texts: Vec<String>,
    dimension: u32,
    word_net_concepts: bool,
) -> Result<Vec<Vec<f32>>, FfiError> {
    let embedder = built_in_embedder(dimension, word_net_concepts)?;
    Ok(texts.iter().map(|t| embedder.embed_one(t)).collect())
}

fn built_in_embedder(dimension: u32, concepts: bool) -> Result<BuiltInTextEmbedder, FfiError> {
    if dimension < 32 {
        return Err(invalid("the hashing embedder needs at least 32 dimensions"));
    }
    Ok(if concepts {
        BuiltInTextEmbedder::with_concepts(dimension as usize, concepts_of(word_net()?))
    } else {
        BuiltInTextEmbedder::new(dimension as usize)
    })
}

/// A file's identity: a bank file replaced by another (not written to) must not be read through the old connection.
fn stamp(path: &str) -> Result<(u64, u64), FfiError> {
    let meta = std::fs::metadata(path)
        .map_err(|e| invalid(format!("the bank {path} cannot be read: {e}")))?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::MetadataExt;
        Ok((meta.dev(), meta.ino()))
    }
    #[cfg(not(unix))]
    {
        let created = meta
            .created()
            .ok()
            .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
            .map_or(0, |d| d.as_nanos() as u64);
        Ok((created, 0))
    }
}

struct Lineage {
    recall: GraphRecall,
    stores: Vec<Arc<SqlMemoryStore>>,
    query: Option<Arc<QueryVectorEmbedder>>,
    second: Option<Arc<QueryVectorEmbedder>>,
    /// The banks' revisions and Kotlin's vectors epoch at the last call that read saved vectors.
    seen: Option<(Vec<i64>, u64)>,
}

fn key_of(paths: &[String], o: &RecallOptions) -> String {
    let embedder = match &o.embedder {
        RecallEmbedder::None => "none".to_string(),
        RecallEmbedder::Hashing {
            dimension,
            wordnet_concepts,
        } => format!("hash/{dimension}/{wordnet_concepts}"),
        RecallEmbedder::QueryVector { space, vector } => format!("qv/{space}/{}", vector.len()),
    };
    let second = o.second.as_ref().map_or("-".to_string(), |s| {
        format!("{}/{}", s.space, s.vector.len())
    });
    format!("{}|{embedder}|{second}|{}", paths.join("\u{0}"), o.word_net)
}

fn open(paths: &[String], stamps: &[(u64, u64)], o: &RecallOptions) -> Result<Lineage, FfiError> {
    if paths.is_empty() {
        return Err(invalid("a recall reads at least one bank"));
    }
    let mut stores = Vec::with_capacity(paths.len());
    for p in paths {
        stores.push(Arc::new(
            SqlMemoryStore::open_read_only(Path::new(p), true).map_err(refused)?,
        ));
    }
    // The file's stamp is part of the bank's identity, so a replaced file never reads the snapshot the budget holds of
    // the one before it, even while a call on the old lineage is still running.
    let banks = paths
        .iter()
        .zip(&stores)
        .zip(stamps)
        .map(|((p, s), (dev, ino))| RecallBank {
            identity: format!("{p}\0{dev}:{ino}"),
            store: s.clone(),
        })
        .collect();
    let mut recall = GraphRecall::new(banks, budget()).with_shared_parts(shared_parts());
    let mut query = None;
    match &o.embedder {
        RecallEmbedder::None => {}
        RecallEmbedder::Hashing {
            dimension,
            wordnet_concepts,
        } => {
            let embedder = built_in_embedder(*dimension, *wordnet_concepts)?;
            recall = recall.with_embedder(Arc::new(embedder));
        }
        RecallEmbedder::QueryVector { space, vector } => {
            if vector.is_empty() {
                return Err(invalid("a query vector is empty"));
            }
            let e = Arc::new(QueryVectorEmbedder::new(space, vector.len()));
            recall = recall.with_embedder(e.clone()).with_contexts(space);
            query = Some(e);
        }
    }
    let mut second = None;
    if let Some(s) = &o.second {
        if s.vector.is_empty() {
            return Err(invalid("a second query vector is empty"));
        }
        let e = Arc::new(QueryVectorEmbedder::new(&s.space, s.vector.len()));
        recall = recall.with_second_embedder(e.clone());
        if query.is_none() {
            recall = recall.with_contexts(&s.space);
        }
        second = Some(e);
    }
    if o.word_net {
        recall = recall.with_word_net(word_net()?);
    }
    Ok(Lineage {
        recall,
        stores,
        query,
        second,
        seen: None,
    })
}

impl Drop for Lineage {
    /// Gives back what the budget holds for this lineage once its last call has ended.
    fn drop(&mut self) {
        self.recall.drop_indexes();
    }
}

/// A held lineage. Its stamps are kept beside its mutex, not inside it: looking one up must never wait for a recall.
struct Held {
    key: String,
    stamps: Vec<(u64, u64)>,
    lineage: Arc<Mutex<Lineage>>,
    /// The banks its recall holds and their sizes, as of its last call.
    sizes: Vec<(String, u64)>,
}

fn held() -> &'static Mutex<Vec<Held>> {
    static HELD: OnceLock<Mutex<Vec<Held>>> = OnceLock::new();
    HELD.get_or_init(|| Mutex::new(Vec::new()))
}

/// Runs `f` on the recall over `paths` (own bank first). `text` is the query's text when the call embeds one.
fn with_lineage<T>(
    paths: &[String],
    o: &RecallOptions,
    text: Option<&str>,
    f: impl FnOnce(&GraphRecall) -> Result<T, MemoryError>,
) -> Result<T, FfiError> {
    let key = key_of(paths, o);
    let stamps = paths
        .iter()
        .map(|p| stamp(p))
        .collect::<Result<Vec<_>, _>>()?;
    let entry = {
        let mut held = held().lock().unwrap_or_else(|p| p.into_inner());
        let at = held.iter().position(|h| h.key == key);
        let current = match at.map(|i| held.remove(i)) {
            Some(h) if h.stamps == stamps => h,
            // Stale or not held. A stale one is let go of when its last call ends (`Drop`).
            _ => Held {
                lineage: Arc::new(Mutex::new(open(paths, &stamps, o)?)),
                key,
                stamps,
                sizes: Vec::new(),
            },
        };
        let entry = current.lineage.clone();
        held.push(current);
        while held.len() > MAX_LINEAGES {
            held.remove(0);
        }
        entry
    };
    // Calls on one lineage go one at a time: the query vector is set on the embedder for the call.
    let mut lineage = entry.lock().unwrap_or_else(|p| p.into_inner());
    if let (Some(embedder), RecallEmbedder::QueryVector { vector, .. }) =
        (&lineage.query, &o.embedder)
    {
        embedder.set(text.unwrap_or_default(), vector);
    }
    if let (Some(embedder), Some(second)) = (&lineage.second, &o.second) {
        embedder.set(text.unwrap_or_default(), &second.vector);
    }
    if lineage.query.is_some() {
        // The vectors a model made are saved by Kotlin into the banks: a recall that cannot make them reads them again when they may have changed.
        let revisions = lineage
            .stores
            .iter()
            .map(|s| s.revision())
            .collect::<Result<Vec<_>, _>>()
            .map_err(refused)?;
        let now = (revisions, o.vectors_epoch);
        if lineage.seen.as_ref() != Some(&now) {
            lineage.recall.rebuild_semantic().map_err(refused)?;
            lineage.seen = Some(now);
        }
    }
    let answer = f(&lineage.recall).map_err(refused);
    let sizes = lineage.recall.held_sizes();
    drop(lineage);
    let mut held = held().lock().unwrap_or_else(|p| p.into_inner());
    if let Some(h) = held.iter_mut().find(|h| Arc::ptr_eq(&h.lineage, &entry)) {
        h.sizes = sizes;
    }
    // A bank several lineages hold is one index: it counts once. The last used stays, however large.
    while held.len() > 1 && held_size(&held) > budget().max_size() {
        held.remove(0);
    }
    answer
}

fn held_size(held: &[Held]) -> u64 {
    held.iter()
        .flat_map(|h| h.sizes.iter().map(|(bank, size)| (bank.as_str(), *size)))
        .collect::<HashMap<_, _>>()
        .into_values()
        .sum()
}

// ---- the exports --------------------------------------------------------------------------------------------------------------

/// Free-text recall over the banks at `paths`, own bank first, read-only (`aive_memory::recall::GraphRecall::grip`, Kotlin
/// `GraphMemoryTool.grip`). One crossing in and out.
#[uniffi::export]
pub fn recall_lineage(
    paths: Vec<String>,
    query: RecallQuery,
    options: RecallOptions,
) -> Result<Vec<RecallHit>, FfiError> {
    let mut q = MemoryQuery::new(&query.text).map_err(refused)?;
    q.resolution = query.resolution.into();
    q.max_results = capped(query.max_results);
    q.include_conflicts = query.include_conflicts;
    apply_scope(query.scope, &mut q.scope);
    q.expansion_terms = query.expansion_terms;
    q.valid_at_epoch_millis = query.valid_at_epoch_millis;
    let bundle = with_lineage(&paths, &options, Some(&query.text), |r| r.grip(&q))?;
    Ok(bundle.hits.iter().map(hit).collect())
}

/// Tag-addressed recall (`GraphRecall::grip_tags`, Kotlin `grip(MemoryTagQuery)`) over the banks at `paths`.
#[uniffi::export]
pub fn recall_lineage_tags(
    paths: Vec<String>,
    query: RecallTagQuery,
    options: RecallOptions,
) -> Result<Vec<RecallHit>, FfiError> {
    let tags: Vec<&str> = query.tags.iter().map(String::as_str).collect();
    let mut q = MemoryTagQuery::new(&tags).map_err(refused)?;
    q.resolution = query.resolution.into();
    q.max_results = capped(query.max_results);
    q.include_conflicts = query.include_conflicts;
    apply_scope(query.scope, &mut q.scope);
    q.valid_at_epoch_millis = query.valid_at_epoch_millis;
    let bundle = with_lineage(&paths, &options, None, |r| r.grip_tags(&q))?;
    Ok(bundle.hits.iter().map(hit).collect())
}

/// Explicitly descends or ascends from a known memory (`GraphRecall::expand`, Kotlin `expand`) over the banks at `paths`.
#[uniffi::export]
pub fn expand_lineage_node(
    paths: Vec<String>,
    node_id: String,
    resolution: RecallResolution,
    max_results: u32,
    include_conflicts: bool,
    options: RecallOptions,
) -> Result<Vec<RecallHit>, FfiError> {
    let hits = with_lineage(&paths, &options, None, |r| {
        r.expand(
            &MemoryNodeId::new(&node_id),
            resolution.into(),
            capped(max_results),
            include_conflicts,
        )
    })?;
    Ok(hits.iter().map(hit).collect())
}

/// How many active memories contain `term`, out of how many (`GraphRecall::term_frequency`, Kotlin `termFrequency`).
#[uniffi::export]
pub fn lineage_term_frequency(
    paths: Vec<String>,
    term: String,
    options: RecallOptions,
) -> Result<RecallTermFrequency, FfiError> {
    let (memories, total) = with_lineage(&paths, &options, None, |r| r.term_frequency(&term))?;
    Ok(RecallTermFrequency {
        memories: memories as u64,
        total: total as u64,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use aive_memory::bank::codec::java_string_hash;
    use aive_memory::bank::{
        MemoryEdge, MemoryNodeKind, MemoryRelationKind, MemoryStoreMutation, StoredVector,
    };
    use serde_json::Value;

    const FIXTURES: &str = concat!(env!("CARGO_MANIFEST_DIR"), "/../aive-memory/tests/fixtures");

    fn none() -> RecallOptions {
        RecallOptions {
            embedder: RecallEmbedder::None,
            second: None,
            word_net: false,
            vectors_epoch: 0,
        }
    }

    fn bodies<T: serde::de::DeserializeOwned>(c: &rusqlite::Connection, table: &str) -> Vec<T> {
        let mut s = c
            .prepare(&format!("SELECT body FROM {table} ORDER BY rowid"))
            .unwrap();
        s.query_map([], |r| r.get::<_, String>(0))
            .unwrap()
            .map(|b| serde_json::from_str(&b.unwrap()).unwrap())
            .collect()
    }

    /// The oracle's rows (written by the real Kotlin tool's generator) in a bank file of the schema the store writes.
    fn oracle_bank(dir: &tempfile::TempDir) -> String {
        let kotlin = rusqlite::Connection::open_with_flags(
            format!("{FIXTURES}/recall-oracle/bank.db"),
            rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY,
        )
        .unwrap();
        let path = dir.path().join("bank.db");
        let store = SqlMemoryStore::open(&path, false).unwrap();
        let m = MemoryStoreMutation {
            episodes_to_add: bodies(&kotlin, "memory_episode"),
            sections_to_add: bodies(&kotlin, "memory_section"),
            nodes_to_add: bodies(&kotlin, "memory_node"),
            edges_to_add: bodies(&kotlin, "memory_edge"),
            ..Default::default()
        };
        assert!(store.commit(0, &m).unwrap());
        // The Rust-native layout's schema version.
        let c = rusqlite::Connection::open(&path).unwrap();
        let v: i64 = c
            .query_row("PRAGMA user_version", [], |r| r.get(0))
            .unwrap();
        assert_eq!(v, aive_memory::bank::store::SCHEMA_VERSION);
        path.to_string_lossy().into_owned()
    }

    fn resolution(name: &str) -> RecallResolution {
        match name {
            "Category" => RecallResolution::Category,
            "Summary" => RecallResolution::Summary,
            "Phrase" => RecallResolution::Phrase,
            "Tag" => RecallResolution::Tag,
            _ => RecallResolution::Context,
        }
    }

    fn ids(v: &Value) -> Vec<String> {
        v.as_array()
            .unwrap()
            .iter()
            .map(|x| x.as_str().unwrap().to_string())
            .collect()
    }

    fn check(case: &Value, hits: &[RecallHit]) {
        let want = case["hits"].as_array().unwrap();
        assert_eq!(hits.len(), want.len(), "{case}");
        for (h, e) in hits.iter().zip(want) {
            assert_eq!(h.node_id, e["id"].as_str().unwrap(), "{case}");
            assert!((h.score - e["score"].as_f64().unwrap() as f32).abs() <= 1e-6);
            assert_eq!(h.conflict_ids, ids(&e["conflicts"]));
            assert_eq!(h.deliberation_ids, ids(&e["deliberations"]));
            assert_eq!(h.outline_ids, ids(&e["outline"]));
            assert_eq!(
                h.pairs
                    .iter()
                    .map(|p| p.edge_id.clone())
                    .collect::<Vec<_>>(),
                ids(&e["pairs"])
            );
        }
    }

    fn query(text: &str) -> RecallQuery {
        RecallQuery {
            text: text.into(),
            resolution: RecallResolution::Tag,
            max_results: 12,
            include_conflicts: true,
            scope: RecallScope::default(),
            expansion_terms: vec![],
            valid_at_epoch_millis: None,
        }
    }

    #[test]
    fn every_recall_answers_as_the_kotlin_tool_did_over_the_oracle_bank() {
        let oracle: Value = serde_json::from_str(
            &std::fs::read_to_string(format!("{FIXTURES}/recall-oracle/expected.json")).unwrap(),
        )
        .unwrap();
        let dir = tempfile::tempdir().unwrap();
        let path = vec![oracle_bank(&dir)];
        let mut checked = 0;
        for case in oracle["cases"].as_array().unwrap() {
            match case["op"].as_str().unwrap() {
                "grip" if !case["embedder"].as_bool().unwrap() => {
                    let hits = recall_lineage(
                        path.clone(),
                        RecallQuery {
                            text: case["text"].as_str().unwrap().to_string(),
                            resolution: resolution(case["resolution"].as_str().unwrap()),
                            max_results: case["max"].as_u64().unwrap() as u32,
                            include_conflicts: case["conflicts"].as_bool().unwrap(),
                            scope: RecallScope {
                                project_id: case["project"].as_str().map(str::to_string),
                                ..Default::default()
                            },
                            expansion_terms: case["expansion"]
                                .as_str()
                                .unwrap()
                                .split(',')
                                .filter(|s| !s.is_empty())
                                .map(str::to_string)
                                .collect(),
                            valid_at_epoch_millis: case["validAt"].as_i64(),
                        },
                        none(),
                    )
                    .unwrap();
                    check(case, &hits);
                }
                "tags" => {
                    let hits = recall_lineage_tags(
                        path.clone(),
                        RecallTagQuery {
                            tags: case["tags"]
                                .as_str()
                                .unwrap()
                                .split(',')
                                .map(str::to_string)
                                .collect(),
                            resolution: resolution(case["resolution"].as_str().unwrap()),
                            max_results: case["max"].as_u64().unwrap() as u32,
                            include_conflicts: true,
                            scope: RecallScope::default(),
                            valid_at_epoch_millis: None,
                        },
                        none(),
                    )
                    .unwrap();
                    check(case, &hits);
                }
                "expand" => {
                    let hits = expand_lineage_node(
                        path.clone(),
                        case["node"].as_str().unwrap().to_string(),
                        resolution(case["resolution"].as_str().unwrap()),
                        case["max"].as_u64().unwrap() as u32,
                        true,
                        none(),
                    )
                    .unwrap();
                    check(case, &hits);
                }
                "frequency" => {
                    let f = lineage_term_frequency(
                        path.clone(),
                        case["term"].as_str().unwrap().to_string(),
                        none(),
                    )
                    .unwrap();
                    assert_eq!(
                        (f.memories as i64, f.total as i64),
                        (
                            case["memories"].as_i64().unwrap(),
                            case["total"].as_i64().unwrap()
                        ),
                        "frequency of {}",
                        case["term"]
                    );
                }
                _ => continue,
            }
            checked += 1;
        }
        assert!(checked >= 28, "only {checked} cases ran");
    }

    #[test]
    fn a_bank_of_another_schema_version_is_refused() {
        // The recall-oracle fixture is from an older Kotlin jar (user_version 4; tests/fixtures/README.md), not a bank the current store writes.
        let old = format!("{FIXTURES}/recall-oracle/bank.db");
        assert!(matches!(
            recall_lineage(vec![old], query("gradle"), none()),
            Err(FfiError::Memory { .. })
        ));
    }

    #[test]
    fn a_missing_bank_is_refused_and_not_created_and_so_is_a_blank_query_or_no_bank() {
        let missing = std::env::temp_dir().join("aive-ffi-missing-bank-test.db");
        let _ = std::fs::remove_file(&missing);
        let path = missing.to_string_lossy().into_owned();
        assert!(matches!(
            recall_lineage(vec![path.clone()], query("gradle"), none()),
            Err(FfiError::Memory { .. })
        ));
        assert!(!missing.exists());
        assert!(matches!(
            recall_lineage(vec![path.clone()], query("  "), none()),
            Err(FfiError::Memory { .. })
        ));
        assert!(matches!(
            recall_lineage(vec![], query("gradle"), none()),
            Err(FfiError::Memory { .. })
        ));
        assert!(matches!(
            lineage_term_frequency(vec![path], "gradle".into(), none()),
            Err(FfiError::Memory { .. })
        ));
    }

    fn node(id: &str, text: &str, at: i64) -> MemoryNode {
        MemoryNode::new(id, MemoryNodeKind::Context, text, at).unwrap()
    }

    fn write(path: &std::path::Path, nodes: Vec<MemoryNode>, edges: Vec<MemoryEdge>) {
        let store = SqlMemoryStore::open(path, true).unwrap();
        let revision = store.revision().unwrap();
        assert!(store
            .commit(
                revision,
                &MemoryStoreMutation {
                    nodes_to_add: nodes,
                    edges_to_add: edges,
                    ..Default::default()
                },
            )
            .unwrap());
    }

    const CORPUS: [&str; 7] = [
        "gradle daemon reuse speeds the build",
        "gradle build cache is shared between agents",
        "the daemon restarts when the build script changes",
        "keeper preferences stay on the device",
        "compile times fall with a warm cache",
        "cache invalidation of the gradle daemon",
        // Written as one camelCase word: the words alone do not find it, its meaning does.
        "gradleBuildCacheSharedBetweenAgents",
    ];

    fn corpus() -> Vec<MemoryNode> {
        CORPUS
            .iter()
            .enumerate()
            .map(|(i, t)| node(&format!("m{i}"), t, 100 + i as i64))
            .collect()
    }

    fn scores(hits: &[RecallHit]) -> Vec<(String, u32)> {
        let mut v: Vec<_> = hits
            .iter()
            .map(|h| (h.node_id.clone(), h.score.to_bits()))
            .collect();
        v.sort();
        v
    }

    #[test]
    fn a_lineage_of_two_banks_recalls_as_one_merged_bank_does_with_a_consolidated_member_in_it() {
        let dir = tempfile::tempdir().unwrap();
        let newer = node("m7", "gradle daemon reuse", 500);
        let from = MemoryEdge::new(
            "from",
            "m7",
            "m0",
            MemoryRelationKind::ConsolidatedFrom,
            900,
        )
        .unwrap();
        let merged = dir.path().join("merged.db");
        let mut all = corpus();
        all.push(newer.clone());
        write(&merged, all, vec![from.clone()]);
        let parent = dir.path().join("parent.db");
        write(&parent, corpus(), vec![]);
        let child = dir.path().join("child.db");
        write(&child, vec![newer], vec![from]);
        let p = |f: &std::path::Path| f.to_string_lossy().into_owned();
        let mut q = query("gradle daemon build");
        q.resolution = RecallResolution::Context;
        q.max_results = 50;
        let one = recall_lineage(vec![p(&merged)], q.clone(), none()).unwrap();
        let two = recall_lineage(vec![p(&child), p(&parent)], q.clone(), none()).unwrap();
        // A memory another was made from is recalled like any other.
        assert!(one.iter().any(|h| h.node_id == "m0"));
        assert_eq!(scores(&one), scores(&two));
        assert!(two.iter().any(|h| h.node_id == "m7") && two.iter().any(|h| h.node_id == "m2"));
        let f =
            |paths: Vec<String>| lineage_term_frequency(paths, "gradle".into(), none()).unwrap();
        assert_eq!(f(vec![p(&merged)]), f(vec![p(&child), p(&parent)]));
        // As of a time before the later memory was made: only what was valid by then.
        let mut then = q;
        then.valid_at_epoch_millis = Some(300);
        let past = recall_lineage(vec![p(&child), p(&parent)], then, none()).unwrap();
        assert!(past.iter().any(|h| h.node_id == "m0") && !past.iter().any(|h| h.node_id == "m7"));
    }

    #[test]
    fn a_commit_by_the_writer_is_seen_by_the_next_call_and_a_replaced_file_is_read_afresh() {
        let dir = tempfile::tempdir().unwrap();
        let file = dir.path().join("live.db");
        write(&file, corpus(), vec![]);
        let path = vec![file.to_string_lossy().into_owned()];
        let mut q = query("zebra crossing");
        q.resolution = RecallResolution::Context;
        assert!(recall_lineage(path.clone(), q.clone(), none())
            .unwrap()
            .is_empty());
        write(
            &file,
            vec![node("z", "a zebra crossing at the gate", 900)],
            vec![],
        );
        let seen = recall_lineage(path.clone(), q.clone(), none()).unwrap();
        assert_eq!(
            seen.iter().map(|h| h.node_id.as_str()).collect::<Vec<_>>(),
            ["z"]
        );
        // The file replaced by another bank (a restore): the old connection must not be the one that answers.
        std::fs::remove_file(&file).unwrap();
        write(
            &file,
            vec![node("y", "a zebra crossing in the rain", 901)],
            vec![],
        );
        let again = recall_lineage(path, q, none()).unwrap();
        assert_eq!(
            again.iter().map(|h| h.node_id.as_str()).collect::<Vec<_>>(),
            ["y"]
        );
    }

    #[test]
    fn a_lineage_busy_in_one_call_does_not_hold_up_another_bank() {
        let dir = tempfile::tempdir().unwrap();
        let bank = |name: &str| {
            let file = dir.path().join(name);
            write(&file, corpus(), vec![]);
            vec![file.to_string_lossy().into_owned()]
        };
        let (busy, free) = (bank("busy.db"), bank("free.db"));
        let q = query("zebra crossing");
        recall_lineage(busy.clone(), q.clone(), none()).unwrap();
        let key = key_of(&busy, &none());
        let lineage = held()
            .lock()
            .unwrap()
            .iter()
            .find(|h| h.key == key)
            .unwrap()
            .lineage
            .clone();
        // A recall on the busy lineage is under way; a second one on it waits.
        let slow = lineage.lock().unwrap();
        let (tx, rx) = std::sync::mpsc::channel();
        let waiting = {
            let (busy, q) = (busy.clone(), q.clone());
            std::thread::spawn(move || recall_lineage(busy, q, none()).map(|_| ()))
        };
        std::thread::sleep(std::time::Duration::from_millis(100));
        let other = std::thread::spawn(move || tx.send(recall_lineage(free, q, none()).is_ok()));
        let answered = rx.recv_timeout(std::time::Duration::from_secs(30));
        drop(slow);
        waiting.join().unwrap().unwrap();
        other.join().unwrap().unwrap();
        assert_eq!(answered, Ok(true));
    }

    /// Saves a vector for every memory of the bank in the hashing embedder's space, as Kotlin does for a model's.
    fn save_all(file: &std::path::Path, embedder: &BuiltInTextEmbedder, texts: &[(&str, &str)]) {
        let store = SqlMemoryStore::open(file, true).unwrap();
        let saved: Vec<StoredVector> = texts
            .iter()
            .map(|(id, t)| StoredVector {
                node_id: id.to_string(),
                text_hash: java_string_hash(t),
                vector: embedder.embed_one(t),
            })
            .collect();
        store.save_vectors(&embedder.space(), &saved).unwrap();
    }

    #[test]
    fn recall_follows_what_is_alike_in_its_surroundings_though_nothing_links_it() {
        let dir = tempfile::tempdir().unwrap();
        let file = dir.path().join("context.db");
        // "slow" and "refund" share no word and no link; elsewhere, what is said of their things is alike.
        let told: [(&str, &str, &str, [f32; 4]); 6] = [
            ("slow", "checkout crawls", "checkout", [1.0, 0.0, 0.0, 0.0]),
            ("refund", "invoice bounced", "invoice", [0.0, 1.0, 0.0, 0.0]),
            ("paint", "wall peeling", "wall", [0.0, 0.0, 1.0, 0.0]),
            ("till", "till checkout", "checkout", [-0.1, -0.1, 0.0, 1.0]),
            ("bill", "bill invoice", "invoice", [-0.1, -0.1, 0.0, 1.0]),
            ("brush", "brush wall", "wall", [-0.1, 0.0, 1.0, -1.0]),
        ];
        let mut nodes = vec![];
        let mut edges = vec![];
        for (i, (id, text, thing, _)) in told.iter().enumerate() {
            nodes.push(node(id, text, 100 + i as i64));
            let tag = format!("tag:{id}");
            nodes.push(MemoryNode::new(tag.as_str(), MemoryNodeKind::NounTag, thing, 100).unwrap());
            let link = format!("link:{id}");
            edges.push(
                MemoryEdge::new(
                    link.as_str(),
                    tag.as_str(),
                    *id,
                    MemoryRelationKind::Indexes,
                    100,
                )
                .unwrap(),
            );
        }
        write(&file, nodes, edges);
        let store = SqlMemoryStore::open(&file, true).unwrap();
        let saved: Vec<StoredVector> = told
            .iter()
            .map(|(id, text, _, vector)| StoredVector {
                node_id: id.to_string(),
                text_hash: java_string_hash(text),
                vector: vector.to_vec(),
            })
            .collect();
        store.save_vectors("model@1/4", &saved).unwrap();
        let mut q = query("crawls");
        q.resolution = RecallResolution::Context;
        let o = RecallOptions {
            embedder: RecallEmbedder::QueryVector {
                space: "model@1/4".into(),
                vector: vec![1.0, 0.0, 0.0, 0.0],
            },
            ..none()
        };
        let path = vec![file.to_string_lossy().into_owned()];
        let found = |o| -> Vec<String> {
            let hits = recall_lineage(path.clone(), q.clone(), o).unwrap();
            hits.into_iter().map(|h| h.node_id).collect()
        };
        assert!(!found(none()).contains(&"refund".to_string()));
        assert!(found(o).contains(&"refund".to_string()));
    }

    #[test]
    fn recall_follows_a_tag_to_the_one_it_is_linked_to() {
        let dir = tempfile::tempdir().unwrap();
        let file = dir.path().join("tags.db");
        let told = [
            ("slow", "checkout crawls", "checkout"),
            ("till", "register frozen", "register"),
            ("paint", "wall peeling", "wall"),
        ];
        let mut nodes = vec![];
        let mut edges = vec![];
        for (id, text, thing) in told {
            nodes.push(node(id, text, 100));
            let tag = format!("tag:{id}");
            nodes.push(MemoryNode::new(tag.as_str(), MemoryNodeKind::NounTag, thing, 100).unwrap());
            let link = format!("link:{id}");
            let indexes = MemoryRelationKind::Indexes;
            edges.push(MemoryEdge::new(link.as_str(), tag.as_str(), id, indexes, 100).unwrap());
        }
        write(&file, nodes, edges);
        let store = SqlMemoryStore::open(&file, true).unwrap();
        let tags = [
            ("checkout".to_string(), vec![1.0, 0.1, 0.0, 0.0]),
            ("register".to_string(), vec![1.0, 0.3, 0.0, 0.0]),
            ("wall".to_string(), vec![-1.0, 0.0, 1.0, 0.0]),
        ];
        let mut q = query("checkout");
        q.resolution = RecallResolution::Context;
        let o = RecallOptions {
            embedder: RecallEmbedder::QueryVector {
                space: "model@1/4".into(),
                vector: vec![0.0, 0.0, 0.0, 1.0],
            },
            ..none()
        };
        let path = vec![file.to_string_lossy().into_owned()];
        let found = || -> Vec<String> {
            let hits = recall_lineage(path.clone(), q.clone(), o.clone()).unwrap();
            hits.into_iter().map(|h| h.node_id).collect()
        };
        assert_eq!(found(), ["slow"]);
        store.link_tags("model@1/4", &tags).unwrap();
        assert_eq!(found(), ["slow", "till"]);
    }

    #[test]
    fn a_query_vector_recalls_as_the_hashing_embedder_does_over_the_vectors_the_bank_saved() {
        let dir = tempfile::tempdir().unwrap();
        let file = dir.path().join("vec.db");
        write(&file, corpus(), vec![]);
        let embedder = BuiltInTextEmbedder::new(384);
        let texts: Vec<(String, String)> = CORPUS
            .iter()
            .enumerate()
            .map(|(i, t)| (format!("m{i}"), t.to_string()))
            .collect();
        let refs: Vec<(&str, &str)> = texts
            .iter()
            .map(|(a, b)| (a.as_str(), b.as_str()))
            .collect();
        save_all(&file, &embedder, &refs);
        let path = vec![file.to_string_lossy().into_owned()];
        let mut q = query("gradle build cache shared between agents");
        q.resolution = RecallResolution::Context;
        let hashing = RecallOptions {
            embedder: RecallEmbedder::Hashing {
                dimension: 384,
                wordnet_concepts: false,
            },
            ..none()
        };
        let by_vector = RecallOptions {
            embedder: RecallEmbedder::QueryVector {
                space: embedder.space(),
                vector: embedder.embed_one(&q.text),
            },
            ..none()
        };
        let lexical = recall_lineage(path.clone(), q.clone(), none()).unwrap();
        let a = recall_lineage(path.clone(), q.clone(), hashing).unwrap();
        let b = recall_lineage(path.clone(), q.clone(), by_vector.clone()).unwrap();
        assert!(
            a.iter().any(|h| h.node_id == "m6") && !lexical.iter().any(|h| h.node_id == "m6"),
            "meaning found what the words alone did not"
        );
        assert_eq!(scores(&a), scores(&b));
        // A space with no saved vectors matches nothing by meaning: the recall is the lexical one.
        let elsewhere = RecallOptions {
            embedder: RecallEmbedder::QueryVector {
                space: "other@1/384".into(),
                vector: embedder.embed_one(&q.text),
            },
            ..none()
        };
        let c = recall_lineage(path.clone(), q.clone(), elsewhere).unwrap();
        assert_eq!(scores(&c), scores(&lexical));
        // A memory banked and given a vector afterwards enters the cached index once Kotlin bumps the epoch.
        let late = "shared compile caches speed incremental builds";
        write(&file, vec![node("late", late, 950)], vec![]);
        save_all(&file, &embedder, &[("late", late)]);
        let bumped = RecallOptions {
            vectors_epoch: 1,
            ..by_vector
        };
        let d = recall_lineage(path, q, bumped).unwrap();
        assert!(d.iter().any(|h| h.node_id == "late"));
    }

    #[test]
    fn the_wordnet_is_loaded_once_and_finds_a_tag_by_the_base_form_of_a_query_word() {
        let path = concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../../../shared/src/commonMain/composeResources/files/aive-wordnet-v1.txt.gz"
        );
        let dir = tempfile::tempdir().unwrap();
        let file = dir.path().join("wn.db");
        let tag = MemoryNode::new("tag", MemoryNodeKind::VerbTag, "run", 1).unwrap();
        write(&file, vec![tag], vec![]);
        let paths = vec![file.to_string_lossy().into_owned()];
        let with = RecallOptions {
            word_net: true,
            ..none()
        };
        load_word_net(std::fs::read(path).unwrap()).unwrap();
        load_word_net(Vec::new()).unwrap(); // already loaded: a no-op
        assert!(recall_lineage(paths.clone(), query("running"), none())
            .unwrap()
            .is_empty());
        let hits = recall_lineage(paths, query("running"), with).unwrap();
        assert_eq!(
            hits.iter().map(|h| h.node_id.as_str()).collect::<Vec<_>>(),
            ["tag"]
        );
    }
}
