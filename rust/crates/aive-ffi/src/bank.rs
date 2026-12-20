//! Whole-bank reads across the boundary, slice 3 of `docs/RUST-MEMORY-SWITCHOVER.md`: what the Memory Web, the inspection screens and the
//! exports read when they read a bank whole (`MemoryStore.read` and `readSince`).
//!
//! Kotlin passes the path of the bank file it still writes, and, for an incremental read, where its last read stopped. Rust opens its own
//! read-only connection for the call and returns the rows as the stored JSON bodies (the codec the SQLite file, `SettingsMemoryStore.defaultJson` and
//! slice 5's `ConsolidationBatch` share), undecoded: Kotlin decodes them with the serializers it already has, so a bank that holds a record it
//! cannot decode is still reported by Kotlin as corrupt, as it always was. Everything is read in one transaction, so the revision names exactly
//! the rows returned. Nothing is written and nothing is created: a missing file is an error.

use crate::FfiError;
use aive_memory::bank::store::{RowPosition, SqlMemoryStore, TablePosition};
use std::path::Path;

/// Where an earlier read of a bank stopped (the counts and last ids of the add-only tables Kotlin's snapshot holds).
#[derive(Clone, Debug, Default, PartialEq, Eq, uniffi::Record)]
pub struct BankPosition {
    /// The revision that read had.
    pub revision: i64,
    /// How many episodes it held.
    pub episodes: u64,
    /// The id of the last of them.
    pub last_episode: Option<String>,
    /// How many sections it held.
    pub sections: u64,
    /// The id of the last of them.
    pub last_section: Option<String>,
    /// How many memories it held.
    pub nodes: u64,
    /// The id of the last of them.
    pub last_node: Option<String>,
    /// How many links it held.
    pub edges: u64,
    /// The id of the last of them.
    pub last_edge: Option<String>,
}

/// A bank's rows as the stored JSON bodies, in insertion order.
#[derive(Clone, Debug, Default, PartialEq, Eq, uniffi::Record)]
pub struct BankRows {
    /// The bank's revision; every row below was read at it.
    pub revision: i64,
    /// The episodes, sections, memories and links are the whole bank (a fresh read, or the earlier read is no longer a prefix of the bank),
    /// not only the rows after the earlier read.
    pub whole: bool,
    /// The bank is at the earlier read's revision: nothing is returned and the earlier read stands.
    pub unchanged: bool,
    /// `MemoryEpisode` bodies.
    pub episodes: Vec<String>,
    /// `MemorySection` bodies.
    pub sections: Vec<String>,
    /// `MemoryNode` bodies.
    pub nodes: Vec<String>,
    /// `MemoryEdge` bodies.
    pub edges: Vec<String>,
    /// Every `MemoryQueueEntry` body, in sequence order (the queue changes in place, so it always comes whole).
    pub queue: Vec<String>,
    /// Every declined condensation cluster key.
    pub declined_condensations: Vec<String>,
}

fn refused(e: aive_memory::bank::MemoryError) -> FfiError {
    FfiError::Memory {
        reason: e.to_string(),
    }
}

fn table(count: u64, last: Option<String>) -> TablePosition {
    TablePosition {
        count: usize::try_from(count).unwrap_or(usize::MAX),
        last_id: last,
    }
}

fn read(path: &str, previous: Option<RowPosition>) -> Result<BankRows, FfiError> {
    let store = SqlMemoryStore::open_read_only(Path::new(path), true).map_err(refused)?;
    let rows = store.read_raw(previous.as_ref()).map_err(refused)?;
    Ok(BankRows {
        revision: rows.revision,
        whole: rows.whole,
        unchanged: rows.unchanged,
        episodes: rows.episodes,
        sections: rows.sections,
        nodes: rows.nodes,
        edges: rows.edges,
        queue: rows.queue,
        declined_condensations: rows.declined_condensations,
    })
}

/// The whole bank at `path`, read-only (`MemoryStore.read`). One crossing in and out.
#[uniffi::export]
pub fn bank_read(path: String) -> Result<BankRows, FfiError> {
    read(&path, None)
}

/// The bank at `path` as it is now, given where an earlier read stopped (`MemoryStore.readSince`): the rows added since when the bank is the
/// earlier read plus rows, nothing when it has not moved, the whole bank when the earlier read is no longer a prefix of it.
#[uniffi::export]
pub fn bank_read_since(path: String, previous: BankPosition) -> Result<BankRows, FfiError> {
    read(
        &path,
        Some(RowPosition {
            revision: previous.revision,
            episodes: table(previous.episodes, previous.last_episode),
            sections: table(previous.sections, previous.last_section),
            nodes: table(previous.nodes, previous.last_node),
            edges: table(previous.edges, previous.last_edge),
        }),
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use aive_memory::bank::{
        MemoryEdge, MemoryNode, MemoryNodeKind, MemoryRelationKind, MemoryStoreMutation,
    };

    const FIXTURES: &str = concat!(env!("CARGO_MANIFEST_DIR"), "/../aive-memory/tests/fixtures");

    fn bodies<T: serde::de::DeserializeOwned>(c: &rusqlite::Connection, table: &str) -> Vec<T> {
        let mut s = c
            .prepare(&format!("SELECT body FROM {table} ORDER BY rowid"))
            .unwrap();
        s.query_map([], |r| r.get::<_, String>(0))
            .unwrap()
            .map(|b| serde_json::from_str(&b.unwrap()).unwrap())
            .collect()
    }

    /// The oracle's rows (episodes, sections, memories, links; the real Kotlin tool's generator wrote them) in a bank file of the current schema.
    fn oracle_bank(path: &Path) -> SqlMemoryStore {
        let kotlin = rusqlite::Connection::open_with_flags(
            format!("{FIXTURES}/recall-oracle/bank.db"),
            rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY,
        )
        .unwrap();
        let store = SqlMemoryStore::open(path, true).unwrap();
        let m = MemoryStoreMutation {
            episodes_to_add: bodies(&kotlin, "memory_episode"),
            sections_to_add: bodies(&kotlin, "memory_section"),
            nodes_to_add: bodies(&kotlin, "memory_node"),
            edges_to_add: bodies(&kotlin, "memory_edge"),
            ..Default::default()
        };
        assert!(store.commit(0, &m).unwrap());
        store
    }

    fn add(store: &SqlMemoryStore, id: &str, text: &str) {
        let node = MemoryNode::new(id, MemoryNodeKind::Context, text, 99_000).unwrap();
        let edge = MemoryEdge::new(
            &format!("e-{id}"),
            id,
            "ctx-01",
            MemoryRelationKind::AssociatedWith,
            99_001,
        )
        .unwrap();
        let revision = store.revision().unwrap();
        assert!(store
            .commit(
                revision,
                &MemoryStoreMutation {
                    nodes_to_add: vec![node],
                    edges_to_add: vec![edge],
                    ..Default::default()
                }
            )
            .unwrap());
    }

    /// What a Kotlin snapshot of the bank right now would tell `bank_read_since`: the typed read's counts and last ids.
    fn position(store: &SqlMemoryStore) -> BankPosition {
        let snap = store.read().unwrap();
        BankPosition {
            revision: snap.revision,
            episodes: snap.episodes.len() as u64,
            last_episode: snap.episodes.last().map(|e| e.id.value.clone()),
            sections: snap.sections.len() as u64,
            last_section: snap.sections.last().map(|e| e.id.value.clone()),
            nodes: snap.nodes.len() as u64,
            last_node: snap.nodes.last().map(|e| e.id.value.clone()),
            edges: snap.edges.len() as u64,
            last_edge: snap.edges.last().map(|e| e.id.value.clone()),
        }
    }

    fn ids<T: serde::de::DeserializeOwned>(
        bodies: &[String],
        id: impl Fn(&T) -> String,
    ) -> Vec<String> {
        bodies
            .iter()
            .map(|b| id(&serde_json::from_str::<T>(b).unwrap()))
            .collect()
    }

    fn node_ids(rows: &BankRows) -> Vec<String> {
        ids::<MemoryNode>(&rows.nodes, |n| n.id.value.clone())
    }

    #[test]
    fn a_whole_read_is_the_bank_the_store_decodes_row_for_row() {
        let dir = tempfile::tempdir().unwrap();
        let file = dir.path().join("bank.db");
        let store = oracle_bank(&file);
        let want = store.read().unwrap();
        let rows = bank_read(file.to_string_lossy().into_owned()).unwrap();
        assert!(rows.whole && !rows.unchanged);
        assert_eq!(rows.revision, want.revision);
        assert_eq!(
            node_ids(&rows),
            want.nodes
                .iter()
                .map(|n| n.id.value.clone())
                .collect::<Vec<_>>()
        );
        assert_eq!(
            ids::<MemoryEdge>(&rows.edges, |e| e.id.value.clone()),
            want.edges
                .iter()
                .map(|e| e.id.value.clone())
                .collect::<Vec<_>>()
        );
        assert_eq!(rows.episodes.len(), want.episodes.len());
        assert_eq!(rows.sections.len(), want.sections.len());
        assert_eq!(rows.queue.len(), want.queue.len());
        assert_eq!(rows.declined_condensations, want.declined_condensations);
        // The bodies are the stored ones, byte for byte: they decode to the very records the store holds.
        for (body, node) in rows.nodes.iter().zip(&want.nodes) {
            assert_eq!(&serde_json::from_str::<MemoryNode>(body).unwrap(), &**node);
        }
        assert!(want.nodes.len() > 50, "the fixture is a real bank");
    }

    #[test]
    fn an_incremental_read_returns_only_the_rows_added_since_and_nothing_when_nothing_moved() {
        let dir = tempfile::tempdir().unwrap();
        let file = dir.path().join("bank.db");
        let path = file.to_string_lossy().into_owned();
        let store = oracle_bank(&file);
        let before = position(&store);
        let same = bank_read_since(path.clone(), before.clone()).unwrap();
        assert!(same.unchanged && !same.whole && same.nodes.is_empty());
        assert_eq!(same.revision, before.revision);

        add(&store, "new-1", "a memory banked after the first read");
        add(&store, "new-2", "and another one");
        let tail = bank_read_since(path.clone(), before.clone()).unwrap();
        assert!(!tail.whole && !tail.unchanged);
        assert_eq!(node_ids(&tail), ["new-1", "new-2"]);
        assert_eq!(tail.edges.len(), 2);
        assert!(tail.episodes.is_empty() && tail.sections.is_empty());
        assert_eq!(tail.revision, store.revision().unwrap());
        // Tail plus what was held is the whole bank.
        let whole = bank_read(path.clone()).unwrap();
        assert_eq!(whole.nodes.len(), before.nodes as usize + tail.nodes.len());
        assert_eq!(&whole.nodes[whole.nodes.len() - 2..], &tail.nodes[..]);

        // A bank that no longer starts as the earlier read did (a restore replaced it) is read whole.
        let other = dir.path().join("other.db");
        let replaced = SqlMemoryStore::open(&other, true).unwrap();
        for i in 0..80 {
            add_plain(&replaced, &format!("r-{i}"));
        }
        let again = bank_read_since(other.to_string_lossy().into_owned(), before.clone()).unwrap();
        assert!(again.whole, "the earlier read is not a prefix of this bank");
        assert_eq!(again.nodes.len(), 80);
        // A bank behind the earlier read is read whole too.
        let ahead = BankPosition {
            revision: store.revision().unwrap() + 5,
            ..position(&store)
        };
        assert!(bank_read_since(path, ahead).unwrap().whole);
    }

    fn add_plain(store: &SqlMemoryStore, id: &str) {
        let node = MemoryNode::new(id, MemoryNodeKind::Context, "a memory", 1).unwrap();
        let revision = store.revision().unwrap();
        assert!(store
            .commit(
                revision,
                &MemoryStoreMutation {
                    nodes_to_add: vec![node],
                    ..Default::default()
                }
            )
            .unwrap());
    }

    #[test]
    fn a_missing_or_foreign_bank_is_refused_and_nothing_is_created() {
        let missing = std::env::temp_dir().join("aive-ffi-missing-bank-read-test.db");
        let _ = std::fs::remove_file(&missing);
        let path = missing.to_string_lossy().into_owned();
        assert!(matches!(
            bank_read(path.clone()),
            Err(FfiError::Memory { .. })
        ));
        assert!(matches!(
            bank_read_since(path, BankPosition::default()),
            Err(FfiError::Memory { .. })
        ));
        assert!(!missing.exists());
        // The recall-oracle fixture is from an older Kotlin jar (user_version 4), not a bank the current store writes.
        let old = format!("{FIXTURES}/recall-oracle/bank.db");
        assert!(matches!(bank_read(old), Err(FfiError::Memory { .. })));
    }
}
