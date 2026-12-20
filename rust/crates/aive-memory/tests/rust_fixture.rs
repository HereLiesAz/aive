//! Writes `tests/fixtures/rust-bank/memory.db`, the bank the Kotlin test `RustBankFixtureTest` opens.
//! Run with `AIVE_WRITE_FIXTURE=1 cargo test -p aive-memory --test rust_fixture`; without it the test
//! only checks that the committed file is the current output of this crate (same rows, same vectors).

use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::bank::*;
use std::path::PathBuf;

fn kotlin_rows() -> rusqlite::Connection {
    rusqlite::Connection::open_with_flags(
        concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/tests/fixtures/kotlin-bank/memory.db"
        ),
        rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY,
    )
    .unwrap()
}

fn decode_all<T: serde::de::DeserializeOwned>(c: &rusqlite::Connection, table: &str) -> Vec<T> {
    let mut s = c
        .prepare(&format!("SELECT body FROM {table} ORDER BY rowid"))
        .unwrap();
    s.query_map([], |r| r.get::<_, String>(0))
        .unwrap()
        .map(|b| serde_json::from_str(&b.unwrap()).unwrap())
        .collect()
}

fn build(store: &SqlMemoryStore) {
    let k = kotlin_rows();
    let episodes: Vec<MemoryEpisode> = decode_all(&k, "memory_episode");
    let nodes: Vec<MemoryNode> = decode_all(&k, "memory_node");
    let edges: Vec<MemoryEdge> = decode_all(&k, "memory_edge");
    let sections: Vec<MemorySection> = decode_all(&k, "memory_section");
    let queue: Vec<MemoryQueueEntry> = decode_all(&k, "memory_queue");
    let one = MemoryStoreMutation {
        episodes_to_add: episodes,
        sections_to_add: sections,
        nodes_to_add: nodes,
        edges_to_add: edges,
        queue_upserts: queue,
        condensation_declines_to_add: vec!["noun-gradle|verb-build".into()],
    };
    assert!(store.commit(0, &one).unwrap());
    // Two more commits so the revision is 3, as the Kotlin test expects.
    for (i, id) in ["ctx-3", "ctx-4"].iter().enumerate() {
        let n = MemoryNode::new(
            id,
            MemoryNodeKind::Context,
            &format!("Added by Rust, number {i}."),
            3000 + i as i64,
        )
        .unwrap();
        assert!(store
            .commit(
                1 + i as i64,
                &MemoryStoreMutation {
                    nodes_to_add: vec![n],
                    ..Default::default()
                }
            )
            .unwrap());
    }
    store
        .save_vectors(
            "hash:test:4",
            &[StoredVector {
                node_id: "ctx-1".into(),
                text_hash: aive_memory::bank::codec::java_string_hash(
                    "The gradle build takes four minutes because daemon startup repeats.",
                ),
                vector: vec![1.0, 0.0, 0.5, -0.25],
            }],
        )
        .unwrap();
}

#[test]
fn the_rust_bank_fixture_is_current() {
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/rust-bank/memory.db");
    if std::env::var("AIVE_WRITE_FIXTURE").is_ok() {
        let _ = std::fs::remove_file(&path);
        let store = SqlMemoryStore::open(&path, false).unwrap();
        build(&store);
        drop(store);
        // One file, no journal.
        return;
    }
    let committed = SqlMemoryStore::open(&path, false).unwrap().read().unwrap();
    let fresh = SqlMemoryStore::in_memory(false).unwrap();
    build(&fresh);
    assert_eq!(committed, fresh.read().unwrap());
}
