//! The text-analysis half of the memory clerks against the Kotlin ones, transcribed into Java (`scripts/gen-jvm-memory-section-fixture.java`):
//! sectioning (typed blocks, the size split, TextTiling), the Sectioner and Salience clerks, MinHash candidates, the similarity measures, and the
//! technical lexicon, which the generator reads from the Kotlin source itself. Results are compared whole, ORDER included.

use std::collections::{BTreeMap, BTreeSet};

use aive_memory::consolidate::clerks::{Stage, WorkItem, WorkPacket};
use aive_memory::consolidate::kt::java_hash_code;
use aive_memory::consolidate::language::{Pos, WordNet};
use aive_memory::consolidate::lexicon;
use aive_memory::consolidate::minhash;
use aive_memory::consolidate::salience::idf;
use aive_memory::consolidate::section::{section_blocks, BlockType};
use aive_memory::consolidate::similarity;
use aive_memory::consolidate::synthesis::text_similarity;
use aive_memory::consolidate::text_clerks::{salience_filter, sectioner};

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

fn meta(words: &[&str]) -> BTreeMap<String, String> {
    let n: usize = words[0].parse().unwrap();
    (0..n)
        .map(|k| (dec(words[1 + 2 * k]), dec(words[2 + 2 * k])))
        .collect()
}

fn kind(name: &str) -> BlockType {
    match name {
        "Heading" => BlockType::Heading,
        "Fence" => BlockType::Fence,
        "StackTrace" => BlockType::StackTrace,
        "Diff" => BlockType::Diff,
        "Log" => BlockType::Log,
        "ListItems" => BlockType::ListItems,
        "Table" => BlockType::Table,
        "Quote" => BlockType::Quote,
        "Paragraph" => BlockType::Paragraph,
        other => panic!("unknown block type {other}"),
    }
}

/// The generator's stand-in lexicon: a word is known unless its Java hash is a multiple of three.
struct StandIn;
impl WordNet for StandIn {
    fn parts_of_speech(&self, word: &str) -> String {
        if java_hash_code(word).rem_euclid(3) != 0 {
            "n".into()
        } else {
            String::new()
        }
    }
}

fn read_items<'a>(lines: &mut impl Iterator<Item = &'a str>, n: usize) -> Vec<WorkItem> {
    (0..n)
        .map(|_| {
            let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
            assert_eq!(p[0], "ITEM");
            WorkItem {
                id: dec(p[1]),
                kind: dec(p[2]),
                text: dec(p[3]),
                metadata: meta(&p[4..]),
            }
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

#[test]
fn the_text_analysis_matches_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_memory_section_fixture.txt");
    // A line starting with `#` is a note (`de-Java'd: was ...`), not data.
    let mut lines = fixture.lines().filter(|l| !l.starts_with('#'));
    let (mut nouns, mut verbs) = (BTreeSet::new(), BTreeSet::new());
    let (mut blocks_n, mut sections_n, mut nodes_n, mut mh_n, mut sim_n) = (0, 0, 0, 0, 0);
    while let Some(line) = lines.next() {
        let w: Vec<&str> = line.split(' ').collect();
        match w[0] {
            "NOUN" | "VERB" => {
                let (lemma, canonical) = (dec(w[1]), dec(w[2]));
                let pos = if w[0] == "NOUN" { Pos::Noun } else { Pos::Verb };
                let term = lexicon::lookup(&lemma, pos).unwrap_or_else(|| panic!("{lemma}"));
                assert_eq!(
                    (
                        term.canonical.clone(),
                        term.synonyms.clone(),
                        term.broader.clone()
                    ),
                    (canonical, list(w[3]), list(w[4])),
                    "{lemma}"
                );
                if pos == Pos::Noun {
                    &mut nouns
                } else {
                    &mut verbs
                }
                .insert(lemma);
            }
            "ACR" => assert_eq!(lexicon::acronym(&dec(w[1])), Some(dec(w[2]).as_str())),
            "EXT" => assert_eq!(lexicon::extension(&dec(w[1])), Some(dec(w[2]).as_str())),
            "PHR" => assert!(lexicon::is_phrasal_verb(&dec(w[1]))),
            "BLK" => {
                let doc = dec(w[1]);
                let (max, min, n): (usize, usize, usize) = (
                    w[2].parse().unwrap(),
                    w[3].parse().unwrap(),
                    w[4].parse().unwrap(),
                );
                let got = section_blocks(&doc, max, min);
                assert_eq!(got.len(), n, "block count of {doc:?} at {max}/{min}");
                for block in got {
                    let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
                    assert_eq!(
                        (block.kind, block.text.clone()),
                        (kind(p[0]), dec(p[1])),
                        "{doc:?} at {max}/{min}"
                    );
                    blocks_n += 1;
                }
            }
            "SECIN" => {
                let items = read_items(&mut lines, w[1].parse().unwrap());
                let got = sectioner(&packet(Stage::Sectioning, items));
                let head: Vec<&str> = lines.next().unwrap().split(' ').collect();
                assert_eq!(head[0], "SECOUT");
                assert_eq!(got.sections_to_add.len(), head[1].parse::<usize>().unwrap());
                for s in &got.sections_to_add {
                    let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
                    assert_eq!(
                        (
                            s.id.clone(),
                            s.episode_id.clone(),
                            s.source_chunk_ids.clone(),
                            s.ordinal,
                            s.text.clone()
                        ),
                        (
                            dec(p[1]),
                            dec(p[2]),
                            list(p[3]),
                            p[4].parse().unwrap(),
                            dec(p[5])
                        ),
                        "section"
                    );
                    assert_eq!(s.metadata, meta(&p[6..]));
                    sections_n += 1;
                }
            }
            "SALIN" => {
                let items = read_items(&mut lines, w[1].parse().unwrap());
                let stand_in = StandIn;
                let word_net: Option<&dyn WordNet> =
                    (w[2] == "1").then_some(&stand_in as &dyn WordNet);
                let got =
                    salience_filter(&packet(Stage::Salience, items), 1_700_000_000_000, word_net);
                let head: Vec<&str> = lines.next().unwrap().split(' ').collect();
                assert_eq!(head[0], "SALOUT");
                assert_eq!(got.nodes_to_add.len(), head[1].parse::<usize>().unwrap());
                for n in &got.nodes_to_add {
                    let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
                    assert_eq!(
                        (
                            n.id.clone(),
                            n.text.clone(),
                            n.salience.to_bits() as i32,
                            n.source_section_ids.clone()
                        ),
                        (dec(p[1]), dec(p[2]), p[3].parse().unwrap(), vec![dec(p[4])]),
                        "node"
                    );
                    assert_eq!(n.metadata, meta(&p[5..]), "metadata of {}", n.id);
                    assert_eq!((n.created_at, n.confidence), (1_700_000_000_000, 1.0));
                    nodes_n += 1;
                }
            }
            "MH" => {
                let n: usize = w[1].parse().unwrap();
                let rows: Vec<(String, String, Vec<String>)> = (0..n)
                    .map(|_| {
                        let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
                        assert_eq!(p[0], "TXT");
                        (dec(p[1]), dec(p[2]), list(p[3]))
                    })
                    .collect();
                let texts: Vec<(String, String)> = rows
                    .iter()
                    .map(|(i, t, _)| (i.clone(), t.clone()))
                    .collect();
                let got = minhash::candidates(&texts);
                for (id, _, want) in rows {
                    let have: Vec<String> = got
                        .get(&id)
                        .map(|s| s.iter().cloned().collect())
                        .unwrap_or_default();
                    assert_eq!(have, want, "candidates of {id}");
                    mh_n += 1;
                }
            }
            "SIMT" => {
                let (a, b) = (dec(w[1]), dec(w[2]));
                let texts: Vec<String> = dec(w[3]).split('\u{1}').map(String::from).collect();
                let idf = idf(&texts);
                assert_eq!(
                    text_similarity(&a, &b, &idf).to_bits() as i32,
                    w[4].parse::<i32>().unwrap(),
                    "text similarity of {a:?} and {b:?}"
                );
                sim_n += 1;
            }
            "SIMG" => {
                let (l_text, l_meta) = (dec(w[1]), meta(&w[2..]));
                let at = 2 + 1 + 2 * l_meta.len();
                let (r_text, r_meta) = (dec(w[at]), meta(&w[at + 1..]));
                let end = at + 1 + 1 + 2 * r_meta.len();
                let item = |text: String, metadata| {
                    let mut item = WorkItem::new("a", "node:NounTag", &text);
                    item.metadata = metadata;
                    item
                };
                let (l, r) = (item(l_text, l_meta), item(r_text, r_meta));
                assert_eq!(
                    similarity::tags(&l, &r).to_bits() as i32,
                    w[end].parse::<i32>().unwrap(),
                    "tag similarity of {:?} and {:?}",
                    l.text,
                    r.text
                );
                assert_eq!(
                    similarity::jaro_winkler(&l.text, &r.text).to_bits() as i64,
                    w[end + 1].parse::<i64>().unwrap(),
                    "jaro-winkler"
                );
                sim_n += 1;
            }
            "END" => break,
            other => panic!("unknown record {other}"),
        }
    }
    // The lexicon is checked both ways: nothing the Kotlin file registers is missing, nothing else is registered.
    let all_nouns: BTreeSet<String> = lexicon::noun_lemmas()
        .iter()
        .map(|s| s.to_string())
        .collect();
    let all_verbs: BTreeSet<String> = lexicon::verb_lemmas()
        .iter()
        .map(|s| s.to_string())
        .collect();
    assert_eq!((all_nouns, all_verbs), (nouns, verbs));
    assert!(
        blocks_n > 300 && sections_n > 40 && nodes_n > 200 && mh_n > 300 && sim_n > 400,
        "the fixture exercises each part ({blocks_n} {sections_n} {nodes_n} {mh_n} {sim_n})"
    );
}
