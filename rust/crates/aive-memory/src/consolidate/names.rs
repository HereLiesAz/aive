//! What the graphs say of two names, and of two acts: whether they are the same.
//!
//! The dictionary's graph knows words that share a meaning ("crash", "go down"). The memory graph knows names it holds as alternatives
//! (`Variant`s of one frame: "Postgres" or "MySQL"), which are never one thing. Names that keep the same company are related and not the
//! same (measured: of 60 names hidden under a second name, company found none, and paired "telegram" with "bots"), so company does not
//! decide it; it is what [`super::context`] looks up. What no graph connects stays two things.

use std::collections::{HashMap, HashSet};

use super::language::{Pos, PosTagger, WordNetLexicon};
use super::model::{Bank, NodeKind, Relation};
use super::variant::FILLER_KEY;

/// What sentences are read with.
#[derive(Clone, Copy)]
pub struct Reading<'a> {
    pub tagger: &'a dyn PosTagger,
    pub word_net: &'a dyn WordNetLexicon,
}

impl std::fmt::Debug for Reading<'_> {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Reading").finish_non_exhaustive()
    }
}

/// What a bank's graph and the dictionary say of names.
pub struct Names<'a> {
    word_net: &'a dyn WordNetLexicon,
    alternatives: HashSet<(String, String)>,
}

impl std::fmt::Debug for Names<'_> {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Names")
            .field("alternatives", &self.alternatives.len())
            .finish_non_exhaustive()
    }
}

fn pair(a: &str, b: &str) -> (String, String) {
    if a <= b {
        (a.to_string(), b.to_string())
    } else {
        (b.to_string(), a.to_string())
    }
}

impl<'a> Names<'a> {
    pub fn of(bank: &Bank, word_net: &'a dyn WordNetLexicon) -> Self {
        let fillers: HashMap<&str, String> = bank
            .nodes
            .iter()
            .filter(|n| n.kind == NodeKind::Variant)
            .map(|n| {
                let filler = n.metadata.get(FILLER_KEY).unwrap_or(&n.text);
                (n.id.as_str(), filler.trim().to_lowercase())
            })
            .collect();
        let mut of_frame: HashMap<&str, Vec<&str>> = HashMap::new();
        for edge in &bank.edges {
            if edge.relation == Relation::VariantOf {
                if let Some(filler) = fillers.get(edge.from.as_str()) {
                    of_frame.entry(&edge.to).or_default().push(filler);
                }
            }
        }
        let mut alternatives = HashSet::new();
        for of_one in of_frame.values() {
            for (i, a) in of_one.iter().enumerate() {
                for b in &of_one[i + 1..] {
                    alternatives.insert(pair(a, b));
                }
            }
        }
        Self {
            word_net,
            alternatives,
        }
    }

    /// Whether `a` and `b`, in lower case, name one thing.
    pub fn same_thing(&self, a: &str, b: &str) -> bool {
        if a == b {
            return true;
        }
        if self.alternatives.contains(&pair(a, b)) {
            return false;
        }
        self.share_a_meaning(a, b, Pos::Noun)
    }

    /// Whether `a` and `b`, each a verb with its particle if it has one ("going down"), are one act.
    pub fn same_act(&self, a: &str, b: &str) -> bool {
        a == b || self.share_a_meaning(a, b, Pos::Verb)
    }

    fn share_a_meaning(&self, a: &str, b: &str, pos: Pos) -> bool {
        let meanings = |phrase: &str| -> HashSet<i32> {
            // Only the verb of "going down" is inflected, and only the last word of a name.
            let (before, word, after) = match (pos, phrase.split_once(' ')) {
                (Pos::Verb, Some((verb, particle))) => ("", verb, format!(" {particle}")),
                (Pos::Verb, None) => ("", phrase, String::new()),
                _ => match phrase.rsplit_once(' ') {
                    Some((before, last)) => (before, last, String::new()),
                    None => ("", phrase, String::new()),
                },
            };
            let mut bases = self.word_net.base_forms(word, pos);
            bases.push(word.to_string());
            bases
                .iter()
                .map(|base| format!("{before} {base}{after}").trim().to_string())
                .flat_map(|lemma| self.word_net.senses(&lemma, pos))
                .collect()
        };
        !meanings(a).is_disjoint(&meanings(b))
    }
}

#[cfg(test)]
pub(super) mod tests {
    use super::super::language::WordNet;
    use super::super::model::{Edge, Node};
    use super::*;

    /// A dictionary of two meanings: to crash is to go down, and here a server is a backend.
    pub(crate) struct Dictionary;

    impl WordNet for Dictionary {
        fn parts_of_speech(&self, _: &str) -> String {
            String::new()
        }
    }

    impl WordNetLexicon for Dictionary {
        fn senses(&self, lemma: &str, pos: Pos) -> Vec<i32> {
            match (lemma, pos) {
                ("crash" | "go down", Pos::Verb) => vec![7],
                ("server" | "backend", Pos::Noun) => vec![8],
                _ => Vec::new(),
            }
        }
        fn contains(&self, lemma: &str, pos: Pos) -> bool {
            !self.senses(lemma, pos).is_empty()
        }
        fn base_forms(&self, word: &str, _: Pos) -> Vec<String> {
            match word {
                "crashes" => vec!["crash".into()],
                "going" => vec!["go".into()],
                _ => Vec::new(),
            }
        }
        fn lemmas(&self, _: i32) -> Vec<String> {
            Vec::new()
        }
        fn hypernyms(&self, _: i32) -> Vec<i32> {
            Vec::new()
        }
        fn derivations(&self, _: i32) -> Vec<i32> {
            Vec::new()
        }
        fn lexname(&self, _: i32) -> String {
            String::new()
        }
        fn is_computing(&self, _: i32) -> bool {
            false
        }
    }

    /// A bank that holds these names as alternatives.
    pub(crate) fn alternatives(of: &[&str]) -> Bank {
        let mut bank = Bank::default();
        for name in of {
            let mut node = Node::new(&format!("v:{name}"), NodeKind::Variant, name, 0);
            node.metadata.insert(FILLER_KEY.into(), (*name).into());
            bank.nodes.push(node);
            bank.edges.push(Edge::new(
                &format!("of:{name}"),
                &format!("v:{name}"),
                "frame",
                Relation::VariantOf,
                1.0,
                0,
            ));
        }
        bank
    }

    #[test]
    fn names_that_share_a_meaning_are_one_thing() {
        let bank = Bank::default();
        let names = Names::of(&bank, &Dictionary);
        assert!(names.same_thing("server", "backend"));
        assert!(!names.same_thing("server", "phone"));
    }

    #[test]
    fn names_the_graph_holds_as_alternatives_are_two_things() {
        let bank = alternatives(&["server", "backend"]);
        assert!(!Names::of(&bank, &Dictionary).same_thing("server", "backend"));
    }

    #[test]
    fn acts_that_share_a_meaning_in_the_dictionary_are_one_act() {
        let bank = Bank::default();
        let names = Names::of(&bank, &Dictionary);
        assert!(names.same_act("crashes", "going down"));
        assert!(!names.same_act("crashes", "going"));
    }
}
