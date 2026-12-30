//! `MemoryBlend` (`MemoryBlend.kt`): how a summary is made of the text it summarizes. Every part (a sentence, a paragraph) gets a share of the
//! room and says as much of itself as its share holds, so two sentences summarized together both appear. A part's weight sets how large its
//! share is, never whether it appears; parts are left out only when the room cannot hold a few words of each.

use std::sync::LazyLock;

use regex::Regex;

use super::sentences::{memory_sentences, WB, WS};
use crate::text::{char_count, take_chars, trim};

/// The least room a part is given: a few words. A shorter part needs only its own length.
pub const MIN_SHARE: usize = 24;

static FUNCTION_WORDS: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(&format!(
        r"(?i){WB}(?:the|a|an|of|that|which|very|just|really)[{WS}]+"
    ))
    .expect("the function-word pattern compiles")
});
static SPACES: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(&format!(r"[{WS}]+")).expect("the whitespace pattern compiles"));

/// The room each part gets out of `limit`, by its place in `lengths` (0: no room for it). Joined with a separator of `separator` characters
/// the shares fit the limit. A part that needs less than its share leaves the rest to the others.
pub fn shares(lengths: &[usize], weights: &[f64], limit: usize, separator: usize) -> Vec<usize> {
    let mut out = vec![0usize; lengths.len()];
    let mut order: Vec<usize> = (0..lengths.len()).collect();
    order.sort_by(|&a, &b| weights[b].total_cmp(&weights[a]).then(a.cmp(&b)));
    let mut held: Vec<usize> = Vec::new();
    let mut needed = 0usize;
    for &i in &order {
        let floor = lengths[i].min(MIN_SHARE);
        let extra = floor + if held.is_empty() { 0 } else { separator };
        if needed + extra <= limit {
            needed += extra;
            held.push(i);
            out[i] = floor;
        }
    }
    let Some(&first) = order.first() else {
        return out;
    };
    if held.is_empty() {
        out[first] = limit;
        return out;
    }
    // What the floors leave is given out by weight, round after round, until it is spent or every part is whole.
    let mut spare = limit - needed;
    let mut open: Vec<usize> = held;
    open.retain(|&i| out[i] < lengths[i]);
    while spare > 0 && !open.is_empty() {
        let total: f64 = open.iter().map(|&i| weights[i].max(0.0) + 0.01).sum();
        let round = spare;
        for &i in &open {
            let part = (round as f64 * (weights[i].max(0.0) + 0.01) / total) as usize;
            let given = part.max(1).min(lengths[i] - out[i]).min(spare);
            out[i] += given;
            spare -= given;
        }
        open.retain(|&i| out[i] < lengths[i]);
    }
    out
}

/// One sentence in at most `limit` characters: whole, without its small words, or as far as the room goes, cut at a word.
pub fn shorten(sentence: &str, limit: usize) -> String {
    let text = trim(sentence);
    if char_count(text) <= limit {
        return text.to_string();
    }
    let plain = FUNCTION_WORDS.replace_all(text, "");
    let spaced = SPACES.replace_all(&plain, " ");
    let terse = trim(&spaced);
    let head = take_chars(terse, limit);
    if head.len() == terse.len() {
        return terse.to_string();
    }
    let before = head.rfind(' ').map_or("", |at| &head[..at]);
    trim(if before.is_empty() { head } else { before }).to_string()
}

/// The parts that have room, each said in its share by `say`, joined; with which parts they were.
pub fn blend(
    parts: &[String],
    weights: &[f64],
    limit: usize,
    separator: &str,
    say: &dyn Fn(&str, usize) -> String,
) -> (String, Vec<usize>) {
    let lengths: Vec<usize> = parts.iter().map(|p| char_count(p)).collect();
    let mut said = Vec::new();
    let mut used = Vec::new();
    for (i, share) in shares(&lengths, weights, limit, char_count(separator))
        .into_iter()
        .enumerate()
    {
        if share == 0 {
            continue;
        }
        let text = say(&parts[i], share);
        if !text.is_empty() {
            said.push(text);
            used.push(i);
        }
    }
    (said.join(separator), used)
}

/// `text` in at most `limit` characters, with something of every sentence in it.
pub fn shorten_text(
    text: &str,
    limit: usize,
    weight: &dyn Fn(&str) -> f64,
) -> (String, Vec<String>) {
    let sentences: Vec<String> = memory_sentences(text)
        .into_iter()
        .map(str::to_string)
        .collect();
    if char_count(text) <= limit || sentences.is_empty() {
        return (shorten(text, limit), Vec::new());
    }
    let weights: Vec<f64> = sentences.iter().map(|s| weight(s)).collect();
    let (said, used) = blend(&sentences, &weights, limit, " ", &shorten);
    let left_out = sentences
        .iter()
        .enumerate()
        .filter(|(i, _)| !used.contains(i))
        .map(|(_, s)| s.clone())
        .collect();
    (said, left_out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn two_sentences_summarized_together_both_appear() {
        let text = "The build failed because the runner ran out of disk space during the night. The deploy was then moved to the staging server by hand.";
        for heavy in ["build", "deploy"] {
            let (said, left_out) = shorten_text(text, 70, &|s| {
                if s.contains(heavy) {
                    1.0
                } else {
                    0.0
                }
            });
            assert!(said.contains("build failed"), "{said}");
            assert!(said.contains("deploy was"), "{said}");
            assert!(char_count(&said) <= 70 && left_out.is_empty());
            let words: Vec<&str> = text.split(' ').collect();
            assert!(said.split(' ').all(|w| words.contains(&w)), "{said}");
        }
    }

    #[test]
    fn shares_fit_the_room_and_a_short_part_leaves_its_rest_to_the_others() {
        for limit in 1..200 {
            let got = shares(&[5, 90, 60, 200], &[0.1, 0.9, 0.0, 0.4], limit, 2);
            let held = got.iter().filter(|s| **s > 0).count();
            assert!(
                got.iter().sum::<usize>() + 2 * (held - 1) <= limit,
                "{limit}: {got:?}"
            );
        }
        assert_eq!(shares(&[5, 90], &[1.0, 0.0], 51, 1), [5, 45]);
        assert_eq!(shares(&[5, 90], &[1.0, 0.0], 500, 1), [5, 90]);
    }
}
