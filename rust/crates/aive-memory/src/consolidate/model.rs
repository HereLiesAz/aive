//! The plain records the consolidation passes read and write: the Kotlin `MemoryNode`, `MemoryEdge`, `MemoryEpisode`
//! and `MemoryConsolidationPolicy`, reduced to the fields a pass looks at. Ordered sets are `Vec`s without repeats,
//! because the order a pass sees them in is part of its result.

use std::collections::BTreeMap;

/// `MemoryNodeKind`, in the Kotlin declaration order (stage order sorts by it).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum NodeKind {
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

impl NodeKind {
    /// Whether it is a mention of a thing (a name, an act, a phrase, a category) and not a memory of its own.
    pub fn is_thing(self) -> bool {
        matches!(
            self,
            NodeKind::NounTag | NodeKind::VerbTag | NodeKind::Phrase | NodeKind::Category
        )
    }

    /// Every kind, in declaration order.
    pub const ALL: [NodeKind; 11] = [
        NodeKind::Context,
        NodeKind::NounTag,
        NodeKind::VerbTag,
        NodeKind::Phrase,
        NodeKind::Summary,
        NodeKind::Category,
        NodeKind::Frame,
        NodeKind::Variant,
        NodeKind::Deliberation,
        NodeKind::Outline,
        NodeKind::PairSummary,
    ];

    /// The Kotlin enum constant name.
    pub fn name(self) -> &'static str {
        match self {
            NodeKind::Context => "Context",
            NodeKind::NounTag => "NounTag",
            NodeKind::VerbTag => "VerbTag",
            NodeKind::Phrase => "Phrase",
            NodeKind::Summary => "Summary",
            NodeKind::Category => "Category",
            NodeKind::Frame => "Frame",
            NodeKind::Variant => "Variant",
            NodeKind::Deliberation => "Deliberation",
            NodeKind::Outline => "Outline",
            NodeKind::PairSummary => "PairSummary",
        }
    }

    /// The six kinds the clerk pipeline produces; the others are engine-owned records.
    pub fn is_clerk_memory(self) -> bool {
        matches!(
            self,
            NodeKind::Context
                | NodeKind::NounTag
                | NodeKind::VerbTag
                | NodeKind::Phrase
                | NodeKind::Summary
                | NodeKind::Category
        )
    }

    /// Clerk-made kinds that are merged with one another when they are alike. A tag is not: it is one record already, and its likeness to
    /// another is their link in the graph of tags.
    pub fn is_consolidated(self) -> bool {
        self.is_clerk_memory() && !matches!(self, NodeKind::NounTag | NodeKind::VerbTag)
    }

    /// Kinds that carry statements.
    pub fn is_claim(self) -> bool {
        matches!(
            self,
            NodeKind::Context | NodeKind::Phrase | NodeKind::Summary
        )
    }
}

/// `MemoryRelationKind`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Relation {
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

/// `MemoryNode`.
#[derive(Debug, Clone, PartialEq)]
pub struct Node {
    pub id: String,
    pub kind: NodeKind,
    pub text: String,
    pub source_episode_ids: Vec<String>,
    pub source_section_ids: Vec<String>,
    pub salience: f32,
    pub confidence: f32,
    pub created_at: i64,
    pub metadata: BTreeMap<String, String>,
    pub valid_from: i64,
}

impl Node {
    /// A node with the Kotlin defaults: salience `0.5`, confidence `1`, valid from its creation.
    pub fn new(id: &str, kind: NodeKind, text: &str, created_at: i64) -> Self {
        Node {
            id: id.to_string(),
            kind,
            text: text.to_string(),
            source_episode_ids: Vec::new(),
            source_section_ids: Vec::new(),
            salience: 0.5,
            confidence: 1.0,
            created_at,
            metadata: BTreeMap::new(),
            valid_from: created_at,
        }
    }
}

/// `MemoryEdge`.
#[derive(Debug, Clone, PartialEq)]
pub struct Edge {
    pub id: String,
    pub from: String,
    pub to: String,
    pub relation: Relation,
    pub weight: f32,
    pub created_at: i64,
    pub metadata: BTreeMap<String, String>,
}

impl Edge {
    pub fn new(
        id: &str,
        from: &str,
        to: &str,
        relation: Relation,
        weight: f32,
        created_at: i64,
    ) -> Self {
        Edge {
            id: id.to_string(),
            from: from.to_string(),
            to: to.to_string(),
            relation,
            weight,
            created_at,
            metadata: BTreeMap::new(),
        }
    }
}

/// The fields of `MemoryEpisode` the passes read.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Episode {
    pub id: String,
    pub source_session_id: String,
    pub project_id: Option<String>,
    pub workflow_run_id: Option<String>,
    pub task_run_id: Option<String>,
    pub role_id: Option<String>,
    pub created_at: i64,
    /// Some chunk of the episode is a `Deliberation` (an older release's record of an agent's conclusion).
    pub has_deliberation: bool,
}

/// The slice of a bank a whole-bank pass reads: the Kotlin `MemorySnapshot` without sections and queue.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Bank {
    pub episodes: Vec<Episode>,
    pub nodes: Vec<Node>,
    pub edges: Vec<Edge>,
}

/// What a pass writes: add-only nodes and edges.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Batch {
    pub nodes: Vec<Node>,
    pub edges: Vec<Edge>,
}

/// The fields of `MemoryConsolidationPolicy` the passes read.
#[derive(Debug, Clone, PartialEq)]
pub struct Policy {
    /// How near in meaning two memories must be to be alike by that alone. The keeper sets it, and an experiment may.
    pub minimum_similarity_weight: f32,
}

impl Default for Policy {
    fn default() -> Self {
        Policy {
            minimum_similarity_weight: 0.75,
        }
    }
}
