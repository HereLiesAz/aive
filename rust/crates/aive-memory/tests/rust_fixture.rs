//! `tests/fixtures/rust-bank/memory.db` is a bank of the current schema, written by this crate: it opens with every record in it, in order.
//! The Kotlin test `RustBankFixtureTest` opens the same file. After a change of schema, write it again: `examples/write_rust_fixture.rs`.

use aive_memory::bank::store::{SqlMemoryStore, SCHEMA_VERSION};
use aive_memory::bank::*;
use std::path::Path;

#[path = "fixtures/generator/rust_bank.rs"]
mod rust_bank;

#[test]
fn the_committed_bank_opens_with_every_record_in_it() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("memory.db");
    let committed =
        Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/rust-bank/memory.db");
    std::fs::copy(&committed, &path).unwrap();
    let version: i64 = rusqlite::Connection::open(&path)
        .unwrap()
        .query_row("PRAGMA user_version", [], |r| r.get(0))
        .unwrap();
    assert_eq!(version, SCHEMA_VERSION, "write the fixture again");
    let fresh = SqlMemoryStore::in_memory(false).unwrap();
    rust_bank::build(&fresh);
    let store = SqlMemoryStore::open_read_only(&path, false).unwrap();
    assert_eq!(store.read().unwrap(), fresh.read().unwrap());
    let of = ["ctx-1".to_string()];
    let vectors = store.fetch_vectors("hash:test:4", &of).unwrap();
    assert!(vectors.contains_key("ctx-1"));
    assert_eq!(vectors, fresh.fetch_vectors("hash:test:4", &of).unwrap());
    // The relation column says what the export says.
    let summarizes = |s: &SqlMemoryStore| {
        s.edges_of_relation(MemoryRelationKind::Summarizes, 0.0)
            .unwrap()
    };
    assert_eq!(summarizes(&store).len(), 1);
    assert_eq!(summarizes(&store), summarizes(&fresh));
}
