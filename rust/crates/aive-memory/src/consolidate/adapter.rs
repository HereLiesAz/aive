//! The seam between the bank's types (`bank::model`, what the store reads and writes) and the consolidation passes' plain structs
//! ([`model`](super::model), what they compute over).
//!
//! This is the read side: a bank snapshot (or the slice of one a commit sees) as a [`Bank`], and `requireRewritesShrink`
//! (`MemoryRewrite.kt`), the one commit rule consolidation owns, as a [`MutationGuard`] for `SqlMemoryStore::with_guard`.

use std::collections::{BTreeMap, HashMap};
use std::sync::Arc;

use crate::bank::model::{
    MemoryEdge, MemoryError, MemoryNode, MemoryNodeKind, MemoryRelationKind, MemorySnapshot,
    MemoryStoreMutation,
};
use crate::bank::store::MutationGuard;

use super::kt::len16;
use super::model::{Bank, Edge, Node, NodeKind, Relation};
use super::rewrite::{contributor_states, is_exact_repeat, memory_rewrite_limit};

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
        MemoryRelationKind::Supersedes => Relation::Supersedes,
        MemoryRelationKind::CondensedFrom => Relation::CondensedFrom,
        MemoryRelationKind::Diverges => Relation::Diverges,
        MemoryRelationKind::Attests => Relation::Attests,
        MemoryRelationKind::VariantOf => Relation::VariantOf,
        MemoryRelationKind::Deliberates => Relation::Deliberates,
        MemoryRelationKind::Recalled => Relation::Recalled,
        MemoryRelationKind::Outlines => Relation::Outlines,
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

/// The nodes and edges of a snapshot (or of the slice a commit sees) as a [`Bank`]. Episodes are not carried: the rewrite rule does not read them.
pub fn bank_of(snapshot: &MemorySnapshot) -> Bank {
    Bank {
        episodes: Vec::new(),
        nodes: snapshot.nodes.iter().map(|n| node_of(n)).collect(),
        edges: snapshot.edges.iter().map(|e| edge_of(e)).collect(),
    }
}

/// `MemorySnapshot.requireRewritesShrink`: refuses a rewrite longer than `memoryRewriteLimit` allows. `snapshot` need hold only the memories the
/// mutation supersedes and the links touching them (what the store hands a guard). The error is Kotlin's `IllegalArgumentException` message.
pub fn require_rewrites_shrink(
    snapshot: &MemorySnapshot,
    mutation: &MemoryStoreMutation,
) -> Result<(), MemoryError> {
    let supersedes: Vec<&MemoryEdge> = mutation
        .edges_to_add
        .iter()
        .filter(|e| e.relation == MemoryRelationKind::Supersedes)
        .collect();
    if supersedes.is_empty() {
        return Ok(());
    }
    let added: HashMap<&str, &MemoryNode> = mutation
        .nodes_to_add
        .iter()
        .map(|n| (n.id.value.as_str(), n))
        .collect();
    let bank = bank_of(snapshot);
    // `groupBy { it.from }`: versions in the order their first edge appears.
    let mut order: Vec<&str> = Vec::new();
    let mut groups: HashMap<&str, Vec<String>> = HashMap::new();
    for edge in supersedes {
        let from = edge.from.value.as_str();
        if !groups.contains_key(from) {
            order.push(from);
        }
        groups.entry(from).or_default().push(edge.to.value.clone());
    }
    for version_id in order {
        let Some(version) = added.get(version_id) else {
            continue;
        };
        let contributors = &groups[version_id];
        if is_exact_repeat(&bank, &version.text, contributors) {
            continue;
        }
        let states = contributor_states(&bank, contributors);
        if states.is_empty() {
            continue;
        }
        let limit = memory_rewrite_limit(&states);
        let length = len16(&version.text);
        if i64::try_from(length).unwrap_or(i64::MAX) > i64::from(limit) {
            return Err(MemoryError::Invalid(format!(
                "Rewrite {version_id} is {length} characters; its size budget is {limit} \
                 (S-curve from the original size to its floor; see MEMORY_LIFESPAN_PASSES): a memory never grows"
            )));
        }
    }
    Ok(())
}

/// The guard that installs `requireRewritesShrink` on a store: `SqlMemoryStore::open(..)?.with_guard(rewrites_shrink_guard())`.
pub fn rewrites_shrink_guard() -> MutationGuard {
    Arc::new(require_rewrites_shrink)
}
