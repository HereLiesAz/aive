//! `BuiltInTextEmbedder` (`vector/TextEmbedder.kt`): the always-available hashing embedder, transcribed.
//!
//! Text becomes a bag of weighted features hashed into signed buckets: words (camelCase, snake_case and paths
//! split) with sublinear term frequency, their light stems, adjacent word pairs, character trigrams of each word,
//! and, when a concept function is given, the first senses of each word. What has to match Kotlin bit for bit:
//!
//! * words, stems, trigrams and the hash are over UTF-16 code units (a trigram may split a surrogate pair, and the
//!   hash reads the halves), so features are built as `u16` strings;
//! * the order the distinct words are added in is `java.util.HashMap`'s iteration order, because single-precision
//!   addition is not associative: buckets by `(h ^ h >>> 16) & (capacity - 1)` with the capacity doubling from 16
//!   whenever the map grows past three quarters of it, and first-insertion order inside a bucket (a bucket past eight
//!   colliding words is a tree in Java; that is not emulated);
//! * every `Float` operation is single precision, in Kotlin's order.

use super::vectors::TextEmbedder;
use crate::bank::codec::normalized;
use fancy_regex::Regex;
use std::collections::HashMap;
use std::sync::OnceLock;

const TRIGRAM_WEIGHT: f32 = 0.6;
const CONCEPT_WEIGHT: f32 = 0.8;
const BIGRAM_WEIGHT: f32 = 0.4;
const STEM_WEIGHT: f32 = 0.8;
const MAX_SENSES: usize = 2;

const STOP_WORDS: [&str; 35] = [
    "a", "an", "and", "are", "as", "at", "be", "but", "by", "for", "from", "has", "have", "if",
    "in", "into", "is", "it", "its", "of", "on", "or", "so", "that", "the", "their", "then",
    "there", "these", "this", "to", "was", "were", "will", "with",
];

type Concepts = Box<dyn Fn(&str) -> Vec<i32> + Send + Sync>;

impl std::fmt::Debug for BuiltInTextEmbedder {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("BuiltInTextEmbedder")
            .field("dimension", &self.dimension)
            .field("concepts", &self.concepts_of.is_some())
            .finish()
    }
}

pub struct BuiltInTextEmbedder {
    dimension: usize,
    concepts_of: Option<Concepts>,
}

impl BuiltInTextEmbedder {
    /// Kotlin's default dimension is 384.
    pub fn new(dimension: usize) -> Self {
        assert!(dimension >= 32, "dimension must be at least 32");
        Self {
            dimension,
            concepts_of: None,
        }
    }

    /// With WordNet-style concepts per word: the embedder is then `builtin-hash-wordnet`.
    pub fn with_concepts(
        dimension: usize,
        concepts_of: impl Fn(&str) -> Vec<i32> + Send + Sync + 'static,
    ) -> Self {
        assert!(dimension >= 32, "dimension must be at least 32");
        Self {
            dimension,
            concepts_of: Some(Box::new(concepts_of)),
        }
    }

    pub fn id(&self) -> &'static str {
        if self.concepts_of.is_none() {
            "builtin-hash"
        } else {
            "builtin-hash-wordnet"
        }
    }

    /// 2: stem features added.
    pub fn version(&self) -> i32 {
        2
    }

    pub fn embed_one(&self, text: &str) -> Vec<f32> {
        let words = tokens(text);
        let mut vector = vec![0f32; self.dimension];
        if words.is_empty() {
            return vector;
        }
        let mut counts: Vec<(&String, i32)> = Vec::new();
        let mut at: HashMap<&String, usize> = HashMap::new();
        for word in &words {
            match at.get(word) {
                Some(&i) => counts[i].1 += 1,
                None => {
                    at.insert(word, counts.len());
                    counts.push((word, 1));
                }
            }
        }
        for (word, count) in java_hash_map_order(counts) {
            let weight = 1f32 + ((count as f32) as f64).ln() as f32;
            let units: Vec<u16> = word.encode_utf16().collect();
            self.add(&mut vector, &feature("w:", &units), weight);
            self.add(
                &mut vector,
                &feature("t:", &stem(&units)),
                STEM_WEIGHT * weight,
            );
            let mut padded = vec![b'^' as u16];
            padded.extend(&units);
            padded.push(b'$' as u16);
            let trigrams: Vec<&[u16]> = (0..=padded.len() - 3).map(|i| &padded[i..i + 3]).collect();
            let trigram_weight = TRIGRAM_WEIGHT * weight / (trigrams.len().max(1) as f32);
            for trigram in trigrams {
                self.add(&mut vector, &feature("c:", trigram), trigram_weight);
            }
            if let Some(concepts_of) = &self.concepts_of {
                for (rank, concept) in concepts_of(word).iter().take(MAX_SENSES).enumerate() {
                    let units: Vec<u16> = concept.to_string().encode_utf16().collect();
                    self.add(
                        &mut vector,
                        &feature("s:", &units),
                        CONCEPT_WEIGHT * weight / ((rank + 1) as f32),
                    );
                }
            }
        }
        for i in 0..words.len() - 1 {
            let pair = format!("{} {}", words[i], words[i + 1]);
            let units: Vec<u16> = pair.encode_utf16().collect();
            self.add(&mut vector, &feature("b:", &units), BIGRAM_WEIGHT);
        }
        normalized(&vector)
    }

    fn add(&self, vector: &mut [f32], feature: &[u16], weight: f32) {
        let hash = fnv1a64(feature);
        let bucket = ((hash >> 1) % self.dimension as u64) as usize;
        vector[bucket] += if hash & 1 == 0 { weight } else { -weight };
    }
}

impl TextEmbedder for BuiltInTextEmbedder {
    fn space(&self) -> String {
        format!("{}@{}/{}", self.id(), self.version(), self.dimension)
    }

    fn dimension(&self) -> usize {
        self.dimension
    }

    fn embed(&self, texts: &[String]) -> Vec<Vec<f32>> {
        texts.iter().map(|t| self.embed_one(t)).collect()
    }
}

fn feature(prefix: &str, units: &[u16]) -> Vec<u16> {
    let mut f: Vec<u16> = prefix.encode_utf16().collect();
    f.extend(units);
    f
}

/// 64-bit FNV-1a over UTF-16 code units.
pub fn fnv1a64(units: &[u16]) -> u64 {
    let mut hash: u64 = (-3750763034362895579i64) as u64;
    for &unit in units {
        hash ^= unit as u64;
        hash = hash.wrapping_mul(1099511628211);
    }
    hash
}

/// The entries (given in first-insertion order) in the order a `java.util.HashMap` of `String` keys iterates them.
fn java_hash_map_order(entries: Vec<(&String, i32)>) -> Vec<(&String, i32)> {
    let mut capacity = 16usize;
    while entries.len() > capacity * 3 / 4 {
        capacity *= 2;
    }
    let mut keyed: Vec<(usize, usize, (&String, i32))> = entries
        .into_iter()
        .enumerate()
        .map(|(order, e)| {
            let h = java_hash(e.0);
            let spread = h ^ (h >> 16);
            ((spread as usize) & (capacity - 1), order, e)
        })
        .collect();
    keyed.sort_by_key(|k| (k.0, k.1));
    keyed.into_iter().map(|k| k.2).collect()
}

/// `String.hashCode()` as an unsigned 32-bit.
fn java_hash(s: &str) -> u32 {
    let mut h: u32 = 0;
    for unit in s.encode_utf16() {
        h = h.wrapping_mul(31).wrapping_add(unit as u32);
    }
    h
}

fn camel_one() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new("([a-z0-9])([A-Z])").expect("a valid pattern"))
}

fn camel_two() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new("([A-Z]+)([A-Z][a-z])").expect("a valid pattern"))
}

fn word_run() -> &'static Regex {
    static R: OnceLock<Regex> = OnceLock::new();
    R.get_or_init(|| Regex::new("[\\p{L}\\p{N}]+").expect("a valid pattern"))
}

/// Lowercase words, splitting camelCase, snake_case, kebab-case and paths; stop words and one-unit words dropped.
pub fn tokens(text: &str) -> Vec<String> {
    let first = camel_one().replace_all(text, "$1 $2");
    let spaced = camel_two().replace_all(first.as_ref(), "$1 $2");
    word_run()
        .find_iter(spaced.as_ref())
        .filter_map(|m| m.ok())
        .map(|m| m.as_str().to_lowercase())
        .filter(|w| w.encode_utf16().count() > 1 && !STOP_WORDS.contains(&w.as_str()))
        .collect()
}

fn ends_with(word: &[u16], suffix: &str) -> bool {
    let s: Vec<u16> = suffix.encode_utf16().collect();
    word.ends_with(&s)
}

/// Strips common English inflections, keeping at least three letters, then a silent final "e" and a doubled final
/// consonant.
pub fn stem(word: &[u16]) -> Vec<u16> {
    let cut = |suffix: &str, replacement: &str| -> Option<Vec<u16>> {
        let n = suffix.encode_utf16().count();
        if ends_with(word, suffix) && word.len() >= n + 3 {
            let mut out = word[..word.len() - n].to_vec();
            out.extend(replacement.encode_utf16());
            Some(out)
        } else {
            None
        }
    };
    let stripped = cut("ies", "y")
        .or_else(|| cut("ing", ""))
        .or_else(|| cut("ed", ""))
        .or_else(|| {
            cut("es", "").filter(|_| {
                ends_with(word, "ses")
                    || ends_with(word, "xes")
                    || ends_with(word, "ches")
                    || ends_with(word, "shes")
            })
        })
        .or_else(|| {
            if ends_with(word, "ss") {
                None
            } else {
                cut("s", "")
            }
        })
        .unwrap_or_else(|| word.to_vec());
    let mut stem = stripped;
    if stem.len() > 3 && stem[stem.len() - 1] == b'e' as u16 {
        stem.pop();
    }
    if stem.len() > 3 && stem[stem.len() - 1] == stem[stem.len() - 2] {
        let last = stem[stem.len() - 1];
        if !"aeiouls".encode_utf16().any(|c| c == last) {
            stem.pop();
        }
    }
    stem
}

#[cfg(test)]
mod tests {
    use super::*;

    fn stem_str(w: &str) -> String {
        String::from_utf16(&stem(&w.encode_utf16().collect::<Vec<_>>())).unwrap()
    }

    #[test]
    fn identifiers_split_and_inflections_meet() {
        assert_eq!(
            tokens("SQLWorkflowPersistence store_path"),
            vec!["sql", "workflow", "persistence", "store", "path"]
        );
        for (base, inflected) in [
            ("run", "running"),
            ("make", "making"),
            ("case", "cases"),
            ("stop", "stopped"),
            ("retry", "retrying"),
            ("query", "queries"),
        ] {
            assert_eq!(stem_str(base), stem_str(inflected), "{base}/{inflected}");
        }
        assert!(BuiltInTextEmbedder::new(256)
            .embed_one("the and of")
            .iter()
            .all(|v| *v == 0.0));
    }
}
