//! `MemorySimilarity` (`MemorySynthesis.kt`), the tag half: how alike two tags are (`text` is `synthesis::text_similarity`). Strings are compared by UTF-16 unit, as Kotlin's are.

use super::clerks::WorkItem;
use super::kt::units;
use super::synthesis::memory_semantic_key;

/// `TAG_KEY`, `TAG_ALIASES` and `TAG_LIST_SEPARATOR`: the metadata a tag node carries.
pub const TAG_KEY: &str = "conceptKey";
pub const TAG_ALIASES: &str = "aliases";
pub const TAG_LIST_SEPARATOR: &str = " | ";

fn aliases(item: &WorkItem) -> Vec<String> {
    item.metadata.get(TAG_ALIASES).map_or_else(Vec::new, |v| {
        v.split(TAG_LIST_SEPARATOR)
            .map(memory_semantic_key)
            .collect()
    })
}

/// `MemorySimilarity.tags`: the same concept when the tagger gave them one key (1.0), share a synonym (0.9), or differ only by spelling
/// (Jaro-Winkler at least 0.92). Broader terms alone never link tags.
pub fn tags(left: &WorkItem, right: &WorkItem) -> f32 {
    let left_key = left.metadata.get(TAG_KEY);
    if left_key.is_some() && left_key == right.metadata.get(TAG_KEY) {
        return 1.0;
    }
    let a = memory_semantic_key(&left.text);
    let b = memory_semantic_key(&right.text);
    if a == b {
        return 1.0;
    }
    let mut left_aliases = aliases(left);
    left_aliases.push(a.clone());
    let mut right_aliases = aliases(right);
    right_aliases.push(b.clone());
    if left_aliases.iter().any(|x| right_aliases.contains(x)) {
        return 0.9;
    }
    let jw = jaro_winkler(&a, &b);
    if jw >= 0.92 {
        jw as f32
    } else {
        0.0
    }
}

/// `MemorySimilarity.jaroWinkler`, over UTF-16 units.
pub fn jaro_winkler(a: &str, b: &str) -> f64 {
    if a == b {
        return 1.0;
    }
    let (a, b) = (units(a), units(b));
    if a.is_empty() || b.is_empty() {
        return 0.0;
    }
    let window = (a.len().max(b.len()) / 2).saturating_sub(1);
    let mut a_matched = vec![false; a.len()];
    let mut b_matched = vec![false; b.len()];
    let mut matches = 0usize;
    for i in 0..a.len() {
        let from = i.saturating_sub(window);
        let to = (b.len() - 1).min(i + window);
        for j in from..=to {
            if !b_matched[j] && a[i] == b[j] {
                a_matched[i] = true;
                b_matched[j] = true;
                matches += 1;
                break;
            }
        }
    }
    if matches == 0 {
        return 0.0;
    }
    let mut transpositions = 0usize;
    let mut k = 0usize;
    for i in 0..a.len() {
        if !a_matched[i] {
            continue;
        }
        while !b_matched[k] {
            k += 1;
        }
        if a[i] != b[k] {
            transpositions += 1;
        }
        k += 1;
    }
    let m = matches as f64;
    let jaro =
        (m / a.len() as f64 + m / b.len() as f64 + (m - transpositions as f64 / 2.0) / m) / 3.0;
    let prefix = a.iter().zip(&b).take_while(|(x, y)| x == y).count().min(4);
    jaro + prefix as f64 * 0.1 * (1.0 - jaro)
}
