//! `tests/fixtures/rust-bank/memory.db` is a bank this crate wrote in schema 2, with a link that hid a memory and a declined group in
//! it. Opening it brings it to the current schema: everything else in it is there, in order, but a link between two memories that are
//! alike, and the hidden memory is a memory again.
//! The Kotlin test `RustBankFixtureTest` opens the same file.

use aive_memory::bank::codec::text_hash;
use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::bank::*;
use std::path::Path;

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
        .map(|b| serde_json::from_str::<serde_json::Value>(&b.unwrap()).unwrap())
        .filter(|body| body["relation"] != "Supersedes" && body["relation"] != "SimilarTo")
        .map(|body| serde_json::from_value(body).unwrap())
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
        ..Default::default()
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
                text_hash: text_hash(
                    "The gradle build takes four minutes because daemon startup repeats.",
                ),
                vector: vec![1.0, 0.0, 0.5, -0.25],
            }],
        )
        .unwrap();
}

#[test]
fn a_schema_2_bank_opens_with_every_memory_in_it() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("memory.db");
    let committed =
        Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/rust-bank/memory.db");
    let fresh = SqlMemoryStore::in_memory(false).unwrap();
    build(&fresh);
    // Whether a reader or a writer opens it first.
    for writable in [false, true] {
        std::fs::copy(&committed, &path).unwrap();
        let store = if writable {
            SqlMemoryStore::open(&path, false).unwrap()
        } else {
            SqlMemoryStore::open_read_only(&path, false).unwrap()
        };
        assert_eq!(store.read().unwrap(), fresh.read().unwrap());
        // The saved vector is still its memory's, by today's hash of the text.
        let of = ["ctx-1".to_string()];
        assert_eq!(
            store.fetch_vectors("hash:test:4", &of).unwrap(),
            fresh.fetch_vectors("hash:test:4", &of).unwrap()
        );
        // The relation column says what the bodies say.
        assert_eq!(
            store
                .edges_of_relation(MemoryRelationKind::Summarizes, 0.0)
                .unwrap(),
            fresh
                .edges_of_relation(MemoryRelationKind::Summarizes, 0.0)
                .unwrap()
        );
        drop(store);
        let version: i64 = rusqlite::Connection::open(&path)
            .unwrap()
            .query_row("PRAGMA user_version", [], |r| r.get(0))
            .unwrap();
        assert_eq!(version, aive_memory::bank::store::SCHEMA_VERSION);
    }
}
