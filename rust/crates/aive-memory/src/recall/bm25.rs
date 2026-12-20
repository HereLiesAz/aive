//! BM25F over a bank's clerk-made memories (Robertson & Zaragoza): fields text (weight 1, b 0.75),
//! tag aliases (0.8, b 0.3) and remaining metadata (0.3, b 0.5); k1 1.2. Scores are normalized by the
//! query's best possible score, so 1.0 means every query term saturated. Arithmetic is in doubles, in the
//! order Kotlin does it; the result is a single-precision float.

use crate::bank::model::{MemoryNode, MemoryNodeId};
use crate::bank::terms::{indexed_metadata_text, term_counts, TAG_ALIASES};
use std::cell::RefCell;
use std::collections::HashMap;
use std::sync::Arc;

const K1: f64 = 1.2;

/// One memory's term counts per field, and how long each field is.
#[derive(Debug, Default)]
pub struct Fields {
    pub text: HashMap<String, u32>,
    pub aliases: HashMap<String, u32>,
    pub meta: HashMap<String, u32>,
    pub text_tokens: i64,
    pub alias_tokens: i64,
    pub meta_tokens: i64,
}

impl Fields {
    fn of(node: &MemoryNode) -> Self {
        let text = term_counts(&node.text);
        let aliases = term_counts(
            node.metadata
                .get(TAG_ALIASES)
                .map(String::as_str)
                .unwrap_or(""),
        );
        let meta = term_counts(&indexed_metadata_text(&node.metadata));
        let sum = |m: &HashMap<String, u32>| m.values().map(|v| *v as i64).sum();
        Fields {
            text_tokens: sum(&text),
            alias_tokens: sum(&aliases),
            meta_tokens: sum(&meta),
            text,
            aliases,
            meta,
        }
    }

    /// Whether the memory holds `term` in any field (the postings list it under that term).
    pub fn contains(&self, term: &str) -> bool {
        self.text.contains_key(term)
            || self.aliases.contains_key(term)
            || self.meta.contains_key(term)
    }
}

/// The statistics a BM25 score is measured against: how many memories the index covers, the average
/// length of each field, and, per word, how many memories hold it. One index's own, or a lineage's banks'
/// summed (less what is masked), so the same arithmetic scores both.
pub struct Bm25Scoring<'a> {
    pub documents: usize,
    pub average_text: f64,
    pub average_aliases: f64,
    pub average_meta: f64,
    document_frequency: Box<dyn Fn(&str) -> usize + 'a>,
    idfs: RefCell<HashMap<String, f64>>,
}

impl std::fmt::Debug for Bm25Scoring<'_> {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Bm25Scoring")
            .field("documents", &self.documents)
            .finish()
    }
}

impl<'a> Bm25Scoring<'a> {
    pub fn new(
        documents: usize,
        average_text: f64,
        average_aliases: f64,
        average_meta: f64,
        document_frequency: impl Fn(&str) -> usize + 'a,
    ) -> Self {
        Self {
            documents,
            average_text,
            average_aliases,
            average_meta,
            document_frequency: Box::new(document_frequency),
            idfs: RefCell::new(HashMap::new()),
        }
    }

    pub fn idf(&self, term: &str) -> f64 {
        if let Some(v) = self.idfs.borrow().get(term) {
            return *v;
        }
        let df = (self.document_frequency)(term) as f64;
        let v = (1.0 + (self.documents as f64 - df + 0.5) / (df + 0.5)).ln();
        self.idfs.borrow_mut().insert(term.to_string(), v);
        v
    }
}

/// One memory's BM25F score against `scoring`'s statistics. `weights` is in query order.
pub fn score(node: &Fields, weights: &[(String, f64)], scoring: &Bm25Scoring<'_>) -> f32 {
    let mut score = 0.0f64;
    let mut best = 0.0f64;
    let text_length = node.text_tokens as f64;
    let alias_length = node.alias_tokens as f64;
    let meta_length = node.meta_tokens as f64;
    for (term, weight) in weights {
        let idf = scoring.idf(term);
        best += weight * idf * (K1 + 1.0);
        let tf = 1.0 * (*node.text.get(term).unwrap_or(&0) as f64)
            / (1.0 - 0.75 + 0.75 * text_length / scoring.average_text)
            + 0.8 * (*node.aliases.get(term).unwrap_or(&0) as f64)
                / (1.0 - 0.3 + 0.3 * alias_length / scoring.average_aliases)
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

/// The inverted index of one bank's clerk-made memories (superseded ones too: a lineage view masks them at query time).
#[derive(Clone, Debug, Default)]
pub struct Bm25Index {
    fields: HashMap<MemoryNodeId, Arc<Fields>>,
    postings: HashMap<String, Arc<Vec<MemoryNodeId>>>,
    pub text_total: i64,
    pub alias_total: i64,
    pub meta_total: i64,
}

impl Bm25Index {
    /// The index over `nodes` (clerk-made memories, in bank order).
    pub fn build<'a>(nodes: impl IntoIterator<Item = &'a Arc<MemoryNode>>) -> Self {
        let mut index = Bm25Index::default();
        index.add_all(nodes);
        index
    }

    fn add_all<'a>(&mut self, nodes: impl IntoIterator<Item = &'a Arc<MemoryNode>>) {
        for node in nodes {
            let fields = Fields::of(node);
            self.text_total += fields.text_tokens;
            self.alias_total += fields.alias_tokens;
            self.meta_total += fields.meta_tokens;
            // Postings are listed in the order Kotlin appends them: text terms, then aliases, then metadata.
            let mut seen: Vec<&String> = Vec::new();
            for term in fields
                .text
                .keys()
                .chain(fields.aliases.keys())
                .chain(fields.meta.keys())
            {
                if !seen.contains(&term) {
                    seen.push(term);
                }
            }
            for term in seen {
                Arc::make_mut(self.postings.entry(term.clone()).or_default()).push(node.id.clone());
            }
            self.fields.insert(node.id.clone(), Arc::new(fields));
        }
    }

    /// This index plus `added` (memories new since it was built; ids it does not hold): only the new
    /// memories are tokenized, the rest is shared, so the result equals `build(old + added)`.
    pub fn advanced_by<'a>(&self, added: impl IntoIterator<Item = &'a Arc<MemoryNode>>) -> Self {
        let mut next = self.clone();
        next.add_all(added);
        next
    }

    /// How many memories this index covers.
    pub fn document_count(&self) -> usize {
        self.fields.len()
    }

    pub fn fields(&self, id: &MemoryNodeId) -> Option<&Arc<Fields>> {
        self.fields.get(id)
    }

    /// How many memories hold `term`.
    pub fn posting_count(&self, term: &str) -> usize {
        self.postings.get(term).map_or(0, |p| p.len())
    }

    pub fn posting_ids(&self, term: &str) -> &[MemoryNodeId] {
        self.postings.get(term).map_or(&[], |p| p.as_slice())
    }

    /// The scoring statistics of this index alone.
    pub fn scoring(&self) -> Bm25Scoring<'_> {
        let documents = self.fields.len().max(1);
        Bm25Scoring::new(
            documents,
            (self.text_total as f64 / documents as f64).max(1.0),
            (self.alias_total as f64 / documents as f64).max(1.0),
            (self.meta_total as f64 / documents as f64).max(1.0),
            move |t| self.posting_count(t),
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::bank::model::MemoryNodeKind;

    fn node(id: &str, text: &str) -> Arc<MemoryNode> {
        Arc::new(MemoryNode::new(id, MemoryNodeKind::Context, text, 1).unwrap())
    }

    #[test]
    fn rarer_words_score_higher_and_a_full_match_saturates_below_one() {
        let nodes = vec![
            node("a", "gradle build daemon"),
            node("b", "build the thing"),
            node("c", "other words entirely"),
        ];
        let index = Bm25Index::build(&nodes);
        let scoring = index.scoring();
        let w = vec![("gradle".to_string(), 1.0), ("build".to_string(), 1.0)];
        let a = score(index.fields(&nodes[0].id).unwrap(), &w, &scoring);
        let b = score(index.fields(&nodes[1].id).unwrap(), &w, &scoring);
        let c = score(index.fields(&nodes[2].id).unwrap(), &w, &scoring);
        assert!(a > b && b > c && c == 0.0, "{a} {b} {c}");
        assert!(a <= 1.0);
    }

    #[test]
    fn advanced_equals_a_fresh_build() {
        let all = vec![
            node("a", "alpha beta"),
            node("b", "beta gamma"),
            node("c", "gamma delta alpha"),
        ];
        let fresh = Bm25Index::build(&all);
        let advanced = Bm25Index::build(&all[..2]).advanced_by(&all[2..]);
        assert_eq!(
            (fresh.text_total, fresh.document_count()),
            (advanced.text_total, advanced.document_count())
        );
        for t in ["alpha", "beta", "gamma", "delta"] {
            assert_eq!(fresh.posting_ids(t), advanced.posting_ids(t));
        }
    }
}
