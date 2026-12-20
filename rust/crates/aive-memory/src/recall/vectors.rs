//! The similarity indexes of `vector/` that recall uses. Vectors are L2-normalized on insert, so
//! cosine similarity is a dot product, summed in single precision in index order, as Kotlin does.
//!
//! * [`FlatIndex`]: exact; every query scores every vector. Used up to [`HNSW_THRESHOLD`] memories.
//! * [`QuantizedIndex`]: int8 codes, a linear scan of bytes, without the float copy
//!   (`QuantizedVectorIndex(keepFloats = false)`); up to [`QUANTIZED_LIMIT`].
//! * [`BinaryIndex`]: one sign bit per dimension and Hamming distance, shortlist only
//!   (`BinaryVectorIndex(keepFloats = false)`); the caller re-scores the shortlist exactly from the vectors the
//!   bank saved ([`rescore_exact`]). Past [`QUANTIZED_LIMIT`].
//!
//! Kotlin's seeded HNSW graph (used past the limit only when the bank saves no vectors) is
//! [`super::hnsw::HnswIndex`].

use crate::bank::codec::normalized;
use std::collections::HashMap;

/// Above this many active memories Kotlin leaves the exact index.
pub const HNSW_THRESHOLD: usize = 5_000;
/// Memories up to which recall holds int8 codes; beyond it, sign bits and an exact re-score.
pub const QUANTIZED_LIMIT: usize = 250_000;
/// How many sign-bit candidates are fetched and re-scored for each hit wanted.
pub const BINARY_RERANK_FACTOR: usize = 10;

/// A scored id.
#[derive(Clone, Debug, PartialEq)]
pub struct VectorHit {
    pub id: String,
    pub score: f32,
}

/// Single-precision dot product, summed in order.
pub fn dot(a: &[f32], b: &[f32]) -> f32 {
    let mut sum = 0f32;
    for i in 0..a.len() {
        sum += a[i] * b[i];
    }
    sum
}

/// Keeps the `k` best hits seen so far; ties keep the earlier id.
#[derive(Debug)]
pub struct TopK {
    k: usize,
    hits: Vec<VectorHit>,
}

impl TopK {
    pub fn new(k: usize) -> Self {
        Self {
            k,
            hits: Vec::with_capacity(k + 1),
        }
    }

    pub fn offer(&mut self, id: &str, score: f32) {
        if self.hits.len() == self.k
            && score <= self.hits.last().map_or(f32::NEG_INFINITY, |h| h.score)
        {
            return;
        }
        let mut index = self.hits.len();
        while index > 0 && self.hits[index - 1].score < score {
            index -= 1;
        }
        self.hits.insert(
            index,
            VectorHit {
                id: id.to_string(),
                score,
            },
        );
        if self.hits.len() > self.k {
            self.hits.pop();
        }
    }

    pub fn result(self) -> Vec<VectorHit> {
        self.hits
    }
}

/// What recall needs of an index.
pub trait VectorIndex: Send {
    fn dimension(&self) -> usize;
    fn upsert(&mut self, id: &str, vector: &[f32]);
    fn remove(&mut self, id: &str) -> bool;
    /// The `k` most similar stored vectors, best first.
    fn search(&self, query: &[f32], k: usize, filter: &dyn Fn(&str) -> bool) -> Vec<VectorHit>;
    /// For a sign-bit index: the ids nearest the query's bits, nearest first (the cheap first cut). Others have none.
    fn shortlist(
        &self,
        _query: &[f32],
        _n: usize,
        _filter: &dyn Fn(&str) -> bool,
    ) -> Option<Vec<String>> {
        None
    }
    /// For a graph index: whether the dropped nodes have piled up past `max(minimum, size / 4)`. Others never.
    fn needs_compaction(&self, _minimum: usize) -> bool {
        false
    }
    /// For a graph index: a rebuild without its dropped nodes.
    fn compacted(&self) -> Option<Box<dyn VectorIndex>> {
        None
    }
}

/// Exact cosine search over float vectors, in insertion order.
#[derive(Debug)]
pub struct FlatIndex {
    dimension: usize,
    order: Vec<String>,
    vectors: HashMap<String, Vec<f32>>,
}

impl FlatIndex {
    pub fn new(dimension: usize) -> Self {
        Self {
            dimension,
            order: Vec::new(),
            vectors: HashMap::new(),
        }
    }
}

impl VectorIndex for FlatIndex {
    fn dimension(&self) -> usize {
        self.dimension
    }

    fn upsert(&mut self, id: &str, vector: &[f32]) {
        assert_eq!(
            vector.len(),
            self.dimension,
            "Expected a {}-dimension vector",
            self.dimension
        );
        if self
            .vectors
            .insert(id.to_string(), normalized(vector))
            .is_none()
        {
            self.order.push(id.to_string());
        }
    }

    fn remove(&mut self, id: &str) -> bool {
        let had = self.vectors.remove(id).is_some();
        if had {
            self.order.retain(|o| o != id);
        }
        had
    }

    fn search(&self, query: &[f32], k: usize, filter: &dyn Fn(&str) -> bool) -> Vec<VectorHit> {
        if k == 0 {
            return Vec::new();
        }
        let unit = normalized(query);
        let mut top = TopK::new(k);
        for id in &self.order {
            if filter(id) {
                top.offer(id, dot(&unit, &self.vectors[id]));
            }
        }
        top.result()
    }
}

#[derive(Debug)]
struct Quantized {
    bytes: Vec<i8>,
    step: f32,
}

/// Kotlin's `Float.roundToInt()`: half up.
fn round_half_up(v: f32) -> i32 {
    (v + 0.5).floor() as i32
}

fn quantize(vector: &[f32]) -> Quantized {
    let mut largest = 0f32;
    for v in vector {
        largest = largest.max(v.abs());
    }
    if largest == 0.0 {
        return Quantized {
            bytes: vec![0; vector.len()],
            step: 0.0,
        };
    }
    let step = largest / 127.0;
    Quantized {
        bytes: vector
            .iter()
            .map(|v| round_half_up(v / step) as i8)
            .collect(),
        step,
    }
}

/// int8 scalar quantization, 4× smaller; scores are the codes' dot product times both steps.
#[derive(Debug)]
pub struct QuantizedIndex {
    dimension: usize,
    order: Vec<String>,
    codes: HashMap<String, Quantized>,
}

impl QuantizedIndex {
    pub fn new(dimension: usize) -> Self {
        Self {
            dimension,
            order: Vec::new(),
            codes: HashMap::new(),
        }
    }
}

impl VectorIndex for QuantizedIndex {
    fn dimension(&self) -> usize {
        self.dimension
    }

    fn upsert(&mut self, id: &str, vector: &[f32]) {
        assert_eq!(vector.len(), self.dimension);
        if self
            .codes
            .insert(id.to_string(), quantize(&normalized(vector)))
            .is_none()
        {
            self.order.push(id.to_string());
        }
    }

    fn remove(&mut self, id: &str) -> bool {
        let had = self.codes.remove(id).is_some();
        if had {
            self.order.retain(|o| o != id);
        }
        had
    }

    fn search(&self, query: &[f32], k: usize, filter: &dyn Fn(&str) -> bool) -> Vec<VectorHit> {
        if k == 0 {
            return Vec::new();
        }
        let q = quantize(&normalized(query));
        let mut top = TopK::new(k);
        for id in &self.order {
            if !filter(id) {
                continue;
            }
            let code = &self.codes[id];
            let mut sum: i32 = 0;
            for i in 0..q.bytes.len() {
                sum += q.bytes[i] as i32 * code.bytes[i] as i32;
            }
            top.offer(id, sum as f32 * q.step * code.step);
        }
        top.result()
    }
}

/// One sign bit per dimension, compared by Hamming distance: a first cut only.
#[derive(Debug)]
pub struct BinaryIndex {
    dimension: usize,
    words: usize,
    order: Vec<String>,
    codes: HashMap<String, Vec<u64>>,
}

impl BinaryIndex {
    pub fn new(dimension: usize) -> Self {
        Self {
            dimension,
            words: dimension.div_ceil(64),
            order: Vec::new(),
            codes: HashMap::new(),
        }
    }

    fn sign_bits(&self, unit: &[f32]) -> Vec<u64> {
        let mut bits = vec![0u64; self.words];
        for (i, v) in unit.iter().enumerate() {
            if *v > 0.0 {
                bits[i / 64] |= 1u64 << (i % 64);
            }
        }
        bits
    }

    fn scored(&self, query: &[f32], n: usize, filter: &dyn Fn(&str) -> bool) -> Vec<VectorHit> {
        if n == 0 {
            return Vec::new();
        }
        let q = self.sign_bits(&normalized(query));
        let mut top = TopK::new(n);
        for id in &self.order {
            if !filter(id) {
                continue;
            }
            let code = &self.codes[id];
            let differing: u32 = (0..self.words).map(|w| (q[w] ^ code[w]).count_ones()).sum();
            top.offer(id, 1.0 - 2.0 * differing as f32 / self.dimension as f32);
        }
        top.result()
    }
}

impl VectorIndex for BinaryIndex {
    fn dimension(&self) -> usize {
        self.dimension
    }

    fn upsert(&mut self, id: &str, vector: &[f32]) {
        assert_eq!(vector.len(), self.dimension);
        let bits = self.sign_bits(&normalized(vector));
        if self.codes.insert(id.to_string(), bits).is_none() {
            self.order.push(id.to_string());
        }
    }

    fn remove(&mut self, id: &str) -> bool {
        let had = self.codes.remove(id).is_some();
        if had {
            self.order.retain(|o| o != id);
        }
        had
    }

    /// Without kept floats a sign-bit search is its own approximate scores.
    fn search(&self, query: &[f32], k: usize, filter: &dyn Fn(&str) -> bool) -> Vec<VectorHit> {
        self.scored(query, k, filter)
    }

    fn shortlist(
        &self,
        query: &[f32],
        n: usize,
        filter: &dyn Fn(&str) -> bool,
    ) -> Option<Vec<String>> {
        Some(
            self.scored(query, n, filter)
                .into_iter()
                .map(|h| h.id)
                .collect(),
        )
    }
}

/// A new index sized for `expected` memories: exact up to [`HNSW_THRESHOLD`], int8 codes up to
/// [`QUANTIZED_LIMIT`], sign bits beyond it when the bank saves its vectors (`has_saved_vectors`), else exact.
pub fn new_index(
    dimension: usize,
    expected: usize,
    has_saved_vectors: bool,
) -> Box<dyn VectorIndex> {
    if expected <= HNSW_THRESHOLD {
        Box::new(FlatIndex::new(dimension))
    } else if expected <= QUANTIZED_LIMIT {
        Box::new(QuantizedIndex::new(dimension))
    } else if has_saved_vectors {
        Box::new(BinaryIndex::new(dimension))
    } else {
        Box::new(super::hnsw::HnswIndex::new(dimension))
    }
}

/// Dropped memories an HNSW index keeps before it is compacted (and a quarter of its size, whichever is more).
pub const HNSW_COMPACT_MINIMUM: usize = 1_000;

/// Re-scores a sign-bit shortlist by exact cosine from the saved vectors: a candidate whose vector
/// cannot be fetched is dropped. Best first, `k` kept (a stable sort: ties keep shortlist order).
pub fn rescore_exact(
    query: &[f32],
    shortlist: &[String],
    exact: &HashMap<String, Vec<f32>>,
    k: usize,
) -> Vec<VectorHit> {
    let unit = normalized(query);
    let mut hits: Vec<VectorHit> = shortlist
        .iter()
        .filter_map(|id| {
            let v = exact.get(id)?;
            if v.len() != unit.len() {
                return None;
            }
            let v = normalized(v);
            let mut dot = 0f32;
            for i in 0..unit.len() {
                dot += unit[i] * v[i];
            }
            Some(VectorHit {
                id: id.clone(),
                score: dot,
            })
        })
        .collect();
    hits.sort_by(|a, b| {
        b.score
            .partial_cmp(&a.score)
            .unwrap_or(std::cmp::Ordering::Equal)
    });
    hits.truncate(k);
    hits
}

/// A text embedder: the vector space it writes into is `space()` (`id@version/dimension`); vectors
/// of different spaces never mix. The built-in hashing embedder and MiniLM are separate slices.
pub trait TextEmbedder: Send + Sync {
    fn space(&self) -> String;
    fn dimension(&self) -> usize;
    fn embed(&self, texts: &[String]) -> Vec<Vec<f32>>;
}

#[cfg(test)]
mod tests {
    use super::*;

    fn unit_square() -> Vec<(&'static str, Vec<f32>)> {
        vec![
            ("a", vec![1.0, 0.0, 0.0, 0.0]),
            ("b", vec![0.9, 0.1, 0.0, 0.0]),
            ("c", vec![0.0, 1.0, 0.0, 0.0]),
            ("d", vec![-1.0, 0.0, 0.0, 0.0]),
        ]
    }

    #[test]
    fn flat_is_exact_and_ties_keep_the_earlier_id() {
        let mut f = FlatIndex::new(4);
        for (id, v) in unit_square() {
            f.upsert(id, &v);
        }
        f.upsert("a2", &[1.0, 0.0, 0.0, 0.0]);
        let hits = f.search(&[1.0, 0.0, 0.0, 0.0], 3, &|_| true);
        assert_eq!(
            hits.iter().map(|h| h.id.as_str()).collect::<Vec<_>>(),
            vec!["a", "a2", "b"]
        );
        assert!((hits[0].score - 1.0).abs() < 1e-6);
        assert!(f
            .search(&[1.0, 0.0, 0.0, 0.0], 4, &|id| id != "a")
            .iter()
            .all(|h| h.id != "a"));
        assert!(f.remove("a") && !f.remove("a"));
    }

    #[test]
    fn quantized_and_binary_find_the_same_nearest_and_binary_rescored_is_exact() {
        let mut q = QuantizedIndex::new(4);
        let mut b = BinaryIndex::new(4);
        let mut exact = HashMap::new();
        for (id, v) in unit_square() {
            q.upsert(id, &v);
            b.upsert(id, &v);
            exact.insert(id.to_string(), v);
        }
        let query = [1.0, 0.05, 0.0, 0.0];
        assert_eq!(q.search(&query, 2, &|_| true)[0].id, "a");
        let shortlist = b
            .shortlist(&query, 4 * BINARY_RERANK_FACTOR, &|_| true)
            .unwrap();
        let hits = rescore_exact(&query, &shortlist, &exact, 2);
        let flat = {
            let mut f = FlatIndex::new(4);
            for (id, v) in unit_square() {
                f.upsert(id, &v);
            }
            f.search(&query, 2, &|_| true)
        };
        assert_eq!(
            hits, flat,
            "the exact re-score of a shortlist equals the exact search"
        );
        // A candidate without a fetched vector is dropped.
        exact.remove("a");
        assert!(rescore_exact(&query, &shortlist, &exact, 4)
            .iter()
            .all(|h| h.id != "a"));
    }

    #[test]
    fn the_index_kind_follows_the_size() {
        assert!(new_index(4, 10, true)
            .shortlist(&[1.0, 0.0, 0.0, 0.0], 1, &|_| true)
            .is_none());
        assert!(new_index(4, QUANTIZED_LIMIT + 1, true)
            .shortlist(&[1.0, 0.0, 0.0, 0.0], 1, &|_| true)
            .is_some());
        let graph = new_index(4, QUANTIZED_LIMIT + 1, false);
        assert!(graph
            .shortlist(&[1.0, 0.0, 0.0, 0.0], 1, &|_| true)
            .is_none());
        assert!(!graph.needs_compaction(HNSW_COMPACT_MINIMUM) && graph.compacted().is_some());
    }
}
