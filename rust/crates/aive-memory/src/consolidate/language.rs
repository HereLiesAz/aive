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

/// `PerceptronPosTagger.CODE_TOKEN`: what a code token is masked to before tagging.
pub const CODE_TOKEN: &str = "CODE_TOKEN";

/// The rest of `WordNetLexicon` that `MemoryTextAnalyzer` reads. Synsets are addressed by their index in the resource.
pub trait WordNetLexicon: WordNet {
    /// `senses(lemma, pos)`: synsets of `lemma`, most frequent first; nouns and verbs only.
    fn senses(&self, lemma: &str, pos: Pos) -> Vec<i32>;
    /// `contains(lemma, pos)`.
    fn contains(&self, lemma: &str, pos: Pos) -> bool;
    /// `baseForms(word, pos)`: WordNet's morphy.
    fn base_forms(&self, word: &str, pos: Pos) -> Vec<String>;
    /// `lemmas(synset)`.
    fn lemmas(&self, synset: i32) -> Vec<String>;
    /// `hypernyms(synset)`.
    fn hypernyms(&self, synset: i32) -> Vec<i32>;
    /// `derivations(synset)`: synsets of the other part of speech a lemma of this one is derivationally related to.
    fn derivations(&self, synset: i32) -> Vec<i32>;
    /// `lexname(synset)`, e.g. `noun.artifact`.
    fn lexname(&self, synset: i32) -> String;
    /// `posOf(synset)`: noun or verb. Defaults to the part of speech the lexicographer file names.
    fn pos_of(&self, synset: i32) -> Pos {
        if self.lexname(synset).starts_with("verb.") {
            Pos::Verb
        } else {
            Pos::Noun
        }
    }
    /// `isComputing(synset)`: the synset or a near hypernym carries a computing topic domain.
    fn is_computing(&self, synset: i32) -> bool;
}

/// `PerceptronPosTagger.tag`: Penn Treebank tags for the words of one sentence.
pub trait PosTagger {
    fn tag(&self, words: &[String]) -> Vec<String>;
}
