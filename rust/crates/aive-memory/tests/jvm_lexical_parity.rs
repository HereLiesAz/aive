//! The lexical associator (`MemoryLexicalAssociations.kt`) against the real Kotlin jar driven from Java
//! (`scripts/gen-jvm-memory-lexical-fixture.java`): 200 generated banks (a vocabulary that shares features, superseded and non-clerk memories,
//! equal creation times, non-ASCII ids, a feature shared past the stop-feature count, edges that already exist, limits); every edge's id,
//! direction, weight (within 2e-5), creation time, metadata and the order. Then the bounded form against the same fixture: a focus gets exactly
//! the oracle's edges that touch it, and a per-memory bound is never exceeded.

use std::collections::{BTreeMap, HashSet};

use aive_memory::consolidate::lexical_assoc::{
    entry_of, lexical_association_candidates, Bounds, LexicalIndex,
};
use aive_memory::consolidate::model::{Edge, Node, NodeKind, Relation};

const TOLERANCE: f32 = 2e-5;

fn dec(h: &str) -> String {
    let hex = h.strip_prefix('h').expect("a hex string starts with h");
    let bytes: Vec<u8> = (0..hex.len() / 2)
        .map(|i| u8::from_str_radix(&hex[2 * i..2 * i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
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
        "Outline" => NodeKind::Outline,
        other => panic!("kind {other}"),
    }
}

fn meta(s: &str) -> BTreeMap<String, String> {
    if s == "-" {
        return BTreeMap::new();
    }
    s.split(',')
        .map(|kv| {
            let (k, v) = kv.split_once('=').unwrap();
            (dec(k), dec(v))
        })
        .collect()
}

/// (id, from, to, weight, created, metadata)
type Want = (String, String, String, f32, i64, BTreeMap<String, String>);

fn wanted(o: &str) -> Vec<Want> {
    if o == "-" {
        return Vec::new();
    }
    o.split('|')
        .map(|e| {
            let f: Vec<&str> = e.split(';').collect();
            (
                dec(f[0]),
                dec(f[1]),
                dec(f[2]),
                f32::from_bits(f[3].parse::<i32>().unwrap() as u32),
                f[4].parse().unwrap(),
                meta(f[5]),
            )
        })
        .collect()
}

struct Case {
    now: i64,
    limit: usize,
    nodes: Vec<Node>,
    edges: Vec<Edge>,
    want: Vec<Want>,
}

/// The Kotlin linkers passed over a memory a `Supersedes` link pointed at. Nothing is passed over now, so such a memory (and the link) is
/// left out of the case's bank: the bank the answers were computed over.
fn cases() -> Vec<Case> {
    let text = include_str!("data/jvm_memory_lexical_fixture.txt");
    let lines: Vec<&str> = text.lines().collect();
    lines
        .chunks(2)
        .map(|pair| {
            let w: Vec<&str> = pair[0].split(' ').collect();
            assert_eq!(w[1], "LEX");
            let limit: i64 = w[3].parse().unwrap();
            let nodes: Vec<Node> = w[4]
                .split('|')
                .map(|n| {
                    let f: Vec<&str> = n.split(';').collect();
                    Node::new(&dec(f[0]), kind(f[1]), &dec(f[3]), f[2].parse().unwrap())
                })
                .collect();
            let links: Vec<(bool, Edge)> = if w[5] == "-" {
                Vec::new()
            } else {
                w[5].split('|')
                    .map(|e| {
                        let f: Vec<&str> = e.split(';').collect();
                        (
                            f[3] == "Supersedes",
                            Edge::new(
                                &dec(f[0]),
                                &dec(f[1]),
                                &dec(f[2]),
                                Relation::AssociatedWith,
                                1.0,
                                1,
                            ),
                        )
                    })
                    .collect()
            };
            let hidden: HashSet<String> = links
                .iter()
                .filter(|(hides, _)| *hides)
                .map(|(_, e)| e.to.clone())
                .collect();
            Case {
                now: w[2].parse().unwrap(),
                limit: if limit < 0 {
                    usize::MAX
                } else {
                    limit as usize
                },
                nodes: nodes
                    .into_iter()
                    .filter(|n| !hidden.contains(&n.id))
                    .collect(),
                edges: links
                    .into_iter()
                    .filter(|(hides, _)| !hides)
                    .map(|(_, e)| e)
                    .collect(),
                want: wanted(pair[1].strip_prefix("O ").unwrap()),
            }
        })
        .collect()
}

/// The first difference between what Rust made and what Kotlin returned, if any.
fn differs(got: &[Edge], want: &[Want]) -> Option<String> {
    if got.len() != want.len() {
        return Some(format!("{} edges, Kotlin {}", got.len(), want.len()));
    }
    for (i, (g, w)) in got.iter().zip(want).enumerate() {
        if g.id != w.0 || g.from != w.1 || g.to != w.2 {
            return Some(format!(
                "edge {i}: {} {}->{} vs {} {}->{}",
                g.id, g.from, g.to, w.0, w.1, w.2
            ));
        }
        if (g.weight - w.3).abs() > TOLERANCE {
            return Some(format!("edge {i} {}: weight {} vs {}", g.id, g.weight, w.3));
        }
        if g.relation != Relation::AssociatedWith || g.created_at != w.4 || g.metadata != w.5 {
            return Some(format!(
                "edge {i} {}: relation, time or metadata differ",
                g.id
            ));
        }
    }
    None
}

#[test]
fn lexical_candidates_equal_kotlin() {
    let all = cases();
    assert_eq!(all.len(), 200);
    let mut edges = 0;
    let mut worst = 0.0f32;
    for (n, c) in all.iter().enumerate() {
        let got = lexical_association_candidates(&c.nodes, &c.edges, c.now, c.limit);
        if let Some(d) = differs(&got, &c.want) {
            panic!("case {n}: {d}");
        }
        for (g, w) in got.iter().zip(&c.want) {
            worst = worst.max((g.weight - w.3).abs());
        }
        edges += got.len();
    }
    assert!(
        edges > 500,
        "the corpus must exercise the rules: {edges} edges"
    );
    println!(
        "{} cases, {edges} edges, widest weight difference {worst:e}",
        all.len()
    );
}

/// The comparison itself catches a divergence: an edited weight, a dropped edge, a swapped pair and a changed id each fail it.
#[test]
fn break_test_the_comparison_catches_each_kind_of_divergence() {
    let c = cases()
        .into_iter()
        .find(|c| c.want.len() >= 3 && c.limit == usize::MAX)
        .expect("a case with edges");
    let good = lexical_association_candidates(&c.nodes, &c.edges, c.now, c.limit);
    assert!(differs(&good, &c.want).is_none());
    let mut heavier = good.clone();
    heavier[1].weight += 1e-3;
    assert!(differs(&heavier, &c.want).is_some());
    assert!(differs(&good[1..], &c.want).is_some());
    let mut swapped = good.clone();
    swapped.swap(0, 2);
    assert!(differs(&swapped, &c.want).is_some());
    let mut renamed = good.clone();
    renamed[0].id.push('x');
    assert!(differs(&renamed, &c.want).is_some());
    let mut reworded = good.clone();
    reworded[0]
        .metadata
        .insert("basis".into(), "lexical:Other".into());
    assert!(differs(&reworded, &c.want).is_some());
}

/// Bounded: with a focus the index gives exactly Kotlin's edges that touch the focus (their groups are complete), nothing else.
#[test]
fn a_focus_gets_the_oracles_edges_that_touch_it() {
    let mut checked = 0;
    for (n, c) in cases()
        .iter()
        .enumerate()
        .filter(|(_, c)| c.limit == usize::MAX)
    {
        let mut index = LexicalIndex::new();
        let active: Vec<&Node> = c
            .nodes
            .iter()
            .filter(|n| n.kind.is_clerk_memory())
            .collect();
        if active.len() < 2 {
            continue;
        }
        for node in &active {
            index.insert(entry_of(node));
        }
        let existing: HashSet<String> = c.edges.iter().map(|e| e.id.clone()).collect();
        // A new batch: the last third of the memories, as if banked since the last pass.
        let focus: HashSet<String> = active
            .iter()
            .skip(active.len() * 2 / 3)
            .map(|n| n.id.clone())
            .collect();
        let got = index.candidates(&focus, &existing, c.now, Bounds::UNBOUNDED);
        let expected: Vec<&Want> = c
            .want
            .iter()
            .filter(|w| focus.contains(&w.1) || focus.contains(&w.2))
            .collect();
        // Kotlin's list is ordered by group across every group; the focused list keeps that relative order.
        assert_eq!(got.len(), expected.len(), "case {n}");
        for (g, w) in got.iter().zip(&expected) {
            assert_eq!((&g.id, &g.from, &g.to), (&w.0, &w.1, &w.2), "case {n}");
            assert!((g.weight - w.3).abs() <= TOLERANCE, "case {n}");
        }
        checked += got.len();

        let bounded = index.candidates(
            &focus,
            &existing,
            c.now,
            Bounds {
                per_memory: 2,
                limit: usize::MAX,
            },
        );
        let mut taken: BTreeMap<&str, usize> = BTreeMap::new();
        for e in &bounded {
            *taken.entry(&e.from).or_default() += 1;
            *taken.entry(&e.to).or_default() += 1;
        }
        assert!(
            taken.values().all(|&t| t <= 2),
            "case {n}: a memory took more than its share"
        );
        assert!(
            bounded.iter().all(|e| got.iter().any(|g| g.id == e.id)),
            "case {n}: a bounded edge the unbounded pass lacks"
        );
    }
    assert!(checked > 100, "{checked}");
}

/// Break test for the bound: a memory put in again with other text groups by that text; a stop-feature group (over 50 and 5%) makes no edge.
#[test]
fn a_reworded_memory_and_a_stop_feature_make_no_edges() {
    let mut index = LexicalIndex::new();
    for i in 0..60 {
        index.insert(entry_of(&Node::new(
            &format!("m{i:02}"),
            NodeKind::Context,
            "the system builds the cache",
            i,
        )));
    }
    let focus: HashSet<String> = ["m59".to_string()].into_iter().collect();
    assert!(
        index
            .candidates(&focus, &HashSet::new(), 1, Bounds::UNBOUNDED)
            .is_empty(),
        "60 share every feature: stop-features"
    );
    let mut small = LexicalIndex::new();
    small.insert(entry_of(&Node::new(
        "a",
        NodeKind::Context,
        "the parser deploys the report",
        1,
    )));
    small.insert(entry_of(&Node::new(
        "b",
        NodeKind::Context,
        "a worker deploys the report",
        2,
    )));
    let focus: HashSet<String> = ["b".to_string()].into_iter().collect();
    assert!(!small
        .candidates(&focus, &HashSet::new(), 1, Bounds::UNBOUNDED)
        .is_empty());
    small.insert(entry_of(&Node::new(
        "a",
        NodeKind::Context,
        "tea under the old bridge",
        1,
    )));
    assert!(small
        .candidates(&focus, &HashSet::new(), 1, Bounds::UNBOUNDED)
        .is_empty());
}
