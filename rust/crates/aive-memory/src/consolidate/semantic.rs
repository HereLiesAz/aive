//! The semantic associator (`MemorySemanticAssociator.kt`): links memories whose second-stage vectors (MiniLM) are close, the meaning-based
//! associations the programmatic and lexical associators cannot make. It works on the memories a batch has just given a vector, bounded per
//! call: each is compared with the saved vectors of its space, the nearest few above the threshold become `AssociatedWith` edges marked as
//! model evidence. An edge's id names its pair, so a pair found twice is one edge and one already linked is skipped.
//!
//! The vectors come through [`SpaceVectors`] (Kotlin's `MemoryVectorStore.fetch` and `load`) and the store through a revision function and a
//! commit function, so the bank adapter supplies them. The `f32` arithmetic is Kotlin's: a squared sum in `f64` of `f32` products,
//! then the dot product accumulated in `f32`, in the same order.

use std::collections::HashSet;

use super::kt::{cmp_f32, cmp_utf16};
use super::model::{Edge, Node, Relation};

pub const THRESHOLD: f32 = 0.75;
pub const PER_MEMORY: usize = 3;
const COMMIT_ATTEMPTS: usize = 3;

/// The two reads of `MemoryVectorStore` the associator makes, over one space.
pub trait SpaceVectors {
    /// `fetch(space, nodeIds)`: the saved vectors of just these memories, in the order asked, those that have one.
    fn fetch(&self, space: &str, node_ids: &[String]) -> Vec<(String, Vec<f32>)>;
    /// `load(space, action)`: every saved vector of the space as (memory id, text hash, vector), in the store's order.
    fn load(&self, space: &str, visit: &mut dyn FnMut(&str, i32, &[f32]));
}

/// `normalized` (`vector/VectorIndex.kt`): a unit-length copy; a zero vector stays zero.
pub fn normalized(vector: &[f32]) -> Vec<f32> {
    let mut sum = 0.0f64;
    for &value in vector {
        sum += f64::from(value * value);
    }
    if sum == 0.0 {
        return vector.to_vec();
    }
    let scale = (1.0 / sum.sqrt()) as f32;
    vector.iter().map(|&v| v * scale).collect()
}

/// A memory with the neighbours found for it: (neighbour id, similarity), nearest first once sorted.
pub type Nearest = Vec<(String, Vec<(String, f32)>)>;

/// `MemorySemanticAssociator`.
#[derive(Debug, Clone)]
pub struct SemanticAssociator {
    space: String,
    threshold: f32,
    per_memory: usize,
}

impl SemanticAssociator {
    pub fn new(space: &str) -> Self {
        Self::with(space, THRESHOLD, PER_MEMORY)
    }

    pub fn with(space: &str, threshold: f32, per_memory: usize) -> Self {
        SemanticAssociator {
            space: space.to_string(),
            threshold,
            per_memory,
        }
    }

    /// The nearest saved vectors above the threshold for each of `node_ids` that has one (Kotlin's `best`, in the order `fetch` returned them),
    /// or `None` when none has a vector.
    pub fn nearest(&self, vectors: &dyn SpaceVectors, node_ids: &[String]) -> Option<Nearest> {
        if node_ids.is_empty() {
            return None;
        }
        let mine: Vec<(String, Vec<f32>)> = vectors
            .fetch(&self.space, node_ids)
            .into_iter()
            .map(|(id, v)| (id, normalized(&v)))
            .collect();
        if mine.is_empty() {
            return None;
        }
        let mut best: Vec<Vec<(String, f32)>> = vec![Vec::new(); mine.len()];
        vectors.load(&self.space, &mut |other, _hash, vector| {
            let unit = normalized(vector);
            for (slot, (id, own)) in mine.iter().enumerate() {
                if id == other || own.len() != unit.len() {
                    continue;
                }
                let mut dot = 0.0f32;
                for i in 0..own.len() {
                    dot += own[i] * unit[i];
                }
                if dot >= self.threshold {
                    let list = &mut best[slot];
                    list.push((other.to_string(), dot));
                    if list.len() > self.per_memory * 2 {
                        list.sort_by(|a, b| cmp_f32(b.1, a.1));
                        list.truncate(self.per_memory);
                    }
                }
            }
        });
        Some(mine.into_iter().map(|(id, _)| id).zip(best).collect())
    }

    /// The edges `link` adds for `nearest`, given the bank's nodes and edge ids as they are now.
    pub fn edges_from(
        &self,
        nearest: Nearest,
        nodes: &[Node],
        existing_edge_ids: &HashSet<String>,
        now: i64,
    ) -> Vec<Edge> {
        let known: HashSet<&str> = nodes.iter().map(|n| n.id.as_str()).collect();
        let mut edges: Vec<Edge> = Vec::new();
        let mut edge_ids: HashSet<String> = HashSet::new();
        for (id, mut list) in nearest {
            if !known.contains(id.as_str()) {
                continue;
            }
            list.sort_by(|a, b| cmp_f32(b.1, a.1));
            for (other, similarity) in list.into_iter().take(self.per_memory) {
                if !known.contains(other.as_str()) {
                    continue;
                }
                let (a, b) = if cmp_utf16(&id, &other).is_lt() {
                    (id.as_str(), other.as_str())
                } else {
                    (other.as_str(), id.as_str())
                };
                let edge_id = format!("semantic:{}:{a}|{b}", self.space);
                if existing_edge_ids.contains(&edge_id) || edge_ids.contains(&edge_id) {
                    continue;
                }
                let mut edge = Edge::new(
                    &edge_id,
                    a,
                    b,
                    Relation::AssociatedWith,
                    similarity.clamp(0.0, 1.0),
                    now,
                );
                edge.metadata = [
                    ("evidenceClass", "semantic-model"),
                    ("heuristic", "true"),
                    ("space", self.space.as_str()),
                ]
                .into_iter()
                .map(|(k, v)| (k.to_string(), v.to_string()))
                .collect();
                edge_ids.insert(edge_id);
                edges.push(edge);
            }
        }
        edges
    }

    /// `link`: adds edges for `node_ids`; returns how many were added. `read_nodes_and_edges` is `store.read()`, `revision` is
    /// `store.revision()` and `commit(revision, edges)` is the store's compare-and-set.
    pub fn link(
        &self,
        vectors: &dyn SpaceVectors,
        node_ids: &[String],
        now: i64,
        mut read_nodes_and_edge_ids: impl FnMut() -> (Vec<Node>, HashSet<String>),
        mut revision: impl FnMut() -> i64,
        mut commit: impl FnMut(i64, &[Edge]) -> bool,
    ) -> usize {
        let Some(nearest) = self.nearest(vectors, node_ids) else {
            return 0;
        };
        let (nodes, existing) = read_nodes_and_edge_ids();
        let edges = self.edges_from(nearest, &nodes, &existing, now);
        if edges.is_empty() {
            return 0;
        }
        for _ in 0..COMMIT_ATTEMPTS {
            if commit(revision(), &edges) {
                return edges.len();
            }
        }
        0
    }
}
