//! The rule-based lexicon's text helpers across the boundary (`docs/archive/RUST-MEMORY-SWITCHOVER.md`): the lexical terms recall expands a query
//! with, what a text names, a verb's synonyms for a query, and the strongest lexical evidence between two texts (what keeps the embedding linker from re-deriving a relation). Each is pure.

use crate::memory::{language, loaded_word_net};
use aive_memory::consolidate::analyzer::{Analyzer, ConceptKind};
use aive_memory::consolidate::code_semantics::extract_code_semantic_hints;
use aive_memory::consolidate::language::{Pos, WordNetLexicon};
use aive_memory::consolidate::lexical::lexical_terms;

/// What a text names, in its own words.
#[derive(Clone, Debug, Default, PartialEq, Eq, uniffi::Record)]
pub struct TextNames {
    /// The names and noun phrases. Empty until the language data is loaded.
    pub entities: Vec<String>,
    /// The verbs. Empty until the language data is loaded.
    pub actions: Vec<String>,
    /// Symbols, paths and links.
    pub code_symbols: Vec<String>,
    /// What the text's commands and calls do, as plain verbs.
    pub code_actions: Vec<String>,
}

/// The names in `text`.
#[uniffi::export]
pub fn text_names(text: String) -> TextNames {
    let hints = extract_code_semantic_hints(&text);
    let mut names = TextNames {
        code_symbols: hints.noun_candidates,
        code_actions: hints.verb_candidates,
        ..TextNames::default()
    };
    if let Ok((word_net, tagger)) = language() {
        let analyzer = Analyzer {
            word_net: word_net.as_ref(),
            tagger: tagger.as_ref(),
        };
        for concept in analyzer.analyze(&text).concepts {
            match concept.kind {
                ConceptKind::Entity => names.entities.push(concept.text),
                ConceptKind::Action => names.actions.push(concept.text),
            }
        }
    }
    names
}

/// The one-word synonyms of a verb's most frequent sense, for a query. Empty until the WordNet is loaded.
#[uniffi::export]
pub fn verb_synonyms(verb: String) -> Vec<String> {
    let Some(word_net) = loaded_word_net() else {
        return Vec::new();
    };
    let base = word_net
        .base_forms(&verb, Pos::Verb)
        .into_iter()
        .next()
        .unwrap_or(verb);
    let Some(sense) = word_net.senses(&base, Pos::Verb).into_iter().next() else {
        return Vec::new();
    };
    let mut lemmas = word_net.lemmas(sense);
    lemmas.retain(|lemma| !lemma.contains(' '));
    lemmas
}

/// `memoryLexicalTerms`: the lemmas, code entities and code actions of `text`, each once, in feature order.
#[uniffi::export]
pub fn lexical_terms_of(text: String) -> Vec<String> {
    lexical_terms(&text)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_helpers_answer() {
        assert!(lexical_terms_of("service writes cache".into()).contains(&"write".to_string()));
        assert!(text_names("open src/main.rs".into())
            .code_symbols
            .contains(&"src/main.rs".to_string()));
    }
}
