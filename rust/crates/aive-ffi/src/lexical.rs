//! The rule-based lexicon's text helpers across the boundary (`docs/RUST-MEMORY-SWITCHOVER.md`): the lexical terms recall expands a query
//! with, the strongest lexical evidence between two texts (what keeps the embedding linker from re-deriving a relation), and the programmatic
//! tagger's noun and verb tags, keyphrases and keyphrase importance. Each call is pure. They replace `MemoryLexicalAnalyzer`,
//! `memoryLexicalTerms`, `strongestMemoryLexicalPairEvidence` and the Kotlin tag helpers; the Java goldens `jvm_lexical_features_parity.rs`
//! and the clerks' goldens keep them frozen.

use aive_memory::consolidate::lexical::{lexical_terms, strongest_pair_evidence, RuleBased};
use aive_memory::consolidate::tagging::{keyphrase_importance, keyphrases, noun_tags, verb_tags};

/// The strongest decisive feature two texts share.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct LexicalPairEvidence {
    /// `MemoryLexicalFeatureKind`'s name.
    pub kind: String,
    pub value: String,
    pub weight: f32,
}

/// `memoryLexicalTerms`: the lemmas, code entities and code actions of `text`, each once, in feature order.
#[uniffi::export]
pub fn lexical_terms_of(text: String) -> Vec<String> {
    lexical_terms(&text)
}

/// `strongestMemoryLexicalPairEvidence(left, right)` under the rule-based lexicon.
#[uniffi::export]
pub fn lexical_pair_evidence(left: String, right: String) -> Option<LexicalPairEvidence> {
    strongest_pair_evidence(&left, &right, &RuleBased).map(|e| LexicalPairEvidence {
        kind: format!("{:?}", e.kind),
        value: e.value,
        weight: e.weight,
    })
}

/// `String.nounTags(maxKeyphrases)`.
#[uniffi::export]
pub fn lexical_noun_tags(text: String, max_keyphrases: u32) -> Vec<String> {
    noun_tags(&text, max_keyphrases as usize)
}

/// `String.verbTags()`.
#[uniffi::export]
pub fn lexical_verb_tags(text: String) -> Vec<String> {
    verb_tags(&text)
}

/// `String.keyphrases(max)`.
#[uniffi::export]
pub fn lexical_keyphrases(text: String, max: u32) -> Vec<String> {
    keyphrases(&text, max as usize)
}

/// `keyphraseImportance(text, sections, sectionCount)`.
#[uniffi::export]
pub fn lexical_keyphrase_importance(text: String, sections: Vec<i32>, section_count: u32) -> f64 {
    keyphrase_importance(&text, &sections, section_count as usize)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_helpers_answer() {
        assert!(lexical_terms_of("service writes cache".into()).contains(&"write".to_string()));
        let e = lexical_pair_evidence(
            "the parser deploys the report".into(),
            "a parser deploys the report".into(),
        )
        .unwrap();
        assert_eq!(e.kind, "SubjectVerbObject");
        assert!(lexical_pair_evidence("the parser deploys".into(), "".into()).is_none());
        assert!(lexical_verb_tags("service writes cache".into()).contains(&"write".to_string()));
        assert!(lexical_noun_tags("the SyncWorker retries".into(), 6)
            .contains(&"SyncWorker".to_string()));
        assert!(!lexical_keyphrases("the build cache is warm".into(), 3).is_empty());
        assert!(lexical_keyphrase_importance("cache".into(), vec![0], 6) > 0.0);
        assert_eq!(lexical_keyphrase_importance("cache".into(), vec![], 6), 0.0);
    }
}
