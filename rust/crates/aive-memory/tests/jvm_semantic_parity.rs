//! The semantic associator (`MemorySemanticAssociator.kt`) against the real Kotlin jar driven from Java
//! (`scripts/gen-jvm-memory-semantic-fixture.java`) over its own `InMemoryVectorStore` and `InMemoryMemoryStore`: 500 scenarios of saved vectors
//! (unit and not, zero, of another dimension, of another space, near-copies that fill the per-memory shortlist and its trim), memories, earlier
//! edges and successive calls; every edge (id, direction, `f32` bits, metadata) and its order.

use std::cell::RefCell;
use std::collections::HashSet;

use aive_memory::consolidate::model::{Edge, Node, NodeKind};
use aive_memory::consolidate::semantic::{SemanticAssociator, SpaceVectors};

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

fn bits(s: &str) -> f32 {
    f32::from_bits(s.parse::<i32>().unwrap() as u32)
}

/// `InMemoryVectorStore`: rows in the order they were saved, a re-save replacing a row in place.
struct Vectors {
    rows: Vec<(String, String, i32, Vec<f32>)>,
}

impl SpaceVectors for Vectors {
    fn fetch(&self, space: &str, node_ids: &[String]) -> Vec<(String, Vec<f32>)> {
        node_ids
            .iter()
            .filter_map(|id| {
                self.rows
                    .iter()
                    .find(|r| r.0 == space && r.1 == *id)
                    .map(|r| (id.clone(), r.3.clone()))
            })
            .collect()
    }

    fn load(&self, space: &str, visit: &mut dyn FnMut(&str, i32, &[f32])) {
        for r in self.rows.iter().filter(|r| r.0 == space) {
            visit(&r.1, r.2, &r.3);
        }
    }
}

fn run(input: &str) -> String {
    let w: Vec<&str> = input.split(' ').collect();
    assert_eq!(w[0], "SEM");
    let threshold = bits(w[1]);
    let per_memory: usize = w[2].parse().unwrap();
    let space = dec(w[3]);
    let mut vectors = Vectors { rows: Vec::new() };
    for row in w[4].split('|') {
        let p: Vec<&str> = row.split(':').collect();
        let entry = (
            dec(p[0]),
            dec(p[1]),
            p[2].parse().unwrap(),
            p[3].split(',').map(bits).collect::<Vec<f32>>(),
        );
        match vectors
            .rows
            .iter_mut()
            .find(|r| r.0 == entry.0 && r.1 == entry.1)
        {
            Some(slot) => *slot = entry,
            None => vectors.rows.push(entry),
        }
    }
    let nodes: Vec<Node> = if w[5] == "-" {
        Vec::new()
    } else {
        w[5].split('|')
            .map(|id| Node::new(&dec(id), NodeKind::Phrase, "text", 1))
            .collect()
    };
    let mut edges: Vec<Edge> = if w[6] == "-" {
        Vec::new()
    } else {
        w[6].split('|')
            .map(|e| {
                let p: Vec<&str> = e.split(':').collect();
                Edge::new(
                    &dec(p[0]),
                    &dec(p[1]),
                    &dec(p[2]),
                    aive_memory::consolidate::model::Relation::AssociatedWith,
                    0.5,
                    1,
                )
            })
            .collect()
    };
    let associator = SemanticAssociator::with(&space, threshold, per_memory);
    let mut outs = Vec::new();
    for call in w[7].split('/') {
        let (now, ids) = call.split_once(';').unwrap();
        let ids: Vec<String> = if ids == "-" {
            Vec::new()
        } else {
            ids.split(',').map(dec).collect()
        };
        let store = RefCell::new(&mut edges);
        let mut added: Vec<Edge> = Vec::new();
        let count = associator.link(
            &vectors,
            &ids,
            now.parse().unwrap(),
            || {
                (
                    nodes.clone(),
                    store
                        .borrow()
                        .iter()
                        .map(|e| e.id.clone())
                        .collect::<HashSet<_>>(),
                )
            },
            || 0,
            |_, new| {
                store.borrow_mut().extend(new.iter().cloned());
                added.extend(new.iter().cloned());
                true
            },
        );
        assert_eq!(count, added.len());
        outs.push(format!(
            "{count}={}",
            if added.is_empty() {
                "-".to_string()
            } else {
                added
                    .iter()
                    .map(|e| {
                        let meta = e
                            .metadata
                            .iter()
                            .map(|(k, v)| format!("{}={}", hex(k), hex(v)))
                            .collect::<Vec<_>>()
                            .join(",");
                        [
                            hex(&e.id),
                            hex(&e.from),
                            hex(&e.to),
                            format!("{:?}", e.relation),
                            (e.weight.to_bits() as i32).to_string(),
                            e.created_at.to_string(),
                            if meta.is_empty() { "-".into() } else { meta },
                        ]
                        .join(";")
                    })
                    .collect::<Vec<_>>()
                    .join("|")
            }
        ));
    }
    outs.join("/")
}

#[test]
fn the_semantic_associator_matches_the_kotlin_jar() {
    let fixture = include_str!("data/jvm_memory_semantic_fixture.txt");
    let mut lines = fixture.lines();
    let (mut count, mut linked, mut failures) = (0usize, 0usize, Vec::new());
    while let Some(input) = lines.next() {
        let input = input.strip_prefix("I ").expect("an input line");
        let expected = lines
            .next()
            .and_then(|l| l.strip_prefix("O "))
            .expect("an output line");
        count += 1;
        let got = run(input);
        linked += expected.matches("AssociatedWith").count();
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
    assert_eq!(count, 500);
    assert!(linked > 300, "only {linked} edges written");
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
