//! The Memory Web (`MemoryWeb.kt`) and its force layout (`MemoryWebLayout.kt`) against the real Kotlin jar driven from Java
//! (that Kotlin and the generator are gone; the fixture is frozen). "W": 120 generated banks (keeper and ordinary episodes, blank, multi-line and illegal-character prompts,
//! sections, memories of every kind, recalls, consolidated memories, pair summaries, habits, sequences, procedures): the whole graph equals `MemoryWeb.graph`
//! (every node's id, group, kind, title, text, size, time and sources; every edge and its order), and the graph built with a limit equals
//! `spatialMemoryGraph(graph)` without building the rest (titles are unique among the kept nodes, so one may be plainer than Kotlin's).
//! The hive's reads of the whole graph are checked too: `notes` and `markdown` equal `MemoryWeb.notes` and `MemoryWeb.markdown` (every link, its title,
//! relation, weight and summary, in order, and every note's markdown file), and `spatial` over the whole graph equals `spatialMemoryGraph` (the real
//! function at its own limit, and the fixture's helper at three small limits, with the whole graph's titles).
//! "L": 60 random graphs: every position, the radius and the fit radius of `MemoryWebLayout.layout` within 2e-5.

use std::collections::HashSet;
use std::sync::Arc;

use aive_memory::bank::model::{
    MemoryEdge, MemoryEpisode, MemoryEpisodeId, MemoryNode, MemoryNodeKind, MemoryRelationKind,
    MemorySection, MemorySectionId, MemorySnapshot,
};
use aive_memory::web::{
    graph, markdown, notes, spatial, WebEdge, WebGraph, WebGroup, WebHabit, WebLink, WebNode,
    WebNote, WebProcedure, WebSequence, WebSource,
};
use aive_memory::web_layout::layout;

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

fn near(a: f32, b: f32) -> bool {
    (a - b).abs() <= TOLERANCE * (1.0 + b.abs())
}

fn parse_enum<T: serde::de::DeserializeOwned>(name: &str) -> T {
    serde_json::from_str(&format!("\"{name}\"")).unwrap()
}

fn group(name: &str) -> WebGroup {
    [
        WebGroup::Source,
        WebGroup::Context,
        WebGroup::Tag,
        WebGroup::Phrase,
        WebGroup::Summary,
        WebGroup::Category,
        WebGroup::Generalization,
        WebGroup::Contrast,
        WebGroup::Keeper,
        WebGroup::Habit,
        WebGroup::Procedure,
    ]
    .into_iter()
    .find(|g| g.name() == name)
    .unwrap_or_else(|| panic!("group {name}"))
}

fn parse_graph(nodes: &str, edges: &str) -> WebGraph {
    let nodes = if nodes == "-" {
        Vec::new()
    } else {
        nodes
            .split('|')
            .map(|n| {
                let f: Vec<&str> = n.split(';').collect();
                WebNode {
                    id: dec(f[0]),
                    group: group(f[1]),
                    kind: dec(f[2]),
                    title: dec(f[3]),
                    text: dec(f[4]),
                    size: bits(f[5]),
                    created_at: f[6].parse().unwrap(),
                    sources: list(f[7]),
                }
            })
            .collect()
    };
    let edges = if edges == "-" {
        Vec::new()
    } else {
        edges
            .split('|')
            .map(|e| {
                let f: Vec<&str> = e.split(';').collect();
                WebEdge {
                    from: dec(f[0]),
                    to: dec(f[1]),
                    relation: dec(f[2]),
                    weight: bits(f[3]),
                    summary: opt(f[4]),
                }
            })
            .collect()
    };
    WebGraph { nodes, edges }
}

fn parse_links(h: &str) -> Vec<WebLink> {
    if h == "-" {
        return Vec::new();
    }
    h.split(',')
        .map(|l| {
            let f: Vec<&str> = l.split(':').collect();
            WebLink {
                target: dec(f[0]),
                title: dec(f[1]),
                relation: dec(f[2]),
                weight: bits(f[3]),
                summary: opt(f[4]),
            }
        })
        .collect()
}

/// A note and its markdown as Kotlin made them.
fn parse_notes(h: &str) -> Vec<(WebNote, String)> {
    if h == "-" {
        return Vec::new();
    }
    h.split('|')
        .map(|n| {
            let f: Vec<&str> = n.split(';').collect();
            (
                WebNote {
                    outgoing: parse_links(f[0]),
                    backlinks: parse_links(f[1]),
                },
                dec(f[2]),
            )
        })
        .collect()
}

/// The first difference between two graphs (titles compared only when `titles`), or `None`.
fn differs(got: &WebGraph, want: &WebGraph, titles: bool) -> Option<String> {
    if got.nodes.len() != want.nodes.len() {
        return Some(format!(
            "{} nodes, Kotlin {}",
            got.nodes.len(),
            want.nodes.len()
        ));
    }
    for (i, (g, w)) in got.nodes.iter().zip(&want.nodes).enumerate() {
        if g.id != w.id
            || g.group != w.group
            || g.kind != w.kind
            || g.text != w.text
            || g.created_at != w.created_at
            || g.sources != w.sources
        {
            return Some(format!(
                "node {i}: {} {:?} vs {} {:?}",
                g.id, g.group, w.id, w.group
            ));
        }
        if !near(g.size, w.size) {
            return Some(format!("node {i} {}: size {} vs {}", g.id, g.size, w.size));
        }
        if titles && g.title != w.title {
            return Some(format!(
                "node {i} {}: title {:?} vs {:?}",
                g.id, g.title, w.title
            ));
        }
        let stem = g
            .title
            .rsplit_once(" (")
            .map_or(g.title.as_str(), |(s, _)| s);
        if !titles
            && g.title != w.title
            && !w.title.starts_with(&g.title)
            && !w.title.starts_with(stem)
        {
            return Some(format!(
                "node {i} {}: title {:?} is not a plainer form of {:?}",
                g.id, g.title, w.title
            ));
        }
    }
    if got.edges.len() != want.edges.len() {
        return Some(format!(
            "{} edges, Kotlin {}",
            got.edges.len(),
            want.edges.len()
        ));
    }
    for (i, (g, w)) in got.edges.iter().zip(&want.edges).enumerate() {
        if g.from != w.from
            || g.to != w.to
            || g.relation != w.relation
            || g.summary != w.summary
            || !near(g.weight, w.weight)
        {
            return Some(format!(
                "edge {i}: {}->{} {} vs {}->{} {}",
                g.from, g.to, g.relation, w.from, w.to, w.relation
            ));
        }
    }
    None
}

struct Case {
    snapshot: MemorySnapshot,
    habits: Vec<WebHabit>,
    sequences: Vec<WebSequence>,
    procedures: Vec<WebProcedure>,
    limits: Vec<usize>,
    whole: WebGraph,
    spatial: Vec<WebGraph>,
    notes: Vec<(WebNote, String)>,
    hive_spatial: WebGraph,
}

/// The fixture with the relations named as they are now. Kotlin's answers say `CondensedFrom`, which is `ConsolidatedFrom` since. There is no
/// `Supersedes` any more: the web draws every relation alike, so those links stand here as `AssociatedWith`, in what is asked and in the answers.
fn fixture() -> String {
    let hex = |s: &str| s.bytes().map(|b| format!("{b:02x}")).collect::<String>();
    include_str!("data/jvm_memory_web_fixture.txt")
        .replace(&hex("CondensedFrom"), &hex("ConsolidatedFrom"))
        .replace(&hex("Supersedes"), &hex("AssociatedWith"))
        .replace("Supersedes", "AssociatedWith")
}

fn web_cases() -> Vec<Case> {
    let text = fixture();
    let lines: Vec<&str> = text.lines().collect();
    lines
        .chunks(2)
        .take(120)
        .map(|pair| {
            let w: Vec<&str> = pair[0].split(' ').collect();
            assert_eq!(w[1], "W");
            let mut snapshot = MemorySnapshot::default();
            for e in w[2].split('|') {
                let f: Vec<&str> = e.split(';').collect();
                snapshot.episodes.push(Arc::new(MemoryEpisode {
                    id: MemoryEpisodeId::new(dec(f[0])),
                    source_session_id: dec(f[1]),
                    project_id: None,
                    workflow_run_id: None,
                    workflow_definition_id: None,
                    task_run_id: None,
                    task_definition_id: None,
                    role_id: None,
                    user_prompt: dec(f[2]),
                    chunks: Vec::new(),
                    created_at_epoch_millis: f[3].parse().unwrap(),
                    occurred_at_epoch_millis: None,
                }));
            }
            if w[3] != "-" {
                for s in w[3].split('|') {
                    let f: Vec<&str> = s.split(';').collect();
                    snapshot.sections.push(Arc::new(MemorySection {
                        id: MemorySectionId::new(dec(f[0])),
                        episode_id: MemoryEpisodeId::new(dec(f[1])),
                        source_chunk_ids: Vec::new(),
                        ordinal: 0,
                        text: dec(f[2]),
                        metadata: Default::default(),
                    }));
                }
            }
            for n in w[4].split('|') {
                let f: Vec<&str> = n.split(';').collect();
                let kind: MemoryNodeKind = parse_enum(f[1]);
                let mut node =
                    MemoryNode::new(&dec(f[0]), kind, &dec(f[5]), f[2].parse().unwrap()).unwrap();
                node.salience = bits(f[3]);
                node.source_episode_ids =
                    list(f[4]).into_iter().map(MemoryEpisodeId::new).collect();
                if f[6] != "-" {
                    node.metadata.insert("pairOf".into(), dec(f[6]));
                }
                snapshot.nodes.push(Arc::new(node));
            }
            if w[5] != "-" {
                for e in w[5].split('|') {
                    let f: Vec<&str> = e.split(';').collect();
                    let mut edge = MemoryEdge::new(
                        &dec(f[0]),
                        &dec(f[1]),
                        &dec(f[2]),
                        parse_enum::<MemoryRelationKind>(f[3]),
                        1,
                    )
                    .unwrap();
                    edge.weight = bits(f[4]);
                    snapshot.edges.push(Arc::new(edge));
                }
            }
            let habits = if w[6] == "-" {
                Vec::new()
            } else {
                w[6].split('|')
                    .map(|h| {
                        let f: Vec<&str> = h.split(';').collect();
                        WebHabit {
                            executor_kind: dec(f[0]),
                            operation: dec(f[1]),
                            uses: f[2].parse().unwrap(),
                            completed_uses: f[3].parse().unwrap(),
                            failed_uses: f[4].parse().unwrap(),
                            verified_uses: f[5].parse().unwrap(),
                            verified_uses_before_decline: 0,
                            rejected_uses: f[6].parse().unwrap(),
                            first_used_at: f[7].parse().unwrap(),
                            strength: f[8].to_string(),
                        }
                    })
                    .collect()
            };
            let sequences = if w[7] == "-" {
                Vec::new()
            } else {
                w[7].split('|')
                    .map(|s| {
                        let f: Vec<&str> = s.split(';').collect();
                        WebSequence {
                            operations: list(f[0]),
                            runs: f[1].parse().unwrap(),
                            clean_runs: f[2].parse().unwrap(),
                            last_seen_at: f[3].parse().unwrap(),
                        }
                    })
                    .collect()
            };
            let procedures = if w[8] == "-" {
                Vec::new()
            } else {
                w[8].split('|')
                    .map(|p| {
                        let f: Vec<&str> = p.split(';').collect();
                        WebProcedure {
                            workflow_id: dec(f[0]),
                            name: dec(f[1]),
                            version: f[2].parse().unwrap(),
                            summary: dec(f[3]),
                            created_at: f[4].parse().unwrap(),
                            source_episode_ids: list(f[5]),
                        }
                    })
                    .collect()
            };
            let limits = w[9].split(',').map(|l| l.parse().unwrap()).collect();
            let outs: Vec<&str> = pair[1].strip_prefix("O ").unwrap().split(' ').collect();
            let whole = parse_graph(outs[0], outs[1]);
            let spatial = (0..3)
                .map(|i| parse_graph(outs[2 + 2 * i], outs[3 + 2 * i]))
                .collect();
            let notes = parse_notes(outs[8]);
            let hive_spatial = parse_graph(outs[9], outs[10]);
            Case {
                notes,
                hive_spatial,
                snapshot,
                habits,
                sequences,
                procedures,
                limits,
                whole,
                spatial,
            }
        })
        .collect()
}

/// The jar predates `verifiedUsesBeforeDecline`: its habit text says "N verified, M turned back" where the current source says "N verified since the last
/// decline (B before it), M turned back". A habit's text is compared with the current clause (B = 0) folded to the jar's; the current wording itself is
/// checked by `a_habit_reads_as_the_current_source_says` and is not proven against Kotlin.
fn without_decline_clause(g: &WebGraph) -> WebGraph {
    let mut g = g.clone();
    for n in &mut g.nodes {
        if n.id.starts_with("habit:") {
            n.text = n.text.replace(
                " verified since the last decline (0 before it)",
                " verified",
            );
        }
    }
    g
}

#[test]
fn the_web_equals_kotlin_and_a_limit_equals_the_spatial_graph() {
    let (mut nodes, mut edges, mut limited) = (0, 0, 0);
    for (n, c) in web_cases().iter().enumerate() {
        let source = WebSource {
            snapshot: &c.snapshot,
            habits: &c.habits,
            sequences: &c.sequences,
            procedures: &c.procedures,
        };
        let whole = graph(&source, None);
        if let Some(d) = differs(&without_decline_clause(&whole), &c.whole, true) {
            panic!("case {n}: whole graph: {d}");
        }
        nodes += whole.nodes.len();
        edges += whole.edges.len();
        for (k, want) in c.limits.iter().zip(&c.spatial) {
            let got = graph(&source, Some(*k));
            if let Some(d) = differs(&without_decline_clause(&got), want, false) {
                panic!("case {n}, limit {k}: {d}");
            }
            // Titles in the limited graph are unique among its nodes.
            let titles: HashSet<String> =
                got.nodes.iter().map(|n| n.title.to_lowercase()).collect();
            assert_eq!(
                titles.len(),
                got.nodes.len(),
                "case {n}, limit {k}: duplicate titles"
            );
            limited += got.nodes.len();
        }
    }
    assert!(
        nodes > 1000 && edges > 500 && limited > 500,
        "{nodes} nodes, {edges} edges, {limited} limited nodes"
    );
    println!("{nodes} nodes and {edges} edges whole, {limited} nodes under a limit");
}

/// The hive's reads of the whole graph: its notes (links, backlinks and markdown) and its spatial graph are Kotlin's.
#[test]
fn the_hive_reads_of_the_whole_graph_equal_kotlin() {
    let (mut linked, mut files, mut kept) = (0, 0, 0);
    for (n, c) in web_cases().iter().enumerate() {
        let source = WebSource {
            snapshot: &c.snapshot,
            habits: &c.habits,
            sequences: &c.sequences,
            procedures: &c.procedures,
        };
        let whole = graph(&source, None);
        let made = notes(&whole);
        assert_eq!(made.len(), c.notes.len(), "case {n}: notes");
        for (i, (got, (want, want_markdown))) in made.iter().zip(&c.notes).enumerate() {
            assert_eq!(got.outgoing.len(), want.outgoing.len(), "case {n} note {i}");
            assert_eq!(
                got.backlinks.len(),
                want.backlinks.len(),
                "case {n} note {i}"
            );
            for (g, w) in got
                .outgoing
                .iter()
                .zip(&want.outgoing)
                .chain(got.backlinks.iter().zip(&want.backlinks))
            {
                assert!(
                    g.target == w.target
                        && g.title == w.title
                        && g.relation == w.relation
                        && g.summary == w.summary
                        && near(g.weight, w.weight),
                    "case {n} note {i}: link {g:?} vs {w:?}"
                );
            }
            linked += got.outgoing.len();
            // The jar predates the decline clause of a habit's text (see `without_decline_clause`).
            let text = markdown(&whole.nodes[i], got).replace(
                " verified since the last decline (0 before it)",
                " verified",
            );
            assert_eq!(&text, want_markdown, "case {n} note {i}: markdown");
            files += 1;
        }
        // `spatialMemoryGraph` over the whole graph: the real function, and the helper at three limits (with the whole graph's titles).
        let folded = without_decline_clause(&whole);
        if let Some(d) = differs(
            &without_decline_clause(&spatial(&whole, 6_000)),
            &c.hive_spatial,
            true,
        ) {
            panic!("case {n}: spatialMemoryGraph: {d}");
        }
        for (k, want) in c.limits.iter().zip(&c.spatial) {
            if let Some(d) = differs(&without_decline_clause(&spatial(&folded, *k)), want, true) {
                panic!("case {n}, limit {k}: spatial of the whole graph: {d}");
            }
            kept += want.nodes.len();
        }
    }
    assert!(
        linked > 500 && files > 1000 && kept > 500,
        "{linked} links, {files} notes, {kept} kept"
    );
    println!("{files} notes ({linked} links), {kept} nodes kept under a limit");
}

/// The comparison catches a changed link and a changed markdown line, and a smaller limit keeps fewer.
#[test]
fn break_test_the_hive_comparison_catches_a_changed_note() {
    let c = web_cases()
        .into_iter()
        .find(|c| c.notes.iter().any(|(n, _)| !n.outgoing.is_empty()))
        .expect("a case with links");
    let source = WebSource {
        snapshot: &c.snapshot,
        habits: &c.habits,
        sequences: &c.sequences,
        procedures: &c.procedures,
    };
    let whole = graph(&source, None);
    let made = notes(&whole);
    let at = made.iter().position(|n| !n.outgoing.is_empty()).unwrap();
    let mut other = made[at].clone();
    other.outgoing[0].relation.push('x');
    assert_ne!(
        markdown(&whole.nodes[at], &other),
        markdown(&whole.nodes[at], &made[at])
    );
    let mut smaller = made[at].clone();
    smaller.outgoing.reverse();
    if smaller.outgoing.len() > 1
        && smaller.outgoing[0].weight != smaller.outgoing.last().unwrap().weight
    {
        assert_ne!(smaller, made[at], "the order is the strongest first");
    }
    assert!(spatial(&whole, 1).nodes.len() <= 1);
    assert!(spatial(&whole, 2).nodes.len() <= 2);
}

/// `spatialMemoryGraph`'s own rules on a graph the web would never build: a repeated id, a size that is not a size, a dangling link, a node's own link,
/// a weight out of range. (The fixture's graphs are the web's own; these are the cases the function exists for.)
#[test]
fn spatial_cleans_what_the_web_would_not_hand_it() {
    fn node(id: &str, size: f32) -> WebNode {
        WebNode {
            id: id.into(),
            group: WebGroup::Phrase,
            kind: "Phrase".into(),
            title: id.into(),
            text: id.into(),
            size,
            created_at: 0,
            sources: Vec::new(),
        }
    }
    fn edge(from: &str, to: &str, weight: f32) -> WebEdge {
        WebEdge {
            from: from.into(),
            to: to.into(),
            relation: "r".into(),
            weight,
            summary: None,
        }
    }
    let g = WebGraph {
        nodes: vec![
            node("a", 0.5),
            node("a", 0.9),
            node("b", f32::NAN),
            node("c", -1.0),
            node("d", 2.0),
        ],
        edges: vec![
            edge("a", "b", 0.8),
            edge("a", "missing", 0.9),
            edge("b", "b", 1.0),
            edge("b", "d", 7.0),
            edge("d", "a", f32::INFINITY),
            edge("c", "a", -3.0),
        ],
    };
    let all = spatial(&g, 100);
    assert_eq!(
        all.nodes.iter().map(|n| n.id.as_str()).collect::<Vec<_>>(),
        ["a", "b", "c", "d"]
    );
    assert_eq!(
        all.nodes.iter().map(|n| n.size).collect::<Vec<_>>(),
        [0.5, 0.0, 0.0, 2.0]
    );
    assert_eq!(
        all.edges.iter().map(|e| e.weight).collect::<Vec<_>>(),
        [0.8, 1.0, 0.0, 0.0]
    );
    // The two largest are d and a; the rest and the links to them go.
    let top = spatial(&g, 2);
    assert_eq!(
        top.nodes.iter().map(|n| n.id.as_str()).collect::<Vec<_>>(),
        ["a", "d"]
    );
    assert_eq!(top.edges.len(), 1);
    assert_eq!(
        (top.edges[0].from.as_str(), top.edges[0].to.as_str()),
        ("d", "a")
    );
    // Ties go to the smaller id.
    let tie = spatial(
        &WebGraph {
            nodes: vec![node("z", 1.0), node("m", 1.0), node("a", 1.0)],
            edges: Vec::new(),
        },
        2,
    );
    assert_eq!(
        tie.nodes.iter().map(|n| n.id.as_str()).collect::<Vec<_>>(),
        ["m", "a"]
    );
}

/// The comparison catches a divergence in a node, an edge, an order and a title; and a limit keeps the largest.
#[test]
fn break_test_the_comparison_catches_each_kind_of_divergence() {
    let c = web_cases()
        .into_iter()
        .find(|c| c.whole.nodes.len() > 20 && !c.whole.edges.is_empty())
        .expect("a case");
    let source = WebSource {
        snapshot: &c.snapshot,
        habits: &c.habits,
        sequences: &c.sequences,
        procedures: &c.procedures,
    };
    let good = graph(&source, None);
    assert!(differs(&without_decline_clause(&good), &c.whole, true).is_none());
    let mut bigger = good.clone();
    bigger.nodes[3].size += 1e-3;
    assert!(differs(&without_decline_clause(&bigger), &c.whole, true).is_some());
    let mut retitled = good.clone();
    retitled.nodes[2].title.push('x');
    assert!(differs(&without_decline_clause(&retitled), &c.whole, true).is_some());
    let mut reordered = good.clone();
    reordered.nodes.swap(0, 5);
    assert!(differs(&without_decline_clause(&reordered), &c.whole, true).is_some());
    let mut fewer = good.clone();
    fewer.edges.pop();
    assert!(differs(&without_decline_clause(&fewer), &c.whole, true).is_some());
    // A limit keeps exactly that many of the largest and nothing larger is left out.
    let top = graph(&source, Some(7));
    assert_eq!(top.nodes.len(), 7.min(good.nodes.len()));
    let kept: HashSet<&str> = top.nodes.iter().map(|n| n.id.as_str()).collect();
    let smallest_kept = top.nodes.iter().map(|n| n.size).fold(f32::MAX, f32::min);
    assert!(good
        .nodes
        .iter()
        .filter(|n| !kept.contains(n.id.as_str()))
        .all(|n| n.size <= smallest_kept));
}

#[test]
fn layout_equals_kotlin() {
    let text = include_str!("data/jvm_memory_web_fixture.txt");
    let lines: Vec<&str> = text.lines().collect();
    let (mut cases, mut points, mut worst) = (0, 0, 0f32);
    for pair in lines.chunks(2).skip(120) {
        let w: Vec<&str> = pair[0].split(' ').collect();
        assert_eq!(w[1], "L");
        let iterations: i32 = w[2].parse().unwrap();
        let nodes: Vec<WebNode> = w[3]
            .split(',')
            .enumerate()
            .map(|(i, s)| WebNode {
                id: format!("n{i}"),
                group: WebGroup::Phrase,
                kind: "Phrase".into(),
                title: format!("n{i}"),
                text: format!("n{i}"),
                size: bits(s),
                created_at: 0,
                sources: Vec::new(),
            })
            .collect();
        let edges: Vec<WebEdge> = if w[4] == "-" {
            Vec::new()
        } else {
            w[4].split('|')
                .map(|e| {
                    let f: Vec<&str> = e.split(':').collect();
                    let a: usize = f[0].parse().unwrap();
                    let b: i64 = f[1].parse().unwrap();
                    WebEdge {
                        from: format!("n{a}"),
                        to: if b < 0 {
                            "ghost".into()
                        } else {
                            format!("n{b}")
                        },
                        relation: "r".into(),
                        weight: bits(f[2]),
                        summary: None,
                    }
                })
                .collect()
        };
        let got = layout(&WebGraph { nodes, edges }, iterations);
        let o: Vec<&str> = pair[1].strip_prefix("O ").unwrap().split(' ').collect();
        assert!(
            near(got.radius, bits(o[0])),
            "case {cases}: radius {} vs {}",
            got.radius,
            bits(o[0])
        );
        assert!(
            near(got.fit_radius, bits(o[1])),
            "case {cases}: fit {} vs {}",
            got.fit_radius,
            bits(o[1])
        );
        let want: Vec<(f32, f32)> = o[2]
            .split('|')
            .map(|p| {
                let (x, y) = p.split_once(':').unwrap();
                (bits(x), bits(y))
            })
            .collect();
        assert_eq!(got.positions.len(), want.len());
        for (i, ((_, p), (wx, wy))) in got.positions.iter().zip(&want).enumerate() {
            worst = worst.max((p.x - wx).abs()).max((p.y - wy).abs());
            assert!(
                near(p.x, *wx) && near(p.y, *wy),
                "case {cases} node {i}: ({}, {}) vs ({wx}, {wy})",
                p.x,
                p.y
            );
        }
        cases += 1;
        points += want.len();
    }
    assert_eq!(cases, 60);
    println!("{cases} layouts, {points} positions, widest difference {worst:e}");
}

/// The layout comparison catches a moved node: a different iteration count does not give Kotlin's positions.
#[test]
fn break_test_a_different_iteration_count_is_not_kotlins_layout() {
    let text = include_str!("data/jvm_memory_web_fixture.txt");
    let lines: Vec<&str> = text.lines().collect();
    let pair = lines
        .chunks(2)
        .skip(120)
        .find(|p| p[0].split(' ').nth(3).unwrap().split(',').count() > 10)
        .unwrap();
    let w: Vec<&str> = pair[0].split(' ').collect();
    let nodes: Vec<WebNode> = w[3]
        .split(',')
        .enumerate()
        .map(|(i, s)| WebNode {
            id: format!("n{i}"),
            group: WebGroup::Phrase,
            kind: "Phrase".into(),
            title: format!("n{i}"),
            text: format!("n{i}"),
            size: bits(s),
            created_at: 0,
            sources: Vec::new(),
        })
        .collect();
    let iterations: i32 = w[2].parse().unwrap();
    let o: Vec<&str> = pair[1].strip_prefix("O ").unwrap().split(' ').collect();
    let want: Vec<(f32, f32)> = o[2]
        .split('|')
        .map(|p| {
            let (x, y) = p.split_once(':').unwrap();
            (bits(x), bits(y))
        })
        .collect();
    let other = layout(
        &WebGraph {
            nodes,
            edges: Vec::new(),
        },
        iterations + 7,
    );
    assert!(other
        .positions
        .iter()
        .zip(&want)
        .any(|((_, p), (wx, wy))| !near(p.x, *wx) || !near(p.y, *wy)));
}

#[test]
fn a_habit_reads_as_the_current_source_says() {
    let snapshot = MemorySnapshot::default();
    let habits = [WebHabit {
        executor_kind: "mcp".into(),
        operation: "read".into(),
        uses: 13,
        completed_uses: 6,
        failed_uses: 7,
        verified_uses: 2,
        verified_uses_before_decline: 3,
        rejected_uses: 1,
        first_used_at: 9,
        strength: "Low".into(),
    }];
    let g = graph(
        &WebSource {
            snapshot: &snapshot,
            habits: &habits,
            sequences: &[],
            procedures: &[],
        },
        None,
    );
    assert_eq!(
        g.nodes[0].text,
        "read via mcp: 13 uses, 6 completed, 7 failed, 2 verified since the last decline (3 before it), 1 turned back. Strength: Low."
    );
    assert_eq!(g.nodes[0].title, "read (mcp)");
    assert!((g.nodes[0].size - 13.0 / 18.0).abs() < 1e-6);
}
