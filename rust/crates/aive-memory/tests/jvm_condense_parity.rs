//! The consolidation passes against the Kotlin ones, transcribed into Java (`scripts/gen-jvm-memory-condense-fixture.java`):
//! the claim signature, the contrast tokenizer and `between`, bridge terms, `settles`, the condensation clusters (both
//! modes) and the bridge folds with their batch. Results are compared whole, ORDER included.

use std::collections::{BTreeSet, HashSet};

use aive_memory::consolidate::claim::claim_signature;
use aive_memory::consolidate::condense::{
    bridge_batch, bridge_folds, condensation_clusters, CondensationInputs,
};
use aive_memory::consolidate::contrast::{
    between, bridge_terms, bridges, contrasts, frame_share, settles, states_fillers, states_side,
    tokens,
};
use aive_memory::consolidate::model::{Bank, Edge, Episode, Node, NodeKind, Policy, Relation};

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

fn kind(name: &str) -> NodeKind {
    match name {
        "Context" => NodeKind::Context,
        "NounTag" => NodeKind::NounTag,
        "VerbTag" => NodeKind::VerbTag,
        "Phrase" => NodeKind::Phrase,
        "Summary" => NodeKind::Summary,
        "Category" => NodeKind::Category,
        "Frame" => NodeKind::Frame,
        other => panic!("unknown kind {other}"),
    }
}

fn relation(name: &str) -> Relation {
    match name {
        "SimilarTo" => Relation::SimilarTo,
        "Supersedes" => Relation::Supersedes,
        "CondensedFrom" => Relation::CondensedFrom,
        "Diverges" => Relation::Diverges,
        other => panic!("unknown relation {other}"),
    }
}

fn f(bits: &str) -> f32 {
    f32::from_bits(bits.parse::<i32>().unwrap() as u32)
}

fn ids(nodes: &[Node]) -> Vec<String> {
    nodes.iter().map(|n| n.id.clone()).collect()
}

fn slots(words: &mut std::slice::Iter<&str>, count: usize) -> Vec<(Vec<String>, Vec<String>)> {
    (0..count)
        .map(|_| {
            let l = list(words.next().unwrap());
            let r = list(words.next().unwrap());
            (l, r)
        })
        .collect()
}

#[test]
fn the_condensation_passes_match_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_memory_condense_fixture.txt");
    let mut lines = fixture.lines().peekable();
    let (
        mut sigs,
        mut toks,
        mut pairs,
        mut contrasted,
        mut banks,
        mut cluster_lists,
        mut settled_lists,
        mut bridge_clusters,
    ) = (0, 0, 0, 0, 0, 0, 0, 0);
    while let Some(line) = lines.next() {
        let w: Vec<&str> = line.split(' ').collect();
        match w[0] {
            "SIG" => {
                let text = dec(w[1]);
                let signature = claim_signature(&text);
                assert_eq!(signature.negated, w[2] == "1", "negation of {text:?}");
                let expected: BTreeSet<String> = list(w[3]).into_iter().collect();
                assert_eq!(signature.values, expected, "values of {text:?}");
                sigs += 1;
            }
            "TOK" => {
                let text = dec(w[1]);
                let got = tokens(&text);
                assert_eq!(
                    got.len(),
                    w[2].parse::<usize>().unwrap(),
                    "token count of {text:?}"
                );
                for (token, field) in got.iter().zip(&w[3..]) {
                    let p: Vec<&str> = field.split(',').collect();
                    assert_eq!(
                        (token.raw.as_str(), token.norm.as_str()),
                        (dec(p[0]).as_str(), dec(p[1]).as_str()),
                        "tokens of {text:?}"
                    );
                    let flags: Vec<bool> = p[2].chars().map(|c| c == '1').collect();
                    assert_eq!(
                        vec![token.content, token.filler, token.negation],
                        flags,
                        "flags of {:?} in {text:?}",
                        token.raw
                    );
                }
                toks += 1;
            }
            "BTW" => {
                let (a, b) = (dec(w[1]), dec(w[2]));
                let got = between(&a, &b, None);
                let mut rest = w[3..].iter();
                let present = *rest.next().unwrap() == "1";
                assert_eq!(got.is_some(), present, "contrast of {a:?} and {b:?}");
                if let Some(c) = got {
                    contrasted += 1;
                    let mut next = || dec(rest.next().unwrap());
                    assert_eq!(
                        (
                            c.frame_key.clone(),
                            c.frame_text.clone(),
                            c.subject.clone(),
                            c.left_filler.clone(),
                            c.right_filler.clone()
                        ),
                        (next(), next(), next(), next(), next()),
                        "{a:?} / {b:?}"
                    );
                    assert_eq!(
                        (c.left_filler_text.clone(), c.right_filler_text.clone()),
                        (next(), next())
                    );
                    let n: usize = rest.next().unwrap().parse().unwrap();
                    assert_eq!(c.slots.len(), n);
                    for (slot, (l, r)) in c.slots.iter().zip(slots(&mut rest, n)) {
                        assert_eq!((&slot.left, &slot.right), (&l, &r));
                    }
                    let terms = bridge_terms(&c.frame_key, &c.left_filler, &c.right_filler);
                    match *rest.next().unwrap() {
                        "N" => assert!(terms.is_none(), "bridge terms of {a:?} / {b:?}"),
                        "T" => {
                            let terms = terms.clone().expect("bridge terms");
                            assert_eq!(terms.frame, list(rest.next().unwrap()));
                            let n: usize = rest.next().unwrap().parse().unwrap();
                            assert_eq!(terms.slots, slots(&mut rest, n));
                        }
                        other => panic!("terms marker {other}"),
                    }
                    let m = dec(rest.next().unwrap());
                    match *rest.next().unwrap() {
                        "N" => {}
                        flags => {
                            let terms = terms.unwrap();
                            let bits: u64 = rest.next().unwrap().parse::<i64>().unwrap() as u64;
                            let got = format!(
                                "{}{}{}",
                                bridges(&terms, &m) as u8,
                                states_side(&terms, &m) as u8,
                                states_fillers(&terms, &m) as u8
                            );
                            assert_eq!(got, flags, "bridge flags for {m:?}");
                            assert_eq!(
                                frame_share(&terms, &m).to_bits(),
                                bits,
                                "frame share for {m:?}"
                            );
                        }
                    }
                }
                let flags = rest.next().unwrap();
                assert_eq!(
                    format!(
                        "{}{}{}",
                        contrasts(&a, &b, None) as u8,
                        settles(&a, &b, None) as u8,
                        settles(&b, &a, None) as u8
                    ),
                    *flags,
                    "{a:?} / {b:?}"
                );
                pairs += 1;
            }
            "BANK" => {
                let (n_eps, n_nodes, n_edges): (usize, usize, usize) = (
                    w[1].parse().unwrap(),
                    w[2].parse().unwrap(),
                    w[3].parse().unwrap(),
                );
                let protected: HashSet<String> = list(w[4]).into_iter().collect();
                let project = (w[5] != "N").then(|| dec(w[5]));
                let mut bank = Bank::default();
                for _ in 0..n_eps {
                    let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
                    bank.episodes.push(Episode {
                        id: dec(p[1]),
                        project_id: (p[2] != "N").then(|| dec(p[2])),
                        created_at: p[3].parse().unwrap(),
                        has_deliberation: false,
                        ..Default::default()
                    });
                }
                for _ in 0..n_nodes {
                    let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
                    let mut node =
                        Node::new(&dec(p[1]), kind(p[2]), &dec(p[3]), p[5].parse().unwrap());
                    node.source_episode_ids = list(p[4]);
                    node.salience = f(p[6]);
                    node.confidence = f(p[7]);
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
                    let n: usize = p[7].parse().unwrap();
                    for k in 0..n {
                        edge.metadata.insert(dec(p[8 + 2 * k]), dec(p[9 + 2 * k]));
                    }
                    bank.edges.push(edge);
                }
                let policy = Policy::default();
                let inputs = CondensationInputs::from_bank(&bank, &policy);
                for mode in 0..2 {
                    let head: Vec<&str> = lines.next().unwrap().split(' ').collect();
                    assert_eq!(head[0], "CLU");
                    let count: usize = head[2].parse().unwrap();
                    let got: Vec<Vec<Node>> = condensation_clusters(
                        &inputs,
                        &policy,
                        &protected,
                        project.as_deref(),
                        mode == 1,
                        None,
                    )
                    .collect();
                    assert_eq!(got.len(), count, "cluster count, mode {mode}, bank {banks}");
                    for cluster in got {
                        let expected = list(lines.next().unwrap().strip_prefix("C ").unwrap());
                        assert_eq!(
                            ids(&cluster),
                            expected,
                            "cluster, mode {mode}, bank {banks}"
                        );
                        if !cluster.is_empty() {
                            if mode == 0 {
                                cluster_lists += 1
                            } else {
                                settled_lists += 1
                            }
                        }
                    }
                }
                for episode in &bank.episodes {
                    let head: Vec<&str> = lines.next().unwrap().split(' ').collect();
                    assert_eq!((head[0], dec(head[1])), ("BRG", episode.id.clone()));
                    let got =
                        bridge_folds(&bank, &policy, &episode.id, &protected, project.as_deref());
                    assert_eq!(
                        got.len(),
                        head[2].parse::<usize>().unwrap(),
                        "bridge count, episode {}, bank {banks}",
                        episode.id
                    );
                    for cluster in got {
                        let line = lines.next().unwrap();
                        let (fold, batch) = line.split_once(" | ").unwrap();
                        let p: Vec<&str> = fold.split(' ').collect();
                        assert_eq!(dec(p[1]), cluster.bridge.id);
                        assert_eq!(
                            list(p[2]),
                            ids(&cluster.members),
                            "bridge members, bank {banks}"
                        );
                        assert_eq!(list(p[3]), cluster.terms.frame);
                        let n: usize = p[4].parse().unwrap();
                        let mut rest = p[5..].iter();
                        assert_eq!(slots(&mut rest, n), cluster.terms.slots);
                        let out = bridge_batch(&cluster.members, &cluster.bridge.text, 12345);
                        let q: Vec<&str> = batch.split(' ').collect();
                        let node = &out.nodes[0];
                        assert_eq!(dec(q[0]), node.id);
                        assert_eq!(list(q[1]), node.source_episode_ids);
                        assert_eq!(
                            (f(q[2]).to_bits(), f(q[3]).to_bits()),
                            (node.salience.to_bits(), node.confidence.to_bits())
                        );
                        assert_eq!(dec(q[4]), node.metadata["folded"]);
                        assert_eq!(out.edges.len(), cluster.members.len());
                        bridge_clusters += 1;
                    }
                }
                assert_eq!(lines.next(), Some("END"));
                banks += 1;
            }
            other => panic!("unknown fixture line {other}"),
        }
    }
    // The fixture must exercise what it claims to.
    assert!(
        sigs >= 200 && toks >= 200 && pairs >= 600 && contrasted >= 80 && banks >= 100,
        "{sigs} {toks} {pairs} {contrasted} {banks}"
    );
    assert!(
        cluster_lists >= 20 && settled_lists >= 10 && bridge_clusters >= 30,
        "{cluster_lists} {settled_lists} {bridge_clusters}"
    );
}
