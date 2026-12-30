//! A bank of schema 4 has this schema's tables, with the words and the hashes of its memories worked out over UTF-16 units. Opening it works
//! them out again: every record stays, and the saved vectors go, to be made again.
//! (Schema 2 is `rust_fixture.rs`, and schema 1 is in `bank_parity.rs`.)

use aive_memory::bank::store::{SqlMemoryStore, SCHEMA_VERSION};
use aive_memory::bank::*;
use rusqlite::{params, Connection};
use std::path::Path;

/// U+10400 is a letter outside the Basic Multilingual Plane (its small form is U+10428), and U+1F600 is no letter.
const TOLD: &str = "The ab\u{10400}cd port \u{1F600} is café";
const PLAIN: &str = "The gradle daemon stays warm";

fn node(id: &str, text: &str) -> MemoryNode {
    MemoryNode::new(id, MemoryNodeKind::Context, text, 1).unwrap()
}

/// A bank with two memories, a link and a saved vector, made what schema 4 held.
fn bank_of_4(path: &Path) -> MemorySnapshot {
    let store = SqlMemoryStore::open(path, true).unwrap();
    let frame = MemoryNode::new("frame:fc1f1dd70fcf9669", MemoryNodeKind::Frame, "a _", 1).unwrap();
    let edge = MemoryEdge::new(
        "attests:told|frame:fc1f1dd70fcf9669",
        "told",
        "frame:fc1f1dd70fcf9669",
        MemoryRelationKind::Attests,
        1,
    )
    .unwrap();
    let all = MemoryStoreMutation {
        nodes_to_add: vec![node("told", TOLD), node("plain", PLAIN), frame],
        edges_to_add: vec![edge],
        ..Default::default()
    };
    assert!(store.commit(0, &all).unwrap());
    let vector = StoredVector {
        node_id: "told".into(),
        text_hash: 7,
        vector: vec![0.6, 0.8],
    };
    store.save_vectors("a@1/2", &[vector]).unwrap();
    let held = store.read().unwrap();
    drop(store);
    let c = Connection::open(path).unwrap();
    // Schema 4 broke the word at the letter it could not see, and so counted another word.
    let of = |text: &str| -> i64 {
        c.query_row("SELECT n FROM memory_text WHERE text = ?", [text], |r| {
            r.get(0)
        })
        .unwrap()
    };
    let (word, told) = (of("ab\u{10428}cd"), of("told"));
    let gone = c.execute(
        "DELETE FROM memory_term WHERE term = ? AND node_id = ?",
        [word, told],
    );
    assert_eq!(gone.unwrap(), 1);
    c.execute(
        "INSERT INTO memory_term(term, node_id) VALUES (?, ?)",
        params![of("port"), of("frame:fc1f1dd70fcf9669")],
    )
    .unwrap();
    c.execute_batch(
        "UPDATE memory_meta SET value = '2 99 0' WHERE key = 'lengths'; PRAGMA user_version = 4",
    )
    .unwrap();
    held
}

fn asked(path: &Path, sql: &str) -> i64 {
    let c = Connection::open(path).unwrap();
    c.query_row(sql, [], |r| r.get(0)).unwrap()
}

#[test]
fn a_schema_4_bank_keeps_every_record_and_finds_words_by_their_characters() {
    let dir = tempfile::tempdir().unwrap();
    // Whether a reader or a writer opens it first.
    for writable in [false, true] {
        let path = dir.path().join(format!("{writable}.db"));
        let held = bank_of_4(&path);
        let store = if writable {
            SqlMemoryStore::open(&path, true).unwrap()
        } else {
            SqlMemoryStore::open_read_only(&path, true).unwrap()
        };
        // No id is renamed: the link still ends at the frame.
        assert_eq!(store.read().unwrap(), held);
        let ids = ["told".to_string()];
        let kept = store.fetch_vectors("a@1/2", &ids).unwrap();
        assert!(kept.is_empty());
        drop(store);
        assert_eq!(asked(&path, "PRAGMA user_version"), SCHEMA_VERSION);
        let holding = |word: &str| {
            let sql = format!(
                "SELECT count(*) FROM memory_term JOIN memory_text ON n = term WHERE text = '{word}'"
            );
            asked(&path, &sql)
        };
        assert_eq!(holding("ab\u{10428}cd"), 1);
        assert_eq!(holding("port"), 1);
        // the, ab𐐨cd, port, is, café; the, gradle, daemon, stays, warm.
        let lengths = "SELECT value = '2 10 0' FROM memory_meta WHERE key = 'lengths'";
        assert_eq!(asked(&path, lengths), 1);
    }
}

#[test]
fn a_bank_already_brought_up_is_left_as_it_is() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("bank.db");
    bank_of_4(&path);
    drop(SqlMemoryStore::open(&path, true).unwrap());
    let before = std::fs::read(&path).unwrap();
    drop(SqlMemoryStore::open_read_only(&path, true).unwrap());
    assert_eq!(std::fs::read(&path).unwrap(), before);
}

/// The retired Kotlin store also had a version 4, with other tables. It is refused, and nothing in it is touched.
#[test]
fn a_kotlin_bank_of_the_same_version_is_refused_and_not_changed() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("bank.db");
    let kotlin = concat!(
        env!("CARGO_MANIFEST_DIR"),
        "/tests/fixtures/kotlin-bank/memory.db"
    );
    std::fs::copy(kotlin, &path).unwrap();
    let before = std::fs::read(&path).unwrap();
    assert!(SqlMemoryStore::open_read_only(&path, true).is_err());
    assert_eq!(std::fs::read(&path).unwrap(), before);
    assert!(SqlMemoryStore::open(&path, true).is_err());
    assert!(asked(&path, "SELECT count(*) FROM memory_node") > 0);
}
