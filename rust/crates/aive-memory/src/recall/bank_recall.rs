//! What recall derives from ONE physical bank at one revision (`BankRecall`): built once and shared by
//! every lineage view that reads the bank. Everything here is local to the bank; what depends on other banks
//! (links across banks, BM25 statistics over the lineage) is composed at query
//! time by [`super::index::RecallIndex`], never stored here.

use super::bm25::Bm25Index;
use crate::bank::codec::cmp_utf16;
use crate::bank::model::*;
use crate::bank::terms::tag_words;
use std::collections::{HashMap, HashSet};
use std::sync::{Arc, Mutex, Weak};

/// Edge metadata naming the shared feature whose members the edge links (read as a hub).
pub const EDGE_GROUP: &str = "group";
/// Pair-summary metadata: the link the summary is about.
pub const PAIR_OF: &str = "pairOf";
/// Outline metadata: this node is a leaf paragraph.
pub const OUTLINE_LEAF: &str = "outlineLeaf";

/// One bank as recall reads it.
#[derive(Debug)]
pub struct BankRecall {
    pub snapshot: Arc<MemorySnapshot>,
    /// A stable identity: the same bank is the same identity however it is reached.
    pub identity: String,
    nodes_at: HashMap<MemoryNodeId, usize>,
    episodes_at: HashMap<MemoryEpisodeId, usize>,
    pub bm25: Bm25Index,
    /// Every link by each of its two ends, in the bank's link order (a link to itself is listed twice).
    edges_at: HashMap<MemoryNodeId, Vec<usize>>,
    pub edge_ids: HashSet<MemoryEdgeId>,
    /// Links that join their members through a hub, in link order.
    pub group_edges: Vec<usize>,
    pub group_edges_by_key: HashMap<String, Vec<usize>>,
    pair_summaries: HashMap<String, usize>,
    outline_leaf_by_section: HashMap<MemorySectionId, usize>,
    tags_by_word: HashMap<String, Vec<MemoryNodeId>>,
    /// What each tag indexes (`Indexes` links, from the tag to the memory).
    pub indexed_by: HashMap<MemoryNodeId, Vec<MemoryNodeId>>,
}

/// The bank indexes in use, by the bank's identity: every lineage that reads a bank reads the same index of it. It keeps none alive:
/// an index goes when the last lineage that reads it does.
#[derive(Debug, Default)]
pub struct SharedBankRecalls(Mutex<HashMap<String, Weak<BankRecall>>>);

impl SharedBankRecalls {
    /// The index of `identity` some lineage holds, at whatever revision it was made.
    pub fn held(&self, identity: &str) -> Option<Arc<BankRecall>> {
        self.0
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .get(identity)?
            .upgrade()
    }

    /// Lets other lineages read `part`.
    pub fn share(&self, part: &Arc<BankRecall>) {
        let mut parts = self.0.lock().unwrap_or_else(|p| p.into_inner());
        parts.retain(|_, held| held.strong_count() > 0);
        parts.insert(part.identity.clone(), Arc::downgrade(part));
    }
}

/// A hub key: the link's basis and its group.
pub fn group_key_of(edge: &MemoryEdge) -> String {
    format!(
        "{}|{}",
        edge.metadata.get("basis").map_or("", String::as_str),
        edge.metadata.get(EDGE_GROUP).map_or("", String::as_str)
    )
}

fn clerk(snapshot: &MemorySnapshot, range: std::ops::Range<usize>) -> Vec<Arc<MemoryNode>> {
    snapshot.nodes[range]
        .iter()
        .filter(|n| n.kind.is_clerk_memory())
        .cloned()
        .collect()
}

impl BankRecall {
    /// Indexes a bank whole.
    pub fn build(snapshot: Arc<MemorySnapshot>, identity: &str) -> Self {
        let bm25 = Bm25Index::build(&clerk(&snapshot, 0..snapshot.nodes.len()));
        Self::from_parts(snapshot, identity, bm25)
    }

    /// This bank's index at `next`, a later read of the same bank, without tokenizing what is already
    /// indexed. `None` when `next` is not this bank's snapshot plus rows (a restore replaced it): build it whole.
    pub fn advanced(&self, next: Arc<MemorySnapshot>) -> Option<Self> {
        let old = &self.snapshot;
        if Arc::ptr_eq(old, &next) {
            return None;
        }
        if next.nodes.len() < old.nodes.len()
            || next.edges.len() < old.edges.len()
            || next.episodes.len() < old.episodes.len()
        {
            return None;
        }
        if old
            .nodes
            .last()
            .is_some_and(|l| next.nodes[old.nodes.len() - 1].id != l.id)
            || old
                .edges
                .last()
                .is_some_and(|l| next.edges[old.edges.len() - 1].id != l.id)
            || old
                .episodes
                .last()
                .is_some_and(|l| next.episodes[old.episodes.len() - 1].id != l.id)
        {
            return None;
        }
        let bm25 = self
            .bm25
            .advanced_by(&clerk(&next, old.nodes.len()..next.nodes.len()));
        Some(Self::from_parts(next, &self.identity, bm25))
    }

    fn from_parts(snapshot: Arc<MemorySnapshot>, identity: &str, bm25: Bm25Index) -> Self {
        let nodes_at: HashMap<_, _> = snapshot
            .nodes
            .iter()
            .enumerate()
            .map(|(i, n)| (n.id.clone(), i))
            .collect();
        let episodes_at: HashMap<_, _> = snapshot
            .episodes
            .iter()
            .enumerate()
            .map(|(i, e)| (e.id.clone(), i))
            .collect();
        let mut edges_at: HashMap<MemoryNodeId, Vec<usize>> = HashMap::new();
        let mut indexed_by: HashMap<MemoryNodeId, Vec<MemoryNodeId>> = HashMap::new();
        let mut group_edges = Vec::new();
        for (i, e) in snapshot.edges.iter().enumerate() {
            edges_at.entry(e.from.clone()).or_default().push(i);
            edges_at.entry(e.to.clone()).or_default().push(i);
            if e.relation == MemoryRelationKind::Indexes {
                indexed_by
                    .entry(e.from.clone())
                    .or_default()
                    .push(e.to.clone());
            }
            if e.relation.is_recall_traversable()
                && e.metadata
                    .get(EDGE_GROUP)
                    .is_some_and(|g| !g.trim().is_empty())
            {
                group_edges.push(i);
            }
        }
        let edge_ids = snapshot.edges.iter().map(|e| e.id.clone()).collect();
        let mut group_edges_by_key: HashMap<String, Vec<usize>> = HashMap::new();
        for &i in &group_edges {
            group_edges_by_key
                .entry(group_key_of(&snapshot.edges[i]))
                .or_default()
                .push(i);
        }
        let mut pair_summaries = HashMap::new();
        let mut leaves: Vec<usize> = Vec::new();
        let mut tags_by_word: HashMap<String, Vec<MemoryNodeId>> = HashMap::new();
        for (i, n) in snapshot.nodes.iter().enumerate() {
            match n.kind {
                MemoryNodeKind::PairSummary => {
                    if let Some(of) = n.metadata.get(PAIR_OF) {
                        pair_summaries.insert(of.clone(), i);
                    }
                }
                MemoryNodeKind::Outline
                    if n.metadata.get(OUTLINE_LEAF).map(String::as_str) == Some("true") =>
                {
                    leaves.push(i)
                }
                MemoryNodeKind::NounTag | MemoryNodeKind::VerbTag => {
                    for word in tag_words(&n.text) {
                        tags_by_word.entry(word).or_default().push(n.id.clone());
                    }
                }
                _ => {}
            }
        }
        // For each section, the leaf that covers it with the smallest id.
        leaves
            .sort_by(|a, b| cmp_utf16(&snapshot.nodes[*a].id.value, &snapshot.nodes[*b].id.value));
        let mut outline_leaf_by_section = HashMap::new();
        for i in leaves {
            for s in &snapshot.nodes[i].source_section_ids {
                outline_leaf_by_section.entry(s.clone()).or_insert(i);
            }
        }
        Self {
            snapshot,
            identity: identity.to_string(),
            nodes_at,
            episodes_at,
            bm25,
            edges_at,
            edge_ids,
            group_edges,
            group_edges_by_key,
            pair_summaries,
            outline_leaf_by_section,
            tags_by_word,
            indexed_by,
        }
    }

    pub fn revision(&self) -> i64 {
        self.snapshot.revision
    }

    pub fn node(&self, id: &MemoryNodeId) -> Option<&Arc<MemoryNode>> {
        self.nodes_at.get(id).map(|i| &self.snapshot.nodes[*i])
    }

    pub fn has_node(&self, id: &MemoryNodeId) -> bool {
        self.nodes_at.contains_key(id)
    }

    pub fn node_ids(&self) -> impl Iterator<Item = &MemoryNodeId> {
        self.nodes_at.keys()
    }

    pub fn episode(&self, id: &MemoryEpisodeId) -> Option<&Arc<MemoryEpisode>> {
        self.episodes_at
            .get(id)
            .map(|i| &self.snapshot.episodes[*i])
    }

    /// The links at a memory, by either end, in the bank's link order.
    pub fn edges_at(&self, id: &MemoryNodeId) -> impl Iterator<Item = &Arc<MemoryEdge>> {
        self.edges_at
            .get(id)
            .into_iter()
            .flatten()
            .map(|i| &self.snapshot.edges[*i])
    }

    pub fn group_edge_list(&self) -> impl Iterator<Item = &Arc<MemoryEdge>> {
        self.group_edges.iter().map(|i| &self.snapshot.edges[*i])
    }

    pub fn group_edges_of(&self, key: &str) -> impl Iterator<Item = &Arc<MemoryEdge>> {
        self.group_edges_by_key
            .get(key)
            .into_iter()
            .flatten()
            .map(|i| &self.snapshot.edges[*i])
    }

    pub fn pair_summary(&self, edge_id: &MemoryEdgeId) -> Option<&Arc<MemoryNode>> {
        self.pair_summaries
            .get(&edge_id.value)
            .map(|i| &self.snapshot.nodes[*i])
    }

    pub fn outline_leaf(&self, section: &MemorySectionId) -> Option<&Arc<MemoryNode>> {
        self.outline_leaf_by_section
            .get(section)
            .map(|i| &self.snapshot.nodes[*i])
    }

    /// The tags matched by `word`: their whole text, or one of its words.
    pub fn tags_named(&self, word: &str) -> &[MemoryNodeId] {
        self.tags_by_word.get(word).map_or(&[], Vec::as_slice)
    }
}
