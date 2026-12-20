//! The language resources the programmatic clerks read, as traits. The Kotlin ones are WordNet 3.1 and a perceptron tagger loaded from gzip'd
//! text resources (`MemoryLanguageResources`); the Rust port does not load them, and every clerk runs in the state Kotlin is in before they
//! load (`MemoryLanguageResources.loadedOrNull() == null`): the salience clerk skips its dictionary check, the taggers use the earlier
//! keyphrase and verb-list rules. A loaded lexicon is one `impl` of these traits away.

/// `WordNetLexicon.Pos`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Pos {
    Noun,
    Verb,
    Adjective,
    Adverb,
}

/// The slice of `WordNetLexicon` the clerks of this port read.
pub trait WordNet {
    /// `partsOfSpeech(word)`: a string of the part-of-speech codes the word has; empty when WordNet does not know it.
    fn parts_of_speech(&self, word: &str) -> String;
}
