//! What the graphs say of two names, and of two acts: whether they are the same.
//!
//! Two graphs answer. The dictionary knows words that share a meaning ("crash", "go down"). The memory graph knows what each name is spoken
//! of with: "server" and "backend" are one thing when each is the other's nearest in the company they keep, and most of it is shared.
//! Names the graph holds as alternatives (`Variant`s of one frame: "Postgres" or "MySQL") are never one thing. What neither graph
//! connects stays two things.

use std::cell::RefCell;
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

/// The names of a bank and what each is spoken of with.
pub struct Names<'a> {
    word_net: &'a dyn WordNetLexicon,
    /// A name, and the other names and acts that stand in a section with it.
    company: HashMap<String, HashSet<usize>>,
    /// The number each name or act goes by in `company`.
    numbers: HashMap<String, usize>,
    alternatives: HashSet<(String, String)>,
    nearest: RefCell<HashMap<String, Option<String>>>,
}

impl std::fmt::Debug for Names<'_> {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Names")
            .field("names", &self.company.len())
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
        let mut numbers: HashMap<String, usize> = HashMap::new();
        let mut in_section: HashMap<&str, HashSet<usize>> = HashMap::new();
        let mut sections_of: HashMap<String, HashSet<&str>> = HashMap::new();
        for node in &bank.nodes {
            if !matches!(node.kind, NodeKind::NounTag | NodeKind::VerbTag) {
                continue;
            }
            let name = node.text.trim().to_lowercase();
            let next = numbers.len();
            let number = *numbers.entry(name.clone()).or_insert(next);
            for section in &node.source_section_ids {
                in_section.entry(section).or_default().insert(number);
                if node.kind == NodeKind::NounTag {
                    sections_of.entry(name.clone()).or_default().insert(section);
                }
            }
        }
        let company = sections_of
            .into_iter()
            .map(|(name, sections)| {
                let own = numbers[&name];
                let with = sections
                    .iter()
                    .flat_map(|s| in_section[s].iter().copied())
                    .filter(|n| *n != own)
                    .collect();
                (name, with)
            })
            .collect();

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
            company,
            numbers,
            alternatives,
            nearest: RefCell::default(),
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
        self.share_a_meaning(a, b, Pos::Noun) || self.keep_the_same_company(a, b)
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

    fn keep_the_same_company(&self, a: &str, b: &str) -> bool {
        let (Some(with_a), Some(with_b)) = (self.company.get(a), self.company.get(b)) else {
            return false;
        };
        let shared = with_a.intersection(with_b).count();
        shared * 2 > with_a.len().max(with_b.len())
            && self.nearest(a).as_deref() == Some(b)
            && self.nearest(b).as_deref() == Some(a)
    }

    /// The name whose company is most like this one's; none when two are equally near, for then the graph does not tell.
    fn nearest(&self, name: &str) -> Option<String> {
        if let Some(found) = self.nearest.borrow().get(name) {
            return found.clone();
        }
        let own = &self.company[name];
        let number = self.numbers[name];
        let mut best: Option<&String> = None;
        let (mut top, mut tied) = (0.0f64, false);
        for (other, with) in &self.company {
            if other == name {
                continue;
            }
            let shared = own.intersection(with).count();
            // Each may stand in the other's company; that is no difference between them.
            let either = own.union(with).count()
                - usize::from(with.contains(&number))
                - usize::from(own.contains(&self.numbers[other]));
            if shared == 0 || either == 0 {
                continue;
            }
            let alike = shared as f64 / either as f64;
            if alike > top {
                (best, top, tied) = (Some(other), alike, false);
            } else if alike == top {
                tied = true;
            }
        }
        let found = best.filter(|_| !tied).cloned();
        self.nearest
            .borrow_mut()
            .insert(name.to_string(), found.clone());
        found
    }
}

#[cfg(test)]
pub(super) mod tests {
    use super::super::language::WordNet;
    use super::super::model::{Edge, Node};
    use super::*;

    /// A dictionary of one meaning: to crash is to go down.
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

    /// Sections, each with the names it holds.
    pub(crate) fn graph(sections: &[&[&str]]) -> Bank {
        let mut bank = Bank::default();
        for (s, names) in sections.iter().enumerate() {
            for name in *names {
                let id = format!("tag:{s}:{name}");
                let mut node = Node::new(&id, NodeKind::NounTag, name, 0);
                node.source_section_ids = vec![format!("s{s}")];
                bank.nodes.push(node);
            }
        }
        bank
    }

    pub(crate) const SERVER_IS_BACKEND: &[&[&str]] = &[
        &["server", "deploy", "logs", "rack"],
        &["backend", "deploy", "logs", "rack"],
        &["phone", "battery", "screen"],
        &["logs", "disk", "screen"],
    ];

    #[test]
    fn names_that_keep_the_same_company_are_one_thing() {
        let bank = graph(SERVER_IS_BACKEND);
        let names = Names::of(&bank, &Dictionary);
        assert!(names.same_thing("server", "backend"));
        assert!(!names.same_thing("server", "phone"));
        assert!(!names.same_thing("server", "never named"));
    }

    #[test]
    fn names_the_graph_holds_as_alternatives_are_two_things() {
        let mut bank = graph(SERVER_IS_BACKEND);
        for name in ["server", "backend"] {
            let mut node = Node::new(&format!("v:{name}"), NodeKind::Variant, name, 0);
            node.metadata.insert(FILLER_KEY.into(), name.into());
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
        assert!(!Names::of(&bank, &Dictionary).same_thing("server", "backend"));
    }

    #[test]
    fn a_graph_that_cannot_tell_which_is_nearest_says_nothing() {
        let bank = graph(&[
            &["server", "logs"],
            &["backend", "logs"],
            &["phone", "logs"],
        ]);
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
