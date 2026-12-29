//! Whole-bank reads across the boundary, slice 3 of `docs/archive/RUST-MEMORY-SWITCHOVER.md`: what the Memory Web, the inspection screens and the
//! exports read when they read a bank whole (`MemoryStore.read` and `readSince`).
//!
//! Kotlin passes the path of the bank file it still writes, and, for an incremental read, where its last read stopped. Rust opens its own
//! read-only connection for the call and returns the rows as the stored JSON bodies (the codec the SQLite file, `SettingsMemoryStore.defaultJson` and
//! slice 5's `ConsolidationBatch` share), undecoded: Kotlin decodes them with the serializers it already has, so a bank that holds a record it
//! cannot decode is still reported by Kotlin as corrupt, as it always was. Everything is read in one transaction, so the revision names exactly
//! the rows returned. Nothing is written and nothing is created: a missing file is an error.
//!
//! Slice 4 adds [`NativeBank`]: the Rust-owned store. Rust holds the one connection to the bank file; Kotlin holds only the object, and does not
//! open the file itself. The file is in the Rust-native layout (schema 4: typed columns, binary `postcard` bodies, WAL; docs/RUST-DE-JAVA.md,
//! "Rust-native bank layout"); a bank in the retired Kotlin layout is refused with a re-import message, nothing is migrated. The records still
//! cross this boundary as JSON, which Rust re-encodes from the binary bodies on a whole-bank read.

use crate::FfiError;
use aive_memory::bank::store::{RowPosition, SqlMemoryStore, TablePosition};
use aive_memory::bank::{
    MemoryEpisodeId, MemoryError, MemoryNodeId, MemoryNodeKind, MemoryQueueStatus,
    MemoryRelationKind, MemorySectionId, MemoryStoreMutation, StoredVector,
};
use std::path::Path;
use std::sync::Arc;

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
    /// Every `MemoryTagged` body (a tag's list grows in place, so they always come whole).
    pub tagged: Vec<String>,
    /// Every `MemoryQueueEntry` body, in sequence order (the queue changes in place, so it always comes whole).
    pub queue: Vec<String>,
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
    rows_of(store.read_raw(previous.as_ref()).map_err(refused)?)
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
    read(&path, Some(position_of(previous)))
}

// ---- slice 4: the Rust-owned store -------------------------------------------------------------------------------------------

/// What a write or a keyed read of the owned bank refused: a mutation that breaks a rule is Kotlin's `IllegalArgumentException`, a row that cannot be
/// decoded is its `MemoryStoreCorruptionException`, anything else (SQLite, the file) is the native core refusing the call.
fn owned(e: MemoryError) -> FfiError {
    match e {
        MemoryError::Invalid(reason) => FfiError::MemoryInvalid { reason },
        MemoryError::Corrupt(reason) => FfiError::MemoryCorrupt { reason },
        other => FfiError::Memory {
            reason: other.to_string(),
        },
    }
}

/// A mutation (Kotlin `MemoryStoreMutation`) as the JSON bodies of its records, the codec the file and `SettingsMemoryStore.defaultJson` share.
#[derive(Clone, Debug, Default, PartialEq, Eq, uniffi::Record)]
pub struct BankMutation {
    /// `MemoryEpisode` bodies.
    pub episodes: Vec<String>,
    /// `MemorySection` bodies.
    pub sections: Vec<String>,
    /// `MemoryNode` bodies.
    pub nodes: Vec<String>,
    /// `MemoryEdge` bodies.
    pub edges: Vec<String>,
    /// `MemoryTagged` bodies: who holds which tag, from another bank. What a clerk tags is `Indexes` links in `edges`.
    pub tagged: Vec<String>,
    /// `MemoryQueueEntry` bodies: each is added, or replaces the entry with its id.
    pub queue_upserts: Vec<String>,
}

/// A saved vector (Kotlin `StoredVector`): the memory it is for, the hash of the text it was made from, and the vector.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct BankVector {
    /// The memory's id.
    pub node_id: String,
    /// Java's `String.hashCode()` of the text the vector was made from.
    pub text_hash: i32,
    /// The vector as the embedder returned it.
    pub vector: Vec<f32>,
}

/// One page of a space's saved vectors.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct BankVectorPage {
    /// The vectors that could be decoded (an unreadable one is a cache miss).
    pub vectors: Vec<BankVector>,
    /// Where the next page starts (ask `after` this); `None` when this was the last.
    pub next_after: Option<String>,
}

fn decode_all<T: serde::de::DeserializeOwned>(bodies: &[String]) -> Result<Vec<T>, FfiError> {
    bodies
        .iter()
        .map(|b| {
            serde_json::from_str(b).map_err(|e| FfiError::MemoryInvalid {
                reason: format!("a record cannot be decoded: {e}"),
            })
        })
        .collect()
}

fn encode_all<T: serde::Serialize>(values: &[T]) -> Result<Vec<String>, FfiError> {
    values
        .iter()
        .map(|v| {
            serde_json::to_string(v).map_err(|e| FfiError::MemoryCorrupt {
                reason: format!("a record cannot be encoded: {e}"),
            })
        })
        .collect()
}

fn name_of<T: serde::de::DeserializeOwned>(name: &str) -> Result<T, FfiError> {
    serde_json::from_value(serde_json::Value::String(name.to_string())).map_err(|_| {
        FfiError::MemoryInvalid {
            reason: format!("{name:?} is not a known name"),
        }
    })
}

fn node_ids(ids: Vec<String>) -> Vec<MemoryNodeId> {
    ids.into_iter().map(MemoryNodeId::new).collect()
}

fn size(n: u32) -> usize {
    usize::try_from(n).unwrap_or(usize::MAX)
}

/// One bank, owned by Rust (Kotlin `ClosableMemoryStore`): the single connection to the bank file. Reads answer the stored records as JSON bodies for Kotlin to decode; a commit takes the mutation's
/// records the same way. The connection lives until the last reference to the object is dropped, which Kotlin does with `close`/`destroy`.
#[derive(Debug, uniffi::Object)]
pub struct NativeBank {
    store: SqlMemoryStore,
}

#[uniffi::export]
impl NativeBank {
    /// Opens (creating it, with the schema, if need be) the bank at `path`. `allow_external_references` is true for a workflow's own bank,
    /// whose records may cite its ancestors'. Another connection holding the file's lock is waited for a few seconds.
    #[uniffi::constructor]
    pub fn open(path: String, allow_external_references: bool) -> Result<Arc<Self>, FfiError> {
        let store =
            SqlMemoryStore::open(Path::new(&path), allow_external_references).map_err(owned)?;
        Ok(Arc::new(Self { store }))
    }

    /// The whole bank (`MemoryStore.read`), rows as JSON bodies, in one transaction.
    pub fn read(&self) -> Result<BankRows, FfiError> {
        rows_of(self.store.read_raw(None).map_err(owned)?)
    }

    /// The bank as it is now, given where an earlier read stopped (`MemoryStore.readSince`); see [`bank_read_since`].
    pub fn read_since(&self, previous: BankPosition) -> Result<BankRows, FfiError> {
        rows_of(
            self.store
                .read_raw(Some(&position_of(previous)))
                .map_err(owned)?,
        )
    }

    /// Applies `mutation` when the bank is at `expected_revision`: `false` when it is not (stale), an error naming the rule broken
    /// (`FfiError::MemoryInvalid`) when the mutation is invalid, in which case nothing is written.
    pub fn commit(&self, expected_revision: i64, mutation: BankMutation) -> Result<bool, FfiError> {
        let mutation = MemoryStoreMutation {
            episodes_to_add: decode_all(&mutation.episodes)?,
            sections_to_add: decode_all(&mutation.sections)?,
            nodes_to_add: decode_all(&mutation.nodes)?,
            edges_to_add: decode_all(&mutation.edges)?,
            tagged_to_add: decode_all(&mutation.tagged)?,
            queue_upserts: decode_all(&mutation.queue_upserts)?,
        };
        self.store
            .commit(expected_revision, &mutation)
            .map_err(owned)
    }

    /// The revision, one row.
    pub fn revision(&self) -> Result<i64, FfiError> {
        self.store.revision().map_err(owned)
    }

    /// The memories with these ids (`MemoryNode` bodies), in no particular order; unknown ids are skipped.
    pub fn nodes_by_ids(&self, ids: Vec<String>) -> Result<Vec<String>, FfiError> {
        encode_all(&self.store.nodes_by_ids(&node_ids(ids)).map_err(owned)?)
    }

    /// Up to `limit` links (`MemoryEdge` bodies) that start or end at `id`, oldest first.
    pub fn edges_touching(&self, id: String, limit: u32) -> Result<Vec<String>, FfiError> {
        encode_all(
            &self
                .store
                .edges_touching(&MemoryNodeId::new(id), size(limit))
                .map_err(owned)?,
        )
    }

    /// Up to `limit` clerk-made memories (ids) that hold the most of these words, the best first.
    pub fn candidates_by_terms(
        &self,
        terms: Vec<String>,
        limit: u32,
    ) -> Result<Vec<String>, FfiError> {
        Ok(self
            .store
            .candidates_by_terms(&terms, size(limit))
            .map_err(owned)?
            .into_iter()
            .map(|id| id.value)
            .collect())
    }

    /// The clerk-made memories (`MemoryNode` bodies) that hold at least one of `terms` or are one of `ids`, in the order the bank wrote them.
    pub fn related_candidates(
        &self,
        terms: Vec<String>,
        ids: Vec<String>,
    ) -> Result<Vec<String>, FfiError> {
        encode_all(
            &self
                .store
                .related_candidates(&terms, &node_ids(ids))
                .map_err(owned)?,
        )
    }

    /// The memories of `kinds` (names of `MemoryNodeKind`) that came from `episode_id`, oldest written first.
    pub fn nodes_in_episode(
        &self,
        episode_id: String,
        kinds: Vec<String>,
    ) -> Result<Vec<String>, FfiError> {
        let kinds: Vec<MemoryNodeKind> =
            kinds.iter().map(|k| name_of(k)).collect::<Result<_, _>>()?;
        encode_all(
            &self
                .store
                .nodes_in_episode(&MemoryEpisodeId::new(episode_id), &kinds)
                .map_err(owned)?,
        )
    }

    /// Every link of `relation` (a `MemoryRelationKind` name) with a weight of at least `min_weight`, oldest first.
    pub fn edges_of_relation(
        &self,
        relation: String,
        min_weight: f32,
    ) -> Result<Vec<String>, FfiError> {
        let relation: MemoryRelationKind = name_of(&relation)?;
        encode_all(
            &self
                .store
                .edges_of_relation(relation, min_weight)
                .map_err(owned)?,
        )
    }

    /// The links of `relation` that start or end at any of `ids`, each once.
    pub fn edges_of_relation_touching(
        &self,
        relation: String,
        ids: Vec<String>,
    ) -> Result<Vec<String>, FfiError> {
        let relation: MemoryRelationKind = name_of(&relation)?;
        encode_all(
            &self
                .store
                .edges_of_relation_touching(relation, &node_ids(ids))
                .map_err(owned)?,
        )
    }

    /// How many clerk-made memories the bank holds.
    pub fn memory_count(&self) -> Result<u64, FfiError> {
        Ok(self.store.memory_count().map_err(owned)? as u64)
    }

    /// How many clerk-made memories hold `term`.
    pub fn term_memory_count(&self, term: String) -> Result<u64, FfiError> {
        Ok(self.store.term_memory_count(&term).map_err(owned)? as u64)
    }

    /// A page of clerk-made memories (`MemoryNode` bodies), newest first.
    pub fn recent_clerk_nodes(&self, limit: u32, offset: u32) -> Result<Vec<String>, FfiError> {
        encode_all(
            &self
                .store
                .recent_clerk_nodes(size(limit), size(offset))
                .map_err(owned)?,
        )
    }

    /// Up to `limit` clerk-made memories (`MemoryNode` bodies) with no saved vector in `space`.
    pub fn clerk_nodes_without_vectors(
        &self,
        space: String,
        limit: u32,
    ) -> Result<Vec<String>, FfiError> {
        encode_all(
            &self
                .store
                .clerk_nodes_without_vectors(&space, size(limit))
                .map_err(owned)?,
        )
    }

    /// The episodes (`MemoryEpisode` bodies) made by this source session.
    pub fn episodes_by_source(&self, source_session_id: String) -> Result<Vec<String>, FfiError> {
        encode_all(
            &self
                .store
                .episodes_by_source(&source_session_id)
                .map_err(owned)?,
        )
    }

    /// The episodes with these ids, unknown ids skipped.
    pub fn episodes_by_ids(&self, ids: Vec<String>) -> Result<Vec<String>, FfiError> {
        let ids: Vec<MemoryEpisodeId> = ids.into_iter().map(MemoryEpisodeId::new).collect();
        encode_all(&self.store.episodes_by_ids(&ids).map_err(owned)?)
    }

    /// The sections (`MemorySection` bodies) with these ids, unknown ids skipped.
    pub fn sections_by_ids(&self, ids: Vec<String>) -> Result<Vec<String>, FfiError> {
        let ids: Vec<MemorySectionId> = ids.into_iter().map(MemorySectionId::new).collect();
        encode_all(&self.store.sections_by_ids(&ids).map_err(owned)?)
    }

    /// The sections (`MemorySection` bodies) of one episode, in the order they were written.
    pub fn sections_in_episode(&self, episode_id: String) -> Result<Vec<String>, FfiError> {
        let episode = MemoryEpisodeId::new(episode_id);
        encode_all(&self.store.sections_in_episode(&episode).map_err(owned)?)
    }

    /// The tags (`MemoryNode` bodies) any of `words` names: a word of the tag, or all of its text, in lower case.
    pub fn tags_by_words(&self, words: Vec<String>) -> Result<Vec<String>, FfiError> {
        encode_all(&self.store.tags_by_words(&words).map_err(owned)?)
    }

    /// The highest sequence a queue entry of any status has; 0 when nothing was ever queued.
    pub fn last_queue_sequence(&self) -> Result<i64, FfiError> {
        self.store.last_queue_sequence().map_err(owned)
    }

    /// The queue entries (`MemoryQueueEntry` bodies) in `status` (a `MemoryQueueStatus` name), oldest first.
    pub fn queue_entries(&self, status: String) -> Result<Vec<String>, FfiError> {
        let status: MemoryQueueStatus = name_of(&status)?;
        encode_all(&self.store.queue_entries(status).map_err(owned)?)
    }

    /// The id of the first memory written, if any.
    pub fn first_node_id(&self) -> Result<Option<String>, FfiError> {
        Ok(self
            .store
            .first_node_id()
            .map_err(owned)?
            .map(|id| id.value))
    }

    /// Every episode id, in the order the bank wrote them.
    pub fn episode_ids(&self) -> Result<Vec<String>, FfiError> {
        Ok(self
            .store
            .episode_ids()
            .map_err(owned)?
            .into_iter()
            .map(|id| id.value)
            .collect())
    }

    /// The episode ids after the first `counted`, when the episode at that position is `last` (or `counted` is 0); `None` when the bank
    /// no longer starts as it did.
    pub fn episode_ids_after(
        &self,
        counted: u64,
        last: Option<String>,
    ) -> Result<Option<Vec<String>>, FfiError> {
        let last = last.map(MemoryEpisodeId::new);
        Ok(self
            .store
            .episode_ids_after(
                usize::try_from(counted).unwrap_or(usize::MAX),
                last.as_ref(),
            )
            .map_err(owned)?
            .map(|ids| ids.into_iter().map(|id| id.value).collect()))
    }

    /// One page of the vectors saved for `space` after memory `after` (empty for the first page), at most `limit`.
    pub fn load_vectors_page(
        &self,
        space: String,
        after: String,
        limit: u32,
    ) -> Result<BankVectorPage, FfiError> {
        let (vectors, next_after) = self
            .store
            .vectors_page(&space, &after, size(limit))
            .map_err(owned)?;
        Ok(BankVectorPage {
            vectors: vectors.into_iter().map(vector_record).collect(),
            next_after,
        })
    }

    /// The saved vectors of just these memories in `space`, with the hash of the text each was made from.
    pub fn fetch_vectors(
        &self,
        space: String,
        node_ids: Vec<String>,
    ) -> Result<Vec<BankVector>, FfiError> {
        let found = self.store.fetch_vectors(&space, &node_ids).map_err(owned)?;
        let mut vectors: Vec<BankVector> = found.into_values().map(vector_record).collect();
        vectors.sort_by(|a, b| a.node_id.cmp(&b.node_id));
        Ok(vectors)
    }

    /// Up to `limit` tags of the bank's memories with no vector in `space`, for [`Self::link_tags`].
    pub fn tags_without_vectors(&self, space: String, limit: u32) -> Result<Vec<String>, FfiError> {
        self.store
            .tags_without_vectors(&space, size(limit))
            .map_err(owned)
    }

    /// Puts `tags`, each with the vector at its place in `vectors`, into the graph of tags of `space`.
    pub fn link_tags(
        &self,
        space: String,
        tags: Vec<String>,
        vectors: Vec<Vec<f32>>,
    ) -> Result<(), FfiError> {
        if tags.len() != vectors.len() {
            return Err(FfiError::Memory {
                reason: "every tag needs a vector".into(),
            });
        }
        let tags: Vec<_> = tags.into_iter().zip(vectors).collect();
        self.store.link_tags(&space, &tags).map_err(owned)
    }

    /// Saves (or replaces) vectors in `space`, float32 encoded, in one transaction.
    pub fn save_vectors(&self, space: String, vectors: Vec<BankVector>) -> Result<(), FfiError> {
        let vectors: Vec<StoredVector> = vectors
            .into_iter()
            .map(|v| StoredVector {
                node_id: v.node_id,
                text_hash: v.text_hash,
                vector: v.vector,
            })
            .collect();
        self.store.save_vectors(&space, &vectors).map_err(owned)
    }
}

fn vector_record(v: StoredVector) -> BankVector {
    BankVector {
        node_id: v.node_id,
        text_hash: v.text_hash,
        vector: v.vector,
    }
}

fn position_of(previous: BankPosition) -> RowPosition {
    RowPosition {
        revision: previous.revision,
        episodes: table(previous.episodes, previous.last_episode),
        sections: table(previous.sections, previous.last_section),
        nodes: table(previous.nodes, previous.last_node),
        edges: table(previous.edges, previous.last_edge),
    }
}

fn rows_of(rows: aive_memory::bank::store::RawRows) -> Result<BankRows, FfiError> {
    Ok(BankRows {
        revision: rows.revision,
        whole: rows.whole,
        unchanged: rows.unchanged,
        episodes: rows.episodes,
        sections: rows.sections,
        nodes: rows.nodes,
        edges: rows.edges,
        tagged: rows.tagged,
        queue: rows.queue,
    })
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

    // ---- slice 4: the owned bank ----------------------------------------------------------------------------------------------

    fn body<T: serde::Serialize>(value: &T) -> String {
        serde_json::to_string(value).unwrap()
    }

    fn mutation(nodes: Vec<MemoryNode>, edges: Vec<MemoryEdge>) -> BankMutation {
        BankMutation {
            nodes: nodes.iter().map(body).collect(),
            edges: edges.iter().map(body).collect(),
            ..Default::default()
        }
    }

    fn text_node(id: &str, kind: MemoryNodeKind, text: &str, at: i64) -> MemoryNode {
        MemoryNode::new(id, kind, text, at).unwrap()
    }

    #[test]
    fn the_owned_bank_commits_reads_and_refuses_as_the_store_does_and_another_connection_sees_it() {
        let dir = tempfile::tempdir().unwrap();
        let file = dir.path().join("owned.db");
        let path = file.to_string_lossy().into_owned();
        // A directory that does not exist yet is made; the bank is created in the Rust-native layout (user_version 4).
        let nested = dir.path().join("banks/deeper/new.db");
        let created = NativeBank::open(nested.to_string_lossy().into_owned(), false).unwrap();
        assert_eq!(created.revision().unwrap(), 0);
        assert_eq!(created.first_node_id().unwrap(), None);
        let version: i64 = rusqlite::Connection::open(&nested)
            .unwrap()
            .query_row("PRAGMA user_version", [], |r| r.get(0))
            .unwrap();
        assert_eq!(version, aive_memory::bank::store::SCHEMA_VERSION);

        let bank = NativeBank::open(path.clone(), false).unwrap();
        let a = text_node(
            "a",
            MemoryNodeKind::Context,
            "the gradle daemon stays warm",
            1,
        );
        let b = text_node(
            "b",
            MemoryNodeKind::Context,
            "builds are fast with a warm cache",
            2,
        );
        let tag = text_node("t", MemoryNodeKind::NounTag, "gradle", 3);
        let link = MemoryEdge::new("e1", "t", "a", MemoryRelationKind::Indexes, 4).unwrap();
        let cites = MemoryEdge::new("e0", "b", "a", MemoryRelationKind::Recalled, 4).unwrap();
        assert!(bank
            .commit(0, mutation(vec![a, b, tag], vec![link, cites]))
            .unwrap());
        assert_eq!(bank.revision().unwrap(), 1);
        // A stale revision is `false`, not an error, and writes nothing.
        let c = text_node("c", MemoryNodeKind::Context, "one more", 5);
        assert!(!bank.commit(0, mutation(vec![c.clone()], vec![])).unwrap());
        assert_eq!(bank.revision().unwrap(), 1);
        // A mutation that breaks a rule is `MemoryInvalid` (Kotlin's IllegalArgumentException) and writes nothing: a duplicate, and a link to nowhere.
        let again = text_node("a", MemoryNodeKind::Context, "the same id", 6);
        assert!(matches!(
            bank.commit(1, mutation(vec![again], vec![])),
            Err(FfiError::MemoryInvalid { reason }) if reason.contains("already exists")
        ));
        let dangling =
            MemoryEdge::new("e2", "a", "nowhere", MemoryRelationKind::SimilarTo, 7).unwrap();
        assert!(matches!(
            bank.commit(1, mutation(vec![], vec![dangling])),
            Err(FfiError::MemoryInvalid { .. })
        ));
        // A record that is not a record is refused before anything is read.
        assert!(matches!(
            bank.commit(
                1,
                BankMutation {
                    nodes: vec!["{not json".into()],
                    ..Default::default()
                }
            ),
            Err(FfiError::MemoryInvalid { .. })
        ));
        assert_eq!(bank.revision().unwrap(), 1);
        let small = text_node("c0", MemoryNodeKind::Context, "tiny", 8);
        assert!(bank.commit(1, mutation(vec![small], vec![])).unwrap());

        // Another connection to the same file (the reads of slices 1 to 3 still open their own) sees what was committed.
        let seen = bank_read(path.clone()).unwrap();
        assert_eq!(seen.revision, 2);
        assert_eq!(node_ids(&seen), ["a", "b", "tag:gradle", "c0"]);
        // That a memory holds a tag is in the tag's list, not among the links.
        assert_eq!((seen.edges.len(), seen.tagged.len()), (1, 1));
        assert!(seen.tagged[0].contains("\"a\":1.0"), "{}", seen.tagged[0]);
        let owned = bank.read().unwrap();
        assert_eq!(owned, seen);
        // And the file is the bank the store wrote: read back typed.
        let typed = SqlMemoryStore::open_read_only(&file, false)
            .unwrap()
            .read()
            .unwrap();
        assert_eq!(typed.nodes.len(), 4);

        // Keyed reads.
        let decode_node = |bodies: Vec<String>| -> Vec<String> {
            bodies
                .iter()
                .map(|b| serde_json::from_str::<MemoryNode>(b).unwrap().id.value)
                .collect()
        };
        assert_eq!(
            decode_node(
                bank.nodes_by_ids(vec!["b".into(), "zzz".into(), "a".into()])
                    .unwrap()
            )
            .len(),
            2
        );
        let touching = bank.edges_touching("a".into(), 10).unwrap();
        assert_eq!(touching.len(), 1);
        assert!(bank.edges_touching("a".into(), 0).unwrap().is_empty());
        assert_eq!(bank.memory_count().unwrap(), 4);
        assert_eq!(bank.term_memory_count("gradle".into()).unwrap(), 2);
        assert_eq!(
            bank.candidates_by_terms(vec!["gradle".into()], 5)
                .unwrap()
                .len(),
            2
        );
        assert_eq!(
            decode_node(
                bank.related_candidates(vec!["warm".into()], vec!["c0".into()])
                    .unwrap()
            ),
            ["a", "b", "c0"]
        );
        assert_eq!(bank.first_node_id().unwrap().as_deref(), Some("a"));
        assert_eq!(decode_node(bank.recent_clerk_nodes(2, 0).unwrap()).len(), 2);
        assert_eq!(
            bank.edges_of_relation("Recalled".into(), 0.0)
                .unwrap()
                .len(),
            1
        );
        assert!(bank.edges_of_relation("Nonsense".into(), 0.0).is_err());
        assert_eq!(
            bank.edges_of_relation_touching("Recalled".into(), vec!["a".into()])
                .unwrap()
                .len(),
            1
        );
        assert_eq!(
            bank.clerk_nodes_without_vectors("s@1/3".into(), 10)
                .unwrap()
                .len(),
            4
        );
        assert!(bank.queue_entries("Pending".into()).unwrap().is_empty());
        assert!(bank.queue_entries("Nonsense".into()).is_err());
        assert_eq!(bank.episode_ids().unwrap(), Vec::<String>::new());
        assert_eq!(bank.episode_ids_after(0, None).unwrap(), Some(vec![]));
        assert_eq!(bank.episode_ids_after(3, Some("x".into())).unwrap(), None);
        assert!(bank
            .nodes_in_episode("e".into(), vec!["Context".into()])
            .unwrap()
            .is_empty());

        // The incremental read from the owned connection.
        let before = BankPosition {
            revision: 1,
            nodes: 3,
            last_node: Some("t".into()),
            edges: 1,
            last_edge: Some("e1".into()),
            ..Default::default()
        };
        let tail = bank.read_since(before).unwrap();
        assert!(!tail.whole && node_ids(&tail) == ["c0"]);
    }

    #[test]
    fn the_owned_bank_opens_the_file_a_store_wrote_and_its_vectors_page() {
        let dir = tempfile::tempdir().unwrap();
        let file = dir.path().join("oracle.db");
        let store = oracle_bank(&file);
        let want = store.read().unwrap();
        drop(store);
        // The bank another connection wrote (the migration-free cut: same file, same schema, nothing converted) is the bank the owner opens.
        let bank = NativeBank::open(file.to_string_lossy().into_owned(), true).unwrap();
        assert_eq!(bank.revision().unwrap(), want.revision);
        assert_eq!(
            bank.memory_count().unwrap() as usize,
            want.nodes
                .iter()
                .filter(|n| n.kind.is_clerk_memory())
                .count()
        );
        assert_eq!(bank.episode_ids().unwrap().len(), want.episodes.len());
        assert!(bank.read().unwrap().whole);

        let vector = |id: &str, hash: i32, x: f32| BankVector {
            node_id: id.into(),
            text_hash: hash,
            vector: vec![x, 0.5, -0.25],
        };
        let saved: Vec<BankVector> = (0..25)
            .map(|i| vector(&format!("n{i:02}"), i, i as f32))
            .collect();
        bank.save_vectors("s@1/3".into(), saved.clone()).unwrap();
        bank.save_vectors("other@1/3".into(), vec![vector("n00", 9, 9.0)])
            .unwrap();
        // A blob that cannot be decoded is a cache miss: left out of its page, which still moves the cursor past it.
        rusqlite::Connection::open(&file)
            .unwrap()
            .execute(
                "INSERT INTO memory_vector(node_id, space, text_hash, bytes) SELECT -1, n, 1, x'0102' FROM memory_text WHERE text = 's@1/3'",
                [],
            )
            .unwrap();
        let mut after = String::new();
        let mut got = Vec::new();
        let mut pages = 0;
        loop {
            let page = bank
                .load_vectors_page("s@1/3".into(), after.clone(), 10)
                .unwrap();
            pages += 1;
            got.extend(page.vectors);
            match page.next_after {
                Some(next) => after = next,
                None => break,
            }
        }
        assert_eq!(pages, 3);
        // A vector is kept as one byte a dimension: what tells it apart is its memory and the hash of its text.
        let of = |vectors: &[BankVector]| {
            let mut out: Vec<(String, i32)> = vectors
                .iter()
                .map(|v| (v.node_id.clone(), v.text_hash))
                .collect();
            out.sort();
            out
        };
        assert_eq!(
            of(&got),
            of(&saved),
            "every vector of the space, none of another space, the unreadable one skipped"
        );
        let fetched = bank
            .fetch_vectors(
                "s@1/3".into(),
                vec!["n03".into(), "n04".into(), "missing".into()],
            )
            .unwrap();
        assert_eq!(of(&fetched), of(&saved[3..5]));
        assert!(bank.save_vectors("s@1/3".into(), vec![]).is_ok());
    }

    #[test]
    fn the_owned_bank_is_the_only_writer_a_reader_may_come_and_go() {
        let dir = tempfile::tempdir().unwrap();
        let file = dir.path().join("rw.db");
        let path = file.to_string_lossy().into_owned();
        let bank = NativeBank::open(path.clone(), false).unwrap();
        for i in 0..20 {
            let revision = bank.revision().unwrap();
            let node = text_node(&format!("n{i}"), MemoryNodeKind::Context, "a memory", i);
            assert!(bank.commit(revision, mutation(vec![node], vec![])).unwrap());
            // A reader between commits (recall and whole-bank reads open their own connection) does not make the next commit fail.
            assert_eq!(
                bank_read(path.clone()).unwrap().nodes.len(),
                (i + 1) as usize
            );
        }
        assert!(matches!(
            NativeBank::open(dir.path().to_string_lossy().into_owned(), false),
            Err(FfiError::Memory { .. })
        ));
    }
}
