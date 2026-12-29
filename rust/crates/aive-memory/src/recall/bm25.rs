//! BM25F over a bank's clerk-made memories (Robertson & Zaragoza): fields text (weight 1, b 0.75),
//! and its metadata (0.3, b 0.5); k1 1.2. Scores are normalized by the
//! query's best possible score, so 1.0 means every query term saturated. Arithmetic is in doubles, in the
//! order Kotlin does it; the result is a single-precision float. Which memories hold a word is read from the bank's own word table on disk;
//! how often one holds it is counted from its text when it is scored, so no index of words is kept in RAM.

use crate::bank::model::MemoryNode;
use crate::bank::terms::{indexed_metadata_text, term_counts};
use std::collections::HashMap;

const K1: f64 = 1.2;

/// One memory's term counts per field, and how long each field is.
#[derive(Debug, Default)]
pub struct Fields {
    pub text: HashMap<String, u32>,
    pub meta: HashMap<String, u32>,
    pub text_tokens: i64,
    pub meta_tokens: i64,
}

impl Fields {
    pub fn of(node: &MemoryNode) -> Self {
        let text = term_counts(&node.text);
        let meta = term_counts(&indexed_metadata_text(&node.metadata));
        let sum = |m: &HashMap<String, u32>| m.values().map(|v| *v as i64).sum();
        Fields {
            text_tokens: sum(&text),
            meta_tokens: sum(&meta),
            text,
            meta,
        }
    }
}

/// How long the memories of one bank are together, by field: what their average lengths are taken from.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Lengths {
    pub documents: i64,
    pub text: i64,
    pub meta: i64,
}

impl Lengths {
    /// These, with `node` among them.
    pub fn with(self, node: &MemoryNode) -> Self {
        let fields = Fields::of(node);
        Self {
            documents: self.documents + 1,
            text: self.text + fields.text_tokens,
            meta: self.meta + fields.meta_tokens,
        }
    }

    pub fn plus(self, other: Self) -> Self {
        Self {
            documents: self.documents + other.documents,
            text: self.text + other.text,
            meta: self.meta + other.meta,
        }
    }

    pub fn less(self, other: Self) -> Self {
        Self {
            documents: self.documents - other.documents,
            text: self.text - other.text,
            meta: self.meta - other.meta,
        }
    }
}

/// The statistics a BM25 score is measured against: the average length of each field over the memories that can be recalled, and what
/// each word of the query is worth by how many of them hold it.
#[derive(Debug)]
pub struct Bm25Scoring {
    average_text: f64,
    average_meta: f64,
    idf: HashMap<String, f64>,
}

impl Bm25Scoring {
    /// `holders` is how many of the memories hold each word that will be scored.
    pub fn new(lengths: Lengths, holders: impl IntoIterator<Item = (String, usize)>) -> Self {
        let documents = lengths.documents.max(1) as f64;
        Self {
            average_text: (lengths.text as f64 / documents).max(1.0),
            average_meta: (lengths.meta as f64 / documents).max(1.0),
            idf: holders
                .into_iter()
                .map(|(term, held)| {
                    let held = held as f64;
                    (term, (1.0 + (documents - held + 0.5) / (held + 0.5)).ln())
                })
                .collect(),
        }
    }
}

/// One memory's BM25F score against `scoring`'s statistics. `weights` is in query order.
pub fn score(node: &Fields, weights: &[(String, f64)], scoring: &Bm25Scoring) -> f32 {
    let mut score = 0.0f64;
    let mut best = 0.0f64;
    let text_length = node.text_tokens as f64;
    let meta_length = node.meta_tokens as f64;
    for (term, weight) in weights {
        let idf = scoring.idf[term.as_str()];
        best += weight * idf * (K1 + 1.0);
        let tf = 1.0 * (*node.text.get(term).unwrap_or(&0) as f64)
            / (1.0 - 0.75 + 0.75 * text_length / scoring.average_text)
            + 0.3 * (*node.meta.get(term).unwrap_or(&0) as f64)
                / (1.0 - 0.5 + 0.5 * meta_length / scoring.average_meta);
        if tf > 0.0 {
            score += weight * idf * tf * (K1 + 1.0) / (K1 + tf);
        }
    }
    if best <= 0.0 {
        0.0
    } else {
        ((score / best) as f32).clamp(0.0, 1.0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::bank::model::MemoryNodeKind;

    #[test]
    fn rarer_words_score_higher_and_a_full_match_saturates_below_one() {
        let nodes = [
            "gradle build daemon",
            "build the thing",
            "other words entirely",
        ]
        .map(|text| MemoryNode::new("n", MemoryNodeKind::Context, text, 1).unwrap());
        let lengths = nodes.iter().fold(Lengths::default(), Lengths::with);
        assert_eq!((lengths.documents, lengths.text), (3, 9));
        let scoring = Bm25Scoring::new(
            lengths,
            [("gradle".to_string(), 1), ("build".to_string(), 2)],
        );
        let w = vec![("gradle".to_string(), 1.0), ("build".to_string(), 1.0)];
        let [a, b, c] = nodes.map(|n| score(&Fields::of(&n), &w, &scoring));
        assert!(a > b && b > c && c == 0.0, "{a} {b} {c}");
        assert!(a <= 1.0);
    }
}
