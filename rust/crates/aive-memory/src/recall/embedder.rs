//! `BuiltInTextEmbedder` (`vector/TextEmbedder.kt`): the always-available hashing embedder, transcribed.
//!
//! Text becomes a bag of weighted features hashed into signed buckets: words (camelCase, snake_case and paths
//! split) with sublinear term frequency, their light stems, adjacent word pairs, character trigrams of each word,
//! and, when a concept function is given, the first senses of each word. What has to match Kotlin bit for bit:
//!
//! * words, stems and trigrams are over `char`s (a trigram is three whole characters, never half a surrogate pair)
//!   and the hash is 64-bit FNV-1a over the UTF-8 bytes of the feature (version 3; version 2 hashed UTF-16 units);
//! * the order the distinct words are added in is first-seen order (single-precision addition is not associative, so the
//!   order is part of the value); it was `java.util.HashMap`'s bucket order, which no longer decides anything;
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

    /// 3: features hashed over UTF-8 bytes, trigrams and stems over characters (2: stem features added).
    pub fn version(&self) -> i32 {
        3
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
        let mut feature = String::new();
        for (word, count) in counts {
            let weight = 1f32 + ((count as f32) as f64).ln() as f32;
            let letters: Vec<char> = word.chars().collect();
            self.add(&mut vector, "w:", word, weight);
            self.add(
                &mut vector,
                "t:",
                &stem(&letters).iter().collect::<String>(),
                STEM_WEIGHT * weight,
            );
            // Trigrams of "^word$", each three whole characters.
            let padded: Vec<char> = std::iter::once('^')
                .chain(letters.iter().copied())
                .chain(std::iter::once('$'))
                .collect();
            let trigram_count = padded.len() - 2;
            let trigram_weight = TRIGRAM_WEIGHT * weight / (trigram_count.max(1) as f32);
            for window in padded.windows(3) {
                feature.clear();
                feature.extend(window);
                self.add(&mut vector, "c:", &feature, trigram_weight);
            }
            if let Some(concepts_of) = &self.concepts_of {
                for (rank, concept) in concepts_of(word).iter().take(MAX_SENSES).enumerate() {
                    self.add(
                        &mut vector,
                        "s:",
                        &concept.to_string(),
                        CONCEPT_WEIGHT * weight / ((rank + 1) as f32),
                    );
                }
            }
        }
        for pair in words.windows(2) {
            feature.clear();
            feature.push_str(&pair[0]);
            feature.push(' ');
            feature.push_str(&pair[1]);
            self.add(&mut vector, "b:", &feature, BIGRAM_WEIGHT);
        }
        normalized(&vector)
    }

    fn add(&self, vector: &mut [f32], prefix: &str, body: &str, weight: f32) {
        let hash = fnv1a64(prefix, body);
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

/// 64-bit FNV-1a over the UTF-8 bytes of `prefix` then `body` (the feature `prefix + body`, without building it).
pub fn fnv1a64(prefix: &str, body: &str) -> u64 {
    let mut hash: u64 = 0xcbf2_9ce4_8422_2325;
    for &byte in prefix.as_bytes().iter().chain(body.as_bytes()) {
        hash ^= byte as u64;
        hash = hash.wrapping_mul(0x0000_0100_0000_01b3);
    }
    hash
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
        .filter(|w| w.chars().nth(1).is_some() && !STOP_WORDS.contains(&w.as_str()))
        .collect()
}

/// Strips common English inflections, keeping at least three letters, then a silent final "e" and a doubled final
/// consonant. Lengths count characters.
pub fn stem(word: &[char]) -> Vec<char> {
    let ends = |suffix: &str| word.ends_with(&suffix.chars().collect::<Vec<_>>());
    let cut = |suffix: &str, replacement: &str| -> Option<Vec<char>> {
        let n = suffix.chars().count();
        if ends(suffix) && word.len() >= n + 3 {
            let mut out = word[..word.len() - n].to_vec();
            out.extend(replacement.chars());
            Some(out)
        } else {
            None
        }
    };
    let stripped = cut("ies", "y")
        .or_else(|| cut("ing", ""))
        .or_else(|| cut("ed", ""))
        .or_else(|| {
            cut("es", "").filter(|_| ends("ses") || ends("xes") || ends("ches") || ends("shes"))
        })
        .or_else(|| if ends("ss") { None } else { cut("s", "") })
        .unwrap_or_else(|| word.to_vec());
    let mut stem = stripped;
    if stem.len() > 3 && stem[stem.len() - 1] == 'e' {
        stem.pop();
    }
    if stem.len() > 3 && stem[stem.len() - 1] == stem[stem.len() - 2] {
        let last = stem[stem.len() - 1];
        if !"aeiouls".contains(last) {
            stem.pop();
        }
    }
    stem
}

#[cfg(test)]
mod tests {
    use super::*;

    fn stem_str(w: &str) -> String {
        stem(&w.chars().collect::<Vec<_>>()).iter().collect()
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

    #[test]
    fn hashing_is_utf8_and_trigrams_are_whole_characters() {
        // FNV-1a/64 over bytes, split between prefix and body without changing the value.
        assert_eq!(fnv1a64("w:", "a"), fnv1a64("w:a", ""));
        assert_eq!(fnv1a64("", ""), 0xcbf2_9ce4_8422_2325);
        assert_eq!(fnv1a64("", "a"), 0xaf63_dc4c_8601_ec8c);
        let embedder = BuiltInTextEmbedder::new(64);
        let v = embedder.embed_one("\u{1F600}\u{1F601}\u{1F602} word");
        assert!(v.iter().any(|x| *x != 0.0));
        assert_eq!(embedder.version(), 3);
        // A lone supplementary letter is one character (it was two UTF-16 units, so it used to pass the length rule).
        assert_eq!(
            tokens("\u{10400}x \u{10400}"),
            vec!["\u{10428}x".to_string()]
        );
    }
}
