//! `WordNetLexicon` (Princeton WordNet, as `tools/memory_lexicon/build_wordnet_lexicon.py` packs it), loaded from the same resource
//! (`shared/src/commonMain/composeResources/files/aive-wordnet-v1.txt.gz`) and answering as Kotlin does: senses, membership, `morphy` base
//! forms, parts of speech and the synset reads the analyzer makes. Kotlin keeps its tables in open-addressed arrays keyed by a 64-bit FNV hash
//! of `"n\tlemma"`; this keeps them in hash maps keyed by the text itself, so only a 64-bit FNV collision (which would make Kotlin answer for
//! the wrong word) could tell them apart.

use super::language::{Pos, WordNet, WordNetLexicon};
use std::collections::{HashMap, HashSet};
use std::io::Read;

const RULES_NOUN: [(&str, &str); 8] = [
    ("s", ""),
    ("ses", "s"),
    ("xes", "x"),
    ("zes", "z"),
    ("ches", "ch"),
    ("shes", "sh"),
    ("men", "man"),
    ("ies", "y"),
];
const RULES_VERB: [(&str, &str); 8] = [
    ("s", ""),
    ("ies", "y"),
    ("es", "e"),
    ("es", ""),
    ("ed", "e"),
    ("ed", ""),
    ("ing", "e"),
    ("ing", ""),
];
const RULES_ADJECTIVE: [(&str, &str); 4] = [("er", ""), ("est", ""), ("er", "e"), ("est", "e")];

const COMPUTING_DOMAIN_LEMMAS: [&str; 6] = [
    "computer science",
    "computing",
    "programming",
    "software",
    "computer",
    "internet",
];

fn rules(pos: Pos) -> &'static [(&'static str, &'static str)] {
    match pos {
        Pos::Noun => &RULES_NOUN,
        Pos::Verb => &RULES_VERB,
        Pos::Adjective => &RULES_ADJECTIVE,
        Pos::Adverb => &[],
    }
}

fn code(pos: Pos) -> char {
    match pos {
        Pos::Noun => 'n',
        Pos::Verb => 'v',
        Pos::Adjective => 'a',
        Pos::Adverb => 'r',
    }
}

/// The packed WordNet.
#[derive(Debug)]
pub struct PackedWordNet {
    synset_pos: Vec<char>,
    synset_lexname: Vec<i16>,
    synset_lemmas: Vec<String>,
    synset_hypernyms: Vec<Vec<i32>>,
    synset_derivations: Vec<Vec<i32>>,
    synset_domains: Vec<Vec<i32>>,
    lexnames: Vec<String>,
    /// `(n|v, lemma)` -> synsets.
    index: HashMap<(char, String), Vec<i32>>,
    /// lemma -> bit 1 adjective, bit 2 adverb.
    other_pos: HashMap<String, i32>,
    /// `"n\tinflected"` -> base forms.
    exceptions: HashMap<String, Vec<String>>,
    computing_domains: HashSet<i32>,
}

fn ints(value: &str) -> Vec<i32> {
    if value.is_empty() {
        Vec::new()
    } else {
        value.split(',').map(|v| v.parse().unwrap_or(0)).collect()
    }
}

impl PackedWordNet {
    /// Reads the gzip'd resource.
    pub fn from_gz(bytes: &[u8]) -> std::io::Result<Self> {
        let mut text = String::new();
        flate2::read::GzDecoder::new(bytes).read_to_string(&mut text)?;
        Self::parse(&text).map_err(|e| std::io::Error::new(std::io::ErrorKind::InvalidData, e))
    }

    /// `WordNetLexicon.parse`.
    pub fn parse(text: &str) -> Result<Self, String> {
        let mut w = Self {
            synset_pos: Vec::new(),
            synset_lexname: Vec::new(),
            synset_lemmas: Vec::new(),
            synset_hypernyms: Vec::new(),
            synset_derivations: Vec::new(),
            synset_domains: Vec::new(),
            lexnames: Vec::new(),
            index: HashMap::new(),
            other_pos: HashMap::new(),
            exceptions: HashMap::new(),
            computing_domains: HashSet::new(),
        };
        let mut section = "";
        for line in text.lines() {
            if line.is_empty() {
                continue;
            }
            if line.starts_with('#') {
                if !line.starts_with("# ") {
                    section = line;
                }
                continue;
            }
            let cols: Vec<&str> = line.split('\t').collect();
            match section {
                "#lexnames" => w.lexnames.push(line.to_string()),
                "#synsets" => {
                    w.synset_pos.push(cols[0].chars().next().unwrap_or('n'));
                    w.synset_lexname.push(cols[1].parse().unwrap_or(0));
                    w.synset_lemmas.push(cols[2].to_string());
                    w.synset_hypernyms.push(ints(cols[3]));
                    w.synset_derivations.push(ints(cols[4]));
                    w.synset_domains.push(ints(cols[5]));
                }
                "#index" => {
                    w.index.insert(
                        (cols[1].chars().next().unwrap_or('n'), cols[0].to_string()),
                        ints(cols[2]),
                    );
                }
                "#pos" => {
                    let bits =
                        i32::from(cols[1].contains('a')) | (i32::from(cols[1].contains('r')) << 1);
                    w.other_pos.insert(cols[0].to_string(), bits);
                }
                "#exceptions" => {
                    w.exceptions.insert(
                        format!("{}\t{}", cols[0], cols[1]),
                        cols[2].split('|').map(str::to_string).collect(),
                    );
                }
                _ => {}
            }
        }
        if w.synset_pos.is_empty() {
            return Err("WordNet resource has no synsets".to_string());
        }
        w.computing_domains = COMPUTING_DOMAIN_LEMMAS
            .iter()
            .flat_map(|l| w.senses_of(l, Pos::Noun).into_iter().take(1))
            .collect();
        Ok(w)
    }

    fn senses_of(&self, lemma: &str, pos: Pos) -> Vec<i32> {
        if pos != Pos::Noun && pos != Pos::Verb {
            return Vec::new();
        }
        self.index
            .get(&(code(pos), lemma.to_string()))
            .cloned()
            .unwrap_or_default()
    }

    fn has(&self, lemma: &str, pos: Pos) -> bool {
        match pos {
            Pos::Noun | Pos::Verb => self.index.contains_key(&(code(pos), lemma.to_string())),
            Pos::Adjective => self.other_pos.get(lemma).is_some_and(|b| b & 1 != 0),
            Pos::Adverb => self.other_pos.get(lemma).is_some_and(|b| b & 2 != 0),
        }
    }

    /// Number of noun and verb synsets.
    pub fn synset_count(&self) -> usize {
        self.synset_pos.len()
    }

    /// `posOf(synset)`.
    pub fn pos_of(&self, synset: i32) -> Pos {
        if self.synset_pos[synset as usize] == 'v' {
            Pos::Verb
        } else {
            Pos::Noun
        }
    }

    /// The suffix detachments of `lower` as `pos`, in rule order (a rule applies only to a longer word).
    fn detached(lower: &str, pos: Pos) -> Vec<String> {
        let units = lower.encode_utf16().count();
        rules(pos)
            .iter()
            .filter(|(suffix, _)| units > suffix.len() && lower.ends_with(suffix))
            .map(|(suffix, ending)| format!("{}{ending}", &lower[..lower.len() - suffix.len()]))
            .collect()
    }
}

/// `MemoryContrastLexicon`: WordNet as contrast detection uses it, synonymy and sibling concepts over the most frequent senses only, so a
/// rare sense neither folds nor splits a pair. Words are looked up by their base forms as nouns and verbs.
pub struct WordNetContrast<'a> {
    word_net: &'a dyn WordNetLexicon,
}

impl std::fmt::Debug for WordNetContrast<'_> {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("WordNetContrast").finish_non_exhaustive()
    }
}

const SYNONYM_SENSES: usize = 3;
const SIBLING_DEPTH: usize = 2;

impl<'a> WordNetContrast<'a> {
    pub fn new(word_net: &'a dyn WordNetLexicon) -> Self {
        Self { word_net }
    }

    /// `senses(word, limit)`: the first `limit` senses of each base form of `word` as a noun, then as a verb, without repeats.
    fn senses(&self, word: &str, limit: usize) -> Vec<i32> {
        let mut out: Vec<i32> = Vec::new();
        for pos in [Pos::Noun, Pos::Verb] {
            for base in self.word_net.base_forms(word, pos) {
                for sense in self.word_net.senses(&base, pos).into_iter().take(limit) {
                    if !out.contains(&sense) {
                        out.push(sense);
                    }
                }
            }
        }
        out
    }

    /// `synonyms(a, b)`: `a == b`, or a synset shared among each word's three most frequent senses.
    pub fn synonyms(&self, a: &str, b: &str) -> bool {
        if a == b {
            return true;
        }
        let left: HashSet<i32> = self.senses(a, SYNONYM_SENSES).into_iter().collect();
        !left.is_empty()
            && self
                .senses(b, SYNONYM_SENSES)
                .iter()
                .any(|s| left.contains(s))
    }

    fn ancestors(&self, synset: i32) -> HashSet<i32> {
        let mut found: HashSet<i32> = HashSet::new();
        let mut frontier = self.word_net.hypernyms(synset);
        for _ in 0..SIBLING_DEPTH {
            found.extend(frontier.iter().copied());
            frontier = frontier
                .iter()
                .flat_map(|s| self.word_net.hypernyms(*s))
                .filter(|s| !found.contains(s))
                .collect();
        }
        found
    }

    fn sibling_senses(&self, a: &str, b: &str) -> bool {
        let first = self.senses(a, 1);
        let second = self.senses(b, 1);
        first.iter().any(|&x| {
            second.iter().any(|&y| {
                if x == y
                    || self.word_net.pos_of(x) != self.word_net.pos_of(y)
                    || self.word_net.lexname(x) != self.word_net.lexname(y)
                {
                    return false;
                }
                let above = self.ancestors(x);
                let other = self.ancestors(y);
                !above.contains(&y)
                    && !other.contains(&x)
                    && above.iter().any(|s| other.contains(s))
            })
        })
    }
}

impl super::contrast::ContrastLexicon for WordNetContrast<'_> {
    fn same_words(&self, left: &[String], right: &[String]) -> bool {
        if left.len() != right.len() {
            return false;
        }
        let mut remaining: Vec<&String> = right.iter().collect();
        left.iter().all(
            |word| match remaining.iter().position(|r| self.synonyms(word, r)) {
                Some(i) => {
                    remaining.remove(i);
                    true
                }
                None => false,
            },
        )
    }

    fn siblings(&self, left: &[String], right: &[String]) -> bool {
        left.iter().any(|a| {
            right
                .iter()
                .any(|b| a != b && !self.synonyms(a, b) && self.sibling_senses(a, b))
        })
    }
}

impl WordNet for PackedWordNet {
    fn parts_of_speech(&self, word: &str) -> String {
        let lower = word.to_lowercase();
        let mut found: Vec<char> = Vec::new();
        for pos in [Pos::Noun, Pos::Verb, Pos::Adjective, Pos::Adverb] {
            if self.has(&lower, pos) {
                found.push(code(pos));
                continue;
            }
            let mut bases: Vec<String> = self
                .exceptions
                .get(&format!("{}\t{lower}", code(pos)))
                .cloned()
                .unwrap_or_default();
            bases.extend(Self::detached(&lower, pos));
            if bases.iter().any(|b| self.has(b, pos)) {
                found.push(code(pos));
            }
        }
        found.sort_unstable();
        found.into_iter().collect()
    }
}

impl WordNetLexicon for PackedWordNet {
    fn pos_of(&self, synset: i32) -> Pos {
        PackedWordNet::pos_of(self, synset)
    }

    fn senses(&self, lemma: &str, pos: Pos) -> Vec<i32> {
        self.senses_of(lemma, pos)
    }

    fn contains(&self, lemma: &str, pos: Pos) -> bool {
        self.has(lemma, pos)
    }

    fn base_forms(&self, word: &str, pos: Pos) -> Vec<String> {
        let lower = word.to_lowercase();
        let mut out: Vec<String> = Vec::new();
        let mut add = |s: String| {
            if !out.contains(&s) {
                out.push(s);
            }
        };
        if let Some(listed) = self.exceptions.get(&format!("{}\t{lower}", code(pos))) {
            for base in listed {
                if self.has(base, pos) {
                    add(base.clone());
                }
            }
        }
        if self.has(&lower, pos) {
            add(lower.clone());
        }
        for base in Self::detached(&lower, pos) {
            if self.has(&base, pos) {
                add(base);
            }
        }
        out
    }

    fn lemmas(&self, synset: i32) -> Vec<String> {
        self.synset_lemmas[synset as usize]
            .split('|')
            .map(str::to_string)
            .collect()
    }

    fn hypernyms(&self, synset: i32) -> Vec<i32> {
        self.synset_hypernyms[synset as usize].clone()
    }

    fn derivations(&self, synset: i32) -> Vec<i32> {
        self.synset_derivations[synset as usize].clone()
    }

    fn lexname(&self, synset: i32) -> String {
        self.lexnames
            .get(self.synset_lexname[synset as usize] as usize)
            .cloned()
            .unwrap_or_default()
    }

    fn is_computing(&self, synset: i32) -> bool {
        let mut frontier = vec![synset];
        for _ in 0..=3 {
            if frontier.iter().any(|&s| {
                self.synset_domains[s as usize]
                    .iter()
                    .any(|d| self.computing_domains.contains(d))
                    || self.computing_domains.contains(&s)
            }) {
                return true;
            }
            let mut next: Vec<i32> = Vec::new();
            for &s in &frontier {
                for &h in &self.synset_hypernyms[s as usize] {
                    if !next.contains(&h) {
                        next.push(h);
                    }
                }
            }
            frontier = next;
            if frontier.is_empty() {
                return false;
            }
        }
        false
    }
}
