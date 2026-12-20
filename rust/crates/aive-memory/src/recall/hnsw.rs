//! `HnswVectorIndex`: the hierarchical navigable small-world graph (Malkov & Yashunin, 2016) Kotlin uses past
//! [`super::vectors::QUANTIZED_LIMIT`] memories when the bank saves no vectors, as a transcription, so a graph built
//! from the same insertions in the same order is the same graph and answers the same queries.
//!
//! What has to match exactly, and how:
//! * the level of each node comes from `kotlin.random.Random(seed)` (an `XorWowRandom`, [`KotlinRandom`]) and
//!   `floor(-ln(1 - nextDouble()) / ln m)`;
//! * dot products are single precision, summed in index order;
//! * the heaps are the same binary heaps (so equal scores leave in the same order), and the stable sorts are
//!   stable sorts ordered as `Float.compareTo` orders (`f32::total_cmp`);
//! * hash-set iteration never reaches a result: `visited` and `deleted` are only asked "is it in".

use super::vectors::{dot, VectorHit, VectorIndex};
use crate::bank::codec::normalized;
use std::cmp::Ordering;
use std::collections::{HashMap, HashSet};

/// `kotlin.random.Random(seed: Long)`: Marsaglia's xorwow, seeded and warmed up as `XorWowRandom` does.
#[derive(Clone, Debug)]
pub struct KotlinRandom {
    x: i32,
    y: i32,
    z: i32,
    w: i32,
    v: i32,
    addend: i32,
}

impl KotlinRandom {
    pub fn new(seed: i64) -> Self {
        let seed1 = seed as i32;
        let seed2 = (seed >> 32) as i32;
        let mut r = Self {
            x: seed1,
            y: seed2,
            z: 0,
            w: 0,
            v: !seed1,
            addend: (seed1 << 10) ^ ((seed2 as u32) >> 4) as i32,
        };
        for _ in 0..64 {
            r.next_int();
        }
        r
    }

    pub fn next_int(&mut self) -> i32 {
        let mut t = self.x;
        t ^= ((t as u32) >> 2) as i32;
        self.x = self.y;
        self.y = self.z;
        self.z = self.w;
        let v0 = self.v;
        self.w = v0;
        t = t ^ (t << 1) ^ v0 ^ (v0 << 4);
        self.v = t;
        self.addend = self.addend.wrapping_add(362_437);
        t.wrapping_add(self.addend)
    }

    /// `nextBits(n)`: the top `n` bits of the next int.
    pub fn next_bits(&mut self, bits: u32) -> i32 {
        ((self.next_int() as u32) >> (32 - bits)) as i32
    }

    /// `nextDouble()`: 53 random bits, in `[0, 1)`.
    pub fn next_double(&mut self) -> f64 {
        let hi = self.next_bits(26) as i64;
        let lo = self.next_bits(27) as i64;
        ((hi << 27) + lo) as f64 / (1i64 << 53) as f64
    }
}

#[derive(Clone, Copy, Debug)]
struct Scored {
    node: usize,
    score: f32,
}

/// A binary heap on score: the highest first when `max_first`, else the lowest first. The same sift as Kotlin's, so
/// equal scores come out in the same order.
struct ScoredHeap {
    max_first: bool,
    items: Vec<Scored>,
}

impl ScoredHeap {
    fn new(max_first: bool) -> Self {
        Self {
            max_first,
            items: Vec::new(),
        }
    }

    fn before(&self, a: Scored, b: Scored) -> bool {
        if self.max_first {
            a.score > b.score
        } else {
            a.score < b.score
        }
    }

    fn push(&mut self, item: Scored) {
        self.items.push(item);
        let mut child = self.items.len() - 1;
        while child > 0 {
            let parent = (child - 1) / 2;
            if !self.before(self.items[child], self.items[parent]) {
                break;
            }
            self.items.swap(child, parent);
            child = parent;
        }
    }

    fn pop(&mut self) -> Scored {
        let top = self.items[0];
        let last = self.items.pop().expect("a heap being popped is not empty");
        if !self.items.is_empty() {
            self.items[0] = last;
            let mut parent = 0;
            loop {
                let left = 2 * parent + 1;
                let right = left + 1;
                let mut first = parent;
                if left < self.items.len() && self.before(self.items[left], self.items[first]) {
                    first = left;
                }
                if right < self.items.len() && self.before(self.items[right], self.items[first]) {
                    first = right;
                }
                if first == parent {
                    break;
                }
                self.items.swap(parent, first);
                parent = first;
            }
        }
        top
    }
}

fn by_score_descending(a: &Scored, b: &Scored) -> Ordering {
    b.score.total_cmp(&a.score)
}

/// The graph. `m` links per node per layer (layer 0 keeps `2m`), `ef_construction` while inserting, `ef_search` while
/// querying (raised to `k` when `k` is larger). Removal marks a node deleted: it still routes searches but is never
/// returned; [`HnswIndex::compact`] rebuilds without them.
#[derive(Debug)]
pub struct HnswIndex {
    dimension: usize,
    m: usize,
    ef_construction: usize,
    pub ef_search: usize,
    seed: i64,
    random: KotlinRandom,
    level_factor: f64,
    vectors: Vec<Vec<f32>>,
    ids: Vec<String>,
    /// `links[node][layer]` = neighbour nodes.
    links: Vec<Vec<Vec<usize>>>,
    deleted: HashSet<usize>,
    node_by_id: HashMap<String, usize>,
    entry_point: Option<usize>,
    top_level: i64,
}

impl HnswIndex {
    /// Kotlin's defaults: `m` 16, `efConstruction` 200, `efSearch` 64, seed 42.
    pub fn new(dimension: usize) -> Self {
        Self::with_params(dimension, 16, 200, 64, 42)
    }

    pub fn with_params(
        dimension: usize,
        m: usize,
        ef_construction: usize,
        ef_search: usize,
        seed: i64,
    ) -> Self {
        assert!(m >= 2, "m must be at least 2");
        assert!(ef_construction >= m, "efConstruction must be at least m");
        assert!(ef_search >= 1);
        Self {
            dimension,
            m,
            ef_construction,
            ef_search,
            seed,
            random: KotlinRandom::new(seed),
            level_factor: 1.0 / (m as f64).ln(),
            vectors: Vec::new(),
            ids: Vec::new(),
            links: Vec::new(),
            deleted: HashSet::new(),
            node_by_id: HashMap::new(),
            entry_point: None,
            top_level: -1,
        }
    }

    pub fn size(&self) -> usize {
        self.node_by_id.len()
    }

    /// Nodes removed but still in the graph.
    pub fn deleted_count(&self) -> usize {
        self.deleted.len()
    }

    pub fn contains(&self, id: &str) -> bool {
        self.node_by_id.contains_key(id)
    }

    /// Rebuilds the graph from live vectors only, in insertion order, with the same seed.
    pub fn compact(&self) -> HnswIndex {
        let mut rebuilt = HnswIndex::with_params(
            self.dimension,
            self.m,
            self.ef_construction,
            self.ef_search,
            self.seed,
        );
        let mut live: Vec<(&String, usize)> =
            self.node_by_id.iter().map(|(k, v)| (k, *v)).collect();
        live.sort_by_key(|(_, node)| *node);
        for (id, node) in live {
            rebuilt.upsert(id, &self.vectors[node]);
        }
        rebuilt
    }

    fn capacity(&self, layer: usize) -> usize {
        if layer == 0 {
            2 * self.m
        } else {
            self.m
        }
    }

    fn links_at(&self, node: usize, layer: usize) -> &[usize] {
        if layer < self.links[node].len() {
            &self.links[node][layer]
        } else {
            &[]
        }
    }

    fn greedy_closest(&self, query: &[f32], start: usize, layer: usize) -> usize {
        let mut best = start;
        let mut best_score = dot(query, &self.vectors[start]);
        let mut improved = true;
        while improved {
            improved = false;
            for &neighbour in self.links_at(best, layer) {
                let score = dot(query, &self.vectors[neighbour]);
                if score > best_score {
                    best = neighbour;
                    best_score = score;
                    improved = true;
                }
            }
        }
        best
    }

    /// Beam search on one layer; up to `ef` nodes, most similar first.
    fn search_layer(
        &self,
        query: &[f32],
        entries: &[usize],
        ef: usize,
        layer: usize,
    ) -> Vec<Scored> {
        let mut visited: HashSet<usize> = HashSet::new();
        let mut frontier = ScoredHeap::new(true);
        let mut found = ScoredHeap::new(false);
        for &entry in entries {
            visited.insert(entry);
            let scored = Scored {
                node: entry,
                score: dot(query, &self.vectors[entry]),
            };
            frontier.push(scored);
            found.push(scored);
        }
        while !frontier.items.is_empty() {
            let nearest = frontier.pop();
            if found.items.len() >= ef && nearest.score < found.items[0].score {
                break;
            }
            for &neighbour in self.links_at(nearest.node, layer) {
                if !visited.insert(neighbour) {
                    continue;
                }
                let score = dot(query, &self.vectors[neighbour]);
                if found.items.len() < ef || score > found.items[0].score {
                    let scored = Scored {
                        node: neighbour,
                        score,
                    };
                    frontier.push(scored);
                    found.push(scored);
                    if found.items.len() > ef {
                        found.pop();
                    }
                }
            }
        }
        let mut drained = found.items;
        drained.sort_by(by_score_descending);
        drained
    }

    /// Keeps a candidate only if it is closer to the new node than to any neighbour already kept; fills up with the
    /// nearest leftovers.
    fn select_neighbours(&self, candidates: &[Scored], capacity: usize) -> Vec<Scored> {
        let mut kept: Vec<Scored> = Vec::with_capacity(capacity);
        let mut skipped: Vec<Scored> = Vec::new();
        for &candidate in candidates {
            if kept.len() >= capacity {
                break;
            }
            let diverse = kept.iter().all(|k| {
                dot(&self.vectors[candidate.node], &self.vectors[k.node]) < candidate.score
            });
            if diverse {
                kept.push(candidate);
            } else {
                skipped.push(candidate);
            }
        }
        for candidate in skipped {
            if kept.len() >= capacity {
                break;
            }
            kept.push(candidate);
        }
        kept
    }

    fn prune(&mut self, node: usize, layer: usize, capacity: usize) {
        let own = &self.vectors[node];
        let mut scored: Vec<Scored> = self.links[node][layer]
            .iter()
            .map(|&n| Scored {
                node: n,
                score: dot(own, &self.vectors[n]),
            })
            .collect();
        scored.sort_by(by_score_descending);
        let kept = self.select_neighbours(&scored, capacity);
        self.links[node][layer] = kept.into_iter().map(|s| s.node).collect();
    }
}

impl VectorIndex for HnswIndex {
    fn dimension(&self) -> usize {
        self.dimension
    }

    fn upsert(&mut self, id: &str, vector: &[f32]) {
        assert_eq!(
            vector.len(),
            self.dimension,
            "Expected a {}-dimension vector, got {}",
            self.dimension,
            vector.len()
        );
        if let Some(&old) = self.node_by_id.get(id) {
            self.deleted.insert(old);
        }
        let node = self.vectors.len();
        let unit = normalized(vector);
        let level = (-(1.0 - self.random.next_double()).ln() * self.level_factor).floor() as usize;
        self.vectors.push(unit.clone());
        self.ids.push(id.to_string());
        self.links.push(vec![Vec::new(); level + 1]);
        self.node_by_id.insert(id.to_string(), node);

        let Some(entry) = self.entry_point else {
            self.entry_point = Some(node);
            self.top_level = level as i64;
            return;
        };

        let mut current = entry;
        let mut layer = self.top_level;
        while layer > level as i64 {
            current = self.greedy_closest(&unit, current, layer as usize);
            layer -= 1;
        }
        let start = (level as i64).min(self.top_level);
        let mut layer = start;
        while layer >= 0 {
            let l = layer as usize;
            let candidates = self.search_layer(&unit, &[current], self.ef_construction, l);
            let capacity = self.capacity(l);
            let selected = self.select_neighbours(&candidates, capacity);
            self.links[node][l].extend(selected.iter().map(|s| s.node));
            for neighbour in &selected {
                self.links[neighbour.node][l].push(node);
                if self.links[neighbour.node][l].len() > capacity {
                    self.prune(neighbour.node, l, capacity);
                }
            }
            current = candidates[0].node;
            layer -= 1;
        }
        if level as i64 > self.top_level {
            self.top_level = level as i64;
            self.entry_point = Some(node);
        }
    }

    fn remove(&mut self, id: &str) -> bool {
        match self.node_by_id.remove(id) {
            Some(node) => {
                self.deleted.insert(node);
                true
            }
            None => false,
        }
    }

    fn search(&self, query: &[f32], k: usize, filter: &dyn Fn(&str) -> bool) -> Vec<VectorHit> {
        assert_eq!(query.len(), self.dimension);
        let Some(entry) = self.entry_point else {
            return Vec::new();
        };
        if k == 0 {
            return Vec::new();
        }
        let unit = normalized(query);
        let mut current = entry;
        let mut layer = self.top_level;
        while layer >= 1 {
            current = self.greedy_closest(&unit, current, layer as usize);
            layer -= 1;
        }
        let beam = self.ef_search.max(k);
        let mut top = super::vectors::TopK::new(k);
        for candidate in self.search_layer(&unit, &[current], beam, 0) {
            if self.deleted.contains(&candidate.node) {
                continue;
            }
            let id = &self.ids[candidate.node];
            if filter(id) {
                top.offer(id, candidate.score);
            }
        }
        top.result()
    }

    fn needs_compaction(&self, minimum: usize) -> bool {
        self.deleted.len() > minimum.max(self.size() / 4)
    }

    fn compacted(&self) -> Option<Box<dyn VectorIndex>> {
        Some(Box::new(self.compact()))
    }
}
