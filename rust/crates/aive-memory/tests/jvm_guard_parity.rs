//! `requireRewritesShrink` (`MemoryRewrite.kt`), the commit rule consolidation owns, against the real Kotlin jar driven from Java
//! (`scripts/gen-jvm-memory-guard-fixture.java`): 600 snapshots and mutations, each accepted or refused with Kotlin's exact message; then the
//! rule installed on a real `SqlMemoryStore` through `with_guard`, where a refused commit writes nothing.

use std::collections::BTreeSet;

use aive_memory::bank::model::{
    MemoryEdge, MemoryEdgeId, MemoryError, MemoryNode, MemoryNodeId, MemoryNodeKind,
    MemoryRelationKind, MemorySnapshot, MemoryStoreMutation, Metadata,
};
use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::consolidate::adapter::{require_rewrites_shrink, rewrites_shrink_guard};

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

fn meta(s: &str) -> Metadata {
    if s == "-" {
        return Metadata::new();
    }
    s.split(',')
        .map(|kv| {
            let (k, v) = kv.split_once('=').unwrap();
            (dec(k), dec(v))
        })
        .collect()
}

fn kind(name: &str) -> MemoryNodeKind {
    match name {
        "Context" => MemoryNodeKind::Context,
        "Summary" => MemoryNodeKind::Summary,
        "Phrase" => MemoryNodeKind::Phrase,
        other => panic!("unknown kind {other}"),
    }
}

fn relation(name: &str) -> MemoryRelationKind {
    match name {
        "SimilarTo" => MemoryRelationKind::SimilarTo,
        "AssociatedWith" => MemoryRelationKind::AssociatedWith,
        "Composes" => MemoryRelationKind::Composes,
        "Indexes" => MemoryRelationKind::Indexes,
        "Recalled" => MemoryRelationKind::Recalled,
        "Supersedes" => MemoryRelationKind::Supersedes,
        other => panic!("unknown relation {other}"),
    }
}

fn nodes(s: &str) -> Vec<MemoryNode> {
    if s == "-" {
        return Vec::new();
    }
    s.split('|')
        .map(|n| {
            let p: Vec<&str> = n.split(':').collect();
            let created: i64 = p[4].parse().unwrap();
            MemoryNode {
                id: MemoryNodeId::new(dec(p[0])),
                kind: kind(p[1]),
                text: dec(p[6]),
                source_episode_ids: Vec::new(),
                source_section_ids: Vec::new(),
                salience: bits(p[2]),
                confidence: bits(p[3]),
                created_at_epoch_millis: created,
                metadata: meta(p[5]),
                valid_from_epoch_millis: created,
            }
        })
        .collect()
}

fn edges(s: &str) -> Vec<MemoryEdge> {
    if s == "-" {
        return Vec::new();
    }
    s.split('|')
        .map(|e| {
            let p: Vec<&str> = e.split(':').collect();
            MemoryEdge {
                id: MemoryEdgeId::new(dec(p[0])),
                from: MemoryNodeId::new(dec(p[1])),
                to: MemoryNodeId::new(dec(p[2])),
                relation: relation(p[3]),
                weight: bits(p[4]),
                created_at_epoch_millis: p[5].parse().unwrap(),
                metadata: meta(p[6]),
            }
        })
        .collect()
}

fn run(input: &str) -> String {
    let w: Vec<&str> = input.split(' ').collect();
    assert_eq!(w[0], "SHRINK");
    let snapshot = MemorySnapshot {
        revision: 7,
        nodes: nodes(w[1]).into_iter().map(std::sync::Arc::new).collect(),
        edges: edges(w[2]).into_iter().map(std::sync::Arc::new).collect(),
        ..MemorySnapshot::default()
    };
    let mutation = MemoryStoreMutation {
        nodes_to_add: nodes(w[3]),
        edges_to_add: edges(w[4]),
        ..MemoryStoreMutation::default()
    };
    match require_rewrites_shrink(&snapshot, &mutation) {
        Ok(()) => "OK".into(),
        Err(MemoryError::Invalid(message)) => format!("E{}", hex(&message)),
        Err(other) => panic!("unexpected error {other}"),
    }
}

#[test]
fn the_rewrite_rule_matches_the_kotlin_jar() {
    let fixture = include_str!("data/jvm_memory_guard_fixture.txt");
    let mut lines = fixture.lines();
    let (mut count, mut refused, mut failures) = (0usize, 0usize, Vec::new());
    while let Some(input) = lines.next() {
        let input = input.strip_prefix("I ").expect("an input line");
        let expected = lines
            .next()
            .and_then(|l| l.strip_prefix("O "))
            .expect("an output line");
        count += 1;
        let got = run(input);
        if expected.starts_with('E') {
            refused += 1;
        }
        if got != expected {
            failures.push(format!(
                "case {count}\n  kotlin: {}\n  rust:   {}",
                expected.strip_prefix('E').map_or(expected.to_string(), dec),
                got.strip_prefix('E').map_or(got.clone(), dec)
            ));
        }
    }
    assert_eq!(count, 600);
    assert!(refused > 200 && count - refused > 200, "{refused} refused");
    assert!(
        failures.is_empty(),
        "{} of {count} cases differ from Kotlin; first:\n{}",
        failures.len(),
        failures
            .iter()
            .take(3)
            .cloned()
            .collect::<Vec<_>>()
            .join("\n")
    );
}

fn node(id: &str, text: &str) -> MemoryNode {
    let mut n = MemoryNode::new(id, MemoryNodeKind::Context, text, 1).unwrap();
    n.metadata
        .insert("originalSize".into(), text.len().to_string());
    n
}

#[test]
fn the_guard_on_a_store_refuses_a_rewrite_that_grows_and_writes_nothing() {
    let store = SqlMemoryStore::in_memory(false)
        .unwrap()
        .with_guard(rewrites_shrink_guard());
    let old = "The build failed after the gradle cache went stale, so we rebased twice and reran the tests locally.";
    assert!(store
        .commit(
            0,
            &MemoryStoreMutation {
                nodes_to_add: vec![node("old", old)],
                ..MemoryStoreMutation::default()
            }
        )
        .unwrap());
    let supersede = |version: &str| {
        MemoryEdge::new(
            &format!("{version}:s"),
            version,
            "old",
            MemoryRelationKind::Supersedes,
            2,
        )
        .unwrap()
    };
    let grown = format!("{old} {old} {old}");
    let refused = store.commit(
        1,
        &MemoryStoreMutation {
            nodes_to_add: vec![node("big", &grown)],
            edges_to_add: vec![supersede("big")],
            ..MemoryStoreMutation::default()
        },
    );
    assert!(matches!(&refused, Err(MemoryError::Invalid(m)) if m.starts_with("Rewrite big is ")));
    assert_eq!(
        store.read().unwrap().nodes.len(),
        1,
        "a refused commit writes nothing"
    );

    let shrunk = "The build failed after the gradle cache went stale.";
    assert!(store
        .commit(
            1,
            &MemoryStoreMutation {
                nodes_to_add: vec![node("small", shrunk)],
                edges_to_add: vec![supersede("small")],
                ..MemoryStoreMutation::default()
            }
        )
        .unwrap());
    let ids: BTreeSet<String> = store
        .read()
        .unwrap()
        .nodes
        .iter()
        .map(|n| n.id.value.clone())
        .collect();
    assert_eq!(
        ids,
        BTreeSet::from(["old".to_string(), "small".to_string()])
    );
}
