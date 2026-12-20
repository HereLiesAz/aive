//! The size-budget passes against the Kotlin ones, transcribed into Java (`scripts/gen-jvm-memory-rewrite-fixture.java`): the S-curve,
//! `memorySentences`, `compress`, `fit`, version metadata and the detail spill, associative strength, time ranges and valid time, and the
//! engine's `Supersedes` / inherited-marker edges that follow a fold, with the real retention weight (the salience filter).

use std::collections::BTreeMap;

use aive_memory::consolidate::condense::Batch;
use aive_memory::consolidate::kt::stable_hash;
use aive_memory::consolidate::model::{Bank, Edge, Episode, Node, NodeKind, Relation};
use aive_memory::consolidate::rewrite::{
    condensation_engine_edges, contributor_states, fit, fit_condensation, kt_double_to_string,
    memory_rewrite_limit, memory_size_budget, weigher,
};
use aive_memory::consolidate::salience::{
    collapse_repeated_lines, idf, is_tool_noise, jaccard, line_template, looks_strongly_technical,
    score, shingles, terms,
};
use aive_memory::consolidate::sentences::memory_sentences;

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

fn f(bits: &str) -> f32 {
    f32::from_bits(bits.parse::<i32>().unwrap() as u32)
}

fn relation(name: &str) -> Relation {
    match name {
        "SimilarTo" => Relation::SimilarTo,
        "AssociatedWith" => Relation::AssociatedWith,
        "Supersedes" => Relation::Supersedes,
        "Diverges" => Relation::Diverges,
        "Attests" => Relation::Attests,
        "Deliberates" => Relation::Deliberates,
        other => panic!("unknown relation {other}"),
    }
}

/// `count (key value)*` starting at `at`; returns the map.
fn meta(words: &[&str], at: usize) -> BTreeMap<String, String> {
    let n: usize = words[at].parse().unwrap();
    (0..n)
        .map(|k| (dec(words[at + 1 + 2 * k]), dec(words[at + 2 + 2 * k])))
        .collect()
}

#[test]
fn the_size_budget_passes_match_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_memory_rewrite_fixture.txt");
    let mut lines = fixture.lines();
    let (mut saliences, mut collapses) = (0, 0);
    let (mut sentences, mut doubles, mut curves, mut cases, mut spills, mut edges_seen) =
        (0, 0, 0, 0, 0, 0);
    while let Some(line) = lines.next() {
        let w: Vec<&str> = line.split(' ').collect();
        match w[0] {
            "SEN" => {
                assert_eq!(
                    memory_sentences(&dec(w[1])),
                    list(w[2]),
                    "sentences of {:?}",
                    dec(w[1])
                );
                sentences += 1;
            }
            "DBL" => {
                let value = f64::from_bits(w[1].parse::<i64>().unwrap() as u64);
                assert_eq!(
                    kt_double_to_string(value),
                    w[2],
                    "Double.toString of {value:e}"
                );
                doubles += 1;
            }
            "CUR" => {
                let pass = f64::from_bits(w[2].parse::<i64>().unwrap() as u64);
                assert_eq!(
                    memory_size_budget(w[1].parse().unwrap(), pass),
                    w[3].parse::<i32>().unwrap(),
                    "budget of {} at {pass}",
                    w[1]
                );
                curves += 1;
            }
            "SAL" => {
                let text = dec(w[1]);
                let kind = (w[2] != "N").then_some(w[2]);
                let prompt = list(w[3]);
                let (dup, position): (usize, f32) = (w[4].parse().unwrap(), f(w[5]));
                let got = score(
                    &text,
                    kind,
                    &prompt,
                    &idf(std::slice::from_ref(&text)),
                    dup,
                    position,
                );
                assert_eq!(
                    got.score.to_bits(),
                    f(w[6]).to_bits(),
                    "score of {text:?} with prompt {prompt:?}"
                );
                assert_eq!(
                    looks_strongly_technical(&text),
                    w[7] == "1",
                    "technical {text:?}"
                );
                saliences += 1;
            }
            "COL" => {
                let text = dec(w[1]);
                let (collapsed, dropped) = collapse_repeated_lines(&text);
                assert_eq!(
                    (collapsed, dropped),
                    (dec(w[2]), w[3].parse::<usize>().unwrap()),
                    "collapse of {text:?}"
                );
                assert_eq!(is_tool_noise(&text), w[4] == "1", "tool noise {text:?}");
                let templates: Vec<String> = aive_memory::consolidate::salience::kt_lines(&text)
                    .iter()
                    .map(|l| line_template(l))
                    .collect();
                assert_eq!(templates, list(w[5]), "templates of {text:?}");
                collapses += 1;
            }
            "SHG" => {
                let (a, b) = (dec(w[1]), dec(w[2]));
                let mine = shingles(&a);
                let mut sorted: Vec<String> = mine.iter().cloned().collect();
                sorted.sort();
                let mut want = list(w[3]);
                want.sort();
                assert_eq!(sorted, want, "shingles of {a:?}");
                assert_eq!(
                    jaccard(&mine, &shingles(&b)).to_bits(),
                    w[4].parse::<i64>().unwrap() as u64,
                    "jaccard"
                );
                assert_eq!(terms(&a), list(w[5]), "terms of {a:?}");
            }
            "RWB" => {
                let (n_eps, n_nodes, n_edges): (usize, usize, usize) = (
                    w[1].parse().unwrap(),
                    w[2].parse().unwrap(),
                    w[3].parse().unwrap(),
                );
                let mut bank = Bank::default();
                for _ in 0..n_eps {
                    let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
                    bank.episodes.push(Episode {
                        id: dec(p[1]),
                        project_id: Some(dec(p[2])),
                        created_at: p[3].parse().unwrap(),
                        has_deliberation: p[4] == "1",
                        ..Default::default()
                    });
                }
                for _ in 0..n_nodes {
                    let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
                    let mut node = Node::new(
                        &dec(p[1]),
                        NodeKind::Context,
                        &dec(p[2]),
                        p[4].parse().unwrap(),
                    );
                    node.source_episode_ids = list(p[3]);
                    node.valid_from = p[5].parse().unwrap();
                    node.salience = f(p[6]);
                    node.confidence = f(p[7]);
                    node.metadata = meta(&p, 8);
                    bank.nodes.push(node);
                }
                for _ in 0..n_edges {
                    let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
                    let mut edge = Edge::new(
                        &dec(p[1]),
                        &dec(p[2]),
                        &dec(p[3]),
                        relation(p[4]),
                        f(p[5]),
                        p[6].parse().unwrap(),
                    );
                    edge.metadata = meta(&p, 7);
                    bank.edges.push(edge);
                }
                let c: Vec<&str> = lines.next().unwrap().split(' ').collect();
                assert_eq!(c[0], "RWC");
                let (sources, text) = (list(c[1]), dec(c[2]));

                let limit = lines
                    .next()
                    .unwrap()
                    .strip_prefix("LIM ")
                    .unwrap()
                    .to_string();
                let states = contributor_states(&bank, &sources);
                if limit == "-" {
                    assert!(states.is_empty(), "case {cases}");
                } else {
                    assert_eq!(
                        memory_rewrite_limit(&states),
                        limit.parse::<i32>().unwrap(),
                        "limit, case {cases}"
                    );
                }

                let comp: Vec<&str> = lines.next().unwrap().split(' ').collect();
                let weight = weigher(&bank, &sources);
                let fitted = fit(&bank, &text, &sources, &weight);
                assert_eq!(fitted.text, dec(comp[1]), "fitted text, case {cases}");
                assert_eq!(
                    fitted.dropped,
                    list(comp[2]),
                    "dropped sentences, case {cases}"
                );

                let ver_line = lines.next().unwrap();
                let (ver, spill) = ver_line
                    .split_once(" SPILL ")
                    .map_or((ver_line, None), |(v, s)| (v, Some(s)));
                let v: Vec<&str> = ver.split(' ').collect();
                let mut generalized = Node::new(
                    &format!("bridge:{}", stable_hash(&sources.join("|"))),
                    NodeKind::Context,
                    &text,
                    777,
                );
                generalized.source_episode_ids = vec!["ep0".into()];
                generalized
                    .metadata
                    .insert("semanticSource".into(), "bridge-fold".into());
                let folded = fit_condensation(
                    &bank,
                    &sources,
                    Batch {
                        nodes: vec![generalized.clone()],
                        edges: Vec::new(),
                    },
                    &weight,
                );
                let version = &folded.nodes[0];
                assert_eq!(version.text, dec(v[1]), "version text, case {cases}");
                let n: usize = v[2].parse().unwrap();
                assert_eq!(
                    version.metadata,
                    meta(&v, 2),
                    "version metadata, case {cases}"
                );
                assert_eq!(
                    version.valid_from,
                    v[3 + 2 * n].parse::<i64>().unwrap(),
                    "valid from, case {cases}"
                );
                match spill {
                    Some(s) => {
                        let s: Vec<&str> = s.split(' ').collect();
                        assert_eq!(folded.nodes.len(), 2);
                        assert_eq!(
                            (folded.nodes[1].id.clone(), folded.nodes[1].text.clone()),
                            (dec(s[0]), dec(s[1]))
                        );
                        assert_eq!(folded.edges.len(), 1);
                        spills += 1;
                    }
                    None => assert_eq!(folded.nodes.len(), 1, "no spill, case {cases}"),
                }

                let head: Vec<&str> = lines.next().unwrap().split(' ').collect();
                assert_eq!(head[0], "EDGES");
                let engine = condensation_engine_edges(&bank, &sources, &generalized);
                assert_eq!(
                    engine.len(),
                    head[1].parse::<usize>().unwrap(),
                    "engine edge count, case {cases}"
                );
                for edge in &engine {
                    let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
                    assert_eq!(
                        (edge.id.clone(), edge.from.clone(), edge.to.clone()),
                        (dec(p[1]), dec(p[2]), dec(p[3])),
                        "case {cases}"
                    );
                    assert_eq!(format!("{:?}", edge.relation), p[4]);
                    assert_eq!(
                        (edge.weight.to_bits(), edge.created_at),
                        (f(p[5]).to_bits(), p[6].parse::<i64>().unwrap())
                    );
                    assert_eq!(edge.metadata, meta(&p, 7), "edge metadata, case {cases}");
                    edges_seen += 1;
                }
                assert_eq!(lines.next(), Some("END"));
                cases += 1;
            }
            other => panic!("unknown fixture line {other}"),
        }
    }
    assert!(
        sentences >= 100
            && saliences >= 100
            && collapses >= 100
            && doubles >= 150
            && curves >= 300
            && cases >= 100
            && spills >= 50
            && edges_seen >= 300,
        "{sentences} {doubles} {curves} {cases} {spills} {edges_seen}"
    );
}
