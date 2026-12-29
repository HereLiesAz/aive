//! Bank store bench: `cargo bench -p aive-memory --bench bank`. A synthetic bank of 10,000 clerk memories (one link each, 1,000
//! episodes, a 128-dimension vector each) on a real file; every row is the median of a few runs, in ns per operation.
//! No harness crate: `harness = false`, `std::time::Instant`, the median of the samples.

use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::bank::*;
use std::time::Instant;

const NODES: usize = 10_000;
const BATCH: usize = 500;
const DIM: usize = 128;

const WORDS: &[&str] = &[
    "river", "lantern", "garden", "engine", "violet", "harbor", "signal", "marble", "orchard",
    "copper", "thistle", "meadow", "anchor", "beacon", "cinder", "dune", "ember", "fjord",
    "glacier", "hollow", "island", "juniper", "kettle", "lagoon", "monsoon", "nectar",
];

fn node(i: usize) -> MemoryNode {
    let text = format!(
        "{} {} {} note number {i}",
        WORDS[i % WORDS.len()],
        WORDS[(i / 7) % WORDS.len()],
        WORDS[(i / 49) % WORDS.len()]
    );
    let kind = [
        MemoryNodeKind::Context,
        MemoryNodeKind::NounTag,
        MemoryNodeKind::Phrase,
        MemoryNodeKind::Summary,
    ][i % 4];
    let mut n = MemoryNode::new(
        &format!("node-{i:06}"),
        kind,
        &text,
        1_700_000_000_000 + i as i64 * 1000,
    )
    .unwrap();
    n.source_episode_ids = vec![MemoryEpisodeId::new(format!("ep-{:04}", i / 10))];
    n.metadata.insert("microAgentRole".into(), "bench".into());
    n
}

fn episode(i: usize) -> MemoryEpisode {
    MemoryEpisode {
        id: MemoryEpisodeId::new(format!("ep-{i:04}")),
        source_session_id: format!("session-{}", i % 20),
        project_id: Some("bench".into()),
        workflow_run_id: None,
        workflow_definition_id: None,
        task_run_id: None,
        task_definition_id: None,
        role_id: None,
        user_prompt: format!("prompt number {i} about {}", WORDS[i % WORDS.len()]),
        chunks: Vec::new(),
        created_at_epoch_millis: 1_700_000_000_000 + i as i64,
        occurred_at_epoch_millis: None,
    }
}

fn batch(from: usize, to: usize) -> MemoryStoreMutation {
    let mut m = MemoryStoreMutation::default();
    for i in from..to {
        if i % 10 == 0 {
            m.episodes_to_add.push(episode(i / 10));
        }
        m.nodes_to_add.push(node(i));
        if i > 0 {
            m.edges_to_add.push(
                MemoryEdge::new(
                    &format!("edge-{i:06}"),
                    &format!("node-{i:06}"),
                    &format!("node-{:06}", i - 1),
                    MemoryRelationKind::ConsolidatedFrom,
                    1_700_000_000_000,
                )
                .unwrap(),
            );
        }
    }
    m
}

fn fill(store: &SqlMemoryStore, upto: usize) {
    let mut at = 0;
    while at < upto {
        let to = (at + BATCH).min(upto);
        let rev = store.revision().unwrap();
        assert!(store.commit(rev, &batch(at, to)).unwrap());
        at = to;
    }
}

fn median(mut v: Vec<f64>) -> f64 {
    v.sort_by(|a, b| a.partial_cmp(b).unwrap());
    v[v.len() / 2]
}

/// Median ns of one call of `f` over `runs` runs.
fn time<R>(runs: usize, mut f: impl FnMut() -> R) -> f64 {
    median(
        (0..runs)
            .map(|_| {
                let t = Instant::now();
                std::hint::black_box(f());
                t.elapsed().as_nanos() as f64
            })
            .collect(),
    )
}

fn row(name: &str, ns: f64, per: &str) {
    println!("{name:<44} {ns:>14.0} ns  {per}");
}

fn main() {
    let dir = tempfile::tempdir().unwrap();
    println!(
        "bank bench: {NODES} nodes, {NODES} links, {} episodes, {DIM}-dim vectors",
        NODES / 10
    );

    // Bulk insert of 10k nodes (plus links and episodes), in commits of {BATCH}.
    let mut n = 0;
    let ns = time(5, || {
        n += 1;
        let store = SqlMemoryStore::open(&dir.path().join(format!("ins-{n}.db")), false).unwrap();
        fill(&store, NODES);
    });
    row(
        "bulk insert 10k nodes (20 commits)",
        ns,
        &format!("{:.0} ns/node", ns / NODES as f64),
    );

    let path = dir.path().join("bank.db");
    let store = SqlMemoryStore::open(&path, false).unwrap();
    fill(&store, NODES);
    let vectors: Vec<StoredVector> = (0..NODES)
        .map(|i| StoredVector {
            node_id: format!("node-{i:06}"),
            text_hash: i as i32,
            vector: (0..DIM).map(|d| (i + d) as f32 / 1000.0).collect(),
        })
        .collect();
    let ns = time(5, || {
        let s = SqlMemoryStore::open(&dir.path().join("vec.db"), false).unwrap();
        s.save_vectors("bench", &vectors).unwrap();
        std::fs::remove_file(dir.path().join("vec.db")).ok();
        std::fs::remove_file(dir.path().join("vec.db-wal")).ok();
        std::fs::remove_file(dir.path().join("vec.db-shm")).ok();
    });
    row("save 10k vectors (one transaction, incl. open)", ns, "");
    store.save_vectors("bench", &vectors).unwrap();
    drop(store);

    let size: u64 = ["", "-wal"]
        .iter()
        .filter_map(|s| std::fs::metadata(format!("{}{s}", path.display())).ok())
        .map(|m| m.len())
        .sum();
    println!(
        "{:<44} {size:>14} bytes",
        "bank file size (10k nodes, links, vectors)"
    );

    row(
        "open (existing 10k bank)",
        time(20, || SqlMemoryStore::open(&path, false).unwrap()),
        "",
    );
    let store = SqlMemoryStore::open(&path, false).unwrap();

    row(
        "recent_clerk_nodes(50)",
        time(50, || store.recent_clerk_nodes(50, 0).unwrap()),
        "",
    );
    row(
        "recent_clerk_nodes(50, offset 5000)",
        time(50, || store.recent_clerk_nodes(50, 5_000).unwrap()),
        "",
    );

    let terms: Vec<String> = ["river", "lantern", "garden"]
        .iter()
        .map(|s| s.to_string())
        .collect();
    row(
        "recall: candidates_by_terms(3 terms, 50)",
        time(50, || store.candidates_by_terms(&terms, 50).unwrap()),
        "",
    );
    row(
        "recall: related_candidates(3 terms)",
        time(20, || store.related_candidates(&terms, &[]).unwrap()),
        "",
    );

    let ids: Vec<MemoryNodeId> = (0..100)
        .map(|i| MemoryNodeId::new(format!("node-{:06}", i * 97)))
        .collect();
    row(
        "read by id: nodes_by_ids(100)",
        time(50, || store.nodes_by_ids(&ids).unwrap()),
        "",
    );
    let ep = MemoryEpisodeId::new("ep-0500");
    row(
        "episode lookup: nodes_in_episode",
        time(50, || {
            store
                .nodes_in_episode(
                    &ep,
                    &[
                        MemoryNodeKind::Context,
                        MemoryNodeKind::NounTag,
                        MemoryNodeKind::Phrase,
                        MemoryNodeKind::Summary,
                    ],
                )
                .unwrap()
        }),
        "",
    );
    row(
        "episode lookup: episodes_by_source",
        time(50, || store.episodes_by_source("session-3").unwrap()),
        "",
    );
    row(
        "vector rows: fetch_vectors(100)",
        time(30, || {
            store
                .fetch_vectors(
                    "bench",
                    &ids.iter().map(|i| i.value.clone()).collect::<Vec<_>>(),
                )
                .unwrap()
        }),
        "",
    );
    row(
        "vector rows: load_vectors (all 10k)",
        time(5, || {
            store.load_vectors("bench", |_, _, v| drop(v)).unwrap()
        }),
        "",
    );
    row("read() whole bank", time(5, || store.read().unwrap()), "");

    // read_since: a bank at 9,500 nodes, the last 500 added since.
    let since_path = dir.path().join("since.db");
    let s = SqlMemoryStore::open(&since_path, false).unwrap();
    fill(&s, NODES - BATCH);
    let mut samples = Vec::new();
    let mut base = std::sync::Arc::new(s.read().unwrap());
    let mut next = NODES - BATCH;
    for _ in 0..5 {
        let rev = s.revision().unwrap();
        assert!(s.commit(rev, &batch(next, next + BATCH)).unwrap());
        next += BATCH;
        let t = Instant::now();
        let after = s.read_since(&base).unwrap();
        samples.push(t.elapsed().as_nanos() as f64);
        base = after;
    }
    row(
        "read_since (+500 nodes on a ~10k snapshot)",
        median(samples),
        "",
    );
}
