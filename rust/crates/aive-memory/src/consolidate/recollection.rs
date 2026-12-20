//! Recollection linking (`MemoryRecollectionLinker.kt`): remembering is part of the memory. A session that had memories delivered into it
//! saved the recollection with the session (a chunk that names the memories it recalled). Once that session is consolidated, this step turns
//! it into links, with no model and no judgement:
//!
//! - the memories the session produced (its strongest few) are linked to the memories it recalled, by `Recalled` edges;
//! - memories recalled together again and again get linked: every `link_every` times the same two are recalled in one recollection, one
//!   `AssociatedWith` edge of weight [`WEIGHT`], up to `max_links` per pair.
//!
//! Counts come from the stored recollections, and every edge has an id fixed by what it records, so running again writes nothing twice.
//! It only adds. The linker keeps a cursor over the episodes it has read; [`RecollectionLinker::refresh`] is the Kotlin `refresh` over a
//! read function and a commit function in place of the store, so the bank adapter supplies those.

use std::collections::{HashMap, HashSet};

use super::kt::cmp_utf16;
use super::model::{Edge, Node, NodeKind, Relation};

pub const LINK_EVERY: usize = 3;
pub const MAX_LINKS: usize = 4;
pub const WEIGHT: f32 = 0.3;
/// The most memories one recollection's session links to what it recalled; more would link every note of a long session.
pub const MAX_RECALLING: usize = 3;
const COMMIT_ATTEMPTS: usize = 3;

/// The fields of a `MemoryEpisode` the linker reads: its id and, per chunk, the memories that chunk recalls (empty for a chunk that
/// is not a recollection).
#[derive(Debug, Clone, PartialEq, Default)]
pub struct RecollectionEpisode {
    pub id: String,
    pub chunk_recalls: Vec<Vec<String>>,
}

/// The slice of a `MemorySnapshot` the linker reads. `completed_episodes` are the episodes whose queue entry is `Complete`.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct RecollectionSnapshot {
    pub revision: i64,
    pub episodes: Vec<RecollectionEpisode>,
    pub nodes: Vec<Node>,
    pub edges: Vec<Edge>,
    pub completed_episodes: HashSet<String>,
}

/// `MemoryRecollectionLinker`.
#[derive(Debug, Clone)]
pub struct RecollectionLinker {
    link_every: usize,
    max_links: usize,
    seen: usize,
    last_seen: Option<String>,
    pair_counts: HashMap<(String, String), usize>,
    /// Insertion-ordered, as a `LinkedHashMap`: re-putting a key keeps its place.
    waiting: Vec<(String, Vec<String>)>,
    /// Edges that were due but beyond a pass's budget; written first on the next call, so no rescan is needed.
    carry: Vec<Edge>,
}

impl Default for RecollectionLinker {
    fn default() -> Self {
        Self::new(LINK_EVERY, MAX_LINKS)
    }
}

fn distinct(ids: &[String]) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for id in ids {
        if !out.contains(id) {
            out.push(id.clone());
        }
    }
    out
}

impl RecollectionLinker {
    /// `link_every` must be positive (Kotlin divides by it).
    pub fn new(link_every: usize, max_links: usize) -> Self {
        assert!(link_every > 0, "linkEvery must be positive");
        RecollectionLinker {
            link_every,
            max_links,
            seen: 0,
            last_seen: None,
            pair_counts: HashMap::new(),
            waiting: Vec::new(),
            carry: Vec::new(),
        }
    }

    /// `refresh`: reads the recollections stored since the last call and writes the links that are due, at most `max_edges`; returns how
    /// many edges were added. `commit(revision, edges)` is the store's compare-and-set: `false` when another writer got in first.
    pub fn refresh(
        &mut self,
        mut read: impl FnMut() -> RecollectionSnapshot,
        mut commit: impl FnMut(i64, &[Edge]) -> bool,
        now: i64,
        max_edges: usize,
    ) -> usize {
        if max_edges == 0 {
            return 0;
        }
        for _ in 0..COMMIT_ATTEMPTS {
            let snapshot = read();
            let written: HashSet<&str> = snapshot.edges.iter().map(|e| e.id.as_str()).collect();
            let mut due: Vec<Edge> = Vec::new();
            let mut seen_ids: HashSet<String> = HashSet::new();
            let carried: Vec<Edge> = self
                .carry
                .iter()
                .filter(|e| !written.contains(e.id.as_str()))
                .cloned()
                .collect();
            for edge in carried.into_iter().chain(self.links_due(&snapshot, now)) {
                if seen_ids.insert(edge.id.clone()) {
                    due.push(edge);
                }
            }
            let take = due.len().min(max_edges);
            if take == 0 {
                self.carry = due;
                return 0;
            }
            if commit(snapshot.revision, &due[..take]) {
                self.carry = due.split_off(take);
                return take;
            }
            // Another writer got in first: the cursor already moved past these recollections, so look again from a clean state.
            self.reset();
        }
        0
    }

    fn reset(&mut self) {
        self.seen = 0;
        self.last_seen = None;
        self.pair_counts.clear();
        self.waiting.clear();
        self.carry.clear();
    }

    fn links_due(&mut self, snapshot: &RecollectionSnapshot, now: i64) -> Vec<Edge> {
        let episodes = &snapshot.episodes;
        if episodes.len() < self.seen
            || (self.seen > 0 && Some(&episodes[self.seen - 1].id) != self.last_seen.as_ref())
        {
            self.reset();
        }
        let mut pair_links: Vec<(String, String, usize)> = Vec::new();
        for episode in &episodes[self.seen..] {
            let recollections: Vec<&Vec<String>> = episode
                .chunk_recalls
                .iter()
                .filter(|r| !r.is_empty())
                .collect();
            if recollections.is_empty() {
                continue;
            }
            let flat: Vec<String> = recollections
                .iter()
                .flat_map(|r| r.iter().cloned())
                .collect();
            let flat = distinct(&flat);
            match self.waiting.iter_mut().find(|(id, _)| *id == episode.id) {
                Some(slot) => slot.1 = flat,
                None => self.waiting.push((episode.id.clone(), flat)),
            }
            for ids in recollections {
                let mut sorted = distinct(ids);
                sorted.sort_by(|a, b| cmp_utf16(a, b));
                for i in 0..sorted.len() {
                    for j in i + 1..sorted.len() {
                        let pair = (sorted[i].clone(), sorted[j].clone());
                        let count = self.pair_counts.get(&pair).copied().unwrap_or(0) + 1;
                        self.pair_counts.insert(pair.clone(), count);
                        let link = count / self.link_every;
                        if count % self.link_every == 0 && link <= self.max_links {
                            pair_links.push((pair.0, pair.1, link));
                        }
                    }
                }
            }
        }
        self.seen = episodes.len();
        self.last_seen = episodes.last().map(|e| e.id.clone());

        let finished: Vec<String> = if self.waiting.is_empty() {
            Vec::new()
        } else {
            self.waiting
                .iter()
                .map(|(id, _)| id.clone())
                .filter(|id| snapshot.completed_episodes.contains(id))
                .collect()
        };
        if pair_links.is_empty() && finished.is_empty() {
            return Vec::new();
        }

        let node_ids: HashSet<&str> = snapshot.nodes.iter().map(|n| n.id.as_str()).collect();
        // A `LinkedHashMap` by edge id: a later put replaces the value and keeps the place.
        let mut due: Vec<Edge> = Vec::new();
        let mut put = |edge: Edge| match due.iter_mut().find(|e| e.id == edge.id) {
            Some(slot) => *slot = edge,
            None => due.push(edge),
        };
        for (a, b, link) in pair_links {
            if !node_ids.contains(a.as_str()) || !node_ids.contains(b.as_str()) {
                continue;
            }
            let id = format!("co-recall:{a}|{b}:{link}");
            let mut edge = Edge::new(&id, &a, &b, Relation::AssociatedWith, WEIGHT, now);
            edge.metadata = [
                ("deterministic", "true".to_string()),
                ("basis", "co-recall".to_string()),
                ("coRecalls", (link * self.link_every).to_string()),
            ]
            .into_iter()
            .map(|(k, v)| (k.to_string(), v))
            .collect();
            put(edge);
        }
        for episode_id in finished {
            let position = self.waiting.iter().position(|(id, _)| *id == episode_id);
            let recalled: Vec<String> = position
                .map(|p| self.waiting.remove(p).1)
                .unwrap_or_default()
                .into_iter()
                .filter(|id| node_ids.contains(id.as_str()))
                .collect();
            if recalled.is_empty() {
                continue;
            }
            let mut recalling: Vec<&Node> = snapshot
                .nodes
                .iter()
                .filter(|n| {
                    n.source_episode_ids.contains(&episode_id)
                        && matches!(n.kind, NodeKind::Context | NodeKind::Summary)
                })
                .collect();
            recalling.sort_by(|a, b| {
                super::kt::cmp_f32(b.salience, a.salience).then_with(|| cmp_utf16(&a.id, &b.id))
            });
            recalling.truncate(MAX_RECALLING);
            for node in recalling {
                for target in &recalled {
                    if node.id == *target {
                        continue;
                    }
                    let id = format!("recalled:{episode_id}:{}:{target}", node.id);
                    let mut edge =
                        Edge::new(&id, &node.id, target, Relation::Recalled, WEIGHT, now);
                    edge.metadata = [
                        ("deterministic", "true".to_string()),
                        ("basis", "recollection".to_string()),
                        ("episode", episode_id.clone()),
                    ]
                    .into_iter()
                    .map(|(k, v)| (k.to_string(), v))
                    .collect();
                    put(edge);
                }
            }
        }
        if due.is_empty() {
            return Vec::new();
        }
        let existing: HashSet<&str> = snapshot
            .edges
            .iter()
            .map(|e| e.id.as_str())
            .filter(|id| due.iter().any(|d| d.id == *id))
            .collect();
        due.iter()
            .filter(|e| !existing.contains(e.id.as_str()))
            .cloned()
            .collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn bank() -> RecollectionSnapshot {
        let mut a = Node::new("a", NodeKind::Context, "a", 0);
        a.source_episode_ids = vec!["e".into()];
        RecollectionSnapshot {
            revision: 7,
            episodes: vec![RecollectionEpisode {
                id: "e".into(),
                chunk_recalls: vec![vec!["old".into()]],
            }],
            nodes: vec![a, Node::new("old", NodeKind::Context, "old", 0)],
            edges: Vec::new(),
            completed_episodes: HashSet::from(["e".to_string()]),
        }
    }

    #[test]
    fn a_lost_commit_race_is_retried_from_a_clean_state() {
        let mut linker = RecollectionLinker::default();
        let mut attempts = 0;
        let written = linker.refresh(
            bank,
            |_, _| {
                attempts += 1;
                attempts > 1
            },
            5,
            usize::MAX,
        );
        assert_eq!((written, attempts), (1, 2));
    }

    #[test]
    fn three_lost_races_write_nothing() {
        let mut linker = RecollectionLinker::default();
        assert_eq!(linker.refresh(bank, |_, _| false, 5, usize::MAX), 0);
    }

    #[test]
    fn no_budget_does_nothing() {
        let mut linker = RecollectionLinker::default();
        assert_eq!(linker.refresh(bank, |_, _| panic!("no commit"), 5, 0), 0);
    }
}
