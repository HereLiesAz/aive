//! Which memories may be merged: each with those nearest to it in meaning, found from the vectors the bank has saved at the moment they are
//! needed and written nowhere. Consolidation judges them ([`super::consolidation`]).
//!
//! A pair the vector model finds as near as the policy asks ([`super::model::Policy`]) is alike by that alone. Any other pair here is only
//! worth asking whether the two say the same, and so are all of them in a bank that no model has made vectors for.
//!
//! One bit a number is held for each memory while it looks; the vectors themselves are read from disk, a few at a time.

use std::collections::{BTreeSet, HashMap, HashSet};

use super::model::{Bank, Edge, NodeKind, Relation};
use crate::bank::model::Result;
use crate::bank::store::SqlMemoryStore;
use crate::recall::vectors::{rescore_exact, BinaryIndex, BINARY_RERANK_FACTOR};

/// How many of its nearest each memory is paired with.
pub const PER_MEMORY: usize = 3;

/// How the name of a space begins when a vector model made its vectors.
const BY_MODEL: &str = "model:";
/// And when the built-in embedder did, which knows words and not what they mean.
const BY_WORDS: &str = "builtin-hash";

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

/// The pairs of `bank`'s memories, not merged yet, that the vectors of `stores` put together, of those that `may_pair`. A memory's vector may
/// be in another store than the memory: a workflow keeps those it made for its ancestors' in its own bank. A pair the vector model finds at
/// least `near_enough` is marked as alike by that alone.
pub fn alike(
    stores: &[&SqlMemoryStore],
    bank: &Bank,
    may_pair: &dyn Fn(&str, &str) -> bool,
    near_enough: f32,
) -> Result<Vec<Edge>> {
    let merged: HashSet<&str> = bank
        .edges
        .iter()
        .filter(|e| e.relation == Relation::ConsolidatedFrom)
        .map(|e| e.to.as_str())
        .collect();
    let kinds: HashMap<&str, NodeKind> = bank
        .nodes
        .iter()
        .filter(|n| n.kind.is_consolidated() && !merged.contains(n.id.as_str()))
        .map(|n| (n.id.as_str(), n.kind))
        .collect();
    let mut spaces = BTreeSet::new();
    for store in stores {
        spaces.extend(store.vector_spaces()?);
    }
    let named = |begins: &str| -> Vec<&String> {
        spaces.iter().filter(|s| s.starts_with(begins)).collect()
    };
    let by_model = !named(BY_MODEL).is_empty();
    let mut out = Vec::new();
    let mut paired: HashSet<(String, String)> = HashSet::new();
    for space in named(if by_model { BY_MODEL } else { BY_WORDS }) {
        // Only memories of one kind are merged, so each looks among its own.
        let mut of_kind: Vec<(NodeKind, BinaryIndex)> = Vec::new();
        for store in stores {
            store.load_vectors(space, |id, _, vector| {
                let Some(kind) = kinds.get(id) else { return };
                let at = of_kind.iter().position(|(k, _)| k == kind);
                let at = at.unwrap_or_else(|| {
                    of_kind.push((*kind, BinaryIndex::new(vector.len())));
                    of_kind.len() - 1
                });
                let index = &mut of_kind[at].1;
                if index.dimension() == vector.len() {
                    index.upsert(id, &vector);
                }
            })?;
        }
        let mut failed = None;
        let mut look = |id: &str, _: i32, vector: Vec<f32>| {
            let index = kinds
                .get(id)
                .and_then(|kind| of_kind.iter().find(|(k, _)| k == kind));
            let Some((_, index)) = index.filter(|(_, i)| i.dimension() == vector.len()) else {
                return;
            };
            let near = index.shortlist(&vector, PER_MEMORY * BINARY_RERANK_FACTOR, &|other| {
                other != id && may_pair(id, other)
            });
            let mut exact = HashMap::new();
            for store in stores {
                match store.fetch_vectors(space, &near) {
                    Ok(found) => exact.extend(found.into_iter().map(|(k, v)| (k, v.vector))),
                    Err(e) => {
                        failed.get_or_insert(e);
                        return;
                    }
                }
            }
            for hit in rescore_exact(&vector, &near, &exact, PER_MEMORY) {
                let (a, b) = if *id < *hit.id {
                    (id, hit.id.as_str())
                } else {
                    (hit.id.as_str(), id)
                };
                if hit.score <= 0.0 || !paired.insert((a.to_string(), b.to_string())) {
                    continue;
                }
                let weight = hit.score.min(1.0);
                let mut edge = Edge::new(
                    &format!("alike:{a}|{b}"),
                    a,
                    b,
                    Relation::AssociatedWith,
                    weight,
                    0,
                );
                if by_model && weight >= near_enough {
                    edge.metadata
                        .insert("evidenceClass".into(), "semantic-model".into());
                }
                out.push(edge);
            }
        };
        for store in stores {
            store.load_vectors(space, &mut look)?;
        }
        if let Some(e) = failed {
            return Err(e);
        }
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::super::adapter::bank_of;
    use super::*;
    use crate::bank::model::{MemoryNode, MemoryNodeKind, MemoryStoreMutation, StoredVector};

    fn pairs(space: &str, near_enough: f32) -> Vec<(String, String, bool)> {
        let store = SqlMemoryStore::in_memory(true).unwrap();
        let told = [
            ("a", MemoryNodeKind::Context, [1.0, 0.1, 0.0]),
            ("b", MemoryNodeKind::Context, [1.0, 0.2, 0.0]),
            ("c", MemoryNodeKind::Context, [0.3, 1.0, 0.1]),
            ("d", MemoryNodeKind::Summary, [1.0, 0.1, 0.0]),
        ];
        let mutation = MemoryStoreMutation {
            nodes_to_add: told
                .iter()
                .map(|(id, kind, _)| MemoryNode::new(id, *kind, id, 1).unwrap())
                .collect(),
            ..Default::default()
        };
        assert!(store.commit(0, &mutation).unwrap());
        let vectors: Vec<StoredVector> = told
            .iter()
            .map(|(id, _, v)| StoredVector {
                node_id: id.to_string(),
                text_hash: 0,
                vector: v.to_vec(),
            })
            .collect();
        store.save_vectors(space, &vectors).unwrap();
        // A layout is kept as vectors too, and says nothing of meaning.
        store.save_vectors("mycelium-layout-v2", &vectors).unwrap();
        let bank = bank_of(&store.read().unwrap());
        let mut found: Vec<_> = alike(&[&store], &bank, &|_, _| true, near_enough)
            .unwrap()
            .into_iter()
            .map(|e| (e.from, e.to, e.metadata.contains_key("evidenceClass")))
            .collect();
        found.sort();
        assert!(store.read().unwrap().edges.is_empty());
        found
    }

    #[test]
    fn memories_of_one_kind_pair_by_their_saved_vectors_and_only_the_near_ones_by_that_alone() {
        let pair = |a: &str, b: &str, alone| (a.to_string(), b.to_string(), alone);
        assert_eq!(
            pairs("model:m@1/3", 0.75),
            [
                pair("a", "b", true),
                pair("a", "c", false),
                pair("b", "c", false)
            ]
        );
        assert!(pairs("builtin-hash@1/3", 0.75).iter().all(|p| !p.2));
        assert_eq!(pairs("another", 0.75), []);
    }

    #[test]
    fn how_near_is_near_enough_is_the_callers_to_say() {
        let alone = |near_enough| {
            pairs("model:m@1/3", near_enough)
                .into_iter()
                .filter(|p| p.2)
                .count()
        };
        assert_eq!(alone(0.3), 3);
        assert_eq!(alone(0.75), 1);
        assert_eq!(alone(0.999), 0);
    }
}
