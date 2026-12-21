//! The lexical associator takes any lexicon (`MemoryLexicon`): the rule-based one reproduces the Java-frozen results, a richer one (sense ids,
//! classes) adds its own features and its own edges. Break tests: a lexicon that knows nothing makes no word features, a sense id below
//! the edge floor makes no edge, and a shared sense joins texts that share no word.

use aive_memory::consolidate::lexical::{
    lexical_features, lexical_features_with, FeatureKind, Lexicon, RuleBased, Sense,
};
use aive_memory::consolidate::lexical_assoc::lexical_association_candidates_with;
use aive_memory::consolidate::model::{Node, NodeKind};

/// Every word of the toy vocabulary is one synset: "car", "auto" and "automobile" are the same sense.
struct Synsets {
    confidence: f32,
}

impl Lexicon for Synsets {
    fn resolve_noun(&self, word: &str, _context: &str) -> Option<Sense> {
        let w = word.to_lowercase();
        matches!(w.as_str(), "car" | "auto" | "automobile").then(|| Sense {
            lemma: "car".into(),
            sense_id: Some("wn:02958343-n".into()),
            semantic_class: None,
            confidence: self.confidence,
        })
    }

    fn resolve_verb(&self, word: &str, _context: &str) -> Option<Sense> {
        (word.to_lowercase() == "drives").then(|| Sense {
            lemma: "drive".into(),
            sense_id: Some("wn:01937781-v".into()),
            semantic_class: Some("motion".into()),
            confidence: self.confidence,
        })
    }
}

struct Nothing;
impl Lexicon for Nothing {
    fn resolve_noun(&self, _: &str, _: &str) -> Option<Sense> {
        None
    }
    fn resolve_verb(&self, _: &str, _: &str) -> Option<Sense> {
        None
    }
}

#[test]
fn the_rule_based_lexicon_is_the_default() {
    for text in ["the system builds the cache", "git push the report", ""] {
        assert_eq!(
            lexical_features(text),
            lexical_features_with(text, &RuleBased)
        );
    }
}

#[test]
fn a_richer_lexicon_adds_sense_and_class_features() {
    let features = lexical_features_with("auto drives", &Synsets { confidence: 0.9 });
    let kinds: Vec<FeatureKind> = features.iter().map(|f| f.kind).collect();
    assert!(kinds.contains(&FeatureKind::NounSense));
    assert!(kinds.contains(&FeatureKind::VerbSense));
    assert!(kinds.contains(&FeatureKind::VerbClass));
}

#[test]
fn a_lexicon_that_knows_nothing_has_no_word_features() {
    assert!(
        lexical_features_with("the system builds the cache", &Nothing)
            .iter()
            .all(|f| matches!(f.kind, FeatureKind::CodeEntity | FeatureKind::CodeAction))
    );
}

fn pair() -> Vec<Node> {
    vec![
        Node::new("a", NodeKind::Context, "the auto is parked", 1),
        Node::new("b", NodeKind::Context, "an automobile was sold", 2),
    ]
}

#[test]
fn a_shared_sense_joins_texts_that_share_no_word() {
    let rule = lexical_association_candidates_with(&pair(), &[], 9, usize::MAX, &RuleBased);
    assert!(
        rule.is_empty(),
        "the rule-based lexicon sees no shared feature"
    );
    let edges = lexical_association_candidates_with(
        &pair(),
        &[],
        9,
        usize::MAX,
        &Synsets { confidence: 0.9 },
    );
    assert!(edges
        .iter()
        .any(|e| e.id.starts_with("lexical:nounsense:wn:02958343-n:")));
}

#[test]
fn a_sense_below_the_edge_floor_makes_no_edge() {
    // 0.90 base * 0.5 = 0.45 < 0.50
    let edges = lexical_association_candidates_with(
        &pair(),
        &[],
        9,
        usize::MAX,
        &Synsets { confidence: 0.5 },
    );
    assert!(edges.is_empty());
}
