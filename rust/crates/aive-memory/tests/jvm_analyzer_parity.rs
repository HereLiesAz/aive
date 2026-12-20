//! The text analysis of the noun and verb clerks against the Kotlin one, transcribed into Java (`scripts/gen-jvm-memory-analyzer-fixture.java`):
//! `MemoryTextAnalyzer`, `MemoryCodeSemantics`, the keyphrase and verb-list rules, the tag clerks and the phrase synthesizer. The part-of-speech
//! tagger weights and WordNet are resources this crate does not load, so the analyzer runs over a small stand-in of each that the fixture
//! describes and this test rebuilds; the comparison is of the analyzer's own logic. Results are compared whole, ORDER included.

use std::collections::{BTreeMap, HashMap, HashSet};

use aive_memory::consolidate::analyzer::{Analyzer, Concept, ConceptKind};
use aive_memory::consolidate::clerks::{Role, Stage, WorkItem, WorkPacket};
use aive_memory::consolidate::code_semantics::extract_code_semantic_hints;
use aive_memory::consolidate::kt::{java_hash_code, len16, lowercase};
use aive_memory::consolidate::language::{Pos, PosTagger, WordNet, WordNetLexicon};
use aive_memory::consolidate::tagging::{keyphrase_importance, keyphrases, noun_tags, verb_tags};
use aive_memory::consolidate::text_clerks::{synthesize_phrases, tag_packet};

fn dec(h: &str) -> String {
    let hex = h.strip_prefix('h').expect("a hex string starts with h");
    let bytes: Vec<u8> = (0..hex.len() / 2)
        .map(|i| u8::from_str_radix(&hex[2 * i..2 * i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
}

fn list(s: &str) -> Vec<String> {
    if s == "-" {
        Vec::new()
    } else {
        s.split(',').map(dec).collect()
    }
}

fn ints(s: &str) -> Vec<i32> {
    if s == "-" {
        Vec::new()
    } else {
        s.split(',').map(|x| x.parse().unwrap()).collect()
    }
}

fn meta(words: &[&str]) -> BTreeMap<String, String> {
    let n: usize = words[0].parse().unwrap();
    (0..n)
        .map(|k| (dec(words[1 + 2 * k]), dec(words[2 + 2 * k])))
        .collect()
}

fn f(bits: &str) -> u32 {
    bits.parse::<i32>().unwrap() as u32
}

struct Synset {
    verb: bool,
    lexname: String,
    lemmas: Vec<String>,
    hypernyms: Vec<i32>,
    derivations: Vec<i32>,
    computing: bool,
}

#[derive(Default)]
struct StandIn {
    synsets: Vec<Synset>,
    nouns: HashMap<String, Vec<i32>>,
    verbs: HashMap<String, Vec<i32>>,
    tag_verbs: HashSet<String>,
    tag_adj: HashSet<String>,
}

const NOUN_RULES: &[(&str, &str)] = &[
    ("s", ""),
    ("ses", "s"),
    ("xes", "x"),
    ("zes", "z"),
    ("ches", "ch"),
    ("shes", "sh"),
    ("men", "man"),
    ("ies", "y"),
];
const VERB_RULES: &[(&str, &str)] = &[
    ("s", ""),
    ("ies", "y"),
    ("es", "e"),
    ("es", ""),
    ("ed", "e"),
    ("ed", ""),
    ("ing", "e"),
    ("ing", ""),
];

impl WordNet for StandIn {
    fn parts_of_speech(&self, _: &str) -> String {
        String::new()
    }
}

impl WordNetLexicon for StandIn {
    fn senses(&self, lemma: &str, pos: Pos) -> Vec<i32> {
        match pos {
            Pos::Noun => self.nouns.get(lemma).cloned().unwrap_or_default(),
            Pos::Verb => self.verbs.get(lemma).cloned().unwrap_or_default(),
            _ => Vec::new(),
        }
    }
    fn contains(&self, lemma: &str, pos: Pos) -> bool {
        match pos {
            Pos::Noun => self.nouns.contains_key(lemma),
            Pos::Verb => self.verbs.contains_key(lemma),
            _ => false,
        }
    }
    fn base_forms(&self, word: &str, pos: Pos) -> Vec<String> {
        let noun = pos == Pos::Noun;
        let lw = lowercase(word);
        let mut out: Vec<String> = Vec::new();
        let add = |s: String, out: &mut Vec<String>| {
            if !out.contains(&s) {
                out.push(s);
            }
        };
        if noun && lw == "children" {
            add("child".into(), &mut out);
        }
        if !noun && lw == "ran" && self.contains("run", Pos::Verb) {
            add("run".into(), &mut out);
        }
        if self.contains(&lw, pos) {
            add(lw.clone(), &mut out);
        }
        for (suffix, ending) in if noun { NOUN_RULES } else { VERB_RULES } {
            if len16(&lw) > suffix.len() && lw.ends_with(suffix) {
                let base = format!("{}{ending}", &lw[..lw.len() - suffix.len()]);
                if self.contains(&base, pos) {
                    add(base, &mut out);
                }
            }
        }
        out
    }
    fn lemmas(&self, synset: i32) -> Vec<String> {
        self.synsets[synset as usize].lemmas.clone()
    }
    fn hypernyms(&self, synset: i32) -> Vec<i32> {
        self.synsets[synset as usize].hypernyms.clone()
    }
    fn derivations(&self, synset: i32) -> Vec<i32> {
        self.synsets[synset as usize].derivations.clone()
    }
    fn lexname(&self, synset: i32) -> String {
        self.synsets[synset as usize].lexname.clone()
    }
    fn is_computing(&self, synset: i32) -> bool {
        self.synsets[synset as usize].computing
    }
}

impl PosTagger for StandIn {
    fn tag(&self, words: &[String]) -> Vec<String> {
        words.iter().map(|w| self.tag_one(w)).collect()
    }
}

impl StandIn {
    fn tag_one(&self, w: &str) -> String {
        if w == "CODE_TOKEN" {
            return "NNP".into();
        }
        let l = lowercase(w);
        let fixed = match l.as_str() {
            "the" | "a" | "an" | "this" | "that" | "these" => "DT",
            "of" | "in" | "on" | "for" | "with" | "from" | "at" | "by" | "into" | "after"
            | "before" => "IN",
            "to" => "TO",
            "and" | "or" | "but" => "CC",
            "not" | "n't" | "never" | "only" => "RB",
            "it" | "they" | "them" | "we" => "PRP",
            "is" => "VBZ",
            "was" | "were" => "VBD",
            "are" => "VBP",
            "be" => "VB",
            "been" => "VBN",
            "being" => "VBG",
            "has" => "VBZ",
            "have" => "VBP",
            "had" | "did" => "VBD",
            "does" => "VBZ",
            "will" | "can" | "should" | "must" => "MD",
            "up" | "down" | "back" | "out" | "off" => "RP",
            "its" => "PRP$",
            "which" => "WDT",
            _ => "",
        };
        if !fixed.is_empty() {
            return fixed.into();
        }
        let mut chars = w.chars();
        let first = chars.next().unwrap();
        if w.chars().count() == 1 && !first.is_alphanumeric() {
            return w.into();
        }
        if l.chars().all(|c| c.is_ascii_digit()) {
            return "CD".into();
        }
        if self.tag_adj.contains(&l) {
            return "JJ".into();
        }
        if self.tag_verbs.contains(&l) {
            return "VB".into();
        }
        let n = len16(&l);
        if n > 4 && l.ends_with("ing") {
            return "VBG".into();
        }
        if n > 3 && l.ends_with("ed") {
            return if java_hash_code(&l).rem_euclid(2) == 0 {
                "VBD"
            } else {
                "VBN"
            }
            .into();
        }
        if l.ends_with("ly") && n > 4 {
            return "RB".into();
        }
        if n > 3 && l.ends_with('s') && !l.ends_with("ss") {
            return if first.is_uppercase() { "NNPS" } else { "NNS" }.into();
        }
        if first.is_uppercase() {
            return "NNP".into();
        }
        "NN".into()
    }
}

fn read_items(lines: &mut std::str::Lines, n: usize) -> Vec<WorkItem> {
    (0..n)
        .map(|_| {
            let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
            assert_eq!(p[0], "ITEM");
            let mut item = WorkItem::new(&dec(p[1]), &dec(p[2]), &dec(p[3]));
            item.metadata = meta(&p[4..]);
            item
        })
        .collect()
}

fn packet(stage: Stage, items: Vec<WorkItem>) -> WorkPacket {
    WorkPacket {
        queue_id: "q1".into(),
        episode_id: "ep1".into(),
        stage,
        packet_key: "k1".into(),
        items,
        neighborhood: Vec::new(),
        instruction: String::new(),
    }
}

fn kind_name(c: &Concept) -> &'static str {
    match c.kind {
        ConceptKind::Entity => "Entity",
        ConceptKind::Action => "Action",
    }
}

#[test]
fn the_text_analysis_matches_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_memory_analyzer_fixture.txt");
    let mut lines = fixture.lines();
    let mut wn = StandIn::default();
    let (mut hints_n, mut imp_n, mut an_n, mut tag_n, mut tag_err, mut phr_n) = (0, 0, 0, 0, 0, 0);
    let (mut concepts_n, mut pairs_n, mut tnodes, mut pnodes) = (0, 0, 0, 0);
    while let Some(line) = lines.next() {
        let w: Vec<&str> = line.split(' ').collect();
        match w[0] {
            "WNS" => wn.synsets.push(Synset {
                verb: w[2] == "v",
                lexname: dec(w[3]),
                lemmas: list(w[4]),
                hypernyms: ints(w[5]),
                derivations: ints(w[6]),
                computing: w[7] == "1",
            }),
            "WNI" => {
                let target = if w[1] == "v" {
                    &mut wn.verbs
                } else {
                    &mut wn.nouns
                };
                target.insert(dec(w[2]), ints(w[3]));
            }
            "TGV" => {
                wn.tag_verbs.insert(dec(w[1]));
            }
            "TGA" => {
                wn.tag_adj.insert(dec(w[1]));
            }
            "HINT" => {
                let text = dec(w[1]);
                let hints = extract_code_semantic_hints(&text);
                assert_eq!(hints.noun_candidates, list(w[2]), "noun hints of {text:?}");
                assert_eq!(hints.verb_candidates, list(w[3]), "verb hints of {text:?}");
                assert_eq!(noun_tags(&text, 6), list(w[4]), "noun tags of {text:?}");
                assert_eq!(verb_tags(&text), list(w[5]), "verb tags of {text:?}");
                assert_eq!(keyphrases(&text, 6), list(w[6]), "keyphrases of {text:?}");
                hints_n += 1;
            }
            "IMP" => {
                let got = keyphrase_importance(&dec(w[1]), &ints(w[2]), w[3].parse().unwrap());
                assert_eq!(
                    got.to_bits() as i64,
                    w[4].parse::<i64>().unwrap(),
                    "importance"
                );
                imp_n += 1;
            }
            "AN" => {
                let text = dec(w[1]);
                let (nc, nv): (usize, usize) = (w[2].parse().unwrap(), w[3].parse().unwrap());
                let analyzer = Analyzer {
                    word_net: &wn,
                    tagger: &wn,
                };
                let got = analyzer.analyze(&text);
                assert_eq!(
                    (got.concepts.len(), got.verb_objects.len()),
                    (nc, nv),
                    "counts for {text:?}"
                );
                for c in &got.concepts {
                    let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
                    assert_eq!(p[0], "CON");
                    assert_eq!(
                        (
                            c.key.clone(),
                            c.text.clone(),
                            kind_name(c),
                            c.aliases.clone(),
                            c.implied_by.map(|b| b.name().to_string()),
                            c.negated,
                            c.confidence.to_bits(),
                            c.sense.clone(),
                        ),
                        (
                            dec(p[1]),
                            dec(p[2]),
                            p[3],
                            list(p[4]),
                            (p[5] != "-").then(|| p[5].to_string()),
                            p[6] == "1",
                            f(p[7]),
                            (p[8] != "N").then(|| dec(p[8])),
                        ),
                        "concept in {text:?}"
                    );
                    concepts_n += 1;
                }
                for v in &got.verb_objects {
                    let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
                    assert_eq!(p[0], "VOB");
                    assert_eq!(
                        (
                            v.action_key.clone(),
                            v.entity_key.clone(),
                            v.text.clone(),
                            v.span.clone(),
                            v.negated,
                            v.sentence.clone(),
                        ),
                        (
                            dec(p[1]),
                            dec(p[2]),
                            dec(p[3]),
                            dec(p[4]),
                            p[5] == "1",
                            dec(p[6])
                        ),
                        "verb-object in {text:?}"
                    );
                    pairs_n += 1;
                }
                an_n += 1;
            }
            "TAGIN" => {
                let items = read_items(&mut lines, w[1].parse().unwrap());
                let noun = w[2] == "1";
                let analyzer = Analyzer {
                    word_net: &wn,
                    tagger: &wn,
                };
                let role = if noun {
                    Role::NounTagger
                } else {
                    Role::VerbTagger
                };
                let got = tag_packet(
                    &packet(Stage::Tags, items),
                    role,
                    1_700_000_000_000,
                    (w[3] == "1").then_some(&analyzer),
                );
                let head: Vec<&str> = lines.next().unwrap().split(' ').collect();
                if head[0] == "TAGERR" {
                    assert!(got.is_err(), "Kotlin throws on a bad node");
                    tag_err += 1;
                    continue;
                }
                let got = got.expect("Kotlin writes the batch");
                assert_eq!(head[0], "TAGOUT");
                assert_eq!(
                    (got.nodes_to_add.len(), got.edges_to_add.len()),
                    (head[1].parse().unwrap(), head[2].parse().unwrap())
                );
                let mut edges = got.edges_to_add.iter();
                let remaining = &mut got.nodes_to_add.iter();
                for node in remaining.by_ref() {
                    let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
                    assert_eq!(p[0], "TNODE");
                    assert_eq!(
                        (
                            node.id.clone(),
                            node.kind.name(),
                            node.text.clone(),
                            node.salience.to_bits(),
                            node.confidence.to_bits(),
                            node.source_episode_ids.clone(),
                            node.source_section_ids.clone(),
                        ),
                        (
                            dec(p[1]),
                            p[2],
                            dec(p[3]),
                            f(p[4]),
                            f(p[5]),
                            list(p[6]),
                            list(p[7])
                        ),
                        "tag node"
                    );
                    assert_eq!(node.metadata, meta(&p[8..]), "metadata of {}", node.id);
                    tnodes += 1;
                    // The edges of this node follow it in the output.
                    while let Some(edge) = edges.clone().next() {
                        if edge.from != node.id {
                            break;
                        }
                        let e = edges.next().unwrap();
                        let q: Vec<&str> = lines.next().unwrap().split(' ').collect();
                        assert_eq!(q[0], "TEDGE");
                        assert_eq!(
                            (
                                e.id.clone(),
                                e.from.clone(),
                                e.to.clone(),
                                e.weight.to_bits()
                            ),
                            (dec(q[1]), dec(q[2]), dec(q[3]), f(q[4])),
                            "tag edge"
                        );
                        assert_eq!(e.metadata, meta(&q[5..]));
                    }
                }
                tag_n += 1;
            }
            "PHRIN" => {
                let items = read_items(&mut lines, w[1].parse().unwrap());
                let got = synthesize_phrases(&packet(Stage::Phrases, items), 1_700_000_000_000)
                    .expect("Kotlin writes the batch");
                let head: Vec<&str> = lines.next().unwrap().split(' ').collect();
                assert_eq!(head[0], "PHROUT");
                assert_eq!(
                    (got.nodes_to_add.len(), got.edges_to_add.len()),
                    (head[1].parse().unwrap(), head[2].parse().unwrap())
                );
                let mut edges = got.edges_to_add.iter();
                for node in &got.nodes_to_add {
                    let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
                    assert_eq!(p[0], "PNODE");
                    assert_eq!(
                        (
                            node.id.clone(),
                            node.text.clone(),
                            node.salience.to_bits(),
                            node.confidence,
                            node.source_episode_ids.clone(),
                            node.source_section_ids.clone(),
                        ),
                        (dec(p[1]), dec(p[2]), f(p[3]), 0.7, list(p[4]), list(p[5])),
                        "phrase node"
                    );
                    assert_eq!(node.metadata, meta(&p[6..]), "metadata of {}", node.id);
                    pnodes += 1;
                    for _ in 0..2 {
                        let e = edges.next().unwrap();
                        let q: Vec<&str> = lines.next().unwrap().split(' ').collect();
                        assert_eq!(q[0], "PEDGE");
                        assert_eq!(
                            (e.id.clone(), e.from.clone(), e.to.clone(), e.weight),
                            (dec(q[1]), dec(q[2]), dec(q[3]), 1.0),
                            "phrase edge"
                        );
                        assert_eq!(e.metadata, meta(&q[4..]));
                    }
                }
                phr_n += 1;
            }
            "END" => break,
            other => panic!("unknown record {other}"),
        }
    }
    assert!(wn.synsets.iter().any(|s| s.verb));
    assert!(
        hints_n >= 100 && imp_n >= 50 && an_n >= 100 && concepts_n > 800 && pairs_n > 80 && tag_n >= 40 && tag_err >= 1 && tnodes > 200 && phr_n >= 40 && pnodes > 20,
        "the fixture exercises each part ({hints_n} {imp_n} {an_n} {concepts_n} {pairs_n} {tag_n} {tag_err} {tnodes} {phr_n} {pnodes})"
    );
}
