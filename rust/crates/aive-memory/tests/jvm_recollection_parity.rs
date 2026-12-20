//! Recollection linking (`MemoryRecollectionLinker.kt`) against the real Kotlin jar driven from Java
//! (`scripts/gen-jvm-memory-recollection-fixture.java`) over its own `InMemoryMemoryStore`: 400 scenarios of sessions, memories, queue completions
//! and budgeted refreshes, every edge written (id, direction, `f32` bits, timestamp, metadata) in order. The Rust side replays each scenario
//! against a small in-test store with the same compare-and-set commit.

use std::collections::HashSet;

use aive_memory::consolidate::model::{Edge, Node, NodeKind};
use aive_memory::consolidate::recollection::{
    RecollectionEpisode, RecollectionLinker, RecollectionSnapshot,
};

fn dec(h: &str) -> String {
    let hex = h.strip_prefix('h').expect("a hex string starts with h");
    let bytes: Vec<u8> = (0..hex.len() / 2)
        .map(|i| u8::from_str_radix(&hex[2 * i..2 * i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
}

fn hex(s: &str) -> String {
    format!(
        "h{}",
        s.bytes().map(|b| format!("{b:02x}")).collect::<String>()
    )
}

fn kind(name: &str) -> NodeKind {
    match name {
        "Context" => NodeKind::Context,
        "Summary" => NodeKind::Summary,
        "NounTag" => NodeKind::NounTag,
        "Phrase" => NodeKind::Phrase,
        other => panic!("unknown kind {other}"),
    }
}

fn encode_edge(e: &Edge) -> String {
    let meta = if e.metadata.is_empty() {
        "-".to_string()
    } else {
        e.metadata
            .iter()
            .map(|(k, v)| format!("{}={}", hex(k), hex(v)))
            .collect::<Vec<_>>()
            .join(",")
    };
    [
        hex(&e.id),
        hex(&e.from),
        hex(&e.to),
        format!("{:?}", e.relation),
        (e.weight.to_bits() as i32).to_string(),
        e.created_at.to_string(),
        meta,
    ]
    .join(";")
}

/// The store of one scenario: what `InMemoryMemoryStore` keeps of the fields the linker reads, and its revision.
#[derive(Default)]
struct Store {
    revision: i64,
    episodes: Vec<RecollectionEpisode>,
    nodes: Vec<Node>,
    edges: Vec<Edge>,
    completed: HashSet<String>,
}

impl Store {
    fn snapshot(&self) -> RecollectionSnapshot {
        RecollectionSnapshot {
            revision: self.revision,
            episodes: self.episodes.clone(),
            nodes: self.nodes.clone(),
            edges: self.edges.clone(),
            completed_episodes: self.completed.clone(),
        }
    }
}

fn run(input: &str) -> String {
    let w: Vec<&str> = input.split(' ').collect();
    assert_eq!(w[0], "REC");
    let mut linker = RecollectionLinker::new(w[1].parse().unwrap(), w[2].parse().unwrap());
    let mut store = Store::default();
    let mut outs = Vec::new();
    for step in w[3].split('/') {
        let f: Vec<&str> = step.split(';').collect();
        match f[0] {
            "A" => {
                for episode in f[1].split('|') {
                    let p: Vec<&str> = episode.split(':').collect();
                    let id = dec(p[0]);
                    let chunk_recalls = p[1]
                        .split('+')
                        .map(|c| {
                            if c == "-" {
                                Vec::new()
                            } else {
                                c.split(',').map(dec).collect()
                            }
                        })
                        .collect();
                    if p[2] == "C" {
                        store.completed.insert(id.clone());
                    }
                    store
                        .episodes
                        .push(RecollectionEpisode { id, chunk_recalls });
                }
                if f[2] != "-" {
                    for node in f[2].split('|') {
                        let p: Vec<&str> = node.split(':').collect();
                        let id = dec(p[0]);
                        let mut n = Node::new(&id, kind(p[1]), &format!("Memory {id}"), 0);
                        n.salience = f32::from_bits(p[2].parse::<i32>().unwrap() as u32);
                        if p[3] != "-" {
                            n.source_episode_ids = p[3].split('~').map(dec).collect();
                        }
                        store.nodes.push(n);
                    }
                }
                store.revision += 1;
            }
            "Q" => {
                store.completed.insert(dec(f[1]));
                store.revision += 1;
            }
            "R" => {
                let now: i64 = f[1].parse().unwrap();
                let max = match f[2].parse::<i64>().unwrap() {
                    i if i == i64::from(i32::MAX) => usize::MAX,
                    i => i as usize,
                };
                let mut added: Vec<Edge> = Vec::new();
                let shared = std::cell::RefCell::new(&mut store);
                let count = linker.refresh(
                    || shared.borrow().snapshot(),
                    |revision, edges| {
                        let mut s = shared.borrow_mut();
                        if s.revision != revision {
                            return false;
                        }
                        s.edges.extend(edges.iter().cloned());
                        s.revision += 1;
                        added.extend(edges.iter().cloned());
                        true
                    },
                    now,
                    max,
                );
                assert_eq!(count, added.len());
                outs.push(format!(
                    "{count}={}",
                    if added.is_empty() {
                        "-".to_string()
                    } else {
                        added.iter().map(encode_edge).collect::<Vec<_>>().join("|")
                    }
                ));
            }
            other => panic!("unknown step {other}"),
        }
    }
    if outs.is_empty() {
        "-".into()
    } else {
        outs.join("/")
    }
}

#[test]
fn recollection_linking_matches_the_kotlin_jar() {
    let fixture = include_str!("data/jvm_memory_recollection_fixture.txt");
    let mut lines = fixture.lines();
    let (mut count, mut written, mut failures) = (0usize, 0usize, Vec::new());
    while let Some(input) = lines.next() {
        let input = input.strip_prefix("I ").expect("an input line");
        let expected = lines
            .next()
            .and_then(|l| l.strip_prefix("O "))
            .expect("an output line");
        count += 1;
        let got = run(input);
        written += expected.matches(';').count();
        if got != expected {
            let at = got
                .bytes()
                .zip(expected.bytes())
                .position(|(a, b)| a != b)
                .unwrap_or(got.len().min(expected.len()));
            let view = |s: &str| {
                s.chars()
                    .skip(at.saturating_sub(100))
                    .take(300)
                    .collect::<String>()
            };
            failures.push(format!(
                "scenario {count} differs at byte {at}\n  kotlin: ...{}\n  rust:   ...{}",
                view(expected),
                view(&got)
            ));
        }
    }
    assert_eq!(count, 400);
    assert!(written > 500, "only {written} edge fields written");
    assert!(
        failures.is_empty(),
        "{} of {count} scenarios differ from Kotlin; first:\n{}",
        failures.len(),
        failures
            .iter()
            .take(3)
            .cloned()
            .collect::<Vec<_>>()
            .join("\n")
    );
}
