//! [`SqlMemoryStore`]: a bank in SQLite in the Rust-native layout (schema 4).
//!
//! Text is stored once ([`super::text`]): an id, a word or a stretch of a chat is the number of a row of `memory_text` wherever it is said. A
//! record's body is its `postcard` encoding (compact binary, not JSON) with those numbers in it ([`super::rows`]), and everything a query
//! needs is a typed column: the kind, the relation, the stage and the status are small integers (`code()` of the enum), the weight is a
//! real, `clerk` marks the six clerk-made kinds. Rows are append-only except queue entries and the revision, so the rowid of the Nth row written is N and "what was added since"
//! is a rowid range. A commit is one transaction that inserts only the mutation's rows and bumps the revision; it reads the revision and
//! the rows the mutation names, by key, never the bank. The store holds no decoded copy of the bank, and recall reads it by key ([`super::reading`]).
//!
//! The file is in WAL mode with `synchronous=NORMAL` (a commit is one append, not two syncs), every statement is prepared once per
//! connection, and the junction tables (`memory_term`, `memory_node_episode`, `memory_vector`) are `WITHOUT ROWID`, keyed the way they are read.
//! A bank in the retired Kotlin layout (`user_version` 1) is not migrated (pre-1.0): a writer sets the file aside and starts an empty
//! bank, and a read-only open is refused with an error asking for a re-import.
//! A bank of schema 2 is brought to schema 4 in place when it is opened ([`upgrade`]): every memory stays.
//! JSON is only the export format: `read_raw` writes the rows as the JSON bodies Kotlin decodes.

use super::codec::{decode_vector, encode_vector_int8, java_string_hash};
use super::model::*;
use super::reading::Reading;
use super::rows::{corrupt, decode, encode, Row};
use super::terms::{memory_index_terms, memory_query_terms, tag_words};
use super::text::{text_key, Name, Texts};
use crate::recall::bm25::Lengths;
use rusqlite::{
    params, params_from_iter, Connection, OptionalExtension, Transaction, TransactionBehavior,
};
use serde::Serialize;
use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};
use std::path::Path;
use std::sync::{Arc, Mutex};

/// How many rows are read at once by a read of a whole table.
const ROW_PAGE: usize = 256;

/// SQLite caps the variables of one statement: ask in chunks of this many ids.
const ID_CHUNK: usize = 500;
/// Vectors read back at a time.
const VECTOR_PAGE: usize = 1_000;

/// The DDL of the Rust-native layout, in creation order; the graph of tags has its own ([`super::tags::TABLES`]). `memory_text` holds every string once, found by its hash; an `id`, a `term` or a
/// `space` in another table is the number of its row. A link is found by the hash of its id (`key`). Bodies are `postcard` blobs; `kind`,
/// `relation`, `stage` and `status` are the `code()` of the enum; `clerk` is 1 for the six clerk-made kinds. The partial index on
/// `created_at` serves `recent_clerk_nodes` (newest first, stops at the page); `memory_edge_relation_to` serves the relation reads.
pub const SCHEMA: &[&str] = &[
    "CREATE TABLE memory_meta (\n    key TEXT NOT NULL PRIMARY KEY,\n    value TEXT NOT NULL\n) WITHOUT ROWID",
    "CREATE TABLE memory_text (\n    n INTEGER PRIMARY KEY,\n    hash INTEGER NOT NULL,\n    start INTEGER,\n    text NOT NULL\n)",
    "CREATE INDEX memory_text_hash ON memory_text(hash)",
    "CREATE TABLE memory_episode (\n    id INTEGER NOT NULL UNIQUE,\n    source_session_id INTEGER NOT NULL,\n    body BLOB NOT NULL\n)",
    "CREATE INDEX memory_episode_source ON memory_episode(source_session_id)",
    "CREATE TABLE memory_section (\n    id INTEGER NOT NULL UNIQUE,\n    episode_id INTEGER NOT NULL,\n    body BLOB NOT NULL\n)",
    "CREATE INDEX memory_section_episode ON memory_section(episode_id)",
    "CREATE TABLE memory_node (\n    id INTEGER NOT NULL UNIQUE,\n    kind INTEGER NOT NULL,\n    clerk INTEGER NOT NULL,\n    created_at INTEGER NOT NULL,\n    body BLOB NOT NULL\n)",
    "CREATE INDEX memory_node_recent ON memory_node(created_at DESC, id) WHERE clerk = 1",
    "CREATE TABLE memory_edge (\n    key INTEGER NOT NULL,\n    from_id INTEGER NOT NULL,\n    to_id INTEGER NOT NULL,\n    relation INTEGER NOT NULL,\n    weight REAL NOT NULL,\n    body BLOB NOT NULL\n)",
    "CREATE INDEX memory_edge_key ON memory_edge(key)",
    "CREATE INDEX memory_edge_from ON memory_edge(from_id)",
    "CREATE INDEX memory_edge_to ON memory_edge(to_id)",
    "CREATE INDEX memory_edge_relation_to ON memory_edge(relation, to_id)",
    "CREATE TABLE memory_queue (\n    id TEXT NOT NULL PRIMARY KEY,\n    sequence INTEGER NOT NULL UNIQUE,\n    status INTEGER NOT NULL,\n    body BLOB NOT NULL\n)",
    "CREATE INDEX memory_queue_status ON memory_queue(status, sequence)",
    "CREATE TABLE memory_vector (\n    space INTEGER NOT NULL,\n    node_id INTEGER NOT NULL,\n    text_hash INTEGER NOT NULL,\n    bytes BLOB NOT NULL,\n    PRIMARY KEY (space, node_id)\n) WITHOUT ROWID",
    "CREATE TABLE memory_term (\n    term INTEGER NOT NULL,\n    node_id INTEGER NOT NULL,\n    PRIMARY KEY (term, node_id)\n) WITHOUT ROWID",
    "CREATE TABLE memory_node_episode (\n    episode_id INTEGER NOT NULL,\n    node_id INTEGER NOT NULL,\n    PRIMARY KEY (episode_id, node_id)\n) WITHOUT ROWID",
];

/// The schema version in `PRAGMA user_version`: 4 holds every text and every tag once (3 was never released). 2 repeated every
/// id and text wherever it was said, kept a record and a link for each time a tag was said, links and summaries made of pairs of memories, links
/// that hid the memory they pointed at, and declined groups. Version 1 is the retired Kotlin (SQLDelight) layout, refused.
pub const SCHEMA_VERSION: i64 = 4;

/// Pragmas of a writable connection: WAL, one sync per checkpoint rather than per commit, temp tables in memory, a 16 MiB page cache.
const PRAGMAS: &str = "PRAGMA journal_mode = WAL; PRAGMA synchronous = NORMAL; PRAGMA temp_store = MEMORY; PRAGMA cache_size = -16384";
/// Prepared statements kept per connection.
const STATEMENT_CACHE: usize = 128;

/// How far an earlier read of one add-only table got: the rows it held and the id of the last of them.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct TablePosition {
    pub count: usize,
    pub last_id: Option<String>,
}

/// Where an earlier read of a bank stopped (see [`SqlMemoryStore::read_raw`]).
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct RowPosition {
    pub revision: i64,
    pub episodes: TablePosition,
    pub sections: TablePosition,
    pub nodes: TablePosition,
    pub edges: TablePosition,
}

/// A bank's rows as the stored JSON bodies, in insertion order (see [`SqlMemoryStore::read_raw`]).
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct RawRows {
    pub revision: i64,
    /// The add-only tables hold the whole bank, not only the rows after the earlier read.
    pub whole: bool,
    /// The bank is at the revision the earlier read had: nothing is returned, the earlier read stands.
    pub unchanged: bool,
    pub episodes: Vec<String>,
    pub sections: Vec<String>,
    pub nodes: Vec<String>,
    pub edges: Vec<String>,
    /// Every tag's list of the memories that hold it ([`MemoryTagged`]): a list grows in place, so they always come whole.
    pub tagged: Vec<String>,
    pub queue: Vec<String>,
}

/// A bank in SQLite. One instance per database per process: the mutex is what keeps a revision read
/// and the rows read after it consistent.
pub struct SqlMemoryStore {
    conn: Mutex<Connection>,
    /// A writable file bank: its WAL is folded into the file when the store is dropped, so the file alone is the bank.
    writable: bool,
    allow_external_references: bool,
}

impl std::fmt::Debug for SqlMemoryStore {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("SqlMemoryStore")
            .field("allow_external_references", &self.allow_external_references)
            .finish()
    }
}

impl Drop for SqlMemoryStore {
    fn drop(&mut self) {
        if self.writable {
            let conn = self.conn.get_mut().unwrap_or_else(|p| p.into_inner());
            // Best effort: a reader holding the file just leaves the WAL for the next writer to fold in.
            let _ = conn.execute_batch("PRAGMA wal_checkpoint(TRUNCATE)");
        }
    }
}

/// Moves a bank in the retired Kotlin layout (schema 1), with its WAL files, to `<name>.schema1`, so a writer starts an empty
/// bank in its place. Nothing is migrated and nothing is deleted. An earlier set-aside file is never overwritten: the bank is
/// then left where it is and refused. Readers move nothing.
fn set_retired_bank_aside(path: &Path) -> Result<()> {
    // Two openers of one path must not both move it: the second would move the first's new bank.
    static MOVING: std::sync::Mutex<()> = std::sync::Mutex::new(());
    let _moving = MOVING.lock().unwrap_or_else(|p| p.into_inner());
    if !path.is_file() {
        return Ok(());
    }
    let version: i64 =
        Connection::open(path)?.query_row("PRAGMA user_version", [], |r| r.get(0))?;
    let named = |suffix: &str| {
        let mut name = path.as_os_str().to_owned();
        name.push(suffix);
        std::path::PathBuf::from(name)
    };
    if version != 1 || named(".schema1").exists() {
        return Ok(());
    }
    for (from, to) in [
        ("-wal", ".schema1-wal"),
        ("-shm", ".schema1-shm"),
        ("", ".schema1"),
    ] {
        if named(from).exists() {
            std::fs::rename(named(from), named(to))?;
        }
    }
    Ok(())
}

/// An edge row of schema 2. A relation is stored as its position, read here as the number it is.
#[derive(Serialize, serde::Deserialize)]
struct EdgeOf2 {
    id: MemoryEdgeId,
    from: MemoryNodeId,
    to: MemoryNodeId,
    relation: u32,
    weight: f32,
    created_at_epoch_millis: i64,
    metadata: Metadata,
}

/// The position of schema 2's relation that hid the memory it pointed at.
const HIDING_RELATION_OF_2: u32 = 6;

/// The records of a schema 2 bank, but for the links that hid a memory: without them it is recalled again.
fn records_of_2(tx: &Connection) -> Result<MemoryStoreMutation> {
    fn rows_of_2<T>(
        tx: &Connection,
        sql: &str,
        read: impl Fn(&[u8]) -> Result<T>,
    ) -> Result<Vec<T>> {
        let mut stmt = tx.prepare(sql)?;
        let mut rows = stmt.query([])?;
        let mut out = Vec::new();
        while let Some(row) = rows.next()? {
            out.push(read(row.get_ref(0)?.as_blob()?)?);
        }
        Ok(out)
    }
    Ok(MemoryStoreMutation {
        episodes_to_add: rows_of_2(tx, "SELECT body FROM memory_episode ORDER BY rowid", decode)?,
        sections_to_add: rows_of_2(tx, "SELECT body FROM memory_section ORDER BY rowid", decode)?,
        nodes_to_add: rows_of_2(tx, "SELECT body FROM memory_node ORDER BY rowid", decode)?,
        edges_to_add: rows_of_2(tx, "SELECT body FROM memory_edge ORDER BY rowid", |body| {
            let mut edge: EdgeOf2 = decode(body)?;
            if edge.relation == HIDING_RELATION_OF_2 {
                return Ok(None);
            }
            if edge.relation > HIDING_RELATION_OF_2 {
                edge.relation -= 1;
            }
            decode::<MemoryEdge>(&encode(&edge)?).map(Some)
        })?
        .into_iter()
        .flatten()
        .collect(),
        tagged_to_add: Vec::new(),
        queue_upserts: rows_of_2(
            tx,
            "SELECT body FROM memory_queue ORDER BY sequence",
            decode,
        )?,
    })
}

/// What a link made by the app's keeper by hand has its id begin with.
const KEEPER_LINK: &str = "bridge:";

/// Takes out what was only worked out from the memories: links between two that are alike or were recalled together, and their summaries. The
/// graph of tags says it now. A phrase that was made of tags (`Composes`) holds them.
fn without_derived(all: &mut MemoryStoreMutation) {
    let tags: HashSet<String> = all
        .nodes_to_add
        .iter()
        .filter(|n| matches!(n.kind, MemoryNodeKind::NounTag | MemoryNodeKind::VerbTag))
        .map(|n| n.id.value.clone())
        .collect();
    for edge in &mut all.edges_to_add {
        let of_tag = tags.contains(&edge.from.value) || tags.contains(&edge.to.value);
        if edge.relation == MemoryRelationKind::Composes && of_tag {
            edge.relation = MemoryRelationKind::Indexes;
            if !tags.contains(&edge.from.value) {
                std::mem::swap(&mut edge.from, &mut edge.to);
            }
        }
    }
    let mut gone: HashSet<String> = HashSet::new();
    all.nodes_to_add.retain(|n| {
        let keep = n.kind != MemoryNodeKind::PairSummary;
        if !keep {
            gone.insert(n.id.value.clone());
        }
        keep
    });
    all.edges_to_add.retain(|e| {
        let derived = match e.relation {
            MemoryRelationKind::SimilarTo | MemoryRelationKind::Recalled => true,
            MemoryRelationKind::AssociatedWith => !e.id.value.starts_with(KEEPER_LINK),
            _ => false,
        };
        !derived && !gone.contains(&e.from.value) && !gone.contains(&e.to.value)
    });
}

/// Brings a bank of schema 2 to schema 4, in one transaction: every record is written again in its order, its text and ids once, each tag
/// once ([`super::tags`]), without what was only worked out from the memories ([`without_derived`]). Any other version is left as it is.
fn upgrade(conn: &Connection) -> Result<()> {
    let version =
        |c: &Connection| c.query_row::<i64, _, _>("PRAGMA user_version", [], |r| r.get(0));
    if version(conn)? != OLDER_VERSION {
        return Ok(());
    }
    let tx = Transaction::new_unchecked(conn, TransactionBehavior::Immediate)?;
    // Another opener may have done it while this one waited for the lock.
    if version(&tx)? != OLDER_VERSION {
        return Ok(());
    }
    let mut all = records_of_2(&tx)?;
    without_derived(&mut all);
    let mut vectors: BTreeMap<String, Vec<StoredVector>> = BTreeMap::new();
    {
        let mut stmt = tx.prepare("SELECT space, node_id, text_hash, bytes FROM memory_vector")?;
        let mut rows = stmt.query([])?;
        while let Some(row) = rows.next()? {
            // One that cannot be decoded is made again.
            if let Ok(vector) = decode_vector(row.get_ref(3)?.as_blob()?) {
                vectors.entry(row.get(0)?).or_default().push(StoredVector {
                    node_id: row.get(1)?,
                    text_hash: row.get::<_, i64>(2)? as i32,
                    vector,
                });
            }
        }
    }
    let revision = SqlMemoryStore::revision_of(&tx)?;
    let tables: Vec<String> = tx
        .prepare("SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE 'memory\\_%' ESCAPE '\\'")?
        .query_map([], |r| r.get(0))?
        .collect::<std::result::Result<_, _>>()?;
    for table in tables {
        tx.execute_batch(&format!("DROP TABLE {table}"))?;
    }
    for ddl in SCHEMA.iter().chain(&super::tags::TABLES) {
        tx.execute_batch(ddl)?;
    }
    {
        let texts = Texts::new(&tx);
        let all = super::tags::canonical(&texts, &all)?;
        write_mutation(&texts, &all)?;
        // The saved vector of a memory's text, whichever of a tag's records it was made for.
        let hashes: HashMap<&str, i32> = all
            .mutation
            .nodes_to_add
            .iter()
            .map(|n| (n.id.value.as_str(), text_hash(&n.text)))
            .collect();
        for (space, of_space) in &mut vectors {
            of_space.retain_mut(|v| {
                if let Some(id) = all.renamed.get(&v.node_id) {
                    v.node_id.clone_from(id);
                }
                hashes.get(v.node_id.as_str()) == Some(&v.text_hash)
            });
            write_vectors(&texts, space, of_space)?;
        }
    }
    write_revision(&tx, revision)?;
    tx.execute_batch(&format!("PRAGMA user_version = {SCHEMA_VERSION}"))?;
    tx.commit()?;
    // Gives back the room the repeated text took. A reader in the way only leaves it for the next rows.
    let _ = conn.execute_batch("VACUUM");
    Ok(())
}

/// The schema [`upgrade`] reads.
const OLDER_VERSION: i64 = 2;

/// A stored body as the JSON the export format carries (what Kotlin decodes).
fn to_json<T: Row + Serialize>(body: &[u8], texts: &Texts<'_>) -> Result<String> {
    serde_json::to_string(&T::unpack(body, texts)?).map_err(|e| MemoryError::Invalid(e.to_string()))
}

/// The ids' texts.
fn values<'i, I: 'i>(ids: &'i [I], text: impl Fn(&'i I) -> &'i String) -> Vec<&'i str> {
    ids.iter().map(|i| text(i).as_str()).collect()
}

fn placeholders(n: usize) -> String {
    vec!["?"; n].join(",")
}

impl SqlMemoryStore {
    /// Opens (creating it if absent) the bank at `path`.
    pub fn open(path: &Path, allow_external_references: bool) -> Result<Self> {
        if let Some(parent) = path.parent() {
            if !parent.as_os_str().is_empty() {
                std::fs::create_dir_all(parent)?;
            }
        }
        set_retired_bank_aside(path)?;
        let conn = Connection::open(path)?;
        conn.execute_batch(PRAGMAS)?;
        // Readers of the same file (recall, whole-bank reads) hold a read lock for a moment: wait for it rather than fail the commit.
        conn.busy_timeout(std::time::Duration::from_secs(5))?;
        upgrade(&conn)?;
        Self::from_connection(conn, allow_external_references)
    }

    /// Opens an existing bank read-only: a missing file is an error, nothing is created, and no write can happen
    /// through the store (a commit fails). For readers that share the file with another writer. Only a bank of an older schema is first upgraded.
    pub fn open_read_only(path: &Path, allow_external_references: bool) -> Result<Self> {
        let conn = Connection::open_with_flags(
            path,
            rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY | rusqlite::OpenFlags::SQLITE_OPEN_NO_MUTEX,
        )?;
        // Kotlin writes the same file: wait for its lock rather than fail the recall.
        conn.busy_timeout(std::time::Duration::from_secs(5))?;
        let version: i64 = conn.query_row("PRAGMA user_version", [], |r| r.get(0))?;
        if version == OLDER_VERSION {
            let writer =
                Connection::open_with_flags(path, rusqlite::OpenFlags::SQLITE_OPEN_READ_WRITE)?;
            writer.busy_timeout(std::time::Duration::from_secs(5))?;
            upgrade(&writer)?;
        }
        Self::from_connection(conn, allow_external_references)
    }

    /// A bank in memory (tests, previews).
    pub fn in_memory(allow_external_references: bool) -> Result<Self> {
        let conn = Connection::open_in_memory()?;
        conn.execute_batch("PRAGMA synchronous = NORMAL; PRAGMA temp_store = MEMORY")?;
        Self::from_connection(conn, allow_external_references)
    }

    fn from_connection(conn: Connection, allow_external_references: bool) -> Result<Self> {
        conn.set_prepared_statement_cache_capacity(STATEMENT_CACHE);
        let version: i64 = conn.query_row("PRAGMA user_version", [], |r| r.get(0))?;
        if version == 0 {
            let existing: i64 = conn.query_row(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table'",
                [],
                |r| r.get(0),
            )?;
            if existing != 0 {
                return Err(MemoryError::Corrupt(
                    "this bank file has tables but no schema version: it is not a bank of this app; delete it and re-import".into(),
                ));
            }
            {
                let tx = conn.unchecked_transaction()?;
                for ddl in SCHEMA.iter().chain(&super::tags::TABLES) {
                    tx.execute_batch(ddl)?;
                }
                tx.commit()?;
                conn.execute_batch(&format!("PRAGMA user_version = {SCHEMA_VERSION}"))?;
            }
        } else if version == 1 {
            return Err(MemoryError::Corrupt(format!(
                "this bank is in the retired Kotlin layout (schema 1); the Rust-native layout is schema {SCHEMA_VERSION} and nothing is migrated: delete the bank file and re-import the memory"
            )));
        } else if version != SCHEMA_VERSION {
            return Err(MemoryError::Corrupt(format!(
                "bank schema version {version} is not {SCHEMA_VERSION}"
            )));
        }
        let writable = !conn.is_readonly("main")?;
        Ok(Self {
            conn: Mutex::new(conn),
            writable,
            allow_external_references,
        })
    }

    /// Whether this store can write a bank's file.
    pub fn is_writable(&self) -> bool {
        self.writable
    }

    pub(super) fn lock(&self) -> std::sync::MutexGuard<'_, Connection> {
        self.conn.lock().unwrap_or_else(|p| p.into_inner())
    }

    // ---- reads --------------------------------------------------------------------------------------------

    pub(super) fn revision_of(conn: &Connection) -> Result<i64> {
        let value: Option<String> = conn
            .query_row(
                "SELECT value FROM memory_meta WHERE key = 'revision'",
                [],
                |r| r.get(0),
            )
            .optional()?;
        match value {
            None => Ok(0),
            Some(v) => v.trim().parse().map_err(|e| corrupt("revision", e)),
        }
    }

    /// The revision, one row.
    pub fn revision(&self) -> Result<i64> {
        Self::revision_of(&self.lock())
    }

    fn bodies<T: Row>(
        texts: &Texts<'_>,
        sql: &str,
        args: &[&dyn rusqlite::ToSql],
    ) -> Result<Vec<T>> {
        let mut stmt = texts.conn.prepare_cached(sql)?;
        let mut rows = stmt.query(args)?;
        let mut out = Vec::new();
        while let Some(row) = rows.next()? {
            out.push(T::unpack(row.get_ref(0)?.as_blob()?, texts)?);
        }
        Ok(out)
    }

    /// The bodies of `sql` as the export JSON, undecoded by the caller.
    fn json_bodies<T: Row + Serialize>(
        texts: &Texts<'_>,
        sql: &str,
        args: &[&dyn rusqlite::ToSql],
    ) -> Result<Vec<String>> {
        let mut stmt = texts.conn.prepare_cached(sql)?;
        let mut rows = stmt.query(args)?;
        let mut out = Vec::new();
        while let Some(row) = rows.next()? {
            out.push(to_json::<T>(row.get_ref(0)?.as_blob()?, texts)?);
        }
        Ok(out)
    }

    /// The bodies of `sql_prefix` whose column is one of `keys`.
    fn bodies_in<T: Row, K: rusqlite::ToSql>(
        texts: &Texts<'_>,
        sql_prefix: &str,
        keys: &[K],
    ) -> Result<Vec<T>> {
        let mut out = Vec::new();
        for chunk in keys.chunks(ID_CHUNK) {
            let sql = format!("{sql_prefix} ({})", placeholders(chunk.len()));
            let mut stmt = texts.conn.prepare_cached(&sql)?;
            let mut rows = stmt.query(params_from_iter(chunk.iter()))?;
            while let Some(row) = rows.next()? {
                out.push(T::unpack(row.get_ref(0)?.as_blob()?, texts)?);
            }
        }
        Ok(out)
    }

    /// The texts whose numbers `sql` returns.
    fn strings(texts: &Texts<'_>, sql: &str, args: &[&dyn rusqlite::ToSql]) -> Result<Vec<String>> {
        let names: Vec<Name> = texts
            .conn
            .prepare_cached(sql)?
            .query_map(args, |r| r.get(0))?
            .collect::<std::result::Result<_, _>>()?;
        names.into_iter().map(|n| texts.string(n)).collect()
    }

    /// The whole bank, rows in insertion order (`read`). A bank that cannot be decoded is reported as corrupt.
    pub fn read(&self) -> Result<MemorySnapshot> {
        let conn = self.lock();
        Self::load(&conn)
    }

    fn load(conn: &Connection) -> Result<MemorySnapshot> {
        let wrap = |e: MemoryError| match e {
            MemoryError::Corrupt(m) => MemoryError::Corrupt(m),
            other => MemoryError::Corrupt(format!(
                "Memory database is unreadable and must be repaired: {other}"
            )),
        };
        (|| {
            let texts = &Texts::new(conn);
            texts.hold_all()?;
            Ok(MemorySnapshot {
                revision: Self::revision_of(conn)?,
                episodes: Self::bodies::<MemoryEpisode>(
                    texts,
                    "SELECT body FROM memory_episode ORDER BY rowid",
                    &[],
                )?
                .into_iter()
                .map(Arc::new)
                .collect(),
                sections: Self::bodies::<MemorySection>(
                    texts,
                    "SELECT body FROM memory_section ORDER BY rowid",
                    &[],
                )?
                .into_iter()
                .map(Arc::new)
                .collect(),
                nodes: Self::bodies::<MemoryNode>(
                    texts,
                    "SELECT body FROM memory_node ORDER BY rowid",
                    &[],
                )?
                .into_iter()
                .map(Arc::new)
                .collect(),
                edges: Self::bodies::<MemoryEdge>(
                    texts,
                    "SELECT body FROM memory_edge ORDER BY rowid",
                    &[],
                )?
                .into_iter()
                .map(Arc::new)
                .collect(),
                tagged: super::tags::snapshot(texts)?,
                queue: Self::bodies(
                    texts,
                    "SELECT body FROM memory_queue ORDER BY sequence",
                    &[],
                )?,
            })
        })()
        .map_err(wrap)
    }

    fn id_at_rowid(texts: &Texts<'_>, table: &str, rowid: i64) -> Result<Option<String>> {
        if table == "memory_edge" {
            let edge = Self::bodies::<MemoryEdge>(
                texts,
                "SELECT body FROM memory_edge WHERE rowid = ?",
                &[&rowid],
            )?;
            return Ok(edge.into_iter().next().map(|e| e.id.value));
        }
        Ok(Self::strings(
            texts,
            &format!("SELECT id FROM {table} WHERE rowid = ?"),
            &[&rowid],
        )?
        .pop())
    }

    /// The bank's rows as the stored JSON bodies, undecoded: the whole bank, or, given where an earlier read of this same bank stopped
    /// ([`RowPosition`]), only the rows added since. Everything is read in one transaction, so the revision names exactly the rows returned
    /// even while another connection commits. The add-only tables are the same bank at the same revision (`unchanged`), a prefix of it
    /// (only the new rows, `whole` false) or, when the earlier read is no longer a prefix (a restore replaced the bank) or is ahead of
    /// it, the whole bank again. The queue and the tags' lists change in place and always come whole.
    pub fn read_raw(&self, previous: Option<&RowPosition>) -> Result<RawRows> {
        let conn = self.lock();
        let tx = conn.unchecked_transaction()?;
        let texts = &Texts::new(&tx);
        let revision = Self::revision_of(&tx)?;
        let tail_of = match previous {
            Some(p) if revision == p.revision => {
                return Ok(RawRows {
                    revision,
                    unchanged: true,
                    ..Default::default()
                });
            }
            Some(p) if revision > p.revision => {
                let tables = [
                    ("memory_episode", &p.episodes),
                    ("memory_section", &p.sections),
                    ("memory_node", &p.nodes),
                    ("memory_edge", &p.edges),
                ];
                let mut prefix = true;
                for (table, at) in tables {
                    if at.count > 0
                        && Self::id_at_rowid(texts, table, at.count as i64)?.as_deref()
                            != at.last_id.as_deref()
                    {
                        prefix = false;
                        break;
                    }
                }
                prefix.then_some(p)
            }
            _ => None,
        };
        let rows = |table: &str, after: usize| -> Result<Vec<String>> {
            let sql = format!("SELECT body FROM {table} WHERE rowid > {after} ORDER BY rowid");
            match table {
                "memory_episode" => Self::json_bodies::<MemoryEpisode>(texts, &sql, &[]),
                "memory_section" => Self::json_bodies::<MemorySection>(texts, &sql, &[]),
                "memory_node" => Self::json_bodies::<MemoryNode>(texts, &sql, &[]),
                _ => Self::json_bodies::<MemoryEdge>(texts, &sql, &[]),
            }
        };
        if tail_of.is_none() {
            texts.hold_all()?;
        }
        let (e, s, n, d) = tail_of.map_or((0, 0, 0, 0), |p| {
            (
                p.episodes.count,
                p.sections.count,
                p.nodes.count,
                p.edges.count,
            )
        });
        Ok(RawRows {
            revision,
            whole: tail_of.is_none(),
            unchanged: false,
            episodes: rows("memory_episode", e)?,
            sections: rows("memory_section", s)?,
            nodes: rows("memory_node", n)?,
            edges: rows("memory_edge", d)?,
            tagged: super::tags::lists(texts)?
                .iter()
                .map(|t| serde_json::to_string(t).map_err(|e| MemoryError::Invalid(e.to_string())))
                .collect::<Result<_>>()?,
            queue: Self::json_bodies::<MemoryQueueEntry>(
                texts,
                "SELECT body FROM memory_queue ORDER BY sequence",
                &[],
            )?,
        })
    }

    /// The memories with these ids, in no particular order; unknown ids are skipped.
    pub fn nodes_by_ids(&self, ids: &[MemoryNodeId]) -> Result<Vec<MemoryNode>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let names = texts.find_all(values(ids, |i| &i.value))?;
        Self::bodies_in(&texts, "SELECT body FROM memory_node WHERE id IN", &names)
    }

    /// Up to `limit` links that start or end at `id`, oldest first.
    pub fn edges_touching(&self, id: &MemoryNodeId, limit: usize) -> Result<Vec<MemoryEdge>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let Some(name) = texts.find(&id.value)? else {
            return Ok(Vec::new());
        };
        Self::bodies(
            &texts,
            "SELECT body FROM memory_edge WHERE from_id = ?1 OR to_id = ?1 ORDER BY rowid LIMIT ?2",
            &[&name, &(limit.min(i64::MAX as usize) as i64)],
        )
    }

    /// Up to `limit` clerk-made memories holding the most of these words (see `memory_index_terms`),
    /// best first, the first written first among equals: where a word search starts, without reading the bank.
    pub fn candidates_by_terms(&self, terms: &[String], limit: usize) -> Result<Vec<MemoryNodeId>> {
        if terms.is_empty() || limit == 0 {
            return Ok(Vec::new());
        }
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let mut hits: BTreeMap<Name, i64> = BTreeMap::new();
        for chunk in texts.find_all(values(terms, |t| t))?.chunks(ID_CHUNK) {
            let sql = format!(
                "SELECT node_id, COUNT(*) FROM memory_term WHERE term IN ({}) GROUP BY node_id",
                placeholders(chunk.len())
            );
            let mut stmt = conn.prepare_cached(&sql)?;
            let mut rows = stmt.query(params_from_iter(chunk.iter()))?;
            while let Some(row) = rows.next()? {
                *hits.entry(row.get(0)?).or_insert(0) += row.get::<_, i64>(1)?;
            }
        }
        let mut entries: Vec<(Name, i64)> = hits.into_iter().collect();
        entries.sort_by_key(|(name, n)| (-n, *name));
        entries
            .into_iter()
            .take(limit)
            .map(|(name, _)| Ok(MemoryNodeId::new(texts.string(name)?)))
            .collect()
    }

    /// The clerk-made memories holding any of `terms` among their indexed words, or one of `ids`, in the
    /// order the bank wrote them (their rowid).
    pub fn related_candidates(
        &self,
        terms: &[String],
        ids: &[MemoryNodeId],
    ) -> Result<Vec<MemoryNode>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let mut places: BTreeSet<i64> = BTreeSet::new();
        for (sql, names) in [
            (
                "SELECT rowid FROM memory_node WHERE clerk = 1 AND id IN (SELECT node_id FROM memory_term WHERE term IN",
                texts.find_all(values(terms, |t| t))?,
            ),
            (
                "SELECT rowid FROM memory_node WHERE clerk = 1 AND (id IN",
                texts.find_all(values(ids, |i| &i.value))?,
            ),
        ] {
            for chunk in names.chunks(ID_CHUNK) {
                let mut stmt =
                    conn.prepare_cached(&format!("{sql} ({}))", placeholders(chunk.len())))?;
                let rows = stmt.query_map(params_from_iter(chunk.iter()), |r| r.get::<_, i64>(0))?;
                for row in rows {
                    places.insert(row?);
                }
            }
        }
        let mut out = Vec::with_capacity(places.len());
        for place in places {
            out.extend(Self::bodies(
                &texts,
                "SELECT body FROM memory_node WHERE rowid = ?",
                &[&place],
            )?);
        }
        Ok(out)
    }

    /// The memories of `kinds` that came from `episode` (it is one of their sources), oldest written first.
    pub fn nodes_in_episode(
        &self,
        episode: &MemoryEpisodeId,
        kinds: &[MemoryNodeKind],
    ) -> Result<Vec<MemoryNode>> {
        if kinds.is_empty() {
            return Ok(Vec::new());
        }
        let conn = self.lock();
        let sql = format!(
            "SELECT memory_node.body FROM memory_node JOIN memory_node_episode ON memory_node_episode.node_id = memory_node.id \
             WHERE memory_node_episode.episode_id = ? AND memory_node.kind IN ({}) ORDER BY memory_node.rowid",
            kinds.iter().map(|k| k.code().to_string()).collect::<Vec<_>>().join(",")
        );
        let texts = Texts::new(&conn);
        match texts.find(&episode.value)? {
            Some(name) => Self::bodies(&texts, &sql, &[&name]),
            None => Ok(Vec::new()),
        }
    }

    /// Reads the rows of `table` that `wanted` (SQL) keeps, in the order they were written. A page is read at a time and forgotten.
    fn each<T: Row>(&self, table: &str, wanted: &str, mut visit: impl FnMut(T)) -> Result<()> {
        let sql = format!(
            "SELECT rowid, body FROM {table} WHERE rowid > ?1 AND {wanted} ORDER BY rowid LIMIT {ROW_PAGE}"
        );
        let mut after = 0i64;
        loop {
            let conn = self.lock();
            let texts = Texts::new(&conn);
            let mut stmt = conn.prepare_cached(&sql)?;
            let mut rows = stmt.query([after])?;
            let mut read = 0;
            while let Some(row) = rows.next()? {
                after = row.get(0)?;
                read += 1;
                visit(T::unpack(row.get_ref(1)?.as_blob()?, &texts)?);
            }
            if read < ROW_PAGE {
                return Ok(());
            }
        }
    }

    /// Every record of `kinds`, in the order they were written.
    pub fn each_node(&self, kinds: &[MemoryNodeKind], visit: impl FnMut(MemoryNode)) -> Result<()> {
        // `+` keeps the planner on the rows' own order.
        let kinds: Vec<String> = kinds.iter().map(|k| k.code().to_string()).collect();
        let wanted = format!("+kind IN ({})", kinds.join(","));
        self.each("memory_node", &wanted, visit)
    }

    /// Every link of `relations`, in the order they were written.
    pub fn each_edge(
        &self,
        relations: &[MemoryRelationKind],
        visit: impl FnMut(MemoryEdge),
    ) -> Result<()> {
        let relations: Vec<String> = relations.iter().map(|r| r.code().to_string()).collect();
        let wanted = format!("+relation IN ({})", relations.join(","));
        self.each("memory_edge", &wanted, visit)
    }

    /// Every episode, in the order they were written.
    pub fn each_episode(&self, visit: impl FnMut(MemoryEpisode)) -> Result<()> {
        self.each("memory_episode", "1", visit)
    }

    /// The records a link of this relation goes to.
    pub fn ends_of_relation(&self, relation: MemoryRelationKind) -> Result<HashSet<String>> {
        let ends = Self::strings(
            &Texts::new(&self.lock()),
            "SELECT DISTINCT to_id FROM memory_edge WHERE relation = ?",
            &[&relation.code()],
        )?;
        Ok(ends.into_iter().collect())
    }

    /// Those of `ids` that are links the bank holds.
    pub fn held_edges(&self, ids: &[String]) -> Result<HashSet<String>> {
        let conn = self.lock();
        let keys: Vec<i64> = ids.iter().map(|id| text_key(id)).collect();
        let wanted: HashSet<&str> = ids.iter().map(String::as_str).collect();
        Ok(Self::bodies_in::<MemoryEdge, _>(
            &Texts::new(&conn),
            "SELECT body FROM memory_edge WHERE key IN",
            &keys,
        )?
        .into_iter()
        .map(|e| e.id.value)
        .filter(|id| wanted.contains(id.as_str()))
        .collect())
    }

    /// Every link of this relation with a weight of at least `min_weight`, oldest first.
    pub fn edges_of_relation(
        &self,
        relation: MemoryRelationKind,
        min_weight: f32,
    ) -> Result<Vec<MemoryEdge>> {
        Self::bodies(
            &Texts::new(&self.lock()),
            "SELECT body FROM memory_edge WHERE relation = ?1 AND weight >= ?2 ORDER BY rowid",
            &[&relation.code(), &f64::from(min_weight)],
        )
    }

    /// The links of this relation that start or end at any of `ids`, each once, in no particular order.
    pub fn edges_of_relation_touching(
        &self,
        relation: MemoryRelationKind,
        ids: &[MemoryNodeId],
    ) -> Result<Vec<MemoryEdge>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let names = texts.find_all(values(ids, |i| &i.value))?;
        let mut seen = HashSet::new();
        let mut out = Vec::new();
        for chunk in names.chunks(ID_CHUNK) {
            let marks = placeholders(chunk.len());
            let sql = format!("SELECT body FROM memory_edge WHERE relation = ? AND (from_id IN ({marks}) OR to_id IN ({marks}))");
            let mut stmt = conn.prepare_cached(&sql)?;
            let code = relation.code();
            let args = std::iter::once(&code).chain(chunk).chain(chunk);
            let mut rows = stmt.query(params_from_iter(args))?;
            while let Some(row) = rows.next()? {
                let edge = MemoryEdge::unpack(row.get_ref(0)?.as_blob()?, &texts)?;
                if seen.insert(edge.id.clone()) {
                    out.push(edge);
                }
            }
        }
        Ok(out)
    }

    /// How many clerk-made memories the bank holds.
    pub fn memory_count(&self) -> Result<usize> {
        let n: i64 = self.lock().query_row(
            "SELECT COUNT(*) FROM memory_node WHERE clerk = 1",
            [],
            |r| r.get(0),
        )?;
        Ok(n as usize)
    }

    /// How many clerk-made memories hold `term`.
    pub fn term_memory_count(&self, term: &str) -> Result<usize> {
        let conn = self.lock();
        let Some(name) = Texts::new(&conn).find(term)? else {
            return Ok(0);
        };
        let n: i64 = conn.query_row(
            "SELECT COUNT(*) FROM memory_term WHERE term = ?",
            [name],
            |r| r.get(0),
        )?;
        Ok(n as usize)
    }

    /// A page of clerk-made memories, newest first (`limit` from `offset`). `+kind` keeps the planner off the kind index so
    /// the `created_at` index walks newest first and stops at the page.
    pub fn recent_clerk_nodes(&self, limit: usize, offset: usize) -> Result<Vec<MemoryNode>> {
        if limit == 0 {
            return Ok(Vec::new());
        }
        Self::bodies(
            &Texts::new(&self.lock()),
            "SELECT body FROM memory_node WHERE clerk = 1 ORDER BY created_at DESC, id LIMIT ?1 OFFSET ?2",
            &[&(limit as i64), &(offset as i64)],
        )
    }

    /// Up to `limit` clerk-made memories with no saved vector in `space`.
    pub fn clerk_nodes_without_vectors(
        &self,
        space: &str,
        limit: usize,
    ) -> Result<Vec<MemoryNode>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let space = texts.find(space)?;
        Self::bodies(
            &texts,
            "SELECT body FROM memory_node WHERE clerk = 1 AND NOT EXISTS \
             (SELECT 1 FROM memory_vector WHERE memory_vector.space = ?1 AND memory_vector.node_id = memory_node.id) LIMIT ?2",
            &[&space, &(limit as i64)],
        )
    }

    /// The episodes made by this source session.
    pub fn episodes_by_source(&self, source_session_id: &str) -> Result<Vec<MemoryEpisode>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let source = texts.find(source_session_id)?;
        Self::bodies(
            &texts,
            "SELECT body FROM memory_episode WHERE source_session_id = ? ORDER BY rowid",
            &[&source],
        )
    }

    /// The episodes with these ids, unknown ids skipped.
    pub fn episodes_by_ids(&self, ids: &[MemoryEpisodeId]) -> Result<Vec<MemoryEpisode>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let names = texts.find_all(values(ids, |i| &i.value))?;
        Self::bodies_in(
            &texts,
            "SELECT body FROM memory_episode WHERE id IN",
            &names,
        )
    }

    /// The sections with these ids, unknown ids skipped.
    pub fn sections_by_ids(&self, ids: &[MemorySectionId]) -> Result<Vec<MemorySection>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let names = texts.find_all(values(ids, |i| &i.value))?;
        Self::bodies_in(
            &texts,
            "SELECT body FROM memory_section WHERE id IN",
            &names,
        )
    }

    /// The sections of `episode`, in the order they were written.
    pub fn sections_in_episode(&self, episode: &MemoryEpisodeId) -> Result<Vec<MemorySection>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        match texts.find(&episode.value)? {
            Some(name) => Self::bodies(
                &texts,
                "SELECT body FROM memory_section WHERE episode_id = ? ORDER BY rowid",
                &[&name],
            ),
            None => Ok(Vec::new()),
        }
    }

    /// The highest sequence a queue entry of any status has; 0 when nothing was ever queued.
    pub fn last_queue_sequence(&self) -> Result<i64> {
        Ok(self.lock().query_row(
            "SELECT COALESCE(MAX(sequence), 0) FROM memory_queue",
            [],
            |r| r.get(0),
        )?)
    }

    /// The tags any of `words` names ([`tag_words`]): a word of the tag, or all of its text. Each once, by the words' order and then the
    /// tags' own.
    pub fn tags_by_words(&self, words: &[String]) -> Result<Vec<MemoryNode>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let sql = format!(
            "SELECT memory_node.body FROM memory_node JOIN memory_term ON memory_term.node_id = memory_node.id \
             WHERE memory_term.term = ? AND memory_node.kind IN ({}, {}) ORDER BY memory_node.rowid",
            MemoryNodeKind::NounTag.code(),
            MemoryNodeKind::VerbTag.code()
        );
        let mut seen = HashSet::new();
        let mut out = Vec::new();
        for word in words {
            let mut found: Vec<MemoryNode> = Vec::new();
            // The tag of exactly this text, which may have no word long enough to be indexed.
            if let Some(name) = texts.find(&super::tags::tag_id(word))? {
                found.extend(Self::bodies(
                    &texts,
                    "SELECT body FROM memory_node WHERE id = ?",
                    &[&name],
                )?);
            }
            // Every other tag it names holds each of its words, so the longest finds them all.
            let longest = memory_query_terms(word)
                .into_iter()
                .max_by_key(|term| term.len());
            if let Some(name) = longest.map(|t| texts.find(&t)).transpose()?.flatten() {
                let holding: Vec<MemoryNode> = Self::bodies(&texts, &sql, &[&name])?;
                found.extend(
                    holding
                        .into_iter()
                        .filter(|tag| tag_words(&tag.text).contains(word)),
                );
            }
            out.extend(
                found
                    .into_iter()
                    .filter(|tag| seen.insert(tag.id.value.clone())),
            );
        }
        Ok(out)
    }

    /// The queue entries in this status, oldest (lowest sequence) first.
    pub fn queue_entries(&self, status: MemoryQueueStatus) -> Result<Vec<MemoryQueueEntry>> {
        Self::bodies(
            &Texts::new(&self.lock()),
            "SELECT body FROM memory_queue WHERE status = ? ORDER BY sequence",
            &[&status.code()],
        )
    }

    /// The id of the first memory written.
    pub fn first_node_id(&self) -> Result<Option<MemoryNodeId>> {
        Ok(Self::strings(
            &Texts::new(&self.lock()),
            "SELECT id FROM memory_node ORDER BY rowid LIMIT 1",
            &[],
        )?
        .pop()
        .map(MemoryNodeId::new))
    }

    /// Every episode id, in insertion order.
    pub fn episode_ids(&self) -> Result<Vec<MemoryEpisodeId>> {
        Ok(Self::strings(
            &Texts::new(&self.lock()),
            "SELECT id FROM memory_episode ORDER BY rowid",
            &[],
        )?
        .into_iter()
        .map(MemoryEpisodeId::new)
        .collect())
    }

    /// The episode ids after the first `counted`, when the episode at position `counted` (1-based) is
    /// `last` (or `counted` is 0); `None` when the bank no longer starts as it did.
    pub fn episode_ids_after(
        &self,
        counted: usize,
        last: Option<&MemoryEpisodeId>,
    ) -> Result<Option<Vec<MemoryEpisodeId>>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        if counted > 0
            && Self::id_at_rowid(&texts, "memory_episode", counted as i64)?.as_deref()
                != last.map(|l| l.value.as_str())
        {
            return Ok(None);
        }
        Ok(Some(
            Self::strings(
                &texts,
                "SELECT id FROM memory_episode WHERE rowid > ? ORDER BY rowid",
                &[&(counted as i64)],
            )?
            .into_iter()
            .map(MemoryEpisodeId::new)
            .collect(),
        ))
    }

    // ---- vectors ------------------------------------------------------------------------------------------

    /// The spaces the bank has vectors in.
    pub fn vector_spaces(&self) -> Result<Vec<String>> {
        Self::strings(
            &Texts::new(&self.lock()),
            "SELECT DISTINCT space FROM memory_vector ORDER BY space",
            &[],
        )
    }

    /// The clerk-made memories with no saved vector in `space`, each as (id, text).
    pub fn without_vectors(&self, space: &str) -> Result<Vec<(String, String)>> {
        let conn = self.lock();
        let reading = Reading::new(&conn);
        reading.without_vectors(space)
    }

    /// How many vectors of `space` the bank has saved.
    pub fn vector_count(&self, space: &str) -> Result<usize> {
        let conn = self.lock();
        let space = Texts::new(&conn).find(space)?;
        let count: i64 = conn
            .prepare_cached("SELECT COUNT(*) FROM memory_vector WHERE space = ?1")?
            .query_row(params![space], |r| r.get(0))?;
        Ok(count as usize)
    }

    /// Every saved vector of `space`, a page at a time. A blob that cannot be decoded is a cache miss.
    pub fn load_vectors(
        &self,
        space: &str,
        mut action: impl FnMut(&str, i32, Vec<f32>),
    ) -> Result<()> {
        let mut after = String::new();
        loop {
            let (page, next) = self.vectors_page(space, &after, VECTOR_PAGE)?;
            for v in page {
                action(&v.node_id, v.text_hash, v.vector);
            }
            match next {
                Some(next) => after = next,
                None => return Ok(()),
            }
        }
    }

    /// One page of the saved vectors of `space`, at most `limit`, in the order the bank first named their memories: those after the cursor `after`
    /// (empty for the first page). A blob that cannot be decoded is a cache miss and is left out. The second answer is the cursor for the
    /// next page when this one was full, `None` when it was the last.
    pub fn vectors_page(
        &self,
        space: &str,
        after: &str,
        limit: usize,
    ) -> Result<(Vec<StoredVector>, Option<String>)> {
        let after: Name = if after.is_empty() {
            Name::MIN
        } else {
            after.parse().map_err(|_| {
                MemoryError::Invalid(format!("\"{after}\" is not a page of vectors"))
            })?
        };
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let mut stmt = conn.prepare_cached("SELECT node_id, text_hash, bytes FROM memory_vector WHERE space = ?1 AND node_id > ?2 ORDER BY node_id LIMIT ?3")?;
        let rows: Vec<(Name, i64, Vec<u8>)> = stmt
            .query_map(params![texts.find(space)?, after, limit as i64], |r| {
                Ok((r.get(0)?, r.get(1)?, r.get(2)?))
            })?
            .collect::<std::result::Result<_, _>>()?;
        let next = (limit > 0 && rows.len() == limit)
            .then(|| rows.last().map(|r| r.0.to_string()))
            .flatten();
        let mut vectors = Vec::with_capacity(rows.len());
        for (name, hash, bytes) in rows {
            if let Ok(vector) = decode_vector(&bytes) {
                vectors.push(StoredVector {
                    node_id: texts.string(name)?,
                    text_hash: hash as i32,
                    vector,
                });
            }
        }
        Ok((vectors, next))
    }

    /// The saved vectors of these memories in `space`, with the hash of the text each was made from.
    pub fn fetch_vectors(
        &self,
        space: &str,
        node_ids: &[String],
    ) -> Result<HashMap<String, StoredVector>> {
        let conn = self.lock();
        let texts = Texts::new(&conn);
        let mut found = HashMap::new();
        let Some(space) = texts.find(space)? else {
            return Ok(found);
        };
        for chunk in texts.find_all(values(node_ids, |i| i))?.chunks(ID_CHUNK) {
            let sql = format!("SELECT node_id, text_hash, bytes FROM memory_vector WHERE space = ? AND node_id IN ({})", placeholders(chunk.len()));
            let mut stmt = conn.prepare_cached(&sql)?;
            let mut rows = stmt.query(params_from_iter(std::iter::once(&space).chain(chunk)))?;
            while let Some(row) = rows.next()? {
                if let Ok(vector) = decode_vector(row.get_ref(2)?.as_blob()?) {
                    let node_id = texts.string(row.get(0)?)?;
                    found.insert(
                        node_id.clone(),
                        StoredVector {
                            node_id,
                            text_hash: row.get::<_, i64>(1)? as i32,
                            vector,
                        },
                    );
                }
            }
        }
        Ok(found)
    }

    /// Saves (or replaces) vectors in `space`, one byte a dimension and of unit length, in one transaction.
    pub fn save_vectors(&self, space: &str, vectors: &[StoredVector]) -> Result<()> {
        if vectors.is_empty() {
            return Ok(());
        }
        let conn = self.lock();
        let tx = Transaction::new_unchecked(&conn, TransactionBehavior::Immediate)?;
        write_vectors(&Texts::new(&tx), space, vectors)?;
        tx.commit()?;
        Ok(())
    }

    // ---- commit -------------------------------------------------------------------------------------------

    /// Applies `mutation` when the bank is at `expected_revision`: `Ok(false)` when it is not (stale),
    /// an error naming the first rule broken when the mutation is invalid (nothing is written).
    /// The bank is not loaded: the revision and the rows the mutation names are read by key.
    pub fn commit(&self, expected_revision: i64, mutation: &MemoryStoreMutation) -> Result<bool> {
        let conn = self.lock();
        // The write lock is taken before the revision is read: another connection cannot commit between the check and the write.
        let tx = Transaction::new_unchecked(&conn, TransactionBehavior::Immediate)?;
        let revision = Self::revision_of(&tx)?;
        if revision != expected_revision {
            return Ok(false);
        }
        {
            let texts = Texts::new(&tx);
            let mutation = super::tags::canonical(&texts, mutation)?;
            self.validate(&tx, &mutation)?;
            write_mutation(&texts, &mutation)?;
        }
        write_revision(&tx, revision + 1)?;
        tx.commit()?;
        Ok(true)
    }

    /// Those of `keys` that `table` holds.
    fn existing(texts: &Texts<'_>, table: &str, keys: &[String]) -> Result<HashSet<String>> {
        let names = texts.find_all(values(keys, |k| k))?;
        let mut out = HashSet::new();
        for chunk in names.chunks(ID_CHUNK) {
            let sql = format!(
                "SELECT id FROM {table} WHERE id IN ({})",
                placeholders(chunk.len())
            );
            let args: Vec<&dyn rusqlite::ToSql> =
                chunk.iter().map(|n| n as &dyn rusqlite::ToSql).collect();
            out.extend(Self::strings(texts, &sql, &args)?);
        }
        Ok(out)
    }

    /// `applyMutation`'s checks against the rows the mutation names.
    fn validate(&self, conn: &Connection, m: &super::tags::Canonical<'_>) -> Result<()> {
        let holds = &m.holds;
        let m = &*m.mutation;
        let invalid = |s: String| Err(MemoryError::Invalid(s));
        let ext = self.allow_external_references;

        let episode_keys: Vec<String> = m
            .episodes_to_add
            .iter()
            .map(|e| e.id.value.clone())
            .chain(m.sections_to_add.iter().map(|s| s.episode_id.value.clone()))
            .chain(
                m.nodes_to_add
                    .iter()
                    .flat_map(|n| n.source_episode_ids.iter().map(|i| i.value.clone())),
            )
            .chain(m.queue_upserts.iter().map(|q| q.episode_id.value.clone()))
            .collect();
        let section_keys: Vec<String> = m
            .sections_to_add
            .iter()
            .map(|s| s.id.value.clone())
            .chain(
                m.nodes_to_add
                    .iter()
                    .flat_map(|n| n.source_section_ids.iter().map(|i| i.value.clone())),
            )
            .collect();
        let node_keys: Vec<String> = m
            .nodes_to_add
            .iter()
            .map(|n| n.id.value.clone())
            .chain(
                m.edges_to_add
                    .iter()
                    .flat_map(|e| [e.from.value.clone(), e.to.value.clone()]),
            )
            .chain(holds.iter().flat_map(|(t, n, _)| [t.clone(), n.clone()]))
            .chain(m.tagged_to_add.iter().map(|t| t.tag.value.clone()))
            .chain(
                m.tagged_to_add
                    .iter()
                    .flat_map(|t| t.memories.keys().cloned()),
            )
            .collect();
        let edge_keys: Vec<i64> = m
            .edges_to_add
            .iter()
            .map(|e| text_key(&e.id.value))
            .collect();
        let texts = Texts::new(conn);
        let episodes = Self::existing(&texts, "memory_episode", &episode_keys)?;
        let sections = Self::existing(&texts, "memory_section", &section_keys)?;
        let nodes = Self::existing(&texts, "memory_node", &node_keys)?;
        let edges = Self::bodies_in::<MemoryEdge, _>(
            &texts,
            "SELECT body FROM memory_edge WHERE key IN",
            &edge_keys,
        )?
        .into_iter()
        .map(|e| e.id.value)
        .collect::<HashSet<_>>();

        let mut new_episodes = HashSet::new();
        for e in &m.episodes_to_add {
            if episodes.contains(&e.id.value) || !new_episodes.insert(e.id.value.clone()) {
                return invalid(format!("Memory episode {} already exists", e.id.value));
            }
        }
        let episode_known = |id: &str| episodes.contains(id) || new_episodes.contains(id);

        let mut new_sections = HashSet::new();
        for s in &m.sections_to_add {
            if sections.contains(&s.id.value) || !new_sections.insert(s.id.value.clone()) {
                return invalid(format!("Memory section {} already exists", s.id.value));
            }
            if !(ext || episode_known(&s.episode_id.value)) {
                return invalid(format!(
                    "Memory section {} references missing episode {}",
                    s.id.value, s.episode_id.value
                ));
            }
        }
        let mut new_nodes = HashSet::new();
        for n in &m.nodes_to_add {
            if nodes.contains(&n.id.value) || !new_nodes.insert(n.id.value.clone()) {
                return invalid(format!("Memory node {} already exists", n.id.value));
            }
            if !(ext || n.source_episode_ids.iter().all(|i| episode_known(&i.value))) {
                return invalid(format!(
                    "Memory node {} references a missing episode",
                    n.id.value
                ));
            }
            if !(ext
                || n.source_section_ids
                    .iter()
                    .all(|i| sections.contains(&i.value) || new_sections.contains(&i.value)))
            {
                return invalid(format!(
                    "Memory node {} references a missing section",
                    n.id.value
                ));
            }
        }
        let known = |id: &str| nodes.contains(id) || new_nodes.contains(id);
        let held = holds.iter().map(|(t, n, _)| (t, n)).chain(
            m.tagged_to_add
                .iter()
                .flat_map(|t| t.memories.keys().map(|n| (&t.tag.value, n))),
        );
        for (tag, memory) in held {
            if !(ext || (known(tag) && known(memory))) {
                return invalid(format!(
                    "Memory {memory} and tag {tag}: one of them is missing"
                ));
            }
        }
        let mut new_edges = HashSet::new();
        for e in &m.edges_to_add {
            if edges.contains(&e.id.value) || !new_edges.insert(e.id.value.clone()) {
                return invalid(format!("Memory edge {} already exists", e.id.value));
            }
            if !(ext || (known(&e.from.value) && known(&e.to.value))) {
                return invalid(format!(
                    "Memory edge {} references a missing node",
                    e.id.value
                ));
            }
        }

        // Queue entries: the rows they collide with by id or by sequence.
        let queue_ids: Vec<String> = m.queue_upserts.iter().map(|q| q.id.value.clone()).collect();
        let mut slice_queue: Vec<MemoryQueueEntry> = Self::bodies_in(
            &texts,
            "SELECT body FROM memory_queue WHERE id IN",
            &queue_ids,
        )?;
        let sequences: Vec<i64> = m.queue_upserts.iter().map(|q| q.sequence).collect();
        for entry in Self::bodies_in::<MemoryQueueEntry, _>(
            &texts,
            "SELECT body FROM memory_queue WHERE sequence IN",
            &sequences,
        )? {
            if !slice_queue.iter().any(|q| q.id == entry.id) {
                slice_queue.push(entry);
            }
        }
        let mut next_queue = slice_queue.clone();
        for q in &m.queue_upserts {
            if !episode_known(&q.episode_id.value) {
                return invalid(format!(
                    "Memory queue entry {} references missing episode {}",
                    q.id.value, q.episode_id.value
                ));
            }
            match next_queue.iter().position(|e| e.id == q.id) {
                None => {
                    if next_queue.iter().any(|e| e.sequence == q.sequence) {
                        return invalid(format!(
                            "Memory queue sequence {} already exists",
                            q.sequence
                        ));
                    }
                    next_queue.push(q.clone());
                }
                Some(i) => {
                    if next_queue[i].sequence != q.sequence {
                        return invalid("Memory queue sequence is immutable".to_string());
                    }
                    next_queue[i] = q.clone();
                }
            }
        }

        Ok(())
    }
}

fn write_revision(tx: &Connection, revision: i64) -> Result<()> {
    tx.prepare_cached("INSERT OR REPLACE INTO memory_meta(key, value) VALUES ('revision', ?)")?
        .execute([revision.to_string()])?;
    Ok(())
}

/// Where `memory_meta` keeps [`Lengths`].
const LENGTHS: &str = "lengths";

/// How long the clerk-made memories are together, as every commit keeps it.
pub(super) fn lengths_of(conn: &Connection) -> Result<Lengths> {
    let kept: Option<String> = conn
        .prepare_cached("SELECT value FROM memory_meta WHERE key = ?")?
        .query_row([LENGTHS], |r| r.get(0))
        .optional()?;
    let mut numbers = Vec::new();
    for n in kept.iter().flat_map(|k| k.split(' ')) {
        numbers.push(n.parse().map_err(|e| corrupt(LENGTHS, e))?);
    }
    Ok(match numbers[..] {
        [documents, text, meta] => Lengths {
            documents,
            text,
            meta,
        },
        _ => Lengths::default(),
    })
}

fn write_vectors(texts: &Texts<'_>, space: &str, vectors: &[StoredVector]) -> Result<()> {
    let space = texts.put(space)?;
    let mut insert = texts.conn.prepare_cached(
        "INSERT OR REPLACE INTO memory_vector(space, node_id, text_hash, bytes) VALUES (?, ?, ?, ?)",
    )?;
    for v in vectors {
        insert.execute(params![
            space,
            texts.put_id(&v.node_id)?,
            i64::from(v.text_hash),
            encode_vector_int8(&v.vector)
        ])?;
    }
    Ok(())
}

fn write_mutation(texts: &Texts<'_>, canonical: &super::tags::Canonical<'_>) -> Result<()> {
    let tx = texts.conn;
    let m = &*canonical.mutation;
    // The chats first: what is made from them points into them.
    for e in &m.episodes_to_add {
        let body = e.pack(texts)?;
        tx.prepare_cached(
            "INSERT INTO memory_episode(id, source_session_id, body) VALUES (?, ?, ?)",
        )?
        .execute(params![
            texts.put_id(&e.id.value)?,
            texts.put_id(&e.source_session_id)?,
            body
        ])?;
    }
    for s in &m.sections_to_add {
        let body = s.pack(texts)?;
        tx.prepare_cached("INSERT INTO memory_section(id, episode_id, body) VALUES (?, ?, ?)")?
            .execute(params![
                texts.put_id(&s.id.value)?,
                texts.put_id(&s.episode_id.value)?,
                body
            ])?;
    }
    let mut lengths = lengths_of(tx)?;
    for n in &m.nodes_to_add {
        let body = n.pack(texts)?;
        let id = texts.put_id(&n.id.value)?;
        if n.kind.is_clerk_memory() {
            lengths = lengths.with(n);
            let mut term = tx
                .prepare_cached("INSERT OR IGNORE INTO memory_term(term, node_id) VALUES (?, ?)")?;
            for t in memory_index_terms(n) {
                term.execute(params![texts.put(&t)?, id])?;
            }
        }
        let mut source = tx.prepare_cached(
            "INSERT OR IGNORE INTO memory_node_episode(episode_id, node_id) VALUES (?, ?)",
        )?;
        for ep in &n.source_episode_ids {
            source.execute(params![texts.put_id(&ep.value)?, id])?;
        }
        tx.prepare_cached(
            "INSERT INTO memory_node(id, kind, clerk, created_at, body) VALUES (?, ?, ?, ?, ?)",
        )?
        .execute(params![
            id,
            n.kind.code(),
            i64::from(n.kind.is_clerk_memory()),
            n.created_at_epoch_millis,
            body
        ])?;
    }
    tx.prepare_cached("INSERT OR REPLACE INTO memory_meta(key, value) VALUES (?, ?)")?
        .execute(params![
            LENGTHS,
            format!("{} {} {}", lengths.documents, lengths.text, lengths.meta)
        ])?;
    for e in &m.edges_to_add {
        let body = e.pack(texts)?;
        tx.prepare_cached(
            "INSERT INTO memory_edge(key, from_id, to_id, relation, weight, body) VALUES (?, ?, ?, ?, ?, ?)",
        )?
        .execute(params![
            text_key(&e.id.value),
            texts.put_id(&e.from.value)?,
            texts.put_id(&e.to.value)?,
            e.relation.code(),
            f64::from(e.weight),
            body
        ])?;
    }
    super::tags::write(texts, canonical)?;
    for q in &m.queue_upserts {
        tx.prepare_cached(
            "INSERT OR REPLACE INTO memory_queue(id, sequence, status, body) VALUES (?, ?, ?, ?)",
        )?
        .execute(params![
            q.id.value,
            q.sequence,
            q.status.code(),
            q.pack(texts)?
        ])?;
    }
    Ok(())
}

/// `text_hash` for a memory's text, as recall's vector cache stores it.
pub fn text_hash(text: &str) -> i32 {
    java_string_hash(text)
}
