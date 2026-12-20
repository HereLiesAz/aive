//! The engine's contrast step and variant register against the Kotlin ones, transcribed into Java
//! (`scripts/gen-jvm-memory-variant-fixture.java`): `mutationFor`, `mergeMutationFor` and the attestation metadata, order included. The
//! banks carry no action steps (the action fold is a later slice); some carry action sections, so the "both come from an action: no
//! contrast" path runs.

use std::collections::{BTreeMap, HashSet};

use aive_memory::consolidate::condense::Batch;
use aive_memory::consolidate::model::{Bank, Edge, Episode, Node, NodeKind, Relation};
use aive_memory::consolidate::variant::{merge_mutation_for, mutation_for, ActionSteps, NoActions};

fn dec(h: &str) -> String {
    let hex = h.strip_prefix('h').expect("a hex string starts with h");
    let bytes: Vec<u8> = (0..hex.len() / 2)
        .map(|i| u8::from_str_radix(&hex[2 * i..2 * i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
}

fn opt(h: &str) -> Option<String> {
    (h != "N").then(|| dec(h))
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

fn kind(name: &str) -> NodeKind {
    match name {
        "Context" => NodeKind::Context,
        "NounTag" => NodeKind::NounTag,
        "Phrase" => NodeKind::Phrase,
        "Summary" => NodeKind::Summary,
        "Frame" => NodeKind::Frame,
        "Variant" => NodeKind::Variant,
        other => panic!("unknown kind {other}"),
    }
}

fn relation(name: &str) -> Relation {
    match name {
        "Supersedes" => Relation::Supersedes,
        "Diverges" => Relation::Diverges,
        "VariantOf" => Relation::VariantOf,
        "Attests" => Relation::Attests,
        other => panic!("unknown relation {other}"),
    }
}

fn meta(words: &[&str], at: usize) -> BTreeMap<String, String> {
    let n: usize = words[at].parse().unwrap();
    (0..n)
        .map(|k| (dec(words[at + 1 + 2 * k]), dec(words[at + 2 + 2 * k])))
        .collect()
}

/// Banks that carry action sections but no step: `ActionFold.stepsOf` finds none of these texts canonical.
struct SectionsOnly(HashSet<String>);

impl ActionSteps for SectionsOnly {
    fn sections(&self) -> &HashSet<String> {
        &self.0
    }
    fn contrast(
        &self,
        _left: &str,
        _right: &str,
    ) -> Option<Option<aive_memory::consolidate::contrast::Contrast>> {
        None
    }
}

fn check(got: &Batch, head: &[&str], lines: &mut std::str::Lines, what: &str) {
    assert_eq!(
        (got.nodes.len(), got.edges.len()),
        (head[0].parse().unwrap(), head[1].parse().unwrap()),
        "{what}: counts"
    );
    for node in &got.nodes {
        let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
        assert_eq!(
            (node.id.clone(), node.text.clone(), node.created_at),
            (dec(p[1]), dec(p[3]), p[4].parse().unwrap()),
            "{what}"
        );
        assert_eq!(node.kind, kind(p[2]), "{what}");
        assert_eq!(
            node.metadata,
            meta(&p, 5),
            "{what}: metadata of {}",
            node.id
        );
    }
    for edge in &got.edges {
        let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
        assert_eq!(
            (edge.id.clone(), edge.from.clone(), edge.to.clone()),
            (dec(p[1]), dec(p[2]), dec(p[3])),
            "{what}"
        );
        assert_eq!(
            (edge.relation, edge.weight.to_bits(), edge.created_at),
            (relation(p[4]), f(p[5]).to_bits(), p[6].parse().unwrap()),
            "{what}"
        );
        assert_eq!(
            edge.metadata,
            meta(&p, 7),
            "{what}: metadata of {}",
            edge.id
        );
    }
}

#[test]
fn the_contrast_step_matches_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_memory_variant_fixture.txt");
    let mut lines = fixture.lines();
    let (mut banks, mut written, mut merged) = (0, 0, 0);
    while let Some(line) = lines.next() {
        let w: Vec<&str> = line.split(' ').collect();
        assert_eq!(w[0], "VRB");
        let (n_eps, n_nodes, n_edges): (usize, usize, usize) = (
            w[1].parse().unwrap(),
            w[2].parse().unwrap(),
            w[3].parse().unwrap(),
        );
        let sections: HashSet<String> = list(w[4]).into_iter().collect();
        let mut bank = Bank::default();
        for _ in 0..n_eps {
            let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
            bank.episodes.push(Episode {
                id: dec(p[1]),
                project_id: opt(p[2]),
                created_at: p[3].parse().unwrap(),
                source_session_id: dec(p[4]),
                workflow_run_id: opt(p[5]),
                task_run_id: opt(p[6]),
                role_id: opt(p[7]),
                has_deliberation: false,
            });
        }
        for _ in 0..n_nodes {
            let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
            let mut node = Node::new(&dec(p[1]), kind(p[2]), &dec(p[3]), p[6].parse().unwrap());
            node.source_episode_ids = list(p[4]);
            node.source_section_ids = list(p[5]);
            bank.nodes.push(node);
        }
        for _ in 0..n_edges {
            let p: Vec<&str> = lines.next().unwrap().split(' ').collect();
            bank.edges.push(Edge::new(
                &dec(p[1]),
                &dec(p[2]),
                &dec(p[3]),
                relation(p[4]),
                f(p[5]),
                p[6].parse().unwrap(),
            ));
        }
        let actions: Box<dyn ActionSteps> = if sections.is_empty() {
            Box::new(NoActions::default())
        } else {
            Box::new(SectionsOnly(sections.clone()))
        };
        let episode_ids: Vec<String> = bank.episodes.iter().map(|e| e.id.clone()).collect();
        for episode in &episode_ids {
            let head: Vec<&str> = lines.next().unwrap().split(' ').collect();
            assert_eq!((head[0], dec(head[1])), ("MUT", episode.clone()));
            let now: i64 = head[2].parse().unwrap();
            let got = mutation_for(&bank, episode, now, actions.as_ref());
            check(
                &got,
                &head[3..],
                &mut lines,
                &format!("bank {banks}, episode {episode}"),
            );
            written += got.nodes.len() + got.edges.len();
            let twice: Vec<&str> = lines.next().unwrap().split(' ').collect();
            assert_eq!(twice[0], "TWICE");
            let mut again = bank.clone();
            again.nodes.extend(got.nodes.clone());
            again.edges.extend(got.edges.clone());
            let second = mutation_for(&again, episode, now, actions.as_ref());
            assert_eq!(
                (second.nodes.len(), second.edges.len()),
                (twice[1].parse().unwrap(), twice[2].parse().unwrap()),
                "writing twice, bank {banks}"
            );
        }
        for _ in 0..2 {
            let head: Vec<&str> = lines.next().unwrap().split(' ').collect();
            assert_eq!(head[0], "MRG");
            let (now, k): (i64, usize) = (head[1].parse().unwrap(), head[2].parse().unwrap());
            let sides: Vec<HashSet<String>> = (0..k)
                .map(|i| list(head[3 + i]).into_iter().collect())
                .collect();
            let got = merge_mutation_for(&bank, &sides, now, actions.as_ref());
            check(
                &got,
                &head[3 + k..],
                &mut lines,
                &format!("bank {banks}, merge"),
            );
            merged += got.nodes.len() + got.edges.len();
        }
        assert_eq!(lines.next(), Some("END"));
        banks += 1;
    }
    assert!(
        banks >= 50 && written >= 300 && merged >= 100,
        "{banks} {written} {merged}"
    );
}
