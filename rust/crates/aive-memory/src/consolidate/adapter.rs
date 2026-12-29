//! The seam between the bank's types (`bank::model`, what the store reads and writes) and the consolidation passes' plain structs
//! ([`model`](super::model), what they compute over).
//!
//! The read side: a bank snapshot (or the slice of one a commit sees) as a [`Bank`], and `requireRewritesShrink`
//! (`MemoryRewrite.kt`), the one commit rule consolidation owns, as a [`MutationGuard`] for `SqlMemoryStore::with_guard`.
//! The write side: what a pass or a clerk returns (a [`Node`], an [`Edge`], a clerk's [`MutationBatch`]) as the bank's
//! `MemoryNode`, `MemoryEdge`, `MemorySection` and `MemoryStoreMutation`, running Kotlin's `init` checks on the way, so a pass
//! that built something the bank would refuse gets the same error the Kotlin constructor throws. A pass's metadata is a sorted
//! map, so a node written through here stores its keys sorted where Kotlin's `mapOf` stored them in insertion order; every
//! reader looks keys up, none depends on the order.

use std::collections::BTreeMap;

use crate::bank::model::{
    MemoryChunkId, MemoryEdge, MemoryEdgeId, MemoryEpisode, MemoryEpisodeId, MemoryError,
    MemoryNode, MemoryNodeId, MemoryNodeKind, MemoryRelationKind, MemorySection, MemorySectionId,
    MemorySnapshot, MemorySourceKind, MemoryStoreMutation, Metadata,
};

use super::clerks::{MutationBatch, Section};
use super::model::{Bank, Edge, Episode, Node, NodeKind, Relation};

/// The pass kind of a bank node kind.
pub fn node_kind(kind: MemoryNodeKind) -> NodeKind {
    match kind {
        MemoryNodeKind::Context => NodeKind::Context,
        MemoryNodeKind::NounTag => NodeKind::NounTag,
        MemoryNodeKind::VerbTag => NodeKind::VerbTag,
        MemoryNodeKind::Phrase => NodeKind::Phrase,
        MemoryNodeKind::Summary => NodeKind::Summary,
        MemoryNodeKind::Category => NodeKind::Category,
        MemoryNodeKind::Frame => NodeKind::Frame,
        MemoryNodeKind::Variant => NodeKind::Variant,
        MemoryNodeKind::Deliberation => NodeKind::Deliberation,
        MemoryNodeKind::Outline => NodeKind::Outline,
        MemoryNodeKind::PairSummary => NodeKind::PairSummary,
    }
}

/// The pass relation of a bank relation kind.
pub fn relation(kind: MemoryRelationKind) -> Relation {
    match kind {
        MemoryRelationKind::Indexes => Relation::Indexes,
        MemoryRelationKind::Composes => Relation::Composes,
        MemoryRelationKind::Summarizes => Relation::Summarizes,
        MemoryRelationKind::Categorizes => Relation::Categorizes,
        MemoryRelationKind::SimilarTo => Relation::SimilarTo,
        MemoryRelationKind::AssociatedWith => Relation::AssociatedWith,
        MemoryRelationKind::ConsolidatedFrom => Relation::ConsolidatedFrom,
        MemoryRelationKind::Diverges => Relation::Diverges,
        MemoryRelationKind::Attests => Relation::Attests,
        MemoryRelationKind::VariantOf => Relation::VariantOf,
        MemoryRelationKind::Deliberates => Relation::Deliberates,
        MemoryRelationKind::Recalled => Relation::Recalled,
        MemoryRelationKind::Outlines => Relation::Outlines,
    }
}

/// The bank node kind of a pass kind.
pub fn bank_node_kind(kind: NodeKind) -> MemoryNodeKind {
    match kind {
        NodeKind::Context => MemoryNodeKind::Context,
        NodeKind::NounTag => MemoryNodeKind::NounTag,
        NodeKind::VerbTag => MemoryNodeKind::VerbTag,
        NodeKind::Phrase => MemoryNodeKind::Phrase,
        NodeKind::Summary => MemoryNodeKind::Summary,
        NodeKind::Category => MemoryNodeKind::Category,
        NodeKind::Frame => MemoryNodeKind::Frame,
        NodeKind::Variant => MemoryNodeKind::Variant,
        NodeKind::Deliberation => MemoryNodeKind::Deliberation,
        NodeKind::Outline => MemoryNodeKind::Outline,
        NodeKind::PairSummary => MemoryNodeKind::PairSummary,
    }
}

/// The bank relation kind of a pass relation.
pub fn bank_relation(relation: Relation) -> MemoryRelationKind {
    match relation {
        Relation::Indexes => MemoryRelationKind::Indexes,
        Relation::Composes => MemoryRelationKind::Composes,
        Relation::Summarizes => MemoryRelationKind::Summarizes,
        Relation::Categorizes => MemoryRelationKind::Categorizes,
        Relation::SimilarTo => MemoryRelationKind::SimilarTo,
        Relation::AssociatedWith => MemoryRelationKind::AssociatedWith,
        Relation::ConsolidatedFrom => MemoryRelationKind::ConsolidatedFrom,
        Relation::Diverges => MemoryRelationKind::Diverges,
        Relation::Attests => MemoryRelationKind::Attests,
        Relation::VariantOf => MemoryRelationKind::VariantOf,
        Relation::Deliberates => MemoryRelationKind::Deliberates,
        Relation::Recalled => MemoryRelationKind::Recalled,
        Relation::Outlines => MemoryRelationKind::Outlines,
    }
}

fn metadata_of(map: &BTreeMap<String, String>) -> Metadata {
    map.iter().map(|(k, v)| (k.clone(), v.clone())).collect()
}

/// A pass node as the bank's `MemoryNode`, after Kotlin's `init` checks (non-blank text, normalized salience and confidence).
pub fn bank_node(node: &Node) -> Result<MemoryNode, MemoryError> {
    let out = MemoryNode {
        id: MemoryNodeId::new(node.id.clone()),
        kind: bank_node_kind(node.kind),
        text: node.text.clone(),
        source_episode_ids: node
            .source_episode_ids
            .iter()
            .map(|i| MemoryEpisodeId::new(i.clone()))
            .collect(),
        source_section_ids: node
            .source_section_ids
            .iter()
            .map(|i| MemorySectionId::new(i.clone()))
            .collect(),
        salience: node.salience,
        confidence: node.confidence,
        created_at_epoch_millis: node.created_at,
        metadata: metadata_of(&node.metadata),
        valid_from_epoch_millis: node.valid_from,
    };
    out.check()?;
    Ok(out)
}

/// A pass edge as the bank's `MemoryEdge`, after Kotlin's `init` checks (distinct ends, normalized weight).
pub fn bank_edge(edge: &Edge) -> Result<MemoryEdge, MemoryError> {
    let out = MemoryEdge {
        id: MemoryEdgeId::new(edge.id.clone()),
        from: MemoryNodeId::new(edge.from.clone()),
        to: MemoryNodeId::new(edge.to.clone()),
        relation: bank_relation(edge.relation),
        weight: edge.weight,
        created_at_epoch_millis: edge.created_at,
        metadata: metadata_of(&edge.metadata),
    };
    out.check()?;
    Ok(out)
}

/// A clerk's section as the bank's `MemorySection`.
pub fn bank_section(section: &Section) -> MemorySection {
    MemorySection {
        id: MemorySectionId::new(section.id.clone()),
        episode_id: MemoryEpisodeId::new(section.episode_id.clone()),
        source_chunk_ids: section
            .source_chunk_ids
            .iter()
            .map(|i| MemoryChunkId::new(i.clone()))
            .collect(),
        ordinal: section.ordinal,
        text: section.text.clone(),
        metadata: metadata_of(&section.metadata),
    }
}

/// A clerk's `MemoryMutationBatch` as the add-only `MemoryStoreMutation` the store commits.
pub fn mutation_of(batch: &MutationBatch) -> Result<MemoryStoreMutation, MemoryError> {
    Ok(MemoryStoreMutation {
        sections_to_add: batch.sections_to_add.iter().map(bank_section).collect(),
        nodes_to_add: batch
            .nodes_to_add
            .iter()
            .map(bank_node)
            .collect::<Result<_, _>>()?,
        edges_to_add: batch
            .edges_to_add
            .iter()
            .map(bank_edge)
            .collect::<Result<_, _>>()?,
        ..MemoryStoreMutation::default()
    })
}

/// A bank episode as the whole-bank passes read it.
pub fn episode_of(episode: &MemoryEpisode) -> Episode {
    Episode {
        id: episode.id.value.clone(),
        source_session_id: episode.source_session_id.clone(),
        project_id: episode.project_id.clone(),
        workflow_run_id: episode.workflow_run_id.clone(),
        task_run_id: episode.task_run_id.clone(),
        role_id: episode.role_id.clone(),
        created_at: episode.created_at_epoch_millis,
        has_deliberation: episode
            .chunks
            .iter()
            .any(|c| c.kind == MemorySourceKind::Deliberation),
    }
}

/// A bank node as a pass reads it.
pub fn node_of(node: &MemoryNode) -> Node {
    Node {
        id: node.id.value.clone(),
        kind: node_kind(node.kind),
        text: node.text.clone(),
        source_episode_ids: node
            .source_episode_ids
            .iter()
            .map(|i| i.value.clone())
            .collect(),
        source_section_ids: node
            .source_section_ids
            .iter()
            .map(|i| i.value.clone())
            .collect(),
        salience: node.salience,
        confidence: node.confidence,
        created_at: node.created_at_epoch_millis,
        metadata: node
            .metadata
            .iter()
            .map(|(k, v)| (k.clone(), v.clone()))
            .collect::<BTreeMap<_, _>>(),
        valid_from: node.valid_from_epoch_millis,
    }
}

/// A bank edge as a pass reads it.
pub fn edge_of(edge: &MemoryEdge) -> Edge {
    Edge {
        id: edge.id.value.clone(),
        from: edge.from.value.clone(),
        to: edge.to.value.clone(),
        relation: relation(edge.relation),
        weight: edge.weight,
        created_at: edge.created_at_epoch_millis,
        metadata: edge
            .metadata
            .iter()
            .map(|(k, v)| (k.clone(), v.clone()))
            .collect(),
    }
}

/// The episodes, nodes and edges of a snapshot (or of the slice a commit sees) as a [`Bank`].
pub fn bank_of(snapshot: &MemorySnapshot) -> Bank {
    Bank {
        episodes: snapshot.episodes.iter().map(|e| episode_of(e)).collect(),
        nodes: snapshot.nodes.iter().map(|n| node_of(n)).collect(),
        edges: snapshot.edges.iter().map(|e| edge_of(e)).collect(),
    }
}
