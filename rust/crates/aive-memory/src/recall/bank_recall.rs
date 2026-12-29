//! What recall derives from ONE physical bank at one revision (`BankRecall`): built once and shared by
//! every lineage view that reads the bank. Everything here is local to the bank; what depends on other banks
//! (links across banks, BM25 statistics over the lineage) is composed at query
//! time by [`super::index::RecallIndex`], never stored here.

use super::bm25::Lengths;
use crate::bank::codec::cmp_utf16;
use crate::bank::model::*;
use crate::bank::terms::tag_words;
use std::collections::{HashMap, HashSet};
use std::sync::{Arc, Mutex, Weak};

/// Edge metadata naming the shared feature whose members the edge links (read as a hub).
pub const EDGE_GROUP: &str = "group";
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
    /// How long its clerk-made memories are together.
    pub lengths: Lengths,
    /// Every link by each of its two ends, in the bank's link order (a link to itself is listed twice).
    edges_at: HashMap<MemoryNodeId, Vec<usize>>,
    pub edge_ids: HashSet<MemoryEdgeId>,
    /// Links that join their members through a hub, in link order.
    pub group_edges: Vec<usize>,
    pub group_edges_by_key: HashMap<String, Vec<usize>>,
    outline_leaf_by_section: HashMap<MemorySectionId, usize>,
    tags_by_word: HashMap<String, Vec<MemoryNodeId>>,
    /// The places in the snapshot's `tagged` in the order of the memories: what each memory holds.
    held_by_memory: Vec<u32>,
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

/// `before` with the clerk-made memories of `nodes`.
fn lengths_of(before: Lengths, nodes: &[Arc<MemoryNode>]) -> Lengths {
    let clerks = nodes.iter().filter(|n| n.kind.is_clerk_memory());
    clerks.fold(before, |sum, n| sum.with(n))
}

impl BankRecall {
    /// Indexes a bank whole.
    pub fn build(snapshot: Arc<MemorySnapshot>, identity: &str) -> Self {
        let lengths = lengths_of(Lengths::default(), &snapshot.nodes);
        Self::from_parts(snapshot, identity, lengths)
    }

    /// This bank's index at `next`, a later read of the same bank, without reading again what is already
    /// counted. `None` when `next` is not this bank's snapshot plus rows (a restore replaced it): build it whole.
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
        let lengths = lengths_of(self.lengths, &next.nodes[old.nodes.len()..]);
        Some(Self::from_parts(next, &self.identity, lengths))
    }

    fn from_parts(snapshot: Arc<MemorySnapshot>, identity: &str, lengths: Lengths) -> Self {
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
        let mut group_edges = Vec::new();
        for (i, e) in snapshot.edges.iter().enumerate() {
            edges_at.entry(e.from.clone()).or_default().push(i);
            edges_at.entry(e.to.clone()).or_default().push(i);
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
        let mut leaves: Vec<usize> = Vec::new();
        let mut tags_by_word: HashMap<String, Vec<MemoryNodeId>> = HashMap::new();
        for (i, n) in snapshot.nodes.iter().enumerate() {
            match n.kind {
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
        let mut held_by_memory: Vec<u32> = (0..snapshot.tagged.len() as u32).collect();
        held_by_memory.sort_by_key(|i| snapshot.tagged[*i as usize].memory);
        Self {
            snapshot,
            identity: identity.to_string(),
            nodes_at,
            episodes_at,
            lengths,
            edges_at,
            edge_ids,
            group_edges,
            group_edges_by_key,
            outline_leaf_by_section,
            tags_by_word,
            held_by_memory,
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

    /// The memories that hold the tag `id`, with how strongly; none when it is no tag.
    pub fn holders_of(&self, id: &MemoryNodeId) -> impl Iterator<Item = (&Arc<MemoryNode>, f32)> {
        let tagged = &self.snapshot.tagged;
        let range = self.nodes_at.get(id).map_or(0..0, |at| {
            let at = *at as u32;
            tagged.partition_point(|t| t.tag < at)..tagged.partition_point(|t| t.tag <= at)
        });
        tagged[range]
            .iter()
            .map(|t| (&self.snapshot.nodes[t.memory as usize], t.weight))
    }

    /// The tags the memory `id` holds, with how strongly.
    pub fn tags_of(&self, id: &MemoryNodeId) -> impl Iterator<Item = (&Arc<MemoryNode>, f32)> {
        let tagged = &self.snapshot.tagged;
        let held = &self.held_by_memory;
        let range = self.nodes_at.get(id).map_or(0..0, |at| {
            let at = *at as u32;
            held.partition_point(|i| tagged[*i as usize].memory < at)
                ..held.partition_point(|i| tagged[*i as usize].memory <= at)
        });
        held[range]
            .iter()
            .map(|i| &tagged[*i as usize])
            .map(|t| (&self.snapshot.nodes[t.tag as usize], t.weight))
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
