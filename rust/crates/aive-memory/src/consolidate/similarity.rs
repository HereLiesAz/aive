//! How alike two tags are. (Longer text is compared by [`super::synthesis::text_similarity`].)

use super::clerks::WorkItem;
use super::kt::units;
use super::synthesis::memory_semantic_key;

/// The metadata key of a tag's words in lower case, and what separates the entries of a list in a tag's metadata.
pub const TAG_KEY: &str = "conceptKey";
pub const TAG_LIST_SEPARATOR: &str = " | ";

fn digits(text: &str) -> impl Iterator<Item = char> + '_ {
    text.chars().filter(char::is_ascii_digit)
}

/// 1 when the two say the same words, how close the spelling is when they differ only by that (Jaro-Winkler at least 0.92), else 0. Names
/// with different numbers in them ("release-v1", "release-v2") are different names.
pub fn tags(left: &WorkItem, right: &WorkItem) -> f32 {
    let a = memory_semantic_key(&left.text);
    let b = memory_semantic_key(&right.text);
    if a == b {
        return 1.0;
    }
    if !digits(&a).eq(digits(&b)) {
        return 0.0;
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
