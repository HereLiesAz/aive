//! The lexical associator (`MemoryLexicalAssociations.kt`): `AssociatedWith` edges between memories that share a deterministic lexical
//! feature (a code entity or action, a lemma, a verb class, a weak subject/verb/object signature), marked as heuristics.
//!
//! Kotlin regroups the whole bank on every revision change. This port is bounded: a [`LexicalIndex`] keeps each active memory's feature keys
//! and weights (never its text) and is advanced by the memories added since; [`LexicalIndex::candidates`] looks only at the groups the
//! `focus` memories belong to. A group larger than the stop-feature count is never read past its size, and no memory takes more than
//! `per_memory` new edges. With every memory in focus and no bound the result is exactly Kotlin's `lexicalAssociationCandidates`; with a
//! focus it is exactly Kotlin's edges that touch a focus memory (the groups of a focus memory are complete in the index).

use std::collections::{BTreeSet, HashMap, HashSet};

use super::kt::{cmp_f32, cmp_utf16, is_blank, take, units};
use super::lexical::{lexical_features_with, Lexicon, RuleBased};
use super::model::{Edge, Node, Relation};
use super::text_clerks::is_letter_or_digit;

const MIN_EDGE_WEIGHT: f32 = 0.50;
const STOP_FEATURE_MIN: usize = 50;
const STOP_FEATURE_SHARE: f64 = 0.05;

/// One feature of one memory, ready to group by.
#[derive(Debug, Clone, PartialEq)]
pub struct Signal {
    /// `"{kind}:{value}"`, the group key.
    pub key: String,
    pub kind: &'static str,
    pub value: String,
    pub weight: f32,
}

/// A memory as the index keeps it: no text.
#[derive(Debug, Clone, PartialEq)]
pub struct Entry {
    pub id: String,
    pub created_at: i64,
    pub signals: Vec<Signal>,
}

/// The entry for `node`: its features that weigh at least `0.50`.
pub fn entry_of(node: &Node) -> Entry {
    entry_of_with(node, &RuleBased)
}

/// [`entry_of`] under any lexicon.
pub fn entry_of_with(node: &Node, lexicon: &dyn Lexicon) -> Entry {
    let signals = lexical_features_with(&node.text, lexicon)
        .into_iter()
        .filter_map(|f| {
            let weight = (f.kind.base_weight() * f.confidence).clamp(0.0, 1.0);
            (weight >= MIN_EDGE_WEIGHT).then(|| Signal {
                key: format!("{}:{}", f.kind.name(), f.value),
                kind: f.kind.name(),
                value: f.value,
                weight,
            })
        })
        .collect();
    Entry {
        id: node.id.clone(),
        created_at: node.created_at,
        signals,
    }
}

/// A group the call reads: its key, its heaviest weight, and its members each with the signal it gives the key.
type Group<'a> = (&'a String, f32, Vec<(&'a Entry, &'a Signal)>);

/// The limits of one call.
#[derive(Debug, Clone, Copy)]
pub struct Bounds {
    /// Most new edges one memory takes in one call.
    pub per_memory: usize,
    /// Most new edges in one call (Kotlin's `limit`).
    pub limit: usize,
}

impl Bounds {
    pub const UNBOUNDED: Bounds = Bounds {
        per_memory: usize::MAX,
        limit: usize::MAX,
    };
}

/// The active memories' feature keys, grouped.
#[derive(Debug, Default, Clone)]
pub struct LexicalIndex {
    entries: HashMap<String, Entry>,
    groups: HashMap<String, Vec<String>>,
}

impl LexicalIndex {
    pub fn new() -> Self {
        Self::default()
    }

    /// Adds (or replaces) a memory.
    pub fn insert(&mut self, entry: Entry) {
        self.retire(&entry.id);
        for key in entry
            .signals
            .iter()
            .map(|s| &s.key)
            .collect::<BTreeSet<_>>()
        {
            self.groups
                .entry(key.clone())
                .or_default()
                .push(entry.id.clone());
        }
        self.entries.insert(entry.id.clone(), entry);
    }

    /// Drops a memory (it was superseded).
    pub fn retire(&mut self, id: &str) {
        let Some(old) = self.entries.remove(id) else {
            return;
        };
        for key in old.signals.iter().map(|s| &s.key).collect::<BTreeSet<_>>() {
            if let Some(members) = self.groups.get_mut(key) {
                members.retain(|m| m != id);
                if members.is_empty() {
                    self.groups.remove(key);
                }
            }
        }
    }

    pub fn active_count(&self) -> usize {
        self.entries.len()
    }

    /// `lexicalAssociationCandidates` over the groups `focus` belongs to. `existing` are the edge ids the bank has.
    pub fn candidates(
        &self,
        focus: &HashSet<String>,
        existing: &HashSet<String>,
        now: i64,
        bounds: Bounds,
    ) -> Vec<Edge> {
        let active = self.entries.len();
        if bounds.limit == 0 || active < 2 {
            return Vec::new();
        }
        let stop = STOP_FEATURE_MIN.max((active as f64 * STOP_FEATURE_SHARE) as usize);
        let log_nodes = (active as f64).max(2.0).ln();
        let rarity = |sharing: usize| {
            ((1.0 - 0.5 * (sharing as f64).ln() / log_nodes) as f32).clamp(0.5, 1.0)
        };

        let keys: BTreeSet<&String> = focus
            .iter()
            .filter_map(|id| self.entries.get(id))
            .flat_map(|e| e.signals.iter().map(|s| &s.key))
            .collect();
        // (key, members as entries with the weight each gives that key), the groups worth reading.
        let mut groups: Vec<Group<'_>> = Vec::new();
        for key in keys {
            let Some(ids) = self.groups.get(key) else {
                continue;
            };
            if ids.len() < 2 || ids.len() > stop {
                continue;
            }
            let members: Vec<(&Entry, &Signal)> = ids
                .iter()
                .filter_map(|id| self.entries.get(id))
                .filter_map(|e| e.signals.iter().find(|s| &s.key == key).map(|s| (e, s)))
                .collect();
            let max = members
                .iter()
                .map(|(_, s)| s.weight)
                .fold(f32::MIN, |a, b| if cmp_f32(b, a).is_gt() { b } else { a });
            groups.push((key, max, members));
        }
        groups.sort_by(|a, b| cmp_f32(b.1, a.1).then_with(|| cmp_utf16(a.0, b.0)));

        let mut out: Vec<Edge> = Vec::new();
        let mut ids: HashSet<String> = HashSet::new();
        let mut taken: HashMap<&str, usize> = HashMap::new();
        for (_, _, mut members) in groups {
            members.sort_by(|a, b| {
                a.0.created_at
                    .cmp(&b.0.created_at)
                    .then_with(|| cmp_utf16(&a.0.id, &b.0.id))
            });
            let shared = rarity(members.len());
            for pair in members.windows(2) {
                if out.len() >= bounds.limit {
                    break;
                }
                let ((left, left_signal), (right, right_signal)) = (pair[0], pair[1]);
                if !focus.contains(&left.id) && !focus.contains(&right.id) {
                    continue;
                }
                let (first, second) = if cmp_utf16(&left.id, &right.id).is_le() {
                    (left, right)
                } else {
                    (right, left)
                };
                let edge_id = format!(
                    "lexical:{}:{}|{}",
                    id_part(&format!("{}:{}", left_signal.kind, left_signal.value)),
                    first.id,
                    second.id
                );
                if existing.contains(&edge_id) || ids.contains(&edge_id) {
                    continue;
                }
                if taken.get(first.id.as_str()).copied().unwrap_or(0) >= bounds.per_memory
                    || taken.get(second.id.as_str()).copied().unwrap_or(0) >= bounds.per_memory
                {
                    continue;
                }
                let mut edge = Edge::new(
                    &edge_id,
                    &first.id,
                    &second.id,
                    Relation::AssociatedWith,
                    (left_signal.weight.min(right_signal.weight) * shared).clamp(0.0, 1.0),
                    now,
                );
                edge.metadata = [
                    ("deterministic", "true".to_string()),
                    ("heuristic", "true".to_string()),
                    ("evidenceClass", "lexical-structural".to_string()),
                    ("basis", format!("lexical:{}", left_signal.kind)),
                    ("featureKind", left_signal.kind.to_string()),
                    ("featureValue", take(&left_signal.value, 256)),
                ]
                .into_iter()
                .map(|(k, v)| (k.to_string(), v))
                .collect();
                *taken.entry(first.id.as_str()).or_default() += 1;
                *taken.entry(second.id.as_str()).or_default() += 1;
                ids.insert(edge_id);
                out.push(edge);
            }
        }
        out
    }
}

/// `String.memoryLexicalIdPart`: letters and digits lowercased, `-_:` kept, anything else `-`; trimmed of `-`, at most 96 units, never empty.
fn id_part(s: &str) -> String {
    let mapped: Vec<u16> = units(s)
        .into_iter()
        .map(|u| {
            if is_letter_or_digit(u) {
                char::from_u32(u as u32)
                    .and_then(|c| c.to_lowercase().next())
                    .map_or(u, |c| {
                        let mut buf = [0u16; 2];
                        let enc = c.encode_utf16(&mut buf);
                        if enc.len() == 1 {
                            enc[0]
                        } else {
                            u
                        }
                    })
            } else if u == b'-' as u16 || u == b'_' as u16 || u == b':' as u16 {
                u
            } else {
                b'-' as u16
            }
        })
        .collect();
    let start = mapped
        .iter()
        .position(|&u| u != b'-' as u16)
        .unwrap_or(mapped.len());
    let end = mapped
        .iter()
        .rposition(|&u| u != b'-' as u16)
        .map_or(start, |e| e + 1);
    let taken = String::from_utf16_lossy(&mapped[start..end.max(start)]);
    let taken = take(&taken, 96);
    if is_blank(&taken) {
        "feature".to_string()
    } else {
        taken
    }
}

/// `MemorySnapshot.lexicalAssociationCandidates` (the whole bank, every memory in focus): the parity entry point and the oracle's shape.
pub fn lexical_association_candidates(
    nodes: &[Node],
    edges: &[Edge],
    now: i64,
    limit: usize,
) -> Vec<Edge> {
    lexical_association_candidates_with(nodes, edges, now, limit, &RuleBased)
}

/// [`lexical_association_candidates`] under any lexicon.
pub fn lexical_association_candidates_with(
    nodes: &[Node],
    edges: &[Edge],
    now: i64,
    limit: usize,
    lexicon: &dyn Lexicon,
) -> Vec<Edge> {
    if limit == 0 || nodes.len() < 2 {
        return Vec::new();
    }
    let superseded: HashSet<&str> = edges
        .iter()
        .filter(|e| e.relation == Relation::Supersedes)
        .map(|e| e.to.as_str())
        .collect();
    let active: Vec<&Node> = nodes
        .iter()
        .filter(|n| n.kind.is_clerk_memory() && !superseded.contains(n.id.as_str()))
        .collect();
    if active.len() < 2 {
        return Vec::new();
    }
    let mut index = LexicalIndex::new();
    for node in &active {
        index.insert(entry_of_with(node, lexicon));
    }
    let focus: HashSet<String> = active.iter().map(|n| n.id.clone()).collect();
    let existing: HashSet<String> = edges.iter().map(|e| e.id.clone()).collect();
    index.candidates(
        &focus,
        &existing,
        now,
        Bounds {
            per_memory: usize::MAX,
            limit,
        },
    )
}
