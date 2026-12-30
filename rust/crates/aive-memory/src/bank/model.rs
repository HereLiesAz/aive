//! The records of a bank. Field names, defaults and enum spellings are those of the Kotlin
//! `@Serializable` classes in `MemoryModels.kt`, written with `encodeDefaults = true` and read
//! with `ignoreUnknownKeys = true`. Ids are *classes with one field*, not value classes, so an id
//! is the JSON object `{"value":"…"}`. Kotlin `Set`s are arrays here, in the order written.

use indexmap::IndexMap;
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::fmt;
use std::sync::Arc;

/// An insertion-ordered string map, as Kotlin's `LinkedHashMap` writes it.
pub type Metadata = IndexMap<String, String>;

/// What can go wrong reading or writing a bank.
#[derive(Debug)]
pub enum MemoryError {
    /// A row or file that cannot be read: a corrupt bank (Kotlin's `MemoryStoreCorruptionException`).
    Corrupt(String),
    /// A mutation or record the rules refuse (Kotlin's `IllegalArgumentException`).
    Invalid(String),
    /// SQLite failed.
    Sqlite(rusqlite::Error),
    /// A file could not be read or written.
    Io(std::io::Error),
}

impl fmt::Display for MemoryError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            MemoryError::Corrupt(m) => write!(f, "corrupt memory bank: {m}"),
            MemoryError::Invalid(m) => write!(f, "invalid memory record: {m}"),
            MemoryError::Sqlite(e) => write!(f, "sqlite: {e}"),
            MemoryError::Io(e) => write!(f, "io: {e}"),
        }
    }
}

impl std::error::Error for MemoryError {}

impl From<rusqlite::Error> for MemoryError {
    fn from(e: rusqlite::Error) -> Self {
        MemoryError::Sqlite(e)
    }
}

impl From<rusqlite::types::FromSqlError> for MemoryError {
    fn from(e: rusqlite::types::FromSqlError) -> Self {
        MemoryError::Corrupt(format!("a stored column has the wrong type: {e}"))
    }
}

impl From<std::io::Error> for MemoryError {
    fn from(e: std::io::Error) -> Self {
        MemoryError::Io(e)
    }
}

/// `Result` of this crate's bank operations.
pub type Result<T> = std::result::Result<T, MemoryError>;

macro_rules! id_type {
    ($(#[$doc:meta])* $name:ident) => {
        $(#[$doc])*
        #[derive(Clone, Debug, PartialEq, Eq, Hash, PartialOrd, Ord, Serialize, Deserialize)]
        pub struct $name {
            /// The id text.
            pub value: String,
        }
        impl $name {
            /// An id from its text.
            pub fn new(value: impl Into<String>) -> Self {
                Self { value: value.into() }
            }
        }
    };
}

id_type!(
    /// `MemoryEpisodeId`.
    MemoryEpisodeId
);
id_type!(
    /// `MemoryChunkId`.
    MemoryChunkId
);
id_type!(
    /// `MemorySectionId`.
    MemorySectionId
);
id_type!(
    /// `MemoryNodeId`.
    MemoryNodeId
);
id_type!(
    /// `MemoryEdgeId`.
    MemoryEdgeId
);
id_type!(
    /// `MemoryQueueId`.
    MemoryQueueId
);

/// `MemorySourceKind`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum MemorySourceKind {
    UserPrompt,
    Objective,
    Deliberation,
    Role,
    PromptContext,
    Plan,
    Message,
    AgentNote,
    Artifact,
    Action,
    Failure,
    Other,
}

/// `MemorySourceChunk`.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemorySourceChunk {
    pub id: MemoryChunkId,
    pub episode_id: MemoryEpisodeId,
    pub ordinal: i32,
    pub kind: MemorySourceKind,
    pub label: String,
    pub text: String,
    #[serde(default)]
    pub recalled: Vec<String>,
}

/// `MemoryEpisode`.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryEpisode {
    pub id: MemoryEpisodeId,
    pub source_session_id: String,
    #[serde(default)]
    pub project_id: Option<String>,
    #[serde(default)]
    pub workflow_run_id: Option<String>,
    #[serde(default)]
    pub workflow_definition_id: Option<String>,
    #[serde(default)]
    pub task_run_id: Option<String>,
    #[serde(default)]
    pub task_definition_id: Option<String>,
    #[serde(default)]
    pub role_id: Option<String>,
    pub user_prompt: String,
    pub chunks: Vec<MemorySourceChunk>,
    pub created_at_epoch_millis: i64,
    #[serde(default)]
    pub occurred_at_epoch_millis: Option<i64>,
}

/// `MemorySection`.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemorySection {
    pub id: MemorySectionId,
    pub episode_id: MemoryEpisodeId,
    pub source_chunk_ids: Vec<MemoryChunkId>,
    pub ordinal: i32,
    pub text: String,
    #[serde(default)]
    pub metadata: Metadata,
}

/// `MemoryNodeKind`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum MemoryNodeKind {
    Context,
    NounTag,
    VerbTag,
    Phrase,
    Summary,
    Category,
    Frame,
    Variant,
    Deliberation,
    Outline,
    PairSummary,
}

impl MemoryNodeKind {
    /// The code the `kind` column holds: the variant's position, so new variants are only ever added at the end.
    pub fn code(self) -> i64 {
        self as i64
    }

    /// The kind's name, as the `kind` column holds it.
    pub fn name(self) -> &'static str {
        match self {
            MemoryNodeKind::Context => "Context",
            MemoryNodeKind::NounTag => "NounTag",
            MemoryNodeKind::VerbTag => "VerbTag",
            MemoryNodeKind::Phrase => "Phrase",
            MemoryNodeKind::Summary => "Summary",
            MemoryNodeKind::Category => "Category",
            MemoryNodeKind::Frame => "Frame",
            MemoryNodeKind::Variant => "Variant",
            MemoryNodeKind::Deliberation => "Deliberation",
            MemoryNodeKind::Outline => "Outline",
            MemoryNodeKind::PairSummary => "PairSummary",
        }
    }

    /// The six kinds the clerk pipeline produces (`isClerkMemory`).
    pub fn is_clerk_memory(self) -> bool {
        matches!(
            self,
            MemoryNodeKind::Context
                | MemoryNodeKind::NounTag
                | MemoryNodeKind::VerbTag
                | MemoryNodeKind::Phrase
                | MemoryNodeKind::Summary
                | MemoryNodeKind::Category
        )
    }
}

fn default_salience() -> f32 {
    0.5
}

fn default_confidence() -> f32 {
    1.0
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct MemoryNodeRaw {
    id: MemoryNodeId,
    kind: MemoryNodeKind,
    text: String,
    #[serde(default)]
    source_episode_ids: Vec<MemoryEpisodeId>,
    #[serde(default)]
    source_section_ids: Vec<MemorySectionId>,
    #[serde(default = "default_salience")]
    salience: f32,
    #[serde(default = "default_confidence")]
    confidence: f32,
    created_at_epoch_millis: i64,
    #[serde(default)]
    metadata: Metadata,
    #[serde(default)]
    valid_from_epoch_millis: Option<i64>,
}

/// `MemoryNode`. Built only through [`MemoryNode::new`] or decoding, which apply Kotlin's `init` checks.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", try_from = "MemoryNodeRaw")]
pub struct MemoryNode {
    pub id: MemoryNodeId,
    pub kind: MemoryNodeKind,
    pub text: String,
    pub source_episode_ids: Vec<MemoryEpisodeId>,
    pub source_section_ids: Vec<MemorySectionId>,
    pub salience: f32,
    pub confidence: f32,
    pub created_at_epoch_millis: i64,
    pub metadata: Metadata,
    /// Valid time; a stored row without it reads as the creation time.
    #[serde(serialize_with = "serialize_some")]
    pub valid_from_epoch_millis: i64,
}

/// Writes a present value as `Some`, so the record reads back through the raw form that holds it optional (JSON is unchanged: `Some(v)` is `v`).
fn serialize_some<S: serde::Serializer>(
    value: &i64,
    serializer: S,
) -> std::result::Result<S::Ok, S::Error> {
    serializer.serialize_some(value)
}

impl TryFrom<MemoryNodeRaw> for MemoryNode {
    type Error = String;
    fn try_from(r: MemoryNodeRaw) -> std::result::Result<Self, String> {
        let node = MemoryNode {
            valid_from_epoch_millis: r
                .valid_from_epoch_millis
                .unwrap_or(r.created_at_epoch_millis),
            id: r.id,
            kind: r.kind,
            text: r.text,
            source_episode_ids: r.source_episode_ids,
            source_section_ids: r.source_section_ids,
            salience: r.salience,
            confidence: r.confidence,
            created_at_epoch_millis: r.created_at_epoch_millis,
            metadata: r.metadata,
        };
        node.check().map_err(|e| e.to_string())?;
        Ok(node)
    }
}

impl MemoryNode {
    /// A node with default salience (0.5), confidence (1.0), no sources and valid from its creation.
    pub fn new(id: &str, kind: MemoryNodeKind, text: &str, created_at: i64) -> Result<Self> {
        let node = MemoryNode {
            id: MemoryNodeId::new(id),
            kind,
            text: text.to_string(),
            source_episode_ids: Vec::new(),
            source_section_ids: Vec::new(),
            salience: 0.5,
            confidence: 1.0,
            created_at_epoch_millis: created_at,
            metadata: Metadata::new(),
            valid_from_epoch_millis: created_at,
        };
        node.check()?;
        Ok(node)
    }

    /// Kotlin's `init` requirements.
    pub fn check(&self) -> Result<()> {
        if self.text.trim().is_empty() {
            return Err(MemoryError::Invalid(
                "Memory node text must not be blank".into(),
            ));
        }
        if !(0.0..=1.0).contains(&self.salience) {
            return Err(MemoryError::Invalid(
                "Memory node salience must be normalized".into(),
            ));
        }
        if !(0.0..=1.0).contains(&self.confidence) {
            return Err(MemoryError::Invalid(
                "Memory node confidence must be normalized".into(),
            ));
        }
        Ok(())
    }
}

/// `MemoryRelationKind`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum MemoryRelationKind {
    Indexes,
    Composes,
    Summarizes,
    Categorizes,
    SimilarTo,
    AssociatedWith,
    ConsolidatedFrom,
    Diverges,
    Attests,
    VariantOf,
    Deliberates,
    Recalled,
    Outlines,
}

impl MemoryRelationKind {
    /// The code the `relation` column holds: the variant's position, so new variants are only ever added at the end.
    pub fn code(self) -> i64 {
        self as i64
    }

    /// The kind's name, as the `relation` column holds it.
    pub fn name(self) -> &'static str {
        match self {
            MemoryRelationKind::Indexes => "Indexes",
            MemoryRelationKind::Composes => "Composes",
            MemoryRelationKind::Summarizes => "Summarizes",
            MemoryRelationKind::Categorizes => "Categorizes",
            MemoryRelationKind::SimilarTo => "SimilarTo",
            MemoryRelationKind::AssociatedWith => "AssociatedWith",
            MemoryRelationKind::ConsolidatedFrom => "ConsolidatedFrom",
            MemoryRelationKind::Diverges => "Diverges",
            MemoryRelationKind::Attests => "Attests",
            MemoryRelationKind::VariantOf => "VariantOf",
            MemoryRelationKind::Deliberates => "Deliberates",
            MemoryRelationKind::Recalled => "Recalled",
            MemoryRelationKind::Outlines => "Outlines",
        }
    }

    /// Whether a recall walks this relation (`isRecallTraversable`).
    pub fn is_recall_traversable(self) -> bool {
        matches!(
            self,
            MemoryRelationKind::Indexes
                | MemoryRelationKind::Composes
                | MemoryRelationKind::Summarizes
                | MemoryRelationKind::Categorizes
                | MemoryRelationKind::SimilarTo
                | MemoryRelationKind::AssociatedWith
                | MemoryRelationKind::ConsolidatedFrom
        )
    }
}

fn default_weight() -> f32 {
    1.0
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct MemoryEdgeRaw {
    id: MemoryEdgeId,
    from: MemoryNodeId,
    to: MemoryNodeId,
    relation: MemoryRelationKind,
    #[serde(default = "default_weight")]
    weight: f32,
    created_at_epoch_millis: i64,
    #[serde(default)]
    metadata: Metadata,
}

/// `MemoryEdge`.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", try_from = "MemoryEdgeRaw")]
pub struct MemoryEdge {
    pub id: MemoryEdgeId,
    pub from: MemoryNodeId,
    pub to: MemoryNodeId,
    pub relation: MemoryRelationKind,
    pub weight: f32,
    pub created_at_epoch_millis: i64,
    pub metadata: Metadata,
}

impl TryFrom<MemoryEdgeRaw> for MemoryEdge {
    type Error = String;
    fn try_from(r: MemoryEdgeRaw) -> std::result::Result<Self, String> {
        let edge = MemoryEdge {
            id: r.id,
            from: r.from,
            to: r.to,
            relation: r.relation,
            weight: r.weight,
            created_at_epoch_millis: r.created_at_epoch_millis,
            metadata: r.metadata,
        };
        edge.check().map_err(|e| e.to_string())?;
        Ok(edge)
    }
}

impl MemoryEdge {
    /// An edge of weight 1.0 and no metadata.
    pub fn new(
        id: &str,
        from: &str,
        to: &str,
        relation: MemoryRelationKind,
        created_at: i64,
    ) -> Result<Self> {
        let edge = MemoryEdge {
            id: MemoryEdgeId::new(id),
            from: MemoryNodeId::new(from),
            to: MemoryNodeId::new(to),
            relation,
            weight: 1.0,
            created_at_epoch_millis: created_at,
            metadata: Metadata::new(),
        };
        edge.check()?;
        Ok(edge)
    }

    /// Kotlin's `init` requirements.
    pub fn check(&self) -> Result<()> {
        if self.from == self.to {
            return Err(MemoryError::Invalid(
                "Memory edges must connect distinct nodes".into(),
            ));
        }
        if !(0.0..=1.0).contains(&self.weight) {
            return Err(MemoryError::Invalid(
                "Memory edge weight must be normalized".into(),
            ));
        }
        Ok(())
    }

    /// The end of the link that is not `id`.
    pub fn other(&self, id: &MemoryNodeId) -> &MemoryNodeId {
        if &self.from == id {
            &self.to
        } else {
            &self.from
        }
    }
}

/// `MemoryConsolidationStage`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum MemoryConsolidationStage {
    Sectioning,
    Salience,
    Tags,
    Phrases,
    Summaries,
    Categories,
    /// No stage any more: it holds its place in the codes, and an entry left at it is read as one waiting for consolidation.
    Associations,
    Consolidation,
    Complete,
}

impl MemoryConsolidationStage {
    /// The code the `stage` column holds: the variant's position, so new variants are only ever added at the end.
    pub fn code(self) -> i64 {
        self as i64
    }

    /// The stage's name, as the `stage` column holds it.
    pub fn name(self) -> &'static str {
        match self {
            MemoryConsolidationStage::Sectioning => "Sectioning",
            MemoryConsolidationStage::Salience => "Salience",
            MemoryConsolidationStage::Tags => "Tags",
            MemoryConsolidationStage::Phrases => "Phrases",
            MemoryConsolidationStage::Summaries => "Summaries",
            MemoryConsolidationStage::Categories => "Categories",
            MemoryConsolidationStage::Associations => "Associations",
            MemoryConsolidationStage::Consolidation => "Consolidation",
            MemoryConsolidationStage::Complete => "Complete",
        }
    }
}

/// `MemoryQueueStatus`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum MemoryQueueStatus {
    Pending,
    Processing,
    Failed,
    Complete,
}

impl MemoryQueueStatus {
    /// The code the `status` column holds: the variant's position, so new variants are only ever added at the end.
    pub fn code(self) -> i64 {
        self as i64
    }

    /// The status name, as the `status` column holds it.
    pub fn name(self) -> &'static str {
        match self {
            MemoryQueueStatus::Pending => "Pending",
            MemoryQueueStatus::Processing => "Processing",
            MemoryQueueStatus::Failed => "Failed",
            MemoryQueueStatus::Complete => "Complete",
        }
    }
}

/// `MemoryQueuePriority`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum MemoryQueuePriority {
    Normal,
    Next,
}

fn default_stage() -> MemoryConsolidationStage {
    MemoryConsolidationStage::Sectioning
}

fn default_status() -> MemoryQueueStatus {
    MemoryQueueStatus::Pending
}

fn default_priority() -> MemoryQueuePriority {
    MemoryQueuePriority::Normal
}

/// `MemoryQueueEntry`.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryQueueEntry {
    pub id: MemoryQueueId,
    pub sequence: i64,
    pub episode_id: MemoryEpisodeId,
    #[serde(default = "default_stage")]
    pub stage: MemoryConsolidationStage,
    #[serde(default)]
    pub cursor: i32,
    #[serde(default)]
    pub part: i32,
    #[serde(default = "default_status")]
    pub status: MemoryQueueStatus,
    #[serde(default = "default_priority")]
    pub priority: MemoryQueuePriority,
    #[serde(default)]
    pub attempt: i32,
    #[serde(default)]
    pub last_error: Option<String>,
    pub created_at_epoch_millis: i64,
}

/// The memories that hold one tag, each with how many memories that say it were folded into it (`MemoryTagged`): how a bank's export and an
/// import carry them.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct MemoryTagged {
    pub tag: MemoryNodeId,
    /// By the memory's id.
    pub memories: BTreeMap<String, f32>,
}

/// A memory's hold on a tag, in a snapshot: where the tag's record and the memory are in [`MemorySnapshot::nodes`], and the weight.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Tagged {
    pub tag: u32,
    pub memory: u32,
    pub weight: f32,
}

/// `MemorySnapshot`: a whole bank at one revision, rows in insertion (rowid) order. The big tables hold
/// `Arc`s so a later snapshot of the same bank shares every record the earlier one decoded.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct MemorySnapshot {
    pub revision: i64,
    pub episodes: Vec<Arc<MemoryEpisode>>,
    pub sections: Vec<Arc<MemorySection>>,
    pub nodes: Vec<Arc<MemoryNode>>,
    pub edges: Vec<Arc<MemoryEdge>>,
    /// Who holds which tag, by tag and then by memory.
    pub tagged: Vec<Tagged>,
    pub queue: Vec<MemoryQueueEntry>,
}

impl MemorySnapshot {
    /// `parts` as one bank: each record from the first part that has it, and the revision and the queue of the first part.
    pub fn merged<'a>(parts: impl IntoIterator<Item = &'a MemorySnapshot>) -> Self {
        let mut out = Self::default();
        let (mut e, mut s, mut l) = (HashSet::new(), HashSet::new(), HashSet::new());
        let mut place: HashMap<&'a MemoryNodeId, u32> = HashMap::new();
        for (i, part) in parts.into_iter().enumerate() {
            if i == 0 {
                out.revision = part.revision;
                out.queue.clone_from(&part.queue);
            }
            let episodes = part.episodes.iter().filter(|x| e.insert(&x.id));
            out.episodes.extend(episodes.cloned());
            let sections = part.sections.iter().filter(|x| s.insert(&x.id));
            out.sections.extend(sections.cloned());
            let edges = part.edges.iter().filter(|x| l.insert(&x.id));
            out.edges.extend(edges.cloned());
            let places: Vec<u32> = part
                .nodes
                .iter()
                .map(|x| {
                    *place.entry(&x.id).or_insert_with(|| {
                        out.nodes.push(x.clone());
                        out.nodes.len() as u32 - 1
                    })
                })
                .collect();
            out.tagged.extend(part.tagged.iter().map(|t| Tagged {
                tag: places[t.tag as usize],
                memory: places[t.memory as usize],
                weight: t.weight,
            }));
        }
        // Of two parts that both say it, the heavier.
        out.tagged.sort_by(|a, b| {
            (a.tag, a.memory)
                .cmp(&(b.tag, b.memory))
                .then(b.weight.total_cmp(&a.weight))
        });
        out.tagged.dedup_by_key(|t| (t.tag, t.memory));
        out
    }
}

/// `MemoryStoreMutation`: the rows one commit adds. An `Indexes` link from a tag to a memory says the memory holds the tag; `tagged_to_add` says
/// the same with the weight, for rows that come from another bank.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct MemoryStoreMutation {
    pub episodes_to_add: Vec<MemoryEpisode>,
    pub sections_to_add: Vec<MemorySection>,
    pub nodes_to_add: Vec<MemoryNode>,
    pub edges_to_add: Vec<MemoryEdge>,
    pub tagged_to_add: Vec<MemoryTagged>,
    pub queue_upserts: Vec<MemoryQueueEntry>,
}

/// A saved vector: the cache of one embedding of a memory's text (`StoredVector`).
#[derive(Clone, Debug, PartialEq)]
pub struct StoredVector {
    pub node_id: String,
    /// [`super::codec::text_hash`] of the text it was made from.
    pub text_hash: i32,
    pub vector: Vec<f32>,
}
