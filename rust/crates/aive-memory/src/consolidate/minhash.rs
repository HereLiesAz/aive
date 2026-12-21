//! `MemoryMinHash` (`MemorySynthesis.kt`): MinHash signatures with LSH banding (Broder 1997; Leskovec et al., ch. 3) to find text pairs worth
//! comparing without comparing every pair. Character 5-gram shingles (whole characters, hashed over UTF-8), 60 hash functions as 20 bands of 3 rows. The hashes are FNV-1a and
//! SplitMix64 over 64-bit integers, so every platform picks the same pairs.

use std::collections::{BTreeSet, HashMap, HashSet};

use fancy_regex::Regex;
use std::sync::LazyLock;

use super::kt::trim;

/// Neighbourhoods up to this many texts compare every pair.
pub const ALL_PAIRS_UP_TO: usize = 48;
const BANDS: usize = 20;
const ROWS: usize = 3;
const PRIME: i64 = 1_000_003;

static WHITESPACE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"[ \t\n\x0B\f\r]+").expect("the whitespace pattern compiles"));

/// `candidates`: for each text id, the ids that share a band with it. `texts` is in the caller's order (the Kotlin map's).
pub fn candidates(texts: &[(String, String)]) -> HashMap<String, BTreeSet<String>> {
    let mut buckets: HashMap<i64, Vec<&str>> = HashMap::new();
    for (id, text) in texts {
        let signature = signature(&shingles(text));
        for band in 0..BANDS {
            let mut key = (band as i64).wrapping_mul(PRIME);
            for row in 0..ROWS {
                key = mix(key ^ signature[band * ROWS + row]);
            }
            buckets.entry(key).or_default().push(id);
        }
    }
    let mut out: HashMap<String, BTreeSet<String>> = HashMap::new();
    for members in buckets.values().filter(|m| m.len() > 1) {
        for id in members {
            out.entry(id.to_string()).or_default().extend(
                members
                    .iter()
                    .filter(|other| *other != id)
                    .map(|s| s.to_string()),
            );
        }
    }
    out
}

fn shingles(text: &str) -> HashSet<i64> {
    let lower = text.to_lowercase();
    let normalized = trim(&WHITESPACE.replace_all(&lower, " "));
    // Character 5-grams, each a window of five whole characters hashed over its UTF-8 bytes.
    let starts: Vec<usize> = normalized
        .char_indices()
        .map(|(at, _)| at)
        .chain(std::iter::once(normalized.len()))
        .collect();
    let chars = starts.len() - 1;
    if chars < 5 {
        return HashSet::from([fnv(normalized.as_bytes())]);
    }
    (0..=chars - 5)
        .map(|i| fnv(&normalized.as_bytes()[starts[i]..starts[i + 5]]))
        .collect()
}

fn signature(shingles: &HashSet<i64>) -> Vec<i64> {
    (0..BANDS * ROWS)
        .map(|i| {
            let seed = mix(i as i64 + 1);
            shingles
                .iter()
                .map(|&s| mix(s ^ seed))
                .min()
                .expect("a text has at least one shingle")
        })
        .collect()
}

/// 64-bit FNV-1a over UTF-8 bytes.
fn fnv(value: &[u8]) -> i64 {
    let mut hash: u64 = 0xcbf2_9ce4_8422_2325;
    for &byte in value {
        hash ^= byte as u64;
        hash = hash.wrapping_mul(0x0000_0100_0000_01b3);
    }
    hash as i64
}

/// The SplitMix64 finalizer.
fn mix(value: i64) -> i64 {
    let mut z = value.wrapping_add(0x9E37_79B9_7F4A_7C15u64 as i64) as u64;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    (z ^ (z >> 31)) as i64
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn near_identical_texts_share_a_band_and_distant_ones_do_not() {
        let texts = vec![
            (
                "a".to_string(),
                "the quick brown fox jumps over the lazy dog".to_string(),
            ),
            (
                "b".to_string(),
                "the quick brown fox jumps over the lazy dogs".to_string(),
            ),
            (
                "c".to_string(),
                "zzzz qqqq xxxx wwww 0000 1111 2222 3333".to_string(),
            ),
        ];
        let found = candidates(&texts);
        assert!(found["a"].contains("b") && found["b"].contains("a"));
        assert!(!found.contains_key("c"));
    }

    #[test]
    fn a_shingle_is_five_whole_characters() {
        // Five supplementary-plane characters are one shingle, not nine UTF-16 windows.
        assert_eq!(
            shingles("\u{1F600}\u{1F601}\u{1F602}\u{1F603}\u{1F604}").len(),
            1
        );
        assert_eq!(shingles("héllo wörld").len(), 7);
        // ASCII hashes as it always did (UTF-8 bytes equal UTF-16 units).
        assert_eq!(fnv(b"a") as u64, 0xaf63_dc4c_8601_ec8c);
    }
}
