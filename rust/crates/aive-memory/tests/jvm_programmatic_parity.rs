//! The programmatic associator (`MemoryProgrammaticAssociations.kt`) against the real Kotlin jar driven from Java
//! (`scripts/gen-jvm-memory-programmatic-fixture.java`): 300 generated banks (shared sessions, runs, definitions, roles and projects; ingest and valid
//! times that fill the temporal rollup caps and open events; exact cues, identifiers, sections and categories; condensations whose sources share
//! associations; superseded memories; edges that already exist; limits; the overlap-only rerun); every edge's id, direction, weight (within 2e-5),
//! creation time, metadata and the order. Then the bounded form: a focus gets exactly the oracle's edges that touch it, and a per-memory bound is
//! never exceeded.

use std::collections::{BTreeMap, HashSet};

use aive_memory::consolidate::lexical_assoc::Bounds;
use aive_memory::consolidate::model::{Edge, Node, NodeKind, Relation};
use aive_memory::consolidate::programmatic_assoc::{
    programmatic_association_candidates, rec_of, EdgeView, EpisodeScope, ProgrammaticIndex,
};

const TOLERANCE: f32 = 2e-5;

fn dec(h: &str) -> String {
    let hex = h.strip_prefix('h').expect("a hex string starts with h");
    let bytes: Vec<u8> = (0..hex.len() / 2)
        .map(|i| u8::from_str_radix(&hex[2 * i..2 * i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
}

fn opt(h: &str) -> Option<String> {
    (h != "-").then(|| dec(h))
}

fn list(h: &str) -> Vec<String> {
    if h == "-" {
        Vec::new()
    } else {
        h.split(',').map(dec).collect()
    }
}

fn bits(s: &str) -> f32 {
    f32::from_bits(s.parse::<i32>().unwrap() as u32)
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
        other => panic!("kind {other}"),
    }
}

fn relation(name: &str) -> Relation {
    match name {
        "Supersedes" => Relation::Supersedes,
        "CondensedFrom" => Relation::CondensedFrom,
        "SimilarTo" => Relation::SimilarTo,
        "AssociatedWith" => Relation::AssociatedWith,
        other => panic!("relation {other}"),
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

struct Case {
    now: i64,
    limit: usize,
    overlap_only: bool,
    episodes: Vec<EpisodeScope>,
    nodes: Vec<Node>,
    edges: Vec<Edge>,
    want: Vec<Want>,
}

fn cases() -> Vec<Case> {
    let text = include_str!("data/jvm_memory_programmatic_fixture.txt");
    let lines: Vec<&str> = text.lines().collect();
    lines
        .chunks(2)
        .map(|pair| {
            let w: Vec<&str> = pair[0].split(' ').collect();
            assert_eq!(w[1], "PRG");
            let limit: i64 = w[3].parse().unwrap();
            let episodes = w[5]
                .split('|')
                .map(|e| {
                    let f: Vec<&str> = e.split(';').collect();
                    EpisodeScope {
                        id: dec(f[0]),
                        source_session_id: dec(f[1]),
                        project_id: opt(f[2]),
                        workflow_run_id: opt(f[3]),
                        workflow_definition_id: opt(f[4]),
                        task_run_id: opt(f[5]),
                        task_definition_id: opt(f[6]),
                        role_id: opt(f[7]),
                        created_at: f[8].parse().unwrap(),
                        occurred_at: (f[9] != "-").then(|| f[9].parse().unwrap()),
                    }
                })
                .collect();
            let nodes = w[6]
                .split('|')
                .map(|n| {
                    let f: Vec<&str> = n.split(';').collect();
                    let mut node =
                        Node::new(&dec(f[0]), kind(f[1]), &dec(f[6]), f[2].parse().unwrap());
                    node.salience = bits(f[3]);
                    node.source_episode_ids = list(f[4]);
                    node.source_section_ids = list(f[5]);
                    node
                })
                .collect();
            let edges = if w[7] == "-" {
                Vec::new()
            } else {
                w[7].split('|')
                    .map(|e| {
                        let f: Vec<&str> = e.split(';').collect();
                        let mut edge = Edge::new(
                            &dec(f[0]),
                            &dec(f[1]),
                            &dec(f[2]),
                            relation(f[3]),
                            bits(f[4]),
                            f[5].parse().unwrap(),
                        );
                        edge.metadata = meta(f[6]);
                        edge
                    })
                    .collect()
            };
            let want = match pair[1].strip_prefix("O ").unwrap() {
                "-" => Vec::new(),
                o => o
                    .split('|')
                    .map(|e| {
                        let f: Vec<&str> = e.split(';').collect();
                        (
                            dec(f[0]),
                            dec(f[1]),
                            dec(f[2]),
                            bits(f[3]),
                            f[4].parse().unwrap(),
                            meta(f[5]),
                        )
                    })
                    .collect(),
            };
            Case {
                now: w[2].parse().unwrap(),
                limit: if limit < 0 {
                    usize::MAX
                } else {
                    limit as usize
                },
                overlap_only: w[4] == "1",
                episodes,
                nodes,
                edges,
                want,
            }
        })
        .collect()
}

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
                "edge {i} {}: relation, time or metadata differ: {:?} vs {:?}",
                g.id, g.metadata, w.5
            ));
        }
    }
    None
}

#[test]
fn programmatic_candidates_equal_kotlin() {
    let all = cases();
    assert_eq!(all.len(), 300);
    let (mut edges, mut worst) = (0, 0.0f32);
    for (n, c) in all.iter().enumerate() {
        let got = programmatic_association_candidates(
            &c.nodes,
            &c.episodes,
            &c.edges,
            c.now,
            c.limit,
            c.overlap_only,
        );
        if let Some(d) = differs(&got, &c.want) {
            panic!("case {n}: {d}");
        }
        for (g, w) in got.iter().zip(&c.want) {
            worst = worst.max((g.weight - w.3).abs());
        }
        edges += got.len();
    }
    assert!(
        edges > 2000,
        "the corpus must exercise the rules: {edges} edges"
    );
    println!(
        "{} cases, {edges} edges, widest weight difference {worst:e}",
        all.len()
    );
}

/// The comparison itself catches a divergence: an edited weight, a dropped edge, a swapped pair, a changed id and a changed metadata value.
#[test]
fn break_test_the_comparison_catches_each_kind_of_divergence() {
    let c = cases()
        .into_iter()
        .find(|c| c.want.len() >= 4 && c.limit == usize::MAX && !c.overlap_only)
        .expect("a case with edges");
    let good = programmatic_association_candidates(
        &c.nodes,
        &c.episodes,
        &c.edges,
        c.now,
        c.limit,
        c.overlap_only,
    );
    assert!(differs(&good, &c.want).is_none());
    let mut heavier = good.clone();
    heavier[1].weight += 1e-3;
    assert!(differs(&heavier, &c.want).is_some());
    assert!(differs(&good[1..], &c.want).is_some());
    let mut swapped = good.clone();
    swapped.swap(0, 3);
    assert!(differs(&swapped, &c.want).is_some());
    let mut renamed = good.clone();
    renamed[0].id.push('x');
    assert!(differs(&renamed, &c.want).is_some());
    let mut reworded = good.clone();
    reworded[0].metadata.insert("basis".into(), "other".into());
    assert!(differs(&reworded, &c.want).is_some());
    // And Rust itself changes when a rule's input does: dropping the episodes leaves only the node rules.
    let without = programmatic_association_candidates(
        &c.nodes,
        &[],
        &c.edges,
        c.now,
        c.limit,
        c.overlap_only,
    );
    assert!(differs(&without, &c.want).is_some());
}

fn index_of(c: &Case) -> (ProgrammaticIndex, Vec<String>) {
    let superseded: HashSet<&str> = c
        .edges
        .iter()
        .filter(|e| e.relation == Relation::Supersedes)
        .map(|e| e.to.as_str())
        .collect();
    let mut index = ProgrammaticIndex::new();
    for e in &c.episodes {
        index.add_episode(e.clone());
    }
    let mut active = Vec::new();
    for n in c
        .nodes
        .iter()
        .filter(|n| n.kind.is_clerk_memory() && !superseded.contains(n.id.as_str()))
    {
        index.insert(rec_of(n));
        active.push(n.id.clone());
    }
    (index, active)
}

/// Bounded: a focus gets exactly Kotlin's edges that touch it; a per-memory bound is never exceeded and only drops edges.
#[test]
fn a_focus_gets_the_oracles_edges_that_touch_it() {
    let mut checked = 0;
    for (n, c) in cases()
        .iter()
        .enumerate()
        .filter(|(_, c)| c.limit == usize::MAX && !c.overlap_only)
    {
        let (index, active) = index_of(c);
        if active.len() < 2 {
            continue;
        }
        let focus: HashSet<String> = active.iter().skip(active.len() * 2 / 3).cloned().collect();
        let view = EdgeView {
            condensed: &c.edges,
            evidence: &c.edges,
            existing: c.edges.iter().map(|e| e.id.clone()).collect(),
        };
        let got = index.candidates(&focus, &view, c.now, Bounds::UNBOUNDED, false);
        let expected: Vec<&Want> = c
            .want
            .iter()
            .filter(|w| focus.contains(&w.1) || focus.contains(&w.2))
            .collect();
        assert_eq!(got.len(), expected.len(), "case {n}");
        for (g, w) in got.iter().zip(&expected) {
            assert_eq!((&g.id, &g.from, &g.to), (&w.0, &w.1, &w.2), "case {n}");
            assert!((g.weight - w.3).abs() <= TOLERANCE, "case {n}");
        }
        checked += got.len();

        let bounded = index.candidates(
            &focus,
            &view,
            c.now,
            Bounds {
                per_memory: 2,
                limit: usize::MAX,
            },
            false,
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
            "case {n}"
        );
    }
    assert!(checked > 500, "{checked}");
}

/// A retired memory takes no edge and stops anchoring its episode.
#[test]
fn a_retired_memory_makes_no_edges() {
    let c = cases()
        .into_iter()
        .find(|c| c.want.len() >= 6 && c.limit == usize::MAX && !c.overlap_only)
        .unwrap();
    let (mut index, active) = index_of(&c);
    let victim = c.want[0].1.clone();
    index.retire(&victim);
    let focus: HashSet<String> = active.into_iter().collect();
    let view = EdgeView {
        condensed: &c.edges,
        evidence: &c.edges,
        existing: c.edges.iter().map(|e| e.id.clone()).collect(),
    };
    let got = index.candidates(&focus, &view, c.now, Bounds::UNBOUNDED, false);
    assert!(got.iter().all(|e| e.from != victim && e.to != victim));
    assert!(!got.is_empty());
}
