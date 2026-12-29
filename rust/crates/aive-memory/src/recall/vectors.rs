//! Similarity over vectors a caller holds. Vectors are L2-normalized on insert, so cosine similarity is a dot product, summed in single precision in
//! index order. Recall holds none: it scores the vectors a bank saved as it reads them ([`crate::bank::codec::cosine`]).
//!
//! * [`BinaryIndex`]: one sign bit per dimension and Hamming distance, a first cut; the caller re-scores it exactly from the vectors the bank
//!   saved ([`rescore_exact`]).

use crate::bank::codec::normalized;
use std::collections::HashMap;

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

    pub fn dimension(&self) -> usize {
        self.dimension
    }

    pub fn upsert(&mut self, id: &str, vector: &[f32]) {
        assert_eq!(vector.len(), self.dimension);
        let bits = self.sign_bits(&normalized(vector));
        if self.codes.insert(id.to_string(), bits).is_none() {
            self.order.push(id.to_string());
        }
    }

    /// The `n` ids nearest the query's bits that pass `filter`, nearest first.
    pub fn shortlist(&self, query: &[f32], n: usize, filter: &dyn Fn(&str) -> bool) -> Vec<String> {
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
        top.result().into_iter().map(|h| h.id).collect()
    }
}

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
    /// Whether it can make a memory's vector. One that only knows the question's cannot: memories are matched by what the banks saved.
    fn embeds_memories(&self) -> bool {
        true
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_shortlist_scored_again_is_exact() {
        let mut index = BinaryIndex::new(4);
        let mut exact = HashMap::new();
        for (id, v) in [
            ("a", vec![1.0, 0.0, 0.0, 0.0]),
            ("b", vec![0.9, 0.1, 0.0, 0.0]),
            ("c", vec![0.0, 1.0, 0.0, 0.0]),
            ("d", vec![-1.0, 0.0, 0.0, 0.0]),
        ] {
            index.upsert(id, &v);
            exact.insert(id.to_string(), v);
        }
        let query = [1.0, 0.05, 0.0, 0.0];
        let near = index.shortlist(&query, 4 * BINARY_RERANK_FACTOR, &|_| true);
        let hits = rescore_exact(&query, &near, &exact, 2);
        assert_eq!([&*hits[0].id, &*hits[1].id], ["a", "b"]);
        let unit = normalized(&query);
        assert!((hits[0].score - dot(&unit, &exact["a"])).abs() < 1e-6);
        // One without its vector is dropped, and one that is not wanted was never listed.
        exact.remove("a");
        assert!(rescore_exact(&query, &near, &exact, 4)
            .iter()
            .all(|h| h.id != "a"));
        let without = index.shortlist(&query, 4, &|id| id != "a");
        assert!(without.iter().all(|id| id != "a"));
    }
}
