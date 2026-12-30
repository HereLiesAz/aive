//! A bank of an older schema is not migrated. A writer keeps the file under another name and starts empty; a reader is refused and changes
//! nothing.

use aive_memory::bank::store::{SqlMemoryStore, SCHEMA_VERSION};
use aive_memory::bank::*;
use rusqlite::Connection;
use std::path::{Path, PathBuf};

fn version(path: &Path) -> i64 {
    Connection::open(path)
        .unwrap()
        .query_row("PRAGMA user_version", [], |r| r.get(0))
        .unwrap()
}

/// A file of schema `of`, with something in it.
fn older(path: &Path, of: i64) {
    let c = Connection::open(path).unwrap();
    c.execute_batch(&format!(
        "CREATE TABLE memory_node (body TEXT NOT NULL); INSERT INTO memory_node VALUES ('kept'); PRAGMA user_version = {of}"
    ))
    .unwrap();
}

fn aside(path: &Path, of: i64) -> PathBuf {
    PathBuf::from(format!("{}.schema{of}", path.display()))
}

fn refused(open: Result<SqlMemoryStore>, of: i64) {
    match open {
        Err(MemoryError::Corrupt(m)) => assert!(m.contains(&format!("schema {of},")), "{m}"),
        other => panic!("expected schema {of} to be refused, got {other:?}"),
    }
}

#[test]
fn a_reader_is_refused_an_older_bank_and_changes_nothing() {
    let dir = tempfile::tempdir().unwrap();
    for of in 1..SCHEMA_VERSION {
        let path = dir.path().join(format!("{of}.db"));
        older(&path, of);
        let before = std::fs::read(&path).unwrap();
        refused(SqlMemoryStore::open_read_only(&path, true), of);
        assert_eq!(std::fs::read(&path).unwrap(), before);
        assert!(!aside(&path, of).exists());
    }
}

#[test]
fn a_writer_keeps_an_older_bank_under_another_name_and_starts_empty() {
    let dir = tempfile::tempdir().unwrap();
    for of in 1..SCHEMA_VERSION {
        let path = dir.path().join(format!("{of}.db"));
        older(&path, of);
        let before = std::fs::read(&path).unwrap();
        let store = SqlMemoryStore::open(&path, true).unwrap();
        assert!(store.read().unwrap().nodes.is_empty());
        drop(store);
        assert_eq!(version(&path), SCHEMA_VERSION);
        assert_eq!(std::fs::read(aside(&path, of)).unwrap(), before);
        // Opened again, the new bank stays where it is.
        drop(SqlMemoryStore::open(&path, true).unwrap());
        assert_eq!(std::fs::read(aside(&path, of)).unwrap(), before);
    }
}

/// What a writer had not folded into the file yet goes with it.
#[test]
fn an_older_bank_keeps_what_is_in_its_log() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("bank.db");
    let c = Connection::open(&path).unwrap();
    c.execute_batch("PRAGMA journal_mode = WAL").unwrap();
    older(&path, 5);
    c.execute("INSERT INTO memory_node VALUES ('in the log')", [])
        .unwrap();
    // As a process that was stopped leaves them.
    let left = dir.path().join("left.db");
    for suffix in ["", "-wal"] {
        let from = format!("{}{suffix}", path.display());
        std::fs::copy(from, format!("{}{suffix}", left.display())).unwrap();
    }
    drop(SqlMemoryStore::open(&left, true).unwrap());
    let kept: i64 = Connection::open(aside(&left, 5))
        .unwrap()
        .query_row("SELECT count(*) FROM memory_node", [], |r| r.get(0))
        .unwrap();
    assert_eq!(kept, 2);
}

#[test]
fn a_bank_set_aside_before_is_never_written_over() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("bank.db");
    older(&path, 5);
    std::fs::write(aside(&path, 5), b"the first").unwrap();
    refused(SqlMemoryStore::open(&path, true), 5);
    assert_eq!(std::fs::read(aside(&path, 5)).unwrap(), b"the first");
    assert_eq!(version(&path), 5);
}

/// The retired Kotlin store had a version 4 of its own, with other tables. The same is done with it.
#[test]
fn a_kotlin_bank_is_set_aside_whole() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("bank.db");
    let kotlin = concat!(
        env!("CARGO_MANIFEST_DIR"),
        "/tests/fixtures/kotlin-bank/memory.db"
    );
    std::fs::copy(kotlin, &path).unwrap();
    refused(SqlMemoryStore::open_read_only(&path, true), 4);
    drop(SqlMemoryStore::open(&path, true).unwrap());
    let held: i64 = Connection::open(aside(&path, 4))
        .unwrap()
        .query_row("SELECT count(*) FROM memory_node", [], |r| r.get(0))
        .unwrap();
    assert!(held > 0);
}
